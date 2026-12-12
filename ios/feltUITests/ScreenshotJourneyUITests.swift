import XCTest

/// Walks the app and saves a screenshot of each screen, for looking at the
/// interface as a whole. It only runs when a folder is named:
///
///     xcodebuild test … -only-testing:feltUITests/ScreenshotJourneyUITests \
///         TEST_RUNNER_FELT_SCREENSHOT_DIR=/some/folder
///
/// The launches are offline, so nothing here depends on a server or on coins.
final class ScreenshotJourneyUITests: UITestBase {
    override var launchesAppAutomatically: Bool { false }

    override func setUpWithError() throws {
        try XCTSkipIf(
            (ProcessInfo.processInfo.environment["FELT_SCREENSHOT_DIR"] ?? "").isEmpty,
            "Set TEST_RUNNER_FELT_SCREENSHOT_DIR to capture screenshots"
        )
        try super.setUpWithError()
    }

    func testOnboardingScreens() {
        app.launch()
        XCTAssertTrue(app.buttons["onboarding-create-wallet"].waitForExistence(timeout: 30))
        saveScreenshot("10-onboarding-welcome")

        tapWhenReady(app.buttons["Restore Wallet"])
        XCTAssertTrue(app.buttons["Use Seed Phrase"].waitForExistence(timeout: 10))
        saveScreenshot("11-onboarding-restore-method")

        tapWhenReady(app.buttons["Use Seed Phrase"])
        let field = app.textFields.firstMatch
        XCTAssertTrue(field.waitForExistence(timeout: 10))
        focusTextField(field)
        saveScreenshot("12-onboarding-restore-seed")
        field.typeText(Array(repeating: "abandon", count: 11).joined(separator: " ") + " about ")
        XCTAssertTrue(app.staticTexts["All 12 words verified."].waitForExistence(timeout: 5))
        saveScreenshot("13-onboarding-restore-seed-verified")
        tapWhenReady(app.buttons["onboarding-restore-continue"], timeout: 10)
        XCTAssertTrue(app.staticTexts["Wallet restored."].waitForExistence(timeout: 20))
        saveScreenshot("14-onboarding-restored")

        // Start over for the Create path.
        app.terminate()
        app.launch()
        tapWhenReady(app.buttons["onboarding-create-wallet"], timeout: 30)
        XCTAssertTrue(app.buttons["onboarding-saved-seed"].waitForExistence(timeout: 15))
        saveScreenshot("15-onboarding-seed-hidden")
        tapWhenReady(app.buttons["Reveal seed phrase"], timeout: 10)
        tapWhenReady(app.buttons["onboarding-ack-seed"], timeout: 10)
        saveScreenshot("16-onboarding-seed-acknowledged")
        tapWhenReady(app.buttons["onboarding-saved-seed"])
        waitForMainTab()
        saveScreenshot("17-wallet-empty")
    }

