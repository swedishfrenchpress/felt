import XCTest

/// Design review 2026-08-05: every onboarding step's actions hug the bottom of
/// the screen (no reserved slots), every step's title — welcome included — sits
/// at the top on the same line, and retreat-capable steps expose a back
/// button. This walks both branches, asserts the bottom-most action lands in
/// the bottom band of the window on every step, and exercises back navigation.
final class OnboardingChassisUITests: UITestBase {

    func testCtasAnchoredToBottomAndBackNavigation() throws {
        let window = app.windows.firstMatch
        XCTAssertTrue(window.waitForExistence(timeout: 30))

        /// The edge the chassis anchors to. `.safeAreaInset(edge: .bottom)`
        /// rides the software keyboard, and the seed step deliberately raises
        /// one, so "hugs the bottom" means the bottom of the *available* area —
        /// the window, less the keyboard when it is up.
        func contentBottom() -> CGFloat {
            let keyboard = app.keyboards.element
            guard keyboard.exists, keyboard.frame.height > 0 else { return window.frame.maxY }
            return keyboard.frame.minY
        }

        // 0.18 is the exact complement of the old window-relative 0.82, so the
        // steps that raise no keyboard assert precisely what they always did.
        func assertBottomAnchored(_ element: XCUIElement, _ step: String) {
            XCTAssertTrue(element.waitForExistence(timeout: 10), "\(step): element should exist")
            XCTAssertLessThan(
                contentBottom() - element.frame.maxY, window.frame.height * 0.18,
                "\(step): bottom-most action should hug the bottom of the available area, "
                    + "got \(element.frame) against a content bottom of \(contentBottom())"
            )
        }

        // Welcome: "Restore Wallet" is the bottom-most of the chassis' two
        // actions.
        let create = app.buttons["onboarding-create-wallet"]
        XCTAssertTrue(create.waitForExistence(timeout: 30), "Welcome step should appear")
        assertBottomAnchored(app.buttons["Restore Wallet"], "welcome")

        // Welcome titles itself at the top like every other step, on the line
        // `OnboardingMetrics.titleTopInset` puts them all on.
        let welcomeTitle = app.staticTexts.matching(
            NSPredicate(format: "label BEGINSWITH 'Your bitcoin.'")
        ).firstMatch
        XCTAssertTrue(welcomeTitle.waitForExistence(timeout: 10), "Welcome should title itself")
        let welcomeTitleTop = welcomeTitle.frame.minY

        // Restore branch: method chooser, then seed input, then back out via
        // the circular back buttons.
        app.buttons["Restore Wallet"].tap()
        assertBottomAnchored(app.buttons["Use Seed Phrase"], "restoreMethod")

        let methodTitle = app.staticTexts["Restore wallet."]
        XCTAssertTrue(methodTitle.waitForExistence(timeout: 10), "restoreMethod should title itself")
        XCTAssertEqual(
            welcomeTitleTop, methodTitle.frame.minY, accuracy: 1,
            "Welcome's title should land on the same line as every other step's"
        )

        app.buttons["Use Seed Phrase"].tap()
        // Word-by-word entry focuses on arrival, so the keyboard coming up
        // unprompted is itself part of the contract — and it is what makes the
        // bottom-anchoring assertion measure against the keyboard here.
        XCTAssertTrue(
            app.keyboards.element.waitForExistence(timeout: 10),
            "restoreInput should focus the seed field on arrival"
        )
        assertBottomAnchored(app.buttons["onboarding-restore-continue"], "restoreInput")
        // Paste is a chip in the stage now (directly under the word card), not
        // a chassis action — assert it offers itself while nothing is entered.
        XCTAssertTrue(
            app.buttons["onboarding-seed-paste"].waitForExistence(timeout: 5),
            "restoreInput should offer the paste chip while nothing is entered"
        )

        // Back is one hop, not two (product decision 2026-08-08): the seed
        // step retreats to the method chooser, and the chooser to welcome.
        tapWhenReady(app.buttons["onboarding-back"], timeout: 10)
        XCTAssertTrue(
            app.buttons["Use Seed Phrase"].waitForExistence(timeout: 10),
            "restoreInput back should return to the method chooser"
        )
        tapWhenReady(app.buttons["onboarding-back"], timeout: 10)
        XCTAssertTrue(create.waitForExistence(timeout: 10), "restoreMethod back should return to welcome")

        // Create branch: seed step (back button returns to welcome), then on
        // through acknowledge into the wallet.
        tapWhenReady(create, timeout: 30)
        let saved = app.buttons["onboarding-saved-seed"]
        XCTAssertTrue(saved.waitForExistence(timeout: 15), "Seed step should appear")
        assertBottomAnchored(saved, "showMnemonic")

        tapWhenReady(app.buttons["onboarding-back"], timeout: 10)
        XCTAssertTrue(create.waitForExistence(timeout: 10), "seed back should return to welcome")

        tapWhenReady(create, timeout: 30)
        XCTAssertTrue(saved.waitForExistence(timeout: 15), "Seed step should reappear")
        tapWhenReady(app.buttons["onboarding-ack-seed"], timeout: 15)
        tapWhenReady(saved, timeout: 5)

        // No mint step: a saved seed phrase is a finished wallet.
        waitForMainTab()
    }

