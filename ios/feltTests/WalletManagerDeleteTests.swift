import VaultKit
import XCTest
@testable import felt

/// Deleting the wallet, or replacing it, while the server is slow to answer.
/// The tap must be answered at once, and whatever the server says afterwards
/// belongs to a wallet that is gone: it must never reach the screen, the disk
/// or the wallet that comes next.
///
/// Each test has a keychain entry, a store folder and settings of its own, so
/// nothing here touches the wallet installed in the app the tests run in.
@MainActor
final class WalletManagerDeleteTests: XCTestCase {
    private var server: FakeEsploraServer!
    private var directory: URL!
    private var suiteName: String!
    private var defaults: UserDefaults!
    private var keychain: KeychainService!

    override func setUp() async throws {
        let id = UUID().uuidString
        directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("felt-manager-\(id)", isDirectory: true)
        suiteName = "felt-manager-tests-\(id)"
        defaults = UserDefaults(suiteName: suiteName)
        keychain = KeychainService(serviceName: "com.swedishfrenchpress.felt.tests.\(id)")
    }

    override func tearDown() async throws {
        server?.stop()
        try? keychain.deleteMnemonic()
        defaults.removePersistentDomain(forName: suiteName)
        try? FileManager.default.removeItem(at: directory)
    }

    /// A manager on Regtest whose server is the test's own.
    private func makeManager() -> WalletManager {
        let settings = SettingsStore(storage: InMemoryStorage())
        settings.network = BitcoinNetwork.regtest.rawValue
        settings.setServerURL(server.url, network: .regtest)
        // Nothing on Signet answers: a wallet moved there fails fast and
        // never leaves this machine.
        settings.setServerURL("http://127.0.0.1:1", network: .signet)
        return WalletManager(
            engine: WalletEngine(),
            settingsStore: settings,
            defaults: defaults,
            keychainService: keychain,
            storeDirectory: directory
        )
    }

    /// Restores the test seed, has the server show an unconfirmed payment to
    /// its first address, and starts the wallet's regular sync, which owes
    /// the restore a full scan.
    private func restoreAndStartSyncing(_ manager: WalletManager) async throws {
        try await manager.restoreWallet(mnemonic: TestWallet.mnemonic)
        let script = try await manager.engine.scriptForTesting(change: false, index: 0)
        let payment = TestWallet.transaction(paying: 50_000, to: script, seed: 9)
        server.add(transaction: payment, txid: TestWallet.txid(of: payment), paying: script, value: 50_000)
        manager.completeOnboarding()
    }

    private func storedFiles() -> [String] {
        (try? FileManager.default.contentsOfDirectory(atPath: directory.path)) ?? []
    }

    /// Time for an answer that is on its way to be handled, where the point
    /// is that nothing happens.
    private func settle() async throws {
        try await Task.sleep(for: .milliseconds(400))
    }

    func testASyncPublishesWhatTheServerShows() async throws {
        server = try FakeEsploraServer()
        let manager = makeManager()

        try await restoreAndStartSyncing(manager)

        try await eventually("the payment is on screen") { manager.transactions.count == 1 }
        XCTAssertEqual(manager.transactions.first?.amount, 50_000)
        XCTAssertFalse(manager.isServerUnreachable)
    }

    func testDeletingTheWalletDoesNotWaitForTheServer() async throws {
        server = try FakeEsploraServer(holding: true)
        let manager = makeManager()
        try await restoreAndStartSyncing(manager)
        try await eventually("the scan reaches the server") { !self.server.requests.isEmpty }

        let deletedInTime = await finishes(within: 2) { try? await manager.deleteWallet() }

        XCTAssertTrue(deletedInTime, "Delete waited for the server")
        XCTAssertEqual(server.answers, [], "The server has not answered yet")
        XCTAssertTrue(manager.needsOnboarding, "The app is back on the welcome screen")
        XCTAssertNil(try keychain.loadMnemonic())
        XCTAssertEqual(storedFiles(), [])
    }

    func testAnAnswerThatArrivesAfterDeleteBringsNothingBack() async throws {
        server = try FakeEsploraServer(holding: true)
        let manager = makeManager()
        try await restoreAndStartSyncing(manager)
        try await eventually("the scan reaches the server") { !self.server.requests.isEmpty }
        _ = await finishes(within: 2) { try? await manager.deleteWallet() }

        server.release()
        try await server.goesQuiet()
        try await settle()

        XCTAssertEqual(manager.balance, 0)
        XCTAssertEqual(manager.transactions, [], "A deleted wallet's history came back")
        XCTAssertFalse(manager.hasLoadedTransactions)
        XCTAssertNil(manager.receiveAddress)
        XCTAssertFalse(manager.isServerUnreachable)
        XCTAssertTrue(manager.needsOnboarding)
        XCTAssertEqual(storedFiles(), [], "A deleted store was written again")
        XCTAssertNil(try keychain.loadMnemonic())
    }

    /// A server that gives up after the delete must not leave the next wallet
    /// marked as out of touch with its server.
    func testAFailureThatArrivesAfterDeleteIsNotReported() async throws {
        server = try FakeEsploraServer(holding: true)
        let manager = makeManager()
        try await restoreAndStartSyncing(manager)
        try await eventually("the scan reaches the server") { !self.server.requests.isEmpty }
        _ = await finishes(within: 2) { try? await manager.deleteWallet() }

        server.hangUp()
        try await server.goesQuiet()
        try await settle()

        XCTAssertFalse(manager.isServerUnreachable)
        XCTAssertEqual(storedFiles(), [])
    }

