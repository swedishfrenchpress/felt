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

    func testARestoresScanIsTriedOnceMoreWhenItsServerStalls() async throws {
        WalletManager.scanRetryPause = .milliseconds(50)
        defer { WalletManager.scanRetryPause = .seconds(2) }
        let settings = SettingsStore(storage: InMemoryStorage())
        settings.network = BitcoinNetwork.regtest.rawValue
        settings.setServerURL(backup.url, network: .regtest)
        let manager = WalletManager(
            engine: WalletEngine(), settingsStore: settings, defaults: defaults,
            keychainService: keychain, storeDirectory: directory, backupServers: { _, _ in [] }
        )
        try await manager.restoreWallet(mnemonic: TestWallet.mnemonic)
        let script = try await manager.engine.scriptForTesting(change: false, index: 0)
        let payment = TestWallet.transaction(paying: 50_000, to: script, seed: 7)
        backup.add(transaction: payment, txid: TestWallet.txid(of: payment), paying: script, value: 50_000)

        // The first request goes unanswered, so the first scan fails.
        backup.drop(next: 1)
        try await manager.scanForFunds()

        XCTAssertEqual(manager.transactions.count, 1, "The second try found the payment")
        XCTAssertFalse(manager.isServerUnreachable)
        try await waitUntil("the newest blocks follow the scan") { !manager.recentBlocks.isEmpty }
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

    func testFeeRatesLoadFromA203StandInAndFallBackToOwnServerWhenStandInHasNone() async throws {
        let own = try FakeEsploraServer(genesisHash: FakeEsploraServer.bitcoinGenesisHash)
        let mainnetBackup = try FakeEsploraServer(genesisHash: FakeEsploraServer.bitcoinGenesisHash)
        defer {
            own.stop()
            mainnetBackup.stop()
        }
        own.answerFeeEstimates(status: "503 Service Unavailable", body: "")
        mainnetBackup.answerFeeEstimates(
            status: "203 Non-Authoritative Information",
            body: #"{"1":9,"6":4,"144":1.5}"#
        )

        let settings = SettingsStore(storage: InMemoryStorage())
        settings.network = BitcoinNetwork.bitcoin.rawValue
        settings.setServerURL(own.url, network: .bitcoin)
        let backupURL = mainnetBackup.url
        let manager = WalletManager(
            engine: WalletEngine(), settingsStore: settings, defaults: defaults,
            keychainService: keychain, storeDirectory: directory, backupServers: { _, _ in [backupURL] }
        )
        try await manager.createNewWallet()

        // Active server (own) fails fee estimates -> backup answers with 203.
        let fromBackup = try await manager.loadFeeRates()
        XCTAssertEqual(fromBackup, FeeRates(fast: 9, normal: 4, slow: 1.5))
        XCTAssertNil(manager.standInServer, "Fee fallback does not disturb sync's active server")

        // Fail sync over onto the stand-in server: 203 fee estimates work directly there.
        own.hangUp()
        await manager.sync()
        XCTAssertEqual(manager.standInServer, backupURL)
        let fromStandIn = try await manager.loadFeeRates()
        XCTAssertEqual(fromStandIn, FeeRates(fast: 9, normal: 4, slow: 1.5))

        // When the stand-in has no fee estimates and the wallet's own server
        // is back, the wallet's own server supplies them.
        own.resumeAnswering()
        own.answerFeeEstimates(status: "200 OK", body: #"{"1":15,"6":7,"144":3}"#)
        mainnetBackup.answerFeeEstimates(status: "503 Service Unavailable", body: "")
        let fromOwn = try await manager.loadFeeRates()
        XCTAssertEqual(fromOwn, FeeRates(fast: 15, normal: 7, slow: 3))
        XCTAssertEqual(manager.standInServer, backupURL)
    }
}
