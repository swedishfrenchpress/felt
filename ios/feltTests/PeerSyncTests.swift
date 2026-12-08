import BitcoinDevKit
import XCTest
@testable import felt

final class PeerSyncTests: XCTestCase {

    // MARK: - PeerAddress parsing

    func testPeerAddressParsesIPv4IPv6AndHostnames() {
        XCTAssertEqual(
            PeerAddress.parse("127.0.0.1", defaultPort: 18444),
            PeerAddress(host: "127.0.0.1", port: 18444)
        )
        XCTAssertEqual(
            PeerAddress.parse("127.0.0.1:18444", defaultPort: 8333),
            PeerAddress(host: "127.0.0.1", port: 18444)
        )
        XCTAssertEqual(
            PeerAddress.parse("  192.168.1.10:8333 \n", defaultPort: 38333),
            PeerAddress(host: "192.168.1.10", port: 8333)
        )
        XCTAssertEqual(
            PeerAddress.parse("[::1]:8333", defaultPort: 18444),
            PeerAddress(host: "::1", port: 8333)
        )
        XCTAssertEqual(
            PeerAddress.parse("::1", defaultPort: 38333),
            PeerAddress(host: "::1", port: 38333)
        )
        XCTAssertEqual(
            PeerAddress.parse("umbrel.local", defaultPort: 8333),
            PeerAddress(host: "umbrel.local", port: 8333)
        )
        XCTAssertEqual(
            PeerAddress.parse("umbrel.local:38333", defaultPort: 8333),
            PeerAddress(host: "umbrel.local", port: 38333)
        )
        XCTAssertEqual(PeerAddress(host: "::1", port: 8333).description, "[::1]:8333")
        XCTAssertEqual(PeerAddress(host: "127.0.0.1", port: 18444).description, "127.0.0.1:18444")
    }

    func testPeerAddressRejectsInvalidInputs() {
        XCTAssertNil(PeerAddress.parse("", defaultPort: 8333))
        XCTAssertNil(PeerAddress.parse("   ", defaultPort: 8333))
        XCTAssertNil(PeerAddress.parse("http://127.0.0.1:8333", defaultPort: 8333))
        XCTAssertNil(PeerAddress.parse("127.0.0.1/api", defaultPort: 8333))
        XCTAssertNil(PeerAddress.parse("127.0.0.1:0", defaultPort: 8333))
        XCTAssertNil(PeerAddress.parse("127.0.0.1:70000", defaultPort: 8333))
        XCTAssertNil(PeerAddress.parse("127.0.0.1:abc", defaultPort: 8333))
        XCTAssertNil(PeerAddress.parse("[::1", defaultPort: 8333))
        XCTAssertNil(PeerAddress.parse("[not-ipv6]:8333", defaultPort: 8333))
        XCTAssertNil(PeerAddress.parse("bad host:8333", defaultPort: 8333))
    }

    // MARK: - BitcoinNetwork per-network defaults (mainnet, signet, regtest)

    func testNetworkDefaultsCoverMainnetSignetAndRegtest() {
        XCTAssertEqual(BitcoinNetwork.bitcoin.defaultPeerPort, 8333)
        XCTAssertNil(BitcoinNetwork.bitcoin.defaultPeer)
        XCTAssertEqual(BitcoinNetwork.bitcoin.genesisHash, "000000000019d6689c085ae165831e934ff763ae46a2a6c172b3f1b60a8ce26f")

        XCTAssertEqual(BitcoinNetwork.signet.defaultPeerPort, 38333)
        XCTAssertNil(BitcoinNetwork.signet.defaultPeer)
        XCTAssertEqual(BitcoinNetwork.signet.genesisHash, "00000008819873e925422c1ff0f99f7cc9bbb232af63a077a480a3633bee1ef6")

        XCTAssertEqual(BitcoinNetwork.regtest.defaultPeerPort, 18444)
        XCTAssertEqual(BitcoinNetwork.regtest.defaultPeer, PeerAddress(host: "127.0.0.1", port: 18444))
        XCTAssertEqual(BitcoinNetwork.regtest.genesisHash, "0f9188f13cb7b2c71f2a335e3a4fc328bf5beb436012afca590b1a11466e2206")
    }

