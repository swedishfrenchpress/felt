import XCTest
@testable import felt

/// The Wallet tab's vault row, including how it follows private balance mode.
final class VaultRowTests: XCTestCase {
    private func status(_ stage: VaultStatus.Stage, amount: UInt64 = 50_000) -> VaultStatus {
        VaultStatus(
            stage: stage,
            amount: amount,
            fee: 1_500,
            address: "bc1qtestvaultaddress"
        )
    }

    private let activeStages: [VaultStatus.Stage] = [
        .movingIn,
        .protected,
        .opening(tries: 7),
        .sending,
        .movingOut,
    ]

    func testStatusLineNamesEveryStage() {
        XCTAssertEqual(VaultRow.statusLine(nil), "Empty")
        XCTAssertEqual(VaultRow.statusLine(status(.movedOut)), "Empty")
        XCTAssertEqual(VaultRow.statusLine(status(.movingIn)), "Moving in")
        XCTAssertEqual(VaultRow.statusLine(status(.protected)), "Protected")
        XCTAssertEqual(VaultRow.statusLine(status(.opening(tries: 7))), "Opening")
        XCTAssertEqual(VaultRow.statusLine(status(.sending)), "Opening")
        XCTAssertEqual(VaultRow.statusLine(status(.movingOut)), "Moving out")
    }

    func testAmountDisplayMasksEveryActiveStageInPrivateMode() {
        for stage in activeStages {
            let current = status(stage, amount: 50_000)
            for useSymbol in [false, true] {
                XCTAssertEqual(
                    VaultRow.amountDisplay(for: current, hideBalances: false, useBitcoinSymbol: useSymbol),
                    .shown(AmountFormatter.sats(50_000, useBitcoinSymbol: useSymbol))
                )
                XCTAssertEqual(
                    VaultRow.amountDisplay(for: current, hideBalances: true, useBitcoinSymbol: useSymbol),
                    .hidden
                )
            }
        }
    }

    func testAmountDisplayIsNilWhileTheVaultHoldsNothing() {
        for candidate: VaultStatus? in [nil, status(.movedOut, amount: 50_000)] {
            for hideBalances in [false, true] {
                for useSymbol in [false, true] {
                    XCTAssertNil(
                        VaultRow.amountDisplay(
                            for: candidate,
                            hideBalances: hideBalances,
                            useBitcoinSymbol: useSymbol
                        )
                    )
                }
            }
        }
    }

    func testTheRowSpeaksWhatTheVaultHolds() {
        let protected = status(.protected, amount: 50_000)
        XCTAssertEqual(
            VaultRow.accessibilityLabel(for: protected, hideBalances: false, useBitcoinSymbol: false),
            "Quantum vault, Protected, \(AmountFormatter.sats(50_000, useBitcoinSymbol: false))"
        )
        XCTAssertEqual(
            VaultRow.accessibilityLabel(for: protected, hideBalances: false, useBitcoinSymbol: true),
            "Quantum vault, Protected, \(AmountFormatter.sats(50_000, useBitcoinSymbol: true))"
        )
    }

    func testPrivateModeNeverSpeaksTheAmount() {
        for stage in activeStages {
            let current = status(stage, amount: 50_000)
            let expected = "Quantum vault, \(VaultRow.statusLine(current)), \(AmountFormatter.hiddenRowAmountAccessibility)"
            for useSymbol in [false, true] {
                let label = VaultRow.accessibilityLabel(
                    for: current,
                    hideBalances: true,
                    useBitcoinSymbol: useSymbol
                )
                XCTAssertEqual(label, expected)
                XCTAssertNil(label.rangeOfCharacter(from: .decimalDigits), "Private label leaked digits: \(label)")
            }
        }
    }

    func testAnEmptyVaultSpeaksNoAmount() {
        for candidate: VaultStatus? in [nil, status(.movedOut, amount: 50_000)] {
            for hideBalances in [false, true] {
                for useSymbol in [false, true] {
                    XCTAssertEqual(
                        VaultRow.accessibilityLabel(
                            for: candidate,
                            hideBalances: hideBalances,
                            useBitcoinSymbol: useSymbol
                        ),
                        "Quantum vault, Empty"
                    )
                }
            }
        }
    }

    func testLedgerRowIconSymbolsDistinguishQuietAndLiveProtectedStates() {
        XCTAssertEqual(LedgerRowIcon(glyph: .incoming).symbolName, "arrow.down")
        XCTAssertEqual(LedgerRowIcon(glyph: .outgoing).symbolName, "arrow.up")
        XCTAssertEqual(LedgerRowIcon(glyph: .locked).symbolName, "lock")
        XCTAssertEqual(LedgerRowIcon(glyph: .unlocked).symbolName, "lock.open")
        XCTAssertEqual(LedgerRowIcon(glyph: .locked, tone: .filling(0.5)).symbolName, "lock")
        XCTAssertEqual(LedgerRowIcon(glyph: .locked, tone: .liveProtected).symbolName, "lock.fill")
        XCTAssertEqual(TransactionIcon(direction: .incoming).symbolName, "arrow.down")
        XCTAssertEqual(TransactionIcon(direction: .outgoing).symbolName, "arrow.up")
    }

    func testTulipRowBudFitsSymmetricallyInsideRowIconBox() {
        let rect = CGRect(x: 0, y: 0, width: LedgerRowMetrics.iconSize, height: LedgerRowMetrics.iconSize)
        let bounds = Tulip.RowBud().path(in: rect).boundingRect
        XCTAssertFalse(bounds.isEmpty)
        XCTAssertGreaterThanOrEqual(bounds.minX, rect.minX)
        XCTAssertLessThanOrEqual(bounds.maxX, rect.maxX)
        XCTAssertGreaterThanOrEqual(bounds.minY, rect.minY)
        XCTAssertLessThanOrEqual(bounds.maxY, rect.maxY)
        XCTAssertEqual(bounds.midX, rect.midX, accuracy: 0.25)
    }
}
