import ShrincsKit
import XCTest
@testable import felt

/// The wallet on SHRINCSnet: its keys come from the words, only words made in
/// this app keep a SHRINCS counter, and its payments are ordinary payments
/// whose receipts say what SHRINCS did.
@MainActor
final class ShrincsWalletTests: XCTestCase {
    private var directory: URL!
    private var suiteName: String!
    private var defaults: UserDefaults!
    private var keychain: KeychainService!

    override func setUp() async throws {
        let id = UUID().uuidString
        directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("felt-shrincs-\(id)", isDirectory: true)
        suiteName = "felt-shrincs-tests-\(id)"
        defaults = UserDefaults(suiteName: suiteName)
        keychain = KeychainService(serviceName: "com.swedishfrenchpress.felt.tests.\(id)")
        // The tests' own counters, so none is left among the app's.
        ShrincsKeys.stateDirectoryForTests = directory.appendingPathComponent("shrincs-state", isDirectory: true)
    }

    override func tearDown() async throws {
        ShrincsKeys.stateDirectoryForTests = nil
        try? keychain.deleteMnemonic()
        defaults.removePersistentDomain(forName: suiteName)
        try? FileManager.default.removeItem(at: directory)
    }

    /// A manager whose every server is a local port nothing answers on.
    private func makeManager() -> WalletManager {
        let settings = SettingsStore(storage: InMemoryStorage())
        for network in BitcoinNetwork.allCases {
            settings.setServerURL("http://127.0.0.1:1", network: network)
        }
        return WalletManager(
            engine: WalletEngine(),
            settingsStore: settings,
            defaults: defaults,
            keychainService: keychain,
            storeDirectory: directory
        )
    }

    private static func facts(_ json: String) throws -> ShrincsFacts {
        try decode(ShrincsFacts.self, json)
    }

    private static func decode<Answer: Decodable>(_ type: Answer.Type, _ json: String) throws -> Answer {
        let decoder = JSONDecoder()
        decoder.keyDecodingStrategy = .convertFromSnakeCase
        return try decoder.decode(type, from: Data(json.utf8))
    }

    private static let myAddress = "tb1zme"
    private static let statelessJSON = #"{"kind":"stateless","used":null,"stateful_left":0,"next_signature_bytes":5777}"#

    /// What one look at the chain says, as the core answers it.
    private static func sync(balance: UInt64, _ transactions: String...) throws -> ShrincsSync {
        try decode(ShrincsSync.self, """
        {"address":"\(myAddress)","balance":\(balance),"transactions":[\(transactions.joined(separator: ","))],
         "signing":\(statelessJSON)}
        """)
    }

    private func backend(address: String = ShrincsWalletTests.myAddress, cache: URL? = nil) -> ShrincsBackend {
        ShrincsBackend(
            account: ShrincsKeys.account(mnemonic: TestWallet.mnemonic), address: address,
            signing: .stateless, cacheURL: cache
        )
    }

    /// The words always bring back the same address, under the rules
    /// SHRINCSnet has run since its restart on 2026-12-23.
    func testTheWordsMakeTheSameAddress() async throws {
        let account = ShrincsKeys.account(mnemonic: TestWallet.mnemonic)
        let described = try await account.describe()
        XCTAssertEqual(described.address, "tb1zwh0xkyej7ay9rm3lz6ad866xc6rsgd560pzzy4jt0chrjhces4ksymp53v")
        XCTAssertEqual(account.shrincsSeed.count, 48)
    }

    /// New words have signed nowhere, so their key keeps a counter here.
    /// Restored words may have signed elsewhere, so theirs signs statelessly.
    func testOnlyWordsMadeHereKeepACounter() async throws {
        let manager = makeManager()
        try await manager.createNewWallet()
        let made = try XCTUnwrap(manager.mnemonic)
        let fresh = try await ShrincsKeys.account(mnemonic: made).describe()
        XCTAssertEqual(fresh.signing.kind, .stateful)
        XCTAssertEqual(fresh.signing.statefulLeft, 65)

        let restored = makeManager()
        let words = "legal winner thank year wave sausage worth useful legal winner thank yellow"
        try await restored.restoreWallet(mnemonic: words)
        let other = try await ShrincsKeys.account(mnemonic: words).describe()
        XCTAssertEqual(other.signing.kind, .stateless)
        XCTAssertEqual(other.signing.nextSignatureBytes, 5_777)
    }

