import CryptoKit
import XCTest
@testable import felt

/// The engine against a server on a local port: what it does while the server
/// is slow to answer, and what it does with an answer that arrives after the
/// wallet that asked was closed or deleted.
final class WalletEngineServerTests: XCTestCase {
    private static let rates = FeeRates(fast: 5, normal: 2, slow: 1)

    private var server: FakeEsploraServer!
    private var directory: URL!
    private var store: URL { directory.appendingPathComponent("wallet.sqlite") }

    override func setUpWithError() throws {
        directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("felt-engine-\(UUID().uuidString)", isDirectory: true)
    }

    override func tearDownWithError() throws {
        // Lets anything still waiting on the server go, so no test leaves a
        // request to run into its timeout.
        server?.stop()
        try? FileManager.default.removeItem(at: directory)
    }

    /// Opens the test wallet against the server, and has the server show an
    /// unconfirmed payment of 50,000 sat to the wallet's first address.
    @discardableResult
    private func openWallet(
        _ engine: WalletEngine,
        storage: WalletEngine.Storage = .inMemory,
        network: BitcoinNetwork = .regtest
    ) async throws -> ReceiveAddress {
        _ = try await engine.open(
            mnemonic: TestWallet.mnemonic, network: network, storage: storage, serverURL: server.url
        )
        let address = try await engine.receiveAddress()
        let script = try await engine.scriptForTesting(change: false, index: address.index)
        let payment = TestWallet.transaction(paying: 50_000, to: script, seed: 9)
        server.add(transaction: payment, txid: TestWallet.txid(of: payment), paying: script, value: 50_000)
        return address
    }

    /// Gives the wallet spendable coins: our own unconfirmed change.
    private func fund(_ engine: WalletEngine, sats: UInt64) async throws {
        let changeScript = try await engine.scriptForTesting(change: true, index: 0)
        try await engine.admitForTesting(
            transactionBytes: TestWallet.transaction(paying: sats, to: changeScript, seed: 1)
        )
    }

    private func otherWalletAddress() async throws -> String {
        let other = WalletEngine()
        _ = try await other.open(
            mnemonic: "legal winner thank year wave sausage worth useful legal winner thank yellow",
            network: .regtest, storage: .inMemory, serverURL: server.url
        )
        return try await other.receiveAddress().address
    }

    private func assertDropped(
        _ call: Task<WalletSnapshot, Error>,
        file: StaticString = #filePath,
        line: UInt = #line
    ) async {
        do {
            _ = try await call.value
            XCTFail("An answer for a wallet that was closed was used", file: file, line: line)
        } catch {
            XCTAssertEqual(error as? WalletError, .notInitialized, file: file, line: line)
        }
    }

    // MARK: A server that answers

    func testTheNewestBlocksComeFromTheServer() async throws {
        server = try FakeEsploraServer()
        let engine = WalletEngine()
        try await openWallet(engine)
        let blocks = try await engine.recentBlocks()
        XCTAssertEqual(blocks.map(\.height), [0])
        XCTAssertEqual(blocks.first?.time, Date(timeIntervalSince1970: 1_296_688_602))
    }

    func testFeeEstimatesAcceptsHTTP203() async throws {
        server = try FakeEsploraServer()
        server.answerFeeEstimates(
            status: "203 Non-Authoritative Information",
            body: #"{"1":14.5,"6":6.25,"144":1.5}"#
        )
        let engine = WalletEngine()
        try await openWallet(engine)

        let estimates = try await engine.feeEstimates()
        XCTAssertEqual(estimates, [1: 14.5, 6: 6.25, 144: 1.5])
    }

    func testFeeEstimatesFallsBackToMempoolPreciseWhenRemoved() async throws {
        server = try FakeEsploraServer()
        server.answerFeeEstimates(status: "404 Not Found", body: "Not found")
        server.answerMempoolPrecise(
            body: #"{"fastestFee":10.5,"halfHourFee":6.0,"hourFee":3.25,"economyFee":1.2,"minimumFee":0.5}"#
        )
        let engine = WalletEngine()
        try await openWallet(engine)

        let estimates = try await engine.feeEstimates()
        XCTAssertEqual(estimates, [1: 10.5, 3: 6.0, 6: 3.25, 144: 1.2, 1008: 0.5])
        XCTAssertTrue(server.requests.contains("GET /fee-estimates"))
        XCTAssertTrue(server.requests.contains("GET /v1/fees/precise"))
    }

