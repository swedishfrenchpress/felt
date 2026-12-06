import SwiftUI

/// Debug-only catalog of screens and faces that are hard to reach by hand: a
/// payment being received, the review with fees, a payment going out and how
/// it can end. Reachable only through `SHOW_COMPONENT_CATALOG=<page>`, and
/// compiled out of Release entirely.
///
/// Pages: `matrix`, `history-rows`, `receipt-received`, `receipt-receiving`,
/// `receipt-sent`, `receive-pending`, `receive-received`, `send-review`,
/// `send-insufficient`, `send-fees-unavailable`, `send-sending`, `send-sent`,
/// `send-landing`, `send-landed`,
/// `send-failed`, `send-unconfirmed`, `fee-speeds`, `empty-wallet`,
/// `empty-history`, `empty-search`, `empty-filter`, `wrap-field`,
/// `wrap-field-full`, `wrap-field-half`, `wrap-field-faint`, `vault-row`,
/// `vault-intro`, `vault-moving-in`, `vault-protected`, `vault-opening`,
/// `vault-sending`, `vault-moving-out`, `vault-moved-out`, `vault-settled`,
/// `vault-demo`.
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
        case vault(VaultCatalogPage)
        case newestBlocks(NewestBlocksCatalogView.Mode)

        init(rawValue: String?) {
            if let rawValue, let vault = VaultCatalogPage(rawValue: rawValue) {
                self = .vault(vault)
                return
            }
            switch rawValue {
            case "history-rows": self = .historyRows
            case "receipt-received": self = .receipt(CatalogSamples.received)
            case "receipt-receiving": self = .receipt(CatalogSamples.receiving)
            case "receipt-sending": self = .receipt(CatalogSamples.sending)
            case "receipt-landed": self = .receipt(CatalogSamples.landed)
            case "receipt-sent": self = .receipt(CatalogSamples.sent)
            case "receive-pending": self = .receivePayment(.pending(amount: 50_000))
            case "receive-received": self = .receivePayment(.received(amount: 50_000))
            case "send-review": self = .send(.review)
            case "send-insufficient": self = .send(.insufficient)
            case "send-fees-unavailable": self = .send(.feesUnavailable)
            case "send-sending": self = .send(.sending)
            case "send-sent": self = .send(.sent)
            case "send-landing": self = .send(.landing)
            case "send-landed": self = .send(.landed)
            case "send-failed": self = .send(.failed)
            case "send-unconfirmed": self = .send(.unconfirmed)
            case "fee-speeds": self = .feeSpeeds
            case "wrap-field": self = .wrapField(strength: WrapFieldView.backgroundStrength)
            case "wrap-field-full": self = .wrapField(strength: 1)
            case "wrap-field-half": self = .wrapField(strength: 0.5)
            case "wrap-field-faint": self = .wrapField(strength: 0.2)
            case "empty-wallet": self = .newestBlocks(.steady)
            case "empty-wallet-loading": self = .newestBlocks(.loading)
            case "empty-wallet-live": self = .newestBlocks(.live)
            case "empty-wallet-burst": self = .newestBlocks(.burst)
            case "empty-wallet-regtest": self = .newestBlocks(.regtest)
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
        case .vault(let vault):
            VaultCatalogView(page: vault)
        case .newestBlocks(let mode):
            NewestBlocksCatalogView(mode: mode)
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
                .onAppear { walletManager.showRecentBlocksForPreview(CatalogSamples.blocks()) }
        case .receivePayment(let status):
            VStack(spacing: 24) {
                ReceivePaymentFace(
                    status: status, useBitcoinSymbol: settings.useBitcoinSymbol,
                    story: .payment(BlockConfirmation.Payment(
                        isIncoming: true, sentAt: Date().addingTimeInterval(-240), expectedWait: nil,
                        confirmedHeight: status == .received(amount: status.amount) ? 978_929 : nil,
                        confirmedAt: status == .received(amount: status.amount) ? Date().addingTimeInterval(-240) : nil,
                        amount: status.amount
                    )),
                    blocks: CatalogSamples.blocks()
                )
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
                message: MainWalletView.serverNoticeSpoken,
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

/// Home's empty state, the newest blocks, fed the way the server feeds it.
struct NewestBlocksCatalogView: View {
    enum Mode {
        /// Four blocks a few minutes apart.
        case steady
        /// No blocks for three seconds, as on first land before the first sync.
        case loading
        /// A block found every seven seconds, to watch it turn and move.
        case live
        /// Three blocks found at once after three seconds, as after the app
        /// was in the background.
        case burst
        /// A fresh Regtest chain: only its 2011 genesis block, then 101 mined at once.
        case regtest
    }

    let mode: Mode
    @State private var blocks: [ChainBlock] = []

    var body: some View {
        NewestBlocksStrip(blocks: blocks, network: mode == .regtest ? .regtest : .bitcoin)
            .padding(.horizontal, 24)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .task { await feed() }
    }

    private func feed() async {
        switch mode {
        case .steady:
            blocks = CatalogSamples.blocks()
        case .loading:
            try? await Task.sleep(for: .seconds(3))
            blocks = CatalogSamples.blocks()
        case .live:
            var tip: UInt32 = 978_929
            blocks = CatalogSamples.blocks(tip: tip)
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(7))
                tip += 1
                blocks = [ChainBlock(height: tip, time: Date())] + blocks
            }
        case .burst:
            blocks = CatalogSamples.blocks(tip: 999_999, now: Date().addingTimeInterval(-85 * 60))
            try? await Task.sleep(for: .seconds(3))
            blocks = [
                ChainBlock(height: 1_000_002, time: Date().addingTimeInterval(120)),
                ChainBlock(height: 1_000_001, time: Date().addingTimeInterval(-60)),
                ChainBlock(height: 1_000_000, time: Date().addingTimeInterval(-180)),
            ] + blocks
        case .regtest:
            blocks = [ChainBlock(height: 0, time: Date(timeIntervalSince1970: 1_296_688_602))]
            try? await Task.sleep(for: .seconds(3))
            blocks = (0...101).reversed().map { ChainBlock(height: UInt32($0), time: Date()) }
        }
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

    /// In the newest block of `blocks()`, so its card shows it in the strip.
    static let landed = WalletTransaction(
        id: "d" + txid.dropFirst(), amount: 47_800, type: .incoming,
        date: Date().addingTimeInterval(-900), status: .completed, address: address,
        confirmedHeight: 978_929, confirmedAt: Date().addingTimeInterval(-240)
    )

    /// The newest blocks of a made-up chain, a few minutes apart.
    static func blocks(tip: UInt32 = 978_929, now: Date = Date()) -> [ChainBlock] {
        [4, 15, 23, 31, 40, 52].enumerated().map { index, minutes in
            ChainBlock(height: tip - UInt32(index), time: now.addingTimeInterval(-Double(minutes) * 60))
        }
    }

    // MARK: Data for trying to break the screens

    /// Every bitcoin there will ever be, in satoshis: the largest amount any
    /// screen can be asked to show.
    static let allTheBitcoin: UInt64 = 2_099_999_997_690_000

    static func snapshot(for sample: IntegrationTestConfig.SampleActivity) -> WalletSnapshot {
        switch sample {
        case .demo: WalletSnapshot(balance: 125_000, transactions: rows)
        case .worst: WalletSnapshot(balance: allTheBitcoin, transactions: worstRows)
        case .empty: WalletSnapshot(balance: 0, transactions: [])
        case .one: WalletSnapshot(balance: 1, transactions: [oneSatoshi])
        case .huge: WalletSnapshot(balance: 123_456_789, transactions: hugeRows)
        }
    }

    private static func id(_ seed: Int) -> String {
        String(repeating: String(format: "%08x", seed &* 2_654_435_761 & 0xffff_ffff), count: 8)
    }

    /// The awkward values a real wallet can hold, spread over the first rows:
    /// the largest amount there is, a fee far larger than its payment, a
    /// single satoshi, the longest kind of address, an address that is
    /// missing, a block dated ahead of the clock and one from the first week
    /// of Bitcoin.
    static let worstRows: [WalletTransaction] = [
        WalletTransaction(
            id: id(1), amount: allTheBitcoin, type: .incoming,
            date: Date().addingTimeInterval(-30), status: .pending, address: address
        ),
        // Dust sent at a fee hundreds of times its size.
        WalletTransaction(
            id: id(2), amount: 546, type: .outgoing,
            date: Date().addingTimeInterval(-90), status: .pending, fee: 250_000,
            address: "bc1p5cyxnuxmeuwuvkwfem96lqzszd02n6xdcjrs20cac6yqjjwudpxqkedrcr"
        ),
        // A block's time can run up to two hours ahead of the clock.
        WalletTransaction(
            id: id(3), amount: 1, type: .incoming,
            date: Date().addingTimeInterval(5_400), status: .completed, address: address
        ),
        WalletTransaction(
            id: id(4), amount: 1_234_567_890_123_456, type: .outgoing,
            date: Date().addingTimeInterval(-86_400), status: .completed, fee: 0,
            address: "1BoatSLRHtKNngkdXEeobR76b53LETtpyT"
        ),
        WalletTransaction(
            id: id(5), amount: allTheBitcoin - 1, type: .outgoing, isSelfTransfer: true,
            date: Date().addingTimeInterval(-3 * 86_400), status: .completed, fee: 99_999_999, address: nil
        ),
        WalletTransaction(
            id: id(6), amount: 5_000_000_000, type: .incoming,
            date: Date(timeIntervalSince1970: 1_231_469_665), status: .completed,
            address: "3J98t1WpEZ73CNmQviecrnyiWrnqRhWNLy"
        ),
    ]

    static let oneSatoshi = WalletTransaction(
        id: id(7), amount: 1, type: .incoming,
        date: Date().addingTimeInterval(-60), status: .completed, address: address
    )

    /// Fifteen hundred payments over five years.
    static let hugeRows: [WalletTransaction] = (0..<1_500).map { index in
        WalletTransaction(
            id: id(100 + index),
            amount: UInt64(1_000 + (index * 7_919) % 9_000_000),
            type: index.isMultiple(of: 3) ? .outgoing : .incoming,
            date: Date().addingTimeInterval(-Double(index) * 105_000),
            status: index < 2 ? .pending : .completed,
            fee: index.isMultiple(of: 3) ? UInt64(141 + index % 900) : 0,
            address: address
        )
    }
}
#endif
