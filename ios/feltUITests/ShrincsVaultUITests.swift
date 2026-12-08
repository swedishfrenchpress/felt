import XCTest

/// Walks a spend from the Liquid SHRINCS vault with made-up amounts: the
/// spend is signed where the vault stands, in its picture, with no screen
/// pushed over it. The real vault drives this same screen.
final class ShrincsVaultUITests: XCTestCase {
    /// `vault-shrincs` is the vault to tap through; `vault-shrincs-signing`
    /// holds it part-way through a spend, at the step its data names.
    private func launch(page: String = "vault-shrincs", data: String = "demo") -> XCUIApplication {
        let app = XCUIApplication()
        app.launchEnvironment["CI_INTEGRATION_TEST"] = "1"
        app.launchEnvironment["UITEST_DISABLE_ANIMATIONS"] = "1"
        app.launchEnvironment["SHOW_COMPONENT_CATALOG"] = page
        app.launchEnvironment["CATALOG_DATA"] = data
        app.launch()
        return app
    }

    private func stage(_ app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)["shrincs-stage"]
    }

    private func waitForStage(_ app: XCUIApplication, toBeginWith word: String, timeout: TimeInterval) -> Bool {
        let begins = NSPredicate(format: "label BEGINSWITH %@", word)
        return XCTWaiter().wait(for: [XCTNSPredicateExpectation(predicate: begins, object: stage(app))], timeout: timeout) == .completed
    }

    func testASpendIsSignedWhereTheVaultStands() {
        let app = launch()
        let sign = app.buttons["shrincs-sign"]
        XCTAssertTrue(sign.waitForExistence(timeout: 15))
        XCTAssertTrue(waitForStage(app, toBeginWith: "Protected", timeout: 5), stage(app).label)
        sign.tap()

        // The spend is signed, sent and confirmed without the vault ever
        // leaving its screen. (Each step on the way is held still, and looked
        // at, in the two tests below and in `ShrincsUnfoldTests`.)
        let done = app.buttons["shrincs-next"]
        XCTAssertTrue(done.waitForExistence(timeout: 25))
        XCTAssertTrue(waitForStage(app, toBeginWith: "Confirmed", timeout: 3), stage(app).label)
        XCTAssertTrue(app.navigationBars["Quantum vault"].exists)
        XCTAssertFalse(app.buttons["shrincs-cancel"].exists)

        // Done: the vault is ready again, and its comb has moved on to the next leaf.
        done.tap()
        XCTAssertTrue(sign.waitForExistence(timeout: 5))
        XCTAssertTrue(waitForStage(app, toBeginWith: "Protected", timeout: 3), stage(app).label)
        let nextLeaf = NSPredicate(format: "label CONTAINS %@", "leaf 2 of 190")
        XCTAssertTrue(app.descendants(matching: .any).matching(nextLeaf).firstMatch.waitForExistence(timeout: 3))
    }

    func testCancellingBeforeItIsSignedLeavesTheVaultProtected() {
        // Held with the signer running: the spend is not yet signed.
        let app = launch(page: "vault-shrincs-signing", data: "demo")
        let cancel = app.buttons["shrincs-cancel"]
        XCTAssertTrue(cancel.waitForExistence(timeout: 15))
        // The title holds still while it signs; the stage is in the words.
        XCTAssertTrue(app.navigationBars["Quantum vault"].exists)
        XCTAssertTrue(waitForStage(app, toBeginWith: "Signing", timeout: 3), stage(app).label)
        cancel.tap()

        let sign = app.buttons["shrincs-sign"]
        XCTAssertTrue(sign.waitForExistence(timeout: 5))
        XCTAssertTrue(sign.isEnabled)
        XCTAssertTrue(waitForStage(app, toBeginWith: "Protected", timeout: 3), stage(app).label)
        XCTAssertTrue(app.navigationBars["Quantum vault"].exists)
    }

    func testASignedSpendNamesOneLeafEverywhere() {
        // Held just after it is signed, when its leaf is already marked spent:
        // the row under the picture still names the leaf this spend signs with.
        let app = launch(page: "vault-shrincs-signing", data: "one")
        XCTAssertTrue(waitForStage(app, toBeginWith: "Matched key", timeout: 15), stage(app).label)
        let row = app.buttons["shrincs-toggle-path"]
        XCTAssertTrue(row.waitForExistence(timeout: 5))
        XCTAssertTrue(row.label.contains("leaf 1"), row.label)
        let leafTwo = NSPredicate(format: "label CONTAINS %@", "leaf 2")
        XCTAssertEqual(app.descendants(matching: .any).matching(leafTwo).count, 0)
    }

    func testDoneLeavesTheVaultOnTheLeafAfterTheConfirmedOne() {
        // Leaf 189 signed and confirmed: it was marked spent as it signed.
        let app = launch(page: "vault-shrincs", data: "many")
        let done = app.buttons["shrincs-next"]
        XCTAssertTrue(done.waitForExistence(timeout: 15))
        XCTAssertTrue(waitForStage(app, toBeginWith: "Confirmed", timeout: 3), stage(app).label)
        done.tap()

        let row = app.buttons["shrincs-toggle-path"]
        XCTAssertTrue(row.waitForExistence(timeout: 5))
        XCTAssertTrue(row.label.contains("leaf 190"), row.label)
        XCTAssertTrue(waitForStage(app, toBeginWith: "Protected", timeout: 3), stage(app).label)
        XCTAssertTrue(stage(app).label.contains("Leaf 190 of 190"), stage(app).label)
    }

    func testASignedSpendOffersNoCancel() {
        // Held just after it is signed: by then the spend has been sent.
        let app = launch(page: "vault-shrincs-signing", data: "one")
        XCTAssertTrue(waitForStage(app, toBeginWith: "Matched key", timeout: 15), stage(app).label)
        XCTAssertFalse(app.buttons["shrincs-cancel"].exists)
        XCTAssertFalse(app.buttons["shrincs-sign"].exists)
    }

    func testTheDirectDepositAddressIsShownInGroupsAtTheLargestText() {
        let app = XCUIApplication()
        app.launchEnvironment["CI_INTEGRATION_TEST"] = "1"
        app.launchEnvironment["UITEST_DISABLE_ANIMATIONS"] = "1"
        app.launchEnvironment["SHOW_COMPONENT_CATALOG"] = "vault-shrincs"
        app.launchEnvironment["CATALOG_DATA"] = "empty"
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]
        app.launch()
        let deposit = app.buttons["shrincs-direct-deposit"]
        XCTAssertTrue(deposit.waitForExistence(timeout: 15))
        deposit.tap()

        // One unbroken run of 63 characters was wrapped with hyphens the
        // address does not have. In groups of four it breaks between groups.
        let address = app.descendants(matching: .any)["shrincs-direct-address"]
        XCTAssertTrue(address.waitForExistence(timeout: 5))
        let value = address.value as? String ?? ""
        XCTAssertTrue(value.hasPrefix("tex1p"), value)
        let whole = NSPredicate(format: "label CONTAINS %@", value)
        XCTAssertEqual(app.staticTexts.matching(whole).count, 0, "The address is never one unbroken line of text")
    }
}