    func testNoBlocksWithoutAWallet() async throws {
        let engine = WalletEngine()
        do {
            _ = try await engine.recentBlocks()
            XCTFail("a closed wallet has no server to ask")
        } catch {}
    }

    func testASyncBringsInWhatTheServerShows() async throws {
        server = try FakeEsploraServer()
        let engine = WalletEngine()
        let address = try await openWallet(engine)

        let snapshot = try await engine.sync()

        let row = try XCTUnwrap(snapshot.transactions.first)
        XCTAssertEqual(row.type, .incoming)
        XCTAssertEqual(row.status, .pending)
        XCTAssertEqual(row.amount, 50_000)
        XCTAssertEqual(row.address, address.address)
    }

    func testAFullScanFindsThePaymentAndStopsAtTheGap() async throws {
        server = try FakeEsploraServer()
        let engine = WalletEngine()
        try await openWallet(engine)

        let snapshot = try await engine.fullScan()

        XCTAssertEqual(snapshot.transactions.count, 1)
        // 21 receive addresses (the used one and 20 unused after it) and 20
        // change addresses, asked in fours.
        let asked = server.requests.filter { $0.hasPrefix("GET /scripthash/") }.count
        XCTAssertGreaterThanOrEqual(asked, 41)
        XCTAssertLessThanOrEqual(asked, 48)
    }

    func testAServerOnTheWalletsChainIsAccepted() async throws {
        server = try FakeEsploraServer()
        let engine = WalletEngine()
        try await openWallet(engine)
        let accepted = await engine.canConnect(to: server.url)
        XCTAssertTrue(accepted)
    }

    func testAServerForAnotherChainIsRefused() async throws {
        server = try FakeEsploraServer()
        let engine = WalletEngine()
        // A Bitcoin wallet offered a Regtest server.
        try await openWallet(engine, network: .bitcoin)
        let accepted = await engine.canConnect(to: server.url)
        XCTAssertFalse(accepted)
    }

    func testAServerThatDoesNotAnswerIsRefused() async throws {
        server = try FakeEsploraServer()
        let engine = WalletEngine()
        try await openWallet(engine)
        let accepted = await engine.canConnect(to: "http://127.0.0.1:1")
        XCTAssertFalse(accepted)
    }

    func testCanConnectFailsClosedWithoutAnOpenWallet() async throws {
        server = try FakeEsploraServer()
        let engine = WalletEngine()
        let accepted = await engine.canConnect(to: server.url)
        XCTAssertFalse(accepted)
    }

    func testCanConnectRejectsPublicHTTPOnMainnet() async throws {
        server = try FakeEsploraServer()
        let engine = WalletEngine()
        try await openWallet(engine, network: .bitcoin)
        let accepted = await engine.canConnect(to: "http://example.com/api")
        XCTAssertFalse(accepted)
    }

    // MARK: A server that is slow to answer

    /// Deleting the wallet starts by closing it. A sync that is waiting for
    /// the server (which can take the request's full timeout) must not make
    /// the close wait too.
    func testClosingTheWalletDoesNotWaitForTheServer() async throws {
        server = try FakeEsploraServer(holding: true)
        let engine = WalletEngine()
        try await openWallet(engine)
        let sync = Task { try await engine.sync() }
        try await eventually("the sync reaches the server") { !self.server.requests.isEmpty }

        let closedInTime = await finishes(within: 2) { await engine.close() }

        XCTAssertTrue(closedInTime, "Closing the wallet waited for the server")
        XCTAssertEqual(server.answers, [], "The server has not answered yet")

        server.release()
        await assertDropped(sync)
    }

