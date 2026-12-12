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
        try? keychain.deleteSynchronizableMnemonic()
        try? keychain.deleteSynchronizableBackupDate()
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
        try await eventually("the old scan reaches the server") { self.server.requests.count == 1 }
        _ = await finishes(within: 2) { try? await manager.deleteWallet() }

        try await manager.restoreWallet(mnemonic: TestWallet.mnemonic)
        manager.completeOnboarding()
        try await eventually("the new scan reaches the server") { self.server.requests.count == 2 }
        XCTAssertEqual(manager.transactions, [])

        server.release()
        try await eventually("the new wallet shows its payment") { manager.transactions.count == 1 }
        XCTAssertFalse(manager.isServerUnreachable)
        XCTAssertFalse(manager.needsOnboarding)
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

    // MARK: - iCloud backup overwrite protection

    func testDeleteFollowedByCreateWalletDoesNotOverwriteICloudBackup() async throws {
        server = try FakeEsploraServer()
        let manager = makeManager()
        try await manager.restoreWallet(mnemonic: TestWallet.mnemonic)
        try keychain.saveSynchronizableMnemonic(TestWallet.mnemonic)
        defaults.set(true, forKey: StorageKeys.iCloudBackupEnabled)

        try await manager.deleteWallet()
        XCTAssertFalse(manager.iCloudBackupEnabled, "Delete clears the local auto-backup flag")
        XCTAssertEqual(
            try keychain.loadSynchronizableMnemonic(),
            TestWallet.mnemonic,
            "Delete preserves the remote iCloud Keychain backup"
        )

        try await manager.createNewWallet()
        XCTAssertFalse(manager.iCloudBackupEnabled, "A fresh wallet does not auto-enable iCloud backup")
        XCTAssertTrue(manager.hasDifferentICloudBackup())
        XCTAssertEqual(
            try keychain.loadSynchronizableMnemonic(),
            TestWallet.mnemonic,
            "Creating a new wallet must never overwrite an existing iCloud backup"
        )
    }

    func testCreatingNewWalletWithStaleICloudFlagPreservesExistingBackup() async throws {
        server = try FakeEsploraServer()
        let manager = makeManager()
        try keychain.saveSynchronizableMnemonic(TestWallet.mnemonic)
        // Simulate an older app version that left the flag enabled after delete.
        defaults.set(true, forKey: StorageKeys.iCloudBackupEnabled)

        try await manager.createNewWallet()

        XCTAssertFalse(manager.iCloudBackupEnabled)
        XCTAssertTrue(manager.hasDifferentICloudBackup())
        XCTAssertEqual(try keychain.loadSynchronizableMnemonic(), TestWallet.mnemonic)
    }

    func testRestoringDifferentWalletDoesNotOverwriteICloudBackup() async throws {
        server = try FakeEsploraServer()
        let manager = makeManager()
        let otherSeed = "zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo wrong"
        try await manager.restoreWallet(mnemonic: TestWallet.mnemonic)
        try keychain.saveSynchronizableMnemonic(TestWallet.mnemonic)
        defaults.set(true, forKey: StorageKeys.iCloudBackupEnabled)

        try await manager.restoreWallet(mnemonic: otherSeed, keepingOnboardingCompleted: true)

        XCTAssertFalse(manager.iCloudBackupEnabled)
        XCTAssertTrue(manager.hasDifferentICloudBackup())
        XCTAssertEqual(try keychain.loadSynchronizableMnemonic(), TestWallet.mnemonic)
    }

    func testRestoringSameSeedPreservesICloudBackupFlag() async throws {
        server = try FakeEsploraServer()
        let manager = makeManager()
        try await manager.restoreWallet(mnemonic: TestWallet.mnemonic)
        try keychain.saveSynchronizableMnemonic(TestWallet.mnemonic)
        defaults.set(true, forKey: StorageKeys.iCloudBackupEnabled)

        try await manager.restoreWallet(mnemonic: TestWallet.mnemonic, keepingOnboardingCompleted: true)

        XCTAssertTrue(manager.iCloudBackupEnabled)
        XCTAssertFalse(manager.hasDifferentICloudBackup())
        XCTAssertEqual(try keychain.loadSynchronizableMnemonic(), TestWallet.mnemonic)
    }

    func testDeletingWalletAdvancesShellGenerationWithoutResettingInPlaceSettingsActions() async throws {
        server = try FakeEsploraServer()
        let manager = makeManager()
        try await manager.restoreWallet(mnemonic: TestWallet.mnemonic)
        manager.completeOnboarding()
        XCTAssertEqual(manager.shellGeneration, 0)

        await manager.setNetwork(.signet)
        XCTAssertEqual(manager.shellGeneration, 0, "Changing networks in Settings must keep the Settings stack alive")

        try await manager.restoreWallet(mnemonic: TestWallet.mnemonic, keepingOnboardingCompleted: true)
        XCTAssertEqual(manager.shellGeneration, 0, "In-app restore must keep its scan screen alive")

        try await manager.deleteWallet()
        XCTAssertEqual(manager.shellGeneration, 1, "Deleting the wallet must retire the previous tab shell identity")

        try await manager.restoreWallet(mnemonic: TestWallet.mnemonic)
        manager.completeOnboarding()
        XCTAssertEqual(manager.shellGeneration, 1)

        try await manager.deleteWallet()
        XCTAssertEqual(manager.shellGeneration, 2)
    }
}
