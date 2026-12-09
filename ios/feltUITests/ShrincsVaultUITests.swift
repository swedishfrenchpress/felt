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
        // Done comes with the words that say it is confirmed, once Liquid's
        // light has reached the key and the ring has answered it.
        // Once the spend is sent, the move's timeline arrives under the
        // picture and tells each step; once it is done it folds to one line.
        let timeline = app.descendants(matching: .any)["shrincs-move-timeline"]
        XCTAssertTrue(timeline.waitForExistence(timeout: 20))
        // Once Liquid has confirmed it nothing is left to do: the finish
        // says so, with Back to Home as its only button.
        let done = app.buttons["shrincs-next"]
        XCTAssertTrue(done.waitForExistence(timeout: 30))
        XCTAssertEqual(done.label, "Back to Home")
        XCTAssertTrue(app.descendants(matching: .any)["vault-move-complete"].exists)
        let header = app.descendants(matching: .any)["shrincs-move-timeline-header"]
        let folded = NSPredicate(format: "label CONTAINS %@", "Passed all 6 checks")
        XCTAssertEqual(XCTWaiter().wait(for: [XCTNSPredicateExpectation(predicate: folded, object: header)], timeout: 5), .completed, header.label)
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
        XCTAssertTrue(app.descendants(matching: .any)["vault-move-complete"].exists)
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

    func testThePathRowHoldsStillWhenItIsTappedAtTheLargestText() {
        let app = XCUIApplication()
        app.launchEnvironment["CI_INTEGRATION_TEST"] = "1"
        app.launchEnvironment["UITEST_DISABLE_ANIMATIONS"] = "1"
        app.launchEnvironment["SHOW_COMPONENT_CATALOG"] = "vault-shrincs"
        app.launchEnvironment["CATALOG_DATA"] = "demo"
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]
        app.launch()
        let row = app.buttons["shrincs-toggle-path"]
        XCTAssertTrue(row.waitForExistence(timeout: 15))

        // Short drags until the row's top is in the open part of the screen.
        let screen = app.frame
        for _ in 0..<12 where !(screen.minY + 100..<screen.maxY - 200).contains(row.frame.minY) {
            let (from, to): (CGFloat, CGFloat) = row.frame.minY >= screen.maxY - 200 ? (0.6, 0.45) : (0.45, 0.6)
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: from))
                .press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: to)))
        }
        let before = row.frame.minY
        XCTAssertTrue((screen.minY + 100..<screen.maxY - 200).contains(before), "\(before)")

        // Tapped where it stands, the row switches to the backup path. The
        // words above it change; they must keep their height, or the row
        // jumps out from under the finger.
        app.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: row.frame.midX, dy: before + 22)).tap()
        let restored = NSPredicate(format: "label BEGINSWITH %@", "Seed restore, a demonstration")
        XCTAssertTrue(XCTWaiter().wait(for: [XCTNSPredicateExpectation(predicate: restored, object: row)], timeout: 3) == .completed, row.label)
        XCTAssertEqual(row.frame.minY, before, accuracy: 1)
    }
}
