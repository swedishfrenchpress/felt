import BitcoinDevKit
import Foundation

/// The balance and history the wallet shows.
struct WalletSnapshot: Equatable, Sendable {
    /// What can be spent: confirmed coins plus our own unconfirmed change.
    /// An incoming payment is not counted until its first confirmation.
    var balance: UInt64 = 0
    /// Newest first.
    var transactions: [WalletTransaction] = []
}

/// The address the Receive tab shows.
struct ReceiveAddress: Equatable, Sendable {
    let address: String
    let index: UInt32
    /// False while 20 or more revealed addresses are unused, so the wallet
    /// never runs past the gap a restore scans.
    let canUseNewAddress: Bool
}

enum SendAmount: Equatable, Sendable {
    case exact(UInt64)
    /// Everything spendable; the fee comes out of it.
    case max
}

/// A transaction built and signed for one fee speed, ready to send. The fee
/// shown for a speed is this transaction's fee, never an estimate.
struct PreparedSend: Equatable, Identifiable, Sendable {
    let id: UUID
    let address: String
    /// What the recipient gets.
    let amount: UInt64
    let fee: UInt64
    let txid: String

    var total: UInt64 { amount + fee }
}

/// A coin the wallet paid to a script that is not its own, such as a vault.
struct ScriptCoin: Equatable, Sendable {
    let txid: String
    let vout: UInt32
    let amount: UInt64
    /// The payment that made the coin is in a block.
    let isConfirmed: Bool
    /// The transaction that spends the coin, once the wallet has seen one.
    var spentBy: String?
    var isSpendConfirmed: Bool
}

enum BroadcastOutcome: Equatable, Sendable {
    /// The server has the transaction.
    case sent(txid: String)
    /// The request may or may not have arrived, and the server did not show
    /// the transaction when asked. It is kept in the wallet as pending so its
    /// coins are not spent a second time; a sync after the first two minutes
    /// confirms or drops it.
    case unconfirmed(txid: String)
}

/// Asynchronous events published by `WalletEngine` while Private sync is running.
enum EngineEvent: Equatable, Sendable {
    case snapshot(session: Int, snapshot: WalletSnapshot, reachedTip: Bool, fromRecovery: Bool)
    case status(session: Int, status: SyncStatus)
}

