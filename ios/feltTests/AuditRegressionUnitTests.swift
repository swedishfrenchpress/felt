import Foundation
import XCTest
@testable import felt

final class AuditRegressionUnitTests: XCTestCase {
    func testTransactionRowFormatRelativeDatesMatchesSingleAndDualPassOutputs() {
        let now = Date(timeIntervalSince1970: 1_796_600_000)
        let samples: [Date] = [
            now,
            now.addingTimeInterval(-30),
            now.addingTimeInterval(-15 * 60),
            now.addingTimeInterval(-4 * 3600),
            now.addingTimeInterval(-26 * 3600),
            now.addingTimeInterval(-10 * 86_400),
            now.addingTimeInterval(-400 * 86_400),
            now.addingTimeInterval(5_400), // block timestamp ahead of clock
        ]

        for date in samples {
            let pair = TransactionRowView.formatRelativeDates(date, now: now)
            XCTAssertEqual(pair.full, TransactionRowView.formatRelativeDate(date, now: now))
            XCTAssertEqual(pair.short, TransactionRowView.formatShortRelativeDate(date, now: now))
            XCTAssertFalse(pair.full.isEmpty)
            XCTAssertFalse(pair.short.isEmpty)
        }

        let fifteenMinAgo = TransactionRowView.formatRelativeDates(now.addingTimeInterval(-15 * 60), now: now)
        XCTAssertEqual(fifteenMinAgo.full, "15 min ago")
        XCTAssertEqual(fifteenMinAgo.short, "15m")

        let yesterday = Calendar.current.date(byAdding: .day, value: -1, to: now)!
        let yPair = TransactionRowView.formatRelativeDates(yesterday, now: now)
        XCTAssertTrue(yPair.full.hasPrefix("Yesterday "))
        XCTAssertEqual(yPair.short, "Yesterday")
    }

    func testHistorySearchWhitespaceOnlyQueryMatchesAllTransactions() {
        let tx = WalletTransaction(
            id: "4a5e1e4baab89f3a32518a88c31bc87f618f76673e2cc77ab2127b7afdeda33b",
            amount: 50_000,
            type: .incoming,
            date: Date(),
            status: .completed,
            address: "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"
        )
        XCTAssertTrue(HistorySearch.matches(query: "   \n\t  ", transaction: tx))
        XCTAssertEqual(HistorySearch.echo("   "), "")
    }
}
