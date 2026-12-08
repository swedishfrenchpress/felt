import BitcoinDevKit
import Foundation

/// Outcome of validating a user-supplied custom Bitcoin node before saving it.
enum PeerConnectionCheck: Equatable, Sendable {
    /// Peer completed handshake and served compact block filter headers.
    case connected
    /// Peer answered, but does not advertise compact block filters (`peerblockfilters`).
    case noCompactFilters
    /// Peer could not be reached or timed out.
    case unreachable
}

/// High-level events emitted by a running Kyoto peer link for progress display,
/// liveness tracking, and rejection handling. Never leaks Kyoto types outside
/// this file.
enum PeerEvent: Equatable, Sendable {
    case connected
    case activity
    case headerHeight(UInt32)
    case filterHeight(UInt32)
    case transactionRejected(wtxid: String)
    case peerProblem
}

/// Resolved off-actor inputs for synchronously building a Kyoto node on the
/// `WalletEngine` actor (so `Wallet` is never touched off-actor).
struct PreparedPeerStart: @unchecked Sendable {
    fileprivate let resolvedPeer: Peer?
    fileprivate let scanType: ScanType
    fileprivate let emitEvery: UInt32?
    /// Known starting block height for recovery progress percentage (`nil`
    /// means use the wallet's current checkpoint height).
    let startHeightHint: UInt32?

    init(startHeightHint: UInt32? = nil) {
        self.resolvedPeer = nil
        self.scanType = .sync
        self.emitEvery = nil
        self.startHeightHint = startHeightHint
    }

    fileprivate init(
        resolvedPeer: Peer?,
        scanType: ScanType,
        emitEvery: UInt32?,
        startHeightHint: UInt32?
    ) {
        self.resolvedPeer = resolvedPeer
        self.scanType = scanType
        self.emitEvery = emitEvery
        self.startHeightHint = startHeightHint
    }
}

/// Abstraction over a single running Kyoto `CbfClient` / `CbfNode` pair,
/// allowing `WalletEngine` to be unit-tested offline with a fake link.
protocol PeerSyncLink: AnyObject, Sendable {
    /// Highest external / internal script indices covered when the node was built
    /// (revealed index + BDK lookahead). Used to detect lookahead exhaustion.
    var coveredExternalIndex: UInt32 { get }
    var coveredInternalIndex: UInt32 { get }

    func update() async throws -> Update
    var events: AsyncStream<PeerEvent> { get }
    func broadcast(transaction: Transaction) async throws -> String
    func minBroadcastFeerateSatPerVb() async -> Double?
    func hasConnectedPeers() async -> Bool
    func isRunning() -> Bool
    func shutdown()
}

/// Factory for creating `PeerSyncLink` instances and probing peers/headers.
/// The only file in the app that names `CbfBuilder`, `CbfClient`, `CbfNode`,
/// `ScanType`, `RecoveryPoint`, `Peer`, `IpAddress`, `Info`, or `Warning`.
protocol PeerSyncFactory: Sendable {
    /// Off-actor async preparation (DNS resolution and optional birthday probe).
    func prepareStart(
        network: BitcoinNetwork,
        peer: PeerAddress?,
        scanStart: PeerScanStart
    ) async throws -> PreparedPeerStart

    /// Synchronous node construction on the `WalletEngine` actor.
    func buildAndRun(wallet: Wallet, prepared: PreparedPeerStart) -> any PeerSyncLink

    func canConnect(
        peer: PeerAddress,
        network: BitcoinNetwork,
        anchor: BlockId?,
        timeoutSeconds: TimeInterval
    ) async -> PeerConnectionCheck
}

/// Real Kyoto implementation backed by `bdk-swift` 3.2.0.
struct KyotoPeerSyncFactory: PeerSyncFactory {
    /// BDK's default lookahead copied by `CbfBuilder.build(wallet:)`.
    static let bdkLookahead: UInt32 = 25

