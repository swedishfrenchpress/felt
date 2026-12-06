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
                // The vault's own block, small, as its screen shows it: glass
                // filling while bitcoin moves in or out, the locked vault block
                // while it is protected, the empty vault's mark when empty.
                mark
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

    @ViewBuilder
    private var mark: some View {
        switch status?.stage {
        case .movingIn, .movingOut, .sending:
            BlockFace(kind: .waiting(fill: fill), size: 36)
        case .protected, .opening:
            BlockFace(kind: .vault, size: 36)
        case nil, .movedOut:
            // Empty: the glass block with nothing in it, unlocked. A grid
            // would be speckle at this size.
            ZStack {
                BlockFace(kind: .waiting(fill: 0), size: 36)
                Image(systemName: "lock.open.fill")
                    .resizable()
                    .scaledToFit()
                    .foregroundStyle(.secondary)
                    .frame(width: 10)
            }
        }
    }

    /// How far the waiting payment's time has run, as its block on the vault
    /// screen shows it.
    private var fill: Double {
        guard let payment = status?.payment else { return 0.4 }
        return BlockConfirmation.fill(sentAt: payment.sentAt, expected: payment.usualWait, now: Date())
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
