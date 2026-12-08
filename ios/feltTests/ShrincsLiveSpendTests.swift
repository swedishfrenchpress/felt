import XCTest
@testable import felt

/// The live Liquid vault while a spend is got ready, with Liquid's server
/// played by a stub that never answers the request for the funding
/// transaction. Stopping a spend then is something the person did, not
/// something that went wrong, and it must leave nothing behind that could
/// reach the next spend.
@MainActor
final class ShrincsLiveSpendTests: XCTestCase {
    private var server: FakeEsploraServer!
    private var directory: URL!
    private var suiteName: String!
    private var defaults: UserDefaults!
    private var keychain: KeychainService!
    private var manager: WalletManager!

    override func setUp() async throws {
        let id = UUID().uuidString
        directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("felt-shrincs-\(id)", isDirectory: true)
        suiteName = "felt-shrincs-tests-\(id)"
        defaults = UserDefaults(suiteName: suiteName)
        keychain = KeychainService(serviceName: "com.swedishfrenchpress.felt.tests.\(id)")
        server = try FakeEsploraServer()
        LiquidStub.reset()
        URLProtocol.registerClass(LiquidStub.self)
    }

    override func tearDown() async throws {
        URLProtocol.unregisterClass(LiquidStub.self)
        server?.stop()
        try? keychain.deleteMnemonic()
        defaults.removePersistentDomain(forName: suiteName)
        try? FileManager.default.removeItem(at: directory)
    }

    /// A vault on Liquid Testnet holding one coin, protected and ready to spend.
    private func protectedVault() async throws -> ShrincsVaultController {
        let settings = SettingsStore(storage: InMemoryStorage())
        settings.network = BitcoinNetwork.regtest.rawValue
        settings.setServerURL(server.url, network: .regtest)
        manager = WalletManager(
            engine: WalletEngine(),
            settingsStore: settings,
            defaults: defaults,
            keychainService: keychain,
            storeDirectory: directory
        )
        try await manager.restoreWallet(mnemonic: TestWallet.mnemonic)
        // Past onboarding, without starting the wallet's own sync.
        manager.needsOnboarding = false

        let vault = ShrincsVaultController(isLive: true)
        await vault.attach(to: manager)
        try await waitUntil { vault.state.stage == .protected }
        XCTAssertEqual(vault.state.stage, .protected)
        return vault
    }

    private func waitUntil(timeout: TimeInterval = 5, _ condition: () -> Bool) async throws {
        let end = Date().addingTimeInterval(timeout)
        while !condition(), Date() < end {
            try await Task.sleep(for: .milliseconds(20))
        }
    }

    func testStoppingASpendWhileItIsGotReadyShowsNoError() async throws {
        let vault = try await protectedVault()
        vault.signAndMoveBack(reduceMotion: true)
        try await waitUntil { LiquidStub.fundingRequested }
        XCTAssertTrue(LiquidStub.fundingRequested)

        vault.cancelSigning()
        // Long enough for the stopped request to come back.
        try await Task.sleep(for: .milliseconds(500))
        XCTAssertNil(vault.errorMessage, "Cancel is not a failure")
        XCTAssertEqual(vault.state.stage, .protected)
    }

    func testASpendStartedAgainRightAfterStoppingKeepsGoing() async throws {
        let vault = try await protectedVault()
        // The leaf this device has reached for the test seed's vault.
        let path = vault.state.activePath
        vault.signAndMoveBack(reduceMotion: true)
        try await waitUntil { LiquidStub.fundingRequested }

        // Cancel, then Move back to wallet again at once.
        vault.cancelSigning()
        vault.signAndMoveBack(reduceMotion: true)
        try await Task.sleep(for: .milliseconds(500))
        XCTAssertEqual(vault.state.stage, .signing(path: path),
                       "The stopped spend must not reach the one that replaced it")
        XCTAssertNil(vault.errorMessage)
        vault.cancelSigning()
    }

    /// Once a spend is signed it is sent at once, and Liquid's server stops
    /// listing the coin while the picture plays to the key. A refresh then
    /// (a pull, or the wallet's own sync) must not read the vault as empty.
    func testARefreshWhileItSignsKeepsTheSpendOnScreen() async throws {
        let vault = try await protectedVault()
        let path = vault.state.activePath
        vault.signAndMoveBack(reduceMotion: true)
        try await waitUntil { LiquidStub.fundingRequested }

        LiquidStub.coinSpent = true
        await vault.refresh()
        XCTAssertEqual(vault.state.stage, .signing(path: path))
        vault.cancelSigning()
    }
}

/// Liquid Testnet's Esplora, for one vault holding one explicit coin. The
/// funding transaction is asked for and never sent, so a spend waits there
/// until it is stopped.
private final class LiquidStub: URLProtocol {
    nonisolated(unsafe) static var fundingRequested = false
    /// The coin has been spent: the server lists nothing in the vault.
    nonisolated(unsafe) static var coinSpent = false

    static func reset() {
        fundingRequested = false
        coinSpent = false
    }

    override class func canInit(with request: URLRequest) -> Bool {
        request.url?.host?.contains("blockstream.info") == true
    }

    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        guard let url = request.url else { return }
        let path = url.path
        let body: String
        if path.hasSuffix("/hex") {
            Self.fundingRequested = true
            return // Never answered.
        } else if path.hasSuffix("/utxo") {
            // The vault is the explicit Simplicity address; the staging address holds nothing.
            body = path.contains("/address/tex1p") && !Self.coinSpent
                ? #"[{"txid":"\#(String(repeating: "ab", count: 32))","vout":0,"value":100000,"status":{"confirmed":true}}]"#
                : "[]"
        } else if path.hasSuffix("/txs") || path.hasSuffix("/blocks") {
            body = "[]"
        } else {
            respond(status: 404, body: "")
            return
        }
        respond(status: 200, body: body)
    }

    override func stopLoading() {}

    private func respond(status: Int, body: String) {
        guard let url = request.url,
              let response = HTTPURLResponse(url: url, statusCode: status, httpVersion: "HTTP/1.1", headerFields: nil) else { return }
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(body.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }
}
