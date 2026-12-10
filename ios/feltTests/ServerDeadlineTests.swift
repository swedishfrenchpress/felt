import XCTest
@testable import felt

/// A server that takes a request and does not answer in time: the round with
/// it ends at felt's own deadline, the wallet's turn is free again, and the
/// wallet asks its other server. The deadline grows with the addresses asked
/// about, the server is left alone while a round given up on still runs, and
/// a stand-in server is kept only for a while.
@MainActor
final class ServerDeadlineTests: XCTestCase {
    private var servers: [FakeEsploraServer] = []
    private var directory: URL!
    private var suiteName: String!
    private var defaults: UserDefaults!
    private var keychain: KeychainService!

    override func setUp() async throws {
        let id = UUID().uuidString
        directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("felt-deadline-\(id)", isDirectory: true)
        suiteName = "felt-deadline-tests-\(id)"
        defaults = UserDefaults(suiteName: suiteName)
        keychain = KeychainService(serviceName: "com.swedishfrenchpress.felt.tests.\(id)")
        WalletEngine.syncDeadline = .milliseconds(400)
        WalletEngine.scanDeadline = .milliseconds(400)
        WalletEngine.deadlinePerScript = .milliseconds(10)
    }

    override func tearDown() async throws {
        WalletEngine.syncDeadline = .seconds(30)
        WalletEngine.scanDeadline = .seconds(60)
        WalletEngine.deadlinePerScript = .seconds(1)
        WalletManager.standInLifetime = 5 * 60
        // Lets anything still held go, so no test leaves a request behind.
        servers.forEach { $0.stop() }
        try? keychain.deleteMnemonic()
        defaults.removePersistentDomain(forName: suiteName)
        try? FileManager.default.removeItem(at: directory)
    }

    private func server(holding: Bool = false) throws -> FakeEsploraServer {
        let made = try FakeEsploraServer(holding: holding)
        servers.append(made)
        return made
    }

    private func makeManager(own: String, backup: String?) -> WalletManager {
        let settings = SettingsStore(storage: InMemoryStorage())
        settings.network = BitcoinNetwork.regtest.rawValue
        settings.setServerURL(own, network: .regtest)
        return WalletManager(
            engine: WalletEngine(), settingsStore: settings, defaults: defaults,
            keychainService: keychain, storeDirectory: directory,
            backupServers: { _, _ in backup.map { [$0] } ?? [] }
        )
    }

    /// Restores the test wallet and has `server` show a payment of 50,000 sat to it.
    private func restore(_ manager: WalletManager, paymentOn server: FakeEsploraServer) async throws {
        try await manager.restoreWallet(mnemonic: TestWallet.mnemonic)
        let script = try await manager.engine.scriptForTesting(change: false, index: 0)
        let payment = TestWallet.transaction(paying: 50_000, to: script, seed: 7)
        server.add(transaction: payment, txid: TestWallet.txid(of: payment), paying: script, value: 50_000)
        manager.completeOnboarding()
    }

    func testASyncOnASilentServerEndsAtItsDeadline() async throws {
        let silent = try server(holding: true)
        let engine = WalletEngine()
        _ = try await engine.open(
            mnemonic: TestWallet.mnemonic, network: .regtest, storage: .inMemory, serverURL: silent.url
        )

        let started = Date()
        do {
            _ = try await engine.sync()
            XCTFail("A server that never answered cannot have synced the wallet")
        } catch {
            XCTAssertEqual(error as? WalletError, .serverUnreachable)
        }
        XCTAssertLessThan(Date().timeIntervalSince(started), 5, "The sync waited past its deadline")

        // The wallet's turn is free again: the next round is not stuck behind the silent one.
        let next = await finishes(within: 5) { _ = try? await engine.sync() }
        XCTAssertTrue(next, "The next sync waited behind the one that never ended")
    }

    func testARoundsWaitGrowsWithTheAddressesAskedAbout() {
        WalletEngine.deadlinePerScript = .seconds(1)
        XCTAssertEqual(WalletEngine.allowance(base: .seconds(30), scripts: 0), .seconds(30))
        XCTAssertEqual(WalletEngine.allowance(base: .seconds(30), scripts: 4), .seconds(34))
        // A wallet with hundreds of addresses is given the time to ask about them all.
        XCTAssertEqual(WalletEngine.allowance(base: .seconds(60), scripts: 600), .seconds(660))
    }

    func testAServerIsNotAskedAgainWhileARoundGivenUpOnStillRuns() async throws {
        let silent = try server(holding: true)
        let engine = WalletEngine()
        _ = try await engine.open(
            mnemonic: TestWallet.mnemonic, network: .regtest, storage: .inMemory, serverURL: silent.url
        )
        _ = try? await engine.sync()
        let askedSoFar = silent.requests.count
        XCTAssertGreaterThan(askedSoFar, 0)

        // The first round is still waiting on the server. A second is refused at once.
        let started = Date()
        do {
            _ = try await engine.sync()
            XCTFail("A server with a round still running against it was asked again")
        } catch {
            XCTAssertEqual(error as? WalletError, .serverUnreachable)
        }
        XCTAssertLessThan(Date().timeIntervalSince(started), 0.3, "It waited instead of refusing at once")
        XCTAssertEqual(silent.requests.count, askedSoFar, "No new request reached the server")

        // The server answers, the first round ends, and the server is asked again.
        silent.release()
        var synced = false
        for _ in 0..<200 where !synced {
            synced = (try? await engine.sync()) != nil
            if !synced { try await Task.sleep(for: .milliseconds(50)) }
        }
        XCTAssertTrue(synced, "The server stayed shut out after its round had ended")
    }

    func testAWalletWhoseServerGoesSilentIsAnsweredByTheBackup() async throws {
        let silent = try server(holding: true)
        let backup = try server()
        let manager = makeManager(own: silent.url, backup: backup.url)

        try await restore(manager, paymentOn: backup)
        await manager.sync()

        try await eventually("the payment the backup knows of is on screen") { manager.transactions.count == 1 }
        XCTAssertFalse(manager.isServerUnreachable, "One server answered, so nothing is wrong")
        XCTAssertEqual(manager.standInServer, backup.url)
    }

    func testAStandInGivesWayToTheWalletsOwnServerOnceItIsOld() async throws {
        // Not about deadlines: the wallet's own server fails by hanging up,
        // and no round may be left running against it.
        WalletEngine.syncDeadline = .seconds(30)
        WalletEngine.scanDeadline = .seconds(60)
        let own = try server()
        let backup = try server()
        let manager = makeManager(own: own.url, backup: backup.url)

        // The wallet's own server hangs up on every request, so the backup stands in.
        own.drop(next: 1_000)
        try await restore(manager, paymentOn: backup)
        await manager.sync()
        try await eventually("the backup stands in") { manager.standInServer == backup.url }

        // The wallet's own server answers again, and the stand-in is old.
        own.drop(next: 0)
        WalletManager.standInLifetime = 0
        let askedBefore = own.requests.count
        await manager.sync()

        XCTAssertNil(manager.standInServer, "The wallet is on its own server again")
        XCTAssertGreaterThan(own.requests.count, askedBefore, "The wallet's own server was asked first")
    }
}
