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

    func testTheWalletsScanButtonOpensSend() {
        waitForMainTab()
        // There is one scanner, the Send tab's block. The button goes there.
        tapWhenReady(app.buttons["wallet-scan-button"])
        waitForSelectedTab("Send")
        // This wallet is empty, so Send has nothing to scan for yet.
        XCTAssertTrue(screen("send-empty-state").waitForExistence(timeout: 5))
        XCTAssertFalse(app.navigationBars["Scan QR Code"].exists, "No second scanner opens over the wallet")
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

    func testSendAtZeroShowsOnlyTheEmptyState() {
        tapTab("Send")
        XCTAssertTrue(app.navigationBars["Send"].waitForExistence(timeout: 5))
        // Nothing to spend: the empty state stands alone, with no camera, no
        // way to give an address and no keypad.
        let empty = app.descendants(matching: .any)["send-empty-state"]
        XCTAssertTrue(empty.waitForExistence(timeout: 10))
        XCTAssertTrue(empty.label.contains("No Bitcoin to Send"), empty.label)
        XCTAssertFalse(app.buttons["send-paste"].exists)
        XCTAssertFalse(app.buttons["send-enter-address"].exists)
        XCTAssertFalse(app.buttons["5"].exists)
        XCTAssertFalse(app.buttons["send-continue"].exists)

        tapTab("Wallet")
        tapTab("Send")
        XCTAssertTrue(empty.waitForExistence(timeout: 5))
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
        let viewAll = app.buttons["wallet-view-all"]
        scrollToButton(viewAll)
        tapWhenReady(viewAll, timeout: 10)
        XCTAssertTrue(app.navigationBars["History"].waitForExistence(timeout: 5))
        XCTAssertTrue(mainTabBar(timeout: 5).exists, "History belongs to the wallet tab")

        let row = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Bitcoin received'")).firstMatch
        tapWhenReady(row, timeout: 10)
        let detail = screen("transaction-detail")
        XCTAssertTrue(detail.waitForExistence(timeout: 5))
        // Where it stands is the block card's: a settled payment's card names its block.
        let card = app.descendants(matching: .any)["transaction-detail-status"]
        XCTAssertTrue(card.exists, "The receipt says where the payment stands")
        XCTAssertTrue(card.label.hasPrefix("In block") || card.label.hasPrefix("Settled"), card.label)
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
        let back = app.buttons["nav-back"]
        XCTAssertTrue(back.waitUntilEnabledAndHittable(timeout: 5), "A pushed receipt uses the bare back button")
        back.tap()
        XCTAssertTrue(app.navigationBars["History"].waitForExistence(timeout: 5))
    }

    func testSendOpensOnTheWindowAndAsksForAnAddressFirst() {
        tapTab("Send")
        XCTAssertTrue(app.navigationBars["Send"].waitForExistence(timeout: 5))
        // The address comes first: the window, and the two other ways to give one.
        XCTAssertTrue(app.buttons["send-paste"].waitForExistence(timeout: 10))
        XCTAssertTrue(app.buttons["send-enter-address"].exists)
        XCTAssertTrue(app.staticTexts["send-hint"].exists)
        // No amount is asked for until there is someone to send it to.
        XCTAssertFalse(app.buttons["5"].exists)
        XCTAssertFalse(app.buttons["send-continue"].exists)
        XCTAssertFalse(app.buttons["send-back"].exists)
    }

    func testAnAddressBringsTheAmountAndBackReturnsToTheWindow() {
        tapTab("Send")
        enterSendAddress()
        // The recipient is on the page, whole, and the amount is asked for under it.
        let recipient = screen("send-recipient")
        XCTAssertTrue(recipient.waitForExistence(timeout: 5))
        XCTAssertTrue(recipient.label.contains("bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq"), recipient.label)
        XCTAssertTrue(app.buttons["send-max"].exists)
        XCTAssertFalse(app.buttons["send-paste"].exists)
        // The address is there to be checked, not pressed: a touch on it
        // goes nowhere. Back is the one way back.
        XCTAssertFalse(app.buttons["send-recipient"].exists, "The recipient is not a button")
        recipient.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
        XCTAssertTrue(app.buttons["send-max"].exists, "A tap on the recipient stays on the amount")

        tapWhenReady(app.buttons["send-back"])
        XCTAssertTrue(app.buttons["send-paste"].waitForExistence(timeout: 5))
        XCTAssertFalse(app.buttons["send-continue"].exists)
    }

    func testAmountOverTheBalanceSaysNotEnoughBitcoin() {
        tapTab("Send")
        enterSendAddress()
        XCTAssertTrue(app.buttons["send-max"].waitForExistence(timeout: 10))
        for key in ["9", "9", "9", "9", "9", "9", "9", "9", "9"] { tapWhenReady(app.buttons[key]) }
        XCTAssertTrue(app.staticTexts["Not enough bitcoin"].waitForExistence(timeout: 5))
        XCTAssertFalse(app.buttons["send-continue"].isEnabled)
        for _ in 0..<9 { app.buttons["Delete"].tap() }
        XCTAssertTrue(app.staticTexts["Not enough bitcoin"].waitForNonExistence(timeout: 5))
    }

    func testEnterAddressRefusesWhatIsNotAnAddress() {
        tapTab("Send")
        tapWhenReady(app.buttons["send-enter-address"], timeout: 10)

        XCTAssertTrue(app.navigationBars["Send to"].waitForExistence(timeout: 5))
        let field = app.textFields["send-to-field"]
        XCTAssertTrue(field.waitForExistence(timeout: 5))
        focusTextField(field)
        field.typeText("lnbc1notanaddress\n")
        XCTAssertTrue(app.staticTexts["Not a Bitcoin address"].waitForExistence(timeout: 5))

        // An address for another network is said as such, with both networks named.
        let typed = field.value as? String ?? ""
        field.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: typed.count))
        field.typeText("tb1q6rz28mcfaxtmd6v789l9rrlrusdprr9pqcpvkl")
        XCTAssertTrue(
            app.staticTexts["This address is for a test network. This wallet is on Bitcoin mainnet."]
                .waitForExistence(timeout: 5)
        )

        // A Lightning invoice is named too, without waiting for a return.
        field.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 42))
        field.typeText("lnbc2500u1pvjluezpp5qqqsyqcyq5rqwzqfqqqsyqcyq5rqwzqfqqqsyqcyq5rqwzqfqypq")
        XCTAssertTrue(
            app.staticTexts["This is for Lightning. felt sends to Bitcoin addresses only."].waitForExistence(timeout: 5)
        )
    }

    func testContinueTradesTheKeypadForTheReviewWhichCannotLoadFeesOffline() {
        tapTab("Send")
        enterSendAddress()
        for key in ["2", "1", "0", "0", "0"] { tapWhenReady(app.buttons[key]) }
        let cont = app.buttons["send-continue"]
        XCTAssertTrue(cont.isEnabled)
        tapWhenReady(cont)

        // The review is the same page: the speeds stand where the keypad was.
        XCTAssertTrue(app.navigationBars["Review"].waitForExistence(timeout: 10))
        XCTAssertTrue(screen("send-review-fee").waitForExistence(timeout: 5))
        for speed in ["fast", "normal", "slow"] {
            XCTAssertTrue(app.buttons["fee-speed-\(speed)"].exists, "The \(speed) speed is a button to VoiceOver")
        }
        // A review shows what is still to decide. The fee and the total
        // belong on the result (PRODUCT.md, principle 8).
        XCTAssertFalse(
            app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH 'Total'")).firstMatch.exists,
            "A review before paying has no Total line"
        )
        XCTAssertFalse(app.buttons["5"].exists)
        // The UI-test launch never talks to a server, and the wallet never
        // guesses a fee.
        XCTAssertTrue(app.staticTexts["Couldn't load network fees"].waitForExistence(timeout: 30))
        XCTAssertTrue(app.buttons["send-review-retry"].exists)
        XCTAssertFalse(app.buttons["send-commit"].exists)

        // Back is one screen back: the keypad, with the amount as it was.
        tapWhenReady(app.buttons["send-back"])
        XCTAssertTrue(app.buttons["send-continue"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["5"].exists)
    }

    func testMaxIsASwitchThatFillsTheWholeBalance() {
        tapTab("Send")
        enterSendAddress()
        let max = app.buttons["send-max"]
        tapWhenReady(max, timeout: 10)
        let on = XCTNSPredicateExpectation(predicate: NSPredicate(format: "value BEGINSWITH 'On'"), object: max)
        XCTAssertEqual(XCTWaiter.wait(for: [on], timeout: 5), .completed)
        XCTAssertTrue(app.buttons["send-continue"].isEnabled)
        // Delete turns Max off: there is nothing typed to take a digit from.
        tapWhenReady(app.buttons["Delete"])
        let typed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "NOT (value BEGINSWITH 'On')"), object: max)
        XCTAssertEqual(XCTWaiter.wait(for: [typed], timeout: 5), .completed)
        XCTAssertTrue(app.buttons["send-continue"].waitUntilEnabled(false, timeout: 5), "Delete under Max clears the amount")
        // A digit pressed while Max is on starts a new amount. It is not
        // added to the balance's digits.
        tapWhenReady(max)
        XCTAssertEqual(XCTWaiter.wait(for: [XCTNSPredicateExpectation(predicate: NSPredicate(format: "value BEGINSWITH 'On'"), object: max)], timeout: 5), .completed)
        tapWhenReady(app.buttons["7"])
        let seven = XCTNSPredicateExpectation(
            predicate: NSPredicate(format: "label == '7 sat' OR label == '\u{20BF}7' OR label == 'Amount: 7 sat' OR label == 'Amount: \u{20BF}7'"),
            object: screen("send-amount")
        )
        XCTAssertEqual(
            XCTWaiter.wait(for: [seven], timeout: 5), .completed,
            "A key after Max is the whole new amount, not a digit more on the balance: \(screen("send-amount").label)"
        )
        XCTAssertFalse((max.value as? String ?? "").hasPrefix("On"))
        tapWhenReady(app.buttons["Delete"])
        // A second tap on Max turns it off and clears the amount.
        tapWhenReady(max)
        XCTAssertEqual(XCTWaiter.wait(for: [XCTNSPredicateExpectation(predicate: NSPredicate(format: "value BEGINSWITH 'On'"), object: max)], timeout: 5), .completed)
        tapWhenReady(max)
        XCTAssertTrue(app.buttons["send-continue"].waitUntilEnabled(false, timeout: 5))
    }
}