    // MARK: - SyncPlan decisions

    func testScanStartTableAcrossAllNetworks() {
        let now = Date(timeIntervalSince1970: 1_800_000_000)
        let recent = now.addingTimeInterval(-3600)
        let stale = now.addingTimeInterval(-(8 * 24 * 60 * 60))

        // Synced store, recent tip -> steady sync without partial saves
        XCTAssertEqual(
            SyncPlan.scanStart(network: .bitcoin, hasChainState: true, needsFullScan: false, bornAt: nil, lastTipAt: recent, now: now),
            .sync(emitEvery: nil)
        )
        // Synced store, stale tip (>7d) -> sync with partial saves
        XCTAssertEqual(
            SyncPlan.scanStart(network: .bitcoin, hasChainState: true, needsFullScan: false, bornAt: nil, lastTipAt: stale, now: now),
            .sync(emitEvery: SyncPlan.partialSaveInterval)
        )
        // Synced store, unknown lastTipAt (e.g. switched from Server) -> partial saves on
        XCTAssertEqual(
            SyncPlan.scanStart(network: .bitcoin, hasChainState: true, needsFullScan: false, bornAt: nil, lastTipAt: nil, now: now),
            .sync(emitEvery: SyncPlan.partialSaveInterval)
        )
        // Interrupted recovery (has chain state + needsFullScan) -> resume via .sync with partial saves
        XCTAssertEqual(
            SyncPlan.scanStart(network: .bitcoin, hasChainState: true, needsFullScan: true, bornAt: nil, lastTipAt: nil, now: now),
            .sync(emitEvery: SyncPlan.partialSaveInterval)
        )
        // Fresh wallet on Bitcoin/Signet -> probe birthday anchor
        XCTAssertEqual(
            SyncPlan.scanStart(network: .bitcoin, hasChainState: false, needsFullScan: false, bornAt: recent, lastTipAt: nil, now: now),
            .probeThenRecovery(bornAt: recent, emitEvery: SyncPlan.partialSaveInterval)
        )
        XCTAssertEqual(
            SyncPlan.scanStart(network: .signet, hasChainState: false, needsFullScan: false, bornAt: recent, lastTipAt: nil, now: now),
            .probeThenRecovery(bornAt: recent, emitEvery: SyncPlan.partialSaveInterval)
        )
        // Fresh wallet on Regtest -> genesis directly (no probe needed)
        XCTAssertEqual(
            SyncPlan.scanStart(network: .regtest, hasChainState: false, needsFullScan: false, bornAt: recent, lastTipAt: nil, now: now),
            .recoveryGenesis(emitEvery: SyncPlan.partialSaveInterval)
        )
        // Restored seed -> SegWit on Bitcoin, genesis on Signet & Regtest
        XCTAssertEqual(
            SyncPlan.scanStart(network: .bitcoin, hasChainState: false, needsFullScan: true, bornAt: nil, lastTipAt: nil, now: now),
            .recoverySegwit(emitEvery: SyncPlan.partialSaveInterval)
        )
        XCTAssertEqual(
            SyncPlan.scanStart(network: .signet, hasChainState: false, needsFullScan: true, bornAt: nil, lastTipAt: nil, now: now),
            .recoveryGenesis(emitEvery: SyncPlan.partialSaveInterval)
        )
        XCTAssertEqual(
            SyncPlan.scanStart(network: .regtest, hasChainState: false, needsFullScan: true, bornAt: nil, lastTipAt: nil, now: now),
            .recoveryGenesis(emitEvery: SyncPlan.partialSaveInterval)
        )
    }

