import XCTest
import VaultKit
@testable import felt

/// Payments into and out of the wallet's vault read as vault moves: titled as
/// such, found by search, each half pointing at the other, and kept as the
/// wallet learns more about a trip.
final class VaultMoveTests: XCTestCase {
    private let trip = VaultTrip(fundingID: "fund", spendID: "spend", held: 10_000, level: .level72)

    private func payment(
        id: String,
        type: WalletTransaction.TransactionType,
        status: WalletTransaction.TransactionStatus = .completed,
        amount: UInt64 = 7_878
    ) -> WalletTransaction {
        WalletTransaction(
            id: id, amount: amount, type: type,
            date: Date(timeIntervalSince1970: 1_796_600_000),
            status: status, address: "bcrt1qwnexampleaddresshrjp49"
        )
    }

    func testEachTripIndexesBothHalvesAndEachPointsAtTheOther() {
        let moves = VaultMove.index([trip])
        XCTAssertEqual(moves["fund"], .into(trip))
        XCTAssertEqual(moves["spend"], .outOf(trip))
        XCTAssertEqual(moves["fund"]?.otherID, "spend")
        XCTAssertEqual(moves["spend"]?.otherID, "fund")
        XCTAssertEqual(moves["fund"]?.isInto, true)
        XCTAssertEqual(moves["spend"]?.isInto, false)
    }

    func testATripWithoutItsSpendIndexesOnlyThePaymentIn() {
        let waiting = VaultTrip(fundingID: "fund", spendID: nil, held: 10_000, level: .level80)
        let moves = VaultMove.index([waiting])
        XCTAssertEqual(moves.count, 1)
        XCTAssertNil(moves["fund"]?.otherID)
    }

    func testNotingAddsATripThenLearnsItsSpend() throws {
        let first = VaultTrip(fundingID: "fund", spendID: nil, held: 10_000, level: .level72)
        let added = try XCTUnwrap(VaultMove.noting(first, in: []))
        XCTAssertEqual(added, [first])

        let learned = try XCTUnwrap(VaultMove.noting(trip, in: added))
        XCTAssertEqual(learned, [trip])
    }

    func testNotingWhatIsAlreadyKeptChangesNothing() {
        XCTAssertNil(VaultMove.noting(trip, in: [trip]))
    }

    func testALaterLookWithoutTheSpendNeverForgetsIt() {
        let withoutSpend = VaultTrip(fundingID: "fund", spendID: nil, held: 10_000, level: .level72)
        XCTAssertNil(VaultMove.noting(withoutSpend, in: [trip]))
    }

    func testTitlesNameTheVaultAndNeverSayReceivedOrSent() {
        let moveIn = payment(id: "fund", type: .outgoing, amount: 10_000)
        let moveOut = payment(id: "spend", type: .incoming)
        XCTAssertEqual(moveIn.displayTitle(vaultMove: .into(trip)), "Moved into vault")
        XCTAssertEqual(moveOut.displayTitle(vaultMove: .outOf(trip)), "Moved out of vault")

        let movingIn = payment(id: "fund", type: .outgoing, status: .pending)
        let movingOut = payment(id: "spend", type: .incoming, status: .pending)
        XCTAssertEqual(movingIn.displayTitle(vaultMove: .into(trip)), "Moving into vault")
        XCTAssertEqual(movingOut.displayTitle(vaultMove: .outOf(trip)), "Moving out of vault")

        XCTAssertEqual(moveOut.displayTitle(vaultMove: nil), "Bitcoin received")
    }

    func testSearchFindsAVaultMoveByTheVaultsNameButNotAsReceived() {
        let moveOut = payment(id: "spend", type: .incoming)
        let move = VaultMove.outOf(trip)
        XCTAssertTrue(HistorySearch.matches(query: "vault", transaction: moveOut, vaultMove: move))
        XCTAssertTrue(HistorySearch.matches(query: "Quantum", transaction: moveOut, vaultMove: move))
        XCTAssertTrue(HistorySearch.matches(query: "moved", transaction: moveOut, vaultMove: move))
        XCTAssertFalse(HistorySearch.matches(query: "received", transaction: moveOut, vaultMove: move))
        XCTAssertFalse(HistorySearch.matches(query: "quantum", transaction: moveOut))
    }

    func testTimesReadInsideASentence() {
        let now = Date(timeIntervalSince1970: 1_796_600_000)
        XCTAssertEqual(TransactionDetailView.phrase(now.addingTimeInterval(-10), now: now), "just now")
        XCTAssertEqual(TransactionDetailView.phrase(now.addingTimeInterval(-7 * 60), now: now), "7 min ago")
        let lateYesterday = Calendar.current.startOfDay(for: now).addingTimeInterval(-3600)
        let yesterday = TransactionDetailView.phrase(lateYesterday, now: now)
        XCTAssertTrue(yesterday.hasPrefix("yesterday "), yesterday)
    }
}
