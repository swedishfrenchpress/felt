import SwiftUI

/// The vault on the Wallet tab: one row, in the shape of an activity row.
struct VaultRow: View {
    /// `nil` when the vault has never been used.
    let status: VaultStatus?
    let onSelect: () -> Void

    @ObservedObject private var settings = SettingsManager.shared

    var body: some View {
        Button(action: onSelect) {
            // As an activity row does: when the name and the amount cannot
            // both be shown whole on one line, the amount moves under the
            // state. A name cut to "Qua…" says nothing, and an amount is
            // never cut short.
            // The accessibility sizes always stack, as activity rows do.
            Group {
                if typeSize.isAccessibilitySize {
                    stacked
                } else {
                    ViewThatFits(in: .horizontal) {
                        HStack(spacing: 14) {
                            icon
                            titles(lineLimit: 1)
                                .fixedSize(horizontal: true, vertical: false)
                            Spacer(minLength: 8)
                            amount?
                                .cashuText(.amountRow)
                                .fixedSize()
                        }
                        stacked
                    }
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

    /// A body line at the current text size, to sit the mark on the name's
    /// line when the row stacks.
    @ScaledMetric(relativeTo: .body) private var bodyLineHeight: CGFloat = 22
    @Environment(\.dynamicTypeSize) private var typeSize

    private var icon: some View {
        // The vault's own block, small, as its screen shows it: glass
        // filling while bitcoin moves in or out, the locked vault block
        // while it is protected, the empty vault's mark when empty.
        mark
            .frame(width: 36, height: 36)
            .accessibilityHidden(true)
    }

    private var stacked: some View {
        HStack(alignment: .top, spacing: 14) {
            icon
                .padding(.top, max(0, (bodyLineHeight - 36) / 2))
            VStack(alignment: .leading, spacing: 4) {
                titles(lineLimit: 2)
                // Scales down rather than being cut short.
                amount?
                    .cashuText(.amountRowFitted)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private func titles(lineLimit: Int) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text("Quantum vault")
                .font(.body.weight(.medium))
                .lineLimit(lineLimit)
            Text(Self.statusLine(status))
                .lineLimit(1)
                .cashuText(.metadata)
                .foregroundStyle(.secondary)
        }
    }

    /// What the vault holds, while it holds anything.
    private var amount: Text? {
        guard let status, status.stage != .movedOut else { return nil }
        return Text(AmountFormatter.sats(status.amount, useBitcoinSymbol: settings.useBitcoinSymbol))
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
