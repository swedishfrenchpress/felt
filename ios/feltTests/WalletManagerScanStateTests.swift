import XCTest
@testable import felt

/// Tracks `WalletManager.isScanningHistory` across fresh wallets, initial full
/// scans, and unreachable servers, and checks that newest blocks load in
/// parallel with syncs and across server failover.
@MainActor
final class WalletManagerScanStateTests: XCTestCase {
    private static let deadServer = "http://127.0.0.1:1"

    private var server: FakeEsploraServer!
    private var directory: URL!
    private var suiteName: String!
    private var defaults: UserDefaults!
    private var keychain: KeychainService!

    override func setUp() async throws {
        let id = UUID().uuidString
        directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("felt-scan-state-\(id)", isDirectory: true)
        suiteName = "felt-scan-state-tests-\(id)"
        defaults = UserDefaults(suiteName: suiteName)
        keychain = KeychainService(serviceName: "com.swedishfrenchpress.felt.tests.\(id)")
    }

    override func tearDown() async throws {
        server?.stop()
        try? keychain.deleteMnemonic()
        defaults.removePersistentDomain(forName: suiteName)
        try? FileManager.default.removeItem(at: directory)
    }

    private func makeManager(
        serverURL: String,
        backupServers: @escaping (BitcoinNetwork, String) -> [String] = { _, _ in [] }
    ) -> WalletManager {
        let settings = SettingsStore(storage: InMemoryStorage())
        settings.network = BitcoinNetwork.regtest.rawValue
        settings.setServerURL(serverURL, network: .regtest)
        return WalletManager(
            engine: WalletEngine(), settingsStore: settings, defaults: defaults,
            keychainService: keychain, storeDirectory: directory, backupServers: backupServers
        )
    }

    private func waitUntil(_ what: String, _ condition: @escaping () -> Bool) async throws {
        for _ in 0..<100 {
            if condition() { return }
            try await Task.sleep(for: .milliseconds(50))
        }
        XCTFail("Timed out waiting until \(what)")
    }

    func testNewWalletNeverEntersInitialHistoryScan() async throws {
        server = try FakeEsploraServer()
        let manager = makeManager(serverURL: server.url)

        try await manager.createNewWallet()
        XCTAssertFalse(manager.isScanningHistory)
    }

    func testInitialFullScanReportsScanningUntilFinished() async throws {
        server = try FakeEsploraServer(holding: true)
        let manager = makeManager(serverURL: server.url)

        try await manager.restoreWallet(mnemonic: TestWallet.mnemonic)
        XCTAssertTrue(manager.isScanningHistory, "A fresh restored store owes a full scan")

        manager.completeOnboarding()
        // Both `fullScan()` (chain tip) and the parallel `recentBlocks()` call
        // hit `GET /blocks` while the server holds answers.
        try await waitUntil("the full scan and blocks request reach the server") {
            self.server.requests.filter { $0 == "GET /blocks" }.count >= 2
        }
        XCTAssertTrue(manager.isScanningHistory, "Still scanning while the server holds the scan")

        server.release()
        try await waitUntil("the initial full scan completes") { !manager.isScanningHistory }
        try await waitUntil("the newest blocks arrive") { !manager.recentBlocks.isEmpty }
        XCTAssertFalse(manager.isServerUnreachable)
    }

    func testUnreachableServerClearsScanningState() async throws {
        let manager = makeManager(serverURL: Self.deadServer)

        try await manager.restoreWallet(mnemonic: TestWallet.mnemonic)
        XCTAssertTrue(manager.isScanningHistory)

        manager.completeOnboarding()
        try await waitUntil("the wallet reports the server unreachable") { manager.isServerUnreachable }
        XCTAssertFalse(manager.isScanningHistory, "Failed scan must stop spinning and fall back")
    }

    func testBackupFailoverStillLoadsRecentBlocks() async throws {
        server = try FakeEsploraServer()
        let backupURL = server.url
        let manager = makeManager(serverURL: Self.deadServer) { _, _ in [backupURL] }

        try await manager.restoreWallet(mnemonic: TestWallet.mnemonic)
        manager.completeOnboarding()

        try await waitUntil("the backup server supplies the newest blocks") {
            !manager.isScanningHistory && !manager.recentBlocks.isEmpty
        }
        XCTAssertFalse(manager.isServerUnreachable)
        XCTAssertEqual(manager.standInServer, backupURL)
    }
}