    /// The seed card is a toggle: tapping a revealed card puts the phrase away
    /// again, and the hidden words leave the accessibility tree with it.
    func testTappingTheSeedCardTogglesTheReveal() throws {
        let create = app.buttons["onboarding-create-wallet"]
        XCTAssertTrue(create.waitForExistence(timeout: 30), "Welcome step should appear")
        tapWhenReady(create, timeout: 30)

        XCTAssertTrue(
            app.buttons["onboarding-saved-seed"].waitForExistence(timeout: 15),
            "Seed step should appear"
        )

        // The masked stand-in the grid renders while hidden. Keep in sync with
        // `showMnemonicStage` (and Android's `SeedGrid`) — a UI test is
        // black-box, so it cannot share the app's constant.
        let mask = app.staticTexts["••••••"]
        let reveal = app.buttons["Reveal seed phrase"]

        XCTAssertTrue(reveal.waitForExistence(timeout: 10), "Seed should start hidden")
        XCTAssertTrue(
            mask.exists,
            "A hidden phrase must publish masks, not the real words, to the accessibility tree"
        )
        tapWhenReady(reveal, timeout: 10)

        // Word numbers exist in the masked grid too, so waiting for "01"
        // does not establish that the tap revealed the phrase. Wait for both
        // hidden-state elements to leave the accessibility tree instead.
        XCTAssertTrue(
            reveal.waitForNonExistence(timeout: 5),
            "The reveal control should go away once revealed"
        )
        XCTAssertTrue(
            mask.waitForNonExistence(timeout: 5),
            "Revealing should swap the masks for the real words"
        )
        let firstIndex = app.staticTexts["01"]
        tapWhenReady(firstIndex, timeout: 5)

        XCTAssertTrue(
            reveal.waitForExistence(timeout: 5),
            "Tapping a revealed card should blur the phrase again"
        )
        XCTAssertTrue(
            mask.waitForExistence(timeout: 5),
            "Re-hiding must put the masks back, so VoiceOver cannot read the seed aloud"
        )
    }

    /// Re-entering the seed step must present the phrase hidden and the
    /// acknowledgement cleared. The reveal/acknowledge/copied flags are `@State`
    /// on the onboarding root, so they survive the stage swap unless the step
    /// resets them on appear — leaving a revealed seed on screen and, worse, the
    /// CTA armed over words the user hasn't looked at this visit.
    func testSeedStepResetsRevealAndAcknowledgeOnReentry() throws {
        let create = app.buttons["onboarding-create-wallet"]
        XCTAssertTrue(create.waitForExistence(timeout: 30), "Welcome step should appear")
        tapWhenReady(create, timeout: 30)

        let saved = app.buttons["onboarding-saved-seed"]
        XCTAssertTrue(saved.waitForExistence(timeout: 15), "Seed step should appear")

        let reveal = app.buttons["Reveal seed phrase"]
        XCTAssertTrue(reveal.waitForExistence(timeout: 10), "Seed should start hidden")
        tapWhenReady(reveal, timeout: 10)
        XCTAssertTrue(
            reveal.waitForNonExistence(timeout: 5),
            "Tapping the card should reveal the phrase"
        )

        tapWhenReady(app.buttons["onboarding-ack-seed"], timeout: 10)
        XCTAssertTrue(saved.isEnabled, "Acknowledging should arm the CTA")

        // Back out to Welcome and come straight back in.
        tapWhenReady(app.buttons["onboarding-back"], timeout: 10)
        XCTAssertTrue(create.waitForExistence(timeout: 10), "Back should return to welcome")
        tapWhenReady(create, timeout: 30)
        XCTAssertTrue(saved.waitForExistence(timeout: 15), "Seed step should reappear")

        XCTAssertTrue(
            reveal.waitForExistence(timeout: 10),
            "Re-entering the seed step should present the phrase hidden again"
        )
        XCTAssertFalse(
            saved.isEnabled,
            "Re-entering the seed step should clear the acknowledgement and disarm the CTA"
        )
    }

