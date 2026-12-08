import SwiftUI

// Shared trailing region for transaction rows on Home and History.
// Renders the configured primary amount plus its optional conversion —
// trailing-aligned.
// Amount styling is the ledger signal: received = green with a plus, sent =
// primary with no sign, pending = muted with no sign.
// No row badge. See DESIGN.md — The Received
// Amount Rule, The Quiet Pending Rule,
// The Fiat Sub-Amount Rule.
// Private mode shows the asterisks alone, with no sign, in the row's ink; the
// fiat line keeps its height without its value, so hiding never moves a row.
struct TransactionAmountColumn: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.cashuFonts) private var fonts

    let transaction: WalletTransaction
    /// The row is stacked (the accessibility sizes): the amount sits under
    /// the time, at the start, and scales down rather than being cut short.
    var isStacked = false
    /// A move to or from the wallet's own vault: neither received nor sent.
    var isOwnMove = false

    private var alignment: HorizontalAlignment { isStacked ? .leading : .trailing }

    @ObservedObject var settings: SettingsManager = .shared
    @ObservedObject var priceService: PriceService = .shared

    var body: some View {
        let display = amountDisplay
        return ZStack(alignment: Alignment(horizontal: alignment, vertical: .center)) {
            VStack(alignment: alignment, spacing: 2) {
                // The Row rung of the amount ladder. It carries tabular figures,
                // a single-line limit, and autoscale (`CashuTextRole.rowScaleFloor`)
                // without `.numericText` — see `CashuTextRole.amountRow`.
                // Pinned to the unscaled line box so autoscaling never shrinks
                // row height relative to neighbouring rows.
                Group {
                    if settings.hideBalances {
                        HiddenDigitsText(role: .amountRow)
                            .cashuText(.amountRow)
                    } else {
                        Text(amountSign + display.primary)
                            .cashuText(.amountRow)
                    }
                }
                .frame(height: CashuTextRole.amountRow.lineHeight(at: typeSize, fonts: fonts))
                .foregroundStyle(amountColor)

                // With fiat on, the line is there before the price is: when
                // the price lands, the amount above stays where it is and the
                // row keeps its height. A sub-cent amount keeps it too, so
                // its row matches the others.
                if settings.showFiatBalance || display.secondary != nil {
                    Text(settings.hideBalances ? AmountFormatter.hiddenDigits : (display.secondary ?? " "))
                        .font(.subheadline)
                        .monospacedDigit()
                        .lineLimit(1)
                        .minimumScaleFactor(CashuTextRole.rowScaleFloor)
                        .frame(height: ceil(CashuTypeScale.lineHeight(.subheadline, at: typeSize)))
                        .foregroundStyle(.secondary)
                        .opacity(settings.hideBalances || display.secondary == nil ? 0 : 1)
                        .accessibilityHidden(display.secondary == nil)
                }
            }
            .id(AmountColumnSwap(primary: settings.homeBalancePrimary, hidden: settings.hideBalances))
            .transition(.opacity)
        }
        .animation(swapAnimation, value: settings.homeBalancePrimary)
        .animation(swapAnimation, value: settings.hideBalances)
    }

    // Received value is the only green element in the row. Sent value stays
    // primary; a pending amount is muted. A move to or from the vault is
    // neither received nor sent: primary, never green.
    private var amountColor: Color {
        if transaction.isUnsettled { return .secondary }
        if isOwnMove { return .primary }
        return transaction.type == .incoming ? .green : .primary
    }

    // Only a confirmed receipt gets a sign. Sent, pending and vault rows stay
    // unsigned; direction remains explicit in the title.
    private var amountSign: String {
        transaction.status == .completed && transaction.type == .incoming && !isOwnMove ? "+" : ""
    }

    private var amountDisplay: AmountDisplayText {
        AmountFormatter.displayLedgerAmount(
            amountSats: transaction.amount,
            preferredPrimary: settings.homeBalancePrimary,
            showFiat: settings.showFiatBalance,
            btcPrice: priceService.btcPriceUSD,
            currencyCode: settings.bitcoinPriceCurrency,
            useBitcoinSymbol: settings.useBitcoinSymbol
        )
    }

    private var swapAnimation: Animation {
        reduceMotion ? FeltMotion.reducedFade : FeltMotion.flip
    }
}

/// Identity of a row's amount stack. A change to either half cross-fades the
/// whole stack, so bitcoin ↔ fiat and hiding share one quiet transition.
struct AmountColumnSwap: Hashable {
    let primary: AmountDisplayPrimary
    let hidden: Bool
}