    /// A counter copied to another phone could sign twice with one key.
    func testTheCountersStayOutOfBackups() throws {
        let values = try ShrincsKeys.stateDirectory.resourceValues(forKeys: [.isExcludedFromBackupKey])
        XCTAssertEqual(values.isExcludedFromBackup, true)
    }

    /// On SHRINCSnet the wallet's one address is the SHRINCS address, on
    /// Receive as everywhere else.
    func testSHRINCSnetReceivesToTheSHRINCSAddress() async throws {
        let engine = WalletEngine()
        _ = try await engine.open(
            mnemonic: TestWallet.mnemonic, network: .shrincsnet, storage: .inMemory, serverURL: "http://127.0.0.1:1"
        )
        let address = try await engine.receiveAddress()
        XCTAssertEqual(address.address, "tb1zwh0xkyej7ay9rm3lz6ad866xc6rsgd560pzzy4jt0chrjhces4ksymp53v")
        XCTAssertFalse(address.canUseNewAddress)
        let snapshot = try await engine.snapshot()
        XCTAssertEqual(snapshot.shrincs?.address, address.address)
    }

    /// The chain's facts map onto rows the same way as every felt wallet's:
    /// a payment in reads "received", a spend of ours "sent" for what the
    /// other side got.
    func testTransactionsAreOrdinaryPayments() throws {
        let incoming = try Self.facts(#"""
        {"txid":"aa","sent":0,"received":50000,"fee":165,"height":4018,"confirmed_at":1797357738,"first_seen":null,
         "outputs":[{"value":4999949835,"address":"tb1qx","ours":false},{"value":50000,"address":"tb1zme","ours":true}],
         "vsize":165,"spends":[]}
        """#)
        let row = WalletTransaction(facts: ShrincsBackend.transactionFacts(incoming), firstSeen: nil)
        XCTAssertEqual(row.type, .incoming)
        XCTAssertEqual(row.amount, 50_000)
        XCTAssertEqual(row.status, .completed)
        XCTAssertEqual(row.displayTitle, "Bitcoin received")

        let spend = try Self.facts(#"""
        {"txid":"bb","sent":50000,"received":0,"fee":243,"height":null,"confirmed_at":null,"first_seen":1797359900,
         "outputs":[{"value":49757,"address":"tb1qwallet","ours":false}],
         "vsize":243,"spends":[{"leaf":"pqc","signature_bytes":549,"kind":"stateful"}]}
        """#)
        let sent = WalletTransaction(facts: ShrincsBackend.transactionFacts(spend), firstSeen: nil)
        XCTAssertEqual(sent.type, .outgoing)
        XCTAssertEqual(sent.amount, 49_757)
        XCTAssertEqual(sent.fee, 243)
        XCTAssertEqual(sent.status, .pending)
        XCTAssertEqual(sent.displayTitle, "Bitcoin sent")
    }

    /// The receipt says what SHRINCS did in one row, and nothing for a
    /// payment it had no part in.
    func testTheReceiptNamesSHRINCSOnce() {
        let received = WalletTransaction(id: "aa", amount: 50_000, type: .incoming, date: Date(), status: .completed)
        let sent = WalletTransaction(id: "bb", amount: 49_757, type: .outgoing, date: Date(), status: .completed)
        let lockedHere = ShrincsTransactionDetails(vsize: 165, outputs: 2, spends: [], counters: [], paysShrincsAddress: true)
        let signedHere = ShrincsTransactionDetails(
            vsize: 243, outputs: 1, spends: [ShrincsSpend(leaf: "pqc", signatureBytes: 549, kind: "stateful")],
            counters: [0], paysShrincsAddress: false
        )
        XCTAssertEqual(ShrincsReceipt.row(for: received, details: lockedHere)?.value, "SHRINCS")
        XCTAssertEqual(ShrincsReceipt.row(for: received, details: lockedHere)?.label, "Locked by")
        XCTAssertEqual(ShrincsReceipt.row(for: sent, details: signedHere)?.label, "Signed with")
        XCTAssertNil(ShrincsReceipt.row(for: sent, details: nil))
        // One input, one output: 10.5 + 57.5 + 43 = 111 vB as a Taproot payment.
        XCTAssertEqual(ShrincsReceipt.taprootSize(inputs: 1, outputs: 1), 111)
        XCTAssertEqual(ShrincsReceipt.times(243, over: 111), (2.2).formatted(.number.precision(.fractionLength(1))) + "×")
    }

    /// SHRINCSnet's explorer says how each input was spent, and with which keys.
    func testTheLookupReadsSHRINCSnetsAnswer() throws {
        let summary = #"{"summary":{"txid":"afaa","status":{"confirmed":true,"block_height":4048,"block_time":1797362238},"hashstone":{"p2mr_outputs":2,"spends":{"p2mr_c2":2},"c2_key_types":["shrincs"]}}}"#
        let envelope: [String: Any] = ["jsonrpc": "2.0", "id": 1, "result": ["content": [["type": "text", "text": summary]]]]
        let reading = try XCTUnwrap(ShrincsnetLookup.read(try JSONSerialization.data(withJSONObject: envelope)))
        XCTAssertEqual(reading.height, 4048)
        XCTAssertTrue(reading.spentThroughSHRINCS)
        XCTAssertEqual(reading.p2mrOutputs, 2)
        XCTAssertEqual(reading.spends, ["p2mr_c2", "p2mr_c2"])

        let waiting = #"{"summary":{"status":{"confirmed":false},"hashstone":{"p2mr_outputs":1,"spends":{"p2mr_c2":1},"c2_key_types":["p521"]}}}"#
        let other: [String: Any] = ["result": ["content": [["type": "text", "text": waiting]]]]
        let unconfirmed = try XCTUnwrap(ShrincsnetLookup.read(try JSONSerialization.data(withJSONObject: other)))
        XCTAssertNil(unconfirmed.height)
        XCTAssertFalse(unconfirmed.spentThroughSHRINCS)
        XCTAssertNil(ShrincsnetLookup.read(Data("nonsense".utf8)))
    }

    /// A payment in, as the explorer reads it: nothing of ours was spent.
    func testTheLookupReadsAPaymentIn() throws {
        let summary = #"{"summary":{"status":{"confirmed":false},"hashstone":{"p2mr_outputs":1,"spends":{},"c2_key_types":[]}}}"#
        let envelope: [String: Any] = ["result": ["content": [["type": "text", "text": summary]]]]
        let reading = try XCTUnwrap(ShrincsnetLookup.read(try JSONSerialization.data(withJSONObject: envelope)))
        XCTAssertEqual(reading.p2mrOutputs, 1)
        XCTAssertEqual(reading.spends, [])
        XCTAssertFalse(reading.spentThroughSHRINCS)
    }

    /// An answer whose reading is missing or renamed is no reading. It must
    /// not count as zero outputs, which the receipt would show as a failure.
    func testAnAnswerWithoutAReadingIsNotAFailedPayment() throws {
        let summary = #"{"summary":{"status":{"confirmed":true,"block_height":247},"renamed":{"p2mr_outputs":1}}}"#
        let envelope: [String: Any] = ["result": ["content": [["type": "text", "text": summary]]]]
        XCTAssertNil(ShrincsnetLookup.read(try JSONSerialization.data(withJSONObject: envelope)))
    }

    func testTheBroadcasterReadsTheNodesAnswers() {
        let accepted = Data(#"{"result":{"content":[{"type":"text","text":"{\n  \"txid\": \"ab\",\n  \"explorer\": \"x\"\n}"}]},"jsonrpc":"2.0","id":1}"#.utf8)
        XCTAssertEqual(ShrincsnetBroadcaster.read(accepted), .accepted(txid: "ab"))

        let refused = Data(#"{"result":{"content":[{"type":"text","text":"explorer API 400: {\"error\":\"bad-txns\"}"}],"isError":true},"jsonrpc":"2.0","id":1}"#.utf8)
        guard case .rejected = ShrincsnetBroadcaster.read(refused) else { return XCTFail("Expected a refusal") }

        let busy = Data(#"{"result":{"content":[{"type":"text","text":"explorer API 429: slow down"}],"isError":true},"jsonrpc":"2.0","id":1}"#.utf8)
        XCTAssertEqual(ShrincsnetBroadcaster.read(busy), .unknown)
        XCTAssertEqual(ShrincsnetBroadcaster.read(Data("nonsense".utf8)), .unknown)
    }

    func testASpendKnowsWhichCompactSignatureItWas() {
        XCTAssertEqual(ShrincsSpend(leaf: "pqc", signatureBytes: 549, kind: "stateful", leafDepth: 1, leafIndex: 1).compactNumber, 1)
        XCTAssertEqual(ShrincsSpend(leaf: "pqc", signatureBytes: 1_016, kind: "stateful", leafDepth: 30, leafIndex: 1).compactNumber, 30)
        // The 65th is the left-hand leaf at the bottom; the 64th, its sibling.
        XCTAssertEqual(ShrincsSpend(leaf: "pqc", signatureBytes: 1_564, kind: "stateful", leafDepth: 64, leafIndex: 0).compactNumber, 65)
        XCTAssertEqual(ShrincsSpend(leaf: "pqc", signatureBytes: 1_564, kind: "stateful", leafDepth: 64, leafIndex: 1).compactNumber, 64)
        XCTAssertNil(ShrincsSpend(leaf: "pqc", signatureBytes: 5_778, kind: "stateless").compactNumber)
        // Older caches have no leaf: the counter this phone kept stands in.
        let old = ShrincsSpend(leaf: "pqc", signatureBytes: 549, kind: "stateful")
        XCTAssertEqual(ShrincsReceipt.compactNumber(old, counter: 0), 1)
        XCTAssertEqual(ShrincsReceipt.signatureKind(old), "Compact (stateful)")
    }

    func testTheKeyFigureLightsThePathTheSignatureTook() {
        // Compact 1: its leaf and the root.
        let first = ShrincsKeyDrawing(signed: .compact(number: 1))
        XCTAssertEqual(first.lit.count, 2)
        XCTAssertEqual(first.path.count, 1)
        XCTAssertNil(first.gapLabel)
        // Compact 30: leaf, the node above it, the skipped stretch, two levels, the root.
        let thirtieth = ShrincsKeyDrawing(signed: .compact(number: 30))
        XCTAssertEqual(thirtieth.gapLabel?.text, "26 more levels")
        XCTAssertEqual(thirtieth.lit.count, 5)
        XCTAssertEqual(thirtieth.nodes.filter { $0.fill == .used }.count, 2, "the leaves above it that are drawn were used")
        // Compact 65: the bottom-left leaf.
        let last = ShrincsKeyDrawing(signed: .compact(number: 65))
        XCTAssertEqual(last.gapLabel?.text, "60 more levels")
        XCTAssertEqual(last.lit.first?.point, CGPoint(x: 126 - 18 * 0.9 * 5, y: 14 + 18 * 5), "the bottom of the drawn spine")
        // Stateless: the 10 FORS trees, then a leaf and the root of each of 5 layers.
        let stateless = ShrincsKeyDrawing(signed: .stateless)
        XCTAssertEqual(stateless.lit.count, 10 + 10)
        XCTAssertEqual(stateless.path.count, 10)
        XCTAssertTrue(stateless.nodes.allSatisfy { $0.fill != .used }, "restored words: no stateful leaf is known used")
    }

    func testReadingsInABlockAreKeptUntilTheWalletGoes() throws {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("readings-\(UUID()).json")
        let store = ShrincsnetReadingStore(url: url)
        let waiting = ShrincsnetReading(height: nil, blockTime: nil, spends: [], keyTypes: [], p2mrOutputs: 1)
        store.keep(waiting, txid: "a")
        XCTAssertNil(store.reading(txid: "a"), "a reading before its block can still change")
        let final = ShrincsnetReading(height: 4_048, blockTime: Date(timeIntervalSince1970: 1_800_000_000), spends: ["p2mr_c2"], keyTypes: ["shrincs"], p2mrOutputs: 2)
        store.keep(final, txid: "b")
        XCTAssertEqual(ShrincsnetReadingStore(url: url).reading(txid: "b")?.reading, final, "kept across launches")
        store.forget()
        XCTAssertNil(ShrincsnetReadingStore(url: url).reading(txid: "b"))
    }

    func testAPaymentInSaysWhatTheNextSignatureWillBe() {
        XCTAssertEqual(ShrincsnetCheckSection.next(ShrincsSigning(kind: .stateful, used: 1, statefulLeft: 64, nextSignatureBytes: 565)), "Compact, 2 of 65")
        XCTAssertEqual(ShrincsnetCheckSection.next(ShrincsSigning(kind: .stateless, used: nil, statefulLeft: 0, nextSignatureBytes: 5_778)), "Stateless")
        XCTAssertEqual(ShrincsnetCheckSection.next(ShrincsSigning(kind: .exhausted, used: 65, statefulLeft: 0, nextSignatureBytes: 5_778)), "Stateless")
    }

    // MARK: - What the wallet keeps between looks

    /// The core starts from nothing at every look and dates a waiting payment
    /// by the look itself. The wallet keeps the date it first gave it, so a
    /// payment already waiting never seems to have just arrived.
    func testAWaitingPaymentKeepsItsFirstDate() throws {
        func waiting(firstSeen: Int) -> String {
            #"{"txid":"aa","sent":0,"received":50000,"fee":null,"height":null,"confirmed_at":null,"first_seen":\#(firstSeen),"#
                + #""outputs":[{"value":50000,"address":"tb1zme","ours":true}],"vsize":165,"spends":[]}"#
        }
        let backend = backend()
        backend.apply(try Self.sync(balance: 0, waiting(firstSeen: 1_797_359_900)))
        backend.apply(try Self.sync(balance: 0, waiting(firstSeen: 1_797_360_500)))
        XCTAssertEqual(backend.snapshot().transactions.first?.date, Date(timeIntervalSince1970: 1_797_359_900))

        // In a block, it is dated as every wallet dates it: still by when it was first seen.
        let landed = #"{"txid":"aa","sent":0,"received":50000,"fee":null,"height":4050,"confirmed_at":1797360600,"first_seen":null,"#
            + #""outputs":[{"value":50000,"address":"tb1zme","ours":true}],"vsize":165,"spends":[]}"#
        backend.apply(try Self.sync(balance: 50_000, landed))
        XCTAssertEqual(backend.snapshot().transactions.first?.status, .completed)
    }

    /// The wallet has one address, so a payment to it and its change look
    /// the same on the chain. Only the fee leaves the balance, and the row
    /// keeps the amount that was asked for.
    func testAPaymentToYourselfOnlyCostsItsFee() throws {
        let backend = backend()
        backend.apply(try Self.sync(balance: 100_000))
        let signed = try Self.decode(ShrincsSigned.self, """
        {"txid":"cc","hex":"00","inputs":["aa:1"],"fee":500,"vsize":300,"signatures":["stateless"],
         "signature_bytes":[5778],"counters":[],"signing":\(Self.statelessJSON)}
        """)
        let send = PreparedSend(id: UUID(), address: Self.myAddress, amount: 1_000, fee: 500, txid: "cc")
        backend.admit(signed, send: send, outputs: 2)

        var snapshot = backend.snapshot()
        XCTAssertEqual(snapshot.balance, 99_500)
        XCTAssertEqual(snapshot.transactions.first?.amount, 1_000)
        XCTAssertEqual(snapshot.transactions.first?.displayTitle, "Sent to yourself")

        // A look that does not list it yet keeps it, and still takes only the fee.
        backend.apply(try Self.sync(balance: 100_000))
        XCTAssertEqual(backend.snapshot().balance, 99_500)

        // Listed: both outputs are the wallet's. The row still says 1,000.
        let listed = #"{"txid":"cc","sent":100000,"received":99500,"fee":500,"height":null,"confirmed_at":null,"first_seen":1797360500,"#
            + #""outputs":[{"value":1000,"address":"tb1zme","ours":true},{"value":98500,"address":"tb1zme","ours":true}],"#
            + #""vsize":300,"spends":[{"leaf":"pqc","signature_bytes":5778,"kind":"stateless"}]}"#
        backend.apply(try Self.sync(balance: 99_500, listed))
        snapshot = backend.snapshot()
        XCTAssertEqual(snapshot.balance, 99_500)
        XCTAssertEqual(snapshot.transactions.first?.amount, 1_000)
        XCTAssertEqual(snapshot.transactions.first?.isSelfTransfer, true)
    }

    /// A payment just sent may not be listed by the server yet. The coins it
    /// spent are named to the next plan, so a second payment is never built
    /// from them, until the server lists the first.
    func testCoinsJustSpentAreLeftAloneUntilTheServerListsThem() throws {
        let backend = backend()
        backend.apply(try Self.sync(balance: 100_000))
        let signed = try Self.decode(ShrincsSigned.self, """
        {"txid":"dd","hex":"00","inputs":["aa:1","bb:0"],"fee":500,"vsize":300,"signatures":["stateless","stateless"],
         "signature_bytes":[5778,5778],"counters":[],"signing":\(Self.statelessJSON)}
        """)
        backend.admit(signed, send: PreparedSend(id: UUID(), address: "tb1qother", amount: 1_000, fee: 500, txid: "dd"))
        XCTAssertEqual(backend.coinsToAvoid(), ["aa:1", "bb:0"])
        XCTAssertEqual(backend.coinsToAvoid(now: Date().addingTimeInterval(ShrincsBackend.sentGrace + 1)), [])

        let listed = #"{"txid":"dd","sent":100000,"received":98500,"fee":500,"height":null,"confirmed_at":null,"first_seen":1797360500,"#
            + #""outputs":[{"value":1000,"address":"tb1qother","ours":false},{"value":98500,"address":"tb1zme","ours":true}],"#
            + #""vsize":300,"spends":[]}"#
        backend.apply(try Self.sync(balance: 98_500, listed))
        XCTAssertEqual(backend.coinsToAvoid(), [])
    }

    /// A wallet with nothing in it that has been looked at once is not a new
    /// store, and a file kept for another address is not this wallet's.
    func testAnEmptyWalletLookedAtOnceHasItsCache() throws {
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        let url = directory.appendingPathComponent("wallet.shrincs.json")
        let first = backend(cache: url)
        XCTAssertFalse(first.hasCache)
        first.apply(try Self.sync(balance: 0))
        XCTAssertTrue(backend(cache: url).hasCache)
        XCTAssertFalse(backend(address: "tb1zother", cache: url).hasCache)
    }

    /// The tests run inside the app. A wallet any test deletes takes only the
    /// tests' own counters with it, never the app's.
    func testUnitTestsKeepCountersOfTheirOwn() {
        ShrincsKeys.stateDirectoryForTests = nil
        XCTAssertTrue(IntegrationTestConfig.isHostingUnitTests)
        XCTAssertTrue(ShrincsKeys.stateDirectory.path.hasPrefix(IntegrationTestConfig.unitTestFolder.path))
    }

    /// A wallet's counters go with it. The same words can then only come
    /// back by being restored, and restored words sign the stateless way.
    func testTheCountersGoWithTheWallet() async throws {
        let manager = makeManager()
        try await manager.createNewWallet()
        let made = try XCTUnwrap(manager.mnemonic)
        let fresh = try await ShrincsKeys.account(mnemonic: made).describe()
        XCTAssertEqual(fresh.signing.kind, .stateful)

        try await manager.deleteWallet()
        let gone = try await ShrincsKeys.account(mnemonic: made).describe()
        XCTAssertEqual(gone.signing.kind, .stateless)

        try await manager.restoreWallet(mnemonic: made)
        let restored = try await ShrincsKeys.account(mnemonic: made).describe()
        XCTAssertEqual(restored.signing.kind, .stateless)
    }

    /// On SHRINCSnet a payment is built from a look at the chain. With no
    /// server, every speed says so, which Review offers Try Again for.
    func testAPaymentThatCannotBeBuiltSaysTheServerIsNotThere() async throws {
        let engine = WalletEngine()
        _ = try await engine.open(
            mnemonic: TestWallet.mnemonic, network: .shrincsnet, storage: .inMemory, serverURL: "http://127.0.0.1:1"
        )
        let results = await engine.prepare(
            address: "tb1zwh0xkyej7ay9rm3lz6ad866xc6rsgd560pzzy4jt0chrjhces4ksymp53v",
            amount: .exact(1_000), rates: FeeRates(fast: 3, normal: 2, slow: 1)
        )
        XCTAssertEqual(results.count, FeeSpeed.allCases.count)
        for result in results.values {
            guard case .failure(.serverUnreachable) = result else { return XCTFail("Expected the server not to answer") }
        }
    }

    // MARK: - What SHRINCSnet says

    /// Only a reading that can no longer change is kept: in a block, and,
    /// for a payment out, with its spend read.
    func testOnlyAReadingThatCannotChangeIsFinal() {
        let unread = ShrincsnetReading(height: 4_048, blockTime: nil, spends: [], keyTypes: [], p2mrOutputs: 1)
        XCTAssertFalse(unread.isFinal(outgoing: true), "in a block, but the explorer has not read its spend yet")
        XCTAssertTrue(unread.isFinal(outgoing: false))
        let waiting = ShrincsnetReading(height: nil, blockTime: nil, spends: ["p2mr_c2"], keyTypes: ["shrincs"], p2mrOutputs: 1)
        XCTAssertFalse(waiting.isFinal(outgoing: true), "read, but not in a block")
        let read = ShrincsnetReading(height: 4_048, blockTime: nil, spends: ["p2mr_c2"], keyTypes: ["shrincs"], p2mrOutputs: 1)
        XCTAssertTrue(read.isFinal(outgoing: true))
    }

    /// The node saying it already has a transaction is the node having it,
    /// and an answer sent as a server-sent event reads as a plain one does.
    func testTheBroadcasterTakesAlreadyHadAndEventAnswers() {
        let already = Data(#"{"result":{"content":[{"type":"text","text":"explorer API 400: sendrawtransaction RPC error: {\"code\":-27,\"message\":\"Transaction already in block chain\"}"}],"isError":true},"jsonrpc":"2.0","id":1}"#.utf8)
        XCTAssertEqual(ShrincsnetBroadcaster.read(already), .accepted(txid: nil))
        let inMempool = Data(#"{"result":{"content":[{"type":"text","text":"explorer API 400: txn-already-in-mempool"}],"isError":true}}"#.utf8)
        XCTAssertEqual(ShrincsnetBroadcaster.read(inMempool), .accepted(txid: nil))

        let plain = #"{"result":{"content":[{"type":"text","text":"{\"txid\": \"ab\"}"}]},"jsonrpc":"2.0","id":1}"#
        let event = Data("event: message\ndata: \(plain)\n\n".utf8)
        XCTAssertEqual(ShrincsnetBroadcaster.read(ShrincsnetHTTP.json(fromMCP: event)), .accepted(txid: "ab"))
        XCTAssertEqual(ShrincsnetHTTP.json(fromMCP: Data(plain.utf8)), Data(plain.utf8))
    }
}
