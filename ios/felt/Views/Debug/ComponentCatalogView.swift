import SwiftUI

/// Debug-only catalog of screens and faces that are hard to reach by hand: a
/// payment being received, the review with fees, a payment going out and how
/// it can end. Reachable only through `SHOW_COMPONENT_CATALOG=<page>`, and
/// compiled out of Release entirely.
///
/// Pages: `matrix`, `history-rows`, `receipt-received`, `receipt-receiving`,
/// `receipt-sent`, `receive-pending`, `receive-received`, `send-to`, `send-amount`, `send-review`,
/// `send-insufficient`, `send-fees-unavailable`, `send-sending`, `send-sent`,
/// `send-landing`, `send-landed`, `history`,
/// `send-failed`, `send-unconfirmed`, `fee-speeds`, `empty-wallet`,
/// `empty-history`, `empty-search`, `empty-filter`, `empty-send`, `theme`, `wrap-field`,
/// `wrap-field-full`, `wrap-field-half`, `wrap-field-faint`, `vault-row`,
/// `vault-intro`, `vault-moving-in`, `vault-protected`, `vault-opening`,
/// `vault-sending`, `vault-moving-out`, `vault-moved-out`, `vault-settled`,
/// `vault-espresso`, `vault-demo`, `settings`.
///
/// Every page can show data chosen to break it: `CATALOG_DATA=worst` (or
/// `empty`, `one`, `many`), or the picker at the bottom of the screen. See
/// `CatalogData`.
#if DEBUG
struct ComponentCatalogView: View {
    enum Page {
        case matrix
        case historyRows
        case history
        case settings
        case receipt(CatalogSamples.ReceiptKind)
        case receivePayment(received: Bool)
        case send(SendView.Preview)
        case feeSpeeds
        case empty(CatalogSamples.EmptyKind)
        case wrapField(strength: Double)
        case vault(VaultCatalogPage)
        case newestBlocks(NewestBlocksCatalogView.Mode)
        case sendEmpty
        case theme

        init(rawValue: String?) {
            if let rawValue, let vault = VaultCatalogPage(rawValue: rawValue) {
                self = .vault(vault)
                return
            }
            switch rawValue {
            case "history-rows": self = .historyRows
            case "history": self = .history
            case "settings": self = .settings
            case "receipt-received": self = .receipt(.received)
            case "receipt-receiving": self = .receipt(.receiving)
            case "receipt-sending": self = .receipt(.sending)
            case "receipt-landed": self = .receipt(.landed)
            case "receipt-sent": self = .receipt(.sent)
            case "receive-pending": self = .receivePayment(received: false)
            case "receive-received": self = .receivePayment(received: true)
            case "send-to": self = .send(.sendTo)
            case "send-amount": self = .send(.amount)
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
            case "empty-history": self = .empty(.history)
            case "empty-search": self = .empty(.search)
            case "empty-filter": self = .empty(.filter)
            case "empty-send": self = .sendEmpty
            case "theme": self = .theme
            default: self = .matrix
            }
        }
    }

    var page: Page = .matrix
    @EnvironmentObject private var walletManager: WalletManager
    @ObservedObject private var settings = SettingsManager.shared
    /// The data the page shows, flipped by the picker at the bottom.
    @ObservedObject private var catalogData = CatalogDataStore.shared

    var body: some View {
        content(catalogData.data)
            .background(CatalogDataPickerBridge())
    }

