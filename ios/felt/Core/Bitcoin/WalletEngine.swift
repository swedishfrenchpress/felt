import BitcoinDevKit
import Foundation
import ShrincsKit

/// The balance and history the wallet shows.
struct WalletSnapshot: Equatable, Sendable {
    /// What can be spent: confirmed coins plus our own unconfirmed change.
    /// An incoming payment is not counted until its first confirmation.
    var balance: UInt64 = 0
    /// Newest first.
    var transactions: [WalletTransaction] = []
    /// On SHRINCSnet: the address, the signing counter, and what SHRINCS put
    /// into each transaction.
    var shrincs: ShrincsWalletDetails?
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

    /// True when the fee is unusually high relative to the amount being sent
    /// (more than 10% of the payment and at least 5,000 sat) or in absolute
    /// terms (100,000 sat or more), so Review surfaces a clear caution.
    var hasUnusuallyHighFee: Bool {
        guard fee > 0 else { return false }
        if fee >= 100_000 { return true }
        guard amount > 0, fee >= 5_000 else { return false }
        let (scaledFee, overflow) = fee.multipliedReportingOverflow(by: 10)
        return overflow || scaledFee > amount
    }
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

/// Owns the BDK wallet, its SQLite store and the Esplora client.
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
    }

    /// Gap limit for a restore's full scan, and for "Use new address".
    static let stopGap = 20
    private static let parallelRequests: UInt64 = 4
    /// How long one request to the server may take, the same as the wallet's
    /// own fee and block requests get. A request normally answers in under a
    /// second. BDK's client opens a connection for every request and waits
    /// this long on an address that never answers, without trying the
    /// server's next one, so a long wait here is a long stall before the
    /// wallet turns to its other server.
    private static let requestTimeoutSeconds: UInt64 = 15
    /// How long felt waits for one round with the server before it gives up
    /// on it. BDK's client limits each request (`requestTimeoutSeconds`), not
    /// a round, and a round is many requests: on a connection where each one
    /// crawls but gets through, a sync ran for minutes, holding the wallet's
    /// turn, so every later refresh waited behind it.
    ///
    /// A round is allowed a base wait plus `deadlinePerScript` for every
    /// address the server has been asked about so far. A large wallet that
    /// keeps moving is never cut off; a round that stalls or crawls is. Past
    /// its allowance the round fails as the server not answering, and the
    /// wallet can ask another. Changed by tests only.
    nonisolated(unsafe) static var syncDeadline: Duration = .seconds(30)
    nonisolated(unsafe) static var scanDeadline: Duration = .seconds(60)
    nonisolated(unsafe) static var addressDeadline: Duration = .seconds(15)
    nonisolated(unsafe) static var deadlinePerScript: Duration = .seconds(1)

    /// The wait a round is allowed once the server has been asked about `scripts` addresses.
    static func allowance(base: Duration, scripts: Int) -> Duration {
        base + deadlinePerScript * scripts
    }

    /// Where a round given up on is noted for as long as it runs on.
    private let leftRunning = RoundsLeftRunning()
    /// How long a payment this wallet sent is kept whatever a sync says.
    private static let sentGrace: TimeInterval = 120

    private let queue = DispatchSerialQueue(
        label: "com.swedishfrenchpress.felt.wallet-engine",
        qos: .userInitiated
    )

    nonisolated var unownedExecutor: UnownedSerialExecutor {
        queue.asUnownedSerialExecutor()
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
    private var network: BitcoinNetwork = .bitcoin
    private var firstSeen = FirstSeenStore(fileURL: nil)
    /// Signed transactions waiting for the user's go-ahead, by fee speed.
    private var prepared: [UUID: (transaction: Transaction, send: PreparedSend)] = [:]
    /// Payments sent in the last two minutes. See `keepRecentlySent`.
    private var recentlySent: [(transaction: Transaction, txid: String, sentAt: Date)] = []
    /// On SHRINCSnet, the SHRINCS core in BDK's place.
    private var shrincs: ShrincsBackend?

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
        serverURL: String
    ) async throws -> Opened {
        close()
        if network == .shrincsnet {
            return try await openShrincs(mnemonic: mnemonic, storage: storage, serverURL: serverURL)
        }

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
        client = Self.makeClient(url: serverURL)
        self.serverURL = Self.normalizedServerURL(serverURL)
        return Opened(snapshot: makeSnapshot(), createdStore: createdStore)
    }

    /// Releases the wallet and its store. Never waits for the server: whatever
    /// was being asked on this wallet's behalf is left to finish by itself,
    /// and its answer is dropped.
    func close() {
        session += 1
        turnTaken = false
        let waiting = waitingForTurn
        waitingForTurn.removeAll()
        waiting.forEach { $0.resume() }

        prepared.removeAll()
        recentlySent.removeAll()
        wallet = nil
        persister = nil
        client = nil
        serverURL = nil
        shrincs = nil
    }

    /// SHRINCSnet's wallet: the SHRINCS core's single P2MR address, with the
    /// last answer kept beside where BDK's store would be.
    private func openShrincs(mnemonic: String, storage: Storage, serverURL: String) async throws -> Opened {
        let account = ShrincsKeys.account(mnemonic: mnemonic)
        let turn = session
        let described: ShrincsDescription
        do {
            described = try await account.describe()
        } catch {
            throw WalletError.storage
        }
        guard session == turn else { throw WalletError.notInitialized }
        var cacheURL: URL?
        if case .sqlite(let url) = storage {
            try? Self.prepareDirectory(for: url)
            cacheURL = ShrincsBackend.cacheURL(for: url)
        }
        let backend = ShrincsBackend(
            account: account, address: described.address, signing: described.signing, cacheURL: cacheURL
        )
        shrincs = backend
        network = .shrincsnet
        client = Self.makeClient(url: serverURL)
        self.serverURL = Self.normalizedServerURL(serverURL)
        return Opened(snapshot: backend.snapshot(), createdStore: !backend.hasCache)
    }

    /// One look at the chain for the SHRINCS wallet, as a round with BDK's
    /// server goes: asked off the actor on the server queue, given up on
    /// past `base` so a server that stalls cannot hold the wallet's turn,
    /// and not asked again while a round given up on still runs against it.
    private func shrincsRound(_ backend: ShrincsBackend, within base: Duration) async throws -> WalletSnapshot {
        let turn = try await takeTurn()
        defer { endTurn(turn) }
        guard let serverURL else { throw WalletError.notInitialized }
        guard !leftRunning.contains(serverURL) else { throw WalletError.serverUnreachable }
        let account = backend.account
        let sync: ShrincsSync
        do {
            sync = try await Self.askServer(within: shrincsDeadline(base, server: serverURL)) {
                try account.syncBlocking(server: serverURL)
            }
        } catch {
            throw WalletError.serverUnreachable
        }
        guard session == turn, shrincs === backend else { throw WalletError.notInitialized }
        backend.apply(sync)
        return backend.snapshot()
    }

    /// A round's deadline for the SHRINCS wallet, which has one address.
    private func shrincsDeadline(_ base: Duration, server: String) -> RoundDeadline {
        RoundDeadline(base: base, asked: ScriptCount()) { [leftRunning] running in
            leftRunning.note(server, running: running)
        }
    }

    /// Deletes a network's store from disk. The wallet must be closed first.
    func deleteStore(at url: URL) {
        Self.removeStore(at: url)
        try? FileManager.default.removeItem(at: ShrincsBackend.cacheURL(for: url))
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
    ///
    /// With a deadline, the caller is answered by whichever comes first: the
    /// server, or the deadline as `serverUnreachable`. A call past its
    /// deadline cannot be stopped: it runs on, and what it says then is dropped.
    private static func askServer<Answer: Sendable>(
        within deadline: RoundDeadline? = nil,
        _ call: @escaping @Sendable () throws -> Answer
    ) async throws -> Answer {
        try await withCheckedThrowingContinuation { continuation in
            let answer = AnswerOnce(continuation, leftRunning: deadline?.leftRunning)
            serverQueue.async {
                answer.finish(with: Result { try call() })
            }
            deadline?.watch(answer)
        }
    }

    func setServer(url: String) async {
        guard let turn = try? await takeTurn() else { return }
        defer { endTurn(turn) }
        client = Self.makeClient(url: url)
        serverURL = Self.normalizedServerURL(url)
    }

    /// True when `url` satisfies the transport policy and answers as an Esplora
    /// server for this wallet's chain.
    func canConnect(to url: String) async -> Bool {
        guard case .allowed(let normalized, _) = ServerURLPolicy.validate(url, network: network) else {
            return false
        }
        guard let turn = try? await takeTurn() else { return false }
        defer { endTurn(turn) }
        guard let ours = wallet?.checkpoints().first(where: { $0.height == 0 }) else { return false }
        let candidate = EsploraClient(url: normalized, proxy: nil, timeout: 10)
        let answer = try? await Self.askServer { () -> BlockHash in
            let genesis = try candidate.getBlockHash(blockHeight: 0)
            _ = try candidate.getHeight()
            return genesis
        }
        guard let genesis = answer, session == turn else { return false }
        return genesis == ours.hash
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
        if let shrincs { return shrincs.snapshot() }
        guard wallet != nil else { throw WalletError.notInitialized }
        return makeSnapshot()
    }

    /// The address to show on Receive: `pinnedIndex` while it is still unused
    /// (the user asked for that one), otherwise the next unused address.
    func receiveAddress(pinnedIndex: UInt32? = nil) throws -> ReceiveAddress {
        // SHRINCSnet's wallet has one address, as SHRINCSnet's own wallet does.
        if let shrincs { return ReceiveAddress(address: shrincs.address, index: 0, canUseNewAddress: false) }
        let wallet = try requireWallet()
        let unused = wallet.listUnusedAddresses(keychain: .external)
        if let pinnedIndex, let pinned = unused.first(where: { $0.index == pinnedIndex }) {
            return makeReceiveAddress(pinned, gapCount: effectiveExternalGap(in: wallet, unusedCount: unused.count))
        }
        let next = wallet.nextUnusedAddress(keychain: .external)
        try persist()
        let count = wallet.listUnusedAddresses(keychain: .external).count
        return makeReceiveAddress(next, gapCount: effectiveExternalGap(in: wallet, unusedCount: count))
    }

    /// Reveals the next address. Refused while 20 or more revealed addresses
    /// are unused; the current address is returned unchanged then.
    func revealNewAddress() throws -> ReceiveAddress {
        if shrincs != nil { return try receiveAddress() }
        let wallet = try requireWallet()
        let unusedCount = wallet.listUnusedAddresses(keychain: .external).count
        guard effectiveExternalGap(in: wallet, unusedCount: unusedCount) < Self.stopGap else {
            return try receiveAddress()
        }
        let revealed = wallet.revealNextAddress(keychain: .external)
        try persist()
        let count = wallet.listUnusedAddresses(keychain: .external).count
        return makeReceiveAddress(revealed, gapCount: effectiveExternalGap(in: wallet, unusedCount: count))
    }

    /// Reserves an external address for a vault move-back and marks it used so
    /// Receive never hands it out. Reveals a fresh address while fewer than 20
    /// revealed addresses are unused on chain; otherwise claims the lowest
    /// unused one so the wallet stays inside the stop gap a restore scans.
    func reserveReceiveAddress() throws -> ReceiveAddress {
        if shrincs != nil { return try receiveAddress() }
        let wallet = try requireWallet()
        let unusedCount = wallet.listUnusedAddresses(keychain: .external).count
        let reserved: AddressInfo
        if effectiveExternalGap(in: wallet, unusedCount: unusedCount) < Self.stopGap {
            reserved = wallet.revealNextAddress(keychain: .external)
        } else {
            reserved = wallet.nextUnusedAddress(keychain: .external)
        }
        _ = wallet.markUsed(keychain: .external, index: reserved.index)
        try persist()
        let count = wallet.listUnusedAddresses(keychain: .external).count
        return makeReceiveAddress(reserved, gapCount: effectiveExternalGap(in: wallet, unusedCount: count))
    }

    /// Marks an external address as used in memory so Receive does not hand it
    /// out (for a vault move-back destination kept across an app restart before
    /// its spend is broadcast).
    func markReceiveAddressUsed(_ address: String) throws {
        guard shrincs == nil else { return }
        let wallet = try requireWallet()
        guard let parsed = try? Address(address: address, network: wallet.network()),
              let derivation = wallet.derivationOfSpk(spk: parsed.scriptPubkey()),
              derivation.keychain == .external else { return }
        _ = wallet.markUsed(keychain: .external, index: derivation.index)
    }

    /// Counts revealed external addresses past the highest on chain-used index,
    /// including in-memory reserved vault destinations that have not been
    /// broadcast yet, so Receive never exceeds the restore scan stop gap.
    private func effectiveExternalGap(in wallet: Wallet, unusedCount: Int) -> Int {
        let revealed = Int(wallet.nextDerivationIndex(keychain: .external))
        guard revealed > 0 else { return unusedCount }
        var highestUsed = -1
        for entry in wallet.transactions() {
            for output in entry.transaction.output() {
                if let derivation = wallet.derivationOfSpk(spk: output.scriptPubkey),
                   derivation.keychain == .external {
                    highestUsed = max(highestUsed, Int(derivation.index))
                }
            }
        }
        let trailingOnChainUnused = max(0, revealed - 1 - highestUsed)
        return max(unusedCount, trailingOnChainUnused)
    }

    private func makeReceiveAddress(_ info: AddressInfo, gapCount: Int) -> ReceiveAddress {
        ReceiveAddress(
            address: info.address.description,
            index: info.index,
            canUseNewAddress: gapCount < Self.stopGap
        )
    }

    // MARK: - Syncing

    /// Looks for the wallet's coins from scratch, stopping after 20 unused
    /// addresses in a row. For a restored seed.
    func fullScan() async throws -> WalletSnapshot {
        if let shrincs { return try await shrincsRound(shrincs, within: Self.scanDeadline) }
        return try await serverRound(
            within: Self.scanDeadline,
            asking: { try $0.startFullScan().inspectSpksForAllKeychains(inspector: $1).build() },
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
        if let shrincs { return try await shrincsRound(shrincs, within: Self.syncDeadline) }
        return try await serverRound(
            within: Self.syncDeadline,
            asking: { try $0.startSyncWithRevealedSpks().inspectSpks(inspector: $1).build() },
            fetch: { client, request in
                try client.sync(request: request, parallelRequests: Self.parallelRequests)
            }
        )
    }

    /// Asks the server about one receive address only: the Receive tab's
    /// frequent check while its QR is on screen.
    func syncAddress(index: UInt32) async throws -> WalletSnapshot {
        if let shrincs { return try await shrincsRound(shrincs, within: Self.addressDeadline) }
        return try await serverRound(
            within: Self.addressDeadline,
            asking: {
                try $0.startSyncWithSpkIndices(externalIndices: [index], internalIndices: [])
                    .inspectSpks(inspector: $1).build()
            },
            fetch: { client, request in
                try client.sync(request: request, parallelRequests: 1)
            }
        )
    }

    /// One round with the server. The question is put together from the
    /// wallet here on the actor, the server is asked off it, and the answer
    /// is applied back here.
    ///
    /// The wallet may be closed, deleted or replaced while the server is
    /// waited on. The answer then belongs to no wallet: it is dropped, never
    /// applied to whatever is open now, and nothing is written to disk.
    private func serverRound<Request: Sendable>(
        within base: Duration,
        asking question: (Wallet, ScriptCount) throws -> Request,
        fetch: @escaping @Sendable (EsploraClient, Request) throws -> Update
    ) async throws -> WalletSnapshot {
        do {
            let turn = try await takeTurn()
            defer { endTurn(turn) }
            let client = try requireClient()
            let server = serverURL ?? ""
            // A round given up on is still running against this server, so it
            // is still not answering in time. Asking again would only add
            // another call that cannot be stopped.
            guard !leftRunning.contains(server) else { throw WalletError.serverUnreachable }
            let asked = ScriptCount()
            let request = try question(requireWallet(), asked)
            let deadline = RoundDeadline(base: base, asked: asked) { [leftRunning] running in
                leftRunning.note(server, running: running)
            }
            let answer = try await Self.askServer(within: deadline) { try fetch(client, request) }
            guard session == turn else { throw WalletError.notInitialized }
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

    /// Deterministic preference when a vault script has multiple UTXOs:
    /// an unspent coin always wins over a spent one so a re-funded UTXO is
    /// never hidden behind an earlier spent UTXO.
    static func preferredCoin(_ a: ScriptCoin, _ b: ScriptCoin) -> ScriptCoin {
        let aUnspent = a.spentBy == nil
        let bUnspent = b.spentBy == nil
        if aUnspent != bUnspent { return aUnspent ? a : b }
        if aUnspent {
            if a.isConfirmed != b.isConfirmed { return a.isConfirmed ? a : b }
        } else {
            if a.isSpendConfirmed != b.isSpendConfirmed { return !a.isSpendConfirmed ? a : b }
        }
        if a.amount != b.amount { return a.amount > b.amount ? a : b }
        if a.txid != b.txid { return a.txid < b.txid ? a : b }
        return a.vout <= b.vout ? a : b
    }

    /// The coin this wallet paid to a script outside it (a vault), from the
    /// wallet's own record of its transactions, and the transaction that has
    /// spent that coin since, if the wallet has seen one. The vault's spend
    /// pays this wallet, so the wallet sees it like any payment in.
    func coin(paying script: Data) throws -> ScriptCoin? {
        guard shrincs == nil else { return nil }
        let wallet = try requireWallet()
        let known = wallet.transactions()
        var candidates: [ScriptCoin] = []
        for entry in known {
            let outputs = entry.transaction.output()
            var txid: String?
            for (vout, output) in outputs.enumerated() where Data(output.scriptPubkey.toBytes()) == script {
                let id = txid ?? entry.transaction.computeTxid().description
                txid = id
                candidates.append(ScriptCoin(
                    txid: id, vout: UInt32(vout), amount: output.value.toSat(),
                    isConfirmed: Self.isConfirmed(entry), spentBy: nil, isSpendConfirmed: false
                ))
            }
        }
        guard !candidates.isEmpty else { return nil }

        struct Outpoint: Hashable {
            let txid: String
            let vout: UInt32
        }
        var spentBy: [Outpoint: (txid: String, isConfirmed: Bool)] = [:]
        for entry in known {
            let inputs = entry.transaction.input()
            guard !inputs.isEmpty else { continue }
            var spenderID: String?
            let confirmed = Self.isConfirmed(entry)
            for input in inputs {
                let outpoint = Outpoint(
                    txid: input.previousOutput.txid.description,
                    vout: input.previousOutput.vout
                )
                if let existing = spentBy[outpoint], existing.isConfirmed || !confirmed {
                    continue
                }
                let id = spenderID ?? entry.transaction.computeTxid().description
                spenderID = id
                spentBy[outpoint] = (id, confirmed)
            }
        }

        var best: ScriptCoin?
        for var coin in candidates {
            if let spend = spentBy[Outpoint(txid: coin.txid, vout: coin.vout)] {
                coin.spentBy = spend.txid
                coin.isSpendConfirmed = spend.isConfirmed
            }
            best = best.map { Self.preferredCoin($0, coin) } ?? coin
        }
        return best
    }

    /// Every P2WSH coin in the wallet's known transactions, keyed by its
    /// 34-byte `scriptPubKey`, along with the transaction that spent it if the
    /// wallet has seen one. Used by vault discovery so scanning past a gap
    /// reads the wallet's history in one pass.
    func p2wshCoins() throws -> [Data: ScriptCoin] {
        guard shrincs == nil else { return [:] }
        let wallet = try requireWallet()
        let known = wallet.transactions()
        var candidates: [(script: Data, coin: ScriptCoin)] = []
        for entry in known {
            let outputs = entry.transaction.output()
            var txid: String?
            for (vout, output) in outputs.enumerated() {
                let bytes = output.scriptPubkey.toBytes()
                guard bytes.count == 34, bytes[0] == 0x00, bytes[1] == 0x20 else { continue }
                let id = txid ?? entry.transaction.computeTxid().description
                txid = id
                candidates.append((
                    script: Data(bytes),
                    coin: ScriptCoin(
                        txid: id, vout: UInt32(vout), amount: output.value.toSat(),
                        isConfirmed: Self.isConfirmed(entry), spentBy: nil, isSpendConfirmed: false
                    )
                ))
            }
        }
        guard !candidates.isEmpty else { return [:] }

        struct Outpoint: Hashable {
            let txid: String
            let vout: UInt32
        }
        var spentBy: [Outpoint: (txid: String, isConfirmed: Bool)] = [:]
        for entry in known {
            let inputs = entry.transaction.input()
            guard !inputs.isEmpty else { continue }
            var spenderID: String?
            let confirmed = Self.isConfirmed(entry)
            for input in inputs {
                let outpoint = Outpoint(
                    txid: input.previousOutput.txid.description,
                    vout: input.previousOutput.vout
                )
                if let existing = spentBy[outpoint], existing.isConfirmed || !confirmed {
                    continue
                }
                let id = spenderID ?? entry.transaction.computeTxid().description
                spenderID = id
                spentBy[outpoint] = (id, confirmed)
            }
        }

        var result: [Data: ScriptCoin] = [:]
        result.reserveCapacity(candidates.count)
        for item in candidates {
            var coin = item.coin
            if let spend = spentBy[Outpoint(txid: coin.txid, vout: coin.vout)] {
                coin.spentBy = spend.txid
                coin.isSpendConfirmed = spend.isConfirmed
            }
            if let existing = result[item.script] {
                result[item.script] = Self.preferredCoin(existing, coin)
            } else {
                result[item.script] = coin
            }
        }
        return result
    }

    /// The size in virtual bytes of a transaction the wallet knows, to work
    /// out what it paid for each of them.
    func virtualSize(ofTransaction txid: String) throws -> UInt64? {
        if let shrincs { return shrincs.virtualSize(of: txid) }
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
    func broadcastRaw(
        _ raw: Data,
        expectedNetwork: BitcoinNetwork? = nil,
        fallbackServerURL: String? = nil
    ) async throws -> BroadcastOutcome {
        let turn = try await takeTurn()
        defer { endTurn(turn) }
        _ = try requireWallet()
        if let expectedNetwork, network != expectedNetwork {
            throw WalletError.notInitialized
        }
        let client = try requireClient()
        let transaction: Transaction
        do {
            transaction = try Transaction(transactionBytes: raw)
        } catch {
            throw WalletError.broadcastRejected
        }
        let txid = transaction.computeTxid().description

        var answer = try await hand(transaction, to: client)
        guard session == turn else { throw WalletError.notInitialized }
        if let expectedNetwork, network != expectedNetwork {
            throw WalletError.notInitialized
        }
        if case .unknown = answer, let fallbackServerURL {
            let fallbackClient = Self.makeClient(url: fallbackServerURL)
            if let fallbackAnswer = try? await Self.askServer({ Self.send(transaction, with: fallbackClient) }),
               case .accepted = fallbackAnswer {
                answer = .accepted
            }
            guard session == turn else { throw WalletError.notInitialized }
            if let expectedNetwork, network != expectedNetwork {
                throw WalletError.notInitialized
            }
        }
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
            estimates = try await Self.fetchFeeEstimates(
                from: targetURL,
                network: network,
                fallbackClient: activeClient
            )
        } catch let error as WalletError {
            throw error
        } catch {
            throw WalletError.serverUnreachable
        }
        guard session == turn else { throw WalletError.notInitialized }
        return estimates
    }

    /// Ephemeral session so Esplora queries never persist URL caches or cookies.
    private static let httpSession: URLSession = {
        let config = URLSessionConfiguration.ephemeral
        config.urlCache = nil
        config.httpCookieStorage = nil
        config.httpShouldSetCookies = false
        return URLSession(configuration: config)
    }()

    /// Maximum response size accepted from Esplora JSON endpoints so an
    /// oversized payload cannot exhaust memory.
    static let maximumHTTPResponseBytes = 2 * 1024 * 1024

    private static func fetch(_ url: URL) async throws -> (data: Data, statusCode: Int) {
        var request = URLRequest(url: url, timeoutInterval: 15)
        request.cachePolicy = .reloadIgnoringLocalCacheData
        let (bytes, response) = try await httpSession.bytes(for: request)
        guard let http = response as? HTTPURLResponse else { throw WalletError.serverUnreachable }
        let limit = maximumHTTPResponseBytes
        guard response.expectedContentLength <= Int64(limit) else {
            throw URLError(.dataLengthExceedsMaximum)
        }
        var data = Data()
        if response.expectedContentLength > 0 {
            data.reserveCapacity(Int(response.expectedContentLength))
        }
        for try await byte in bytes {
            data.append(byte)
            if data.count > limit {
                throw URLError(.dataLengthExceedsMaximum)
            }
        }
        return (data, http.statusCode)
    }

    private static func fetchFeeEstimates(
        from baseURL: String,
        network: BitcoinNetwork,
        fallbackClient: EsploraClient?
    ) async throws -> [UInt16: Double] {
        guard let estimatesURL = URL(string: baseURL + "/fee-estimates") else {
            throw WalletError.serverUnreachable
        }
        let response: (data: Data, statusCode: Int)
        do {
            response = try await fetch(estimatesURL)
        } catch let error as URLError where error.code == .appTransportSecurityRequiresSecureConnection {
            // Plain HTTP fallback via BDK's client is restricted to hosts that
            // satisfy the local/private-network or Regtest transport policy.
            guard ServerURLPolicy.allowsPlainHTTP(baseURL, network: network) else {
                throw error
            }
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
    /// this wallet, so it runs alongside syncs instead of queueing behind them.
    func recentBlocks() async throws -> [ChainBlock] {
        guard wallet != nil || shrincs != nil, let serverURL, let url = URL(string: serverURL + "/blocks") else {
            throw WalletError.notInitialized
        }
        let startedSession = session
        let blocks: [ChainBlock]
        do {
            let (data, statusCode) = try await Self.fetch(url)
            guard (200..<300).contains(statusCode) else { throw WalletError.serverUnreachable }
            blocks = try ChainBlock.decodeEsploraBlocks(data)
        } catch {
            throw WalletError.serverUnreachable
        }
        guard session == startedSession else { throw WalletError.notInitialized }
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
        if let shrincs {
            return await prepareShrincs(shrincs, address: address, amount: amount, rates: rates)
        }
        for speed in FeeSpeed.allCases {
            do {
                let send = try prepareOne(
                    address: address, amount: amount, satPerKwu: rates.satPerKwu(speed)
                )
                results[speed] = .success(send)
            } catch let error as WalletError {
                results[speed] = .failure(error)
            } catch {
                results[speed] = .failure(.preparationFailed)
            }
        }
        // Building reveals the change address; keep that across launches.
        try? persist()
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
            throw WalletError.address(.wrongNetwork(
                address: BitcoinRequestParser.addressNetwork(of: address), wallet: network
            ))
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
            throw Self.sendError(error, amount: amount)
        }

        do {
            let fee = try psbt.fee()
            guard try wallet.sign(psbt: psbt, signOptions: nil) else {
                throw WalletError.signingFailed
            }
            let transaction = try psbt.extractTx()
            let recipientAmount: UInt64
            switch amount {
            case .exact(let sats):
                recipientAmount = sats
            case .max:
                let scriptBytes = script.toBytes()
                recipientAmount = transaction.output()
                    .filter { $0.scriptPubkey.toBytes() == scriptBytes }
                    .reduce(UInt64(0)) { $0 + $1.value.toSat() }
            }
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

    private static func sendError(_ error: CreateTxError, amount: SendAmount) -> WalletError {
        switch error {
        case .InsufficientFunds, .CoinSelection, .NoUtxosSelected:
            .insufficientFunds
        case .OutputBelowDustLimit:
            // Everything the wallet has, less the fee, is too little to send:
            // the fee is what it cannot cover.
            amount == .max ? .insufficientFunds : .amountTooSmall
        default:
            .preparationFailed
        }
    }

    /// SHRINCSnet: one unsigned payment per speed, from one look at the
    /// chain. Signing waits for the one sent, so a review spends no counter.
    private func prepareShrincs(
        _ backend: ShrincsBackend, address: String, amount: SendAmount, rates: FeeRates
    ) async -> [FeeSpeed: Result<PreparedSend, WalletError>] {
        var results: [FeeSpeed: Result<PreparedSend, WalletError>] = [:]
        backend.prepared.removeAll()
        let canonical: String
        switch BitcoinRequestParser.checkAddress(address, network: network) {
        case .valid(let valid):
            canonical = valid
        case .wrongNetwork:
            let error = WalletError.address(.wrongNetwork(
                address: BitcoinRequestParser.addressNetwork(of: address), wallet: network
            ))
            for speed in FeeSpeed.allCases { results[speed] = .failure(error) }
            return results
        case .invalid:
            for speed in FeeSpeed.allCases { results[speed] = .failure(.address(.notBitcoinAddress)) }
            return results
        }
        guard let serverURL else {
            for speed in FeeSpeed.allCases { results[speed] = .failure(.notInitialized) }
            return results
        }
        let speeds = FeeSpeed.allCases
        let sats: UInt64? = if case .exact(let value) = amount { value } else { nil }
        let turn = session
        let account = backend.account
        let satPerVb = speeds.map { Double(rates.satPerKwu($0)) / 250 }
        // Coins a payment sent moments ago already spends are left alone,
        // even if the server does not list that payment yet.
        let avoid = backend.coinsToAvoid()
        let plans: [ShrincsPlan]
        do {
            guard !leftRunning.contains(serverURL) else { throw WalletError.serverUnreachable }
            plans = try await Self.askServer(within: shrincsDeadline(Self.syncDeadline, server: serverURL)) {
                try account.planBlocking(
                    to: canonical, sats: sats, satPerVb: satPerVb, server: serverURL, avoid: avoid
                )
            }
        } catch {
            for speed in speeds { results[speed] = .failure(.serverUnreachable) }
            return results
        }
        // The wallet was closed or replaced while the server was asked.
        guard session == turn, shrincs === backend else {
            for speed in speeds { results[speed] = .failure(.notInitialized) }
            return results
        }
        for (speed, plan) in zip(speeds, plans) {
            if let psbt = plan.psbt, let txid = plan.txid, let fee = plan.fee, let paid = plan.amount {
                let send = PreparedSend(id: UUID(), address: canonical, amount: paid, fee: fee, txid: txid)
                backend.prepared[send.id] = (psbt, send, plan.outputs)
                results[speed] = .success(send)
            } else {
                switch plan.error {
                case "insufficient_funds": results[speed] = .failure(.insufficientFunds)
                case "dust": results[speed] = .failure(amount == .max ? .insufficientFunds : .amountTooSmall)
                default: results[speed] = .failure(.preparationFailed)
                }
            }
        }
        return results
    }

    /// SHRINCSnet: signs the chosen payment through the SHRINCS leaf and hands
    /// it to the network, once.
    private func broadcastShrincs(_ backend: ShrincsBackend, id: UUID, turn: Int) async throws -> BroadcastOutcome {
        guard let entry = backend.prepared[id] else { throw WalletError.reviewExpired }
        backend.prepared.removeAll()
        let signed: ShrincsSigned
        do {
            signed = try await backend.account.sign(psbt: entry.psbt)
        } catch {
            throw WalletError.signingFailed
        }
        // The wallet was deleted or replaced while its payment was signed:
        // nothing is handed to the network for a wallet that is gone.
        guard session == turn, shrincs === backend else { throw WalletError.notInitialized }
        var answer = await ShrincsnetBroadcaster.shared.send(signed.raw)
        guard session == turn, shrincs === backend else { throw WalletError.notInitialized }
        if case .unknown = answer, let serverURL, await Self.serverHas(txid: signed.txid, server: serverURL) {
            answer = .accepted(txid: signed.txid)
        }
        guard session == turn, shrincs === backend else { throw WalletError.notInitialized }
        switch answer {
        case .rejected:
            // The signature was made, so its counter is spent.
            backend.noteSigning(signed.signing)
            throw WalletError.broadcastRejected
        case .accepted:
            backend.admit(signed, send: entry.send, outputs: entry.outputs)
            return .sent(txid: signed.txid)
        case .unknown:
            // It may have arrived: kept as pending, never sent twice.
            backend.admit(signed, send: entry.send, outputs: entry.outputs)
            return .unconfirmed(txid: signed.txid)
        }
    }

    /// Whether the server has a transaction, asked a few times over a few
    /// seconds: for a payment whose hand-over ended without a clear answer.
    /// The transaction itself is asked for, which a server answers only when
    /// it has it; its status alone is answered for any txid.
    private static func serverHas(txid: String, server: String) async -> Bool {
        guard let url = URL(string: server + "/tx/" + txid) else { return false }
        for attempt in 0..<3 {
            if attempt > 0 { try? await Task.sleep(for: .milliseconds(1500)) }
            if let answer = try? await fetch(url), answer.statusCode == 200 { return true }
        }
        return false
    }

    /// Drops the transactions built for a review that was closed.
    func discardPrepared() async {
        // In turn, so it never overtakes the review it follows.
        guard let turn = try? await takeTurn() else { return }
        defer { endTurn(turn) }
        prepared.removeAll()
        shrincs?.prepared.removeAll()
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
    func broadcast(id: UUID, fallbackServerURL: String? = nil) async throws -> BroadcastOutcome {
        let turn = try await takeTurn()
        defer { endTurn(turn) }
        if let shrincs { return try await broadcastShrincs(shrincs, id: id, turn: turn) }
        _ = try requireWallet()
        let client = try requireClient()
        guard let entry = prepared[id] else { throw WalletError.reviewExpired }
        prepared.removeAll()
        let transaction = entry.transaction
        let txid = entry.send.txid

        var answer = try await hand(transaction, to: client)
        // The wallet was deleted or replaced while its payment was on the
        // way. There is no wallet left to keep the payment in.
        guard session == turn else { throw WalletError.notInitialized }
        if case .unknown = answer, let fallbackServerURL {
            let fallbackClient = Self.makeClient(url: fallbackServerURL)
            if let fallbackAnswer = try? await Self.askServer({ Self.send(transaction, with: fallbackClient) }),
               case .accepted = fallbackAnswer {
                answer = .accepted
            }
            guard session == turn else { throw WalletError.notInitialized }
        }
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

    private enum BroadcastAnswer: Sendable { case accepted, rejected, unknown }

    /// Hands the transaction to the network, once, through its Esplora
    /// server. SHRINCSnet's payments never come here: `broadcastShrincs`
    /// hands them over, since its server does not take broadcasts.
    private func hand(_ transaction: Transaction, to client: EsploraClient) async throws -> BroadcastAnswer {
        try await Self.askServer { Self.send(transaction, with: client) }
    }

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

    enum BroadcastFailure: Equatable { case alreadyKnown, rejected, unknown }

    /// Only a definitive client-error refusal (4xx other than timeout or rate
    /// limit) proves the server rejected the transaction. HTTP 408 (timeout),
    /// 429 (rate limit), 5xx, and transport errors say nothing about whether
    /// it arrived.
    static func broadcastFailure(_ error: Error) -> BroadcastFailure {
        guard case EsploraError.HttpResponse(let status, let message) = error else { return .unknown }
        return broadcastFailure(status: status, message: message)
    }

    static func broadcastFailure(status: UInt16, message: String) -> BroadcastFailure {
        guard (400..<500).contains(status) else { return .unknown }
        if status == 408 || status == 429 { return .unknown }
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

        transactions.sort(by: WalletTransaction.isNewer)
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

/// Answers a continuation once: the first of the server's answer and the
/// deadline wins. When the deadline wins the call runs on; `leftRunning` is
/// told so, and told again when the call ends. Both are said under one lock,
/// so the second never comes before the first.
private final class AnswerOnce<Answer: Sendable>: @unchecked Sendable {
    private var continuation: CheckedContinuation<Answer, Error>?
    private var gaveUp = false
    private let leftRunning: (@Sendable (Bool) -> Void)?
    private let lock = NSLock()

    init(_ continuation: CheckedContinuation<Answer, Error>, leftRunning: (@Sendable (Bool) -> Void)?) {
        self.continuation = continuation
        self.leftRunning = leftRunning
    }

    var isWaiting: Bool { lock.withLock { continuation != nil } }

    /// The call has ended, with an answer or an error.
    func finish(with result: Result<Answer, Error>) {
        lock.lock()
        let waiting = continuation
        continuation = nil
        if gaveUp { leftRunning?(false) }
        lock.unlock()
        waiting?.resume(with: result)
    }

    /// The deadline has passed with the call still running.
    func giveUp() {
        lock.lock()
        let waiting = continuation
        continuation = nil
        if waiting != nil {
            gaveUp = true
            leftRunning?(true)
        }
        lock.unlock()
        waiting?.resume(throwing: WalletError.serverUnreachable)
    }
}

/// One round's deadline: its base wait, the addresses asked about so far,
/// and where the round is noted if it is given up on.
private struct RoundDeadline: Sendable {
    let base: Duration
    let asked: ScriptCount
    let leftRunning: @Sendable (Bool) -> Void

    /// Not the queue the blocking calls run on: a deadline must fire even
    /// when every thread of that one is waiting on a server.
    private static let clock = DispatchQueue(
        label: "com.swedishfrenchpress.felt.wallet-deadline", qos: .userInitiated
    )

    /// Gives up on the call once it has used its allowance. The allowance
    /// grows as the round moves on, so it is looked at again each time the
    /// one it had runs out.
    func watch<Answer>(_ answer: AnswerOnce<Answer>, since started: ContinuousClock.Instant = .now) {
        let allowed = WalletEngine.allowance(base: base, scripts: asked.count)
        let left = allowed - (ContinuousClock.now - started)
        guard left > .zero else {
            answer.giveUp()
            return
        }
        Self.clock.asyncAfter(deadline: .now() + left.timeInterval) {
            guard answer.isWaiting else { return }
            watch(answer, since: started)
        }
    }
}

/// Counts the addresses a round has asked the server about so far. BDK calls
/// it from its own threads as each address's turn comes.
private final class ScriptCount: FullScanScriptInspector, SyncScriptInspector, @unchecked Sendable {
    private let lock = NSLock()
    private var asked = 0

    var count: Int { lock.withLock { asked } }

    func inspect(keychain: KeychainKind, index: UInt32, script: Script) {
        lock.withLock { asked += 1 }
    }

    func inspect(script: Script, total: UInt64) {
        lock.withLock { asked += 1 }
    }
}

/// The servers a round is still running against after its deadline gave up
/// on it. A blocking call cannot be stopped, so it runs on until BDK's client
/// ends it. The wallet retries every few seconds while a server does not
/// answer: without this, a slow connection would pile such calls up, each
/// still pulling from the same server. While one runs, that server is not
/// asked again.
private final class RoundsLeftRunning: @unchecked Sendable {
    private let lock = NSLock()
    private var counts: [String: Int] = [:]

    func contains(_ server: String) -> Bool {
        lock.withLock { (counts[server] ?? 0) > 0 }
    }

    func note(_ server: String, running: Bool) {
        lock.withLock { counts[server] = max(0, (counts[server] ?? 0) + (running ? 1 : -1)) }
    }
}

private extension Duration {
    var timeInterval: TimeInterval {
        let (seconds, attoseconds) = components
        return TimeInterval(seconds) + TimeInterval(attoseconds) / 1e18
    }
}
