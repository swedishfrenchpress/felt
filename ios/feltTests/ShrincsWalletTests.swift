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
    }

    override func tearDown() async throws {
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
        let decoder = JSONDecoder()
        decoder.keyDecodingStrategy = .convertFromSnakeCase
        return try decoder.decode(ShrincsFacts.self, from: Data(json.utf8))
    }

    /// The words always bring back the same address. Checked on SHRINCSnet,
    /// where this address received and spent coins on 2026-12-15.
    func testTheWordsMakeTheSameAddress() async throws {
        let account = ShrincsKeys.account(mnemonic: TestWallet.mnemonic)
        let described = try await account.describe()
        XCTAssertEqual(described.address, "tb1zwqxwmd4mdh8mzercf5zgz9krrmvm6xapdlp3lufxnk9txfez2wsqqkv4ss")
        XCTAssertEqual(account.shrincsSeed.count, 48)
        XCTAssertEqual(account.p521Seed.count, 32)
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
        XCTAssertEqual(address.address, "tb1zwqxwmd4mdh8mzercf5zgz9krrmvm6xapdlp3lufxnk9txfez2wsqqkv4ss")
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

    /// SHRINCSnet's explorer says which leaf each input was spent through.
    func testTheLookupReadsSHRINCSnetsAnswer() throws {
        let summary = #"{"summary":{"txid":"afaa","status":{"confirmed":true,"block_height":4048,"block_time":1797362238},"p2mr":{"outputs":2,"spends":["pqc (0xc2)"]}}}"#
        let envelope: [String: Any] = ["jsonrpc": "2.0", "id": 1, "result": ["content": [["type": "text", "text": summary]]]]
        let reading = try XCTUnwrap(ShrincsnetLookup.read(try JSONSerialization.data(withJSONObject: envelope)))
        XCTAssertEqual(reading.height, 4048)
        XCTAssertTrue(reading.spentThroughSHRINCS)
        XCTAssertEqual(reading.p2mrOutputs, 2)

        let waiting = #"{"summary":{"status":{"confirmed":false},"p2mr":{"outputs":1,"spends":["ecc (0xc4)"]}}}"#
        let other: [String: Any] = ["result": ["content": [["type": "text", "text": waiting]]]]
        let unconfirmed = try XCTUnwrap(ShrincsnetLookup.read(try JSONSerialization.data(withJSONObject: other)))
        XCTAssertNil(unconfirmed.height)
        XCTAssertFalse(unconfirmed.spentThroughSHRINCS)
        XCTAssertNil(ShrincsnetLookup.read(Data("nonsense".utf8)))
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
        let waiting = ShrincsnetReading(height: nil, blockTime: nil, spends: [], p2mrOutputs: 1)
        store.keep(waiting, txid: "a")
        XCTAssertNil(store.reading(txid: "a"), "a reading before its block can still change")
        let final = ShrincsnetReading(height: 4_048, blockTime: Date(timeIntervalSince1970: 1_800_000_000), spends: ["pqc (0xc2)"], p2mrOutputs: 2)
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
}
