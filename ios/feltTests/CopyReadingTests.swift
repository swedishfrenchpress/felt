import XCTest
@testable import felt

/// The copy reading's timing: one pass through the Receive tab's code and
/// address, shared by the drawing and the ticks.
final class CopyReadingTests: XCTestCase {
    private typealias Reading = CashuMotion.CopyReading
    private let groups = GroupedAddressText.groups(of: "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu").count

    func testEachCellStaysUnderTheInterfaceBudget() {
        XCTAssertLessThan(Reading.cellLength, 0.3, "One group's rise and settle is interface motion: under 300 ms")
    }

    func testGroupsStartThirtyMillisecondsApart() {
        XCTAssertEqual(Reading.stride, 0.03, accuracy: 0.0001)
    }

    func testANativeSegWitAddressIsReadInUnderSixTenthsOfASecond() {
        XCTAssertEqual(groups, 11)
        XCTAssertEqual(Reading.duration(groups: groups), 0.58, accuracy: 0.0001)
    }

    func testACellIsAtRestBeforeAndAfterItsTurn() {
        XCTAssertEqual(Reading.lift(-0.1), 0)
        XCTAssertEqual(Reading.lift(0), 0)
        XCTAssertEqual(Reading.lift(1), 0)
        XCTAssertEqual(Reading.lift(1.2), 0)
    }

    func testACellPeaksAtTheEndOfItsRise() {
        XCTAssertEqual(Reading.lift(Reading.rise), 1, accuracy: 0.0001)
    }

    func testTheRiseStartsFast() {
        // A strong ease-out: a tenth of the way into the rise, the cell is
        // already well on its way, so it moves as its tick lands.
        XCTAssertGreaterThan(Reading.lift(Reading.rise * 0.1), 0.3)
    }

    func testTheSettleIsGentlerThanTheRise() {
        let halfwayUp = Reading.lift(Reading.rise * 0.5)
        let halfwayDown = Reading.lift(Reading.rise + (1 - Reading.rise) * 0.5)
        XCTAssertGreaterThan(halfwayUp, halfwayDown)
    }

    func testThereIsOneTickPerGroupAsEachGroupStarts() {
        let ticks = Reading.tickTimes(groups: groups)
        XCTAssertEqual(ticks.count, groups)
        XCTAssertEqual(ticks.first, 0)
        for (index, tick) in ticks.enumerated() {
            XCTAssertEqual(tick, Double(index) * Reading.stride, accuracy: 0.0001)
            XCTAssertEqual(Reading.groupLift(at: tick, group: index), 0, "A group is still at rest the instant its tick plays")
            XCTAssertGreaterThan(Reading.groupLift(at: tick + 0.01, group: index), 0, "and moving straight after")
        }
    }

    func testTheCodeIsReadTopToBottomAlongsideTheAddress() {
        let rows = 33
        let lastGroupStart = Reading.stride * Double(groups - 1)
        // The top row starts with the first group, the bottom row with the last.
        XCTAssertGreaterThan(Reading.rowLift(at: 0.01, row: 0, rows: rows, groups: groups), 0)
        XCTAssertEqual(Reading.rowLift(at: 0.01, row: rows - 1, rows: rows, groups: groups), 0)
        XCTAssertGreaterThan(Reading.rowLift(at: lastGroupStart + 0.01, row: rows - 1, rows: rows, groups: groups), 0)
    }

    func testEverythingIsAtRestOnceTheReadingEnds() {
        let end = Reading.duration(groups: groups)
        for group in 0..<groups {
            XCTAssertEqual(Reading.groupLift(at: end, group: group), 0, accuracy: 0.0001)
        }
        for row in 0..<33 {
            XCTAssertEqual(Reading.rowLift(at: end, row: row, rows: 33, groups: groups), 0, accuracy: 0.0001)
        }
    }
}
