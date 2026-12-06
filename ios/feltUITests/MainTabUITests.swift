import XCTest

/// The three tabs and what each shows on a wallet that holds nothing yet.
final class MainTabUITests: UITestBase {
    override var launchMode: LaunchMode { .seededWallet }

    func testThreeTabsInOrderOpeningOnTheWallet() {
        waitForMainTab()
        let tabBar = mainTabBar(timeout: 5)
        XCTAssertEqual(tabBar.buttons.count, 3)
        let receive = tabButton("Receive").frame.midX
        let wallet = tabButton("Wallet").frame.midX
        let send = tabButton("Send").frame.midX
        XCTAssertLessThan(receive, wallet, "Receive sits left of the wallet")
        XCTAssertLessThan(wallet, send, "Send sits right of the wallet")
        waitForSelectedTab("Wallet")
        XCTAssertFalse(tabBar.buttons["History"].exists)
        XCTAssertFalse(tabBar.buttons["Mints"].exists)
    }

    func testWalletTabHasBalanceSettingsAndScanButNoReceiveOrSendButtons() {
        waitForMainTab()
        XCTAssertTrue(app.buttons["wallet-balance"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["wallet-settings-button"].exists)
        XCTAssertTrue(app.buttons["wallet-scan-button"].exists)
        XCTAssertTrue(app.descendants(matching: .any)["home-newest-blocks"].exists)
        XCTAssertFalse(app.staticTexts["No Activity Yet"].exists)
        XCTAssertFalse(app.buttons["wallet-action-receive"].exists)
        XCTAssertFalse(app.buttons["wallet-action-send"].exists)
    }

    func testBalanceTapHidesAndShowsTheBalance() {
        waitForMainTab()
        let balance = app.buttons["wallet-balance"]
        XCTAssertTrue(balance.waitForExistence(timeout: 5))
        XCTAssertTrue(balance.label.hasPrefix("Balance:"))
        balance.tap()
        let hidden = XCTNSPredicateExpectation(
            predicate: NSPredicate(format: "label == 'Balance hidden'"), object: balance
        )
        XCTAssertEqual(XCTWaiter.wait(for: [hidden], timeout: 5), .completed)
        balance.tap()
        let shown = XCTNSPredicateExpectation(
            predicate: NSPredicate(format: "label BEGINSWITH 'Balance:'"), object: balance
        )
        XCTAssertEqual(XCTWaiter.wait(for: [shown], timeout: 5), .completed)
    }

    func testWalletScannerOpens() {
        waitForMainTab()
        tapWhenReady(app.buttons["wallet-scan-button"])
        XCTAssertTrue(app.navigationBars["Scan QR Code"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts["Scan a Bitcoin address"].exists)
    }

    // MARK: Receive

    func testReceiveShowsAnAddressReadyToBePaid() {
        tapTab("Receive")
        let address = app.buttons["receive-address"]
        XCTAssertTrue(address.waitForExistence(timeout: 10))
        // The test seed's first address on mainnet (BIP84).
        let full = "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"
        let shown = XCTNSPredicateExpectation(
            predicate: NSPredicate(format: "value == %@", full), object: address
        )
        XCTAssertEqual(XCTWaiter.wait(for: [shown], timeout: 10), .completed)
        for identifier in ["receive-copy", "receive-share", "receive-new-address"] {
            XCTAssertTrue(app.buttons[identifier].exists, "\(identifier) should be offered")
        }
    }

    func testCopySwapsItsLabelInsteadOfShowingAToast() {
        tapTab("Receive")
        let copy = app.buttons["receive-copy"]
        tapWhenReady(copy, timeout: 10)
        let copied = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label == 'Copied'"), object: copy)
        XCTAssertEqual(XCTWaiter.wait(for: [copied], timeout: 3), .completed)
        let back = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label == 'Copy'"), object: copy)
        XCTAssertEqual(XCTWaiter.wait(for: [back], timeout: 5), .completed)
    }

    func testUseNewAddressShowsAnotherAddress() {
        tapTab("Receive")
        let address = app.buttons["receive-address"]
        XCTAssertTrue(address.waitForExistence(timeout: 10))
        let first = XCTNSPredicateExpectation(
            predicate: NSPredicate(format: "value BEGINSWITH 'bc1q'"), object: address
        )
        XCTAssertEqual(XCTWaiter.wait(for: [first], timeout: 10), .completed)
        let before = address.value as? String

        tapWhenReady(app.buttons["receive-new-address"])
        let changed = XCTNSPredicateExpectation(
            predicate: NSPredicate(format: "value BEGINSWITH 'bc1q' AND value != %@", before ?? ""),
            object: address
        )
        XCTAssertEqual(XCTWaiter.wait(for: [changed], timeout: 10), .completed)

        // The address the user asked for is still there after leaving the tab.
        let chosen = address.value as? String
        tapTab("Wallet")
        tapTab("Receive")
        XCTAssertEqual(address.value as? String, chosen)
    }

    // MARK: Send

    func testSendAtZeroShowsTheEmptyBlockAndStillTakesAnAmount() {
        tapTab("Send")
        XCTAssertTrue(app.navigationBars["Send"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["send-scan-button"].exists)
        // Nothing to spend: the empty state stands where the keypad would.
        let empty = app.descendants(matching: .any)["send-empty-state"]
        XCTAssertTrue(empty.waitForExistence(timeout: 10))
        XCTAssertTrue(empty.label.contains("No Bitcoin to Send"), empty.label)
        XCTAssertFalse(app.buttons["5"].exists, "The keypad waits behind Enter an amount")
        XCTAssertFalse(app.buttons["send-continue"].exists)

        tapWhenReady(app.buttons["send-enter-amount"])
        let cont = app.buttons["send-continue"]
        XCTAssertTrue(cont.waitForExistence(timeout: 5))
        XCTAssertFalse(cont.isEnabled, "Nothing to send at zero")
        XCTAssertFalse(app.buttons["send-max"].exists, "An empty wallet has no Max")
        XCTAssertFalse(empty.exists)

        // Leaving with nothing typed brings the empty state back.
        tapTab("Wallet")
        tapTab("Send")
        XCTAssertTrue(empty.waitForExistence(timeout: 5))
    }

    func testAmountOverTheBalanceSaysNotEnoughBitcoin() {
        tapTab("Send")
        tapWhenReady(app.buttons["send-enter-amount"], timeout: 10)
        tapWhenReady(app.buttons["5"], timeout: 10)
        XCTAssertTrue(app.staticTexts["Not enough bitcoin"].waitForExistence(timeout: 5))
        XCTAssertFalse(app.buttons["send-continue"].isEnabled)
        tapWhenReady(app.buttons["Delete"])
        XCTAssertTrue(app.staticTexts["Not enough bitcoin"].waitForNonExistence(timeout: 5))
    }

    func testSendScannerOpens() {
        tapTab("Send")
        tapWhenReady(app.buttons["send-scan-button"], timeout: 10)
        XCTAssertTrue(app.navigationBars["Scan QR Code"].waitForExistence(timeout: 5))
    }
}

/// The wallet with a balance and some history, from the sample activity
/// fixture: rows, History, the receipt, and Send as far as the review.
final class WalletActivityUITests: UITestBase {
    override var launchMode: LaunchMode { .seededWallet }

    override func launchEnvironment(for mode: LaunchMode) -> [String: String] {
        var environment = super.launchEnvironment(for: mode)
        environment["UITEST_SAMPLE_ACTIVITY"] = "1"
        return environment
    }

    func testRecentActivityListsTheLatestTransactionsWithTheirTitles() {
        waitForMainTab()
        XCTAssertTrue(app.staticTexts["RECENT ACTIVITY"].waitForExistence(timeout: 5)
            || app.staticTexts["Recent activity"].exists)
        for title in ["Receiving Bitcoin", "Bitcoin sent", "Bitcoin received", "Sent to yourself"] {
            XCTAssertTrue(
                app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", title)).firstMatch.exists,
                "\(title) should be a row"
            )
        }
        XCTAssertTrue(
            app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Receiving Bitcoin' AND label CONTAINS 'pending'"))
                .firstMatch.exists,
            "A payment not yet in a block says Pending"
        )
    }

    func testViewAllOpensHistoryAndARowOpensItsReceipt() {
        waitForMainTab()
        tapWhenReady(app.buttons["wallet-view-all"], timeout: 10)
        XCTAssertTrue(app.navigationBars["History"].waitForExistence(timeout: 5))
        XCTAssertTrue(mainTabBar(timeout: 5).exists, "History belongs to the wallet tab")

        let row = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Bitcoin received'")).firstMatch
        tapWhenReady(row, timeout: 10)
        let detail = screen("transaction-detail")
        XCTAssertTrue(detail.waitForExistence(timeout: 5))
        // Where it stands is the block card's: a settled payment's card says Received.
        let card = app.descendants(matching: .any)["transaction-detail-status"]
        XCTAssertTrue(card.exists, "The receipt says where the payment stands")
        XCTAssertTrue(card.label.hasPrefix("Received"), card.label)
        for label in ["Address", "Transaction ID"] {
            XCTAssertTrue(
                app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", label)).firstMatch.exists,
                "\(label) should be on the receipt"
            )
        }
        XCTAssertTrue(
            app.descendants(matching: .any)
                .matching(NSPredicate(format: "label == 'View transaction in block explorer'")).firstMatch.exists
        )
        XCTAssertFalse(app.buttons["Close"].exists, "A sheet is dismissed by swiping, not an X")
    }

    func testSendContinueAsksWhoToSendToAndRefusesWhatIsNotAnAddress() {
        tapTab("Send")
        XCTAssertTrue(app.buttons["send-max"].waitForExistence(timeout: 10))
        for key in ["2", "1", "0", "0", "0"] { tapWhenReady(app.buttons[key]) }
        let cont = app.buttons["send-continue"]
        XCTAssertTrue(cont.isEnabled)
        tapWhenReady(cont)

        XCTAssertTrue(app.navigationBars["Send to"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["send-to-scan"].exists)
        let field = app.textFields["send-to-field"]
        XCTAssertTrue(field.waitForExistence(timeout: 5))
        focusTextField(field)
        field.typeText("lnbc1notanaddress\n")
        XCTAssertTrue(app.staticTexts["Not a Bitcoin address"].waitForExistence(timeout: 5))

        // An address for another network is said as such.
        let typed = field.value as? String ?? ""
        field.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: typed.count))
        field.typeText("tb1q6rz28mcfaxtmd6v789l9rrlrusdprr9pqcpvkl")
        XCTAssertTrue(
            app.staticTexts["This address is for a different Bitcoin network"].waitForExistence(timeout: 5)
        )
    }

    func testScanSitsBesideTheFieldAndOpensTheScanner() {
        tapTab("Send")
        XCTAssertTrue(app.buttons["send-max"].waitForExistence(timeout: 10))
        for key in ["2", "1", "0", "0", "0"] { tapWhenReady(app.buttons[key]) }
        tapWhenReady(app.buttons["send-continue"])

        let field = app.textFields["send-to-field"]
        let scan = app.buttons["send-to-scan"]
        XCTAssertTrue(field.waitForExistence(timeout: 5))
        XCTAssertTrue(scan.waitForExistence(timeout: 5))
        XCTAssertEqual(scan.label, "Scan QR code")
        // Beside the field, on its line, not a row under it.
        XCTAssertGreaterThan(scan.frame.minX, field.frame.maxX)
        XCTAssertLessThan(scan.frame.minY, field.frame.maxY)

        tapWhenReady(scan)
        XCTAssertTrue(app.navigationBars["Scan QR Code"].waitForExistence(timeout: 5))
    }

    func testAValidAddressGoesToTheReviewWhichCannotLoadFeesOffline() {
        tapTab("Send")
        XCTAssertTrue(app.buttons["send-max"].waitForExistence(timeout: 10))
        for key in ["2", "1", "0", "0", "0"] { tapWhenReady(app.buttons[key]) }
        tapWhenReady(app.buttons["send-continue"])
        let field = app.textFields["send-to-field"]
        focusTextField(field)
        field.typeText("bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq")

        XCTAssertTrue(app.navigationBars["Review"].waitForExistence(timeout: 10))
        // The UI-test launch never talks to a server, and the wallet never
        // guesses a fee.
        XCTAssertTrue(app.staticTexts["Couldn't load network fees"].waitForExistence(timeout: 30))
        XCTAssertTrue(app.buttons["send-review-retry"].exists)
        XCTAssertFalse(app.buttons["send-commit"].exists)
    }

    func testMaxFillsTheWholeBalance() {
        tapTab("Send")
        let max = app.buttons["send-max"]
        tapWhenReady(max, timeout: 10)
        let usingMax = XCTNSPredicateExpectation(predicate: NSPredicate(format: "value == 'Using Max'"), object: max)
        XCTAssertEqual(XCTWaiter.wait(for: [usingMax], timeout: 5), .completed)
        XCTAssertTrue(app.buttons["send-continue"].isEnabled)
        // Typing takes over from Max.
        tapWhenReady(app.buttons["Delete"])
        let typed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "value != 'Using Max'"), object: max)
        XCTAssertEqual(XCTWaiter.wait(for: [typed], timeout: 5), .completed)
    }
}
