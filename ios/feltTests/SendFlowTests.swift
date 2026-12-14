import XCTest
@testable import felt

/// The Send tab's steps and their rules: the address first, one screen back
/// at a time, Max as a switch, and a Send that a double tap cannot reach.
@MainActor
final class SendFlowTests: XCTestCase {
    private let address = "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq"
    private let balance: UInt64 = 184_250

    private func plain() -> BitcoinRequest { BitcoinRequest(address: address, amountSats: nil) }
    private func link(_ sats: UInt64) -> BitcoinRequest { BitcoinRequest(address: address, amountSats: sats) }

    func testItStartsAtTheWindowWithNothingToSend() {
        let flow = SendFlow()
        XCTAssertEqual(flow.step, .landing)
        XCTAssertNil(flow.destination)
        XCTAssertFalse(flow.isPaying)
        XCTAssertFalse(flow.canGoBack)
    }

    func testAnAddressHandedInFromOutsideGoesStraightToTheAmount() {
        let flow = SendFlow()
        flow.take(plain(), holding: false)
        XCTAssertEqual(flow.step, .amount)
        XCTAssertEqual(flow.destination?.address, address)
        XCTAssertTrue(flow.isPaying)
        XCTAssertTrue(flow.canGoBack)
        XCTAssertFalse(flow.animatesPageTurn, "external handoffs land at once without replaying the scanner carry")
    }

    func testAnAddressReadOnTheTabIsHeldUnderItsCodeFirst() {
        let flow = SendFlow()
        flow.take(plain(), holding: true)
        XCTAssertEqual(flow.step, .reading, "the address shows whole for a beat before the page turns")
        XCTAssertNotNil(flow.readAt)
        XCTAssertFalse(flow.isPaying)
        XCTAssertFalse(flow.canGoBack)
        XCTAssertTrue(flow.animatesPageTurn)
    }

    func testATapDuringTheHoldTurnsThePageAtOnce() {
        let flow = SendFlow()
        flow.take(plain(), holding: true)
        flow.finishReading()
        XCTAssertEqual(flow.step, .amount, "the hold is there to be seen, not to be waited out")
        XCTAssertTrue(flow.canGoBack)
    }

    func testEndingTheHoldOfALinkThatNamesItsAmountLandsOnTheReview() {
        let flow = SendFlow()
        flow.take(link(25_000), holding: true)
        flow.finishReading()
        XCTAssertEqual(flow.step, .review)
    }

    func testEndingTheHoldDoesNothingAnywhereElse() {
        let flow = SendFlow()
        flow.finishReading()
        XCTAssertEqual(flow.step, .landing)
        flow.take(plain(), holding: false)
        flow.continueToReview(balance: 100_000)
        flow.finishReading()
        XCTAssertEqual(flow.step, .review, "only a held address has a hold to end")
    }

    /// The hold's own timer is cancelled with it: back at the window before
    /// it would have run out, the page must not turn by itself.
    func testAHoldEndedEarlyDoesNotTurnThePageASecondTime() async throws {
        let flow = SendFlow()
        flow.take(plain(), holding: true)
        flow.finishReading()
        flow.back()
        XCTAssertEqual(flow.step, .landing)
        try await Task.sleep(for: FeltMotion.readHold + .milliseconds(200))
        XCTAssertEqual(flow.step, .landing)
    }

    func testALinkThatNamesItsAmountLandsOnTheReview() {
        let flow = SendFlow()
        flow.take(link(25_000), holding: false)
        XCTAssertEqual(flow.step, .review, "one screen is next, and for a link it is the review")
        XCTAssertEqual(flow.enteredSats(balance: balance), 25_000)
        XCTAssertFalse(flow.isUsingMax)
    }

    func testBackGoesOneScreenAtATime() {
        let flow = SendFlow()
        flow.take(link(25_000), holding: false)
        XCTAssertFalse(flow.back())
        XCTAssertEqual(flow.step, .amount, "from the review, back is the keypad")
        XCTAssertEqual(flow.enteredSats(balance: balance), 25_000, "with the amount as it was")
        XCTAssertFalse(flow.back())
        XCTAssertEqual(flow.step, .landing, "and from the keypad, the window")
        XCTAssertNil(flow.destination)
    }

    func testBackFromVaultMoveInReturnsToTheVaultAndClearsTheTab() {
        let flow = SendFlow()
        flow.take(plain(), holding: false, returningToVault: true)
        XCTAssertEqual(flow.step, .amount)
        XCTAssertTrue(flow.returnsToVault)
        flow.type("25000")
        flow.continueToReview(balance: balance)
        XCTAssertEqual(flow.step, .review)

        XCTAssertFalse(flow.back(), "from the review, back still goes to the keypad first")
        XCTAssertEqual(flow.step, .amount)
        XCTAssertTrue(flow.returnsToVault)

        XCTAssertTrue(flow.back(), "from the keypad, back returns to the vault")
        XCTAssertEqual(flow.step, .landing)
        XCTAssertNil(flow.destination)
        XCTAssertEqual(flow.enteredSats(balance: balance), 0)
        XCTAssertFalse(flow.returnsToVault)
    }