    func testTheWalletCanBeReadWhileTheServerIsSlow() async throws {
        server = try FakeEsploraServer(holding: true)
        let engine = WalletEngine()
        let address = try await openWallet(engine)
        let sync = Task { try await engine.sync() }
        try await eventually("the sync reaches the server") { !self.server.requests.isEmpty }

        let readInTime = await finishes(within: 2) {
            let shown = try? await engine.receiveAddress()
            XCTAssertEqual(shown, address)
            let next = try? await engine.revealNewAddress()
            XCTAssertEqual(next?.index, address.index + 1)
            let snapshot = try? await engine.snapshot()
            XCTAssertEqual(snapshot?.transactions, [])
        }

        XCTAssertTrue(readInTime, "Reading the wallet waited for the server")
        server.release()
        let synced = try await sync.value
        XCTAssertEqual(synced.transactions.count, 1, "The answer still reaches the wallet that asked")
    }

    /// Two conversations with the server never run at once: the second one
    /// starts when the first has its answer.
    func testConversationsWithTheServerTakeTurns() async throws {
        server = try FakeEsploraServer(holding: true)
        let engine = WalletEngine()
        let address = try await openWallet(engine)
        let first = Task { try await engine.sync() }
        try await eventually("the first sync reaches the server") { !self.server.requests.isEmpty }
        let second = Task { try await engine.syncAddress(index: address.index) }

        try await Task.sleep(for: .milliseconds(300))
        XCTAssertEqual(server.requests.count, 1, "A second conversation began before the first had its answer")

        server.release()
        _ = try await first.value
        _ = try await second.value
        XCTAssertEqual(server.requests.filter { $0 == "GET /blocks" }.count, 2)
    }

    /// The newest blocks do not touch the wallet, so asking for them runs
    /// alongside a slow sync or full scan instead of waiting behind it.
    func testRecentBlocksDoesNotWaitBehindASlowSync() async throws {
        server = try FakeEsploraServer(holding: true)
        let engine = WalletEngine()
        try await openWallet(engine)
        let sync = Task { try await engine.sync() }
        try await eventually("the sync reaches the server") { !self.server.requests.isEmpty }
        let beforeBlocks = server.requests.count

        let blocksTask = Task { try await engine.recentBlocks() }
        try await eventually("recentBlocks reaches the server while sync is still held") {
            self.server.requests.count > beforeBlocks
        }
        XCTAssertTrue(server.requests.contains("GET /blocks"))

        server.release()
        let blocks = try await blocksTask.value
        _ = try await sync.value
        XCTAssertEqual(blocks.map(\.height), [0])
    }

    // MARK: An answer for a wallet that is gone

    func testAnAnswerThatArrivesAfterTheWalletWasDeletedIsDropped() async throws {
        server = try FakeEsploraServer(holding: true)
        let engine = WalletEngine()
        try await openWallet(engine, storage: .sqlite(store))
        XCTAssertTrue(FileManager.default.fileExists(atPath: store.path))
        let sync = Task { try await engine.sync() }
        try await eventually("the sync reaches the server") { !self.server.requests.isEmpty }

        await engine.close()
        await engine.deleteStore(at: store)
        server.release()
        await assertDropped(sync)

        XCTAssertTrue(
            server.answers.contains { $0.hasPrefix("GET /scripthash/") },
            "The server did answer, and its answer held the payment"
        )
        let left = (try? FileManager.default.contentsOfDirectory(atPath: directory.path)) ?? []
        XCTAssertEqual(left, [], "A deleted store was written again")
    }

    /// The same seed restored straight after a delete has the very addresses
    /// the old wallet's answer pays. That answer must still not reach it.
    func testAnAnswerForADeletedWalletNeverReachesTheWalletOpenedNext() async throws {
        server = try FakeEsploraServer(holding: true)
        let engine = WalletEngine()
        try await openWallet(engine, storage: .sqlite(store))
        let oldSync = Task { try await engine.sync() }
        try await eventually("the old sync reaches the server") { self.server.requests.count == 1 }

        await engine.close()
        await engine.deleteStore(at: store)
        let reopened = try await engine.open(
            mnemonic: TestWallet.mnemonic, network: .regtest, storage: .sqlite(store), serverURL: server.url
        )
        XCTAssertTrue(reopened.createdStore)
        // The new wallet's own sync does not queue behind the old one.
        _ = try await engine.receiveAddress()
        let newSync = Task { try await engine.sync() }
        try await eventually("the new sync reaches the server") { self.server.requests.count == 2 }
        let before = try await engine.snapshot()
        XCTAssertEqual(before.transactions, [])

        server.release()
        await assertDropped(oldSync)
        let synced = try await newSync.value
        XCTAssertEqual(synced.transactions.count, 1, "The new wallet's own answer is applied")
    }

