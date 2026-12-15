import ShrincsKit
import XCTest
@testable import felt

/// The quantum account on SHRINCSnet: its keys come from the words, and only
/// words made in this app may keep a SHRINCS counter.
@MainActor
final class QuantumAccountTests: XCTestCase {
    private var directory: URL!
    private var suiteName: String!
    private var defaults: UserDefaults!
    private var keychain: KeychainService!

    override func setUp() async throws {
        let id = UUID().uuidString
        directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("felt-quantum-\(id)", isDirectory: true)
        suiteName = "felt-quantum-tests-\(id)"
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

    /// The words always bring back the same address. Checked on SHRINCSnet,
    /// where this address received and spent coins on 2026-12-15.
    func testTheWordsMakeTheSameAddress() async throws {
        let account = QuantumAccountManager.account(mnemonic: TestWallet.mnemonic)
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
        let fresh = try await QuantumAccountManager.account(mnemonic: made).describe()
        XCTAssertEqual(fresh.signing.kind, .stateful)
        XCTAssertEqual(fresh.signing.statefulLeft, 65)

        let restored = makeManager()
        let words = "legal winner thank year wave sausage worth useful legal winner thank yellow"
        try await restored.restoreWallet(mnemonic: words)
        let other = try await QuantumAccountManager.account(mnemonic: words).describe()
        XCTAssertEqual(other.signing.kind, .stateless)
        XCTAssertEqual(other.signing.nextSignatureBytes, 5_777)
    }

    /// A counter copied to another phone could sign twice with one key.
    func testTheCountersStayOutOfBackups() throws {
        let values = try QuantumAccountManager.stateDirectory.resourceValues(forKeys: [.isExcludedFromBackupKey])
        XCTAssertEqual(values.isExcludedFromBackup, true)
    }

    /// A move between the wallet and its account reads as a move, as a vault
    /// move does, and History finds it by the account's name.
    func testMovesAreNamedAsMoves() {
        let waiting = WalletTransaction(
            id: "aa", amount: 20_000, type: .outgoing, date: Date(), status: .pending
        )
        XCTAssertEqual(waiting.displayTitle(vaultMove: nil, quantumMove: .into), "Moving into quantum")
        var landed = WalletTransaction(id: "bb", amount: 18_450, type: .incoming, date: Date(), status: .completed)
        XCTAssertEqual(landed.displayTitle(vaultMove: nil, quantumMove: .outOf), "Moved out of quantum")
        XCTAssertTrue(HistorySearch.matches(query: "quantum acc", transaction: landed, quantumMove: .outOf))
        landed.status = .completed
        XCTAssertFalse(HistorySearch.matches(query: "quantum acc", transaction: landed))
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
