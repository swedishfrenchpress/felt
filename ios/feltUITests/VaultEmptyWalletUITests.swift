import XCTest

/// The vault can be found before the wallet holds anything to put in it.
/// Move bitcoin in is still there, and says what is missing.
final class VaultEmptyWalletUITests: UITestBase {
    override var launchMode: LaunchMode { .seededWallet }

    func testAnEmptyWalletShowsTheVaultAndWhatItNeeds() {
        waitForMainTab()
        let row = app.buttons["wallet-vault-row"]
        XCTAssertTrue(row.waitForExistence(timeout: 20), "The vault is on the Wallet tab of an empty wallet")
        saveScreenshot("vault-empty-1-wallet")
        tapWhenReady(row)

        let moveIn = app.buttons["vault-move-in"]
        XCTAssertTrue(moveIn.waitForExistence(timeout: 10), "Move bitcoin in is offered whatever the wallet holds")
        XCTAssertTrue(moveIn.isEnabled, "The button is never shown switched off")
        saveScreenshot("vault-empty-2-intro")
        moveIn.tap()

        let receive = app.buttons["vault-short-receive"]
        XCTAssertTrue(receive.waitForExistence(timeout: 10), "Too little to move in opens the sheet that says what is missing")
        XCTAssertTrue(app.staticTexts["Not Enough to Move In"].exists)
        saveScreenshot("vault-empty-3-sheet")
        receive.tap()
        XCTAssertTrue(app.buttons["receive-address"].waitForExistence(timeout: 10), "Receive bitcoin opens the Receive tab")
    }
}
