import SwiftUI

/// What the wallet is short of before it can move bitcoin in.
struct VaultShortfall: Equatable, Identifiable {
    /// The least the vault takes.
    let least: UInt64
    /// What the wallet can spend now: bitcoin in a block, and its own change.
    let held: UInt64
    /// About what the payment that moves bitcoin in pays the network. `nil`
    /// while the fee rates are not known.
    let moveInFee: UInt64?

    /// What is still to be received: the least, the fee to move it in, less
    /// what the wallet holds.
    var needed: UInt64 {
        let total = least + (moveInFee ?? 0)
        return total > held ? total - held : 0
    }

    var id: String { "\(least)-\(held)-\(moveInFee ?? 0)" }
}

/// Opened by Move bitcoin in when the wallet holds too little: the least the
/// vault takes and why, then what the wallet holds, the fee to move in and
/// what is still needed, as plain rows, and Receive bitcoin.
struct VaultShortfallSheet: View {
    let shortfall: VaultShortfall
    let onReceive: () -> Void

    @ObservedObject private var settings = SettingsManager.shared
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var contentHeight: CGFloat = 0

    var body: some View {
        ScrollView {
            VStack(spacing: 24) {
                VStack(spacing: 8) {
                    Text("Not Enough to Move In")
                        .font(.title2.weight(.semibold))
                        .multilineTextAlignment(.center)
                        .accessibilityAddTraits(.isHeader)
                    Text("\(format(shortfall.least)) is the least you can move in. With less, moving back would eat too much of it.")
                        .foregroundStyle(.secondary)
                        .monospacedDigit()
                        .multilineTextAlignment(.center)
                        .fixedSize(horizontal: false, vertical: true)
                }

                VStack(spacing: 14) {
                    row("In your wallet", value: format(shortfall.held), spoken: spoken(shortfall.held))
                    if let fee = shortfall.moveInFee {
                        row("Fee to move in", value: "about \(format(fee))", spoken: "about \(spoken(fee))")
                    }
                    row("Still needed", value: format(shortfall.needed), spoken: spoken(shortfall.needed))
                }
                .padding(.horizontal, 4)

                Button("Receive bitcoin") {
                    dismiss()
                    onReceive()
                }
                .capsuleButton(prominent: true)
                .accessibilityIdentifier("vault-short-receive")
            }
            .padding(.horizontal, 24)
            .padding(.vertical, 20)
            .contentFitMeasured { contentHeight = $0 }
        }
        .scrollBounceBehavior(.basedOnSize)
        .contentFitDetent(contentHeight, estimate: 340, navigationBar: false)
        .presentationDragIndicator(.visible)
        .flatBottomSheetSurface()
        .accessibilityIdentifier("vault-shortfall")
    }

    /// A plain label and value, the value at the trailing edge. At the
    /// accessibility sizes the value goes under its label, so neither is cut.
    @ViewBuilder
    private func row(_ label: String, value: String, spoken: String) -> some View {
        let layout = dynamicTypeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 2))
            : AnyLayout(HStackLayout(alignment: .firstTextBaseline, spacing: 12))
        layout {
            Text(label)
                .foregroundStyle(.secondary)
            if !dynamicTypeSize.isAccessibilitySize { Spacer(minLength: 0) }
            Text(value)
                .fontWeight(.medium)
                .monospacedDigit()
                .lineLimit(1)
                .minimumScaleFactor(0.5)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("\(label), \(spoken)")
    }

    private func format(_ sats: UInt64) -> String {
        AmountFormatter.sats(sats, useBitcoinSymbol: settings.useBitcoinSymbol)
    }

    private func spoken(_ sats: UInt64) -> String {
        AmountFormatter.satsParts(sats, useBitcoinSymbol: settings.useBitcoinSymbol).spoken
    }
}