    func testAnotherRequestClearsReturningToVault() {
        let flow = SendFlow()
        flow.take(plain(), holding: false, returningToVault: true)
        XCTAssertTrue(flow.returnsToVault)
        flow.take(plain(), holding: false)
        XCTAssertFalse(flow.returnsToVault)
        XCTAssertFalse(flow.back(), "a normal request returns to the window, not the vault")
        XCTAssertEqual(flow.step, .landing)
    }

    func testChangingTheRecipientKeepsTheAmount() {
        let flow = SendFlow()
        flow.take(plain(), holding: false)
        flow.type("21000")
        flow.changeRecipient()
        XCTAssertEqual(flow.step, .landing)
        XCTAssertNil(flow.destination)
        flow.take(plain(), holding: false)
        XCTAssertEqual(flow.enteredSats(balance: balance), 21_000, "the amount typed waits for the next address")
    }

    func testContinueOnlyWorksFromTheKeypad() {
        let flow = SendFlow()
        flow.continueToReview(balance: balance)
        XCTAssertEqual(flow.step, .landing)
        flow.take(plain(), holding: false)
        flow.type("21000")
        flow.continueToReview(balance: balance)
        XCTAssertEqual(flow.step, .review)
    }

    func testMaxIsASwitch() {
        let flow = SendFlow()
        flow.take(plain(), holding: false)
        flow.toggleMax(balance: balance)
        XCTAssertTrue(flow.isUsingMax)
        XCTAssertEqual(flow.enteredSats(balance: balance), balance)
        XCTAssertEqual(flow.sendAmount(balance: balance), .max)
        XCTAssertNil(flow.maxAfterFee, "what the fee leaves is only said once the payment is built")
        flow.toggleMax(balance: balance)
        XCTAssertFalse(flow.isUsingMax)
        XCTAssertEqual(flow.enteredSats(balance: balance), 0, "turned off, Max clears the amount")
    }

    func testTypingTakesOverFromMaxAndFromALinksAmount() {
        let flow = SendFlow()
        flow.take(plain(), holding: false)
        flow.toggleMax(balance: balance)
        flow.type("5")
        XCTAssertFalse(flow.isUsingMax)
        XCTAssertEqual(flow.enteredSats(balance: balance), 5)

        let linked = SendFlow()
        linked.take(link(25_000), holding: false)
        linked.back()
        linked.type("7")
        XCTAssertNil(linked.requestedSats)
        XCTAssertEqual(linked.enteredSats(balance: balance), 7)
    }

    func testSendDoesNothingWithoutAPaymentBuilt() {
        let flow = SendFlow()
        flow.take(link(25_000), holding: false)
        flow.send(now: Date().addingTimeInterval(10))
        XCTAssertEqual(flow.step, .review, "there is no payment to send until the fees have built one")
        XCTAssertNil(flow.sent)
    }

    func testSendRefusesMismatchedPreparedID() {
        let prepared = PreparedSend(id: UUID(), address: address, amount: 25_000, fee: 300, txid: "abc")
        let flow = SendFlow(
            preview: .review,
            destination: link(25_000),
            amount: 25_000,
            prepared: [.normal: .success(prepared)]
        )
        flow.wallet = WalletManager(
            settingsStore: SettingsStore(storage: InMemoryStorage()),
            defaults: UserDefaults(suiteName: "felt-sendflow-\(UUID().uuidString)")!,
            keychainService: KeychainService(serviceName: "com.swedishfrenchpress.felt.tests.\(UUID().uuidString)"),
            storeDirectory: FileManager.default.temporaryDirectory.appendingPathComponent("felt-sf-\(UUID().uuidString)")
        )
        flow.send(expectedID: UUID(), now: Date().addingTimeInterval(10))
        XCTAssertEqual(flow.step, .review)
        XCTAssertNil(flow.sent)
    }

    func testResetClearsTheTabForTheNextPayment() {
        let flow = SendFlow()
        flow.take(link(25_000), holding: false)
        flow.choose(.fast)
        flow.reset()
        XCTAssertEqual(flow.step, .landing)
        XCTAssertNil(flow.destination)
        XCTAssertEqual(flow.enteredSats(balance: balance), 0)
        XCTAssertEqual(flow.speed, .normal)
        XCTAssertNil(flow.refusal)
    }

