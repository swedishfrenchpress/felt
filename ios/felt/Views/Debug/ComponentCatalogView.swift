import SwiftUI

/// Debug-only catalog of screens and faces that are hard to reach by hand: a
/// payment being received, the review with fees, a payment going out and how
/// it can end. Reachable only through `SHOW_COMPONENT_CATALOG=<page>`, and
/// compiled out of Release entirely.
///
/// Pages: `matrix`, `history-rows`, `receipt-received`, `receipt-receiving`,
/// `receipt-sent`, `receive-pending`, `receive-received`, `send-review`,
/// `send-insufficient`, `send-fees-unavailable`, `send-sending`, `send-sent`,
/// `send-failed`, `send-unconfirmed`, `fee-speeds`, `empty-wallet`,
/// `empty-history`, `empty-search`, `empty-filter`, `wrap-field`,
/// `wrap-field-full`, `wrap-field-half`, `wrap-field-faint`.
#if DEBUG
struct ComponentCatalogView: View {
    enum Page {
        case matrix
        case historyRows
        case receipt(WalletTransaction)
        case receivePayment(OnchainDepositStatus)
        case send(SendSheet.Preview)
        case feeSpeeds
        case empty(title: String, systemImage: String, artwork: Artwork, description: String)
        case wrapField(strength: Double)

        init(rawValue: String?) {
            switch rawValue {
            case "history-rows": self = .historyRows
            case "receipt-received": self = .receipt(CatalogSamples.received)
            case "receipt-receiving": self = .receipt(CatalogSamples.receiving)
            case "receipt-sent": self = .receipt(CatalogSamples.sent)
            case "receive-pending": self = .receivePayment(.pending(amount: 50_000))
            case "receive-received": self = .receivePayment(.received(amount: 50_000))
            case "send-review": self = .send(.review)
            case "send-insufficient": self = .send(.insufficient)
            case "send-fees-unavailable": self = .send(.feesUnavailable)
            case "send-sending": self = .send(.sending)
            case "send-sent": self = .send(.sent)
            case "send-failed": self = .send(.failed)
            case "send-unconfirmed": self = .send(.unconfirmed)
            case "fee-speeds": self = .feeSpeeds
            case "wrap-field": self = .wrapField(strength: WrapFieldView.backgroundStrength)
            case "wrap-field-full": self = .wrapField(strength: 1)
            case "wrap-field-half": self = .wrapField(strength: 0.5)
            case "wrap-field-faint": self = .wrapField(strength: 0.2)
            case "empty-wallet":
                self = .empty(
                    title: "No Activity Yet", systemImage: "tray", artwork: .ball,
                    description: "Your recent payments will show up here."
                )
            case "empty-history":
                self = .empty(
                    title: "No Activity Yet", systemImage: "clock.arrow.circlepath", artwork: .hourglass,
                    description: "Your first payment will show up here."
                )
            case "empty-search":
                self = .empty(
                    title: "No Results", systemImage: "magnifyingglass", artwork: .magnifier,
                    description: "No activity matches \"coffee\"."
                )
            case "empty-filter":
                self = .empty(
                    title: "Nothing Here", systemImage: "line.3.horizontal.decrease.circle", artwork: .pot,
                    description: "No transactions match this filter."
                )
            default: self = .matrix
            }
        }
    }

    var page: Page = .matrix
    @EnvironmentObject private var walletManager: WalletManager
    @ObservedObject private var settings = SettingsManager.shared

    var body: some View {
        switch page {
        case .matrix:
            padded {
                noticeMatrix
                bannerSection
            }
        case .wrapField(let strength):
            WrapFieldView(staticTime: 2.71, strength: strength)
                .ignoresSafeArea()
        case .empty(let title, let systemImage, let artwork, let description):
            NativeEmptyState(title: title, systemImage: systemImage, artwork: artwork, description: description)
        case .historyRows:
            padded {
                ForEach(CatalogSamples.rows) { transaction in
                    TransactionRowView(transaction: transaction) {}
                }
            }
        case .receipt(let transaction):
            Color.clear
                .sheet(isPresented: .constant(true)) {
                    TransactionDetailView(transaction: transaction)
                        .environmentObject(walletManager)
                }
        case .receivePayment(let status):
            VStack(spacing: 24) {
                ReceivePaymentFace(status: status, useBitcoinSymbol: settings.useBitcoinSymbol)
                    .frame(width: 312, height: 312)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        case .send(let preview):
            Color.clear
                .sheet(isPresented: .constant(true)) {
                    SendSheet(preview: preview)
                        .environmentObject(walletManager)
                }
        case .feeSpeeds:
            Color.clear
                .sheet(isPresented: .constant(true)) {
                    FeeSpeedPickerSheet(
                        selected: .normal,
                        fees: [.fast: 1_410, .normal: 705, .slow: 141],
                        onSelect: { _ in }
                    )
                }
        }
    }

    private func padded<Content: View>(@ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 20) {
            content()
            Spacer(minLength: 0)
        }
        .padding(16)
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    // MARK: - Shared contract

    private var noticeMatrix: some View {
        section("InlineNotice, the inline channel (never boxed)") {
            InlineNotice(message: "Couldn't connect to this server", severity: .error)
            InlineNotice(message: "Not a Bitcoin address", severity: .caution)
            InlineNotice(
                message: "Couldn't reach the server. Your balance may be out of date.",
                severity: .info
            )
            InlineNotice(message: "Saved.", severity: .success)
        }
    }

    private var bannerSection: some View {
        section("ErrorBannerView, the floating channel, on .regularMaterial") {
            ErrorBannerView(message: "Not a Bitcoin address", severity: .caution)
            ErrorBannerView(message: "iCloud is unavailable.", severity: .error, retry: {})
        }
    }

    @ViewBuilder
    private func section<Content: View>(
        _ label: String,
        @ViewBuilder content: () -> Content
    ) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(label)
                .font(.caption2)
                .foregroundStyle(.secondary)
            content()
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// Made-up transactions, one for each row the wallet can show.
enum CatalogSamples {
    private static let address = "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"
    private static let txid = "4a5e1e4baab89f3a32518a88c31bc87f618f76673e2cc77ab2127b7afdeda33b"

    static let receiving = WalletTransaction(
        id: txid, amount: 50_000, type: .incoming,
        date: Date().addingTimeInterval(-120), status: .pending, address: address
    )
    static let received = WalletTransaction(
        id: String(txid.reversed()), amount: 87_400, type: .incoming,
        date: Date().addingTimeInterval(-86_400), status: .completed, address: address
    )
    static let sending = WalletTransaction(
        id: "a" + txid.dropFirst(), amount: 12_400, type: .outgoing,
        date: Date().addingTimeInterval(-600), status: .pending, fee: 705, address: address
    )
    static let sent = WalletTransaction(
        id: "b" + txid.dropFirst(), amount: 21_000, type: .outgoing,
        date: Date().addingTimeInterval(-172_800), status: .completed, fee: 420, address: address
    )
    static let toYourself = WalletTransaction(
        id: "c" + txid.dropFirst(), amount: 30_000, type: .outgoing, isSelfTransfer: true,
        date: Date().addingTimeInterval(-259_200), status: .completed, fee: 282, address: address
    )

    static let rows = [receiving, sending, received, sent, toYourself]
}
#endif
