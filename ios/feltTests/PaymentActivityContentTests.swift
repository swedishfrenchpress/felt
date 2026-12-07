import XCTest
@testable import felt

final class PaymentActivityContentTests: XCTestCase {
    private let now = Date(timeIntervalSince1970: 1_800_000_000)
    private let block: UInt32 = 978_931

    private func sent(minutesAgo: Double = 2, wait: TimeInterval? = 8 * 60, amount: String? = "₿48,200") -> PaymentActivityAttributes {
        PaymentActivityAttributes(
            txid: "tx", isIncoming: false, sentAt: now.addingTimeInterval(-minutesAgo * 60),
            expectedWait: wait, amount: amount, address: "bc1qm4tz…r8xd2e"
        )
    }

    private func received(amount: String? = "₿120,000") -> PaymentActivityAttributes {
        PaymentActivityAttributes(
            txid: "tx", isIncoming: true, sentAt: now.addingTimeInterval(-60),
            expectedWait: nil, amount: amount, address: nil
        )
    }

    private func transaction(incoming: Bool = false, height: UInt32? = nil, id: String = "tx") -> WalletTransaction {
        WalletTransaction(
            id: id, amount: 48_200, type: incoming ? .incoming : .outgoing, date: now,
            status: height == nil ? .pending : .completed,
            confirmedHeight: height, confirmedAt: height.map { _ in now }
        )
    }

    // MARK: - Counting

    func testCountsItsOwnBlockAndEveryBlockAfterIt() {
        XCTAssertEqual(PaymentActivityContent.confirmations(of: transaction(), tip: block), 0)
        XCTAssertEqual(PaymentActivityContent.confirmations(of: transaction(height: block), tip: block), 1)
        XCTAssertEqual(PaymentActivityContent.confirmations(of: transaction(height: block), tip: block + 2), 3)
        XCTAssertEqual(PaymentActivityContent.confirmations(of: transaction(height: block), tip: block + 40), 6)
    }

    func testInABlockCountsOneEvenBeforeTheServerListsIt() {
        XCTAssertEqual(PaymentActivityContent.confirmations(of: transaction(height: block), tip: block - 1), 1)
        XCTAssertEqual(PaymentActivityContent.confirmations(of: transaction(height: block), tip: nil), 1)
    }

    // MARK: - Words

    func testASentPaymentWaitsWithWhenItIsDue() {
        let state = PaymentActivityContent.state(for: sent(), transaction: transaction(), tip: block - 1, now: now)
        XCTAssertEqual(state.confirmations, 0)
        XCTAssertEqual(state.title, "Waiting for a block")
        XCTAssertEqual(state.key, "in 6 min")
        XCTAssertEqual(state.waiting, "6 min")
        XCTAssertEqual(state.detail, "₿48,200 to bc1qm4tz…r8xd2e")
        XCTAssertEqual(state.fill, 0.25, accuracy: 0.001)
        XCTAssertTrue(state.staleKey.hasPrefix("due "))
    }

    func testPastDueWithNoBlockSinceSaysDueNow() {
        let older = [ChainBlock(height: block - 1, time: now.addingTimeInterval(-30 * 60))]
        let state = PaymentActivityContent.state(
            for: sent(minutesAgo: 24), transaction: transaction(), tip: block - 1, blocks: older, now: now
        )
        XCTAssertEqual(state.key, "due now")
        XCTAssertFalse(state.keyIsCaution)
        XCTAssertEqual(state.waiting, "now")
    }

    func testALatePaymentSaysSoInTheCautionColour() {
        let state = PaymentActivityContent.state(for: sent(minutesAgo: 24), transaction: transaction(), tip: block - 1, now: now)
        XCTAssertEqual(state.key, "16 min late")
        XCTAssertTrue(state.keyIsCaution)
        XCTAssertEqual(state.waiting, "late")
    }

    func testAReceivedPaymentNeverClaimsATime() {
        let state = PaymentActivityContent.state(for: received(), transaction: transaction(incoming: true), tip: block - 1, now: now)
        XCTAssertEqual(state.title, "Pending")
        XCTAssertEqual(state.key, "waiting")
        XCTAssertEqual(state.waiting, "0 of 6")
        XCTAssertEqual(state.detail, "₿120,000 on its way to you")
        XCTAssertLessThanOrEqual(state.fill, BlockConfirmation.unknownFillCeiling)
    }

    func testInABlockItCountsToSix() {
        let sentState = PaymentActivityContent.state(for: sent(), transaction: transaction(height: block), tip: block + 2, now: now)
        XCTAssertEqual(sentState.title, "Confirmed")
        XCTAssertEqual(sentState.key, "3 of 6")
        XCTAssertEqual(sentState.staleKey, "3 of 6")

        let receivedState = PaymentActivityContent.state(
            for: received(), transaction: transaction(incoming: true, height: block), tip: block, now: now
        )
        XCTAssertEqual(receivedState.title, "Received")
        XCTAssertEqual(receivedState.key, "1 of 6")
        XCTAssertEqual(receivedState.detail, "₿120,000 is in your balance")
    }

    func testSixBlocksIsSettledInItsBlock() {
        let state = PaymentActivityContent.state(for: sent(), transaction: transaction(height: block), tip: block + 5, now: now)
        XCTAssertEqual(state.confirmations, 6)
        XCTAssertEqual(state.title, "Settled")
        XCTAssertEqual(state.key, "Block 978,931")
    }

    func testHiddenBalancesKeepTheAmountOffTheLockScreen() {
        let sentState = PaymentActivityContent.state(for: sent(amount: nil), transaction: transaction(), tip: nil, now: now)
        XCTAssertEqual(sentState.detail, "To bc1qm4tz…r8xd2e")
        let receivedState = PaymentActivityContent.state(for: received(amount: nil), transaction: nil, tip: nil, now: now)
        XCTAssertEqual(receivedState.detail, "On its way to you")
    }

    func testWithNoKnownWaitASentPaymentShowsTheCount() {
        let state = PaymentActivityContent.state(for: sent(wait: nil), transaction: transaction(), tip: nil, now: now)
        XCTAssertEqual(state.key, "")
        XCTAssertEqual(state.waiting, "0 of 6")
    }

    // MARK: - Going stale

    func testAWaitingPaymentGoesStaleOnceItIsPastDue() {
        let attributes = sent()
        let state = PaymentActivityContent.state(for: attributes, transaction: transaction(), tip: nil, now: now)
        let due = attributes.sentAt.addingTimeInterval(8 * 60 + BlockConfirmation.lateGrace)
        XCTAssertEqual(PaymentActivityContent.staleDate(for: attributes, state: state), due)
    }

    func testAPaymentInABlockGoesStaleHalfAnHourAfterTheLastLook() {
        let attributes = sent()
        let state = PaymentActivityContent.state(for: attributes, transaction: transaction(height: block), tip: block, now: now)
        XCTAssertEqual(PaymentActivityContent.staleDate(for: attributes, state: state), now.addingTimeInterval(30 * 60))
    }

    // MARK: - Starting

    func testFollowsOnlyNewPaymentsComingInWithFewerThanSixBlocks() {
        let old = transaction(incoming: true, id: "old")
        let new = transaction(incoming: true, id: "new")
        let deep = transaction(incoming: true, height: block - 10, id: "deep")
        let outgoing = transaction(id: "out")
        var own = transaction(incoming: true, id: "own")
        own.isSelfTransfer = true
        let arrivals = PaymentActivityContent.arrivals(
            previous: ["old": old], current: [old, new, deep, outgoing, own], tip: block
        )
        XCTAssertEqual(arrivals.map(\.id), ["new"])
    }
}
