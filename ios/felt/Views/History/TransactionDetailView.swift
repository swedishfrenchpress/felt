import ShrincsKit
import SwiftUI

/// A transaction's receipt: status, amount, network fee (for a payment this
/// wallet made), date, the address and the transaction ID, with a way out to
/// the block explorer.
///
/// A move to or from the wallet's vault has a receipt of its own: the
/// vault's padlock in place of the block card, the vault named where an
/// address would be, and a row that opens the trip's other half in place
/// (DESIGN.md, Vault moves).
struct TransactionDetailView: View {
    @EnvironmentObject var walletManager: WalletManager
    /// Snapshot at open; [transaction] prefers the live wallet row so a
    /// payment that confirms while the receipt is up flips in place.
    private let seed: WalletTransaction
    @ObservedObject var settings = SettingsManager.shared
    @ObservedObject private var priceService = PriceService.shared
    @ObservedObject private var espresso = EspressoChecks.shared
    @ObservedObject private var vault = VaultManager.shared
    @ObservedObject private var shrincs = ShrincsVaultController.shared
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @State private var contentHeight: CGFloat = 0
    /// How long a payment this wallet made usually waits for its block.
    @State private var expectedWait: TimeInterval?
    /// The other half of a vault trip, once its row has opened it in place.
    @State private var shownID: String?

    init(transaction: WalletTransaction) {
        self.seed = transaction
    }

    /// Live row from the wallet (or the Liquid SHRINCS vault) when present;
    /// falls back to the open-time seed.
    private var transaction: WalletTransaction {
        let id = shownID ?? seed.id
        return walletManager.transactions.first { $0.id == id }
            ?? shrincs.transactions.first { $0.id == id }
            ?? seed
    }

    private var isShrincsTransaction: Bool {
        shrincs.isShrincsTransaction(transaction.id)
    }

    private var vaultMove: VaultMove? { vault.move(for: transaction) }

    var body: some View {
        let shown = transaction
        ActivityDetailSheet(
            title: shown.displayTitle(vaultMove: vaultMove),
            contentHeight: contentHeight,
            fitsContent: true
        ) {
            VStack(spacing: 16) {
                heroSlot
                // Overlapping, so a vault trip's two halves cross-fade in
                // place: in a stack both would be laid out for the fade and
                // the sheet would grow and shrink back. The two share one
                // layout, so a 2 pt blur while they pass keeps their numbers
                // from ghosting through each other; Reduce Motion keeps the
                // plain fade.
                ZStack(alignment: .top) {
                    Group {
                        if let vaultMove {
                            vaultReceipt(vaultMove)
                        } else {
                            receiptDetails
                        }
                    }
                    .id(shown.id)
                    .transition(reduceMotion ? .opacity : .modifier(active: BlurFade(hidden: true), identity: BlurFade(hidden: false)))
                }
            }
            .padding(.horizontal)
            .padding(.bottom, 16)
            .contentFitMeasured { contentHeight = $0 }
        }
        .accessibilityIdentifier("transaction-detail")
        .task(id: "espresso.\(shown.id).\(espressoNeedsLookUp)") {
            // Only for a vault's spend that is in a block and not yet found,
            // and only while its receipt is open: at most once a minute.
            while espressoNeedsLookUp, !Task.isCancelled {
                await espresso.lookUp()
                try? await Task.sleep(for: .seconds(EspressoChecks.interval))
            }
        }
        .task(id: "blockstream.\(shown.id)") {
            guard isShrincsTransaction else { return }
            await shrincs.refreshRecentBlocks()
            if shrincs.blockstreamSpendTxid(forTransaction: shown.id) != nil {
                await shrincs.lookUpBlockstreamCheck(forTransaction: shown.id)
            }
        }
        .task(id: shown.id) {
            let transaction = transaction
            guard !isShrincsTransaction, transaction.isUnsettled, transaction.type == .outgoing else { return }
            expectedWait = await walletManager.usualWait(forTransaction: transaction.id, fee: transaction.fee, sentAt: transaction.date)
        }
    }

    // MARK: - Subviews

    private var amountPair: some View {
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
    }

