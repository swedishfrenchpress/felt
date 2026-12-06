import XCTest

/// The real vault on the local regtest network (`dev/regtest`): bitcoin moves
/// from the wallet into a vault, waits for a block, and is moved back by a
/// spend this app searches for and sends itself.
///
/// It needs a seed with confirmed coins there, and someone mining a block now
/// and then while it runs, so it is skipped unless the seed is given:
///
///     TEST_RUNNER_FELT_REGTEST_SEED="twelve words …" \
///     xcodebuild … -only-testing:feltUITests/VaultRegtestJourneyUITests test
///
/// `testShowsTheAddressToFund` prints the wallet's address, to pay it first.
final class VaultRegtestJourneyUITests: UITestBase {
    override var launchMode: LaunchMode { .seededWallet }
    override var launchesAppAutomatically: Bool { false }

    private func launchOnRegtest() throws {
        let runner = ProcessInfo.processInfo.environment
        guard let seed = runner["FELT_REGTEST_SEED"], !seed.isEmpty else {
            throw XCTSkip("Needs a seed on the local regtest network")
        }
        app.launchEnvironment = launchEnvironment(for: .seededWallet)
        app.launchEnvironment["UITEST_SEED_MNEMONIC"] = seed
        app.launchEnvironment["UITEST_NETWORK"] = "regtest"
        app.launchEnvironment["UITEST_SERVER_URL"] = runner["FELT_REGTEST_SERVER"] ?? "http://localhost:3000"
        app.launchEnvironment["UITEST_SEED_SCAN"] = "1"
        app.launchEnvironment["UITEST_LIVE_SYNC"] = "1"
        app.launch()
        waitForMainTab()
    }

    func testShowsTheAddressToFund() throws {
        try launchOnRegtest()
        tapTab("Receive")
        let address = app.buttons["receive-address"]
        XCTAssertTrue(address.waitForExistence(timeout: 20))
        print("FELT_ADDRESS=\(address.value as? String ?? "")")
    }

    func testBitcoinMovesIntoTheVaultAndBack() throws {
        try launchOnRegtest()

        // The vault's row appears once the wallet has found its coins.
        let row = app.buttons["wallet-vault-row"]
        XCTAssertTrue(row.waitForExistence(timeout: 60), "A wallet with bitcoin shows the vault")
        saveScreenshot("vault-1-wallet")
        tapWhenReady(row)

        // Moving in is an ordinary payment to the vault's address.
        tapWhenReady(app.buttons["vault-move-in"], timeout: 10)
        XCTAssertTrue(app.buttons["send-max"].waitForExistence(timeout: 10))
        for key in ["2", "0", "0", "0", "0"] { tapWhenReady(app.buttons[key]) }
        saveScreenshot("vault-2-amount")
        tapWhenReady(app.buttons["send-continue"])
        let commit = app.buttons["send-commit"]
        XCTAssertTrue(commit.waitForExistence(timeout: 30), "The review should show the payment into the vault")
        saveScreenshot("vault-3-review")
        tapWhenReady(commit, timeout: 10)
        XCTAssertTrue(app.staticTexts["Bitcoin sent"].waitForExistence(timeout: 60))
        tapWhenReady(app.buttons["payment-status-done"], timeout: 10)

        // Back on the vault: the bitcoin is on its way in, and cannot be moved back yet.
        let moveBack = app.buttons["vault-move-out"]
        XCTAssertTrue(
            app.buttons["vault-transaction-id"].waitForExistence(timeout: 30),
            "The vault should show the payment moving in"
        )
        XCTAssertFalse(moveBack.exists, "Nothing can be moved back before the payment in is in a block")
        saveScreenshot("vault-4-moving-in")

        // A block later it is protected.
        XCTAssertTrue(moveBack.waitForExistence(timeout: 240))
        XCTAssertTrue(moveBack.isEnabled)
        saveScreenshot("vault-5-protected")

        // The phone finds the vault's spend and sends it.
        moveBack.tap()
        let done = app.buttons["vault-done"]
        XCTAssertTrue(done.waitForExistence(timeout: 120), "The spend should be found and sent")
        XCTAssertFalse(app.otherElements["vault-notice"].exists)
        saveScreenshot("vault-6-moving-out")

        // A block later it is back in the wallet.
        let back = app.staticTexts.matching(NSPredicate(format: "label ENDSWITH 'back in your wallet'")).firstMatch
        XCTAssertTrue(back.waitForExistence(timeout: 240), "The spend should confirm")
        saveScreenshot("vault-7-moved-out")
        done.tap()

        let received = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Bitcoin received'")).firstMatch
        XCTAssertTrue(received.waitForExistence(timeout: 20))
        saveScreenshot("vault-8-wallet-after")
    }
}
