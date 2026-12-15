import XCTest
@testable import felt

/// The Network choice (Bitcoin, Signet, Regtest) is offered in every build,
/// and the wallet starts on the network that was chosen.
@MainActor
final class BitcoinNetworkTests: XCTestCase {
    private var directory: URL!
    private var suiteName: String!
    private var defaults: UserDefaults!
    private var keychain: KeychainService!

    override func setUp() async throws {
        let id = UUID().uuidString
        directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("felt-network-\(id)", isDirectory: true)
        suiteName = "felt-network-tests-\(id)"
        defaults = UserDefaults(suiteName: suiteName)
        keychain = KeychainService(serviceName: "com.swedishfrenchpress.felt.tests.\(id)")
    }

    override func tearDown() async throws {
        try? keychain.deleteMnemonic()
        defaults.removePersistentDomain(forName: suiteName)
        try? FileManager.default.removeItem(at: directory)
    }

    /// A manager whose every server is a local port nothing answers on, so a
    /// sync fails at once and no test leaves this machine.
    private func makeManager(storedNetwork: String? = nil) -> (WalletManager, SettingsStore) {
        let settings = SettingsStore(storage: InMemoryStorage())
        if let storedNetwork { settings.network = storedNetwork }
        for network in BitcoinNetwork.allCases {
            settings.setServerURL("http://127.0.0.1:1", network: network)
        }
        let manager = WalletManager(
            engine: WalletEngine(),
            settingsStore: settings,
            defaults: defaults,
            keychainService: keychain,
            storeDirectory: directory
        )
        return (manager, settings)
    }

    /// The tests run a debug build in the Simulator, the one place Regtest is
    /// offered. SHRINCSnet is in every debug build.
    func testEveryNetworkIsOfferedInTheSimulator() {
        XCTAssertTrue(BitcoinNetwork.offersRegtest)
        XCTAssertTrue(BitcoinNetwork.offersSHRINCSnet)
        XCTAssertEqual(BitcoinNetwork.available, [.bitcoin, .signet, .shrincsnet, .regtest])
    }

    /// The tests run a debug build, so what keeps a release build right is in
    /// the source. Bitcoin and Signet are offered in every build. The only
    /// conditions are the one that keeps Regtest to the Simulator and the one
    /// that keeps SHRINCSnet to debug builds. The Network row in Settings is in
    /// every build.
    func testOnlyRegtestAndSHRINCSnetDependOnTheBuild() throws {
        let app = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()   // feltTests
            .deletingLastPathComponent()   // ios
            .appendingPathComponent("felt")
            .resolvingSymlinksInPath()
        try XCTSkipUnless(
            FileManager.default.fileExists(atPath: app.path),
            "Source tree not readable from the test host"
        )

        let network = try String(
            contentsOf: app.appendingPathComponent("Core/Bitcoin/BitcoinNetwork.swift"), encoding: .utf8
        )
        let conditions = network.split(separator: "\n")
            .map { $0.trimmingCharacters(in: .whitespaces) }
            .filter { $0.hasPrefix("#if") }
        XCTAssertEqual(
            conditions, ["#if DEBUG && targetEnvironment(simulator)", "#if DEBUG"],
            "Only Regtest and SHRINCSnet may depend on the build"
        )
        XCTAssertTrue(
            network.contains("var networks: [BitcoinNetwork] = [.bitcoin, .signet]"),
            "Bitcoin and Signet must be offered in every build"
        )

        let settings = try String(
            contentsOf: app.appendingPathComponent("Views/Settings/SettingsView.swift"), encoding: .utf8
        )
        var conditionalDepth = 0
        var mentions = 0
        for line in settings.split(separator: "\n") {
            let code = line.drop(while: { $0 == " " || $0 == "\t" })
            if code.hasPrefix("#if") { conditionalDepth += 1 }
            if code.hasPrefix("#endif") { conditionalDepth -= 1 }
            guard code.contains("networkRow") else { continue }
            mentions += 1
            XCTAssertEqual(conditionalDepth, 0, "The Network row must be in every build: \(code)")
        }
        XCTAssertGreaterThanOrEqual(mentions, 2, "Settings should define the Network row and show it")
    }

    func testANewInstallStartsOnBitcoin() {
        let (manager, _) = makeManager()
        XCTAssertEqual(manager.network, .bitcoin)
    }

    func testTheWalletStartsOnTheNetworkThatWasChosen() {
        for network in BitcoinNetwork.allCases {
            let (manager, _) = makeManager(storedNetwork: network.rawValue)
            XCTAssertEqual(manager.network, network)
        }
    }

