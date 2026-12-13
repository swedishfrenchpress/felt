import XCTest

/// UI tests for Settings: the trimmed sections, the Server screen, and the
/// device-level preferences that must survive a relaunch.
final class SettingsUITests: UITestBase {
    override var launchMode: LaunchMode { .seededWallet }
    override var launchesAppAutomatically: Bool { false }

    // MARK: - Helpers

    private func navigateToSettings() {
        // Authentication and locale tests launch with their settings already
        // applied. Other tests start lazily on their first navigation.
        if app.state == .notRunning { app.launch() }
        waitForMainTab()
        let settings = app.buttons["wallet-settings-button"]
        tapWhenReady(settings)
    }

    // MARK: - Tests

    /// Settings holds what an on-chain wallet needs and nothing else.
    func testSettingsShowsOnlyTheOnChainSections() {
        navigateToSettings()
        XCTAssertTrue(screen("settings-screen").waitForExistence(timeout: 10))
        for identifier in [
            "settings-theme", "settings-currency", "settings-app-icon", "settings-notifications", "settings-licenses",
            "settings-backup", "settings-app-lock",
            "settings-server", "settings-network", "settings-delete-wallet",
        ] {
            XCTAssertTrue(app.buttons[identifier].exists, "\(identifier) should be listed")
        }
        scrollToSettingsRow("Donate")
        XCTAssertTrue(app.buttons["settings-donate"].exists, "settings-donate should be listed at the bottom")
        saveScreenshot("settings-bottom")
        for gone in ["Contactless", "Lightning", "Locked Ecash", "Nostr", "Privacy", "Learn about Cashu"] {
            XCTAssertFalse(app.buttons[gone].exists, "\(gone) has no place in an on-chain wallet")
        }
    }

    /// Settings, Licenses shows felt's Apache 2.0 license, trademark notice, and
    /// opens full license texts on tap.
    func testLicensesScreenShowsApacheAndTrademarks() {
        navigateToSettings()
        XCTAssertTrue(screen("settings-screen").waitForExistence(timeout: 10))

        tapWhenReady(app.buttons["settings-licenses"])
        XCTAssertTrue(screen("licenses-screen").waitForExistence(timeout: 10))
        XCTAssertTrue(app.buttons["licenses-apache-2"].exists)
        XCTAssertTrue(app.buttons["licenses-trademarks"].exists)

        tapWhenReady(app.buttons["licenses-trademarks"])
        XCTAssertTrue(screen("license-detail-screen").waitForExistence(timeout: 10))
    }

    /// The Network row moves the wallet to another chain: the address on
    /// Receive is that chain's, the Server screen names that chain's server,
    /// and the choice is still there after a relaunch.
    func testNetworkChoiceMovesTheWalletAndSurvivesRelaunch() {
        navigateToSettings()
        let row = app.buttons["settings-network"]
        XCTAssertTrue(row.waitForExistence(timeout: 10))
        XCTAssertTrue(row.label.contains("Bitcoin"), "A new wallet is on Bitcoin")

        tapWhenReady(row)
        for network in ["Bitcoin", "Signet", "Regtest"] {
            XCTAssertTrue(app.buttons[network].waitForExistence(timeout: 5), "\(network) should be offered")
        }
        tapWhenReady(app.buttons["Signet"])
        dismissSheet()
        XCTAssertTrue(
            app.buttons.matching(NSPredicate(format: "identifier == 'settings-network' AND label CONTAINS 'Signet'"))
                .firstMatch.waitForExistence(timeout: 10),
            "The row should name the chosen network"
        )

        tapWhenReady(app.buttons["settings-server"])
        let field = app.textFields["server-url-field"]
        XCTAssertTrue(field.waitForExistence(timeout: 5))
        XCTAssertEqual(field.value as? String, "https://blockstream.info/signet/api")
        tapWhenReady(app.navigationBars.buttons.element(boundBy: 0))
        tapWhenReady(app.navigationBars.buttons.element(boundBy: 0))

        tapTab("Receive")
        let address = app.buttons["receive-address"]
        XCTAssertTrue(address.waitForExistence(timeout: 10))
        XCTAssertTrue((address.value as? String ?? "").hasPrefix("tb1q"), "Receive should show a Signet address")

        relaunchPreservingWallet()
        navigateToSettings()
        XCTAssertTrue(app.buttons["settings-network"].waitForExistence(timeout: 10))
        XCTAssertTrue(app.buttons["settings-network"].label.contains("Signet"), "The network must survive a fresh process")
    }

