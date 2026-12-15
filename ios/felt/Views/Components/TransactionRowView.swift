import SwiftUI

/// Shared geometry for ledger and vault rows on Home and History.
enum LedgerRowMetrics {
    static let iconSize: CGFloat = 36
    static let gap: CGFloat = 14
    /// Base title column floor at `.large`; scaled with `@ScaledMetric(relativeTo: .body)`
    /// in the rows so timestamps stay whole at larger standard text sizes.
    static let titleFloor: CGFloat = 72
}

/// Shared ledger row; hosts retain navigation.
struct TransactionRowView: View {
    let transaction: WalletTransaction
    var horizontalPadding: CGFloat = 4
    var verticalPadding: CGFloat = 16
    var accessibilityHint: String = "Opens transaction details"
    @ObservedObject var settings: SettingsManager = .shared
    @ObservedObject var priceService: PriceService = .shared
    /// Names a payment into or out of the wallet's vault as a vault move.
    @ObservedObject var vault: VaultManager = .shared
    /// Names a payment into or out of the quantum account (SHRINCSnet) as a move.
    @ObservedObject var quantum: QuantumAccountManager = .shared
    let onSelect: () -> Void

    @Environment(\.dynamicTypeSize) private var typeSize
    /// A body line at the current text size, to sit the icon on the title's
    /// first line when the row stacks.
    @ScaledMetric(relativeTo: .body) private var bodyLineHeight: CGFloat = 22
    @ScaledMetric(relativeTo: .body) private var titleFloor: CGFloat = LedgerRowMetrics.titleFloor

