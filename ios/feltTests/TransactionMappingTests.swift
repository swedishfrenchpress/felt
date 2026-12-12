import XCTest
@testable import felt

/// How BDK's view of a transaction becomes the row History shows.
final class TransactionMappingTests: XCTestCase {
    private let ours = "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"
    private let change = "bc1q8c6fshw2dlwun7ekn9qwf37cu2rn755upcp6el"
    private let theirs = "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq"
    private let block = Date(timeIntervalSince1970: 1_700_000_000)

    private func output(_ value: UInt64, _ address: String, _ ownership: TransactionFacts.Ownership) -> TransactionFacts.Output {
        TransactionFacts.Output(value: value, address: address, ownership: ownership)
    }

    func testIncomingNotYetInABlock() {
        let facts = TransactionFacts(
            txid: "aa", sent: 0, received: 50_000, fee: nil, confirmedAt: nil,
            outputs: [output(50_000, ours, .external), output(120_000, theirs, .notOurs)]
        )
        let seen = Date(timeIntervalSince1970: 1_700_000_500)
        let row = WalletTransaction(facts: facts, firstSeen: seen)

        XCTAssertEqual(row.id, "aa")
        XCTAssertEqual(row.type, .incoming)
        XCTAssertEqual(row.status, .pending)
        XCTAssertEqual(row.amount, 50_000)
        XCTAssertEqual(row.fee, 0, "The sender's fee is not ours to show")
        XCTAssertEqual(row.address, ours)
        XCTAssertEqual(row.date, seen)
        XCTAssertEqual(row.displayTitle, "Receiving Bitcoin")
        XCTAssertEqual(row.displayStatusText, "Pending")
        XCTAssertTrue(row.isPendingIncoming)
        XCTAssertTrue(row.isUnsettled)
    }

    func testIncomingConfirmed() {
        let facts = TransactionFacts(
            txid: "bb", sent: 0, received: 87_400, fee: nil, confirmedAt: block,
            outputs: [output(87_400, ours, .external)]
        )
        let row = WalletTransaction(facts: facts, firstSeen: nil)

        XCTAssertEqual(row.type, .incoming)
        XCTAssertEqual(row.status, .completed)
        XCTAssertEqual(row.amount, 87_400)
        XCTAssertEqual(row.date, block, "A transaction first learned of in a block is dated by it")
        XCTAssertEqual(row.displayTitle, "Bitcoin received")
        XCTAssertFalse(row.isPendingIncoming)
        XCTAssertFalse(row.isUnsettled)
    }

    func testABlocksHeightIsKeptOnlyOnceConfirmed() {
        let confirmed = TransactionFacts(
            txid: "cc", sent: 0, received: 1_000, fee: nil, confirmedAt: block,
            outputs: [output(1_000, ours, .external)], confirmedHeight: 978_930
        )
        XCTAssertEqual(WalletTransaction(facts: confirmed, firstSeen: nil).confirmedHeight, 978_930)
        let pending = TransactionFacts(
            txid: "cc", sent: 0, received: 1_000, fee: nil, confirmedAt: nil,
            outputs: [output(1_000, ours, .external)], confirmedHeight: 978_930
        )
        XCTAssertNil(WalletTransaction(facts: pending, firstSeen: nil).confirmedHeight)
    }

    func testAPaymentSeenPendingKeepsItsFirstSeenDateOnceConfirmed() {
        let seen = block.addingTimeInterval(-900)
        let facts = TransactionFacts(
            txid: "bb", sent: 0, received: 1_000, fee: nil, confirmedAt: block,
            outputs: [output(1_000, ours, .external)]
        )
        XCTAssertEqual(WalletTransaction(facts: facts, firstSeen: seen).date, seen)
    }

    func testOutgoingPendingAndConfirmed() {
        // 100,000 spent: 30,000 to them, 69,580 back as change, 420 in fees.
        let pending = TransactionFacts(
            txid: "cc", sent: 100_000, received: 69_580, fee: 420, confirmedAt: nil,
            outputs: [output(30_000, theirs, .notOurs), output(69_580, change, .change)]
        )
        let row = WalletTransaction(facts: pending, firstSeen: block)

        XCTAssertEqual(row.type, .outgoing)
        XCTAssertFalse(row.isSelfTransfer)
        XCTAssertEqual(row.status, .pending)
        XCTAssertEqual(row.amount, 30_000, "The amount is what the recipient gets")
        XCTAssertEqual(row.fee, 420)
        XCTAssertEqual(row.address, theirs)
        XCTAssertEqual(row.displayTitle, "Bitcoin sent")
        XCTAssertFalse(row.isPendingIncoming)

        let confirmed = TransactionFacts(
            txid: "cc", sent: 100_000, received: 69_580, fee: 420, confirmedAt: block,
            outputs: pending.outputs
        )
        let settled = WalletTransaction(facts: confirmed, firstSeen: block)
        XCTAssertEqual(settled.status, .completed)
        XCTAssertEqual(settled.displayTitle, "Bitcoin sent")
        XCTAssertEqual(settled.displayStatusText, "Confirmed")
    }