    // MARK: Sending

    func testAPaymentTheServerAcceptsJoinsTheWalletAtOnce() async throws {
        server = try FakeEsploraServer()
        let engine = WalletEngine()
        try await openWallet(engine)
        try await fund(engine, sats: 100_000)
        let prepared = await engine.prepare(
            address: try await otherWalletAddress(), amount: .exact(30_000), rates: Self.rates
        )
        let send = try XCTUnwrap(try? prepared[.normal]?.get())

        let outcome = try await engine.broadcast(id: send.id)

        XCTAssertEqual(outcome, .sent(txid: send.txid))
        XCTAssertEqual(server.requests.filter { $0 == "POST /tx" }.count, 1, "Sent once")
        let snapshot = try await engine.snapshot()
        XCTAssertNotNil(snapshot.transactions.first { $0.id == send.txid })
        XCTAssertEqual(snapshot.balance, 100_000 - 30_000 - send.fee)
    }

    func testExactSelfSendReportsRequestedAmount() async throws {
        server = try FakeEsploraServer()
        let engine = WalletEngine()
        let own = try await openWallet(engine)
        try await fund(engine, sats: 100_000)
        let prepared = await engine.prepare(
            address: own.address, amount: .exact(30_000), rates: Self.rates
        )
        let send = try XCTUnwrap(try? prepared[.normal]?.get())
        XCTAssertEqual(send.amount, 30_000)
    }

    func testAPaymentTheServerRefusesIsNotKept() async throws {
        server = try FakeEsploraServer()
        server.answerBroadcasts(.refuse)
        let engine = WalletEngine()
        try await openWallet(engine)
        try await fund(engine, sats: 100_000)
        let prepared = await engine.prepare(
            address: try await otherWalletAddress(), amount: .exact(30_000), rates: Self.rates
        )
        let send = try XCTUnwrap(try? prepared[.normal]?.get())

        do {
            _ = try await engine.broadcast(id: send.id)
            XCTFail("A refused payment was reported as sent")
        } catch {
            XCTAssertEqual(error as? WalletError, .broadcastRejected)
        }

        let snapshot = try await engine.snapshot()
        XCTAssertNil(snapshot.transactions.first { $0.id == send.txid })
        XCTAssertEqual(snapshot.balance, 100_000, "Nothing was sent")
    }

    /// The request drops with no answer, and the server does not show the
    /// payment when asked. It may still have arrived, so it is kept.
    func testAPaymentWithNoAnswerIsKeptAsPending() async throws {
        server = try FakeEsploraServer()
        server.answerBroadcasts(.hangUp)
        let engine = WalletEngine()
        try await openWallet(engine)
        try await fund(engine, sats: 100_000)
        let prepared = await engine.prepare(
            address: try await otherWalletAddress(), amount: .exact(30_000), rates: Self.rates
        )
        let send = try XCTUnwrap(try? prepared[.normal]?.get())

        let outcome = try await engine.broadcast(id: send.id)

        XCTAssertEqual(outcome, .unconfirmed(txid: send.txid))
        XCTAssertEqual(server.requests.filter { $0 == "POST /tx" }.count, 1, "Never sent a second time")
        XCTAssertEqual(
            server.requests.filter { $0.hasPrefix("GET /tx/\(send.txid)") }.count, 3,
            "The server is asked three times whether it has the payment"
        )
        let snapshot = try await engine.snapshot()
        XCTAssertNotNil(snapshot.transactions.first { $0.id == send.txid }, "Its coins must not look unspent")
        XCTAssertEqual(snapshot.balance, 100_000 - 30_000 - send.fee)
    }

    func testBroadcastFailureClassifies408And429AsUnknown() {
        XCTAssertEqual(WalletEngine.broadcastFailure(status: 408, message: "Request Timeout"), .unknown)
        XCTAssertEqual(WalletEngine.broadcastFailure(status: 429, message: "Too Many Requests"), .unknown)
        XCTAssertEqual(WalletEngine.broadcastFailure(status: 502, message: "Bad Gateway"), .unknown)
        XCTAssertEqual(WalletEngine.broadcastFailure(status: 400, message: "bad-txns-inputs-missingorspent"), .rejected)
        XCTAssertEqual(WalletEngine.broadcastFailure(status: 400, message: "Transaction already in block chain"), .alreadyKnown)
    }

