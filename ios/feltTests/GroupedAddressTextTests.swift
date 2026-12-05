import XCTest
@testable import felt

/// How the Receive tab cuts an address into groups and lines.
final class GroupedAddressTextTests: XCTestCase {
    private let address = "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"

    func testAnAddressIsCutIntoGroupsOfFourWithTheRestLast() {
        let groups = GroupedAddressText.groups(of: address)
        XCTAssertEqual(groups.count, 11)
        XCTAssertEqual(groups.first?.text, "bc1q")
        XCTAssertEqual(groups.last?.text, "yu")
        XCTAssertEqual(groups.map(\.text).joined(), address, "Nothing is dropped or changed")
    }

    func testGroupsAlternateStartingWithTheEmphasizedOne() {
        let groups = GroupedAddressText.groups(of: address)
        XCTAssertEqual(groups.map(\.isEmphasized), [true, false, true, false, true, false, true, false, true, false, true])
    }

    func testANativeSegWitAddressTakesTwoLinesOfSixAndFive() {
        let rows = GroupedAddressText.rows(of: address, groupsPerLine: 6)
        XCTAssertEqual(rows.map(\.count), [6, 5])
        XCTAssertEqual(rows.flatMap { $0 }.map(\.text).joined(), address)
    }

    func testNarrowerLinesHoldFewerGroups() {
        XCTAssertEqual(GroupedAddressText.rows(of: address, groupsPerLine: 4).map(\.count), [4, 4, 3])
        XCTAssertEqual(GroupedAddressText.rows(of: address, groupsPerLine: 2).map(\.count), [2, 2, 2, 2, 2, 1])
    }

    func testAnEmptyAddressHasNoGroups() {
        XCTAssertTrue(GroupedAddressText.groups(of: "").isEmpty)
        XCTAssertTrue(GroupedAddressText.rows(of: "", groupsPerLine: 6).isEmpty)
    }
}
