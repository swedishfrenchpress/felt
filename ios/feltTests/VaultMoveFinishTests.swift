import XCTest
@testable import felt

/// The vault's finish: a move is complete only once it is in a block, and
/// neither direction pauses on the in-progress block card before showing it.
final class VaultMoveFinishTests: XCTestCase {
    func testAMoveInSaysMovingInUntilItLocks() {
        XCTAssertEqual(VaultMoveFinishWords.title(for: .movingIn), "Moving in")
        XCTAssertEqual(VaultMoveFinishWords.title(for: .protected), "Move complete")
    }

    func testAMoveOutSaysMovingOutUntilItIsBackInTheWallet() {
        XCTAssertEqual(VaultMoveFinishWords.title(for: .movingOut), "Moving out")
        XCTAssertEqual(VaultMoveFinishWords.title(for: .movedOut), "Move complete")
    }

    func testAMoveOutShowsFinishAsSoonAsSearchDismisses() {
        XCTAssertFalse(VaultFinishRules.reached(stage: .movingOut, showsSearch: true, heldMoveIn: false))
        XCTAssertTrue(VaultFinishRules.reached(stage: .movingOut, showsSearch: false, heldMoveIn: false))
        XCTAssertTrue(VaultFinishRules.reached(stage: .movedOut, showsSearch: false, heldMoveIn: false))
        XCTAssertFalse(VaultFinishRules.reached(stage: .sending, showsSearch: false, heldMoveIn: false))
        XCTAssertFalse(VaultFinishRules.reached(stage: .opening(tries: 5), showsSearch: false, heldMoveIn: false))
    }

    func testAMoveInShowsFinishImmediatelyAndHoldsItWhileWatched() {
        XCTAssertTrue(VaultFinishRules.reached(stage: .movingIn, showsSearch: false, heldMoveIn: false))
        XCTAssertTrue(VaultFinishRules.reached(stage: .protected, showsSearch: false, heldMoveIn: true))
        XCTAssertFalse(VaultFinishRules.reached(stage: .protected, showsSearch: false, heldMoveIn: false))
    }

    func testSearchWaitsForBothFoundHoldAndBroadcastBeforeDismissing() {
        XCTAssertFalse(VaultFinishRules.dismissesSearch(showsSearch: true, foundHoldDone: false, stage: .movingOut))
        XCTAssertFalse(VaultFinishRules.dismissesSearch(showsSearch: true, foundHoldDone: true, stage: .sending))
        XCTAssertTrue(VaultFinishRules.dismissesSearch(showsSearch: true, foundHoldDone: true, stage: .movingOut))
        XCTAssertTrue(VaultFinishRules.dismissesSearch(showsSearch: true, foundHoldDone: true, stage: .movedOut))
        // Broadcast failure returns to protected so the error notice can be shown.
        XCTAssertTrue(VaultFinishRules.dismissesSearch(showsSearch: true, foundHoldDone: true, stage: .protected))
        XCTAssertFalse(VaultFinishRules.dismissesSearch(showsSearch: false, foundHoldDone: true, stage: .movingOut))
    }

    func testVaultHidesBehindSearchOnceFound() {
        XCTAssertFalse(VaultFinishRules.hidesVaultBehindSearch(showsSearch: true, searchFound: false))
        XCTAssertTrue(VaultFinishRules.hidesVaultBehindSearch(showsSearch: true, searchFound: true))
        XCTAssertFalse(VaultFinishRules.hidesVaultBehindSearch(showsSearch: false, searchFound: true))
    }
}
