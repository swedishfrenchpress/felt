import XCTest
@testable import felt

final class ServerURLPolicyTests: XCTestCase {
    func testHTTPSAllowedAndNormalizedOnAllNetworks() {
        for network in BitcoinNetwork.allCases {
            XCTAssertEqual(
                ServerURLPolicy.validate("  https://mempool.space/api///  ", network: network),
                .allowed(normalized: "https://mempool.space/api", isLocalHTTP: false)
            )
        }
    }

    func testPublicHTTPRequiresHTTPSOnMainnetAndSignet() {
        let publicHosts = [
            "http://mempool.space/api",
            "http://example.com:3000",
            "http://8.8.8.8/api",
            "http://172.15.255.255/api",
            "http://172.32.0.1/api",
            "http://100.63.255.255/api",
            "http://100.128.0.1/api",
            "http://192.167.1.1/api",
            "http://[2001:db8::1]:3000",
            "http://[::ffff:8.8.8.8]:3000",
            // Non-standard numeric IP notations are not treated as local.
            "http://0177.0.0.1:3000",
            "http://2130706433:3000",
        ]
        for url in publicHosts {
            XCTAssertEqual(ServerURLPolicy.validate(url, network: .bitcoin), .requiresHTTPS, url)
            XCTAssertEqual(ServerURLPolicy.validate(url, network: .signet), .requiresHTTPS, url)
            XCTAssertFalse(ServerURLPolicy.allowsPlainHTTP(url, network: .bitcoin), url)
        }
    }

    func testLocalAndPrivateHTTPAllowedOnMainnetAndSignet() {
        let localHosts = [
            "http://localhost:3000",
            "http://localhost./api",
            "http://esplora.localhost:3000",
            "http://umbrel.local:3002",
            "http://127.0.0.1:3000",
            "http://127.42.0.1:3000",
            "http://[::1]:3000",
            "http://10.0.0.5:3000",
            "http://172.16.0.1:3000",
            "http://172.31.255.254:3000",
            "http://192.168.1.50:3000",
            "http://100.64.0.1:3000",
            "http://100.127.255.254:3000",
            "http://[fd7a:115c:a1e0::1]:3000",
            "http://[::ffff:192.168.1.10]:3000",
        ]
        for url in localHosts {
            XCTAssertEqual(
                ServerURLPolicy.validate(url, network: .bitcoin),
                .allowed(normalized: url, isLocalHTTP: true),
                url
            )
            XCTAssertEqual(
                ServerURLPolicy.validate(url, network: .signet),
                .allowed(normalized: url, isLocalHTTP: true),
                url
            )
            XCTAssertTrue(ServerURLPolicy.allowsPlainHTTP(url, network: .bitcoin), url)
            XCTAssertTrue(ServerURLPolicy.isLocalHTTP(url, network: .bitcoin), url)
        }
    }

    func testRegtestAllowsPlainHTTP() {
        XCTAssertEqual(
            ServerURLPolicy.validate("http://regtest.example.com:3000", network: .regtest),
            .allowed(normalized: "http://regtest.example.com:3000", isLocalHTTP: false)
        )
        XCTAssertTrue(ServerURLPolicy.allowsPlainHTTP("http://127.0.0.1:3000", network: .regtest))
        XCTAssertFalse(ServerURLPolicy.isLocalHTTP("http://127.0.0.1:3000", network: .regtest))
    }

    func testRejectsInvalidSchemesCredentialsQueriesAndFragments() {
        let invalid = [
            "",
            "   ",
            "ftp://example.com/api",
            "javascript:alert(1)",
            "https://",
            "http://127.0.0.1@example.com/api",
            "https://user:pass@example.com/api",
            "https://example.com/api?foo=bar",
            "https://example.com/api#section",
            "not a url at all",
        ]
        for url in invalid {
            XCTAssertEqual(ServerURLPolicy.validate(url, network: .bitcoin), .invalid, url)
            XCTAssertEqual(ServerURLPolicy.validate(url, network: .regtest), .invalid, url)
        }
    }

    @MainActor
    func testWalletManagerRefusesPublicHTTPAndFallsBackFromInvalidStoredURL() async {
        let settings = SettingsStore(storage: InMemoryStorage())
        settings.network = BitcoinNetwork.bitcoin.rawValue
        settings.setServerURL("http://public-esplora.example/api", network: .bitcoin)

        let id = UUID().uuidString
        let defaults = UserDefaults(suiteName: "felt-server-policy-\(id)")!
        defer { defaults.removePersistentDomain(forName: "felt-server-policy-\(id)") }
        let manager = WalletManager(
            engine: WalletEngine(),
            settingsStore: settings,
            defaults: defaults,
            keychainService: KeychainService(serviceName: "com.swedishfrenchpress.felt.tests.\(id)"),
            storeDirectory: FileManager.default.temporaryDirectory.appendingPathComponent("felt-sp-\(id)")
        )

        XCTAssertEqual(manager.serverURL, BitcoinNetwork.bitcoin.defaultServerURL)
        let result = await manager.setServer(url: "http://public-esplora.example/api")
        XCTAssertEqual(result, .requiresHTTPS)
        XCTAssertEqual(manager.serverURL, BitcoinNetwork.bitcoin.defaultServerURL)
    }
}
