import SwiftUI

/// The vault while it is in use, on one screen: the amount, one line about
/// it, the three stops of its one journey, and one button.
struct VaultView: View {
    let status: VaultStatus
    /// Why moving back did not go through, if it did not.
    var notice: String?
    let onMoveOut: () -> Void
    let onCancel: () -> Void
    let onDone: () -> Void

    @ObservedObject private var settings = SettingsManager.shared

    var body: some View {
        ScrollView {
            VStack(spacing: 0) {
                AmountLockup(
                    parts: AmountFormatter.satsParts(status.amount, useBitcoinSymbol: settings.useBitcoinSymbol),
                    role: .amountHero
                )
                .padding(.top, HeroAmountMetrics.topInset)
                .padding(.horizontal, HeroAmountMetrics.sideInset)

                Text(line)
                    .cashuText(.body)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
                    .padding(.top, 6)
                    .padding(.horizontal, 24)

                StepTracker(labels: stops, current: status.lifeStop)
                    .padding(.top, 36)
                    .padding(.horizontal, 24)

                // The one thing to do while the search runs. It sits under
                // everything else, so nothing moves when it comes and goes.
                Text("Keep felt open while your iPhone searches.")
                    .cashuText(.body)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.top, 32)
                    .padding(.horizontal, 24)
                    .opacity(isSearching ? 1 : 0)
                    .accessibilityHidden(!isSearching)
            }
            .padding(.bottom, 24)
        }
        .scrollBounceBehavior(.basedOnSize)
        // Named before the button is added: on the whole screen it would
        // replace the button's own identifier.
        .accessibilityIdentifier("vault-screen")
        .safeAreaInset(edge: .bottom) {
            VStack(spacing: 12) {
                if let notice {
                    InlineNotice(message: notice, severity: .error)
                        .accessibilityIdentifier("vault-notice")
                }
                action
            }
            .padding(.horizontal, 24)
            .padding(.bottom, 8)
        }
        .navigationTitle("Quantum vault")
        .navigationBarTitleDisplayMode(.inline)
    }

    /// What matters about the vault right now, in one line.
    private var line: String {
        switch status.stage {
        case .movingIn:
            "Waiting for its first block"
        case .protected:
            status.fee > 0 ? "\(sats(status.fee)) to move back" : "Protected"
        case .opening(let tries):
            "\(AmountFormatter.sats(tries, useBitcoinSymbol: false, includeUnit: false)) tries"
        case .movingOut:
            status.fee > 0 ? "\(sats(status.received)) on its way to your wallet" : "On its way to your wallet"
        case .movedOut:
            status.fee > 0 ? "\(sats(status.received)) back in your wallet" : "Back in your wallet"
        }
    }

    /// A stop reads as under way while it is: "Moving in" until the payment
    /// is in a block, "Moved in" from then on.
    private var stops: [String] {
        [
            status.lifeStop == 0 ? "Moving in" : "Moved in",
            "Protected",
            status.lifeStop == 2 ? "Moving out" : "Moved out",
        ]
    }

    private var isSearching: Bool {
        if case .opening = status.stage { return true }
        return false
    }

    @ViewBuilder
    private var action: some View {
        switch status.stage {
        case .movingIn, .protected:
            Button("Move back to wallet", action: onMoveOut)
                .glassButton(prominent: true)
                // The payment in must be in a block before the vault can be opened.
                .disabled(status.stage != .protected)
                .accessibilityIdentifier("vault-move-out")
        case .opening:
            Button("Cancel", role: .cancel, action: onCancel)
                .flatSheetSecondaryButton()
                .accessibilityIdentifier("vault-cancel")
        case .movingOut, .movedOut:
            Button("Done", action: onDone)
                .glassButton(prominent: true)
                .accessibilityIdentifier("vault-done")
        }
    }

    private func sats(_ amount: UInt64) -> String {
        AmountFormatter.sats(amount, useBitcoinSymbol: settings.useBitcoinSymbol)
    }
}