    func prepareStart(
        network: BitcoinNetwork,
        peer: PeerAddress?,
        scanStart: PeerScanStart
    ) async throws -> PreparedPeerStart {
        let resolvedPeer = try await Self.resolvePeerIfNeeded(peer: peer, network: network)
        try Task.checkCancellation()

        let scanType: ScanType
        let emitEvery: UInt32?
        let startHeightHint: UInt32?
        switch scanStart {
        case .sync(let every):
            scanType = .sync
            emitEvery = every
            startHeightHint = nil
        case .recoverySegwit(let every):
            scanType = .recovery(checkpoint: .segwitActivation)
            emitEvery = every
            startHeightHint = 481_824
        case .recoveryGenesis(let every):
            scanType = .recovery(checkpoint: .genesisBlock)
            emitEvery = every
            startHeightHint = 0
        case .probeThenRecovery(let bornAt, let every):
            // Never silently fall back to a 2017 SegWit scan on a brand-new
            // wallet when offline: fail cleanly so the next sync retries.
            guard let anchor = try await Self.probeBirthdayAnchor(
                network: network,
                resolvedPeer: resolvedPeer,
                bornAt: bornAt
            ) else {
                throw WalletError.networkUnreachable
            }
            scanType = .recovery(checkpoint: .other(birthday: anchor))
            emitEvery = every
            startHeightHint = anchor.height
        }

        return PreparedPeerStart(
            resolvedPeer: resolvedPeer,
            scanType: scanType,
            emitEvery: emitEvery,
            startHeightHint: startHeightHint
        )
    }

    func buildAndRun(wallet: Wallet, prepared: PreparedPeerStart) -> any PeerSyncLink {
        var builder = CbfBuilder()
            .scanType(scanType: prepared.scanType)
            .configureTimeoutMillis(handshake: 5_000, response: 15_000)

        if let emitEvery = prepared.emitEvery {
            builder = builder.emitUpdateEveryNBlocks(blocks: emitEvery)
        }

        if let resolvedPeer = prepared.resolvedPeer {
            builder = builder
                .connections(connections: 1)
                .peers(peers: [resolvedPeer])
                .onlyConfiguredPeers()
        } else {
            builder = builder.connections(connections: 2)
        }

        let coveredExternal = wallet.nextDerivationIndex(keychain: .external) + Self.bdkLookahead
        let coveredInternal = wallet.nextDerivationIndex(keychain: .internal) + Self.bdkLookahead

        let components = builder.build(wallet: wallet)
        components.node.run()
        return KyotoPeerLink(
            client: components.client,
            coveredExternalIndex: coveredExternal,
            coveredInternalIndex: coveredInternal
        )
    }

    /// Verifies that a custom peer completes a Bitcoin P2P handshake on
    /// `network` AND actually serves compact block filters (`cfHeadersAdded` /
    /// `filterAdded`) rather than emitting `Warning.noCompactFilters`.
    func canConnect(
        peer: PeerAddress,
        network: BitcoinNetwork,
        anchor: BlockId?,
        timeoutSeconds: TimeInterval = 20
    ) async -> PeerConnectionCheck {
        guard let resolvedPeer = try? await Self.resolvePeerIfNeeded(peer: peer, network: network) else {
            return .unreachable
        }
        guard !Task.isCancelled, let throwaway = Self.makeThrowawayWallet(network: network) else {
            return .unreachable
        }

        // Anchor at the wallet's latest checkpoint when available so header sync
        // is short and filter-header negotiation starts promptly.
        let probeCheckpoint: RecoveryPoint
        if let anchor, anchor.height > 0 {
            probeCheckpoint = .other(birthday: anchor)
        } else {
            probeCheckpoint = network == .bitcoin ? .taprootActivation : .genesisBlock
        }
        let components = CbfBuilder()
            .scanType(scanType: .recovery(checkpoint: probeCheckpoint))
            .connections(connections: 1)
            .peers(peers: [resolvedPeer])
            .onlyConfiguredPeers()
            .configureTimeoutMillis(handshake: 5_000, response: 10_000)
            .build(wallet: throwaway)

        components.node.run()
        let client = components.client
        defer { try? client.shutdown() }

        return await withTaskCancellationHandler {
            await withCheckedContinuation { continuation in
                let gate = PeerOnceContinuation(continuation)
                let handshake = PeerFlag()
                let timeoutTask = Task.detached { [client] in
                    try? await Task.sleep(for: .seconds(timeoutSeconds))
                    guard !Task.isCancelled else { return }
                    gate.resume(returning: .unreachable)
                    try? client.shutdown()
                }
                Task.detached { [client] in
                    while true {
                        do {
                            let info = try await client.nextInfo()
                            switch info {
                            case .connectionsMet, .newChainHeight:
                                handshake.mark()
                            case .cfHeadersAdded, .filterAdded:
                                timeoutTask.cancel()
                                // Resume BEFORE shutdown so the sibling warning
                                // reader catching `NodeStopped` cannot win.
                                gate.resume(returning: .connected)
                                return
                            default:
                                continue
                            }
                        } catch {
                            timeoutTask.cancel()
                            // With a single configured peer, Kyoto drops it and
                            // stops after header sync if it does not advertise
                            // compact block filters.
                            gate.resume(returning: handshake.isSet ? .noCompactFilters : .unreachable)
                            return
                        }
                    }
                }
                Task.detached { [client] in
                    while true {
                        do {
                            let warning = try await client.nextWarning()
                            switch warning {
                            case .noCompactFilters:
                                timeoutTask.cancel()
                                gate.resume(returning: .noCompactFilters)
                                return
                            case .couldNotConnect, .peerTimedOut:
                                timeoutTask.cancel()
                                gate.resume(returning: .unreachable)
                                return
                            default:
                                continue
                            }
                        } catch {
                            timeoutTask.cancel()
                            gate.resume(returning: handshake.isSet ? .noCompactFilters : .unreachable)
                            return
                        }
                    }
                }
            }
        } onCancel: {
            try? client.shutdown()
        }
    }