    /// HTTP 408 (Request Timeout) and 429 (Too Many Requests) do not prove the
    /// transaction was rejected, so the wallet checks the server and holds the
    /// payment as pending rather than freeing its coins for a double-spend.
    func testAPaymentWith408Or429IsCheckedAndKeptAsPending() async throws {
        for (statusLine, body) in [("408 Request Timeout", "timeout"), ("429 Too Many Requests", "rate limited")] {
            server?.stop()
            server = try FakeEsploraServer()
            server.answerBroadcasts(.status(statusLine, body))
            let engine = WalletEngine()
            try await openWallet(engine)
            try await fund(engine, sats: 100_000)
            let prepared = await engine.prepare(
                address: try await otherWalletAddress(), amount: .exact(30_000), rates: Self.rates
            )
            let send = try XCTUnwrap(try? prepared[.normal]?.get())

            let outcome = try await engine.broadcast(id: send.id)

            XCTAssertEqual(outcome, .unconfirmed(txid: send.txid), "Status \(statusLine) must stay unconfirmed")
            XCTAssertEqual(
                server.requests.filter { $0.hasPrefix("GET /tx/\(send.txid)") }.count, 3,
                "Status \(statusLine) must query the server before concluding"
            )
            let snapshot = try await engine.snapshot()
            XCTAssertNotNil(snapshot.transactions.first { $0.id == send.txid }, "Its coins must not look unspent")
            XCTAssertEqual(snapshot.balance, 100_000 - 30_000 - send.fee)
            await engine.close()
        }
    }

    /// A vault's spend the server may never have received is left out of the
    /// wallet's records: shown there, it would read as on its way while it may
    /// never have left the phone. The vault sends the same bytes again.
    func testAVaultSpendWithNoAnswerIsNotRecorded() async throws {
        server = try FakeEsploraServer()
        server.answerBroadcasts(.hangUp)
        let engine = WalletEngine()
        try await openWallet(engine)
        let script = try await engine.scriptForTesting(change: false, index: 1)
        let spend = TestWallet.transaction(paying: 17_878, to: script, seed: 7)
        let txid = TestWallet.txid(of: spend)

        let outcome = try await engine.broadcastRaw(spend)

        XCTAssertEqual(outcome, .unconfirmed(txid: txid))
        let snapshot = try await engine.snapshot()
        XCTAssertNil(snapshot.transactions.first { $0.id == txid }, "Not shown as on its way")
    }

    /// A vault's spend the server took is in the wallet's records at once.
    func testAVaultSpendTheServerTookIsRecorded() async throws {
        server = try FakeEsploraServer()
        server.answerBroadcasts(.accept)
        let engine = WalletEngine()
        try await openWallet(engine)
        let script = try await engine.scriptForTesting(change: false, index: 1)
        let spend = TestWallet.transaction(paying: 17_878, to: script, seed: 7)
        let txid = TestWallet.txid(of: spend)

        let outcome = try await engine.broadcastRaw(spend)

        XCTAssertEqual(outcome, .sent(txid: txid))
        let snapshot = try await engine.snapshot()
        XCTAssertNotNil(snapshot.transactions.first { $0.id == txid })
    }

    /// While a payment is on its way to the server it is not in the wallet
    /// yet. A review opened in that moment must wait, or it would be built
    /// from the coins that payment spends.
    func testANewPaymentIsNotBuiltFromTheCoinsOfOneOnItsWay() async throws {
        server = try FakeEsploraServer(holding: true)
        let engine = WalletEngine()
        try await openWallet(engine)
        try await fund(engine, sats: 100_000)
        let destination = try await otherWalletAddress()
        let prepared = await engine.prepare(address: destination, amount: .exact(30_000), rates: Self.rates)
        let send = try XCTUnwrap(try? prepared[.normal]?.get())
        let sending = Task { try await engine.broadcast(id: send.id) }
        try await eventually("the payment reaches the server") { self.server.requests == ["POST /tx"] }

        let next = Task { await engine.prepare(address: destination, amount: .exact(80_000), rates: Self.rates) }
        try await Task.sleep(for: .milliseconds(300))
        server.release()

        let outcome = try await sending.value
        XCTAssertEqual(outcome, .sent(txid: send.txid))
        // 100,000 less the 30,000 sent leaves too little for 80,000.
        guard case .failure(let error) = await next.value[.normal] else {
            return XCTFail("A second payment was built from coins already on their way out")
        }
        XCTAssertEqual(error, .insufficientFunds)
    }

