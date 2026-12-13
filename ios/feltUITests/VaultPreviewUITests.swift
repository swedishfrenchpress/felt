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

        // Once the payment in is sent nothing is left to do, and the screen
        // says so, with Back to Home as its only button.
        let finish = app.descendants(matching: .any)["vault-move-complete"]
        XCTAssertTrue(finish.waitForExistence(timeout: 5), "a move in ends on its finish")
        // Not complete until it is in a block: until then it is moving in.
        let title = app.staticTexts["vault-move-title"]
        XCTAssertTrue(title.waitForExistence(timeout: 5))
        XCTAssertEqual(title.label, "Moving in")
        let home = app.buttons["vault-done"]
        XCTAssertTrue(home.waitForExistence(timeout: 5))
        XCTAssertEqual(home.label, "Back to Home")
        XCTAssertFalse(app.buttons["vault-move-out"].exists, "the vault cannot be opened from its finish")
        // It locks once its block comes; the finish says so and stays until it is left.
        let locked = app.staticTexts.containing(NSPredicate(format: "label CONTAINS 'locked in the vault'")).firstMatch
        XCTAssertTrue(locked.waitForExistence(timeout: 10))
        XCTAssertEqual(title.label, "Move complete")
        home.tap()

        let moveOut = app.buttons["vault-move-out"]
        XCTAssertTrue(moveOut.waitForExistence(timeout: 10), "opened again, the vault shows itself, protected")
        XCTAssertTrue(moveOut.isEnabled)
        return moveOut
    }

    func testTheVaultGoesFromFirstUseToMovedBack() {
        let app = launch()
        moveInAndWaitUntilProtected(app).tap()

        XCTAssertTrue(app.buttons["vault-cancel"].waitForExistence(timeout: 5), "the search can be cancelled")
        // The search stays on the vault screen: its card grows to show it, and gives the screen back once the spend is found.
        let search = app.descendants(matching: .any)["vault-search"]
        XCTAssertTrue(search.waitForExistence(timeout: 5))
        XCTAssertTrue(app.navigationBars["Quantum vault"].exists, "the search does not take the vault's title")
        let found = app.descendants(matching: .any)
            .matching(NSPredicate(format: "identifier == 'vault-search-words' AND label BEGINSWITH 'Found it'")).firstMatch
        XCTAssertTrue(found.waitForExistence(timeout: 15))
        // Once the spend is sent nothing is left to do: the finish dismisses
        // "Found it" straight into "Moving out" without waiting for a block.
        XCTAssertTrue(app.descendants(matching: .any)["vault-move-complete"].waitForExistence(timeout: 5))
        let title = app.staticTexts["vault-move-title"]
        XCTAssertTrue(title.waitForExistence(timeout: 2))
        XCTAssertEqual(title.label, "Moving out")
        let home = app.buttons["vault-done"]
        XCTAssertTrue(home.waitForExistence(timeout: 5))
        XCTAssertEqual(home.label, "Back to Home")
        XCTAssertFalse(search.exists)
    }

    func testCancellingTheSearchLeavesTheVaultProtected() {
        let app = launch()
        moveInAndWaitUntilProtected(app).tap()

        let cancel = app.buttons["vault-cancel"]
        XCTAssertTrue(cancel.waitForExistence(timeout: 5))

        // On the opening screen the toggle reads "What's happening" and reveals
        // the live boards plus plain-word context underneath them.
        let toggle = app.buttons["What's happening"]
        XCTAssertTrue(toggle.waitForExistence(timeout: 5))
        XCTAssertFalse(app.buttons["Details for nerds"].exists)
        if (toggle.value as? String) != "On" {
            toggle.tap()
        }
        let explainer = app.staticTexts.containing(NSPredicate(format: "label CONTAINS 'The 256-square ledger'")).firstMatch
        XCTAssertTrue(explainer.waitForExistence(timeout: 5), "toggling What's happening reveals the search explanation")
        toggle.tap()

        cancel.tap()

        XCTAssertFalse(app.descendants(matching: .any)["vault-search"].waitForExistence(timeout: 2), "a stopped search leaves its screen at once")
        let moveOut = app.buttons["vault-move-out"]
        XCTAssertTrue(moveOut.waitForExistence(timeout: 5))
        XCTAssertTrue(moveOut.isEnabled)
    }
}
