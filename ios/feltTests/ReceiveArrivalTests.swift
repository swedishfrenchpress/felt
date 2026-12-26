import XCTest
@testable import felt

/// Which payment takes the QR's place on the Receive tab.
@MainActor
final class ReceiveArrivalTests: XCTestCase {
    private let address = "tb1zme"
    private let opened = Date(timeIntervalSince1970: 1_797_360_000)

    private func payment(
        _ id: String, secondsAfterOpening: TimeInterval, status: WalletTransaction.TransactionStatus = .pending
    ) -> WalletTransaction {
        WalletTransaction(
            id: id, amount: 100_000, type: .incoming, date: opened.addingTimeInterval(secondsAfterOpening),
            status: status, address: address
        )
    }

    private func arriving(_ transactions: [WalletTransaction], known: Set<String>?) -> String? {
        ReceiveView.arrivingPayment(
            in: transactions, at: address,
            visit: known.map { ReceiveView.Visit(openedAt: opened, knownPayments: $0) }
        )?.id
    }

    /// SHRINCSnet's wallet keeps one address. A payment the wallet knew of
    /// when the tab opened never takes the code's place, however lately it
    /// came: not after Done, and not again when its block lands.
    func testOnAReusedAddressOnlyAPaymentThatArrivesDuringTheVisitIsNew() {
        let pending = payment("faucet", secondsAfterOpening: -5)
        XCTAssertEqual(arriving([pending], known: []), "faucet")
        XCTAssertNil(arriving([pending], known: ["faucet"]))

        let landed = payment("faucet", secondsAfterOpening: 60, status: .completed)
        XCTAssertNil(arriving([landed], known: ["faucet"]))

        // A second payment is still new, and a history that loads late is not.
        let second = payment("second", secondsAfterOpening: 10)
        let old = payment("old", secondsAfterOpening: -3_600)
        XCTAssertEqual(arriving([landed, old, second], known: ["faucet"]), "second")
        XCTAssertNil(arriving([old], known: []))
    }

    /// Every other wallet moves on to a fresh address once one is paid.
    func testOnAFreshAddressAnyPaymentIsNew() {
        XCTAssertEqual(arriving([payment("old", secondsAfterOpening: -3_600)], known: nil), "old")
        XCTAssertNil(ReceiveView.arrivingPayment(
            in: [payment("old", secondsAfterOpening: 0)], at: "tb1zother", visit: nil
        ))
    }
}
