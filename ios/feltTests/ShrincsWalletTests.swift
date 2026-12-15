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
}