/// Owns the BDK wallet, its SQLite store and the Esplora / Kyoto sync clients.
///
/// Every BDK call in the app goes through here. The actor runs on its own
/// serial queue, so calls on the wallet and its store never touch the main
/// thread, never tie up Swift's shared thread pool, and never run two at a
/// time.
///
/// A call to the server blocks until the server answers or the request times
/// out, which can be half a minute. Those calls run on a queue of their own,
/// off the actor, so the wallet is never held while the network is waited on:
/// it can be read, closed or deleted at once. Conversations with the server
/// still take turns, one at a time in the order they were asked for, and an
/// answer is only used if the wallet that asked is still the one open.
actor WalletEngine {
    enum Storage: Sendable {
        case sqlite(URL)
        /// Lives only as long as the engine; for tests.
        case inMemory
    }

    struct Opened: Sendable {
        let snapshot: WalletSnapshot
        /// The store was missing or did not match the seed or network, and a
        /// fresh one was made. Unless the seed is brand new, the wallet needs a
        /// full scan to find its coins.
        let createdStore: Bool
        /// Identifies this open wallet session so asynchronous `events` can be
        /// fenced against closes, deletes, and network switches.
        let session: Int
    }

    /// Gap limit for a restore's full scan, and for "Use new address".
    static let stopGap = 20
    private static let parallelRequests: UInt64 = 4
    private static let requestTimeoutSeconds: UInt64 = 30
    private static let peerBroadcastTimeoutSeconds: TimeInterval = 20
    /// How long a payment this wallet sent is kept whatever a sync says.
    private static let sentGrace: TimeInterval = 120

    private let queue = DispatchSerialQueue(
        label: "com.swedishfrenchpress.felt.wallet-engine",
        qos: .userInitiated
    )

    nonisolated var unownedExecutor: UnownedSerialExecutor {
        queue.asUnownedSerialExecutor()
    }

    /// Single-consumer stream of snapshots and status updates pushed by a
    /// running Private (Kyoto) node.
    nonisolated let events: AsyncStream<EngineEvent>
    private let eventContinuation: AsyncStream<EngineEvent>.Continuation
    private let peerFactory: any PeerSyncFactory

    init(peerFactory: any PeerSyncFactory = KyotoPeerSyncFactory()) {
        self.peerFactory = peerFactory
        var continuation: AsyncStream<EngineEvent>.Continuation!
        self.events = AsyncStream { continuation = $0 }
        self.eventContinuation = continuation
    }

    /// Where the blocking calls to the server run. See `askServer`.
    private static let serverQueue = DispatchQueue(
        label: "com.swedishfrenchpress.felt.wallet-server",
        qos: .userInitiated,
        attributes: .concurrent
    )

    /// Counts every open and close. Work that waited for the server compares
    /// it with the count it started under: when they differ, the wallet it
    /// started with is gone, and what the server said is dropped.
    private var session = 0
    private var turnTaken = false
    private var waitingForTurn: [CheckedContinuation<Void, Never>] = []

    private var wallet: Wallet?
    private var persister: Persister?
    private var client: EsploraClient?
    /// The server the client asks, for the one call BDK's client does not make.
    private var serverURL: String?
    private var backend: SyncBackend = .server
    private var network: BitcoinNetwork = .bitcoin
    private var firstSeen = FirstSeenStore(fileURL: nil)
    /// Signed transactions waiting for the user's go-ahead, by fee speed.
    private var prepared: [UUID: (transaction: Transaction, send: PreparedSend)] = [:]
    /// Payments sent in the last two minutes. See `keepRecentlySent`.
    private var recentlySent: [(transaction: Transaction, txid: String, sentAt: Date)] = []

    // MARK: - Kyoto peer state

    private var peerLink: (any PeerSyncLink)?
    private var retiringPeerLinks: [any PeerSyncLink] = []
    private var peerStartTask: Task<any PeerSyncLink, Error>?
    private var peerLinkGeneration = 0
    private var peerUpdateTask: Task<Void, Never>?
    private var peerEventTask: Task<Void, Never>?
    private var peerHandOverTask: Task<Void, Never>?
    private var peerScanNeedsFullScan = false
    private var peerScanBornAt: Date?
    private var peerScanLastTipAt: Date?
    private var peerScanStartHeight: UInt32 = 0
    /// Original start height for an active recovery scan in this session,
    /// preserved across hand-over and lookahead rebuilds so the percentage
    /// does not reset to 0% mid-session.
    private var peerRecoveryOriginHeight: UInt32?
    private var peerCoveredExternalIndex: UInt32 = 0
    private var peerCoveredInternalIndex: UInt32 = 0
    private var peerHighestHeader: UInt32 = 0
    private var peerLastProgressHeight: UInt32 = 0
    private var peerHasReceivedHeader = false
    private var peerHasAppliedUpdate = false
    private var peerLastActivityAt: Date = .distantPast
    private var peerIsPartialScan = false
    private var peerHasReachedTip = false
    private var peerStatus: SyncStatus = .idle

    // MARK: - Seed

    /// A new 12-word BIP39 seed phrase.
    func generateMnemonic() -> String {
        Mnemonic(wordCount: .words12).description
    }

    // MARK: - Opening and closing

    /// Opens the wallet for a seed on a network, creating its store when
    /// there is none. A store that does not match the seed or the network is
    /// deleted and made again.
    func open(
        mnemonic: String,
        network: BitcoinNetwork,
        storage: Storage,
        serverURL: String,
        backend: SyncBackend = .server
    ) throws -> Opened {
        close()

        let parsed: Mnemonic
        do {
            parsed = try Mnemonic.fromString(mnemonic: mnemonic)
        } catch {
            throw WalletError.invalidMnemonic
        }
        // BIP84 (native SegWit): m/84'/coin'/0'/0/* to receive, /1/* for change.
        let secret = DescriptorSecretKey(networkKind: network.networkKind, mnemonic: parsed, password: nil)
        let external = Descriptor.newBip84(
            secretKey: secret, keychainKind: .external, networkKind: network.networkKind
        )
        let change = Descriptor.newBip84(
            secretKey: secret, keychainKind: .internal, networkKind: network.networkKind
        )

        var createdStore = false
        let openedWallet: Wallet
        let openedPersister: Persister

        switch storage {
        case .inMemory:
            do {
                openedPersister = try Persister.newInMemory()
                openedWallet = try Wallet(
                    descriptor: external, changeDescriptor: change,
                    network: network.bdkNetwork, persister: openedPersister
                )
            } catch {
                throw WalletError.storage
            }
            createdStore = true
            firstSeen = FirstSeenStore(fileURL: nil)

        case .sqlite(let url):
            if let loaded = Self.load(url: url, external: external, change: change, network: network) {
                (openedWallet, openedPersister) = loaded
            } else {
                Self.removeStore(at: url)
                do {
                    try Self.prepareDirectory(for: url)
                    openedPersister = try Persister.newSqlite(path: url.path)
                    openedWallet = try Wallet(
                        descriptor: external, changeDescriptor: change,
                        network: network.bdkNetwork, persister: openedPersister
                    )
                    _ = try openedWallet.persist(persister: openedPersister)
                } catch {
                    throw WalletError.storage
                }
                createdStore = true
            }
            firstSeen = FirstSeenStore(fileURL: Self.firstSeenURL(for: url))
            if createdStore { firstSeen.removeAll() }
        }

        wallet = openedWallet
        persister = openedPersister
        self.network = network
        self.backend = backend
        client = Self.makeClient(url: serverURL)
        self.serverURL = Self.normalizedServerURL(serverURL)
        return Opened(snapshot: makeSnapshot(), createdStore: createdStore, session: session)
    }

    /// Releases the wallet and its store. Never waits for the server or peers:
    /// whatever was being asked on this wallet's behalf is left to finish by
    /// itself, and its answer is dropped.
    func close() {
        session += 1
        turnTaken = false
        let waiting = waitingForTurn
        waitingForTurn.removeAll()
        waiting.forEach { $0.resume() }

        tearDownPeerLink(emitIdle: false)
        peerRecoveryOriginHeight = nil
        prepared.removeAll()
        recentlySent.removeAll()
        wallet = nil
        persister = nil
        client = nil
        serverURL = nil
    }

    /// Deletes a network's store from disk. The wallet must be closed first.
    func deleteStore(at url: URL) {
        Self.removeStore(at: url)
    }

    private static func load(
        url: URL,
        external: Descriptor,
        change: Descriptor,
        network: BitcoinNetwork
    ) -> (Wallet, Persister)? {
        guard FileManager.default.fileExists(atPath: url.path) else { return nil }
        guard let persister = try? Persister.newSqlite(path: url.path),
              let wallet = try? Wallet.load(
                  descriptor: external, changeDescriptor: change, persister: persister
              ),
              wallet.network() == network.bdkNetwork else { return nil }
        return (wallet, persister)
    }

    private static func prepareDirectory(for url: URL) throws {
        var directory = url.deletingLastPathComponent()
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        // Chain data is rebuilt from the seed; it has no place in a backup.
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try? directory.setResourceValues(values)
    }

    private static func removeStore(at url: URL) {
        for suffix in ["", "-wal", "-shm", "-journal"] {
            try? FileManager.default.removeItem(atPath: url.path + suffix)
        }
        try? FileManager.default.removeItem(at: firstSeenURL(for: url))
    }

    private static func firstSeenURL(for storeURL: URL) -> URL {
        storeURL.deletingPathExtension().appendingPathExtension("first-seen.json")
    }

    // MARK: - Server

    /// Waits until no other conversation with the server is under way, so
    /// they run as they always have: one at a time, in the order asked for.
    /// Returns the session the turn belongs to, to hand back to `endTurn`.
    /// Throws when the wallet was closed during the wait.
    private func takeTurn() async throws -> Int {
        let asked = session
        if turnTaken {
            await withCheckedContinuation { waitingForTurn.append($0) }
        } else {
            turnTaken = true
        }
        guard session == asked else { throw WalletError.notInitialized }
        return asked
    }

    private func endTurn(_ turn: Int) {
        // A turn taken before a close ended with that close.
        guard turn == session else { return }
        if waitingForTurn.isEmpty {
            turnTaken = false
        } else {
            waitingForTurn.removeFirst().resume()
        }
    }

    /// Runs a blocking call to the server off the actor. The caller is
    /// suspended, not blocked: the wallet stays free while the server is
    /// waited on.
    private static func askServer<Answer: Sendable>(
        _ call: @escaping @Sendable () throws -> Answer
    ) async throws -> Answer {
        try await withCheckedThrowingContinuation { continuation in
            serverQueue.async {
                continuation.resume(with: Result { try call() })
            }
        }
    }

    func setServer(url: String) async {
        guard let turn = try? await takeTurn() else { return }
        defer { endTurn(turn) }
        client = Self.makeClient(url: url)
        serverURL = Self.normalizedServerURL(url)
    }

    /// Switches between Server and Private (or updates the custom peer) without
    /// closing the wallet or touching its SQLite store.
    func setBackend(_ newBackend: SyncBackend) async {
        // Update `backend` immediately on the actor so any queued Server-mode
        // sync waiting for `takeTurn()` sees Private mode and aborts before
        // touching Esplora.
        let changed = backend != newBackend
        backend = newBackend
        if changed || !newBackend.isPrivate {
            tearDownPeerLink(emitIdle: true)
        }
        guard let turn = try? await takeTurn() else { return }
        endTurn(turn)
    }

    /// Shuts down any running peer node while keeping the wallet open (for iOS
    /// backgrounding).
    func suspendNetwork() {
        tearDownPeerLink(emitIdle: false)
    }

    /// Checks whether `peer` completes a Bitcoin P2P handshake on this wallet's
    /// network and serves compact block filters. Anchors at least 1 block below
    /// the wallet's tip so Kyoto always requests compact filter headers even
    /// when the wallet is already synced to the tip.
    func canConnect(toPeer peer: PeerAddress) async -> PeerConnectionCheck {
        let anchor: BlockId?
        if let wallet {
            let tipHeight = wallet.latestCheckpoint().height
            anchor = tipHeight > 1
                ? wallet.checkpoints().filter { $0.height < tipHeight }.max { $0.height < $1.height }
                : nil
        } else {
            anchor = nil
        }
        return await peerFactory.canConnect(
            peer: peer,
            network: network,
            anchor: anchor,
            timeoutSeconds: 20
        )
    }

    /// True when `url` answers as an Esplora server for this wallet's chain.
    func canConnect(to url: String) async -> Bool {
        guard let turn = try? await takeTurn() else { return false }
        defer { endTurn(turn) }
        let candidate = EsploraClient(url: Self.normalizedServerURL(url), proxy: nil, timeout: 10)
        let answer = try? await Self.askServer { () -> BlockHash in
            let genesis = try candidate.getBlockHash(blockHeight: 0)
            _ = try candidate.getHeight()
            return genesis
        }
        guard let genesis = answer, session == turn else { return false }
        // Compare against the known genesis hash rather than scanning
        // `wallet.checkpoints()`, which grows linearly under Kyoto.
        return genesis.description == network.genesisHash
    }

    static func normalizedServerURL(_ url: String) -> String {
        var trimmed = url.trimmingCharacters(in: .whitespacesAndNewlines)
        while trimmed.hasSuffix("/") { trimmed.removeLast() }
        return trimmed
    }

    private static func makeClient(url: String) -> EsploraClient {
        EsploraClient(url: normalizedServerURL(url), proxy: nil, timeout: requestTimeoutSeconds)
    }

    // MARK: - Reading

    func snapshot() throws -> WalletSnapshot {
        guard wallet != nil else { throw WalletError.notInitialized }
        return makeSnapshot()
    }

    /// The address to show on Receive: `pinnedIndex` while it is still unused
    /// (the user asked for that one), otherwise the next unused address.
    func receiveAddress(pinnedIndex: UInt32? = nil) throws -> ReceiveAddress {
        let wallet = try requireWallet()
        let unused = wallet.listUnusedAddresses(keychain: .external)
        if let pinnedIndex, let pinned = unused.first(where: { $0.index == pinnedIndex }) {
            return makeReceiveAddress(pinned, unusedCount: unused.count)
        }
        let next = wallet.nextUnusedAddress(keychain: .external)
        try persist()
        checkPeerLookaheadIfNeeded()
        let count = wallet.listUnusedAddresses(keychain: .external).count
        return makeReceiveAddress(next, unusedCount: count)
    }

    /// Reveals the next address. Refused while 20 or more revealed addresses
    /// are unused; the current address is returned unchanged then.
    func revealNewAddress() throws -> ReceiveAddress {
        let wallet = try requireWallet()
        guard wallet.listUnusedAddresses(keychain: .external).count < Self.stopGap else {
            return try receiveAddress()
        }
        let revealed = wallet.revealNextAddress(keychain: .external)
        try persist()
        checkPeerLookaheadIfNeeded()
        let count = wallet.listUnusedAddresses(keychain: .external).count
        return makeReceiveAddress(revealed, unusedCount: count)
    }

    /// Reserves an external address for a vault move-back and marks it used so
    /// Receive never hands it out. Reveals a fresh address while fewer than 20
    /// revealed addresses are unused; otherwise claims the lowest unused one so
    /// the wallet stays inside the stop gap a restore scans.
    func reserveReceiveAddress() throws -> ReceiveAddress {
        let wallet = try requireWallet()
        let reserved: AddressInfo
        if wallet.listUnusedAddresses(keychain: .external).count < Self.stopGap {
            reserved = wallet.revealNextAddress(keychain: .external)
        } else {
            reserved = wallet.nextUnusedAddress(keychain: .external)
        }
        _ = wallet.markUsed(keychain: .external, index: reserved.index)
        try persist()
        checkPeerLookaheadIfNeeded()
        let count = wallet.listUnusedAddresses(keychain: .external).count
        return makeReceiveAddress(reserved, unusedCount: count)
    }

    /// Marks an external address as used in memory so Receive does not hand it
    /// out (for a vault move-back destination kept across an app restart before
    /// its spend is broadcast).
    func markReceiveAddressUsed(_ address: String) throws {
        let wallet = try requireWallet()
        guard let parsed = try? Address(address: address, network: wallet.network()),
              let derivation = wallet.derivationOfSpk(spk: parsed.scriptPubkey()),
              derivation.keychain == .external else { return }
        _ = wallet.markUsed(keychain: .external, index: derivation.index)
    }

    /// Rebuilds the running Kyoto node if local external or internal derivation
    /// has reached the script-index coverage known to the running node.
    private func checkPeerLookaheadIfNeeded() {
        guard backend.isPrivate, peerLink != nil, let wallet else { return }
        let nextExternal = wallet.nextDerivationIndex(keychain: .external)
        let nextInternal = wallet.nextDerivationIndex(keychain: .internal)
        guard nextExternal >= peerCoveredExternalIndex || nextInternal >= peerCoveredInternalIndex else {
            return
        }
        let expectedSession = session
        let needsFull = peerScanNeedsFullScan
        let bornAt = peerScanBornAt
        let lastTipAt = peerScanLastTipAt
        tearDownPeerLink(emitIdle: false)
        startPeerLinkTask(
            expectedSession: expectedSession,
            needsFullScan: needsFull,
            bornAt: bornAt,
            lastTipAt: lastTipAt,
            forcingSteadySync: false
        )
    }

    private func makeReceiveAddress(_ info: AddressInfo, unusedCount: Int) -> ReceiveAddress {
        ReceiveAddress(
            address: info.address.description,
            index: info.index,
            canUseNewAddress: unusedCount < Self.stopGap
        )
    }

    // MARK: - Syncing

    /// Looks for the wallet's coins from scratch, stopping after 20 unused
    /// addresses in a row. For a restored seed.
    func fullScan() async throws -> WalletSnapshot {
        try await serverRound(
            asking: { try $0.startFullScan().build() },
            fetch: { client, request in
                try client.fullScan(
                    request: request,
                    stopGap: UInt64(Self.stopGap),
                    parallelRequests: Self.parallelRequests
                )
            }
        )
    }

    /// Asks the server about every address the wallet has handed out.
    func sync() async throws -> WalletSnapshot {
        try await serverRound(
            asking: { try $0.startSyncWithRevealedSpks().build() },
            fetch: { client, request in
                try client.sync(request: request, parallelRequests: Self.parallelRequests)
            }
        )
    }

    /// Asks the server about one receive address only: the Receive tab's
    /// frequent check while its QR is on screen. Under Private sync, block
    /// updates arrive continuously via `events`, so this returns the current
    /// snapshot without touching any server.
    func syncAddress(index: UInt32) async throws -> WalletSnapshot {
        if backend.isPrivate {
            guard wallet != nil else { throw WalletError.notInitialized }
            return makeSnapshot()
        }
        return try await serverRound(
            asking: {
                try $0.startSyncWithSpkIndices(externalIndices: [index], internalIndices: []).build()
            },
            fetch: { client, request in
                try client.sync(request: request, parallelRequests: 1)
            }
        )
    }

    // MARK: - Private (Kyoto) syncing

    /// Ensures a Kyoto node is running for Private sync and waits up to
    /// `timeoutSeconds` for the tip or a connected sync session.
    func catchUp(
        needsFullScan: Bool,
        bornAt: Date?,
        lastTipAt: Date?,
        timeoutSeconds: TimeInterval = 15
    ) async throws -> WalletSnapshot {
        guard wallet != nil, backend.isPrivate else { throw WalletError.notInitialized }
        let expectedSession = session
        let expectedBackend = backend
        peerScanNeedsFullScan = needsFullScan
        peerScanBornAt = bornAt
        peerScanLastTipAt = lastTipAt

        do {
            _ = try await startPeerLinkIfNeeded(
                expectedSession: expectedSession,
                needsFullScan: needsFullScan,
                bornAt: bornAt,
                lastTipAt: lastTipAt
            )
        } catch WalletError.networkUnreachable {
            if !Task.isCancelled, session == expectedSession, backend == expectedBackend {
                emitPeerStatus(.unreachable(customNode: expectedBackend.customPeer != nil), session: expectedSession)
            }
            throw WalletError.networkUnreachable
        }
        guard !Task.isCancelled, session == expectedSession, backend == expectedBackend else {
            throw WalletError.notInitialized
        }

        if peerHasReachedTip, let current = peerLink, current.isRunning() {
            let connected = await current.hasConnectedPeers()
            guard !Task.isCancelled, session == expectedSession, backend == expectedBackend else {
                throw WalletError.notInitialized
            }
            if connected { return makeSnapshot() }
        }

        // Wait up to `timeoutSeconds` for an update or connected peers, always
        // inspecting `self.peerLink` / `self.peerStartTask` rather than a stale
        // local reference so hand-over or lookahead rebuilds never false-fail.
        let deadline = Date().addingTimeInterval(timeoutSeconds)
        while Date() < deadline, !Task.isCancelled {
            guard session == expectedSession, backend == expectedBackend else { throw WalletError.notInitialized }
            if let current = peerLink, current.isRunning() {
                if peerHasReachedTip {
                    let connected = await current.hasConnectedPeers()
                    guard !Task.isCancelled, session == expectedSession, backend == expectedBackend else {
                        throw WalletError.notInitialized
                    }
                    if connected { return makeSnapshot() }
                } else if peerIsPartialScan {
                    let connected = await current.hasConnectedPeers()
                    guard !Task.isCancelled, session == expectedSession, backend == expectedBackend else {
                        throw WalletError.notInitialized
                    }
                    if connected { return makeSnapshot() }
                }
            } else if peerStartTask == nil {
                guard !Task.isCancelled, session == expectedSession, backend == expectedBackend else {
                    throw WalletError.notInitialized
                }
                emitPeerStatus(.unreachable(customNode: expectedBackend.customPeer != nil), session: expectedSession)
                throw WalletError.networkUnreachable
            }
            try? await Task.sleep(for: .milliseconds(150))
        }

        try Task.checkCancellation()
        guard session == expectedSession, backend == expectedBackend else { throw WalletError.notInitialized }
        if let current = peerLink, current.isRunning() {
            let connected = await current.hasConnectedPeers()
            guard !Task.isCancelled, session == expectedSession, backend == expectedBackend else {
                throw WalletError.notInitialized
            }
            if connected { return makeSnapshot() }
        } else if peerStartTask != nil {
            return makeSnapshot()
        }
        emitPeerStatus(.unreachable(customNode: expectedBackend.customPeer != nil), session: expectedSession)
        throw WalletError.networkUnreachable
    }

    /// Connected peers' minimum relay fee rate in sat/vB, or `nil` in Server
    /// mode or when no peers are connected.
    func minBroadcastFeerateSatPerVb() async -> Double? {
        guard backend.isPrivate, let link = peerLink, link.isRunning() else { return nil }
        return await link.minBroadcastFeerateSatPerVb()
    }

    private func startPeerLinkIfNeeded(
        expectedSession: Int,
        expectedGeneration: Int? = nil,
        needsFullScan: Bool,
        bornAt: Date?,
        lastTipAt: Date?,
        forcingSteadySync: Bool = false
    ) async throws -> any PeerSyncLink {
        if let expectedGeneration, peerLinkGeneration != expectedGeneration {
            throw WalletError.notInitialized
        }
        if let existing = peerLink, existing.isRunning(), !forcingSteadySync {
            return existing
        }
        if forcingSteadySync {
            peerStartTask?.cancel()
            peerStartTask = nil
            peerLinkGeneration += 1
        } else if let inFlight = peerStartTask {
            return try await inFlight.value
        }

        let task = startPeerLinkTask(
            expectedSession: expectedSession,
            needsFullScan: needsFullScan,
            bornAt: bornAt,
            lastTipAt: lastTipAt,
            forcingSteadySync: forcingSteadySync
        )
        return try await task.value
    }

    /// Synchronously installs `peerStartTask` on the actor so `catchUp` never
    /// observes a `peerLink == nil && peerStartTask == nil` gap during restarts.
    @discardableResult
    private func startPeerLinkTask(
        expectedSession: Int,
        needsFullScan: Bool,
        bornAt: Date?,
        lastTipAt: Date?,
        forcingSteadySync: Bool
    ) -> Task<any PeerSyncLink, Error> {
        let startGeneration = peerLinkGeneration
        let startBackend = backend
        let task = Task<any PeerSyncLink, Error> {
            defer {
                if self.peerStartTask?.isCancelled == false,
                   self.peerLinkGeneration == startGeneration {
                    self.peerStartTask = nil
                }
            }
            return try await self.buildAndInstallPeerLink(
                expectedSession: expectedSession,
                startGeneration: startGeneration,
                startBackend: startBackend,
                needsFullScan: needsFullScan,
                bornAt: bornAt,
                lastTipAt: lastTipAt,
                forcingSteadySync: forcingSteadySync
            )
        }
        peerStartTask = task
        return task
    }

    private func buildAndInstallPeerLink(
        expectedSession: Int,
        startGeneration: Int,
        startBackend: SyncBackend,
        needsFullScan: Bool,
        bornAt: Date?,
        lastTipAt: Date?,
        forcingSteadySync: Bool
    ) async throws -> any PeerSyncLink {
        // Give recently shut down nodes up to 2 s to stop before spawning a
        // replacement, retaining any still-running link until it terminates.
        if !retiringPeerLinks.isEmpty {
            let stopDeadline = Date().addingTimeInterval(2)
            while retiringPeerLinks.contains(where: { $0.isRunning() }),
                  Date() < stopDeadline,
                  !Task.isCancelled {
                try? await Task.sleep(for: .milliseconds(50))
            }
            retiringPeerLinks.removeAll { !$0.isRunning() }
        }

        guard session == expectedSession,
              peerLinkGeneration == startGeneration,
              backend == startBackend,
              backend.isPrivate,
              let wallet else {
            throw WalletError.notInitialized
        }

        let latestHeight = wallet.latestCheckpoint().height
        let hasChainState = latestHeight > 0
        let scanStart: PeerScanStart = forcingSteadySync
            ? .sync(emitEvery: nil)
            : SyncPlan.scanStart(
                network: network,
                hasChainState: hasChainState,
                needsFullScan: needsFullScan,
                bornAt: bornAt,
                lastTipAt: lastTipAt
            )

        emitPeerStatus(.connecting, session: expectedSession)

        // Run DNS resolution and optional birthday probe off-actor so `wallet`
        // is never touched off-actor and cancellation shuts down probes immediately.
        let prepared: PreparedPeerStart
        do {
            prepared = try await peerFactory.prepareStart(
                network: network,
                peer: startBackend.customPeer,
                scanStart: scanStart
            )
        } catch WalletError.networkUnreachable {
            if !Task.isCancelled,
               session == expectedSession,
               peerLinkGeneration == startGeneration,
               backend == startBackend {
                emitPeerStatus(.unreachable(customNode: startBackend.customPeer != nil), session: expectedSession)
            }
            throw WalletError.networkUnreachable
        }

        // Fence against any close, suspendNetwork, peer change, or network switch
        // that occurred while `prepareStart` was suspended.
        guard session == expectedSession,
              peerLinkGeneration == startGeneration,
              backend == startBackend,
              backend.isPrivate,
              let liveWallet = self.wallet else {
            throw WalletError.notInitialized
        }

        // If an earlier link stopped before its update loop tore it down,
        // cancel its tasks and retire it cleanly before installing the replacement.
        if let existing = peerLink {
            peerUpdateTask?.cancel()
            peerUpdateTask = nil
            peerEventTask?.cancel()
            peerEventTask = nil
            peerHandOverTask?.cancel()
            peerHandOverTask = nil
            peerLink = nil
            existing.shutdown()
            retiringPeerLinks.removeAll { !$0.isRunning() }
            if existing.isRunning() {
                retiringPeerLinks.append(existing)
            }
        }

        // Synchronous node construction on the actor guarantees exclusive access
        // to `liveWallet`.
        let link = peerFactory.buildAndRun(wallet: liveWallet, prepared: prepared)

        peerStartTask = nil
        let startHeight: UInt32
        if needsFullScan {
            let origin = peerRecoveryOriginHeight ?? prepared.startHeightHint ?? latestHeight
            peerRecoveryOriginHeight = origin
            startHeight = origin
        } else {
            peerRecoveryOriginHeight = nil
            startHeight = prepared.startHeightHint ?? latestHeight
        }
        peerLinkGeneration += 1
        let generation = peerLinkGeneration
        peerLink = link
        peerCoveredExternalIndex = link.coveredExternalIndex
        peerCoveredInternalIndex = link.coveredInternalIndex
        peerIsPartialScan = scanStart.emitsPartialUpdates
        peerHasReachedTip = false
        peerScanStartHeight = startHeight
        peerLastProgressHeight = max(startHeight, latestHeight)
        peerHighestHeader = 0
        peerHasReceivedHeader = false
        peerHasAppliedUpdate = false
        peerLastActivityAt = Date()

        peerUpdateTask = Task { [weak self] in
            await self?.runPeerUpdateLoop(
                link: link,
                expectedSession: expectedSession,
                generation: generation,
                isPartialScan: scanStart.emitsPartialUpdates,
                isInitialRecovery: needsFullScan
            )
        }
        peerEventTask = Task { [weak self] in
            await self?.runPeerEventLoop(
                link: link,
                expectedSession: expectedSession,
                generation: generation,
                isInitialRecovery: needsFullScan
            )
        }
        if scanStart.emitsPartialUpdates {
            peerHandOverTask = Task { [weak self] in
                await self?.runPeerHandOverWatchdog(
                    expectedSession: expectedSession,
                    generation: generation
                )
            }
        }

        return link
    }

    private func tearDownPeerLink(emitIdle: Bool) {
        peerLinkGeneration += 1
        peerStartTask?.cancel()
        peerStartTask = nil
        peerUpdateTask?.cancel()
        peerUpdateTask = nil
        peerEventTask?.cancel()
        peerEventTask = nil
        peerHandOverTask?.cancel()
        peerHandOverTask = nil
        if let link = peerLink {
            peerLink = nil
            link.shutdown()
            retiringPeerLinks.removeAll { !$0.isRunning() }
            if link.isRunning() {
                retiringPeerLinks.append(link)
            }
        }
        peerIsPartialScan = false
        peerHasReachedTip = false
        peerCoveredExternalIndex = 0
        peerCoveredInternalIndex = 0
        peerScanStartHeight = 0
        peerHighestHeader = 0
        peerLastProgressHeight = 0
        peerHasReceivedHeader = false
        peerHasAppliedUpdate = false
        if emitIdle {
            emitPeerStatus(.idle, session: session)
        } else {
            peerStatus = .idle
        }
    }

    private func runPeerUpdateLoop(
        link: any PeerSyncLink,
        expectedSession: Int,
        generation: Int,
        isPartialScan: Bool,
        isInitialRecovery: Bool
    ) async {
        while !Task.isCancelled {
            let update: Update
            do {
                update = try await link.update()
            } catch {
                // `NodeStopped` after teardown or unexpected stop.
                if session == expectedSession, peerLinkGeneration == generation {
                    tearDownPeerLink(emitIdle: false)
                    emitPeerStatus(.unreachable(customNode: backend.customPeer != nil), session: expectedSession)
                }
                return
            }

            guard let turn = try? await takeTurn() else { return }
            let applied: (snapshot: WalletSnapshot, tipHeight: UInt32)?
            let applyFailed: Bool
            if session == expectedSession, peerLinkGeneration == generation, let wallet {
                do {
                    let preExternal = wallet.nextDerivationIndex(keychain: .external)
                    let preInternal = wallet.nextDerivationIndex(keychain: .internal)
                    try apply(update)
                    // bdk_kyoto extends its own script filter only when a matched
                    // block reveals new indices, so advance coverage only on
                    // index growth caused by this update (not prior local reveals).
                    let postExternal = wallet.nextDerivationIndex(keychain: .external)
                    let postInternal = wallet.nextDerivationIndex(keychain: .internal)
                    if postExternal > preExternal {
                        peerCoveredExternalIndex = max(peerCoveredExternalIndex, postExternal + KyotoPeerSyncFactory.bdkLookahead)
                    }
                    if postInternal > preInternal {
                        peerCoveredInternalIndex = max(peerCoveredInternalIndex, postInternal + KyotoPeerSyncFactory.bdkLookahead)
                    }
                    applied = (makeSnapshot(), wallet.latestCheckpoint().height)
                    applyFailed = false
                } catch {
                    applied = nil
                    applyFailed = true
                }
            } else {
                applied = nil
                applyFailed = false
            }
            endTurn(turn)

            if applyFailed {
                if session == expectedSession, peerLinkGeneration == generation {
                    tearDownPeerLink(emitIdle: false)
                    emitPeerStatus(.unreachable(customNode: backend.customPeer != nil), session: expectedSession)
                }
                return
            }

            guard let applied, session == expectedSession, peerLinkGeneration == generation else {
                return
            }

            peerLastActivityAt = Date()
            peerHasAppliedUpdate = true
            if applied.tipHeight > peerLastProgressHeight {
                peerLastProgressHeight = applied.tipHeight
            }
            if !isPartialScan {
                let fromRecovery = peerScanNeedsFullScan
                peerHasReachedTip = true
                peerScanNeedsFullScan = false
                peerRecoveryOriginHeight = nil
                peerScanLastTipAt = peerLastActivityAt
                emitPeerStatus(.upToDate, session: expectedSession)
                eventContinuation.yield(.snapshot(
                    session: expectedSession,
                    snapshot: applied.snapshot,
                    reachedTip: true,
                    fromRecovery: fromRecovery
                ))
            } else {
                eventContinuation.yield(.snapshot(
                    session: expectedSession,
                    snapshot: applied.snapshot,
                    reachedTip: false,
                    fromRecovery: isInitialRecovery
                ))
                if SyncPlan.shouldHandOverToSteadySync(
                    walletTip: applied.tipHeight,
                    highestHeader: peerHighestHeader,
                    hasReceivedHeader: peerHasReceivedHeader,
                    hasAppliedUpdate: true,
                    secondsSinceLastActivity: 0
                ) {
                    scheduleHandOverToSteadySync(expectedSession: expectedSession, generation: generation)
                    return
                }
            }
        }
    }

    private func runPeerEventLoop(
        link: any PeerSyncLink,
        expectedSession: Int,
        generation: Int,
        isInitialRecovery: Bool
    ) async {
        var didRebroadcastPending = false
        for await event in link.events {
            guard session == expectedSession, peerLinkGeneration == generation else { return }
            switch event {
            case .connected:
                peerLastActivityAt = Date()
                if peerHasReachedTip {
                    emitPeerStatus(.upToDate, session: expectedSession)
                } else if case .unreachable = peerStatus {
                    emitPeerStatus(.connecting, session: expectedSession)
                }
                // Rebroadcast any unconfirmed outgoing transactions once per
                // node start so backgrounding/restarting never strands a send.
                if !didRebroadcastPending {
                    didRebroadcastPending = true
                    rebroadcastPendingOutgoing(using: link)
                }
            case .activity:
                peerLastActivityAt = Date()
            case .headerHeight(let height):
                peerLastActivityAt = Date()
                peerHasReceivedHeader = true
                if height > peerHighestHeader {
                    peerHighestHeader = height
                }
                updateScanningStatus(
                    currentHeight: peerLastProgressHeight,
                    expectedSession: expectedSession,
                    isInitialRecovery: isInitialRecovery
                )
            case .filterHeight(let height):
                peerLastActivityAt = Date()
                if height > peerLastProgressHeight {
                    peerLastProgressHeight = height
                }
                updateScanningStatus(
                    currentHeight: peerLastProgressHeight,
                    expectedSession: expectedSession,
                    isInitialRecovery: isInitialRecovery
                )
            case .transactionRejected:
                // Never evict a sent payment on a single peer's rejection
                // warning: another peer may have accepted and relayed it, and
                // dropping it could expose its inputs to a double-spend.
                break
            case .peerProblem:
                // A single failed TCP dial while Kyoto is still dialing DNS
                // seeds is normal; only mark unreachable here if the link has
                // already connected once (lost its peers) or stopped running.
                guard !link.isRunning() || didRebroadcastPending else { continue }
                let connected = await link.hasConnectedPeers()
                guard session == expectedSession, peerLinkGeneration == generation else { return }
                if !connected {
                    emitPeerStatus(.unreachable(customNode: backend.customPeer != nil), session: expectedSession)
                }
            }
        }
    }

    private func runPeerHandOverWatchdog(expectedSession: Int, generation: Int) async {
        while !Task.isCancelled {
            try? await Task.sleep(for: .seconds(5))
            guard !Task.isCancelled,
                  session == expectedSession,
                  peerLinkGeneration == generation,
                  peerIsPartialScan else { return }
            let walletTip = wallet?.latestCheckpoint().height ?? 0
            let idle = Date().timeIntervalSince(peerLastActivityAt)
            if SyncPlan.shouldHandOverToSteadySync(
                walletTip: walletTip,
                highestHeader: peerHighestHeader,
                hasReceivedHeader: peerHasReceivedHeader,
                hasAppliedUpdate: peerHasAppliedUpdate,
                secondsSinceLastActivity: idle
            ) {
                scheduleHandOverToSteadySync(expectedSession: expectedSession, generation: generation)
                return
            }
        }
    }

    /// Runs the steady-sync hand-over, assigning `peerStartTask` synchronously
    /// on the actor so `catchUp` never sees an empty window.
    private func scheduleHandOverToSteadySync(expectedSession: Int, generation: Int) {
        guard session == expectedSession, peerLinkGeneration == generation else { return }
        let needsFull = peerScanNeedsFullScan
        let bornAt = peerScanBornAt
        let lastTipAt = peerScanLastTipAt
        tearDownPeerLink(emitIdle: false)
        startPeerLinkTask(
            expectedSession: expectedSession,
            needsFullScan: needsFull,
            bornAt: bornAt,
            lastTipAt: lastTipAt,
            forcingSteadySync: true
        )
    }

    private func rebroadcastPendingOutgoing(using link: any PeerSyncLink) {
        guard let wallet else { return }
        let pendingOutgoing: [Transaction] = wallet.transactions().compactMap { entry in
            guard case .unconfirmed = entry.chainPosition else { return nil }
            let both = wallet.sentAndReceived(tx: entry.transaction)
            return both.sent.toSat() > 0 ? entry.transaction : nil
        }
        guard !pendingOutgoing.isEmpty else { return }
        // Broadcast each pending tx concurrently so one already in a peer's
        // mempool never stalls later transactions.
        for tx in pendingOutgoing {
            Task.detached {
                _ = await Self.broadcastViaPeer(tx, link: link, timeout: Self.peerBroadcastTimeoutSeconds)
            }
        }
    }

    private func updateScanningStatus(
        currentHeight: UInt32,
        expectedSession: Int,
        isInitialRecovery: Bool
    ) {
        guard !peerHasReachedTip else { return }
        guard peerHasReceivedHeader, peerHighestHeader > peerScanStartHeight else { return }
        let total = peerHighestHeader - peerScanStartHeight
        guard isInitialRecovery || total > SyncPlan.visibleCatchUpThreshold else { return }
        let done = currentHeight > peerScanStartHeight ? min(currentHeight - peerScanStartHeight, total) : 0
        let percent = min(max(Int((Double(done) / Double(total) * 100.0).rounded(.down)), 0), 99)
        emitPeerStatus(
            .scanning(percent: percent, isInitialRecovery: isInitialRecovery),
            session: expectedSession
        )
    }

    private func emitPeerStatus(_ status: SyncStatus, session: Int) {
        guard status != peerStatus else { return }
        peerStatus = status
        eventContinuation.yield(.status(session: session, status: status))
    }

    /// One round with the server. The question is put together from the
    /// wallet here on the actor, the server is asked off it, and the answer
    /// is applied back here.
    ///
    /// The wallet may be closed, deleted or replaced while the server is
    /// waited on. The answer then belongs to no wallet: it is dropped, never
    /// applied to whatever is open now, and nothing is written to disk.
    private func serverRound<Request: Sendable>(
        asking question: (Wallet) throws -> Request,
        fetch: @escaping @Sendable (EsploraClient, Request) throws -> Update
    ) async throws -> WalletSnapshot {
        do {
            let turn = try await takeTurn()
            defer { endTurn(turn) }
            try Task.checkCancellation()
            // Never leak wallet addresses to Esplora if the user switched to
            // Private while a Server-mode sync or retry was waiting for a turn.
            guard !backend.isPrivate else { throw WalletError.notInitialized }
            let client = try requireClient()
            let request = try question(requireWallet())
            let answer = try await Self.askServer { try fetch(client, request) }
            guard session == turn, !backend.isPrivate else { throw WalletError.notInitialized }
            try apply(answer)
        } catch {
            throw Self.syncError(error)
        }
        return makeSnapshot()
    }

    /// Applies an update and writes it to disk before anyone is told of it.
    private func apply(_ update: Update) throws {
        let wallet = try requireWallet()
        try wallet.applyUpdate(update: update)
        keepRecentlySent(in: wallet)
        try persist()
    }

    /// Puts back a payment sent moments ago that a sync has just dropped.
    ///
    /// A server can take a few seconds to list a transaction it has only just
    /// accepted, more so when several machines answer for it. A sync in that
    /// window finds the payment missing and BDK drops it, which would hand
    /// its coins back to the balance and take its row out of History while
    /// the payment is in fact on its way. For two minutes after sending, the
    /// wallet's own record wins; after that the server's word is final.
    private func keepRecentlySent(in wallet: Wallet, now: Date = Date()) {
        recentlySent.removeAll { now.timeIntervalSince($0.sentAt) > Self.sentGrace }
        guard !recentlySent.isEmpty else { return }
        let listed = Set(wallet.transactions().map { $0.transaction.computeTxid().description })
        let dropped = recentlySent.filter { !listed.contains($0.txid) }
        guard !dropped.isEmpty else { return }
        // A sighting only counts when it is later than the drop it answers.
        let seen = UInt64(now.timeIntervalSince1970) + 1
        wallet.applyUnconfirmedTxs(unconfirmedTxs: dropped.map {
            UnconfirmedTx(tx: $0.transaction, lastSeen: seen)
        })
    }

    private func persist() throws {
        guard let wallet, let persister else { return }
        do {
            _ = try wallet.persist(persister: persister)
        } catch {
            throw WalletError.storage
        }
    }

    private static func syncError(_ error: Error) -> WalletError {
        #if DEBUG
        // Debug builds keep the library's own words in the local log file.
        print("[engine] sync failed: \(error)")
        #endif
        return (error as? WalletError) ?? .serverUnreachable
    }

    // MARK: - Vault

    /// The coin this wallet paid to a script outside it (a vault), from the
    /// wallet's own record of its transactions, and the transaction that has
    /// spent that coin since, if the wallet has seen one. The vault's spend
    /// pays this wallet, so the wallet sees it like any payment in.
    func coin(paying script: Data) throws -> ScriptCoin? {
        let wallet = try requireWallet()
        let known = wallet.transactions()
        for entry in known {
            let outputs = entry.transaction.output()
            guard let vout = outputs.firstIndex(where: { Data($0.scriptPubkey.toBytes()) == script }) else { continue }
            let txid = entry.transaction.computeTxid().description
            var coin = ScriptCoin(
                txid: txid, vout: UInt32(vout), amount: outputs[vout].value.toSat(),
                isConfirmed: Self.isConfirmed(entry), spentBy: nil, isSpendConfirmed: false
            )
            for other in known {
                let spends = other.transaction.input().contains {
                    $0.previousOutput.vout == coin.vout && $0.previousOutput.txid.description == txid
                }
                if spends {
                    coin.spentBy = other.transaction.computeTxid().description
                    coin.isSpendConfirmed = Self.isConfirmed(other)
                    break
                }
            }
            return coin
        }
        return nil
    }

    /// The size in virtual bytes of a transaction the wallet knows, to work
    /// out what it paid for each of them.
    func virtualSize(ofTransaction txid: String) throws -> UInt64? {
        let wallet = try requireWallet()
        return wallet.transactions()
            .first { $0.transaction.computeTxid().description == txid }?
            .transaction.vsize()
    }

    private static func isConfirmed(_ entry: CanonicalTx) -> Bool {
        if case .confirmed = entry.chainPosition { return true }
        return false
    }

    /// Hands the server a transaction made outside the wallet: a vault's
    /// spend. It pays this wallet, so once the server has it, it is taken
    /// into the wallet's records as a payment on its way in. When that is not
    /// known it is left out, and `.unconfirmed` says so. Sending the same
    /// transaction again is harmless: a server that already has it says so,
    /// and that counts as sent.
    func broadcastRaw(_ raw: Data) async throws -> BroadcastOutcome {
        let turn = try await takeTurn()
        defer { endTurn(turn) }
        _ = try requireWallet()
        let transaction: Transaction
        do {
            transaction = try Transaction(transactionBytes: raw)
        } catch {
            throw backend.isPrivate ? WalletError.networkBroadcastRejected : WalletError.broadcastRejected
        }
        let txid = transaction.computeTxid().description

        if backend.isPrivate {
            guard let link = peerLink, link.isRunning(), await link.hasConnectedPeers() else {
                throw WalletError.networkUnreachable
            }
            guard session == turn, backend.isPrivate else { throw WalletError.notInitialized }
            let result = await Self.broadcastViaPeer(transaction, link: link, timeout: Self.peerBroadcastTimeoutSeconds)
            guard session == turn else { throw WalletError.notInitialized }
            let wallet = try requireWallet()
            switch result {
            case .sent:
                admit(transaction, txid: txid, to: wallet)
                return .sent(txid: txid)
            case .failed:
                throw WalletError.networkUnreachable
            case .timedOut:
                // Outcome unknown: leave out of wallet records so the vault can retry.
                return .unconfirmed(txid: txid)
            }
        }

        let client = try requireClient()
        let answer = try await Self.askServer { Self.send(transaction, with: client) }
        guard session == turn else { throw WalletError.notInitialized }
        let wallet = try requireWallet()

        switch answer {
        case .rejected:
            throw WalletError.broadcastRejected
        case .unknown:
            // Not put into the wallet's records: it may never have left this
            // phone, and its maker sends the same bytes again.
            return .unconfirmed(txid: txid)
        case .accepted:
            admit(transaction, txid: txid, to: wallet)
            return .sent(txid: txid)
        }
    }

    // MARK: - Fees

    /// The server's estimates: confirmation target in blocks to sat/vB.
    ///
    /// Asked directly over HTTP rather than through BDK's blocking Esplora
    /// client, which rejects non-200 2xx answers (such as mempool.space's
    /// 203 deprecation status on `/fee-estimates`). If a server has removed
    /// `/fee-estimates`, falls back to mempool.space's `/v1/fees/precise`.
    /// When ATS blocks plain `http://` to a user-chosen server, falls back to
    /// BDK's native client.
    func feeEstimates(serverURL overrideURL: String? = nil) async throws -> [UInt16: Double] {
        let turn = try await takeTurn()
        defer { endTurn(turn) }
        guard let targetURL = overrideURL.map(Self.normalizedServerURL) ?? serverURL else {
            throw WalletError.notInitialized
        }
        let activeClient = overrideURL == nil ? try requireClient() : nil
        let estimates: [UInt16: Double]
        do {
            estimates = try await Self.fetchFeeEstimates(from: targetURL, fallbackClient: activeClient)
        } catch let error as WalletError {
            throw error
        } catch {
            throw WalletError.serverUnreachable
        }
        guard session == turn else { throw WalletError.notInitialized }
        return estimates
    }

    private static func fetch(_ url: URL) async throws -> (data: Data, statusCode: Int) {
        var request = URLRequest(url: url, timeoutInterval: 15)
        request.cachePolicy = .reloadIgnoringLocalCacheData
        let (data, response) = try await URLSession.shared.data(for: request)
        guard let http = response as? HTTPURLResponse else { throw WalletError.serverUnreachable }
        return (data, http.statusCode)
    }

    private static func fetchFeeEstimates(
        from baseURL: String,
        fallbackClient: EsploraClient?
    ) async throws -> [UInt16: Double] {
        guard let estimatesURL = URL(string: baseURL + "/fee-estimates") else {
            throw WalletError.serverUnreachable
        }
        let response: (data: Data, statusCode: Int)
        do {
            response = try await fetch(estimatesURL)
        } catch let error as URLError where error.code == .appTransportSecurityRequiresSecureConnection {
            // Plain http to a custom server that ATS blocks: BDK's native
            // client is not subject to ATS.
            let client = fallbackClient ?? makeClient(url: baseURL)
            return try await askServer { try client.getFeeEstimates() }
        }
        if (200..<300).contains(response.statusCode) {
            return try FeeRates.decodeEsploraEstimates(response.data)
        }
        if response.statusCode == 404 || response.statusCode == 410,
           let preciseURL = URL(string: baseURL + "/v1/fees/precise") {
            let precise = try await fetch(preciseURL)
            guard (200..<300).contains(precise.statusCode) else { throw WalletError.serverUnreachable }
            return try FeeRates.decodeMempoolPrecise(precise.data)
        }
        throw WalletError.serverUnreachable
    }

    // MARK: - Blocks

    /// The newest blocks on the server's chain, newest first: their heights
    /// and times, for the confirmation view. Nothing in the question is about
    /// this wallet. Takes its turn with the server like every other call.
    func recentBlocks() async throws -> [ChainBlock] {
        let turn = try await takeTurn()
        defer { endTurn(turn) }
        guard let serverURL, let url = URL(string: serverURL + "/blocks") else { throw WalletError.notInitialized }
        let blocks: [ChainBlock]
        do {
            let (data, statusCode) = try await Self.fetch(url)
            guard (200..<300).contains(statusCode) else { throw WalletError.serverUnreachable }
            blocks = try ChainBlock.decodeEsploraBlocks(data)
        } catch {
            throw WalletError.serverUnreachable
        }
        guard session == turn else { throw WalletError.notInitialized }
        return blocks
    }

    /// The payments waiting for a block, by fee rate, from the server's
    /// mempool. Nothing in the question is about this wallet.
    func mempoolHistogram() async throws -> MempoolHistogram {
        let turn = try await takeTurn()
        defer { endTurn(turn) }
        guard let serverURL, let url = URL(string: serverURL + "/mempool") else { throw WalletError.notInitialized }
        let histogram: MempoolHistogram
        do {
            let (data, statusCode) = try await Self.fetch(url)
            guard (200..<300).contains(statusCode) else { throw WalletError.serverUnreachable }
            histogram = try MempoolHistogram.decodeEsplora(data)
        } catch {
            throw WalletError.serverUnreachable
        }
        guard session == turn else { throw WalletError.notInitialized }
        return histogram
    }

    // MARK: - Sending

    /// Builds and signs one transaction per fee speed, so the review can show
    /// each speed's exact fee. A speed the balance cannot cover carries its
    /// own error. Nothing is sent.
    func prepare(
        address: String,
        amount: SendAmount,
        rates: FeeRates
    ) async -> [FeeSpeed: Result<PreparedSend, WalletError>] {
        var results: [FeeSpeed: Result<PreparedSend, WalletError>] = [:]
        // In turn with the server calls: a payment on its way to the server
        // is not in the wallet yet, and a new one must not be built from the
        // same coins meanwhile.
        guard let turn = try? await takeTurn() else {
            for speed in FeeSpeed.allCases { results[speed] = .failure(.notInitialized) }
            return results
        }
        defer { endTurn(turn) }
        prepared.removeAll()
        for speed in FeeSpeed.allCases {
            do {
                let send = try prepareOne(
                    address: address, amount: amount, satPerKwu: rates.satPerKwu(speed)
                )
                results[speed] = .success(send)
            } catch let error as WalletError {
                results[speed] = .failure(error)
            } catch {
                results[speed] = .failure(.signingFailed)
            }
        }
        // Building reveals the change address; keep that across launches and
        // refresh Kyoto coverage if internal derivation approached lookahead.
        try? persist()
        checkPeerLookaheadIfNeeded()
        return results
    }

    private func prepareOne(address: String, amount: SendAmount, satPerKwu: UInt64) throws -> PreparedSend {
        let wallet = try requireWallet()
        let destination: Address
        switch BitcoinRequestParser.checkAddress(address, network: network) {
        case .valid(let canonical):
            guard let parsed = try? Address(address: canonical, network: network.bdkNetwork) else {
                throw WalletError.address(.notBitcoinAddress)
            }
            destination = parsed
        case .wrongNetwork:
            throw WalletError.address(.wrongNetwork)
        case .invalid:
            throw WalletError.address(.notBitcoinAddress)
        }
        let script = destination.scriptPubkey()

        var builder = TxBuilder().feeRate(feeRate: FeeRate.fromSatPerKwu(satKwu: satPerKwu))
        // The balance leaves out payments still on their way in, so spending
        // must too: they could yet be replaced or dropped.
        let unconfirmedIncoming = wallet.listUnspent().filter { output in
            guard output.keychain == .external else { return false }
            if case .unconfirmed = output.chainPosition { return true }
            return false
        }
        if !unconfirmedIncoming.isEmpty {
            builder = builder.unspendable(unspendable: unconfirmedIncoming.map(\.outpoint))
        }
        switch amount {
        case .exact(let sats):
            builder = builder.addRecipient(script: script, amount: Amount.fromSat(satoshi: sats))
        case .max:
            builder = builder.drainWallet().drainTo(script: script)
        }

        // BDK takes the next unused change address for every transaction it
        // builds and sets it aside as used. A review builds one transaction
        // per fee speed and sends at most one, so the address is handed back
        // after each build: every candidate shares it, and a review that is
        // closed leaves no unused change address behind. Left alone, a few
        // closed reviews would open a gap that a later restore, which stops
        // after 20 unused addresses in a row, could fail to scan past.
        let changeIndex = wallet.listUnusedAddresses(keychain: .internal).first?.index
            ?? wallet.nextDerivationIndex(keychain: .internal)
        defer { _ = wallet.unmarkUsed(keychain: .internal, index: changeIndex) }

        let psbt: Psbt
        do {
            psbt = try builder.finish(wallet: wallet)
        } catch let error as CreateTxError {
            throw Self.sendError(error)
        }

        do {
            let fee = try psbt.fee()
            guard try wallet.sign(psbt: psbt, signOptions: nil) else {
                throw WalletError.signingFailed
            }
            let transaction = try psbt.extractTx()
            let scriptBytes = script.toBytes()
            let recipientAmount = transaction.output()
                .filter { $0.scriptPubkey.toBytes() == scriptBytes }
                .reduce(UInt64(0)) { $0 + $1.value.toSat() }
            let send = PreparedSend(
                id: UUID(),
                address: destination.description,
                amount: recipientAmount,
                fee: fee,
                txid: transaction.computeTxid().description
            )
            prepared[send.id] = (transaction, send)
            return send
        } catch let error as WalletError {
            throw error
        } catch {
            throw WalletError.signingFailed
        }
    }

    private static func sendError(_ error: CreateTxError) -> WalletError {
        switch error {
        case .InsufficientFunds, .CoinSelection, .NoUtxosSelected:
            .insufficientFunds
        case .OutputBelowDustLimit:
            .amountTooSmall
        default:
            .signingFailed
        }
    }

    /// Drops the transactions built for a review that was closed.
    func discardPrepared() async {
        // In turn, so it never overtakes the review it follows.
        guard let turn = try? await takeTurn() else { return }
        defer { endTurn(turn) }
        prepared.removeAll()
    }

    /// Sends a prepared transaction, once.
    ///
    /// On success the transaction joins the wallet at once, so the balance and
    /// history are right without waiting for a sync. Only a clear refusal from
    /// the server counts as a failure. If the request fails in a way that
    /// leaves the outcome unknown (a timeout, a dropped connection, a gateway
    /// error), the server is asked whether it has the transaction. If that
    /// cannot be established either way, the payment is kept as pending
    /// rather than called a failure: a signed transaction that may have
    /// arrived must not look unsent, or its coins could be paid out a second
    /// time. The same transaction is never sent a second time, and every
    /// transaction built beside it is dropped.
    func broadcast(id: UUID) async throws -> BroadcastOutcome {
        let turn = try await takeTurn()
        defer { endTurn(turn) }
        _ = try requireWallet()
        guard let entry = prepared[id] else { throw WalletError.reviewExpired }

        if backend.isPrivate {
            // Check peer connectivity BEFORE discarding prepared transactions so
            // Try Again works when offline.
            guard let link = peerLink, link.isRunning(), await link.hasConnectedPeers() else {
                throw WalletError.networkUnreachable
            }
            guard session == turn, backend.isPrivate else { throw WalletError.notInitialized }
            let transaction = entry.transaction
            let txid = entry.send.txid

            let result = await Self.broadcastViaPeer(transaction, link: link, timeout: Self.peerBroadcastTimeoutSeconds)
            guard session == turn else { throw WalletError.notInitialized }
            let wallet = try requireWallet()

            switch result {
            case .sent:
                prepared.removeAll()
                admit(transaction, txid: txid, to: wallet)
                return .sent(txid: txid)
            case .failed:
                throw WalletError.networkUnreachable
            case .timedOut:
                prepared.removeAll()
                admit(transaction, txid: txid, to: wallet)
                return .unconfirmed(txid: txid)
            }
        }

        let client = try requireClient()
        prepared.removeAll()
        let transaction = entry.transaction
        let txid = entry.send.txid

        let answer = try await Self.askServer { Self.send(transaction, with: client) }
        // The wallet was deleted or replaced while its payment was on the
        // way. There is no wallet left to keep the payment in.
        guard session == turn else { throw WalletError.notInitialized }
        let wallet = try requireWallet()

        switch answer {
        case .rejected:
            throw WalletError.broadcastRejected
        case .unknown:
            admit(transaction, txid: txid, to: wallet)
            return .unconfirmed(txid: txid)
        case .accepted:
            admit(transaction, txid: txid, to: wallet)
            return .sent(txid: txid)
        }
    }

    private enum PeerBroadcastResult: Sendable {
        case sent(wtxid: String)
        case timedOut
        case failed
    }

    /// Races Kyoto's `broadcast` (which has no built-in timeout) against a
    /// deadline without blocking on the loser. Distinguishes a pre-send throw
    /// (`.failed`) from an actual timeout (`.timedOut`), and unblocks promptly
    /// if the caller is cancelled so `takeTurn()` is never held for 20 s.
    private static func broadcastViaPeer(
        _ transaction: Transaction,
        link: any PeerSyncLink,
        timeout: TimeInterval
    ) async -> PeerBroadcastResult {
        if Task.isCancelled { return .failed }
        final class Handle: @unchecked Sendable {
            private let lock = NSLock()
            private var gate: OnceContinuation<PeerBroadcastResult>?
            private var tasks: [Task<Void, Never>] = []
            private var cancelled = false

            func install(
                gate: OnceContinuation<PeerBroadcastResult>,
                tasks: [Task<Void, Never>]
            ) {
                lock.lock()
                let alreadyCancelled = cancelled
                if !alreadyCancelled {
                    self.gate = gate
                    self.tasks = tasks
                }
                lock.unlock()
                if alreadyCancelled {
                    tasks.forEach { $0.cancel() }
                    // `sendTask` may already have handed the transaction to Kyoto,
                    // so treat post-launch cancellation as outcome unknown.
                    gate.resume(returning: .timedOut)
                }
            }

            func cancel() {
                lock.lock()
                cancelled = true
                let gate = self.gate
                let tasks = self.tasks
                self.gate = nil
                self.tasks = []
                lock.unlock()
                tasks.forEach { $0.cancel() }
                gate?.resume(returning: .timedOut)
            }
        }

        let handle = Handle()
        return await withTaskCancellationHandler {
            await withCheckedContinuation { continuation in
                let gate = OnceContinuation(continuation)
                let timeoutTask = Task.detached {
                    try? await Task.sleep(for: .seconds(timeout))
                    guard !Task.isCancelled else { return }
                    gate.resume(returning: .timedOut)
                }
                let sendTask = Task.detached {
                    do {
                        let wtxid = try await link.broadcast(transaction: transaction)
                        timeoutTask.cancel()
                        gate.resume(returning: .sent(wtxid: wtxid))
                    } catch {
                        timeoutTask.cancel()
                        gate.resume(returning: .failed)
                    }
                }
                handle.install(gate: gate, tasks: [timeoutTask, sendTask])
            }
        } onCancel: {
            handle.cancel()
        }
    }

    private enum BroadcastAnswer: Sendable { case accepted, rejected, unknown }

    /// Hands the transaction to the server, once, and says what is known of
    /// it afterwards. Blocks; runs off the actor.
    private static func send(_ transaction: Transaction, with client: EsploraClient) -> BroadcastAnswer {
        do {
            try client.broadcast(transaction: transaction)
            return .accepted
        } catch {
            switch broadcastFailure(error) {
            case .alreadyKnown:
                return .accepted
            case .rejected:
                return .rejected
            case .unknown:
                return serverHas(transaction, client: client) ? .accepted : .unknown
            }
        }
    }

    /// Adds a payment this wallet sent to its own records. The payment is
    /// already out, so a failure to write it to disk must not turn the send
    /// into an error: the next sync finds it again.
    private func admit(_ transaction: Transaction, txid: String, to wallet: Wallet) {
        let now = Date()
        firstSeen.record(txid, at: now)
        recentlySent.append((transaction, txid, now))
        wallet.applyUnconfirmedTxs(unconfirmedTxs: [
            UnconfirmedTx(tx: transaction, lastSeen: UInt64(now.timeIntervalSince1970)),
        ])
        try? persist()
    }

    private enum BroadcastFailure { case alreadyKnown, rejected, unknown }

    /// A 4xx answer is the server refusing the transaction. Anything else
    /// (no answer, a gateway error) says nothing about whether it arrived.
    private static func broadcastFailure(_ error: Error) -> BroadcastFailure {
        guard case EsploraError.HttpResponse(let status, let message) = error else { return .unknown }
        guard (400..<500).contains(status) else { return .unknown }
        let text = message.lowercased()
        if text.contains("already in block chain") || text.contains("already-in-mempool")
            || text.contains("already-known") || text.contains("already known") {
            return .alreadyKnown
        }
        return .rejected
    }

    /// Asks the server for the transaction, a few times a moment apart. True
    /// only when the server shows it. A server that answers "not found" this
    /// soon after a request that may have reached it proves nothing: several
    /// machines can answer for one server, and they do not all learn of a new
    /// transaction at the same moment.
    private static func serverHas(_ transaction: Transaction, client: EsploraClient) -> Bool {
        let txid = transaction.computeTxid()
        for attempt in 0..<3 {
            if attempt > 0 { Thread.sleep(forTimeInterval: 1.5) }
            if (try? client.getTx(txid: txid)) != nil { return true }
        }
        return false
    }

    // MARK: - Snapshot

    private func requireWallet() throws -> Wallet {
        guard let wallet else { throw WalletError.notInitialized }
        return wallet
    }

    private func requireClient() throws -> EsploraClient {
        guard let client else { throw WalletError.notInitialized }
        return client
    }

    private func makeSnapshot() -> WalletSnapshot {
        guard let wallet else { return WalletSnapshot() }
        let now = Date()
        var transactions: [WalletTransaction] = []
        var known = Set<String>()

        for canonical in wallet.transactions() {
            let facts = facts(for: canonical, in: wallet)
            known.insert(facts.txid)
            // The first sighting of a pending transaction dates it for good,
            // so it holds its place in the list when it confirms.
            if facts.confirmedAt == nil { firstSeen.recordIfAbsent(facts.txid, at: now) }
            transactions.append(WalletTransaction(facts: facts, firstSeen: firstSeen.date(for: facts.txid)))
        }
        firstSeen.prune(keeping: known)
        firstSeen.saveIfNeeded()

        transactions.sort { $0.date == $1.date ? $0.id < $1.id : $0.date > $1.date }
        return WalletSnapshot(
            balance: wallet.balance().trustedSpendable.toSat(),
            transactions: transactions
        )
    }

    private func facts(for canonical: CanonicalTx, in wallet: Wallet) -> TransactionFacts {
        let transaction = canonical.transaction
        let txid = transaction.computeTxid()
        let details = wallet.txDetails(txid: txid)
        let values = details.map { (sent: $0.sent.toSat(), received: $0.received.toSat()) }
            ?? { let both = wallet.sentAndReceived(tx: transaction); return (both.sent.toSat(), both.received.toSat()) }()

        let confirmedAt: Date?
        let confirmedHeight: UInt32?
        switch canonical.chainPosition {
        case .confirmed(let blockTime, _):
            confirmedAt = Date(timeIntervalSince1970: TimeInterval(blockTime.confirmationTime))
            confirmedHeight = blockTime.blockId.height
        case .unconfirmed:
            confirmedAt = nil
            confirmedHeight = nil
        }

        let outputs = transaction.output().map { output -> TransactionFacts.Output in
            let ownership: TransactionFacts.Ownership
            if let derivation = wallet.derivationOfSpk(spk: output.scriptPubkey) {
                ownership = derivation.keychain == .external ? .external : .change
            } else {
                ownership = .notOurs
            }
            let address = try? Address.fromScript(script: output.scriptPubkey, network: network.bdkNetwork)
            return TransactionFacts.Output(
                value: output.value.toSat(),
                address: address?.description,
                ownership: ownership
            )
        }

        return TransactionFacts(
            txid: txid.description,
            sent: values.sent,
            received: values.received,
            fee: details?.fee?.toSat(),
            confirmedAt: confirmedAt,
            outputs: outputs,
            confirmedHeight: confirmedHeight
        )
    }

    // MARK: - Test support

    #if DEBUG
    /// Puts an unconfirmed transaction into the wallet, as seeing it on the
    /// network would.
    func admitForTesting(transactionBytes: Data) throws {
        let wallet = try requireWallet()
        let transaction = try Transaction(transactionBytes: transactionBytes)
        wallet.applyUnconfirmedTxs(unconfirmedTxs: [
            UnconfirmedTx(tx: transaction, lastSeen: UInt64(Date().timeIntervalSince1970)),
        ])
    }

    /// Puts a prepared payment into the wallet as a successful broadcast
    /// does, without a server.
    func admitPreparedForTesting(id: UUID) throws {
        let wallet = try requireWallet()
        guard let entry = prepared[id] else { throw WalletError.reviewExpired }
        prepared.removeAll()
        admit(entry.transaction, txid: entry.send.txid, to: wallet)
    }

    /// Drops a pending transaction as a sync does when the server does not
    /// list it, then does what follows every sync.
    func evictForTesting(txid: String, now: Date = Date()) throws {
        let wallet = try requireWallet()
        wallet.applyEvictedTxs(evictedTxs: [
            EvictedTx(txid: try Txid.fromString(hex: txid), evictedAt: UInt64(now.timeIntervalSince1970)),
        ])
        keepRecentlySent(in: wallet, now: now)
    }

    /// How many change addresses the wallet has handed out so far.
    func revealedChangeAddressCountForTesting() throws -> UInt32 {
        try requireWallet().nextDerivationIndex(keychain: .internal)
    }

    /// The script that pays the address at `index` on a keychain.
    func scriptForTesting(change: Bool, index: UInt32) throws -> Data {
        let wallet = try requireWallet()
        let keychain: KeychainKind = change ? .internal : .external
        _ = wallet.revealAddressesTo(keychain: keychain, index: index)
        return wallet.peekAddress(keychain: keychain, index: index).address.scriptPubkey().toBytes()
    }

    /// Count of active or still-retiring Kyoto peer links, for zombie-node tests.
    func runningPeerLinkCountForTesting() -> Int {
        retiringPeerLinks.removeAll { !$0.isRunning() }
        let active = (peerLink?.isRunning() == true) ? 1 : 0
        return active + retiringPeerLinks.count
    }
    #endif
}

