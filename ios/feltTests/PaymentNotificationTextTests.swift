import XCTest
@testable import felt

final class PaymentNotificationTextTests: XCTestCase {
    private typealias Text = PaymentNotificationText

    func testSentSaysAmountAndAddress() {
        let waiting = Text.text(kind: .sent, stage: .onItsWay, amount: "₿48,200", address: "bc1qm4tz…r8xd2e")
        XCTAssertEqual(waiting.title, "Payment on its way")
        XCTAssertEqual(waiting.body, "₿48,200 to bc1qm4tz…r8xd2e is waiting for a block.")
        let done = Text.text(kind: .sent, stage: .done, amount: "₿48,200", address: "bc1qm4tz…r8xd2e")
        XCTAssertEqual(done.title, "Payment sent")
        XCTAssertEqual(done.body, "₿48,200 to bc1qm4tz…r8xd2e is in a block.")
    }

    func testReceived() {
        XCTAssertEqual(Text.text(kind: .received, stage: .onItsWay, amount: "₿120,000", address: nil).body,
                       "₿120,000 is on its way to you.")
        XCTAssertEqual(Text.text(kind: .received, stage: .done, amount: "₿120,000", address: nil).title,
                       "Payment received")
    }

    func testVaultMovesHaveTheirOwnWords() {
        XCTAssertEqual(Text.text(kind: .intoVault, stage: .onItsWay, amount: "₿5,000", address: nil).title,
                       "Moving into your vault")
        XCTAssertEqual(Text.text(kind: .intoVault, stage: .done, amount: "₿5,000", address: nil).title,
                       "Locked in your vault")
        XCTAssertEqual(Text.text(kind: .outOfVault, stage: .onItsWay, amount: "₿5,000", address: nil).title,
                       "Moving out of your vault")
        XCTAssertEqual(Text.text(kind: .outOfVault, stage: .done, amount: "₿5,000", address: nil).title,
                       "Back in your wallet")
    }

    func testHiddenBalancesNameNoAmount() {
        XCTAssertEqual(Text.text(kind: .sent, stage: .done, amount: nil, address: "bc1qm4tz…r8xd2e").body,
                       "Your payment to bc1qm4tz…r8xd2e is in a block.")
        XCTAssertNil(Text.visibleAddress("bc1qm4tz…r8xd2e", hideBalances: true))
        XCTAssertEqual(Text.visibleAddress("bc1qm4tz…r8xd2e", hideBalances: false), "bc1qm4tz…r8xd2e")
        XCTAssertEqual(Text.text(kind: .sent, stage: .done, amount: nil, address: nil).body,
                       "Your payment is in a block.")
        XCTAssertEqual(Text.text(kind: .received, stage: .onItsWay, amount: nil, address: nil).body,
                       "A payment is on its way to you.")
        XCTAssertEqual(Text.text(kind: .outOfVault, stage: .done, amount: nil, address: nil).body,
                       "Your bitcoin from the quantum vault is in your balance.")
    }

    func testInBlock() {
        XCTAssertFalse(Text.isInBlock(transaction(status: .pending)))
        XCTAssertTrue(Text.isInBlock(transaction(status: .completed)))
        XCTAssertTrue(Text.isInBlock(transaction(status: .pending, height: 900_000)))
    }

    func testArrivalsAreNewIncomingAndNotOurOwn() {
        let known = transaction(id: "known", status: .pending)
        let new = transaction(id: "new", status: .pending)
        let ownTransfer = transaction(id: "own", status: .pending, selfTransfer: true)
        let sent = transaction(id: "sent", type: .outgoing, status: .pending)
        let arrivals = Text.arrivals(previous: ["known": known], current: [known, new, ownTransfer, sent])
        XCTAssertEqual(arrivals.map(\.id), ["new"])
    }

    private func transaction(
        id: String = "tx",
        type: WalletTransaction.TransactionType = .incoming,
        status: WalletTransaction.TransactionStatus,
        height: UInt32? = nil,
        selfTransfer: Bool = false
    ) -> WalletTransaction {
        WalletTransaction(id: id, amount: 1_000, type: type, isSelfTransfer: selfTransfer,
                          date: Date(), status: status, confirmedHeight: height)
    }
}
