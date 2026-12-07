import XCTest

/// Walks the vault's screens with made-up amounts: first use, in, protected,
/// the search, and back. The real vault will drive these same screens.
final class VaultPreviewUITests: XCTestCase {
    private func launch() -> XCUIApplication {
        let app = XCUIApplication()
        app.launchEnvironment["CI_INTEGRATION_TEST"] = "1"
        app.launchEnvironment["UITEST_DISABLE_ANIMATIONS"] = "1"
        app.launchEnvironment["SHOW_COMPONENT_CATALOG"] = "vault-demo"
        app.launch()
        return app
    }

    private func moveInAndWaitUntilProtected(_ app: XCUIApplication) -> XCUIElement {
        let moveIn = app.buttons["vault-move-in"]
        XCTAssertTrue(moveIn.waitForExistence(timeout: 15))
        moveIn.tap()

        // While the payment in waits for its block the screen shows that
        // payment, and no button it could not act on.
        XCTAssertTrue(app.buttons["vault-transaction-id"].waitForExistence(timeout: 5))
        let card = app.descendants(matching: .any)["block-confirmation"]
        XCTAssertTrue(card.exists, "each stage is told by the block confirmation card")
        XCTAssertTrue(card.label.hasPrefix("Moving in"), card.label)
        let moveOut = app.buttons["vault-move-out"]
        XCTAssertFalse(moveOut.exists, "the vault cannot be opened before its payment in is in a block")
        XCTAssertTrue(moveOut.waitForExistence(timeout: 10))
        XCTAssertTrue(moveOut.isEnabled)
        return moveOut
    }

    func testTheVaultGoesFromFirstUseToMovedBack() {
        let app = launch()
        moveInAndWaitUntilProtected(app).tap()

        XCTAssertTrue(app.buttons["vault-cancel"].waitForExistence(timeout: 5), "the search can be cancelled")
        // The search has a screen of its own, pushed over the vault, and gives it back once the spend is found.
        let search = app.descendants(matching: .any)["vault-search"]
        XCTAssertTrue(search.waitForExistence(timeout: 5))
        XCTAssertTrue(app.navigationBars["Opening the vault"].exists)
        XCTAssertTrue(app.staticTexts.containing(NSPredicate(format: "label BEGINSWITH 'Found it.'")).firstMatch.waitForExistence(timeout: 15))
        XCTAssertTrue(app.buttons["vault-done"].waitForExistence(timeout: 20))
        XCTAssertFalse(search.exists)
    }

    func testCancellingTheSearchLeavesTheVaultProtected() {
        let app = launch()
        moveInAndWaitUntilProtected(app).tap()

        let cancel = app.buttons["vault-cancel"]
        XCTAssertTrue(cancel.waitForExistence(timeout: 5))
        cancel.tap()

        XCTAssertFalse(app.descendants(matching: .any)["vault-search"].waitForExistence(timeout: 2), "a stopped search leaves its screen at once")
        let moveOut = app.buttons["vault-move-out"]
        XCTAssertTrue(moveOut.waitForExistence(timeout: 5))
        XCTAssertTrue(moveOut.isEnabled)
    }
}
