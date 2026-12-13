import SwiftUI

/// The end of a vault move, in either direction: from the moment nothing is
/// left for the person to do, the vault screen says so on a screen of its own
/// (DESIGN.md, "Move complete").
///
/// The vault's padlock lights row by row in its cells, open for a move out and
/// shut for a move in, dim until the bitcoin has fully landed. Under it the
/// title ("Moving in" or "Moving out" while its block is awaited, "Move
/// complete" once it is in one), the amount and where it is, and one line
/// saying there is nothing to do and what is still happening. Whatever is still being checked
/// (Espresso's card) sits under that. The only button, Back to Home, belongs
/// to the screen's bar.
struct VaultMoveFinish<Below: View>: View {
    /// A move out: the padlock drawn open.
    let movingOut: Bool
    /// The bitcoin has fully landed: the padlock at full ink.
    let landed: Bool
    let words: VaultFinishWords
    @ViewBuilder let below: Below

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        VStack(spacing: 0) {
            VaultReceiptGrid(open: movingOut, settled: landed)
                .padding(.top, 28)
                .accessibilityHidden(true)

            VStack(spacing: 6) {
                ZStack {
                    Text(words.title)
                        .feltText(.title)
                        .multilineTextAlignment(.center)
                        .id(words.title)
                        .transition(reduceMotion ? .opacity : AnyTransition(.blurReplace))
                        .accessibilityAddTraits(.isHeader)
                        .accessibilityIdentifier("vault-move-title")
                }
                Text(words.amountLine)
                    .feltText(.title3)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                    .contentTransition(.opacity)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(.top, 28)

            Text(words.line)
                .feltText(.body)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
                .contentTransition(.opacity)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: 320)
                .padding(.top, 14)

            below
                .padding(.top, 32)
        }
        .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.inkFlip, value: words)
        .padding(.horizontal, 24)
        .padding(.bottom, 24)
        .frame(maxWidth: 560)
        .frame(maxWidth: .infinity)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("vault-move-complete")
    }
}

extension VaultMoveFinish where Below == EmptyView {
    init(movingOut: Bool, landed: Bool, words: VaultFinishWords) {
        self.init(movingOut: movingOut, landed: landed, words: words) { EmptyView() }
    }
}

/// What a finish says: its title, the amount and where it is, and the line
/// under it.
struct VaultFinishWords: Equatable {
    /// "Moving in", "Moving out", or "Move complete" once it is in a block.
    var title: String
    /// "32,865 sat on its way to your Bitcoin wallet".
    var amountLine: String
    /// "Nothing left for you to do. …"
    var line: String
}

/// The finish's words.
enum VaultMoveFinishWords {
    static let nothingToDo = "Nothing left for you to do."

    /// A move is complete only once it is in a block: until then the title
    /// says which way it is going.
    static func title(for stage: VaultStatus.Stage) -> String {
        switch stage {
        case .movingIn: "Moving in"
        case .movingOut, .sending, .opening: "Moving out"
        case .protected, .movedOut: "Move complete"
        }
    }

    static func amount(_ sats: UInt64, _ place: String, useBitcoinSymbol: Bool) -> String {
        "\(AmountFormatter.sats(sats, useBitcoinSymbol: useBitcoinSymbol)) \(place)"
    }
}

/// Pure rules for when a vault move's finish takes over the screen and when
/// the search overlay hands the screen to it.
///
/// Neither direction waits on an extra pause before showing the finish: a move
/// in's confirmation already played on Send, and a move out's found cells
/// already hold for `VaultView.foundHold` inside `VaultSearchView` (and wait
/// for broadcast to leave `.sending`) before the overlay dismisses straight
/// into the finish.
enum VaultFinishRules {
    /// Nothing is left for the person to do: a move out once its spend is sent
    /// and the search overlay has gone, and a move in once the payment in is
    /// sent (held once it locks while this screen stays open).
    static func reached(stage: VaultStatus.Stage, showsSearch: Bool, heldMoveIn: Bool) -> Bool {
        switch stage {
        case .movingOut, .movedOut: !showsSearch
        case .movingIn: true
        case .protected: heldMoveIn
        case .opening, .sending: false
        }
    }

    /// The search overlay dismisses once the found hold has finished and
    /// broadcast is no longer in flight, so slow broadcasts never reveal the
    /// in-progress block card before the finish arrives.
    static func dismissesSearch(showsSearch: Bool, foundHoldDone: Bool, stage: VaultStatus.Stage) -> Bool {
        showsSearch && foundHoldDone && stage != .sending
    }

    /// Once the spend is found, unmount the in-progress vault view behind the
    /// opaque search overlay so it can never ghost when the overlay gives way
    /// to the finish.
    static func hidesVaultBehindSearch(showsSearch: Bool, searchFound: Bool) -> Bool {
        showsSearch && searchFound
    }
}