    func testBirthdayAnchorFormulaAndClamping() {
        let now = Date(timeIntervalSince1970: 1_800_000_000)
        // Just created: rewind by 144 safety blocks
        XCTAssertEqual(SyncPlan.birthdayAnchorHeight(tipHeight: 900_000, bornAt: now, now: now), 899_856)
        // 10 hours old: ceil(1.1 * 36000 / 600) + 144 = 66 + 144 = 210
        let tenHoursAgo = now.addingTimeInterval(-36_000)
        XCTAssertEqual(SyncPlan.birthdayAnchorHeight(tipHeight: 900_000, bornAt: tenHoursAgo, now: now), 899_790)
        // Very low tip clamps cleanly to 0
        XCTAssertEqual(SyncPlan.birthdayAnchorHeight(tipHeight: 100, bornAt: tenHoursAgo, now: now), 0)
    }

    func testHandOverRule() {
        // Never hand over while store is at genesis (0) or before any header/update.
        XCTAssertFalse(SyncPlan.shouldHandOverToSteadySync(walletTip: 0, highestHeader: 900_000, hasReceivedHeader: true, hasAppliedUpdate: true, secondsSinceLastActivity: 120))
        XCTAssertFalse(SyncPlan.shouldHandOverToSteadySync(walletTip: 1000, highestHeader: 1000, hasReceivedHeader: false, hasAppliedUpdate: false, secondsSinceLastActivity: 120))
        // Already at tip with no new header, once an update landed and idle >= 30s -> hand over.
        XCTAssertTrue(SyncPlan.shouldHandOverToSteadySync(walletTip: 1000, highestHeader: 0, hasReceivedHeader: false, hasAppliedUpdate: true, secondsSinceLastActivity: 30))
        XCTAssertFalse(SyncPlan.shouldHandOverToSteadySync(walletTip: 1000, highestHeader: 2000, hasReceivedHeader: true, hasAppliedUpdate: false, secondsSinceLastActivity: 10))
        // Early header during initial download with no update yet must NOT
        // drop partial saves before filters start arriving.
        XCTAssertFalse(SyncPlan.shouldHandOverToSteadySync(walletTip: 1500, highestHeader: 2000, hasReceivedHeader: true, hasAppliedUpdate: false, secondsSinceLastActivity: 0))
        // Once an update landed (or activity went quiet for 30s) within 500
        // blocks of tip -> hand over to steady sync.
        XCTAssertTrue(SyncPlan.shouldHandOverToSteadySync(walletTip: 1500, highestHeader: 2000, hasReceivedHeader: true, hasAppliedUpdate: true, secondsSinceLastActivity: 0))
        XCTAssertTrue(SyncPlan.shouldHandOverToSteadySync(walletTip: 1500, highestHeader: 2000, hasReceivedHeader: true, hasAppliedUpdate: false, secondsSinceLastActivity: 30))
        // A 30 s stall while still >500 blocks behind must NOT drop partial saves.
        XCTAssertFalse(SyncPlan.shouldHandOverToSteadySync(walletTip: 1000, highestHeader: 2000, hasReceivedHeader: true, hasAppliedUpdate: true, secondsSinceLastActivity: 30))
    }

    func testApplyRelayFloor() {
        let base = FeeRates(fast: 5, normal: 2, slow: 1)
        XCTAssertEqual(SyncPlan.applyRelayFloor(to: base, minRelaySatPerVb: nil), base)
        XCTAssertEqual(SyncPlan.applyRelayFloor(to: base, minRelaySatPerVb: 1), base)
        XCTAssertEqual(
            SyncPlan.applyRelayFloor(to: base, minRelaySatPerVb: 3),
            FeeRates(fast: 5, normal: 3, slow: 3)
        )
        XCTAssertEqual(
            SyncPlan.applyRelayFloor(to: base, minRelaySatPerVb: 10),
            FeeRates(fast: 10, normal: 10, slow: 10)
        )
    }