    /// SHRINCSnet always uses its own server, whatever was saved for it.
    func testSHRINCSnetIgnoresASavedServer() async {
        let (manager, _) = makeManager(storedNetwork: "shrincsnet")
        XCTAssertEqual(manager.network, .shrincsnet)
        XCTAssertEqual(manager.serverURL, BitcoinNetwork.shrincsnet.defaultServerURL)
        let result = await manager.setServer(url: "https://blockstream.info/signet/api")
        XCTAssertEqual(result, .unreachable)
        XCTAssertEqual(manager.serverURL, BitcoinNetwork.shrincsnet.defaultServerURL)
    }

    func testAStoredNetworkThatDoesNotExistFallsBackToBitcoin() {
        let (manager, _) = makeManager(storedNetwork: "testnet9")
        XCTAssertEqual(manager.network, .bitcoin)
    }

    func testEachNetworkHasItsOwnDefaultServer() {
        XCTAssertEqual(BitcoinNetwork.bitcoin.defaultServerURL, "https://blockstream.info/api")
        XCTAssertEqual(BitcoinNetwork.bitcoin.backupServerURL, "https://mempool.space/api")
        XCTAssertEqual(BitcoinNetwork.signet.backupServerURL, "https://mempool.space/signet/api")
        XCTAssertNil(BitcoinNetwork.regtest.backupServerURL)
        // The Server screen's list starts with the default and holds the backup.
        for network in [BitcoinNetwork.bitcoin, .signet] {
            XCTAssertEqual(network.publicServers.first?.url, network.defaultServerURL)
            XCTAssertTrue(network.publicServers.contains { $0.url == network.backupServerURL })
        }
        XCTAssertEqual(BitcoinNetwork.regtest.publicServers, [])
        XCTAssertEqual(BitcoinNetwork.signet.defaultServerURL, "https://blockstream.info/signet/api")
        XCTAssertEqual(BitcoinNetwork.regtest.defaultServerURL, "http://localhost:3000")
        XCTAssertEqual(BitcoinNetwork.shrincsnet.defaultServerURL, "https://mempool.shrincsnet.com/api")
        XCTAssertNil(BitcoinNetwork.shrincsnet.backupServerURL)
        XCTAssertEqual(BitcoinNetwork.shrincsnet.publicServers.first?.url, BitcoinNetwork.shrincsnet.defaultServerURL)
    }

    /// SHRINCSnet is a signet: Signet's addresses and coin type, its own store
    /// and explorer, and no vault.
    func testSHRINCSnetIsASignetOfItsOwn() {
        let network = BitcoinNetwork.shrincsnet
        XCTAssertTrue(network.isSignet)
        XCTAssertEqual(network.bdkNetwork, .signet)
        XCTAssertEqual(network.networkKind, .test)
        XCTAssertNotEqual(network.databaseFilename, BitcoinNetwork.signet.databaseFilename)
        XCTAssertEqual(
            network.transactionExplorerURL(txid: "ab")?.absoluteString,
            "https://mempool.shrincsnet.com/tx/ab"
        )
        XCTAssertFalse(network.hasVault)
        XCTAssertFalse(network.allowsCustomServer)
        XCTAssertTrue(BitcoinNetwork.signet.allowsCustomServer)
        XCTAssertTrue(BitcoinNetwork.signet.hasVault)
        XCTAssertFalse(BitcoinNetwork.bitcoin.isSignet)
        XCTAssertFalse(BitcoinNetwork.regtest.isSignet)
    }

    /// Moving to another network keeps the seed, opens that network's own
    /// store, remembers the choice, and can be undone.
    func testChoosingANetworkMovesTheWalletThereAndBack() async throws {
        let (manager, settings) = makeManager()
        try await manager.restoreWallet(mnemonic: TestWallet.mnemonic)
        let onBitcoin = try XCTUnwrap(manager.receiveAddress?.address)
        XCTAssertTrue(onBitcoin.hasPrefix("bc1q"))

        await manager.setNetwork(.signet)

        XCTAssertEqual(manager.network, .signet)
        XCTAssertEqual(settings.network, "signet", "The choice is remembered for the next launch")
        XCTAssertTrue(try XCTUnwrap(manager.receiveAddress?.address).hasPrefix("tb1q"))
        XCTAssertEqual(manager.getMnemonicWords().joined(separator: " "), TestWallet.mnemonic)

        await manager.setNetwork(.regtest)
        XCTAssertTrue(try XCTUnwrap(manager.receiveAddress?.address).hasPrefix("bcrt1q"))

        await manager.setNetwork(.bitcoin)
        XCTAssertEqual(manager.receiveAddress?.address, onBitcoin)

        let stores = try FileManager.default.contentsOfDirectory(atPath: directory.path)
            .filter { $0.hasSuffix(".sqlite") }
            .sorted()
        XCTAssertEqual(
            stores, ["wallet-bitcoin.sqlite", "wallet-regtest.sqlite", "wallet-signet.sqlite"],
            "One store per network, so switching never mixes chains"
        )
    }
}
