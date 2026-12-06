import XCTest

/// The vault can be found before the wallet holds anything to put in it, and
/// says what it needs first.
final class VaultEmptyWalletUITests: UITestBase {
    override var launchMode: LaunchMode { .seededWallet }

    func testAnEmptyWalletShowsTheVaultAndWhatItNeeds() {
        waitForMainTab()
        let row = app.buttons["wallet-vault-row"]
        XCTAssertTrue(row.waitForExistence(timeout: 20), "The vault is on the Wallet tab of an empty wallet")
        saveScreenshot("vault-empty-1-wallet")
        tapWhenReady(row)

        let receive = app.buttons["vault-receive"]
        XCTAssertTrue(receive.waitForExistence(timeout: 10), "An empty wallet is offered the way to fill it")
        XCTAssertTrue(receive.isEnabled, "The button is never shown switched off")
        XCTAssertFalse(app.buttons["vault-move-in"].exists)
        XCTAssertTrue(app.staticTexts["vault-note"].exists, "The screen says what the vault needs first")
        saveScreenshot("vault-empty-2-intro")
        receive.tap()
        XCTAssertTrue(app.buttons["receive-address"].waitForExistence(timeout: 10), "Receive bitcoin opens the Receive tab")
    }
}