    func testSyncStatusHomeNoticeUsesPlainLanguageAndNoMiddleDots() {
        XCTAssertNil(SyncStatus.idle.homeNotice)
        XCTAssertNil(SyncStatus.connecting.homeNotice)
        XCTAssertNil(SyncStatus.upToDate.homeNotice)
        XCTAssertEqual(
            SyncStatus.scanning(percent: 42, isInitialRecovery: true).homeNotice?.text,
            "Looking for your bitcoin, 42%"
        )
        XCTAssertEqual(
            SyncStatus.scanning(percent: 42, isInitialRecovery: false).homeNotice?.text,
            "Catching up, 42%"
        )
        XCTAssertEqual(
            SyncStatus.unreachable(customNode: false).homeNotice?.text,
            "Couldn't reach the Bitcoin network"
        )
        XCTAssertEqual(
            SyncStatus.unreachable(customNode: true).homeNotice?.text,
            "Couldn't reach your node"
        )
        XCTAssertEqual(SyncStatus.connecting.connectionSummary, "Connecting…")
        XCTAssertEqual(SyncStatus.upToDate.connectionSummary, "Connected")
    }

    // MARK: - Settings per-network isolation

    func testSettingsStoreIsolatesSyncBackendAndPeerPerNetwork() {
        let store = SettingsStore(storage: InMemoryStorage())
        XCTAssertEqual(store.syncBackend(network: .bitcoin), .server)
        XCTAssertEqual(store.syncBackend(network: .signet), .server)
        XCTAssertEqual(store.syncBackend(network: .regtest), .server)

        store.setSyncBackendMode(.peers, network: .regtest)
        store.setPeerAddress("127.0.0.1:18444", network: .regtest)

        XCTAssertEqual(store.syncBackend(network: .bitcoin), .server)
        XCTAssertEqual(store.syncBackend(network: .signet), .server)
        XCTAssertEqual(
            store.syncBackend(network: .regtest),
            .peers(PeerAddress(host: "127.0.0.1", port: 18444))
        )

        // Switching back to Server preserves the saved peer address.
        store.setSyncBackendMode(.server, network: .regtest)
        XCTAssertEqual(store.syncBackend(network: .regtest), .server)
        XCTAssertEqual(store.peerAddress(network: .regtest), "127.0.0.1:18444")
    }

    // MARK: - WalletEngine + FakePeerSyncLink lifecycle

    func testCloseDoesNotBlockOnHangingPeerUpdateAndShutsDownOnce() async throws {
        let link = FakePeerSyncLink(connected: true)
        let factory = FakePeerSyncFactory(link: link)
        let engine = WalletEngine(peerFactory: factory)

        _ = try await engine.open(
            mnemonic: TestWallet.mnemonic,
            network: .regtest,
            storage: .inMemory,
            serverURL: "http://127.0.0.1:1",
            backend: .peers(nil)
        )

        let catchUpTask = Task {
            try await engine.catchUp(needsFullScan: false, bornAt: nil, lastTipAt: nil, timeoutSeconds: 5)
        }
        await link.waitUntilUpdateEntered()

        let start = Date()
        await engine.close()
        XCTAssertLessThan(Date().timeIntervalSince(start), 2.0)
        XCTAssertEqual(link.shutdownCount, 1)

        catchUpTask.cancel()
        _ = try? await catchUpTask.value
    }

    func testBroadcastUnderPrivateThrowsBeforeDiscardingPreparedWhenOffline() async throws {
        let link = FakePeerSyncLink(connected: false)
        let factory = FakePeerSyncFactory(link: link)
        let engine = WalletEngine(peerFactory: factory)

        _ = try await engine.open(
            mnemonic: TestWallet.mnemonic,
            network: .regtest,
            storage: .inMemory,
            serverURL: "http://127.0.0.1:1",
            backend: .peers(nil)
        )
        let changeScript = try await engine.scriptForTesting(change: true, index: 0)
        try await engine.admitForTesting(
            transactionBytes: TestWallet.transaction(paying: 50_000, to: changeScript, seed: 2)
        )
        let destination = try await engine.receiveAddress().address
        let prepared = await engine.prepare(
            address: destination,
            amount: .exact(10_000),
            rates: FeeRates(fast: 5, normal: 2, slow: 1)
        )
        let send = try XCTUnwrap(prepared[.normal]?.get())

        // Start the peer link so `FakePeerSyncLink(connected: false)` is installed.
        _ = try? await engine.catchUp(needsFullScan: false, bornAt: nil, lastTipAt: nil, timeoutSeconds: 0.2)
        XCTAssertEqual(factory.startCount, 1)

        // Offline: must throw .networkUnreachable AND keep `prepared` intact.
        do {
            _ = try await engine.broadcast(id: send.id)
            XCTFail("Expected broadcast to fail while offline")
        } catch {
            XCTAssertEqual(error as? WalletError, .networkUnreachable)
        }

        // Retry still finds the prepared transaction (throws .networkUnreachable,
        // NOT .reviewExpired).
        do {
            _ = try await engine.broadcast(id: send.id)
            XCTFail("Expected second broadcast attempt to still see prepared transaction")
        } catch {
            XCTAssertEqual(error as? WalletError, .networkUnreachable)
        }

        await engine.close()
    }

