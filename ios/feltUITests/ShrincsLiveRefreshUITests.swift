import XCTest

/// The quantum vault on the real Liquid Testnet: a deposit that lands while
/// the app is in the background shows on the Wallet tab as soon as the app is
/// back, with no pull to refresh.
///
/// It needs the network (Blockstream's Esplora and the Liquid Testnet faucet)
/// and a throwaway seed, so it is skipped unless the seed is given:
///
///     TEST_RUNNER_FELT_LIQUID_SEED="twelve words …" \
///     xcodebuild … -only-testing:feltUITests/ShrincsLiveRefreshUITests test
///
/// Each run asks the faucet for test L-BTC, so give it a fresh seed.
final class ShrincsLiveRefreshUITests: UITestBase {
    override var launchMode: LaunchMode { .seededWallet }
    override var launchesAppAutomatically: Bool { false }

    private func launchOnTestnet() throws {
        let runner = ProcessInfo.processInfo.environment
        guard let seed = runner["FELT_LIQUID_SEED"], !seed.isEmpty else {
            throw XCTSkip("Needs a throwaway seed for Liquid Testnet")
        }
        app.launchEnvironment = launchEnvironment(for: .seededWallet)
        app.launchEnvironment["UITEST_SEED_MNEMONIC"] = seed
        app.launchEnvironment["UITEST_NETWORK"] = "signet"
        app.launchEnvironment["UITEST_LIVE_SYNC"] = "1"
        app.launch()
        waitForMainTab()
    }

    func testADepositThatLandsWhileAwayShowsOnReturn() throws {
        try launchOnTestnet()

        let row = app.buttons["wallet-vault-row"]
        XCTAssertTrue(row.waitForExistence(timeout: 60))
        let emptyLabel = row.label
        saveScreenshot("shrincs-live-1-empty")

        // The vault's deposit address, from its own screen.
        tapWhenReady(row)
        let rail = app.segmentedControls["vault-rail-picker"].buttons["Liquid SHRINCS"]
        tapWhenReady(rail, timeout: 10)
        tapWhenReady(app.buttons["shrincs-direct-deposit"], timeout: 60)
        let addressText = app.descendants(matching: .any)["shrincs-direct-address"]
        XCTAssertTrue(addressText.waitForExistence(timeout: 10))
        let address = try XCTUnwrap(addressText.value as? String)
        XCTAssertTrue(address.hasPrefix("tlq1"), address)
        saveScreenshot("shrincs-live-2-address")

        // Back to the Wallet tab, where the stale state was seen.
        app.swipeDown(velocity: .fast)
        let back = app.navigationBars.buttons.firstMatch
        tapWhenReady(back, timeout: 10)
        XCTAssertTrue(row.waitForExistence(timeout: 10))
        XCTAssertEqual(row.label, emptyLabel)

        // Away from the app while the deposit lands.
        XCUIDevice.shared.press(.home)
        try requestFaucet(to: address)
        // Long enough for the payment to reach Esplora's mempool.
        Thread.sleep(forTimeInterval: 30)

        // Back: the vault takes the deposit without a pull to refresh.
        app.activate()
        let changed = NSPredicate(format: "label != %@", emptyLabel)
        let landed = XCTWaiter().wait(
            for: [XCTNSPredicateExpectation(predicate: changed, object: row)],
            timeout: 30
        )
        saveScreenshot("shrincs-live-3-back")
        XCTAssertEqual(landed, .completed, "The vault row still reads \"\(row.label)\" after returning")
    }

    /// Opening the vault straight after launch, while it is still being read
    /// for the first time, must not leave it preparing forever.
    func testOpeningTheVaultAtOnceStillFinishesPreparing() throws {
        try launchOnTestnet()
        let row = app.buttons["wallet-vault-row"]
        XCTAssertTrue(row.waitForExistence(timeout: 60))
        row.tap()
        let rail = app.segmentedControls["vault-rail-picker"].buttons["Liquid SHRINCS"]
        tapWhenReady(rail, timeout: 10)
        // Ready either way: empty (a seed seen for the first time) or holding
        // a deposit (the same seed after the test above).
        let empty = app.buttons["shrincs-direct-deposit"]
        let holding = app.buttons["shrincs-sign"]
        let ready = NSPredicate { _, _ in empty.exists || holding.exists }
        XCTAssertEqual(
            XCTWaiter().wait(for: [XCTNSPredicateExpectation(predicate: ready, object: nil)], timeout: 45),
            .completed,
            "The vault is still preparing"
        )
    }

    private func requestFaucet(to address: String) throws {
        var components = URLComponents(string: "https://liquidtestnet.com/faucet")!
        components.queryItems = [
            URLQueryItem(name: "address", value: address),
            URLQueryItem(name: "action", value: "lbtc"),
        ]
        let done = expectation(description: "faucet")
        var status = 0
        URLSession.shared.dataTask(with: components.url!) { _, response, _ in
            status = (response as? HTTPURLResponse)?.statusCode ?? 0
            done.fulfill()
        }.resume()
        wait(for: [done], timeout: 60)
        XCTAssertTrue((200..<300).contains(status), "The faucet answered \(status)")
    }
}
