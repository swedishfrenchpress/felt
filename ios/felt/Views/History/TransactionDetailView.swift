import SwiftUI

/// A transaction's receipt: status, amount, network fee (for a payment this
/// wallet made), date, the address and the transaction ID, with a way out to
/// the block explorer.
struct TransactionDetailView: View {
    @EnvironmentObject var walletManager: WalletManager
    /// Snapshot at open; [transaction] prefers the live wallet row so a
    /// payment that confirms while the receipt is up flips in place.
    private let seed: WalletTransaction
    @ObservedObject var settings = SettingsManager.shared
    @ObservedObject private var priceService = PriceService.shared

    @State private var contentHeight: CGFloat = 0

    init(transaction: WalletTransaction) {
        self.seed = transaction
    }

    /// Live row from the wallet when present; falls back to the open-time seed.
    private var transaction: WalletTransaction {
        walletManager.transactions.first { $0.id == seed.id } ?? seed
    }

    var body: some View {
        ActivityDetailSheet(
            title: transaction.displayTitle,
            contentHeight: contentHeight,
            fitsContent: true
        ) {
            VStack(spacing: 16) {
                heroSlot
                receiptDetails
            }
            .padding(.horizontal)
            .padding(.bottom, 16)
            .contentFitMeasured { contentHeight = $0 }
        }
        .accessibilityIdentifier("transaction-detail")
    }

    // MARK: - Subviews

    private var receiptDetails: some View {
        VStack(spacing: 24) {
            // Receipt amounts use the same primary/secondary ordering
            // as Home and History. The glyph above carries state colour.
            VStack(spacing: 4) {
                TransactionReceiptAmountPair(
                    transaction: transaction,
                    role: .amountConfirm,
                    preferredPrimary: settings.homeBalancePrimary,
                    showFiat: settings.showFiatBalance,
                    btcPrice: priceService.btcPriceUSD,
                    currencyCode: settings.bitcoinPriceCurrency,
                    useBitcoinSymbol: settings.useBitcoinSymbol
                )
                // A payment on its way in says what it is waiting on under
                // its amount, as the Receive tab does, in place of a Status row.
                if transaction.isPendingIncoming {
                    OnchainDepositProgress(status: .pending(amount: transaction.amount))
                        .accessibilityIdentifier("transaction-detail-pending")
                }
            }
            .padding(.top, heroSlotIsEmpty ? 16 : 0)

            // Detail rows on canvas, led by Status + Date. Type is omitted:
            // the title names it.
            VStack(spacing: 0) {
                ForEach(Array(detailRows.enumerated()), id: \.offset) { _, row in
                    if let copyValue = row.copyValue {
                        PaymentMetadataRow(label: row.label, value: row.value, layout: .history,
                                           symbol: "doc.on.doc", hint: "Copies the \(row.label.lowercased()) to clipboard") {
                            UIPasteboard.general.string = copyValue
                            HapticFeedback.notification(.success)
                            ConfirmationToast.show(copyConfirmationMessage(for: row.label))
                        }
                    } else {
                        PaymentMetadataRow(label: row.label, value: row.value, layout: .history)
                    }
                }
                if let explorerURL = walletManager.network.transactionExplorerURL(txid: transaction.id) {
                    PaymentExplorerLink(
                        label: "View transaction in block explorer",
                        url: explorerURL,
                        layout: .history
                    )
                    .accessibilityIdentifier("transaction-detail-explorer")
                }
            }
            .padding(.horizontal, 4)
        }
    }

    /// The hero above the amount: a green check once the transaction is in a
    /// block. A pending one shows nothing here.
    @ViewBuilder
    private var heroSlot: some View {
        if transaction.status == .completed {
            // Static glyph, no bounce: this is a record re-opened often, not
            // the moment the payment landed (DESIGN.md §6).
            Image(systemName: "checkmark.circle.fill")
                .font(.statusGlyph)
                .foregroundStyle(.green)
                .padding(.top, 16)
                .accessibilityLabel("Confirmed")
        }
    }

    /// True when the hero renders nothing, so the amount gets top breathing
    /// room instead of butting against the nav bar.
    private var heroSlotIsEmpty: Bool {
        transaction.isUnsettled
    }

    /// Detail rows as data, led by Status and Date. Address and Transaction ID
    /// are reference strings: the fixed first 8, last 6 cut, and a tap copies
    /// the whole value.
    private var detailRows: [(label: String, value: String, copyValue: String?)] {
        var rows: [(label: String, value: String, copyValue: String?)] = []
        // A payment on its way in says "Pending" under its amount instead.
        if !transaction.isPendingIncoming {
            rows.append(("Status", transaction.displayStatusText, nil))
        }
        rows.append(("Date", transaction.date.formatted(date: .abbreviated, time: .shortened), nil))
        if transaction.type == .outgoing, transaction.fee > 0 {
            rows.append((
                "Network fee",
                AmountFormatter.sats(transaction.fee, useBitcoinSymbol: settings.useBitcoinSymbol),
                nil
            ))
        }
        if let address = transaction.address {
            rows.append(("Address", OpaqueString.middleTruncated(address), address))
        }
        rows.append(("Transaction ID", OpaqueString.middleTruncated(transaction.id), transaction.id))
        return rows
    }

    private func copyConfirmationMessage(for label: String) -> String {
        switch label {
        case "Address": return "Copied Bitcoin address"
        case "Transaction ID": return "Copied transaction ID"
        default: return "Copied \(label.lowercased())"
        }
    }
}

/// A receipt follows the same amount hierarchy selected from the Home balance.
/// It remains a static display rather than an independent entry-mode control.
struct TransactionReceiptAmountPair: View {
    let transaction: WalletTransaction
    let role: CashuTextRole
    let preferredPrimary: AmountDisplayPrimary
    let showFiat: Bool
    let btcPrice: Double?
    let currencyCode: String
    let useBitcoinSymbol: Bool

    static func display(
        transaction: WalletTransaction,
        preferredPrimary: AmountDisplayPrimary,
        showFiat: Bool,
        btcPrice: Double?,
        currencyCode: String,
        useBitcoinSymbol: Bool
    ) -> AmountDisplayText {
        AmountFormatter.displayLedgerAmount(
            amountSats: transaction.amount,
            preferredPrimary: preferredPrimary,
            showFiat: showFiat,
            btcPrice: btcPrice,
            currencyCode: currencyCode,
            useBitcoinSymbol: useBitcoinSymbol
        )
    }

    private var amountDisplay: AmountDisplayText {
        Self.display(
            transaction: transaction,
            preferredPrimary: preferredPrimary,
            showFiat: showFiat,
            btcPrice: btcPrice,
            currencyCode: currencyCode,
            useBitcoinSymbol: useBitcoinSymbol
        )
    }

    var body: some View {
        let display = amountDisplay
        VStack(spacing: AmountPairMetrics.spacing) {
            AmountLockup(
                parts: display.primaryParts,
                role: role,
                value: Double(transaction.amount),
                accessibilityPrefix: "Amount"
            )

            if let secondary = display.secondary {
                Text(secondary)
                    .cashuText(.bodyEmphasis)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
                    .accessibilityLabel("Alternate amount: \(secondary)")
            }
        }
    }
}