    func testSetBackendToServerShutsDownPeerLinkWithoutClosingWallet() async throws {
        let link = FakePeerSyncLink(connected: true)
        let factory = FakePeerSyncFactory(link: link)
        let engine = WalletEngine(peerFactory: factory)

        _ = try await engine.open(
            mnemonic: TestWallet.mnemonic,
            network: .regtest,
            storage: .inMemory,
            serverURL: "http://127.0.0.1:1",
            backend: .peers(nil)
        )
        _ = try await engine.catchUp(needsFullScan: false, bornAt: nil, lastTipAt: nil, timeoutSeconds: 1)
        XCTAssertEqual(link.shutdownCount, 0)

        await engine.setBackend(.server)
        XCTAssertEqual(link.shutdownCount, 1)
        // Wallet remains open and readable after switching backend.
        _ = try await engine.snapshot()
        await engine.close()
    }

    func testSinglePeerRejectionDoesNotEvictRecentlySentTransaction() async throws {
        let link = FakePeerSyncLink(connected: true)
        let factory = FakePeerSyncFactory(link: link)
        let engine = WalletEngine(peerFactory: factory)

        _ = try await engine.open(
            mnemonic: TestWallet.mnemonic,
            network: .regtest,
            storage: .inMemory,
            serverURL: "http://127.0.0.1:1",
            backend: .peers(nil)
        )
        let changeScript = try await engine.scriptForTesting(change: true, index: 0)
        try await engine.admitForTesting(
            transactionBytes: TestWallet.transaction(paying: 50_000, to: changeScript, seed: 3)
        )
        _ = try await engine.catchUp(needsFullScan: false, bornAt: nil, lastTipAt: nil, timeoutSeconds: 1)

        let destination = try await engine.receiveAddress().address
        let prepared = await engine.prepare(
            address: destination,
            amount: .exact(10_000),
            rates: FeeRates(fast: 5, normal: 2, slow: 1)
        )
        let send = try XCTUnwrap(prepared[.normal]?.get())
        let outcome = try await engine.broadcast(id: send.id)
        XCTAssertEqual(outcome, .sent(txid: send.txid))

        let wtxid = try XCTUnwrap(link.lastBroadcastWtxid)
        link.emit(.transactionRejected(wtxid: wtxid))
        try await Task.sleep(for: .milliseconds(150))

        // Single-peer rejection must NOT drop the pending payment (another peer
        // may have relayed it, and dropping it risks double-spending its inputs).
        let txs = try await engine.snapshot().transactions
        XCTAssertTrue(txs.contains(where: { $0.id == send.txid }))
        await engine.close()
    }

    func testSyncAddressUnderPrivateNeverContactsEsplora() async throws {
        let server = try FakeEsploraServer()
        defer { server.stop() }
        let engine = WalletEngine(peerFactory: FakePeerSyncFactory(link: FakePeerSyncLink(connected: true)))

        _ = try await engine.open(
            mnemonic: TestWallet.mnemonic,
            network: .regtest,
            storage: .inMemory,
            serverURL: server.url,
            backend: .peers(nil)
        )
        let address = try await engine.receiveAddress()
        _ = try await engine.syncAddress(index: address.index)

        XCTAssertTrue(server.requests.isEmpty)
        await engine.close()
    }
}