    /// Changing networks from the bottom of Settings must not reset the
    /// scroll position behind the sheet when the Signet mark appears or leaves.
    func testChangingNetworkKeepsSettingsScrollPosition() {
        navigateToSettings()
        let scrollView = app.scrollViews.firstMatch
        let row = app.buttons["settings-network"]
        XCTAssertTrue(row.waitForExistence(timeout: 10))
        let initialY = row.frame.minY

        for _ in 0..<3 {
            scrollView.swipeUp()
        }
        let scrolledY = row.frame.minY
        XCTAssertLessThan(
            scrolledY,
            initialY - 20,
            "Settings should be scrolled down before opening Network (initial=\(initialY), scrolled=\(scrolledY))"
        )

        tapWhenReady(row)
        XCTAssertTrue(app.buttons["Signet"].waitForExistence(timeout: 5))

        tapWhenReady(app.buttons["Signet"])
        let signetRow = app.buttons.matching(
            NSPredicate(format: "identifier == 'settings-network' AND label CONTAINS 'Signet'")
        ).firstMatch
        XCTAssertTrue(signetRow.waitForExistence(timeout: 10))

        dismissSheet()
        XCTAssertTrue(signetRow.waitUntilEnabledAndHittable(timeout: 5))
        let afterSignetY = signetRow.frame.minY
        XCTAssertTrue(
            app.descendants(matching: .any)["Signet network, test coins"].exists,
            "The Signet mark should appear in the navigation bar"
        )
        XCTAssertEqual(
            afterSignetY,
            scrolledY,
            accuracy: 2,
            "Switching to Signet must keep Settings at its scroll position (before=\(scrolledY), after=\(afterSignetY))"
        )

        tapWhenReady(signetRow)
        XCTAssertTrue(app.buttons["Bitcoin"].waitForExistence(timeout: 5))
        tapWhenReady(app.buttons["Bitcoin"])
        let bitcoinRow = app.buttons.matching(
            NSPredicate(format: "identifier == 'settings-network' AND label CONTAINS 'Bitcoin'")
        ).firstMatch
        XCTAssertTrue(bitcoinRow.waitForExistence(timeout: 10))

        dismissSheet()
        XCTAssertTrue(bitcoinRow.waitUntilEnabledAndHittable(timeout: 5))
        let afterBitcoinY = bitcoinRow.frame.minY
        XCTAssertFalse(
            app.descendants(matching: .any)["Signet network, test coins"].exists,
            "The Signet mark should disappear on Bitcoin"
        )
        XCTAssertEqual(
            afterBitcoinY,
            scrolledY,
            accuracy: 2,
            "Switching back to Bitcoin must keep Settings at its scroll position (before=\(scrolledY), after=\(afterBitcoinY))"
        )
    }

    /// The rows that open a sheet open one: App Icon offers its five icons,
    /// Notifications its one switch, App Lock its switch and when it asks.
    func testSheetRowsOpenTheirSheets() {
        navigateToSettings()
        XCTAssertTrue(screen("settings-screen").waitForExistence(timeout: 10))

        tapWhenReady(app.buttons["settings-app-icon"])
        for icon in ["standard", "paper", "goth", "tulip", "halftone"] {
            XCTAssertTrue(app.buttons["app-icon-\(icon)"].waitForExistence(timeout: 5), "\(icon) should be offered")
        }
        XCTAssertTrue(app.buttons["app-icon-suggest"].waitForExistence(timeout: 5), "Empty teaser slot should be offered")
        saveScreenshot("settings-sheet-app-icon")
        tapWhenReady(app.buttons["app-icon-halftone"])
        XCTAssertTrue(app.buttons["app-icon-halftone"].isSelected, "The tapped icon should be the chosen one")
        dismissSheet()

        tapWhenReady(app.buttons["settings-notifications"])
        XCTAssertTrue(app.switches["notifications-toggle"].waitForExistence(timeout: 5))
        saveScreenshot("settings-sheet-notifications")
        dismissSheet()

        tapWhenReady(app.buttons["settings-app-lock"])
        XCTAssertTrue(app.switches["app-lock-toggle"].waitForExistence(timeout: 5))
        XCTAssertFalse(app.switches["app-lock-before-sending"].exists, "Before sending shows only with App Lock on")
        saveScreenshot("settings-sheet-app-lock")
        dismissSheet()

        tapWhenReady(app.buttons["settings-network"])
        XCTAssertTrue(app.buttons["Bitcoin"].waitForExistence(timeout: 5))
        saveScreenshot("settings-sheet-network")
        dismissSheet()
        saveScreenshot("settings-rows")
    }