/// When the wallet first saw each transaction that was pending at the time.
/// BDK only keeps a "last seen" for those, which moves with every sync.
private struct FirstSeenStore {
    private let fileURL: URL?
    private var dates: [String: TimeInterval]
    private var isDirty = false

    init(fileURL: URL?) {
        self.fileURL = fileURL
        if let fileURL, let data = try? Data(contentsOf: fileURL),
           let decoded = try? JSONDecoder().decode([String: TimeInterval].self, from: data) {
            dates = decoded
        } else {
            dates = [:]
        }
    }

    func date(for txid: String) -> Date? {
        dates[txid].map(Date.init(timeIntervalSince1970:))
    }

    mutating func record(_ txid: String, at date: Date) {
        dates[txid] = date.timeIntervalSince1970
        isDirty = true
    }

    mutating func recordIfAbsent(_ txid: String, at date: Date) {
        guard dates[txid] == nil else { return }
        record(txid, at: date)
    }

    mutating func prune(keeping known: Set<String>) {
        let before = dates.count
        dates = dates.filter { known.contains($0.key) }
        if dates.count != before { isDirty = true }
    }

    mutating func removeAll() {
        guard !dates.isEmpty else { return }
        dates.removeAll()
        isDirty = true
    }

    mutating func saveIfNeeded() {
        guard isDirty else { return }
        isDirty = false
        guard let fileURL, let data = try? JSONEncoder().encode(dates) else { return }
        try? data.write(to: fileURL, options: .atomic)
    }
}

/// Resumes a `CheckedContinuation` at most once across racing tasks.
private final class OnceContinuation<T: Sendable>: @unchecked Sendable {
    private let lock = NSLock()
    private var continuation: CheckedContinuation<T, Never>?

    init(_ continuation: CheckedContinuation<T, Never>) {
        self.continuation = continuation
    }

    func resume(returning value: T) {
        lock.lock()
        let pending = continuation
        continuation = nil
        lock.unlock()
        pending?.resume(returning: value)
    }
}
