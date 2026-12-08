import XCTest

/// Deterministic regression UI tests for real layout, overlap, clipping, and
/// accessibility bugs discovered during the Bombadil audit.
final class BombadilRegressionUITests: UITestBase {
    override var launchMode: LaunchMode { .seededWallet }
    override var launchesAppAutomatically: Bool { false }

    func testEspressoCheckCardFitsInsideViewportAndDoesNotOverlapDone() {
        app.launchEnvironment = [
            "CI_INTEGRATION_TEST": "1",
            "UITEST_DISABLE_ANIMATIONS": "1",
            "SHOW_COMPONENT_CATALOG": "vault-moved-out",
            "CATALOG_DATA": "worst",
        ]
        app.launch()

        let espresso = app.buttons["espresso-check"]
        let done = app.buttons["vault-done"]
        XCTAssertTrue(espresso.waitForExistence(timeout: 15), "Espresso check disclosure should appear")
        XCTAssertTrue(done.waitForExistence(timeout: 5), "Done button should appear")

        let viewport = app.frame
        XCTAssertGreaterThanOrEqual(
            espresso.frame.minX,
            viewport.minX - 2,
            "Espresso card must not clip left: \(espresso.frame) vs \(viewport)"
        )
        XCTAssertLessThanOrEqual(
            espresso.frame.maxX,
            viewport.maxX + 2,
            "Espresso card must not overflow right edge: \(espresso.frame) vs \(viewport)"
        )

        let overlap = espresso.frame.intersection(done.frame)
        let overlapHeight = overlap.isNull ? 0 : overlap.height
        XCTAssertLessThan(
            overlapHeight,
            4,
            "Espresso card (\(espresso.frame)) must not overlap Done button (\(done.frame))"
        )
    }

    func testVaultLevelPickerTilesExposeButtonAccessibilityTrait() {
        app.launchEnvironment = [
            "CI_INTEGRATION_TEST": "1",
            "UITEST_DISABLE_ANIMATIONS": "1",
            "SHOW_COMPONENT_CATALOG": "vault-demo",
        ]
        app.launch()

        let level72 = app.buttons["vault-level-72"]
        let level80 = app.buttons["vault-level-80"]
        XCTAssertTrue(level72.waitForExistence(timeout: 15), "Level 72 tile must be exposed as a Button")
        XCTAssertTrue(level80.waitForExistence(timeout: 5), "Level 80 tile must be exposed as a Button")
        XCTAssertTrue(level72.isSelected)
        XCTAssertFalse(level80.isSelected)

        tapWhenReady(level80)
        let selected = XCTNSPredicateExpectation(
            predicate: NSPredicate(format: "isSelected == true"),
            object: level80
        )
        XCTAssertEqual(XCTWaiter.wait(for: [selected], timeout: 5), .completed)
    }

    func testSendUsingMaxStaysCenteredAndInsideViewportAtAccessibilityXXL() {
        app.launchEnvironment = launchEnvironment(for: .seededWallet)
        app.launchEnvironment["UITEST_SAMPLE_ACTIVITY"] = "worst"
        app.launchArguments += [
            "-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXL",
        ]
        app.launch()
        waitForMainTab()

        tapTab("Send")
        let maxBtn = app.buttons["send-max"]
        let avail = app.descendants(matching: .any)["send-available-balance"]
        XCTAssertTrue(maxBtn.waitForExistence(timeout: 10))
        XCTAssertTrue(avail.waitForExistence(timeout: 5))

        let beforeAvail = avail.frame
        let beforeMax = maxBtn.frame
        tapWhenReady(maxBtn)

        let usingMax = XCTNSPredicateExpectation(
            predicate: NSPredicate(format: "value == 'Using Max'"),
            object: maxBtn
        )
        XCTAssertEqual(XCTWaiter.wait(for: [usingMax], timeout: 5), .completed)

        let afterAvail = avail.frame
        let afterMax = maxBtn.frame
        let viewport = app.frame

        XCTAssertLessThanOrEqual(abs(beforeAvail.minX - afterAvail.minX), 2, "Available balance must not shift X")
        XCTAssertLessThanOrEqual(abs(beforeAvail.minY - afterAvail.minY), 2, "Available balance must not shift Y")
        XCTAssertLessThanOrEqual(abs(beforeMax.midX - afterMax.midX), 2, "Max button must stay centered when toggling to Using Max")
        XCTAssertLessThanOrEqual(abs(afterMax.midX - viewport.midX), 16, "Stacked Using Max should be centered in viewport")
        XCTAssertLessThanOrEqual(afterMax.maxX, viewport.maxX - 8, "Using Max must stay inside viewport")
    }

    func testReceiveAddressDoesNotOverlapBottomActionsAtAccessibilityXXL() {
        app.launchEnvironment = launchEnvironment(for: .seededWallet)
        app.launchEnvironment["UITEST_SAMPLE_ACTIVITY"] = "worst"
        app.launchArguments += [
            "-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXL",
        ]
        app.launch()
        waitForMainTab()

        tapTab("Receive")
        let address = app.buttons["receive-address"]
        let done = app.buttons["receive-done"]
        XCTAssertTrue(address.waitForExistence(timeout: 10))
        XCTAssertTrue(done.waitForExistence(timeout: 10))

        // Tapping Done should dismiss payment face cleanly without hitting address
        tapWhenReady(done)
        let copy = app.buttons["receive-copy"]
        XCTAssertTrue(copy.waitForExistence(timeout: 5))
        let snapshot = BombadilSnapshotExtractor.capture(app: app)
        let p6Violations = BombadilInvariantChecker.check(snapshot).filter { $0.property == "P6" }
        XCTAssertTrue(p6Violations.isEmpty, "Receive screen should have no P6 horizontal clipping: \(p6Violations)")
    }

    func testPaymentStatusSentAtAccessibilityXXLHasNoP6OrP5Violations() {
        app.launchEnvironment = [
            "CI_INTEGRATION_TEST": "1",
            "UITEST_DISABLE_ANIMATIONS": "1",
            "SHOW_COMPONENT_CATALOG": "send-sent",
            "CATALOG_DATA": "worst",
        ]
        app.launchArguments += [
            "-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXL",
        ]
        app.launch()

        let done = app.buttons["payment-status-done"]
        XCTAssertTrue(done.waitForExistence(timeout: 15))
        let snapshot = BombadilSnapshotExtractor.capture(app: app)
        let violations = BombadilInvariantChecker.check(snapshot)
        XCTAssertTrue(violations.isEmpty, "send-sent at AX3 should pass all Bombadil invariants: \(violations)")
    }
}