    func testWalletScreensWithActivity() {
        app.launchEnvironment = launchEnvironment(for: .seededWallet)
        app.launchEnvironment["UITEST_SAMPLE_ACTIVITY"] = "1"
        app.launch()
        waitForMainTab()
        XCTAssertTrue(app.buttons["wallet-view-all"].waitForExistence(timeout: 10))
        saveScreenshot("20-wallet")

        // The sample activity holds a payment on its way to the shown address,
        // so Receive opens on it; Done returns to the wallet, and reopening
        // Receive shows the address.
        tapTab("Receive")
        XCTAssertTrue(app.buttons["receive-done"].waitForExistence(timeout: 10))
        saveScreenshot("21-receive-payment-seen")
        tapWhenReady(app.buttons["receive-done"])
        waitForSelectedTab("Wallet")
        tapTab("Receive")
        XCTAssertTrue(app.buttons["receive-new-address"].waitForExistence(timeout: 5))
        saveScreenshot("22-receive")
        tapWhenReady(app.buttons["receive-copy"], timeout: 10)
        saveScreenshot("23-receive-copied")

        tapTab("Send")
        // A wallet with nothing spendable yet opens on the empty state, with
        // no keypad; the send screens need a balance.
        if app.descendants(matching: .any)["send-empty-state"].waitForExistence(timeout: 3) {
            saveScreenshot("29-send-empty")
        } else {
            sendJourney()
        }

        tapTab("Wallet")
        tapWhenReady(app.buttons["wallet-view-all"], timeout: 10)
        XCTAssertTrue(app.navigationBars["History"].waitForExistence(timeout: 5))
        saveScreenshot("40-history")
        tapWhenReady(app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Bitcoin received'")).firstMatch)
        XCTAssertTrue(screen("transaction-detail").waitForExistence(timeout: 5))
        saveScreenshot("41-receipt-received")
    }

    /// Send with a balance: the window, an address typed, the amount, not
    /// enough, Max, and the review.
    private func sendJourney() {
        XCTAssertTrue(app.buttons["send-enter-address"].waitForExistence(timeout: 10))
        saveScreenshot("30-send")
        tapWhenReady(app.buttons["send-enter-address"])
        XCTAssertTrue(app.navigationBars["Send to"].waitForExistence(timeout: 5))
        let field = app.textFields["send-to-field"]
        XCTAssertTrue(field.waitForExistence(timeout: 5))
        focusTextField(field)
        saveScreenshot("31-send-to")
        field.typeText("lnbc1notanaddress\n")
        XCTAssertTrue(app.staticTexts["Not a Bitcoin address"].waitForExistence(timeout: 5))
        saveScreenshot("32-send-to-not-an-address")
        let typed = field.value as? String ?? ""
        field.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: typed.count))
        field.typeText("bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq")
        XCTAssertTrue(app.buttons["send-continue"].waitForExistence(timeout: 10))
        saveScreenshot("33-send-amount-empty")
        for key in ["9", "9", "9", "9", "9", "9", "9"] { tapWhenReady(app.buttons[key]) }
        saveScreenshot("34-send-not-enough")
        for _ in 0..<7 { app.buttons["Delete"].tap() }
        tapWhenReady(app.buttons["send-max"])
        saveScreenshot("35-send-max")
        tapWhenReady(app.buttons["send-max"])
        for key in ["2", "1", "0", "0", "0"] { tapWhenReady(app.buttons[key]) }
        saveScreenshot("36-send-amount")
        tapWhenReady(app.buttons["send-continue"])
        XCTAssertTrue(app.navigationBars["Review"].waitForExistence(timeout: 10))
        XCTAssertTrue(app.staticTexts["Couldn't load network fees"].waitForExistence(timeout: 30))
        saveScreenshot("37-send-review-fees-unavailable")
        // Back twice: the keypad, then the window.
        tapWhenReady(app.buttons["send-back"])
        tapWhenReady(app.buttons["send-back"])
        XCTAssertTrue(app.buttons["send-enter-address"].waitForExistence(timeout: 10))
    }

    func testSettingsScreens() {
        app.launchEnvironment = launchEnvironment(for: .seededWallet)
        app.launch()
        waitForMainTab()
        tapWhenReady(app.buttons["wallet-settings-button"])
        XCTAssertTrue(screen("settings-screen").waitForExistence(timeout: 10))
        saveScreenshot("50-settings")
        tapWhenReady(app.buttons["settings-server"])
        XCTAssertTrue(app.navigationBars["Server"].waitForExistence(timeout: 5))
        saveScreenshot("51-settings-server")
        tapWhenReady(app.navigationBars.buttons.element(boundBy: 0))
        tapWhenReady(app.buttons["settings-backup"])
        XCTAssertTrue(app.navigationBars["Backup & Restore"].waitForExistence(timeout: 5))
        saveScreenshot("52-settings-backup")
        tapWhenReady(app.navigationBars.buttons.element(boundBy: 0))
        tapWhenReady(app.buttons["settings-app-lock"])
        XCTAssertTrue(app.switches["app-lock-toggle"].waitForExistence(timeout: 5))
        saveScreenshot("53-settings-app-lock")
        dismissSheet()
        tapWhenReady(app.buttons["settings-theme"])
        XCTAssertTrue(app.buttons["theme-blocks"].waitForExistence(timeout: 5))
        saveScreenshot("54-settings-theme")
    }
}