    // MARK: - Helpers

    /// Runs `.newWallet` on a throwaway in-memory wallet to fetch the header
    /// chain and select a conservative birthday `BlockId` for `bornAt`.
    private static func probeBirthdayAnchor(
        network: BitcoinNetwork,
        resolvedPeer: Peer?,
        bornAt: Date
    ) async throws -> BlockId? {
        guard !Task.isCancelled, let throwaway = makeThrowawayWallet(network: network) else { return nil }

        var builder = CbfBuilder()
            .scanType(scanType: .newWallet)
            .configureTimeoutMillis(handshake: 5_000, response: 15_000)

        if let resolvedPeer {
            builder = builder
                .connections(connections: 1)
                .peers(peers: [resolvedPeer])
                .onlyConfiguredPeers()
        } else {
            builder = builder.connections(connections: 2)
        }

        let components = builder.build(wallet: throwaway)
        components.node.run()
        let client = components.client
        defer { try? client.shutdown() }

        // Wait up to 45 s for header sync to reach the tip, shutting down
        // immediately if the parent task is cancelled.
        let update: Update? = await withTaskCancellationHandler {
            await withCheckedContinuation { continuation in
                let gate = PeerOnceContinuation(continuation)
                let timeoutTask = Task.detached { [client] in
                    try? await Task.sleep(for: .seconds(45))
                    guard !Task.isCancelled else { return }
                    try? client.shutdown()
                    gate.resume(returning: nil)
                }
                Task.detached { [client] in
                    let result = try? await client.update()
                    timeoutTask.cancel()
                    gate.resume(returning: result)
                }
            }
        } onCancel: {
            try? client.shutdown()
        }

        guard !Task.isCancelled, let update else { return nil }
        try? throwaway.applyUpdate(update: update)
        let tip = throwaway.latestCheckpoint()
        guard tip.height > 0 else { return nil }

        let targetHeight = SyncPlan.birthdayAnchorHeight(tipHeight: tip.height, bornAt: bornAt)
        let checkpoints = throwaway.checkpoints()
        let anchor = checkpoints
            .filter { $0.height <= targetHeight }
            .max { $0.height < $1.height }
            ?? checkpoints.min { $0.height < $1.height }
        return anchor
    }

    private static func resolvePeerIfNeeded(
        peer: PeerAddress?,
        network: BitcoinNetwork
    ) async throws -> Peer? {
        guard let effective = peer ?? network.defaultPeer else { return nil }
        let resolved: PeerAddress.ResolvedIP? = await Task.detached(priority: .userInitiated) {
            effective.resolve()
        }.value
        guard let resolved else { throw WalletError.networkUnreachable }

        let ip: IpAddress
        switch resolved {
        case .v4(let q1, let q2, let q3, let q4):
            ip = IpAddress.fromIpv4(q1: q1, q2: q2, q3: q3, q4: q4)
        case .v6(let a, let b, let c, let d, let e, let f, let g, let h):
            ip = IpAddress.fromIpv6(a: a, b: b, c: c, d: d, e: e, f: f, g: g, h: h)
        }
        return Peer(address: ip, port: effective.port, v2Transport: false)
    }

    private static func makeThrowawayWallet(network: BitcoinNetwork) -> Wallet? {
        guard let persister = try? Persister.newInMemory() else { return nil }
        let mnemonic = Mnemonic(wordCount: .words12)
        let secret = DescriptorSecretKey(
            networkKind: network.networkKind,
            mnemonic: mnemonic,
            password: nil
        )
        let external = Descriptor.newBip84(
            secretKey: secret, keychainKind: .external, networkKind: network.networkKind
        )
        let change = Descriptor.newBip84(
            secretKey: secret, keychainKind: .internal, networkKind: network.networkKind
        )
        return try? Wallet(
            descriptor: external,
            changeDescriptor: change,
            network: network.bdkNetwork,
            persister: persister
        )
    }
}

