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

    let transaction: WalletTransaction
    /// The row is stacked (the accessibility sizes): the amount sits under
    /// the time, at the start, and scales down rather than being cut short.
    var isStacked = false

    private var alignment: HorizontalAlignment { isStacked ? .leading : .trailing }

    @ObservedObject var settings: SettingsManager = .shared
    @ObservedObject var priceService: PriceService = .shared

    var body: some View {
        let display = amountDisplay
        return ZStack(alignment: Alignment(horizontal: alignment, vertical: .center)) {
            VStack(alignment: alignment, spacing: 2) {
                // The Row rung of the amount ladder. It carries the tabular figures,
                // the line limit, the digit transition and the deliberate absence of
                // autoscale — see `CashuTextRole.amountRow`, which documents why
                // those last two cannot both be on.
                Group {
                    if settings.hideBalances {
                        HiddenDigitsText(role: .amountRow)
                            .cashuText(.amountRow)
                    } else if isStacked {
                        // No digit roll here: it can't share a Text with
                        // scaling (`CashuTextRole.amountRowFitted`).
                        Text(amountSign + display.primary)
                            .cashuText(.amountRowFitted)
                    } else {
                        Text(amountSign + display.primary)
                            .cashuAmount(.amountRow, value: Double(transaction.amount))
                    }
                }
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
                        .minimumScaleFactor(isStacked ? 0.5 : 1)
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
    // primary; a pending amount is muted.
    private var amountColor: Color {
        if transaction.isUnsettled { return .secondary }
        return transaction.type == .incoming ? .green : .primary
    }

    // Only a confirmed receipt gets a sign. Sent and pending rows stay
    // unsigned; direction remains explicit in the title.
    private var amountSign: String {
        transaction.status == .completed && transaction.type == .incoming ? "+" : ""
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
        reduceMotion ? CashuMotion.reducedFade : CashuMotion.flip
    }
}

/// Identity of a row's amount stack. A change to either half cross-fades the
/// whole stack, so bitcoin ↔ fiat and hiding share one quiet transition.
struct AmountColumnSwap: Hashable {
    let primary: AmountDisplayPrimary
    let hidden: Bool
}