    func testOutgoingWithAnUnknownFeeStillShowsWhatWasSent() {
        let facts = TransactionFacts(
            txid: "dd", sent: 100_000, received: 0, fee: nil, confirmedAt: block,
            outputs: [output(99_500, theirs, .notOurs)]
        )
        let row = WalletTransaction(facts: facts, firstSeen: nil)
        XCTAssertEqual(row.amount, 99_500)
        XCTAssertEqual(row.fee, 0)
    }

    func testEveryOutputOursIsSentToYourself() {
        // 100,000 spent: 40,000 to our own receive address, the rest back as change.
        let facts = TransactionFacts(
            txid: "ee", sent: 100_000, received: 99_718, fee: 282, confirmedAt: nil,
            outputs: [output(40_000, ours, .external), output(59_718, change, .change)]
        )
        let row = WalletTransaction(facts: facts, firstSeen: block)

        XCTAssertTrue(row.isSelfTransfer)
        XCTAssertEqual(row.type, .outgoing)
        XCTAssertEqual(row.amount, 40_000, "The amount is what reached the receive address")
        XCTAssertEqual(row.fee, 282)
        XCTAssertEqual(row.address, ours)
        XCTAssertEqual(row.displayTitle, "Sent to yourself")
        XCTAssertEqual(row.status, .pending)

        let confirmed = TransactionFacts(
            txid: "ee", sent: 100_000, received: 99_718, fee: 282, confirmedAt: block,
            outputs: facts.outputs
        )
        XCTAssertEqual(WalletTransaction(facts: confirmed, firstSeen: block).displayTitle, "Sent to yourself")
    }

    func testSweepToOurOwnAddressIsSentToYourselfForEverythingThatArrived() {
        // Max to one of our own addresses: one output, no change.
        let facts = TransactionFacts(
            txid: "ff", sent: 100_000, received: 99_859, fee: 141, confirmedAt: block,
            outputs: [output(99_859, ours, .external)]
        )
        let row = WalletTransaction(facts: facts, firstSeen: nil)
        XCTAssertTrue(row.isSelfTransfer)
        XCTAssertEqual(row.amount, 99_859)
    }

    func testRecentActivityIsTheNewestFew() {
        let rows = (0..<8).map { index in
            WalletTransaction(
                id: "tx\(index)", amount: 1, type: .incoming,
                date: block.addingTimeInterval(TimeInterval(index)), status: index == 7 ? .pending : .completed
            )
        }
        let recent = HomeActivity.recentTransactions(from: rows.shuffled(), limit: 5)
        XCTAssertEqual(recent.map(\.id), ["tx7", "tx6", "tx5", "tx4", "tx3"], "Pending payments are activity too")
    }

    func testPendingSpendSortsAboveConfirmedDepositWithFutureBlockTimestamp() {
        // Miner block timestamp 1 minute ahead of the device clock when the
        // user immediately spends that deposit into the vault.
        let deposit = WalletTransaction(
            id: "deposit", amount: 20_000, type: .incoming,
            date: block.addingTimeInterval(60), status: .completed,
            confirmedHeight: 978_930, confirmedAt: block.addingTimeInterval(60)
        )
        let vaultMove = WalletTransaction(
            id: "vault-move", amount: 19_876, type: .outgoing,
            date: block, status: .pending
        )

        let recent = HomeActivity.recentTransactions(from: [deposit, vaultMove], limit: 5)
        XCTAssertEqual(recent.map(\.id), ["vault-move", "deposit"])
    }

    func testLaterBlockSortsAboveEarlierBlockEvenWithEarlierDate() {
        // Once the spend confirms in the next block, its first-seen date is
        // still earlier than the previous block's skewed timestamp, yet its
        // higher block height keeps it above the earlier deposit.
        let deposit = WalletTransaction(
            id: "deposit", amount: 20_000, type: .incoming,
            date: block.addingTimeInterval(60), status: .completed,
            confirmedHeight: 978_930, confirmedAt: block.addingTimeInterval(60)
        )
        let vaultMove = WalletTransaction(
            id: "vault-move", amount: 19_876, type: .outgoing,
            date: block, status: .completed,
            confirmedHeight: 978_931, confirmedAt: block.addingTimeInterval(300)
        )

        let recent = HomeActivity.recentTransactions(from: [deposit, vaultMove], limit: 5)
        XCTAssertEqual(recent.map(\.id), ["vault-move", "deposit"])
    }

    func testSameBlockOrdersByDateDescending() {
        let earlier = WalletTransaction(
            id: "deposit", amount: 20_000, type: .incoming,
            date: block, status: .completed,
            confirmedHeight: 978_930, confirmedAt: block.addingTimeInterval(120)
        )
        let later = WalletTransaction(
            id: "spend", amount: 19_876, type: .outgoing,
            date: block.addingTimeInterval(30), status: .completed,
            confirmedHeight: 978_930, confirmedAt: block.addingTimeInterval(120)
        )

        let recent = HomeActivity.recentTransactions(from: [earlier, later], limit: 5)
        XCTAssertEqual(recent.map(\.id), ["spend", "deposit"])
    }
}