    /// Create ends on the wallet tab, with the three tabs in place and a
    /// wallet that survives a relaunch.
    func testCreateWalletOpensOnTheWalletTabAndSurvivesRelaunch() {
        createWallet()
        waitForSelectedTab("Wallet")
        XCTAssertTrue(tabButton("Receive").exists)
        XCTAssertTrue(tabButton("Send").exists)
        XCTAssertTrue(app.buttons["wallet-balance"].waitForExistence(timeout: 5))

        relaunchPreservingWallet()
        waitForSelectedTab("Wallet")
        XCTAssertFalse(
            app.buttons["onboarding-create-wallet"].exists,
            "A finished wallet must not see onboarding again"
        )
    }

    /// Restore: twelve words, "Looking for your bitcoin", the result, and the
    /// wallet. The launch is offline, so the search ends at once with nothing.
    func testRestoreWithSeedPhraseLooksForBitcoinThenOpensTheWallet() {
        tapWhenReady(app.buttons["Restore Wallet"], timeout: 30)
        tapWhenReady(app.buttons["Use Seed Phrase"], timeout: 10)
        let field = app.textFields.firstMatch
        XCTAssertTrue(field.waitForExistence(timeout: 10))
        focusTextField(field)
        field.typeText(Array(repeating: "abandon", count: 11).joined(separator: " ") + " about ")
        XCTAssertTrue(app.staticTexts["All 12 words verified."].waitForExistence(timeout: 5))

        tapWhenReady(app.buttons["onboarding-restore-continue"], timeout: 10)

        XCTAssertTrue(
            app.staticTexts["Wallet restored."].waitForExistence(timeout: 20),
            "The search should finish and say the wallet is restored"
        )
        XCTAssertTrue(app.staticTexts["No bitcoin found for this seed phrase."].exists)
        tapWhenReady(app.buttons["onboarding-open-wallet"], timeout: 10)
        waitForMainTab()
        waitForSelectedTab("Wallet")
    }

    /// With nothing in iCloud Keychain the restore says so and points at the
    /// seed phrase instead of dead-ending.
    func testRestoreFromICloudWithoutABackupOffersTheSeedPhrase() {
        tapWhenReady(app.buttons["Restore Wallet"], timeout: 30)
        tapWhenReady(app.buttons["Restore from iCloud"], timeout: 10)
        XCTAssertTrue(app.staticTexts["No backup in iCloud."].waitForExistence(timeout: 20))
        tapWhenReady(app.buttons["Use Seed Phrase Instead"], timeout: 10)
        XCTAssertTrue(
            app.buttons["onboarding-restore-continue"].waitForExistence(timeout: 10),
            "The seed phrase is the way through when there is no backup"
        )
    }

