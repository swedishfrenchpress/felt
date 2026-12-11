import XCTest
@testable import felt

/// The vault's finish: a move is complete only once it is in a block, and a
/// move in's finish never waits on a moment that already played on Send.
final class VaultMoveFinishTests: XCTestCase {
    func testAMoveInSaysMovingInUntilItLocks() {
        XCTAssertEqual(VaultMoveFinishWords.title(for: .movingIn), "Moving in")
        XCTAssertEqual(VaultMoveFinishWords.title(for: .protected), "Move complete")
    }

    func testAMoveOutSaysMovingOutUntilItIsBackInTheWallet() {
        XCTAssertEqual(VaultMoveFinishWords.title(for: .movingOut), "Moving out")
        XCTAssertEqual(VaultMoveFinishWords.title(for: .movedOut), "Move complete")
    }

    func testOnlyAMoveOutWaitsForItsMomentBeforeTheFinish() {
        XCTAssertTrue(VaultFinishTiming.waitsForTheMoment(.movingOut))
        XCTAssertTrue(VaultFinishTiming.waitsForTheMoment(.movedOut))
        XCTAssertFalse(VaultFinishTiming.waitsForTheMoment(.movingIn))
        XCTAssertFalse(VaultFinishTiming.waitsForTheMoment(.protected))
    }
}
