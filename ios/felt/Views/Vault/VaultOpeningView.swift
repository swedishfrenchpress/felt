import SwiftUI

/// Moving the vault's bitcoin back to the wallet: what it costs, then the
/// search on this iPhone, then the payment on its way.
struct VaultOpeningView: View {
    let status: VaultStatus
    /// The search has not been started yet: this is the review.
    var isReview = false
    let onStart: () -> Void
    let onCancel: () -> Void
    let onDone: () -> Void

    @ObservedObject private var settings = SettingsManager.shared

    var body: some View {
        ScrollView {
            VStack(spacing: 0) {
                // The slot is a hero amount tall whatever it shows, so nothing
                // under it moves when the count gives way to the amount.
                AmountLockup(parts: AmountParts(value: "0", affix: .none), role: .amountHero)
                    .hidden()
                    .frame(maxWidth: .infinity)
                    .overlay { headline }
                    .padding(.top, HeroAmountMetrics.topInset)
                    .padding(.horizontal, HeroAmountMetrics.sideInset)

                Text(caption)
                    .cashuText(.callout)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.top, 6)
                    .padding(.horizontal, 24)

                // Shown before the search starts too, with no stop reached: it
                // says what is about to happen, and nothing has to make room
                // for it later.
                StepTracker(
                    labels: ["Searching", "Confirming", "In wallet"],
                    current: isReview ? -1 : status.openingStop
                )
                .padding(.top, 36)
                .padding(.horizontal, 24)

                VStack(spacing: 0) {
                    PaymentDetailTextRow(label: "Vault holds", value: sats(status.amount))
                    PaymentDetailTextRow(label: "Network fee", value: sats(status.fee))
                    PaymentDetailTextRow(label: "You receive", value: sats(status.received))
                }
                .padding(.top, 28)
                .padding(.horizontal, 8)

                VaultFactList(facts: [
                    VaultFact(
                        mark: .symbol("clock"),
                        title: "This takes a few minutes",
                        detail: "Your iPhone tries transactions until one opens the vault. Keep felt open while it works."
                    ),
                ])
                .padding(.top, 28)
                .padding(.horizontal, 24)
                // Kept in place, unseen, once the search is over.
                .opacity(isSearchAhead ? 1 : 0)
                .accessibilityHidden(!isSearchAhead)
            }
            .padding(.bottom, 24)
        }
        .scrollBounceBehavior(.basedOnSize)
        .safeAreaInset(edge: .bottom) {
            action
                .padding(.horizontal, 24)
                .padding(.bottom, 8)
        }
        .navigationTitle(isReview ? "Move back to wallet" : "Opening the vault")
        .navigationBarTitleDisplayMode(.inline)
        .accessibilityIdentifier("vault-opening")
    }

    /// The number the screen is about: the tries while it searches, and the
    /// amount coming back before and after.
    @ViewBuilder
    private var headline: some View {
        if case .opening(let tries) = status.stage, !isReview {
            AmountLockup(
                parts: AmountParts(
                    value: AmountFormatter.sats(tries, useBitcoinSymbol: false, includeUnit: false),
                    affix: .none
                ),
                role: .amountHero
            )
            .accessibilityLabel("\(tries.formatted()) tries so far")
        } else {
            AmountLockup(
                parts: AmountFormatter.satsParts(status.received, useBitcoinSymbol: settings.useBitcoinSymbol),
                role: .amountHero
            )
        }
    }

    /// The search has not finished: it is still to come, or running.
    private var isSearchAhead: Bool {
        if isReview { return true }
        if case .opening = status.stage { return true }
        return false
    }

    private var caption: String {
        if isReview { return "Back to your wallet, after the fee" }
        switch status.stage {
        case .opening: return "tries so far"
        case .movingOut: return "On its way to your wallet"
        case .movedOut: return "Back in your wallet"
        case .movingIn, .protected: return ""
        }
    }

    @ViewBuilder
    private var action: some View {
        if isReview {
            Button("Open the vault", action: onStart)
                .glassButton(prominent: true)
                .accessibilityIdentifier("vault-open-start")
        } else if case .opening = status.stage {
            Button("Cancel", role: .cancel, action: onCancel)
                .flatSheetSecondaryButton()
                .accessibilityIdentifier("vault-open-cancel")
        } else {
            Button("Done", action: onDone)
                .glassButton(prominent: true)
                .accessibilityIdentifier("vault-open-done")
        }
    }

    private func sats(_ amount: UInt64) -> String {
        AmountFormatter.sats(amount, useBitcoinSymbol: settings.useBitcoinSymbol)
    }
}