    /// The rail scrubs: press-and-hold, then drag runs through the words with
    /// the focused slot tracking the finger, and a plain tap still jumps.
    /// Synthesized as a user actually does it — press, hold, drag — because
    /// this interaction shipped broken once: SwiftUI's sequenced long-press →
    /// drag loses its drag half to the ScrollView's pan on a device, which no
    /// amount of tapping-only coverage would ever have caught.
    func testSeedRailScrubRunsThroughTheWords() throws {
        tapWhenReady(app.buttons["Restore Wallet"], timeout: 30)
        tapWhenReady(app.buttons["Use Seed Phrase"], timeout: 10)

        let rail = app.otherElements["Seed word progress"]
        XCTAssertTrue(rail.waitForExistence(timeout: 10), "The rail should be one merged element")
        XCTAssertEqual(rail.value as? String, "Word 1 of 12")
        XCTAssertTrue(
            app.keyboards.element.waitForExistence(timeout: 10),
            "Seed entry focuses on arrival"
        )

        // Hold near the top tick, then drag to the bottom one. 0.6s of hold is
        // safely past the recognizer's 0.25s gate.
        let top = rail.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.04))
        let bottom = rail.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.96))
        top.press(forDuration: 0.6, thenDragTo: bottom)

        let landed = NSPredicate(format: "value == 'Word 12 of 12'")
        let scrubbed = XCTNSPredicateExpectation(predicate: landed, object: rail)
        XCTAssertEqual(
            XCTWaiter().wait(for: [scrubbed], timeout: 5), .completed,
            "Scrubbing to the rail's bottom should land on the last word, got \(String(describing: rail.value))"
        )
        XCTAssertTrue(app.keyboards.element.exists, "The keyboard must survive a scrub")

        // The tap path lives on the same surface now, so prove it separately.
        top.tap()
        let tapped = XCTNSPredicateExpectation(
            predicate: NSPredicate(format: "value == 'Word 1 of 12'"), object: rail
        )
        XCTAssertEqual(
            XCTWaiter().wait(for: [tapped], timeout: 5), .completed,
            "Tapping the top tick should jump back to word 1, got \(String(describing: rail.value))"
        )
    }

    func testVerifiedSeedRemainsScrubbable() {
        app.terminate()
        app.launchEnvironment["UITEST_DISABLE_ANIMATIONS"] = "0"
        app.launch()
        tapWhenReady(app.buttons["Restore Wallet"], timeout: 30)
        tapWhenReady(app.buttons["Use Seed Phrase"], timeout: 10)
        let field = app.textFields.firstMatch
        XCTAssertTrue(field.waitForExistence(timeout: 10))
        // This journey exercises verified-word scrubbing. Explicitly focus
        // after the animated entrance; autofocus has separate coverage above.
        focusTextField(field)
        // Rapid keyboard input must not replay a committed word before the
        // next SwiftUI render pass, even while word transitions animate.
        field.typeText(Array(repeating: "abandon", count: 11).joined(separator: " ") + " about ")
        XCTAssertTrue(app.staticTexts["All 12 words verified."].waitForExistence(timeout: 5))
        let rail = app.otherElements["Seed word progress"]
        let top = rail.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.04))
        let bottom = rail.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.96))
        bottom.press(forDuration: 0.6, thenDragTo: top)
        let atStart = XCTNSPredicateExpectation(
            predicate: NSPredicate(format: "value == 'Word 1 of 12'"), object: rail
        )
        XCTAssertEqual(XCTWaiter().wait(for: [atStart], timeout: 5), .completed)
        XCTAssertEqual(field.value as? String, "abandon")
        top.press(forDuration: 0.6, thenDragTo: bottom)
        let atEnd = XCTNSPredicateExpectation(
            predicate: NSPredicate(format: "value == 'Word 12 of 12'"), object: rail
        )
        XCTAssertEqual(XCTWaiter().wait(for: [atEnd], timeout: 5), .completed)
        XCTAssertEqual(field.value as? String, "about")
        XCTAssertTrue(app.staticTexts["All 12 words verified."].exists)
    }

    override func launchEnvironment(for mode: LaunchMode) -> [String: String] {
        var environment = super.launchEnvironment(for: mode)
        environment.removeValue(forKey: "UITEST_DISABLE_ANIMATIONS")
        return environment
    }

    func testSeedControlsRespondAfterAnimatedWelcome() {
        tapWhenReady(app.buttons["onboarding-create-wallet"], timeout: 30)
        let reveal = app.buttons["Reveal seed phrase"]
        XCTAssertTrue(reveal.waitForExistence(timeout: 10))
        let start = ProcessInfo.processInfo.systemUptime
        reveal.tap()
        XCTAssertTrue(reveal.waitForNonExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts["••••••"].firstMatch.waitForNonExistence(timeout: 5))
        tapWhenReady(app.buttons["onboarding-ack-seed"])
        tapWhenReady(app.buttons["onboarding-saved-seed"])
        waitForMainTab()
        // XCTest can spend a minute waiting for the main loop inside tap()
        // and still pass every existence check once the app recovers.
        XCTAssertLessThan(ProcessInfo.processInfo.systemUptime - start, 20)
    }

    func testCopySeedPhraseCtaAppearsAfterShowAllAndCopiesSeedPhrase() {
        tapWhenReady(app.buttons["onboarding-create-wallet"], timeout: 30)

        let toggleAll = app.buttons["onboarding-seed-toggle-all"]
        XCTAssertTrue(toggleAll.waitForExistence(timeout: 15), "Seed step should appear")

        let copyButton = app.buttons["onboarding-copy-seed"]
        XCTAssertFalse(copyButton.exists, "Copy CTA should stay hidden before Show all")

        tapWhenReady(toggleAll, timeout: 10)
        XCTAssertTrue(copyButton.waitForExistence(timeout: 5), "Copy CTA should appear after Show all")
        XCTAssertEqual(copyButton.label, "Copy Seed Phrase")

        tapWhenReady(copyButton, timeout: 5)
        XCTAssertTrue(
            app.staticTexts["Copied seed phrase"].waitForExistence(timeout: 5),
            "Copying should confirm with the shared toast"
        )

        tapWhenReady(toggleAll, timeout: 5)
        XCTAssertTrue(
            copyButton.waitForNonExistence(timeout: 5),
            "Hiding the words again should hide the Copy CTA"
        )

        // Showing all again and tapping one tile collapses back to single-tile view
        // and hides the Copy CTA.
        tapWhenReady(toggleAll, timeout: 5)
        XCTAssertTrue(copyButton.waitForExistence(timeout: 5))
        let firstTile = app.otherElements["onboarding-seed-tile-1"]
        XCTAssertTrue(firstTile.waitForExistence(timeout: 5))
        firstTile.tap()
        XCTAssertTrue(
            copyButton.waitForNonExistence(timeout: 5),
            "Collapsing from Show all to a single tile should hide the Copy CTA"
        )
    }
}
