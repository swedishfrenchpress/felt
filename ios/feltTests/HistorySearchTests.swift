import XCTest
@testable import felt

/// History search: by title, by amount, and by any part of the address or
/// transaction ID.
final class HistorySearchTests: XCTestCase {
    private let address = "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"
    private let txid = "4a5e1e4baab89f3a32518a88c31bc87f618f76673e2cc77ab2127b7afdeda33b"

    private func makeTransaction(
        amount: UInt64 = 21_000,
        type: WalletTransaction.TransactionType = .incoming,
        status: WalletTransaction.TransactionStatus = .completed,
        isSelfTransfer: Bool = false
    ) -> WalletTransaction {
        WalletTransaction(
            id: txid,
            amount: amount,
            type: type,
            isSelfTransfer: isSelfTransfer,
            date: Date(timeIntervalSince1970: 1_700_000_000),
            status: status,
            address: address
        )
    }

    func testEmptyQueryMatchesEverything() {
        XCTAssertTrue(HistorySearch.matches(query: "", transaction: makeTransaction()))
        XCTAssertTrue(HistorySearch.matches(query: "   ", transaction: makeTransaction()))
    }

    func testMatchesTheTitleWithoutRegardToCase() {
        XCTAssertTrue(HistorySearch.matches(query: "received", transaction: makeTransaction()))
        XCTAssertTrue(HistorySearch.matches(query: "BITCOIN", transaction: makeTransaction()))
        XCTAssertTrue(HistorySearch.matches(query: "sent", transaction: makeTransaction(type: .outgoing)))
        XCTAssertFalse(HistorySearch.matches(query: "sent", transaction: makeTransaction()))
        XCTAssertTrue(HistorySearch.matches(
            query: "receiving",
            transaction: makeTransaction(status: .pending)
        ))
        XCTAssertTrue(HistorySearch.matches(
            query: "yourself",
            transaction: makeTransaction(type: .outgoing, isSelfTransfer: true)
        ))
    }

    func testMatchesTheAmountAsDigits() {
        let transaction = makeTransaction(amount: 21_000)
        XCTAssertTrue(HistorySearch.matches(query: "21000", transaction: transaction))
        XCTAssertTrue(HistorySearch.matches(query: "210", transaction: transaction))
        XCTAssertFalse(HistorySearch.matches(query: "999", transaction: makeTransaction(amount: 5)))
    }

    func testMatchesAnyPartOfTheAddressOrTransactionID() {
        let transaction = makeTransaction()
        XCTAssertTrue(HistorySearch.matches(query: "bc1qcr8t", transaction: transaction))
        XCTAssertTrue(HistorySearch.matches(query: "Z306FYU", transaction: transaction))
        XCTAssertTrue(HistorySearch.matches(query: "4a5e1e4b", transaction: transaction))
        XCTAssertTrue(HistorySearch.matches(query: "deda33b", transaction: transaction))
        XCTAssertFalse(HistorySearch.matches(query: "lnbc", transaction: transaction))
    }

    /// A pasted address is repeated cut in the middle, never wrapped with
    /// hyphens it does not have.
    func testTheEmptyStateRepeatsAPastedAddressCutInTheMiddle() {
        XCTAssertEqual(
            HistorySearch.echo("bc1p5cyxnuxmeuwuvkwfem96lqzszd02n6xdcjrs20cac6yqjjwudpxqkedrcr"),
            "bc1p5cyx…kedrcr"
        )
        XCTAssertEqual(HistorySearch.echo("coffee"), "coffee")
        XCTAssertEqual(HistorySearch.echo("coffee with a friend"), "coffee with a friend")
    }
}