    /// Tapping the empty sixth slot in App Icon opens the contribution sheet
    /// inviting an icon pull request on GitHub.
    func testAppIconTeaserOpensContributionSheet() {
        navigateToSettings()
        XCTAssertTrue(screen("settings-screen").waitForExistence(timeout: 10))

        tapWhenReady(app.buttons["settings-app-icon"])
        tapWhenReady(app.buttons["app-icon-suggest"])
        XCTAssertTrue(app.buttons["suggest-icon-github"].waitForExistence(timeout: 5))
        saveScreenshot("settings-sheet-suggest-icon")
    }

    /// The Server screen names the default server, explains itself, and has
    /// nothing to restore while the default is in use.
    func testServerScreenShowsTheDefaultAndItsExplanation() {
        navigateToSettings()
        let row = app.buttons["settings-server"]
        XCTAssertTrue(row.label.contains("Default"))
        tapWhenReady(row)
        XCTAssertTrue(app.navigationBars["Server"].waitForExistence(timeout: 5))
        let field = app.textFields["server-url-field"]
        XCTAssertTrue(field.waitForExistence(timeout: 5))
        XCTAssertEqual(field.value as? String, "https://blockstream.info/api")
        XCTAssertTrue(app.staticTexts[
            "felt asks this server about your addresses. Use your own server for more privacy."
        ].exists)
        XCTAssertFalse(app.buttons["server-save"].isEnabled, "Nothing changed, so nothing to save")
        XCTAssertFalse(app.buttons["server-use-default"].isEnabled, "The default is already in use")
    }

