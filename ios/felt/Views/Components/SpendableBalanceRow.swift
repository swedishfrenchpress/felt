import SwiftUI

/// Shared metrics for the unboxed rows used throughout value flows.
enum FlowRowMetrics {
    static let minHeight: CGFloat = 48
    static let gap: CGFloat = 8
    static let verticalPadding: CGFloat = 6
}

/// What can be spent, with Max beside it: the quiet line between the amount
/// and the number pad on Send.
struct SpendableBalanceRow: View {
    let balanceText: String
    /// nil hides Max: an empty wallet has nothing to fill in.
    var onUseMax: (() -> Void)? = nil
    /// The amount on screen is the whole balance, set by Max.
    var isUsingMax = false

    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 12) { availableBalance; maxAction }
            VStack(spacing: 0) { availableBalance; maxAction }
        }
        .frame(maxWidth: .infinity)
        .frame(minHeight: FlowRowMetrics.minHeight)
    }

    private var availableBalance: some View {
        Text("\(balanceText) available")
            .font(.subheadline)
            .monospacedDigit()
            .foregroundStyle(.secondary)
            .fixedSize(horizontal: false, vertical: true)
            .multilineTextAlignment(.center)
            .accessibilityIdentifier("send-available-balance")
    }

    @ViewBuilder
    private var maxAction: some View {
        if let onUseMax {
            Button(action: onUseMax) {
                // Always as wide as its longer label, so becoming "Using
                // Max" does not push the balance beside it sideways.
                ZStack(alignment: .leading) {
                    Text("Using Max").hidden()
                    Text(isUsingMax ? "Using Max" : "Max")
                        .contentTransition(.opacity)
                }
                .font(.subheadline.weight(.medium))
                .frame(minWidth: 44, minHeight: 44, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            // The visible word is part of the name, so Voice Control can say it.
            .accessibilityLabel("Send maximum")
            .accessibilityInputLabels([isUsingMax ? "Using Max" : "Max"])
            .accessibilityValue(isUsingMax ? "Using Max" : "")
            .accessibilityHint("Fills the amount with everything you can spend. The network fee comes out of it.")
            .accessibilityIdentifier("send-max")
        }
    }
}
