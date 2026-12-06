import SwiftUI

/// The vault on the Wallet tab: one row, in the shape of an activity row.
struct VaultRow: View {
    /// `nil` when the vault has never been used.
    let status: VaultStatus?
    let onSelect: () -> Void

    @ObservedObject private var settings = SettingsManager.shared

    var body: some View {
        Button(action: onSelect) {
            HStack(spacing: 14) {
                // The vault's own chrome object, small: the row belongs with
                // the vault's screen, not with the payments below it.
                Image(Artwork.padlock.rawValue)
                    .resizable()
                    .interpolation(.high)
                    .scaledToFit()
                    .frame(width: 36, height: 36)
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 4) {
                    Text("Quantum vault")
                        .font(.body.weight(.medium))
                        .lineLimit(1)
                    Text(Self.statusLine(status))
                        .lineLimit(1)
                        .cashuText(.metadata)
                        .foregroundStyle(.secondary)
                }
                Spacer(minLength: 8)
                if let status, status.stage != .movedOut {
                    Text(AmountFormatter.sats(status.amount, useBitcoinSymbol: settings.useBitcoinSymbol))
                        .cashuText(.amountRow)
                        .fixedSize()
                }
            }
            .padding(.horizontal, 4)
            .padding(.vertical, 16)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityHint("Opens the vault")
        .accessibilityIdentifier("wallet-vault-row")
    }

    /// The vault's state in a word or two, where a payment's time would sit.
    static func statusLine(_ status: VaultStatus?) -> String {
        switch status?.stage {
        case nil, .movedOut: "Empty"
        case .movingIn: "Moving in"
        case .protected: "Protected"
        case .opening, .sending: "Opening"
        case .movingOut: "Moving out"
        }
    }
}