    var body: some View {
        let move = vault.move(for: transaction)
        let quantumMove = move == nil ? quantum.move(for: transaction) : nil
        let title = transaction.displayTitle(vaultMove: move, quantumMove: quantumMove)
        let isOwnMove = move != nil || quantumMove != nil
        let (relativeDate, shortRelativeDate) = Self.formatRelativeDates(transaction.date)
        // A payment not yet in a block says so where the time sits: the
        // grey amount alone read as money already settled.
        let subtitleFull = transaction.status == .pending
            ? transaction.displayStatusText
            : relativeDate
        let subtitleShort = transaction.status == .pending
            ? transaction.displayStatusText
            : shortRelativeDate
        Button(action: onSelect) {
            Group {
                // A row's shape depends only on text size, never on the amount.
                // At the accessibility sizes every row stacks so the amount
                // sits under the time at the leading edge. At standard sizes
                // every row stays horizontal: slack gives way first, then the
                // title truncates down to the scaled `titleFloor` while long
                // timestamps use their short form, and finally the amount
                // scales down to `FeltTextRole.rowScaleFloor`.
                if typeSize.isAccessibilitySize {
                    stackedRow(title, subtitleFull, subtitleShort, move: move, quantumMove: quantumMove)
                } else {
                    HStack(spacing: LedgerRowMetrics.gap) {
                        icon(move, quantumMove)

                        VStack(alignment: .leading, spacing: 4) {
                            titleText(title, lineLimit: 1)
                            RowTimeText(full: subtitleFull, short: subtitleShort)
                        }
                        .frame(
                            minWidth: titleFloor,
                            maxWidth: .infinity,
                            alignment: .leading
                        )

                        TransactionAmountColumn(
                            transaction: transaction,
                            isOwnMove: isOwnMove,
                            settings: settings,
                            priceService: priceService
                        )
                        .layoutPriority(1)
                    }
                }
            }
            .padding(.horizontal, horizontalPadding)
            .padding(.vertical, verticalPadding)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityLabel(rowAccessibilityLabel(for: transaction, title: title, relativeDate: relativeDate, isOwnMove: isOwnMove))
        .accessibilityHint(accessibilityHint)
    }

    private func stackedRow(
        _ title: String, _ subtitleFull: String, _ subtitleShort: String, move: VaultMove?, quantumMove: QuantumMove?
    ) -> some View {
        HStack(alignment: .top, spacing: LedgerRowMetrics.gap) {
            icon(move, quantumMove)
                .padding(.top, max(0, (bodyLineHeight - LedgerRowMetrics.iconSize) / 2))
            VStack(alignment: .leading, spacing: 4) {
                titleText(title, lineLimit: 2)
                RowTimeText(full: subtitleFull, short: subtitleShort)
                TransactionAmountColumn(
                    transaction: transaction,
                    isStacked: true,
                    isOwnMove: move != nil || quantumMove != nil,
                    settings: settings,
                    priceService: priceService
                )
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    @ViewBuilder
    private func icon(_ move: VaultMove?, _ quantumMove: QuantumMove?) -> some View {
        if let move {
            VaultMoveIcon(move: move)
        } else if let quantumMove {
            // The vault's move marks: a lock going in, an open one coming out.
            LedgerRowIcon(glyph: quantumMove == .into ? .locked : .unlocked, tone: .quiet)
        } else {
            TransactionIcon(direction: transaction.type)
                .frame(width: LedgerRowMetrics.iconSize, height: LedgerRowMetrics.iconSize)
        }
    }

    private func titleText(_ title: String, lineLimit: Int) -> some View {
        Text(title)
            .font(.body.weight(.medium))
            .lineLimit(lineLimit)
    }

    private func rowAccessibilityLabel(
        for transaction: WalletTransaction,
        title: String,
        relativeDate: String,
        isOwnMove: Bool
    ) -> String {
        [
            title,
            formatAmount(transaction, isOwnMove: isOwnMove),
            transaction.status == .completed ? "confirmed" : transaction.displayStatusText.lowercased(),
            relativeDate,
        ]
        .compactMap { $0 }
        .joined(separator: ", ")
    }

    private func formatAmount(_ transaction: WalletTransaction, isOwnMove: Bool) -> String {
        if settings.hideBalances { return AmountFormatter.hiddenRowAmountAccessibility }
        let value = AmountFormatter.displayLedgerAmount(
            amountSats: transaction.amount,
            preferredPrimary: settings.homeBalancePrimary,
            showFiat: settings.showFiatBalance,
            btcPrice: priceService.btcPriceUSD,
            currencyCode: settings.bitcoinPriceCurrency,
            useBitcoinSymbol: settings.useBitcoinSymbol
        ).primary
        guard !transaction.isUnsettled, !isOwnMove else { return value }
        return transaction.type == .incoming ? "+\(value)" : value
    }

    // MARK: - Relative date

    private static let shortTimeFormatter: DateFormatter = {
        let f = DateFormatter()
        f.dateStyle = .none
        f.timeStyle = .short
        return f
    }()

    private static let sameYearDateFormatter: DateFormatter = {
        let f = DateFormatter()
        f.setLocalizedDateFormatFromTemplate("MMMd")
        return f
    }()

    private static let otherYearDateFormatter: DateFormatter = {
        let f = DateFormatter()
        f.setLocalizedDateFormatFromTemplate("MMMdyyyy")
        return f
    }()

    /// A two-digit year in every locale ("12/30/25", "25-12-30", "30.12.25"):
    /// `.short` gives some locales a four-digit year ("2025-12-30"), too wide
    /// for the title floor.
    private static let shortOtherYearDateFormatter: DateFormatter = {
        let f = DateFormatter()
        f.setLocalizedDateFormatFromTemplate("yyMd")
        return f
    }()

    /// Computes full and short relative dates in a single Calendar pass so
    /// scrolling large histories avoids repeated Date/Calendar lookups per row.
    static func formatRelativeDates(_ date: Date, now: Date = Date()) -> (full: String, short: String) {
        let delta = now.timeIntervalSince(date)
        if abs(delta) < 60 { return ("Now", "Now") }

        let calendar = Calendar.current
        // Fast path for dates clearly older than 2 days: skip same-day/yesterday Calendar work.
        if abs(delta) < 172_800 {
            if calendar.isDate(date, inSameDayAs: now) {
                if delta > 0, delta < 3600 {
                    let minutes = max(1, Int(delta / 60))
                    return ("\(minutes) min ago", "\(minutes)m")
                }
                let time = Self.shortTimeFormatter.string(from: date)
                return (time, time)
            }
            if let yesterday = calendar.date(byAdding: .day, value: -1, to: now),
               calendar.isDate(date, inSameDayAs: yesterday) {
                return ("Yesterday \(Self.shortTimeFormatter.string(from: date))", "Yesterday")
            }
        }
        let sameYear = calendar.component(.year, from: date) == calendar.component(.year, from: now)
        if sameYear {
            let formatted = Self.sameYearDateFormatter.string(from: date)
            return (formatted, formatted)
        }
        return (
            Self.otherYearDateFormatter.string(from: date),
            Self.shortOtherYearDateFormatter.string(from: date)
        )
    }

    /// A date ahead of the phone's clock (a payment made on a phone whose
    /// clock was wrong) reads as the time or date it carries, never "Now"
    /// until it comes.
    static func formatRelativeDate(_ date: Date, now: Date = Date()) -> String {
        formatRelativeDates(date, now: now).full
    }

    /// Shorter relative date used when a wide amount squeezes the title column.
    /// Compacts recent minutes ("59m"), drops the clock time for yesterday
    /// ("Yesterday"), and uses a compact numeric date for prior years so dates
    /// never truncate mid-word.
    static func formatShortRelativeDate(_ date: Date, now: Date = Date()) -> String {
        formatRelativeDates(date, now: now).short
    }

}
