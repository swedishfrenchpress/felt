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

        let moveOut = app.buttons["vault-move-out"]
        XCTAssertTrue(moveOut.waitForExistence(timeout: 5))
        XCTAssertFalse(moveOut.isEnabled, "the vault cannot be opened before its payment in is in a block")
        let enabled = expectation(for: NSPredicate(format: "isEnabled == true"), evaluatedWith: moveOut)
        wait(for: [enabled], timeout: 10)
        return moveOut
    }

    func testTheVaultGoesFromFirstUseToMovedBack() {
        let app = launch()
        moveInAndWaitUntilProtected(app).tap()

        XCTAssertTrue(app.buttons["vault-cancel"].waitForExistence(timeout: 5), "the search can be cancelled")
        XCTAssertTrue(app.staticTexts["Keep felt open while your iPhone searches."].exists)
        XCTAssertTrue(app.buttons["vault-done"].waitForExistence(timeout: 20))
    }

    func testCancellingTheSearchLeavesTheVaultProtected() {
        let app = launch()
        moveInAndWaitUntilProtected(app).tap()

        let cancel = app.buttons["vault-cancel"]
        XCTAssertTrue(cancel.waitForExistence(timeout: 5))
        cancel.tap()

        let moveOut = app.buttons["vault-move-out"]
        XCTAssertTrue(moveOut.waitForExistence(timeout: 5))
        XCTAssertTrue(moveOut.isEnabled)
    }
}