    func testClosingTheWalletDoesNotWaitForAPaymentOnItsWay() async throws {
        server = try FakeEsploraServer(holding: true)
        let engine = WalletEngine()
        try await openWallet(engine)
        try await fund(engine, sats: 100_000)
        let prepared = await engine.prepare(
            address: try await otherWalletAddress(), amount: .exact(30_000), rates: Self.rates
        )
        let send = try XCTUnwrap(try? prepared[.normal]?.get())
        let sending = Task { try await engine.broadcast(id: send.id) }
        try await eventually("the payment reaches the server") { self.server.requests == ["POST /tx"] }

        let closedInTime = await finishes(within: 2) { await engine.close() }

        XCTAssertTrue(closedInTime, "Closing the wallet waited for the server")
        server.release()
        do {
            _ = try await sending.value
            XCTFail("A payment was added to a wallet that was closed")
        } catch {
            XCTAssertEqual(error as? WalletError, .notInitialized)
        }
    }
}

// MARK: - Shared helpers

enum TestWallet {
    /// The public all-"abandon" test seed. Never holds real funds.
    static let mnemonic =
        "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"

    /// A transaction with one made-up input paying `value` to `script`.
    static func transaction(paying value: UInt64, to script: Data, seed: UInt8) -> Data {
        transaction(outputs: [(script, value)], seed: seed)
    }

    /// A transaction with one made-up input paying multiple outputs.
    static func transaction(outputs: [(script: Data, value: UInt64)], seed: UInt8) -> Data {
        var bytes = Data([0x02, 0x00, 0x00, 0x00])          // version 2
        bytes.append(0x01)                                   // one input
        bytes.append(Data(repeating: seed, count: 32))       // previous transaction
        bytes.append(contentsOf: [0x00, 0x00, 0x00, 0x00])   // previous output index
        bytes.append(0x00)                                   // empty script
        bytes.append(contentsOf: [0xff, 0xff, 0xff, 0xff])   // sequence
        bytes.append(UInt8(outputs.count))
        for (script, value) in outputs {
            withUnsafeBytes(of: value.littleEndian) { bytes.append(contentsOf: $0) }
            bytes.append(UInt8(script.count))
            bytes.append(script)
        }
        bytes.append(contentsOf: [0x00, 0x00, 0x00, 0x00])   // lock time
        return bytes
    }

    /// The transaction ID as servers and explorers write it.
    static func txid(of transaction: Data) -> String {
        let once = Data(SHA256.hash(data: transaction))
        return SHA256.hash(data: once).reversed().map { String(format: "%02x", $0) }.joined()
    }
}

extension XCTestCase {
    /// Waits for something that is expected to become true, looking every few
    /// milliseconds.
    func eventually(
        _ what: String,
        timeout: TimeInterval = 10,
        _ condition: @escaping () -> Bool,
        file: StaticString = #filePath,
        line: UInt = #line
    ) async throws {
        let deadline = Date().addingTimeInterval(timeout)
        while !condition() {
            guard Date() < deadline else {
                XCTFail("Timed out waiting until \(what)", file: file, line: line)
                throw CancellationError()
            }
            try await Task.sleep(for: .milliseconds(10))
        }
    }

    /// True when `work` finishes within `limit` seconds. When it does not,
    /// this returns without waiting any longer for it.
    func finishes(within limit: TimeInterval, _ work: @escaping @Sendable () async -> Void) async -> Bool {
        let done = XCTestExpectation(description: "finishes")
        Task {
            await work()
            done.fulfill()
        }
        return await XCTWaiter.fulfillment(of: [done], timeout: limit) == .completed
    }
}
