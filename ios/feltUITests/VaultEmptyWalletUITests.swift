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

        let moveIn = app.buttons["vault-move-in"]
        XCTAssertTrue(moveIn.waitForExistence(timeout: 10))
        XCTAssertFalse(moveIn.isEnabled, "There is nothing to move in yet")
        XCTAssertTrue(app.staticTexts["vault-needs"].exists, "The screen says what the wallet needs first")
        saveScreenshot("vault-empty-2-intro")
    }
}
