import XCTest
import VaultKit
@testable import felt

/// Level 80 vault defaults, search board (Two-Tier), and Espresso-checked copy.
final class VaultLevelTests: XCTestCase {
    func testBeforeFirstUseCopyMatchesLevel80AndEspressoDocs() {
        let facts = VaultFact.beforeFirstUse
        XCTAssertEqual(facts.count, 3)
        XCTAssertTrue(facts[0].detail.contains("network fee"))
        XCTAssertTrue(facts[1].title.contains("minutes"))
        XCTAssertTrue(facts[1].detail.contains("pause and resume"))
        XCTAssertTrue(facts[2].title.contains("Level 80"))
        XCTAssertTrue(facts[2].detail.contains("Espresso's default"))
        XCTAssertTrue(facts[2].detail.contains("per try"))
        XCTAssertTrue(facts[2].detail.contains("unaudited"))
        XCTAssertFalse(facts[2].detail.lowercased().contains("recommended for real value"))
    }

    func testOpeningFactsReflectPause() {
        let status = VaultStatus(
            stage: .opening(tries: 500_000_000), amount: 50_000, fee: 2_122,
            address: "bc1qtest80", level: .level80,
            expectedTries: VaultLevel.level80.expectedTries, forgeryBits: VaultLevel.level80.forgeryBits
        )
        let facts = VaultExplainer.facts(for: status, useBitcoinSymbol: false)
        XCTAssertTrue(facts.last?.detail.contains("Pause is safe") == true)
    }

    func testSearchFactsExplainBoardsCoresAndPauseSafety() {
        let expected = VaultExplainer.triesText(VaultLevel.level80.expectedTries)
        let plural = VaultExplainer.searchFacts(expectedTries: VaultLevel.level80.expectedTries, coreCount: 6)
        XCTAssertEqual(plural.count, 4)
        XCTAssertTrue(plural[0].detail.contains("79 secrets"))
        XCTAssertTrue(plural[1].title.contains("256-square ledger"))
        XCTAssertTrue(plural[1].detail.contains("\(expected) tries"))
        XCTAssertEqual(plural[2].title, "6 cores working together")
        XCTAssertTrue(plural[2].detail.contains("in parallel"))
        XCTAssertTrue(plural[3].detail.contains("Pause is safe"))
        for fact in plural {
            XCTAssertFalse(fact.title.contains("·") || fact.title.contains("•"))
            XCTAssertFalse(fact.detail.contains("·") || fact.detail.contains("•"))
        }

        let singular = VaultExplainer.searchFacts(expectedTries: VaultLevel.level80.expectedTries, coreCount: 1)
        XCTAssertEqual(singular[2].title, "1 core working")
    }

    func testElapsedFormatsSecondsAndMinutesCleanly() {
        XCTAssertEqual(VaultSearchView.elapsed(0.41), "0.41 s")
        XCTAssertEqual(VaultSearchView.elapsed(24), "24 s")
        XCTAssertEqual(VaultSearchView.elapsed(60), "1:00")
        XCTAssertEqual(VaultSearchView.elapsed(102), "1:42")
        XCTAssertEqual(VaultSearchView.elapsed(60, long: true), "1 minute")
        XCTAssertEqual(VaultSearchView.elapsed(120, long: true), "2 minutes")
        XCTAssertEqual(VaultSearchView.elapsed(102, long: true), "1m 42s")
    }

    func testSearchBoardAccumulatesResumedTriesAndPriorElapsed() {
        var board = VaultSearchBoard.starting(
            level: .level80, resumedFrom: 1_200_000_000, priorElapsed: 35, threads: 6
        )
        board.tries = 450_000_000
        board.elapsed = 12
        XCTAssertEqual(board.totalTries, 1_650_000_000)
        XCTAssertEqual(board.totalElapsed, 47, accuracy: 0.001)
    }

    @MainActor
    func testVaultManagerUsesLevel80() {
        XCTAssertEqual(VaultManager.level, .level80)
    }

    @MainActor
    func testActiveVaultSatsCountsUnsettledVaultAndExcludesMovedOut() {
        let manager = VaultManager.shared
        func status(_ stage: VaultStatus.Stage, amount: UInt64 = 20_000, fee: UInt64 = 2_120) -> VaultStatus {
            VaultStatus(
                stage: stage, amount: amount, fee: fee, address: "bc1qtest",
                level: .level80,
                expectedTries: VaultLevel.level80.expectedTries,
                forgeryBits: VaultLevel.level80.forgeryBits
            )
        }
        XCTAssertEqual(manager.activeVaultSats(nil), 0)
        XCTAssertEqual(manager.activeVaultSats(status(.movingIn)), 20_000)
        XCTAssertEqual(manager.activeVaultSats(status(.protected)), 20_000)
        XCTAssertEqual(manager.activeVaultSats(status(.movingOut)), 17_880)
        XCTAssertEqual(manager.activeVaultSats(status(.movedOut)), 0)
    }
}
