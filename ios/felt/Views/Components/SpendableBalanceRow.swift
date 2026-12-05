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
                // The row is centred around "Max", the label it nearly
                // always shows. "Using Max" is laid over it and runs on to the
                // right, so becoming it does not push the balance sideways.
                Text("Max")
                    .opacity(isUsingMax ? 0 : 1)
                    .overlay(alignment: .leading) {
                        Text("Using Max")
                            .fixedSize()
                            .opacity(isUsingMax ? 1 : 0)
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
