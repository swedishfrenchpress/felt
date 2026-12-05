import XCTest
@testable import felt

/// Tapping the home balance steps through bitcoin, fiat, hidden.
final class HomeBalanceCycleTests: XCTestCase {
    func testCycleWithAFiatLine() {
        var step = HomeBalanceCycle.current(isHidden: false, effectivePrimary: .sats)
        XCTAssertEqual(step, .bitcoin)
        step = HomeBalanceCycle.next(after: step, hasFiat: true)
        XCTAssertEqual(step, .fiat)
        step = HomeBalanceCycle.next(after: step, hasFiat: true)
        XCTAssertEqual(step, .hidden)
        step = HomeBalanceCycle.next(after: step, hasFiat: true)
        XCTAssertEqual(step, .bitcoin)
    }

    func testCycleSkipsFiatWhenThereIsNoPrice() {
        XCTAssertEqual(HomeBalanceCycle.next(after: .bitcoin, hasFiat: false), .hidden)
        XCTAssertEqual(HomeBalanceCycle.next(after: .hidden, hasFiat: false), .bitcoin)
    }

    func testHiddenWinsOverThePrimary() {
        XCTAssertEqual(HomeBalanceCycle.current(isHidden: true, effectivePrimary: .fiat), .hidden)
        XCTAssertEqual(HomeBalanceCycle.current(isHidden: false, effectivePrimary: .fiat), .fiat)
    }

    func testHidingKeepsThePrimaryAndShowingLandsOnBitcoin() {
        let hidden = HomeBalanceCycle.settings(for: .hidden, keeping: .fiat)
        XCTAssertEqual(hidden.primary, .fiat)
        XCTAssertTrue(hidden.hidden)
        let shown = HomeBalanceCycle.settings(for: .bitcoin, keeping: .fiat)
        XCTAssertEqual(shown.primary, .sats)
        XCTAssertFalse(shown.hidden)
    }

    func testActionPhrases() {
        XCTAssertEqual(HomeBalanceCycle.actionPhrase(for: .hidden, fiatText: nil), "hide balance")
        XCTAssertEqual(HomeBalanceCycle.actionPhrase(for: .fiat, fiatText: "$131.25"), "make $131.25 primary")
        XCTAssertEqual(HomeBalanceCycle.actionPhrase(for: .bitcoin, fiatText: nil), "show balance in bitcoin")
    }
}