    /// Delete, then restore the same seed while the old wallet's scan is
    /// still waiting. The new wallet scans for itself at once, and shows what
    /// its own scan found.
    func testAWalletRestoredRightAfterDeleteSyncsForItself() async throws {
        server = try FakeEsploraServer(holding: true)
        let manager = makeManager()
        try await restoreAndStartSyncing(manager)
        try await eventually("the old scan reaches the server") {
            self.server.requests.contains { $0 != "/blocks" }
        }
        _ = await finishes(within: 2) { try? await manager.deleteWallet() }
        let requestsBeforeRestore = server.requests.filter { $0 != "/blocks" }.count

        try await manager.restoreWallet(mnemonic: TestWallet.mnemonic)
        manager.completeOnboarding()
        try await eventually("the new scan reaches the server") {
            self.server.requests.filter { $0 != "/blocks" }.count > requestsBeforeRestore
        }
        XCTAssertEqual(manager.transactions, [])

        server.release()
        try await eventually("the new wallet shows its payment") { manager.transactions.count == 1 }
        XCTAssertFalse(manager.isServerUnreachable)
        XCTAssertFalse(manager.needsOnboarding)
    }

    func testDeletingWalletOnSignetResetsNetworkToBitcoin() async throws {
        let settings = SettingsStore(storage: InMemoryStorage())
        settings.network = BitcoinNetwork.signet.rawValue
        settings.setServerURL("http://127.0.0.1:1", network: .signet)
        let manager = WalletManager(
            engine: WalletEngine(),
            settingsStore: settings,
            defaults: defaults,
            keychainService: keychain,
            storeDirectory: directory
        )
        try await manager.restoreWallet(mnemonic: TestWallet.mnemonic)
        XCTAssertEqual(manager.network, .signet)

        try await manager.deleteWallet()

        XCTAssertEqual(manager.network, .bitcoin)
        XCTAssertEqual(settings.network, BitcoinNetwork.bitcoin.rawValue)
        XCTAssertTrue(manager.needsOnboarding)
    }

    func testMovingToAnotherNetworkDoesNotWaitForTheServer() async throws {
        server = try FakeEsploraServer(holding: true)
        let manager = makeManager()
        try await restoreAndStartSyncing(manager)
        try await eventually("the scan reaches the server") { !self.server.requests.isEmpty }

        let movedInTime = await finishes(within: 2) { await manager.setNetwork(.signet) }

        XCTAssertTrue(movedInTime, "Changing network waited for the server")
        XCTAssertEqual(manager.network, .signet)

        server.release()
        try await server.goesQuiet()
        try await settle()
        XCTAssertEqual(manager.transactions, [], "The Regtest wallet's history reached the Signet wallet")
        XCTAssertEqual(manager.balance, 0)
    }

    // MARK: - Onboarding restore edge cases

    func testRestoringEndsPendingCreatedWalletState() async throws {
        server = try FakeEsploraServer()
        let manager = makeManager()

        try await manager.createNewWallet()
        XCTAssertTrue(manager.hasPendingCreatedWallet, "Unsealed created wallet should be reused on Create retry")

        try await manager.restoreWallet(mnemonic: TestWallet.mnemonic)
        XCTAssertFalse(
            manager.hasPendingCreatedWallet,
            "Backing out of a restore must not reuse the restored seed as a newly created wallet"
        )

        try await manager.createNewWallet()
        XCTAssertTrue(manager.hasPendingCreatedWallet)
        XCTAssertNotEqual(manager.getMnemonicWords().joined(separator: " "), TestWallet.mnemonic)

        manager.completeOnboarding()
        XCTAssertFalse(manager.hasPendingCreatedWallet, "Completing onboarding clears the unsealed-create marker")
    }

    func testVaultRefreshForRestoreAttachesAndFindsVaultFundsDuringOnboarding() async throws {
        server = try FakeEsploraServer()
        let manager = makeManager()
        manager.needsOnboarding = true
        try await manager.restoreWallet(mnemonic: TestWallet.mnemonic)

        let vault = try Vault(
            entropy: VaultManager.entropy(mnemonic: TestWallet.mnemonic, network: .regtest, index: 0),
            level: VaultManager.level,
            network: .regtest
        )
        let walletScript = try await manager.engine.scriptForTesting(change: true, index: 0)
        let fundingTx = TestWallet.transaction(
            outputs: [(vault.scriptPubKey, 25_000), (walletScript, 10_000)],
            seed: 42
        )
        server.add(
            transaction: fundingTx,
            txid: TestWallet.txid(of: fundingTx),
            outputs: [(vault.scriptPubKey, 25_000), (walletScript, 10_000)],
            indexedAt: walletScript
        )

        try await manager.scanForFunds()

        // Fresh VaultManager that has never been attached (fresh-install onboarding).
        let vaultStore = VaultRecordStore(
            directory: directory.appendingPathComponent("vault-test", isDirectory: true),
            legacyDefaults: defaults
        )
        let vaultManager = VaultManager(recordStore: vaultStore)
        let vaultSats = await vaultManager.refreshForRestore(wallet: manager)

        XCTAssertEqual(vaultSats, 25_000, "Fresh-install restore should attach VaultManager and report vaulted sats")
    }
}