/// Wraps one `CbfClient`, merging `nextInfo()` and `nextWarning()` into a single
/// `AsyncStream<PeerEvent>` and ensuring `shutdown()` is idempotent.
private final class KyotoPeerLink: PeerSyncLink, @unchecked Sendable {
    let coveredExternalIndex: UInt32
    let coveredInternalIndex: UInt32
    let events: AsyncStream<PeerEvent>

    private let client: CbfClient
    private let continuation: AsyncStream<PeerEvent>.Continuation
    private let lock = NSLock()
    private var didShutdown = false
    private var infoTask: Task<Void, Never>?
    private var warningTask: Task<Void, Never>?

    init(client: CbfClient, coveredExternalIndex: UInt32, coveredInternalIndex: UInt32) {
        self.client = client
        self.coveredExternalIndex = coveredExternalIndex
        self.coveredInternalIndex = coveredInternalIndex

        let (stream, streamContinuation) = AsyncStream<PeerEvent>.makeStream()
        self.events = stream
        self.continuation = streamContinuation

        self.infoTask = Task.detached { [client, streamContinuation] in
            while !Task.isCancelled {
                do {
                    let info = try await client.nextInfo()
                    switch info {
                    case .connectionsMet, .successfulHandshake:
                        streamContinuation.yield(.connected)
                    case .newChainHeight(let height):
                        streamContinuation.yield(.headerHeight(height))
                    case .filterAdded(let height):
                        streamContinuation.yield(.filterHeight(height))
                    case .cfHeadersAdded, .blockReceived:
                        // Advance liveness without regressing filter-scan percentage.
                        streamContinuation.yield(.activity)
                    }
                } catch {
                    break
                }
            }
            streamContinuation.finish()
        }

        self.warningTask = Task.detached { [client, streamContinuation] in
            while !Task.isCancelled {
                do {
                    let warning = try await client.nextWarning()
                    switch warning {
                    case .transactionRejected(let wtxid, _):
                        streamContinuation.yield(.transactionRejected(wtxid: wtxid))
                    case .couldNotConnect, .peerTimedOut, .noCompactFilters, .requestFailed:
                        streamContinuation.yield(.peerProblem)
                    case .needConnections, .potentialStaleTip,
                         .unsolicitedMessage, .evaluatingFork, .unexpectedSyncError:
                        continue
                    }
                } catch {
                    break
                }
            }
        }
    }

    deinit {
        shutdown()
    }

    func update() async throws -> Update {
        try await client.update()
    }

    func broadcast(transaction: Transaction) async throws -> String {
        let wtxid = try await client.broadcast(transaction: transaction)
        return wtxid.description
    }

    func minBroadcastFeerateSatPerVb() async -> Double? {
        guard let rate = try? await client.minBroadcastFeerate() else { return nil }
        return Double(rate.toSatPerVbCeil())
    }

    func hasConnectedPeers() async -> Bool {
        guard let peers = try? await client.peerInfo() else { return false }
        return !peers.isEmpty
    }

    func isRunning() -> Bool {
        client.isRunning()
    }

    func shutdown() {
        let shouldStop = lock.withLock { () -> Bool in
            guard !didShutdown else { return false }
            didShutdown = true
            return true
        }
        if shouldStop {
            try? client.shutdown()
            infoTask?.cancel()
            warningTask?.cancel()
            continuation.finish()
        }
    }
}

/// Resumes a `CheckedContinuation` at most once across racing detached tasks.
private final class PeerOnceContinuation<T: Sendable>: @unchecked Sendable {
    private let lock = NSLock()
    private var continuation: CheckedContinuation<T, Never>?

    init(_ continuation: CheckedContinuation<T, Never>) {
        self.continuation = continuation
    }

    func resume(returning value: T) {
        let pending = lock.withLock { () -> CheckedContinuation<T, Never>? in
            let current = continuation
            continuation = nil
            return current
        }
        pending?.resume(returning: value)
    }
}

private final class PeerFlag: @unchecked Sendable {
    private let lock = NSLock()
    private var flag = false

    var isSet: Bool { lock.withLock { flag } }

    func mark() {
        lock.withLock { flag = true }
    }
}
