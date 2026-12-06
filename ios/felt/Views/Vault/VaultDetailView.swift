import SwiftUI

/// The vault while it holds bitcoin: the amount where the Wallet tab's balance
/// sits, where it is in its one journey, and the way back out.
struct VaultDetailView: View {
    let status: VaultStatus
    let onMoveOut: () -> Void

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

                Text(VaultRow.statusLine(status))
                    .cashuText(.callout)
                    .foregroundStyle(.secondary)
                    .padding(.top, 6)

                StepTracker(labels: stops, current: status.lifeStop)
                    .padding(.top, 36)
                    .padding(.horizontal, 24)

                VStack(spacing: 0) {
                    PaymentDetailTextRow(label: "Moved in", value: movedInText, isPending: status.stage == .movingIn)
                    PaymentDetailTextRow(label: "Address", value: OpaqueString.middleTruncated(status.address))
                    PaymentDetailTextRow(
                        label: "Moving out costs",
                        value: AmountFormatter.sats(status.fee, useBitcoinSymbol: settings.useBitcoinSymbol)
                    )
                }
                .padding(.top, 28)
                .padding(.horizontal, 8)

                Text("Covered by your 12 words. There is nothing else to back up.")
                    .cashuText(.metadata)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                    .padding(.top, 20)
                    .padding(.horizontal, 24)
            }
            .padding(.bottom, 24)
        }
        .scrollBounceBehavior(.basedOnSize)
        .safeAreaInset(edge: .bottom) {
            Button("Move back to wallet", action: onMoveOut)
                .glassButton(prominent: true)
                // The vault's payment in must be in a block before it can be spent.
                .disabled(status.stage != .protected)
                .padding(.horizontal, 24)
                .padding(.bottom, 8)
                .accessibilityIdentifier("vault-move-out")
        }
        .navigationTitle("Quantum vault")
        .navigationBarTitleDisplayMode(.inline)
        .accessibilityIdentifier("vault-detail")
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

    private var movedInText: String {
        guard let date = status.movedIn else { return "Pending" }
        return date.formatted(date: .abbreviated, time: .shortened)
    }
}