    private var receiptDetails: some View {
        VStack(spacing: 24) {
            amountPair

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
                        copyRow(row.label, value: row.value, copyValue: copyValue)
                    } else {
                        PaymentMetadataRow(label: row.label, value: row.value, layout: .history)
                    }
                }
                explorerLink
            }
            // No inset of its own: the rows' column already lines their
            // labels and glyphs up with the block card's words above.

            espressoSection
        }
    }

    @ViewBuilder
    private var explorerLink: some View {
        if let explorerURL {
            PaymentExplorerLink(
                label: "View transaction in block explorer",
                url: explorerURL,
                layout: .history
            )
            .accessibilityIdentifier("transaction-detail-explorer")
        }
    }

    /// A vault's payments: what Espresso's own list (Bitcoin PQSB) or
    /// Blockstream's Liquid Esplora (Liquid SHRINCS) says about the vault,
    /// once its bitcoin is moving back out.
    @ViewBuilder
    private var espressoSection: some View {
        if let espressoState {
            EspressoCheckSection(
                state: espressoState,
                isLooking: espresso.isLooking,
                onLookAgain: { Task { await espresso.lookUp(force: true) } }
            )
        } else if let timeline = shrincs.timeline(forTransaction: transaction.id) {
            // A move felt watched: the same timeline it showed, folded, with
            // each step's time.
            ShrincsMoveTimelineCard(
                timeline: timeline,
                check: blockstreamCheck(blockstreamState),
                isLive: false
            )
        } else if let blockstreamState {
            // A move felt did not watch, or the payment into the vault: the
            // same rail, built from Blockstream's record, with no times.
            let check = blockstreamCheck(blockstreamState)
            ShrincsMoveTimelineCard(
                timeline: .record(txid: check?.txid ?? transaction.id, state: blockstreamState, network: shrincs.state.network),
                check: check,
                blockstreamUnreachable: { if case .unreachable = blockstreamState { true } else { false } }(),
                isLive: false,
                isLooking: shrincs.isLookingUpBlockstream,
                onLookAgain: {
                    Task { await shrincs.lookUpBlockstreamCheck(forTransaction: transaction.id, force: true) }
                }
            )
        }
    }

    private var explorerURL: URL? {
        if isShrincsTransaction {
            return shrincs.state.network.explorerTransactionURL(txid: transaction.id)
        }
        return walletManager.network.transactionExplorerURL(txid: transaction.id)
    }

    private func blockstreamCheck(_ state: BlockstreamCheckState?) -> BlockstreamEsploraCheck? {
        if case .checked(let check) = state { return check }
        return nil
    }

    private var blockstreamState: BlockstreamCheckState? {
        shrincs.blockstreamState(forTransaction: transaction.id)
    }

    private func copyRow(_ label: String, value: String, copyValue: String) -> some View {
        PaymentMetadataRow(label: label, value: value, layout: .history,
                           symbol: "doc.on.doc", hint: "Copies the \(label == "SideSwap order" ? "SideSwap order ID" : label.lowercased()) to clipboard") {
            UIPasteboard.general.string = copyValue
            HapticFeedback.notification(.success)
            ConfirmationToast.show(copyConfirmationMessage(for: label))
        }
    }

    // MARK: - Vault moves

    /// A move to or from the vault: the padlock, shut or open, and what it
    /// says; the vault named; the other half a tap away; and on the way out,
    /// what went in, what the vault's spend cost and what came back.
    private func vaultReceipt(_ move: VaultMove) -> some View {
        let words = vaultWords(move)
        return VStack(spacing: 24) {
            amountPair

            VStack(spacing: 24) {
                VaultReceiptGrid(open: !move.isInto, settled: transaction.status == .completed)
                VStack(spacing: 4) {
                    Text(words.title)
                        .cashuText(.title3)
                        .fontWeight(.semibold)
                        .multilineTextAlignment(.center)
                        .contentTransition(.opacity)
                    Text(words.detail)
                        .font(.subheadline)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                        .fixedSize(horizontal: false, vertical: true)
                        .contentTransition(.opacity)
                }
                .frame(maxWidth: .infinity)
                // As the block card's words: a quiet fade when the move
                // lands, and the new stage spoken.
                .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade, value: words.title)
                .onChange(of: words.title) { _, new in
                    AccessibilityNotification.Announcement(new).post()
                }
            }
            .padding(.vertical, 8)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel("\(words.title). \(words.detail)")
            .accessibilityIdentifier("vault-move-status")

            VStack(spacing: 0) {
                if move.isInto {
                    vaultIntoRows(move.trip)
                } else {
                    vaultOutRows(move.trip)
                }
                explorerLink
            }

            espressoSection
        }
    }

    @ViewBuilder
    private func vaultIntoRows(_ trip: VaultTrip) -> some View {
        PaymentMetadataRow(label: "To", value: "Quantum vault", layout: .history)
        PaymentMetadataRow(label: "Strength", value: "Level \(trip.level.rawValue)", layout: .history)
        if transaction.fee > 0 {
            PaymentMetadataRow(label: "Network fee", value: sats(transaction.fee), layout: .history)
        }
        if let back = other(trip.spendID) {
            otherHalfRow("Moved back out", back, hint: "Opens the payment that moved it back out")
        }
        if let address = transaction.address {
            copyRow("Vault address", value: OpaqueString.middleTruncated(address), copyValue: address)
        }
        copyRow("Transaction ID", value: OpaqueString.middleTruncated(transaction.id), copyValue: transaction.id)
    }

    @ViewBuilder
    private func vaultOutRows(_ trip: VaultTrip) -> some View {
        if let moveIn = other(trip.fundingID) {
            otherHalfRow("Moved in", moveIn, hint: "Opens the payment that moved it in")
        } else {
            PaymentMetadataRow(label: "The vault held", value: sats(trip.held), layout: .history)
        }
        // The vault's spend paid its own fee: what it held, less what came back.
        if trip.held > transaction.amount {
            PaymentMetadataRow(label: "Network fee", value: sats(trip.held - transaction.amount), layout: .history)
        }
        PaymentDetailPair(label: "Back in your wallet") {
            Text(sats(transaction.amount)).fontWeight(.semibold)
        }
        .paymentDetailRow(layout: .history, isInteractive: false)
        .accessibilityElement(children: .combine)
        Text("Opening the vault takes a payment about seven times the size of an ordinary one, so moving back costs more.")
            .font(.footnote)
            .foregroundStyle(.secondary)
            .frame(maxWidth: .infinity, alignment: .leading)
            .fixedSize(horizontal: false, vertical: true)
            .padding(.bottom, 16)
        PaymentMetadataRow(label: "From", value: "Quantum vault", layout: .history)
        if let address = transaction.address {
            copyRow("Your address", value: OpaqueString.middleTruncated(address), copyValue: address)
        }
        copyRow("Transaction ID", value: OpaqueString.middleTruncated(transaction.id), copyValue: transaction.id)
    }

    /// The trip's other half, when the wallet has it.
    private func other(_ id: String?) -> WalletTransaction? {
        id.flatMap { id in walletManager.transactions.first { $0.id == id } }
    }

    /// A row naming the trip's other half, its amount and when; a tap shows
    /// that receipt in this sheet, cross-faded, its padlock lighting again.
    private func otherHalfRow(_ label: String, _ other: WalletTransaction, hint: String) -> some View {
        let when = Self.phrase(other.date)
        return PaymentMetadataRow(label: label, value: "\(sats(other.amount)), \(when)", layout: .history,
                                  symbol: nil, hint: hint) {
            HapticFeedback.selection()
            withAnimation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade) {
                shownID = other.id
            }
        }
    }

    /// The words under the padlock: where the move stands, and its blocks.
    private func vaultWords(_ move: VaultMove) -> (title: String, detail: String) {
        guard transaction.status == .completed, let height = transaction.confirmedHeight else {
            return move.isInto
                ? ("Waiting for a block", "Protected once it is in a block.")
                : ("Waiting for a block", "Back in your wallet once it is in a block.")
        }
        let block = "block \(BlockConfirmation.height(height))"
        let when = Self.phrase(transaction.confirmedAt ?? transaction.date)
        switch move {
        case .into(let trip):
            if let out = other(trip.spendID) {
                if let outHeight = out.confirmedHeight {
                    return ("In the vault", "From \(block) to block \(BlockConfirmation.height(outHeight)).")
                }
                return ("In the vault", "Locked in \(block). Moving back out now.")
            }
            return ("In the vault", "Locked in \(block), \(when).")
        case .outOf:
            return ("Back in your wallet", "Opened in \(block), \(when).")
        }
    }

    /// A row's time as it reads inside a sentence: "7 min ago", "just now",
    /// "yesterday 10:42 PM".
    static func phrase(_ date: Date, now: Date = Date()) -> String {
        let time = TransactionRowView.formatRelativeDate(date, now: now)
        if time == "Now" { return "just now" }
        if time.hasPrefix("Yesterday") { return "y" + time.dropFirst() }
        return time
    }

    private func sats(_ amount: UInt64) -> String {
        AmountFormatter.sats(amount, useBitcoinSymbol: settings.useBitcoinSymbol)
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
            rows.append(("Network fee", sats(transaction.fee), nil))
        }
        if let address = transaction.address {
            rows.append(("Address", OpaqueString.middleTruncated(address), address))
        }
        rows.append(("Transaction ID", OpaqueString.middleTruncated(transaction.id), transaction.id))
        // A Liquid vault move out keeps SideSwap's order with it: its
        // support asks for it, and the open order is cleared once paid out.
        if isShrincsTransaction, let orderId = shrincs.timeline(forTransaction: transaction.id)?.sideSwapOrderId {
            rows.append(("SideSwap order", OpaqueString.middleTruncated(orderId), orderId))
        }
        return rows
    }

    private func copyConfirmationMessage(for label: String) -> String {
        switch label {
        case "Address", "Vault address", "Your address": return "Copied Bitcoin address"
        case "Transaction ID": return "Copied transaction ID"
        case "SideSwap order": return "Copied SideSwap order ID"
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
