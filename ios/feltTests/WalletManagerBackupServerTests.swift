import XCTest
@testable import felt

/// A wallet on the default server asks a second server when the first does
/// not answer, so "Couldn't reach the server" means neither could be reached.
/// A server the user chose is never swapped for another.
@MainActor
final class WalletManagerBackupServerTests: XCTestCase {
    /// Nothing listens here: a connection is refused at once.
    private static let deadServer = "http://127.0.0.1:1"

    private var backup: FakeEsploraServer!
    private var directory: URL!
    private var suiteName: String!
    private var defaults: UserDefaults!
    private var keychain: KeychainService!

    override func setUp() async throws {
        let id = UUID().uuidString
        directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("felt-backup-\(id)", isDirectory: true)
        suiteName = "felt-backup-tests-\(id)"
        defaults = UserDefaults(suiteName: suiteName)
        keychain = KeychainService(serviceName: "com.swedishfrenchpress.felt.tests.\(id)")
        backup = try FakeEsploraServer()
    }

    override func tearDown() async throws {
        backup?.stop()
        try? keychain.deleteMnemonic()
        defaults.removePersistentDomain(forName: suiteName)
        try? FileManager.default.removeItem(at: directory)
    }

    /// A manager on Regtest whose own server is dead.
    private func makeManager(backupServers: @escaping (BitcoinNetwork, String) -> [String]) -> WalletManager {
        let settings = SettingsStore(storage: InMemoryStorage())
        settings.network = BitcoinNetwork.regtest.rawValue
        settings.setServerURL(Self.deadServer, network: .regtest)
        return WalletManager(
            engine: WalletEngine(), settingsStore: settings, defaults: defaults,
            keychainService: keychain, storeDirectory: directory, backupServers: backupServers
        )
    }

    private func restoreWithAPaymentOnTheBackup(_ manager: WalletManager) async throws {
        try await manager.restoreWallet(mnemonic: TestWallet.mnemonic)
        let script = try await manager.engine.scriptForTesting(change: false, index: 0)
        let payment = TestWallet.transaction(paying: 50_000, to: script, seed: 7)
        backup.add(transaction: payment, txid: TestWallet.txid(of: payment), paying: script, value: 50_000)
        manager.completeOnboarding()
    }

    private func waitUntil(_ what: String, _ condition: @escaping () -> Bool) async throws {
        for _ in 0..<100 {
            if condition() { return }
            try await Task.sleep(for: .milliseconds(100))
        }
        XCTFail("Timed out waiting until \(what)")
    }

    func testTheBackupIsAskedWhenTheWalletsServerDoesNotAnswer() async throws {
        let backupURL = backup.url
        let manager = makeManager { _, _ in [backupURL] }

        try await restoreWithAPaymentOnTheBackup(manager)

        try await waitUntil("the payment the backup knows of is on screen") { manager.transactions.count == 1 }
        XCTAssertEqual(manager.transactions.first?.amount, 50_000)
        XCTAssertFalse(manager.isServerUnreachable, "One server answered, so nothing is wrong")
        XCTAssertEqual(manager.standInServer, backupURL)
        XCTAssertEqual(manager.serverURL, Self.deadServer, "The wallet's own server setting is untouched")
    }

    func testWithNoBackupTheWalletSaysItCannotReachTheServer() async throws {
        let manager = makeManager { _, _ in [] }

        try await restoreWithAPaymentOnTheBackup(manager)

        try await waitUntil("the wallet gives up on its only server") { manager.isServerUnreachable }
        XCTAssertEqual(manager.transactions.count, 0)
        XCTAssertNil(manager.standInServer)
        XCTAssertEqual(backup.requests, [], "A server nobody chose was never asked")
    }

    func testAServerTheUserChoseHasNoBackup() {
        XCTAssertEqual(
            WalletManager.standardBackupServers(network: .bitcoin, server: "https://blockstream.info/api"),
            ["https://mempool.space/api"]
        )
        XCTAssertEqual(
            WalletManager.standardBackupServers(network: .bitcoin, server: "https://my-own-server.example/api"), []
        )
        XCTAssertEqual(WalletManager.standardBackupServers(network: .regtest, server: "http://localhost:3000"), [])
    }
}
