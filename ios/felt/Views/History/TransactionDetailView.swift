import ShrincsKit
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
    @ObservedObject private var espresso = EspressoChecks.shared
    @ObservedObject private var shrincs = ShrincsVaultController.shared

    @State private var contentHeight: CGFloat = 0
    /// How long a payment this wallet made usually waits for its block.
    @State private var expectedWait: TimeInterval?

    init(transaction: WalletTransaction) {
        self.seed = transaction
    }

    /// Live row from the wallet (or Liquid SHRINCS vault) when present; falls back to the open-time seed.
    private var transaction: WalletTransaction {
        walletManager.transactions.first { $0.id == seed.id }
            ?? shrincs.transactions.first { $0.id == seed.id }
            ?? seed
    }

    private var isShrincsTransaction: Bool {
        shrincs.isShrincsTransaction(transaction.id)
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
        .task(id: "espresso.\(seed.id).\(espressoNeedsLookUp)") {
            // Only for a vault's spend that is in a block and not yet found,
            // and only while its receipt is open: at most once a minute.
            while espressoNeedsLookUp, !Task.isCancelled {
                await espresso.lookUp()
                try? await Task.sleep(for: .seconds(EspressoChecks.interval))
            }
        }
        .task(id: "blockstream.\(seed.id)") {
            guard isShrincsTransaction else { return }
            await shrincs.refreshRecentBlocks()
            if shrincs.blockstreamSpendTxid(forTransaction: seed.id) != nil {
                await shrincs.lookUpBlockstreamCheck(forTransaction: seed.id)
            }
        }
        .task(id: seed.id) {
            guard !isShrincsTransaction, transaction.isUnsettled, transaction.type == .outgoing else { return }
            expectedWait = await walletManager.usualWait(forTransaction: transaction.id, fee: transaction.fee, sentAt: transaction.date)
        }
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
            }
            .padding(.top, heroSlotIsEmpty ? 16 : 0)

            // Where the payment stands, in place of Status and Date rows:
            // waiting beside the newest blocks, landing in place when its
            // block comes, and settled, its green block alone, once its block
            // has left the strip.
            BlockConfirmationCard(
                story: story,
                blocks: isShrincsTransaction ? shrincs.recentBlocks : walletManager.recentBlocks
            )
                .accessibilityIdentifier(transaction.isUnsettled ? "transaction-detail-pending" : "transaction-detail-status")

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
                if let explorerURL {
                    PaymentExplorerLink(
                        label: "View transaction in block explorer",
                        url: explorerURL,
                        layout: .history
                    )
                    .accessibilityIdentifier("transaction-detail-explorer")
                }
            }
            // No inset of its own: the rows' column already lines their
            // labels and glyphs up with the block card's words above.

            // A vault's payments: what Espresso's own list (Bitcoin PQSB) or
            // Blockstream's Liquid Esplora JSON (Liquid SHRINCS) says about the
            // vault, once its bitcoin is moving back out.
            if let espressoState {
                EspressoCheckSection(
                    state: espressoState,
                    isLooking: espresso.isLooking,
                    onLookAgain: { Task { await espresso.lookUp(force: true) } }
                )
            } else if let blockstreamState {
                BlockstreamCheckSection(
                    state: blockstreamState,
                    network: shrincs.state.network,
                    isLooking: shrincs.isLookingUpBlockstream,
                    onLookAgain: {
                        Task { await shrincs.lookUpBlockstreamCheck(forTransaction: transaction.id, force: true) }
                    }
                )
            }
        }
    }

    private var explorerURL: URL? {
        if isShrincsTransaction {
            return shrincs.state.network.explorerTransactionURL(txid: transaction.id)
        }
        return walletManager.network.transactionExplorerURL(txid: transaction.id)
    }

    private var blockstreamState: BlockstreamCheckState? {
        shrincs.blockstreamState(forTransaction: transaction.id)
    }

    /// Bitcoin's main network only: Espresso lists nothing else.
    private var espressoState: EspressoChecks.State? {
        guard walletManager.network == .bitcoin else { return nil }
        return espresso.state(forTransaction: transaction.id)
    }

    private var espressoNeedsLookUp: Bool {
        switch espressoState {
        case .looking?, .notListed?: true
        default: false
        }
    }

    /// The receipt's state lives in the block card under the amount; the
    /// settled green block there replaced the green check that stood here.
    private var heroSlot: some View { EmptyView() }

    /// The hero renders nothing, so the amount gets top breathing room
    /// instead of butting against the nav bar.
    private var heroSlotIsEmpty: Bool { true }

    private var story: BlockConfirmation.Story {
        .payment(BlockConfirmation.Payment(
            isIncoming: transaction.type == .incoming,
            sentAt: transaction.date,
            expectedWait: transaction.type == .outgoing ? expectedWait : nil,
            confirmedHeight: transaction.confirmedHeight,
            // A confirmed row always carries its block; if one ever does not,
            // its own date stands in so it still reads as settled.
            confirmedAt: transaction.confirmedAt ?? (transaction.status == .completed ? transaction.date : nil),
            amount: transaction.type == .incoming ? transaction.amount : nil
        ))
    }

    /// Detail rows as data. Status and Date are the block card's: its stage,
    /// and when it is due or when it settled. Address and Transaction ID are
    /// reference strings: the fixed first 8, last 6 cut, and a tap copies the
    /// whole value.
    private var detailRows: [(label: String, value: String, copyValue: String?)] {
        var rows: [(label: String, value: String, copyValue: String?)] = []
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
            } else if showFiat {
                // The price has not landed yet: its line is held, so the
                // block card and the rows under it stay put when it does.
                Text(verbatim: " ")
                    .cashuText(.bodyEmphasis)
                    .hidden()
                    .accessibilityHidden(true)
            }
        }
    }
}