    func testARefusalIsSaidAndNothingIsTaken() {
        let flow = SendFlow()
        flow.refuse(BitcoinRequestError.notBitcoinAddress.message)
        XCTAssertEqual(flow.refusal, "Not a Bitcoin address")
        XCTAssertEqual(flow.step, .landing)
        XCTAssertNil(flow.destination)
        // A good address clears it.
        flow.take(plain(), holding: false)
        XCTAssertNil(flow.refusal)
    }

    /// Beside the mark the address shares its row. Under it, at the largest
    /// text sizes, the address starts on the mark's own margin, takes the
    /// page's width, and the row is as tall as both.
    func testTheAddressGoesUnderTheMarkOnItsMargin() {
        let words = CGSize(width: 300, height: 180)
        let beside = RecipientPlace(width: 390, markSide: 44, words: words)
        let under = RecipientPlace(width: 390, markSide: 72, words: words, stacked: true)
        let margin = HeroAmountMetrics.sideInset

        XCTAssertEqual(beside.rowHeight, 180, "beside, the row is as tall as the taller of the two")
        XCTAssertEqual(under.rowHeight, 72 + RecipientPlace.stackGap + 180)
        XCTAssertGreaterThan(under.wordsWidth, beside.wordsWidth, "under the mark the address has the page's width")
        XCTAssertEqual(under.wordsWidth, 390 - margin - RecipientPlace.trailing)
        // The address is centred in a full-width row before it is moved.
        let leadingEdge = (390 - words.width) / 2 + under.wordsBesideMark.width
        XCTAssertEqual(leadingEdge, margin, accuracy: 0.01, "the address starts where the mark does")
        XCTAssertEqual(under.wordsBesideMark.height, RecipientPlace.markTop + 72 + RecipientPlace.stackGap)
        XCTAssertEqual(under.mark.height, RecipientPlace.markTop, "the mark stands at the top of its room")
        XCTAssertEqual(under.markRow.height, under.rowHeight, "the whole of both is the row to press")
    }

    func testTheSameAddressAlwaysWearsTheSameMark() {
        let first = RecipientCode.mark(for: address)
        XCTAssertEqual(first, RecipientCode.mark(for: address))
        XCTAssertEqual(first.count, RecipientCode.markSide * RecipientCode.markSide)
        XCTAssertNotEqual(first, RecipientCode.mark(for: "bc1q6rz28mcfaxtmd6v789l9rrlrusdprr9pf2ghwm"))
        // Three corners, each three cells by three.
        XCTAssertEqual(first.filter { $0 == .corner }.count, 27)
    }

    func testFreshExternalHandoffClearsStaleAmountAndMax() {
        let flow = SendFlow()
        flow.take(plain(), holding: false)
        flow.toggleMax(balance: balance)
        XCTAssertTrue(flow.isUsingMax)

        // Moving bitcoin into the vault (or opening an amount-less bitcoin: link)
        // must never inherit Max or a stale typed amount from an earlier draft.
        flow.take(plain(), holding: false, returningToVault: true)
        XCTAssertFalse(flow.isUsingMax)
        XCTAssertEqual(flow.amountString, "")
        XCTAssertNil(flow.requestedSats)
        XCTAssertEqual(flow.enteredSats(balance: balance), 0)
    }

    func testBalanceChangeWithMaxDropsStalePreparedSends() {
        let prepared = PreparedSend(id: UUID(), address: address, amount: 180_000, fee: 300, txid: "abc")
        let flow = SendFlow(
            preview: .review,
            destination: plain(),
            amount: 180_000,
            prepared: [.normal: .success(prepared)]
        )
        flow.back()
        flow.toggleMax(balance: balance)
        XCTAssertTrue(flow.isUsingMax)
        flow.balanceChanged(90_000)
        XCTAssertTrue(flow.prepared.isEmpty)
        XCTAssertEqual(flow.enteredSats(balance: 90_000), 90_000)
    }

    func testIsCommitAllowedEnforcesCommitGuard() {
        let flow = SendFlow()
        flow.take(link(25_000), holding: false)
        XCTAssertFalse(flow.isCommitAllowed(now: Date()))
        XCTAssertTrue(flow.isCommitAllowed(now: Date().addingTimeInterval(SendFlow.commitGuard + 0.05)))
    }

    func testClearRequestedAmountClearsSubCentLinkAmount() {
        let flow = SendFlow()
        flow.take(link(10), holding: false)
        flow.back()
        XCTAssertEqual(flow.requestedSats, 10)
        flow.clearRequestedAmount()
        XCTAssertNil(flow.requestedSats)
        XCTAssertEqual(flow.amountString, "")
        XCTAssertEqual(flow.enteredSats(balance: balance), 0)
    }
}