    /// A server that cannot be reached is refused, and the old one is kept.
    func testUnreachableServerIsNotSaved() {
        navigateToSettings()
        tapWhenReady(app.buttons["settings-server"])
        let field = app.textFields["server-url-field"]
        focusTextField(field)
        let current = field.value as? String ?? ""
        field.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: current.count))
        field.typeText("http://127.0.0.1:9")
        tapWhenReady(app.buttons["server-save"], timeout: 10)
        XCTAssertTrue(
            app.staticTexts["Couldn't connect to this server"].waitForExistence(timeout: 30),
            "A server that does not answer must be refused"
        )
        tapWhenReady(app.navigationBars.buttons.element(boundBy: 0))
        XCTAssertTrue(app.buttons["settings-server"].label.contains("Default"))
    }

    /// Public plain-HTTP servers are refused with a clear HTTPS message, and
    /// the top-right help button opens the Custom server explanation sheet.
    func testServerScreenRefusesPublicHTTPAndOpensInfoSheet() {
        navigateToSettings()
        tapWhenReady(app.buttons["settings-server"])

        let infoButton = app.buttons["server-info-button"]
        XCTAssertTrue(infoButton.waitForExistence(timeout: 5))
        tapWhenReady(infoButton)
        XCTAssertTrue(app.staticTexts["Custom server"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts["Public servers"].exists)
        dismissSheet()

        let field = app.textFields["server-url-field"]
        focusTextField(field)
        let current = field.value as? String ?? ""
        field.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: current.count))
        field.typeText("http://example.com/api")
        tapWhenReady(app.buttons["server-save"], timeout: 10)
        XCTAssertTrue(
            app.staticTexts["Public servers must use https://. Plain http:// is only allowed on your local network."]
                .waitForExistence(timeout: 10),
            "Public plain HTTP server must explain that https:// is required"
        )
    }

    func testThemeChoicePersistsAcrossRelaunch() {
        navigateToSettings()
        let theme = app.buttons["settings-theme"]
        XCTAssertTrue(theme.label.contains("Blocks"))
        tapWhenReady(theme)
        XCTAssertTrue(app.otherElements["theme-preview"].waitForExistence(timeout: 5))
        tapWhenReady(app.buttons["theme-tulip"])
        tapWhenReady(app.buttons["Dark"], timeout: 5)
        XCTAssertTrue(app.buttons["theme-tulip"].isSelected)
        tapWhenReady(app.navigationBars.buttons.element(boundBy: 0))
        XCTAssertTrue(app.buttons["settings-theme"].label.contains("Tulip"))
        relaunchPreservingWallet()
        navigateToSettings()
        XCTAssertTrue(app.buttons["settings-theme"].label.contains("Tulip"))
        tapWhenReady(app.buttons["settings-theme"])
        XCTAssertTrue(app.buttons["Dark"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["Dark"].isSelected)
        XCTAssertTrue(app.buttons["theme-tulip"].isSelected)
        tapWhenReady(app.buttons["System"])
        tapWhenReady(app.buttons["theme-blocks"])
    }

    func testCurrencyNamesRemainAccessibleAtLargeTextSizes() {
        for (language, locale) in [("en", "en_US"), ("de", "de_DE")] {
            app.terminate()
            app.launchArguments = ["-AppleLanguages", "(\(language))", "-AppleLocale", locale,
                                    "-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityL"]
            app.launch()
            navigateToSettings()
            tapWhenReady(app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Currency")).firstMatch)
            let name = Locale(identifier: locale).localizedString(forCurrencyCode: "USD") ?? "USD"
            let row = app.buttons["USD, \(name)"]
            XCTAssertTrue(row.waitForExistence(timeout: 5))
            XCTAssertTrue(row.isHittable)
            let attachment = XCTAttachment(screenshot: app.screenshot())
            attachment.name = "currency-names-\(locale)-large-text"
            attachment.lifetime = .keepAlways
            add(attachment)
            tapWhenReady(row)
            XCTAssertTrue(screen("settings-screen").waitForExistence(timeout: 5))
        }
    }

    func testSettingsRoundTrip() throws {
        navigateToSettings()

        XCTAssertTrue(
            screen("settings-screen").waitForExistence(timeout: 10),
            "Settings screen should appear"
        )
        XCTAssertTrue(
            app.buttons["Delete Wallet"].waitForExistence(timeout: 5),
            "Settings content should render (Delete Wallet row visible)"
        )
        let tabBar = mainTabBar(timeout: 5)
        XCTAssertEqual(tabBar.buttons.count, 3)
        XCTAssertFalse(tabBar.buttons["Settings"].exists)

        let back = app.navigationBars.buttons.element(boundBy: 0)
        tapWhenReady(back)
        XCTAssertTrue(app.buttons["wallet-settings-button"].waitForExistence(timeout: 5))
        waitForSelectedTab("Wallet")
    }

    func testDeleteWalletSheetCancelPreservesWallet() throws {
        navigateToSettings()
        let deleteRow = app.buttons["Delete Wallet"]
        for _ in 0..<6 {
            if deleteRow.isHittable { break }
            app.scrollViews.firstMatch.swipeUp()
        }
        tapWhenReady(deleteRow)
        XCTAssertTrue(app.staticTexts["Delete wallet?"].waitForExistence(timeout: 5))
        XCTAssertEqual(app.alerts.count, 0)
        XCTAssertTrue(app.buttons["Delete"].exists)
        let attachment = XCTAttachment(screenshot: app.screenshot())
        attachment.name = "Delete wallet confirmation"
        attachment.lifetime = .keepAlways
        add(attachment)
        tapWhenReady(app.buttons["Cancel"])
        XCTAssertFalse(app.staticTexts["Delete wallet?"].exists)
        XCTAssertTrue(screen("settings-screen").exists)
        tapWhenReady(app.navigationBars.buttons.element(boundBy: 0))
        XCTAssertTrue(app.buttons["wallet-settings-button"].waitForExistence(timeout: 5))
    }

    func testDisplayCurrencyPersistsAcrossRelaunchAndCanBeDisabled() {
        navigateToSettings()
        tapWhenReady(app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Currency")).firstMatch)
        tapWhenReady(app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "EUR, ")).firstMatch)
        XCTAssertTrue(screen("settings-screen").waitForExistence(timeout: 5))
        relaunchPreservingWallet()
        navigateToSettings()
        let currency = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Currency")).firstMatch
        XCTAssertTrue(currency.label.contains("EUR"), "Currency preference must survive a fresh process")
        tapWhenReady(currency)
        tapWhenReady(app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "USD, ")).firstMatch)
        tapWhenReady(currency)
        tapWhenReady(app.buttons["Off, sats only"])
        relaunchPreservingWallet()
        navigateToSettings()
        XCTAssertTrue(currency.label.contains("Off"))
    }

    func testCancellingCurrencyPickerPreservesSelection() {
        navigateToSettings()
        let currency = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Currency")).firstMatch
        let original = currency.label
        tapWhenReady(currency)
        let picker = app.navigationBars["Currency"]
        XCTAssertTrue(picker.waitForExistence(timeout: 10))
        let grabber = app.buttons["Sheet Grabber"]
        XCTAssertTrue(grabber.waitUntilEnabledAndHittable(timeout: 10))
        grabber.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
            .press(forDuration: 0.1, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.95)))
        XCTAssertTrue(picker.waitForNonExistence(timeout: 10), "Dragging the sheet grabber should dismiss the picker")
        XCTAssertTrue(currency.waitUntilEnabledAndHittable(timeout: 5))
        XCTAssertEqual(currency.label, original)
    }

    func testDeleteConfirmationRemovesWalletAcrossRelaunch() {
        navigateToSettings()
        scrollToSettingsRow("Delete Wallet")
        tapWhenReady(app.buttons["Delete Wallet"])
        tapWhenReady(app.buttons["Delete"])
        XCTAssertTrue(app.buttons["onboarding-create-wallet"].waitForExistence(timeout: 15))
        app.terminate()
        for key in ["RESET_WALLET", "UITEST_SEED_WALLET"] {
            app.launchEnvironment.removeValue(forKey: key)
        }
        app.launch()
        XCTAssertTrue(app.buttons["onboarding-create-wallet"].waitForExistence(timeout: 15))
        XCTAssertFalse(app.buttons["wallet-settings-button"].exists)
    }

    func testSecurityAndBackupScreensReturnToSettings() {
        navigateToSettings()
        // App Lock opens a sheet now, not a page.
        for title in ["Backup & Restore", "Server"] {
            let row = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", title)).firstMatch
            tapWhenReady(row)
            XCTAssertTrue(app.navigationBars[title].waitForExistence(timeout: 5))
            tapWhenReady(app.navigationBars.buttons.element(boundBy: 0))
            XCTAssertTrue(screen("settings-screen").waitForExistence(timeout: 5))
        }
    }

    /// The back control is a bare chevron, not the system's glass button,
    /// and the swipe from the screen's edge still goes back.
    func testBareBackButtonAndEdgeSwipeReturnToSettings() {
        navigateToSettings()
        XCTAssertTrue(screen("settings-screen").waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["nav-back"].exists)
        tapWhenReady(app.buttons["settings-backup"])
        XCTAssertTrue(app.navigationBars["Backup & Restore"].waitForExistence(timeout: 5))
        let edge = app.coordinate(withNormalizedOffset: CGVector(dx: 0, dy: 0.5))
        edge.press(
            forDuration: 0.01,
            thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.8, dy: 0.5)),
            withVelocity: .default,
            thenHoldForDuration: 0.1
        )
        XCTAssertTrue(screen("settings-screen").waitForExistence(timeout: 5))
        XCTAssertTrue(app.navigationBars["Settings"].waitForExistence(timeout: 5))
    }

    /// Backup offers the seed phrase, a restore and a rescan.
    func testBackupScreenListsSeedPhraseRestoreAndRescan() {
        navigateToSettings()
        tapWhenReady(app.buttons["settings-backup"])
        for title in ["Backup seed phrase", "Restore", "Rescan wallet"] {
            XCTAssertTrue(
                app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", title)).firstMatch
                    .waitForExistence(timeout: 5),
                "\(title) should be offered"
            )
        }
        XCTAssertFalse(app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "iCloud Backup")).firstMatch.exists)
        XCTAssertFalse(app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Recover a deposit")).firstMatch.exists)
    }

    /// Restoring the same seed from Settings is only a fresh look for its
    /// bitcoin: no warning, then the result.
    func testRestoreFromSettingsWithTheSameSeedLooksForBitcoin() {
        navigateToSettings()
        tapWhenReady(app.buttons["settings-backup"])
        tapWhenReady(app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Restore")).firstMatch)
        let field = app.textFields.firstMatch
        XCTAssertTrue(field.waitForExistence(timeout: 10))
        focusTextField(field)
        field.typeText(Array(repeating: "abandon", count: 11).joined(separator: " ") + " about ")
        XCTAssertTrue(app.staticTexts["All 12 words verified."].waitForExistence(timeout: 5))
        tapWhenReady(app.buttons["settings-restore-next"], timeout: 10)
        XCTAssertFalse(app.staticTexts["Replace this wallet?"].exists, "The same seed replaces nothing")
        XCTAssertTrue(app.staticTexts["Wallet restored"].waitForExistence(timeout: 20))
        tapWhenReady(app.buttons["settings-restore-done"])
        XCTAssertTrue(app.navigationBars["Backup & Restore"].waitForExistence(timeout: 5))
    }

    /// "Rescan wallet" looks for the wallet's bitcoin again without asking for
    /// the words, and comes back to where it was opened from.
    func testRescanFromSettingsLooksForBitcoin() {
        navigateToSettings()
        tapWhenReady(app.buttons["settings-backup"])
        tapWhenReady(app.buttons["settings-rescan"])
        XCTAssertTrue(app.staticTexts["Rescan complete"].waitForExistence(timeout: 20))
        tapWhenReady(app.buttons["settings-rescan-done"])
        XCTAssertTrue(app.navigationBars["Backup & Restore"].waitForExistence(timeout: 5))
    }

    /// A different seed takes this wallet's place, so it asks first.
    func testRestoreFromSettingsWithAnotherSeedAsksBeforeReplacing() {
        navigateToSettings()
        tapWhenReady(app.buttons["settings-backup"])
        tapWhenReady(app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Restore")).firstMatch)
        let field = app.textFields.firstMatch
        XCTAssertTrue(field.waitForExistence(timeout: 10))
        focusTextField(field)
        field.typeText("legal winner thank year wave sausage worth useful legal winner thank yellow ")
        XCTAssertTrue(app.staticTexts["All 12 words verified."].waitForExistence(timeout: 5))
        tapWhenReady(app.buttons["settings-restore-next"], timeout: 10)
        XCTAssertTrue(app.staticTexts["Replace this wallet?"].waitForExistence(timeout: 5))
        tapWhenReady(app.buttons["Cancel"])
        XCTAssertTrue(app.buttons["settings-restore-next"].waitForExistence(timeout: 5), "Cancelling keeps the wallet")
    }

    func testUnavailableAuthenticationCannotEnableAppLock() {
        // Reproduce the persisted setting left by the successful-auth test.
        launchWithAuthentication("allow")
        navigateToSettings()
        tapWhenReady(app.buttons["settings-app-lock"])
        setSwitch(app.switches["app-lock-toggle"], toOn: true)
        XCTAssertEqual(app.switches["app-lock-toggle"].value as? String, "1")

        launchWithAuthentication("unavailable")
        navigateToSettings()
        tapWhenReady(app.buttons["settings-app-lock"])
        let toggle = app.switches["app-lock-toggle"]
        XCTAssertEqual(toggle.value as? String, "0", "A fresh test wallet must reset App Lock")
        tapSwitchControl(toggle)
        XCTAssertTrue(app.staticTexts["App Lock is still off. Try turning it on again."]
            .waitForExistence(timeout: 5))
        XCTAssertEqual(toggle.value as? String, "0")
    }

    func testRejectedAuthenticationCannotEnableAppLock() {
        launchWithAuthentication("deny")
        navigateToSettings()
        tapWhenReady(app.buttons["settings-app-lock"])
        let toggle = app.switches["app-lock-toggle"]
        setSwitch(toggle, toOn: false)
        tapSwitchControl(toggle)
        XCTAssertTrue(app.staticTexts["App Lock is still off. Try turning it on again."]
            .waitForExistence(timeout: 5))
        XCTAssertEqual(toggle.value as? String, "0")
    }

    func testSuccessfulAppLockEnablementPersistsAfterRelaunch() {
        launchWithAuthentication("allow")
        navigateToSettings()
        tapWhenReady(app.buttons["settings-app-lock"])
        let toggle = app.switches["app-lock-toggle"]
        setSwitch(toggle, toOn: true)
        let enabled = XCTNSPredicateExpectation(predicate: NSPredicate(format: "value == '1'"), object: toggle)
        XCTAssertEqual(XCTWaiter.wait(for: [enabled], timeout: 5), .completed)
        XCTAssertTrue(app.switches["app-lock-before-sending"].waitForExistence(timeout: 5),
                      "With App Lock on, the sheet offers to ask before sending")
        relaunchPreservingWallet()
        navigateToSettings()
        tapWhenReady(app.buttons["settings-app-lock"])
        XCTAssertTrue(toggle.waitForExistence(timeout: 5))
        XCTAssertEqual(toggle.value as? String, "1")

        // Turning "Before sending" and App Lock back off succeeds once authenticated.
        let beforeSending = app.switches["app-lock-before-sending"]
        setSwitch(beforeSending, toOn: true)
        setSwitch(beforeSending, toOn: false)
        setSwitch(toggle, toOn: false)
        XCTAssertEqual(toggle.value as? String, "0")
    }

    func testRejectedAuthenticationPreventsDeletingWallet() {
        launchWithAuthentication("deny")
        navigateToSettings()
        scrollToSettingsRow("Delete Wallet")
        tapWhenReady(app.buttons["settings-delete-wallet"])
        XCTAssertTrue(app.staticTexts["Delete wallet?"].waitForExistence(timeout: 5))
        tapWhenReady(app.buttons["Delete"])
        XCTAssertFalse(
            app.buttons["onboarding-create-wallet"].waitForExistence(timeout: 2),
            "Denied authentication must not delete the wallet"
        )
        XCTAssertTrue(app.buttons["settings-delete-wallet"].exists)
    }

    func testRejectedSeedRevealKeepsWordsHiddenWithAppLockOff() {
        launchWithAuthentication("deny")
        navigateToSettings()
        tapWhenReady(app.buttons["Backup & Restore"])
        tapWhenReady(app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Backup seed phrase")).firstMatch)
        tapWhenReady(app.buttons["Reveal Recovery Phrase"])
        XCTAssertTrue(app.buttons["Reveal Recovery Phrase"].exists)
        XCTAssertFalse(app.buttons["Copy Recovery Phrase"].exists)
    }

    func testSuccessfulSeedRevealCanBeDismissedWithoutPersistingReveal() {
        launchWithAuthentication("allow")
        navigateToSettings()
        tapWhenReady(app.buttons["Backup & Restore"])
        tapWhenReady(app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Backup seed phrase")).firstMatch)
        tapWhenReady(app.buttons["Reveal Recovery Phrase"])
        XCTAssertTrue(app.buttons["Copy Recovery Phrase"].waitForExistence(timeout: 5))
        relaunchPreservingWallet()
        navigateToSettings()
        tapWhenReady(app.buttons["Backup & Restore"])
        tapWhenReady(app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Backup seed phrase")).firstMatch)
        XCTAssertTrue(app.buttons["Reveal Recovery Phrase"].waitForExistence(timeout: 5))
        XCTAssertFalse(app.buttons["Copy Recovery Phrase"].exists)
    }

    func testCopyRecoveryPhraseShowsConfirmationToastOverBackupSheet() {
        launchWithAuthentication("allow")
        navigateToSettings()
        tapWhenReady(app.buttons["Backup & Restore"])
        tapWhenReady(app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Backup seed phrase")).firstMatch)
        tapWhenReady(app.buttons["Reveal Recovery Phrase"])
        let copyButton = app.buttons["Copy Recovery Phrase"]
        XCTAssertTrue(copyButton.waitForExistence(timeout: 5))
        tapWhenReady(copyButton)
        XCTAssertTrue(
            app.staticTexts["Copied recovery phrase"].waitForExistence(timeout: 5),
            "Copying the revealed recovery phrase should show the confirmation toast"
        )
        saveScreenshot("backup-copied-toast")
    }

    /// Donate sits at the bottom of Settings, offers every coin and Bitcoin
    /// rail from the donate page, copies the shown address, and exposes the
    /// subtle Stripe fiat link.
    func testDonateScreenSwitchesCoinsAndCopiesAddress() {
        navigateToSettings()
        scrollToSettingsRow("Donate")
        tapWhenReady(app.buttons["settings-donate"])

        XCTAssertTrue(screen("donate-screen").waitForExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts["Keep felt free."].exists)
        XCTAssertTrue(app.buttons["donate-qr"].exists)
        XCTAssertTrue(app.links["donate-fiat"].exists || app.buttons["donate-fiat"].exists)

        let address = app.buttons["donate-address"]
        XCTAssertTrue(address.waitForExistence(timeout: 5))
        XCTAssertEqual(address.value as? String, "bc1q7zvstewkcwq253kfg2ku90rzzftfzr2pdrscmv")
        saveScreenshot("settings-donate-btc")

        tapWhenReady(app.buttons["Lightning"])
        XCTAssertEqual(address.value as? String, "erik@primal.net")
        XCTAssertTrue(app.buttons["donate-copy"].label.contains("Copy Lightning address"))

        tapWhenReady(app.buttons["Silent payment"])
        XCTAssertTrue((address.value as? String ?? "").hasPrefix("sp1qqgede"))

        tapWhenReady(app.buttons["donate-coin-xmr"])
        XCTAssertTrue((address.value as? String ?? "").hasPrefix("8BE2Ngxm"))
        saveScreenshot("settings-donate-xmr")

        tapWhenReady(app.buttons["donate-coin-eth"])
        XCTAssertEqual(address.value as? String, "0xC2351579069dc05891184881293ba2FE004d61EC")

        tapWhenReady(app.buttons["donate-coin-sol"])
        XCTAssertEqual(address.value as? String, "GXboDukz2N1asuLP63aYRm2Za3eUgAjV1Ucge7fVVNek")

        tapWhenReady(app.buttons["donate-copy"])
        XCTAssertTrue(
            app.buttons.matching(NSPredicate(format: "identifier == 'donate-copy' AND label == 'Copied'"))
                .firstMatch.waitForExistence(timeout: 5),
            "Copying a donation address should confirm with Copied"
        )

        tapWhenReady(app.buttons["donate-download-qr"])
        XCTAssertTrue(
            app.buttons.matching(NSPredicate(format: "identifier == 'donate-download-qr' AND label == 'Saved'"))
                .firstMatch.waitForExistence(timeout: 5),
            "Downloading a donation QR should confirm with Saved"
        )
    }

    // MARK: - Helpers

    private func launchWithAuthentication(_ outcome: String) {
        app.terminate()
        app.launchEnvironment["UITEST_AUTHENTICATION"] = outcome
        app.launch()
        waitForMainTab()
    }

    private func scrollToSettingsRow(_ title: String) {
        let row = app.buttons[title].firstMatch
        for _ in 0..<8 {
            if row.isHittable { break }
            app.scrollViews.firstMatch.swipeUp()
        }
        XCTAssertTrue(row.isHittable, "Settings row must be reachable: \(title)")
    }

    private func setSwitch(_ element: XCUIElement, toOn: Bool) {
        XCTAssertTrue(element.waitUntilEnabledAndHittable(timeout: 10))
        let isOn = (element.value as? String) == "1"
        let expectedValue = toOn ? "1" : "0"
        if isOn != toOn {
            tapSwitchControl(element)
            let changed = XCTNSPredicateExpectation(
                predicate: NSPredicate(format: "value == %@", expectedValue), object: element
            )
            if XCTWaiter.wait(for: [changed], timeout: 5) != .completed {
                // A touch can be swallowed while the scroll view settles. Retry
                // only after observing that the switch still has its old value.
                XCTAssertEqual(element.value as? String, toOn ? "0" : "1")
                tapSwitchControl(element)
            }
        }
        let finalState = XCTNSPredicateExpectation(
            predicate: NSPredicate(format: "value == %@", expectedValue), object: element
        )
        XCTAssertEqual(XCTWaiter.wait(for: [finalState], timeout: 5), .completed,
                       "Switch must reach the requested state before continuing")
    }

    /// SwiftUI can replace the nested native switch while the settings page
    /// settles. Wait for its geometry to stabilize before delivering a touch.
    private func tapSwitchControl(_ element: XCUIElement) {
        XCTAssertTrue(element.waitUntilEnabledAndHittable(timeout: 10))
        let control = element.switches.firstMatch
        let target = control.exists ? control : element
        XCTAssertTrue(target.waitUntilEnabledAndHittable(timeout: 10))
        var previousFrame = CGRect.null
        var stableSince = Date()
        let settled = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            guard target.exists, target.isEnabled, target.isHittable else {
                previousFrame = .null
                stableSince = Date()
                return false
            }
            let frame = target.frame
            guard !frame.isEmpty, !frame.isInfinite, frame == previousFrame else {
                previousFrame = frame
                stableSince = Date()
                return false
            }
            return Date().timeIntervalSince(stableSince) >= 0.5
        }, object: nil)
        XCTAssertEqual(XCTWaiter.wait(for: [settled], timeout: 10), .completed,
                       "Switch must settle before interaction")
        // A short press gives the enclosing scroll view time to deliver the
        // touch to the switch. The caller observes the value before any retry.
        target.press(forDuration: 0.1)
    }
}
