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

    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        Group {
            if typeSize.isAccessibilitySize {
                stacked
            } else {
                ViewThatFits(in: .horizontal) {
                    HStack(spacing: 12) {
                        availableBalance(stacked: false)
                        maxAction(centered: false)
                    }
                    stacked
                }
            }
        }
        .frame(maxWidth: .infinity)
        .frame(minHeight: FlowRowMetrics.minHeight)
    }

    private var stacked: some View {
        VStack(spacing: 2) {
            availableBalance(stacked: true)
            maxAction(centered: true)
        }
    }

    @ViewBuilder
    private func availableBalance(stacked: Bool) -> some View {
        if stacked {
            // Keep the number whole on its own scaling line so an extreme
            // amount never splits mid-digit ("2,099,999,997" / ",690,000 sat").
            VStack(spacing: 0) {
                Text(balanceText)
                    .lineLimit(1)
                    .minimumScaleFactor(0.45)
                Text("available")
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
            }
            .font(.subheadline)
            .monospacedDigit()
            .foregroundStyle(.secondary)
            .multilineTextAlignment(.center)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel("\(balanceText) available")
            .accessibilityIdentifier("send-available-balance")
        } else {
            Text("\(balanceText) available")
                .font(.subheadline)
                .monospacedDigit()
                .foregroundStyle(.secondary)
                .lineLimit(1)
                .fixedSize(horizontal: true, vertical: false)
                .multilineTextAlignment(.center)
                .accessibilityIdentifier("send-available-balance")
        }
    }

    @ViewBuilder
    private func maxAction(centered: Bool) -> some View {
        if let onUseMax {
            Button(action: onUseMax) {
                // "Max" reserves the width of "Using Max" (PRODUCT.md: "Nothing
                // moves unless you moved it"), so toggling never shifts the
                // balance sideways, ViewThatFits sees the true width, and the
                // stacked label stays centred at accessibility text sizes.
                ZStack(alignment: centered ? .center : .leading) {
                    Text("Using Max")
                        .fixedSize()
                        .opacity(isUsingMax ? 1 : 0)
                    Text("Max")
                        .fixedSize()
                        .opacity(isUsingMax ? 0 : 1)
                }
                .font(.subheadline.weight(.medium))
                .frame(minWidth: 44, minHeight: 44, alignment: centered ? .center : .leading)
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
