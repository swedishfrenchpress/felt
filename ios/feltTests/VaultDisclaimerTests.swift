import XCTest
@testable import felt

@MainActor
final class VaultDisclaimerTests: XCTestCase {
    private var directory: URL!
    private var suiteName: String!
    private var defaults: UserDefaults!
    private var keychain: KeychainService!

    override func setUp() async throws {
        let id = UUID().uuidString
        directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("felt-disclaimer-\(id)", isDirectory: true)
        suiteName = "felt-disclaimer-tests-\(id)"
        defaults = UserDefaults(suiteName: suiteName)
        keychain = KeychainService(serviceName: "com.swedishfrenchpress.felt.tests.\(id)")
    }

    override func tearDown() async throws {
        try? keychain.deleteMnemonic()
        defaults.removePersistentDomain(forName: suiteName)
        try? FileManager.default.removeItem(at: directory)
    }

    private func makeManager(network: BitcoinNetwork) -> WalletManager {
        let settings = SettingsStore(storage: InMemoryStorage())
        settings.network = network.rawValue
        settings.setServerURL("http://127.0.0.1:1", network: network)
        return WalletManager(
            engine: WalletEngine(),
            settingsStore: settings,
            defaults: defaults,
            keychainService: keychain,
            storeDirectory: directory
        )
    }

    func testDisclaimerAppliesToMainnetOnly() {
        XCTAssertTrue(WalletManager.requiresVaultDisclaimer(network: .bitcoin, accepted: false))
        XCTAssertFalse(WalletManager.requiresVaultDisclaimer(network: .bitcoin, accepted: true))
        XCTAssertFalse(WalletManager.requiresVaultDisclaimer(network: .signet, accepted: false))
        XCTAssertFalse(WalletManager.requiresVaultDisclaimer(network: .signet, accepted: true))
        #if DEBUG
        XCTAssertFalse(WalletManager.requiresVaultDisclaimer(network: .regtest, accepted: false))
        #endif
    }

    func testAcceptancePersistsForWalletAndResetsOnDelete() async throws {
        let manager = makeManager(network: .bitcoin)
        XCTAssertFalse(manager.hasAcceptedVaultDisclaimer)
        XCTAssertTrue(manager.requiresVaultDisclaimer)

        manager.acceptVaultDisclaimer()
        XCTAssertTrue(manager.hasAcceptedVaultDisclaimer)
        XCTAssertFalse(manager.requiresVaultDisclaimer)

        // Persists across a fresh manager reading the same defaults suite.
        let reloaded = makeManager(network: .bitcoin)
        XCTAssertTrue(reloaded.hasAcceptedVaultDisclaimer)
        XCTAssertFalse(reloaded.requiresVaultDisclaimer)

        // Deleting the wallet clears `wallet.*` defaults, resetting the disclaimer.
        try await reloaded.deleteWallet()
        XCTAssertFalse(reloaded.hasAcceptedVaultDisclaimer)
        XCTAssertTrue(reloaded.requiresVaultDisclaimer)
    }

    func testSignetSkipsDisclaimerWithoutWaivingMainnet() {
        let signet = makeManager(network: .signet)
        XCTAssertFalse(signet.requiresVaultDisclaimer)

        let mainnet = makeManager(network: .bitcoin)
        XCTAssertTrue(mainnet.requiresVaultDisclaimer)
    }
}