// MARK: - Fakes

private final class FakePeerSyncFactory: PeerSyncFactory, @unchecked Sendable {
    let link: FakePeerSyncLink
    var connectResult: PeerConnectionCheck = .connected
    private let lock = NSLock()
    private var _startCount = 0

    var startCount: Int {
        lock.withLock { _startCount }
    }

    init(link: FakePeerSyncLink) {
        self.link = link
    }

    func prepareStart(
        network: BitcoinNetwork,
        peer: PeerAddress?,
        scanStart: PeerScanStart
    ) async throws -> PreparedPeerStart {
        PreparedPeerStart()
    }

    func buildAndRun(wallet: Wallet, prepared: PreparedPeerStart) -> any PeerSyncLink {
        lock.withLock { _startCount += 1 }
        return link
    }

    func canConnect(
        peer: PeerAddress,
        network: BitcoinNetwork,
        anchor: BlockId?,
        timeoutSeconds: TimeInterval
    ) async -> PeerConnectionCheck {
        connectResult
    }
}

private final class FakePeerSyncLink: PeerSyncLink, @unchecked Sendable {
    let coveredExternalIndex: UInt32 = 25
    let coveredInternalIndex: UInt32 = 25
    let events: AsyncStream<PeerEvent>

    private let continuation: AsyncStream<PeerEvent>.Continuation
    private let lock = NSLock()
    private var running = true
    private var connected: Bool
    private var _shutdownCount = 0
    private var _lastBroadcastWtxid: String?
    private var updateWaiters: [CheckedContinuation<Update, Error>] = []
    private var enteredUpdate = false
    private var enteredUpdateWaiters: [CheckedContinuation<Void, Never>] = []

    var shutdownCount: Int { lock.withLock { _shutdownCount } }
    var lastBroadcastWtxid: String? { lock.withLock { _lastBroadcastWtxid } }

    init(connected: Bool) {
        self.connected = connected
        let (stream, cont) = AsyncStream<PeerEvent>.makeStream()
        self.events = stream
        self.continuation = cont
    }

    func waitUntilUpdateEntered() async {
        await withCheckedContinuation { cont in
            let alreadyEntered = lock.withLock { () -> Bool in
                if enteredUpdate { return true }
                enteredUpdateWaiters.append(cont)
                return false
            }
            if alreadyEntered {
                cont.resume()
            }
        }
    }

    func emit(_ event: PeerEvent) {
        continuation.yield(event)
    }

    func update() async throws -> Update {
        try await withCheckedThrowingContinuation { cont in
            let (stopped, entryWaiters) = lock.withLock { () -> (Bool, [CheckedContinuation<Void, Never>]) in
                enteredUpdate = true
                let entryWaiters = enteredUpdateWaiters
                enteredUpdateWaiters.removeAll()
                if !running { return (true, entryWaiters) }
                updateWaiters.append(cont)
                return (false, entryWaiters)
            }
            for waiter in entryWaiters {
                waiter.resume()
            }
            if stopped {
                cont.resume(throwing: CbfError.NodeStopped)
            }
        }
    }

    func broadcast(transaction: Transaction) async throws -> String {
        let wtxid = transaction.computeWtxid().description
        lock.withLock { _lastBroadcastWtxid = wtxid }
        return wtxid
    }

    func minBroadcastFeerateSatPerVb() async -> Double? { 1.0 }

    func hasConnectedPeers() async -> Bool {
        lock.withLock { running && connected }
    }

    func isRunning() -> Bool {
        lock.withLock { running }
    }

    func shutdown() {
        let waiters = lock.withLock { () -> [CheckedContinuation<Update, Error>] in
            _shutdownCount += 1
            running = false
            let pending = updateWaiters
            updateWaiters.removeAll()
            return pending
        }
        for waiter in waiters {
            waiter.resume(throwing: CbfError.NodeStopped)
        }
        continuation.finish()
    }
}
