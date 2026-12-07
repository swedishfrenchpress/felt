import SwiftUI

/// The vault on the Wallet tab: one row, in the shape of an activity row.
struct VaultRow: View {
    /// `nil` when the vault has never been used.
    let status: VaultStatus?
    @ObservedObject var settings: SettingsManager = .shared
    let onSelect: () -> Void

    var body: some View {
        Button(action: onSelect) {
            // A row's shape depends only on text size, never on the amount.
            // At standard sizes the title column gives way down to its scaled
            // floor and the amount scales if needed; accessibility sizes stack.
            Group {
                if typeSize.isAccessibilitySize {
                    stacked
                } else {
                    HStack(spacing: LedgerRowMetrics.gap) {
                        icon
                        titles(lineLimit: 1)
                            .frame(
                                minWidth: titleFloor,
                                maxWidth: .infinity,
                                alignment: .leading
                            )
                        amount(isStacked: false)
                            .layoutPriority(1)
                    }
                }
            }
            .padding(.horizontal, 4)
            .padding(.vertical, 16)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityLabel(Self.accessibilityLabel(
            for: status,
            hideBalances: settings.hideBalances,
            useBitcoinSymbol: settings.useBitcoinSymbol
        ))
        .accessibilityHint("Opens the vault")
        .accessibilityIdentifier("wallet-vault-row")
    }

    /// A body line at the current text size, to sit the mark on the name's
    /// line when the row stacks.
    @ScaledMetric(relativeTo: .body) private var bodyLineHeight: CGFloat = 22
    @ScaledMetric(relativeTo: .body) private var titleFloor: CGFloat = LedgerRowMetrics.titleFloor
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.cashuFonts) private var fonts
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var icon: some View {
        // The vault's own block, small, as its screen shows it: glass
        // filling while bitcoin moves in or out, the locked vault block
        // while it is protected, the empty vault's mark when empty.
        mark
            .frame(width: LedgerRowMetrics.iconSize, height: LedgerRowMetrics.iconSize)
            .accessibilityHidden(true)
    }

    private var stacked: some View {
        HStack(alignment: .top, spacing: LedgerRowMetrics.gap) {
            icon
                .padding(.top, max(0, (bodyLineHeight - LedgerRowMetrics.iconSize) / 2))
            VStack(alignment: .leading, spacing: 4) {
                titles(lineLimit: 2)
                amount(isStacked: true)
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

    /// What the vault holds, while it holds anything. Private mode shows the
    /// asterisks in its place, as an activity row does.
    @ViewBuilder
    private func amount(isStacked: Bool) -> some View {
        if let display = Self.amountDisplay(
            for: status,
            hideBalances: settings.hideBalances,
            useBitcoinSymbol: settings.useBitcoinSymbol
        ) {
            ZStack(alignment: isStacked ? .leading : .trailing) {
                Group {
                    switch display {
                    case .hidden:
                        HiddenDigitsText(role: .amountRow)
                            .cashuText(.amountRow)
                    case .shown(let text):
                        // Scales down rather than being cut short.
                        Text(text)
                            .cashuText(.amountRow)
                    }
                }
                // Pinned to the unscaled line box, so scaling never shrinks
                // the row next to its neighbours.
                .frame(height: CashuTextRole.amountRow.lineHeight(at: typeSize, fonts: fonts))
                .id(settings.hideBalances)
                .transition(.opacity)
            }
            .animation(
                reduceMotion ? FeltMotion.reducedFade : FeltMotion.flip,
                value: settings.hideBalances
            )
        }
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

    /// How the row's amount is rendered when the vault holds bitcoin.
    enum AmountDisplay: Equatable {
        case shown(String)
        case hidden
    }

    /// The vault's state in a word or two, where a payment's time would sit.
    nonisolated static func statusLine(_ status: VaultStatus?) -> String {
        switch status?.stage {
        case nil, .movedOut: "Empty"
        case .movingIn: "Moving in"
        case .protected: "Protected"
        case .opening, .sending: "Opening"
        case .movingOut: "Moving out"
        }
    }

    /// What the vault holds, as the row renders it; `nil` while it holds nothing.
    nonisolated static func amountDisplay(
        for status: VaultStatus?,
        hideBalances: Bool,
        useBitcoinSymbol: Bool
    ) -> AmountDisplay? {
        guard let status, status.stage != .movedOut else { return nil }
        if hideBalances { return .hidden }
        return .shown(AmountFormatter.sats(status.amount, useBitcoinSymbol: useBitcoinSymbol))
    }

    /// The row as VoiceOver reads it. Private mode never speaks the amount.
    nonisolated static func accessibilityLabel(
        for status: VaultStatus?,
        hideBalances: Bool,
        useBitcoinSymbol: Bool
    ) -> String {
        let amount = amountDisplay(
            for: status,
            hideBalances: hideBalances,
            useBitcoinSymbol: useBitcoinSymbol
        ).map { display in
            switch display {
            case .hidden: AmountFormatter.hiddenRowAmountAccessibility
            case .shown(let text): text
            }
        }
        return ["Quantum vault", statusLine(status), amount]
            .compactMap { $0 }
            .joined(separator: ", ")
    }
}