    /// The page with `data`. A page in a sheet keeps its sheet up and swaps
    /// what is in it; any other page is built again.
    @ViewBuilder
    private func content(_ data: CatalogData) -> some View {
        switch page {
        case .matrix:
            padded {
                noticeMatrix(data)
                bannerSection(data)
            }
            .id(data)
        case .wrapField(let strength):
            WrapFieldView(staticTime: 2.71, strength: strength)
                .ignoresSafeArea()
        case .vault(let vault):
            VaultCatalogView(page: vault, data: data)
                .id(data)
        case .newestBlocks(let mode):
            NewestBlocksCatalogView(mode: mode, data: data)
                .id(data)
        case .theme:
            NavigationStack { ThemeSettingsView() }
        case .sendEmpty:
            SendEmptyState()
                .frame(maxHeight: .infinity)
        case .empty(let kind):
            let state = CatalogSamples.emptyState(kind, data)
            NativeEmptyState(title: state.title, systemImage: state.systemImage, description: state.description)
                .id(data)
        case .historyRows:
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 0) {
                    ForEach(CatalogSamples.snapshot(for: data.sample).transactions) { transaction in
                        TransactionRowView(transaction: transaction) {}
                    }
                }
                .padding(16)
            }
            .id(data)
        case .history:
            NavigationStack {
                HistoryView()
            }
            .task(id: data) {
                walletManager.showActivityForPreview(CatalogSamples.snapshot(for: data.sample))
            }
        case .settings:
            NavigationStack {
                SettingsView()
            }
        case .receipt(let kind):
            Color.clear
                .sheet(isPresented: .constant(true)) {
                    TransactionDetailView(transaction: CatalogSamples.receipt(kind, data))
                        .environmentObject(walletManager)
                        .id(data)
                }
                .task(id: data) { walletManager.showRecentBlocksForPreview(CatalogSamples.receiptBlocks(data)) }
        case .receivePayment(let received):
            let sample = CatalogSamples.receivePayment(received: received, data)
            VStack(spacing: 24) {
                ReceivePaymentFace(
                    status: sample.status, useBitcoinSymbol: settings.useBitcoinSymbol,
                    story: .payment(sample.payment),
                    blocks: CatalogSamples.receiptBlocks(data)
                )
                    .frame(width: 312, height: 312)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .id(data)
        case .send(let preview):
            SendView(preview: preview, data: data)
                .environmentObject(walletManager)
                .environmentObject(NavigationManager(selectedTab: .send))
                .id(data)
                // A wallet with something in it, so the page is not all refusals.
                .task(id: data) { walletManager.showActivityForPreview(CatalogSamples.snapshot(for: data.sample)) }
        case .feeSpeeds:
            VStack {
                Spacer()
                FeeSpeedTiles(
                    selected: .normal,
                    fees: CatalogSamples.send(data).fees,
                    isLoading: false,
                    onSelect: { _ in }
                )
                .padding(.horizontal)
                .padding(.bottom, 16)
            }
            .id(data)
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

    private func noticeMatrix(_ data: CatalogData) -> some View {
        let messages = CatalogSamples.notices(data)
        return section("InlineNotice, the inline channel (never boxed)") {
            InlineNotice(message: messages.error, severity: .error)
            InlineNotice(message: messages.caution, severity: .caution)
            InlineNotice(message: MainWalletView.serverNoticeSpoken, severity: .info)
            InlineNotice(message: "Saved.", severity: .success)
        }
    }

    private func bannerSection(_ data: CatalogData) -> some View {
        let messages = CatalogSamples.notices(data)
        return section("ErrorBannerView, the floating channel, on .regularMaterial") {
            ErrorBannerView(message: messages.caution, severity: .caution)
            ErrorBannerView(message: messages.retry, severity: .error, retry: {})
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
    var data: CatalogData = .demo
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
            blocks = CatalogSamples.strip(data)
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

    /// A taproot address: the longest kind there is, 62 characters with no
    /// place to break.
    static let taprootAddress = "bc1p5cyxnuxmeuwuvkwfem96lqzszd02n6xdcjrs20cac6yqjjwudpxqkedrcr"

    /// A fee at the top of a fee spike: a large payment at 500 sat/vB.
    static let spikeFee: UInt64 = 4_180_000

    /// A block height years from now, one digit longer than today's.
    static let farTip: UInt32 = 1_234_567

    /// Three days: how long a payment with too low a fee can wait.
    static let stuck: TimeInterval = 3 * 86_400

    /// The first week of Bitcoin, and block 170, the first payment.
    static let genesisWeek = Date(timeIntervalSince1970: 1_231_731_025)

    enum ReceiptKind { case receiving, received, sending, sent, landed }

    /// The transaction a receipt page opens, with `data`.
    static func receipt(_ kind: ReceiptKind, _ data: CatalogData) -> WalletTransaction {
        let demo: WalletTransaction = switch kind {
        case .receiving: receiving
        case .received: received
        case .sending: sending
        case .sent: sent
        case .landed: landed
        }
        let incoming = demo.type == .incoming
        let pending = demo.status == .pending
        switch data {
        case .demo:
            return demo
        case .worst:
            return WalletTransaction(
                id: id(40), amount: incoming ? allTheBitcoin : (pending ? 546 : 1_234_567_890_123_456),
                type: demo.type, date: Date().addingTimeInterval(pending ? -30 : -86_400), status: demo.status,
                fee: incoming ? 0 : (pending ? 250_000 : spikeFee),
                address: incoming ? address : taprootAddress,
                confirmedHeight: pending ? nil : (kind == .landed ? farTip : farTip - 1),
                confirmedAt: pending ? nil : Date().addingTimeInterval(kind == .landed ? -240 : -86_400)
            )
        case .empty:
            // Every optional value missing: no address, no fee, no block.
            return WalletTransaction(
                id: id(41), amount: demo.amount, type: demo.type, date: demo.date, status: demo.status
            )
        case .one:
            return WalletTransaction(
                id: id(42), amount: incoming ? 1 : 546, type: demo.type,
                date: Date().addingTimeInterval(pending ? -60 : -900), status: demo.status,
                fee: incoming ? 0 : 110, address: address,
                confirmedHeight: pending ? nil : 978_928, confirmedAt: pending ? nil : Date().addingTimeInterval(-600)
            )
        case .many:
            // Waiting for days, or settled a million blocks ago.
            return WalletTransaction(
                id: id(43), amount: demo.amount, type: demo.type,
                date: pending ? Date().addingTimeInterval(-stuck) : genesisWeek, status: demo.status,
                fee: demo.fee, address: demo.address,
                confirmedHeight: pending ? nil : 170, confirmedAt: pending ? nil : genesisWeek
            )
        }
    }

    /// The newest blocks a receipt sees.
    static func receiptBlocks(_ data: CatalogData) -> [ChainBlock] {
        switch data {
        case .worst: blocks(tip: farTip)
        case .empty: []
        default: blocks()
        }
    }

    /// The newest blocks on the empty wallet.
    static func strip(_ data: CatalogData) -> [ChainBlock] {
        switch data {
        case .demo, .many: blocks()
        // Far in the future, from a server that has not answered for days.
        case .worst: blocks(tip: farTip, now: Date().addingTimeInterval(-stuck))
        case .empty: []
        case .one: [ChainBlock(height: 978_929, time: Date().addingTimeInterval(-60))]
        }
    }

    /// A payment arriving on the Receive tab.
    static func receivePayment(
        received: Bool, _ data: CatalogData
    ) -> (status: OnchainDepositStatus, payment: BlockConfirmation.Payment) {
        let amount: UInt64 = switch data {
        case .worst: allTheBitcoin
        case .one: 1
        default: 50_000
        }
        let sentAt = Date().addingTimeInterval(data == .many ? -stuck : -240)
        let height: UInt32 = data == .worst ? farTip : 978_929
        return (
            received ? .received(amount: amount) : .pending(amount: amount),
            BlockConfirmation.Payment(
                isIncoming: true, sentAt: sentAt, expectedWait: nil,
                confirmedHeight: received ? height : nil,
                confirmedAt: received ? Date().addingTimeInterval(-240) : nil,
                amount: amount
            )
        )
    }

    /// A payment on its way out, from the review to the sent screen.
    struct SendSample {
        var address = "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"
        var amount: UInt64 = 25_000
        var fees: [FeeSpeed: UInt64] = [.fast: 1_410, .normal: 705, .slow: 141]
        var sentAgo: TimeInterval = 4 * 60
    }

    static func send(_ data: CatalogData) -> SendSample {
        switch data {
        case .demo:
            SendSample()
        case .worst:
            // Everything there is, at the top of a fee spike, to the longest
            // kind of address.
            SendSample(
                address: taprootAddress, amount: allTheBitcoin - spikeFee,
                fees: [.fast: spikeFee, .normal: 1_254_000, .slow: 99_999]
            )
        case .empty:
            // No speed the balance can pay for.
            SendSample(fees: [:])
        case .one:
            // The least a payment can be, with the fast speed out of reach.
            SendSample(amount: 546, fees: [.normal: 220, .slow: 110])
        case .many:
            SendSample(sentAgo: stuck)
        }
    }

    /// The longest real messages, or the kind ones.
    static func notices(_ data: CatalogData) -> (error: String, caution: String, retry: String) {
        switch data {
        case .worst:
            (
                "Couldn't reach the device's secure storage. Unlock your device and try again.",
                BitcoinRequestError.wrongNetwork(address: .mainnet, wallet: .signet).message,
                WalletError.serverUnreachable.userFacingWalletMessage
            )
        default:
            ("Couldn't connect to this server", "Not a Bitcoin address", "iCloud is unavailable.")
        }
    }

    enum EmptyKind { case history, search, filter }

    static func emptyState(
        _ kind: EmptyKind, _ data: CatalogData
    ) -> (title: String, systemImage: String, description: String) {
        switch kind {
        case .history:
            ("No Activity Yet", "clock.arrow.circlepath", "Your first payment will show up here.")
        case .search:
            // A whole address pasted into search.
            ("No Results", "magnifyingglass",
             "No activity matches \"\(HistorySearch.echo(data == .worst ? taprootAddress : "coffee"))\".")
        case .filter:
            ("Nothing Here", "line.3.horizontal.decrease.circle", "No transactions match this filter.")
        }
    }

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
