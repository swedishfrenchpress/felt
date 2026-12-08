import XCTest
import VaultKit
@testable import felt

/// Level selection (Pair), Level 80 search board (Two-Tier), and Espresso-checked copy.
final class VaultLevelTests: XCTestCase {
    func testBeforeFirstUseCopyMatchesLevelAndEspressoDocs() {
        let l72 = VaultFact.beforeFirstUse(level: .level72)
        XCTAssertEqual(l72.count, 3)
        XCTAssertTrue(l72[0].detail.contains("Same at every level"))
        XCTAssertTrue(l72[1].title.contains("seconds"))
        XCTAssertTrue(l72[2].detail.contains("lighter than Espresso's default"))
        XCTAssertTrue(l72[2].detail.contains("per try"))
        XCTAssertTrue(l72[2].detail.contains("waits for a block"))

        let l80 = VaultFact.beforeFirstUse(level: .level80)
        XCTAssertEqual(l80.count, 3)
        XCTAssertTrue(l80[0].detail.contains("Same at every level"))
        XCTAssertTrue(l80[1].title.contains("minutes"))
        XCTAssertTrue(l80[1].detail.contains("pause and resume"))
        XCTAssertTrue(l80[2].detail.contains("Espresso's default"))
        XCTAssertTrue(l80[2].detail.contains("per try"))
        XCTAssertTrue(l80[2].detail.contains("unaudited"))
        XCTAssertFalse(l80[2].detail.lowercased().contains("recommended for real value"))
    }

    func testOpeningFactsReflectPauseAtLevel80() {
        let status72 = VaultStatus(
            stage: .opening(tries: 1_000_000), amount: 50_000, fee: 2_122,
            address: "bc1qtest72", level: .level72,
            expectedTries: VaultLevel.level72.expectedTries, forgeryBits: VaultLevel.level72.forgeryBits
        )
        let facts72 = VaultExplainer.facts(for: status72, useBitcoinSymbol: false)
        XCTAssertTrue(facts72.last?.detail.contains("Cancel is safe") == true)

        let status80 = VaultStatus(
            stage: .opening(tries: 500_000_000), amount: 50_000, fee: 2_122,
            address: "bc1qtest80", level: .level80,
            expectedTries: VaultLevel.level80.expectedTries, forgeryBits: VaultLevel.level80.forgeryBits
        )
        let facts80 = VaultExplainer.facts(for: status80, useBitcoinSymbol: false)
        XCTAssertTrue(facts80.last?.detail.contains("Pause is safe") == true)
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
    func testSameEntropyProducesDistinctAddressesAtLevel72AndLevel80() throws {
        let mnemonic = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
        let entropy = VaultManager.entropy(mnemonic: mnemonic, network: .bitcoin, index: 0)
        let v72 = try Vault(entropy: entropy, level: .level72, network: .bitcoin)
        let v80 = try Vault(entropy: entropy, level: .level80, network: .bitcoin)
        XCTAssertNotEqual(v72.address, v80.address)
        XCTAssertNotEqual(v72.scriptPubKey, v80.scriptPubKey)
        // Exact 256× ratio between Level 72 and Level 80 average tries.
        XCTAssertEqual(VaultLevel.level80.expectedTries / VaultLevel.level72.expectedTries, 256.0, accuracy: 0.01)
    }

    @MainActor
    func testActiveVaultSatsCountsUnsettledVaultAndExcludesMovedOut() {
        let manager = VaultManager.shared
        func status(_ stage: VaultStatus.Stage, amount: UInt64 = 20_000, fee: UInt64 = 2_120) -> VaultStatus {
            VaultStatus(
                stage: stage, amount: amount, fee: fee, address: "bc1qtest",
                level: .level72,
                expectedTries: VaultLevel.level72.expectedTries,
                forgeryBits: VaultLevel.level72.forgeryBits
            )
        }
        XCTAssertEqual(manager.activeVaultSats(nil), 0)
        XCTAssertEqual(manager.activeVaultSats(status(.movingIn)), 20_000)
        XCTAssertEqual(manager.activeVaultSats(status(.protected)), 20_000)
        XCTAssertEqual(manager.activeVaultSats(status(.movingOut)), 17_880)
        XCTAssertEqual(manager.activeVaultSats(status(.movedOut)), 0)
    }
}
