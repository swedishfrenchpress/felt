import SwiftUI

/// The Receive tab: a Bitcoin address ready to be paid, with no steps before it.
///
/// The QR and the address under it are the current receive address. Once a
/// payment to that address is seen on the network, its amount takes the QR's
/// place, in the same square, with Done returning to the Wallet tab; the tab
/// hands out a fresh address the next time it is opened.
struct ReceiveView: View {
    /// This tab is the one showing. The address is only watched while it is.
    var isSelected = true

    @EnvironmentObject var walletManager: WalletManager
    @EnvironmentObject var navigationManager: NavigationManager
    @ObservedObject private var settings = SettingsManager.shared
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase

    private enum ActiveSheet: Identifiable {
        case share
        case faucetFallback(SignetFaucetError)

        var id: String {
            switch self {
            case .share: "share"
            case .faucetFallback(let reason): "faucet-\(reason.id)"
            }
        }
    }

    @State private var activeSheet: ActiveSheet?
    /// Counts requests for a new address; each one turns the button's icon once.
    @State private var newAddressCount = 0
    /// The payment the takeover is showing was acknowledged with Done.
    @State private var dismissedPaymentID: String?
    /// When the tab last opened. On SHRINCSnet's one reused address, only a
    /// payment seen after this is new to the person looking.
    @State private var openedAt = Date()
    /// The payments the wallet knew of while the tab was away. On SHRINCSnet's
    /// one reused address, none of them is new to the person looking.
    @State private var knownPayments: Set<String> = []
    @State private var didCopy = false
    @State private var copiedResetTask: Task<Void, Never>?
    /// While the copy reading runs through the code and the address, when it started.
    @State private var readingStart: Date?
    @State private var readingEndTask: Task<Void, Never>?
    @State private var isOnScreen = false
    @State private var isRequestingFaucet = false
    @State private var faucetError: String?
    @State private var faucetTask: Task<Void, Never>?

    private static let pollInterval: Duration = .seconds(10)

    private var address: ReceiveAddress? { walletManager.receiveAddress }

    /// What the QR encodes and Share sends: the address, and nothing else. An
    /// address cannot ask for an amount; the payer decides what to send.
    private var payload: String { address?.address ?? "" }

    /// The payment seen arriving at the shown address, if any.
    private var incomingPayment: WalletTransaction? {
        guard let address else { return nil }
        // Every other wallet hands out a fresh address once one is paid, so a
        // payment to the shown address is always new. SHRINCSnet's wallet
        // keeps one address, so there only a payment that arrives while
        // Receive is open takes the screen; earlier ones are in History.
        return Self.arrivingPayment(
            in: walletManager.transactions, at: address.address,
            visit: walletManager.network == .shrincsnet ? Visit(openedAt: openedAt, knownPayments: knownPayments) : nil
        )
    }

    /// One opening of the tab, for a wallet that keeps one address.
    struct Visit {
        let openedAt: Date
        let knownPayments: Set<String>
    }

    /// The payment arriving at `address`. With a `visit`, only one the wallet
    /// did not know of when the tab opened. Its date is looked at as well, so
    /// a history that loads late is not taken for new payments.
    static func arrivingPayment(
        in transactions: [WalletTransaction], at address: String, visit: Visit?
    ) -> WalletTransaction? {
        transactions.first { payment in
            guard payment.type == .incoming, payment.address == address else { return false }
            guard let visit else { return true }
            return !visit.knownPayments.contains(payment.id)
                && payment.date >= visit.openedAt.addingTimeInterval(-reusedAddressSlack)
        }
    }

    /// How long before the tab opened a payment the wallet had not heard of
    /// may be dated and still be new: a sync's clock and the phone's can be a
    /// little apart.
    private static let reusedAddressSlack: TimeInterval = 30

    /// The payment the takeover shows: seen, and not yet acknowledged.
    private var shownPayment: WalletTransaction? {
        guard let payment = incomingPayment, payment.id != dismissedPaymentID else { return nil }
        return payment
    }

    private var showsPaymentFace: Bool {
        shownPayment != nil
    }

    /// The tab is the one on screen.
    private var isTabVisible: Bool {
        isSelected && isOnScreen
    }

    /// The address is asked about only while someone can be looking at it.
    private var isWatching: Bool {
        isTabVisible && scenePhase == .active
    }

    /// The address a payment would be confirmed on this screen for.
    private var watchedAddress: String? {
        isWatching ? address?.address : nil
    }

    private var title: String {
        guard let payment = shownPayment else { return "Receive" }
        return payment.displayTitle
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                // The QR and its address sit together, centred in the room
                // above the actions; they scroll only when large text or a
                // small screen leaves no room.
                GeometryReader { geometry in
                    let qrSize = max(160, min(280, geometry.size.width - 96, geometry.size.height - 184))
                    ScrollView {
                        VStack(spacing: 16) {
                            ZStack {
                                // A button, so the code answers the finger
                                // that copies it; and a new code fades into
                                // the old one's place, as its address does.
                                Button(action: copyAddress) {
                                    PaymentCodeCard(
                                        content: payload,
                                        size: qrSize,
                                        isLoading: address == nil,
                                        onCopy: copyAddress,
                                        onShare: { activeSheet = .share },
                                        readingStart: readingStart,
                                        readingGroups: readingGroups
                                    )
                                    .id(payload)
                                    .transition(.opacity)
                                }
                                .buttonStyle(PressableButtonStyle())
                                .animation(
                                    isTabVisible ? (reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade) : nil,
                                    value: payload
                                )
                                .scaleEffect(showsPaymentFace && !reduceMotion ? 0.96 : 1)
                                .blur(radius: showsPaymentFace && !reduceMotion ? 2 : 0)
                                .opacity(showsPaymentFace ? 0 : 1)
                                .animation(
                                    isTabVisible
                                        ? (reduceMotion
                                            ? FeltMotion.reducedFade
                                            : (showsPaymentFace ? FeltMotion.takeoverOut : FeltMotion.takeoverIn))
                                        : nil,
                                    value: showsPaymentFace
                                )
                                .allowsHitTesting(!showsPaymentFace)
                                .accessibilityHidden(showsPaymentFace)
                                .accessibilityIdentifier("receive-qr")

                                if let payment = shownPayment {
                                    // The payment's amount takes the QR's place,
                                    // in the same square, so nothing else moves.
                                    ReceivePaymentFace(
                                        status: payment.status == .completed
                                            ? .received(amount: payment.amount)
                                            : .pending(amount: payment.amount),
                                        useBitcoinSymbol: settings.useBitcoinSymbol,
                                        story: .payment(BlockConfirmation.Payment(
                                            isIncoming: true, sentAt: payment.date,
                                            expectedWait: nil, confirmedHeight: payment.confirmedHeight,
                                            confirmedAt: payment.confirmedAt, amount: payment.amount
                                        )),
                                        blocks: walletManager.recentBlocks
                                    )
                                    .frame(width: qrSize + 32, height: qrSize + 32)
                                    .transition(takeoverTransition)
                                }
                            }
                            .animation(
                                isTabVisible
                                    ? (reduceMotion
                                        ? FeltMotion.reducedFade
                                        : (showsPaymentFace ? FeltMotion.takeoverIn : FeltMotion.takeoverOut))
                                    : nil,
                                value: showsPaymentFace
                            )

                            addressBlock
                                // As wide as the code's card, so the address
                                // starts at the card's left edge.
                                .frame(width: qrSize + 32, alignment: .leading)
                                // A new address fades into the old one's
                                // place; the lines never move.
                                .animation(
                                    isTabVisible ? (reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade) : nil,
                                    value: address?.address
                                )
                        }
                        .padding(.horizontal, 16)
                        .padding(.top, 8)
                        .padding(.bottom, 20)
                        .frame(maxWidth: .infinity)
                        .frame(minHeight: geometry.size.height)
                    }
                    .scrollBounceBehavior(.basedOnSize)
                    .scrollIndicators(.hidden)
                    .clipped()
                }
                .clipped()

                actions
                    .padding(.horizontal)
                    .padding(.top, 12)
                    .padding(.bottom, 16)
            }
            .screenTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbarBackground(.hidden, for: .navigationBar)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    // One action, so one button: a new address takes the
                    // shown one's place. Gone while a payment is showing,
                    // where Done is the only thing left to do.
                    Button(action: useNewAddress) {
                        Image(systemName: "arrow.clockwise")
                            .symbolEffect(.rotate, value: newAddressCount)
                            .toolbarIconTapTarget()
                    }
                    .disabled(showsPaymentFace || address?.canUseNewAddress != true)
                    .opacity(showsPaymentFace ? 0 : 1)
                    .allowsHitTesting(!showsPaymentFace)
                    .accessibilityHidden(showsPaymentFace)
                    .animation(
                        isTabVisible ? (reduceMotion ? FeltMotion.reducedFade : FeltMotion.actionSwap) : nil,
                        value: showsPaymentFace
                    )
                    .accessibilityLabel("Use new address")
                    .accessibilityHint("Replaces the address with a new one")
                    .accessibilityIdentifier("receive-new-address")
                }
                .withoutSharedBackground()
            }
            .sheet(item: $activeSheet) { sheet in
                switch sheet {
                case .share:
                    ShareSheet(items: [payload])
                case .faucetFallback(let reason):
                    SignetFaucetFallbackSheet(
                        reason: reason,
                        address: payload,
                        onRetry: requestSignetBitcoin
                    )
                }
            }
        }
        .accessibilityIdentifier("receive-screen")
        .onAppear { isOnScreen = true }
        .onDisappear { isOnScreen = false }
        .onChange(of: isTabVisible, initial: true) { wasVisible, visible in
            // The first pass reports the tab as not yet showing; that is not
            // someone leaving it.
            if visible { tabDidOpen() } else if wasVisible { tabDidClose() }
        }
        .onChange(of: walletManager.transactions) {
            // Home tells the payments that come in while the tab is away.
            if !isTabVisible { rememberKnownPayments() }
        }
        .onChange(of: address?.address) {
            // A new address is not the one being read or funded.
            stopReading()
            resetFaucetState()
        }
        .onChange(of: walletManager.network) {
            resetFaucetState()
        }
        .onChange(of: showsPaymentFace) { _, showing in
            if showing {
                // Stop polling and dismiss any error immediately, while letting
                // the loading button fade out cleanly instead of snapping back
                // to idle text mid-transition.
                faucetTask?.cancel()
                faucetTask = nil
                faucetError = nil
                if case .faucetFallback = activeSheet { activeSheet = nil }
            } else {
                isRequestingFaucet = false
            }
        }
        .onChange(of: watchedAddress, initial: true) { _, watched in
            walletManager.watchedReceiveAddress = watched
        }
        .onChange(of: incomingPayment?.id) { old, new in
            // A payment was just seen on its way to the shown address.
            guard isWatching, new != nil, old == nil else { return }
            HapticFeedback.impact(.medium)
        }
        .onChange(of: incomingPayment?.status) { old, new in
            // The Receive tab confirms a payment it watched land.
            guard isWatching, new == .completed, old == .pending else { return }
            HapticFeedback.notification(.success)
        }
        .task(id: isWatching) {
            guard isWatching else { return }
            // While the address is on screen, ask about it alone, often.
            while !Task.isCancelled {
                try? await Task.sleep(for: Self.pollInterval)
                guard !Task.isCancelled else { return }
                await walletManager.pollReceiveAddress()
            }
        }
    }

    // MARK: - Address

    /// As long as a native SegWit address, which is what the wallet hands out.
    private static let addressPlaceholder = String(repeating: "0", count: 42)

    /// The address under the QR, whole, in groups of four.
    private var addressBlock: some View {
        Button(action: copyAddress) {
            // Until the address is known, a stand-in of the same shape
            // holds its two lines, so nothing moves when it lands.
            GroupedAddressText(address: address?.address ?? Self.addressPlaceholder, readingStart: readingStart)
                .opacity(address == nil ? 0 : 1)
                .id(address?.address)
                .transition(.opacity)
                .padding(.vertical, 12)
                .frame(minWidth: 44)
                .contentShape(Rectangle())
                .padding(.vertical, -12)
        }
        .buttonStyle(.plain)
        .frame(maxWidth: .infinity, alignment: .leading)
        .disabled(address == nil)
        .accessibilityLabel("Bitcoin address")
        .accessibilityValue(address?.address ?? "")
        .accessibilityHint("Copies the Bitcoin address")
        .accessibilityIdentifier("receive-address")
    }

    // MARK: - Actions

    /// Copy and Share while the QR is up, plus the Signet faucet on Signet.
    /// Once a payment shows, Done. On Signet, a hidden stand-in keeps the footer's
    /// height constant across the takeover so the QR square and address never drop.
    private var actions: some View {
        ZStack(alignment: .bottom) {
            if walletManager.network.isSignet {
                VStack(spacing: 12) {
                    InlineNotice(message: SignetFaucetError.unreachable.message, severity: .error)
                        .multilineTextAlignment(.center)
                    Button("Share") {}
                        .flatSheetSecondaryButton()
                    Button("Get test bitcoin") {}
                        .flatSheetSecondaryButton()
                }
                .hidden()
                .allowsHitTesting(false)
                .accessibilityHidden(true)
            }

            if showsPaymentFace {
                Button("Done", action: acknowledgePayment)
                    .flatSheetSecondaryButton()
                    .accessibilityIdentifier("receive-done")
                    .transition(.opacity)
            } else {
                VStack(spacing: 12) {
                    if walletManager.network.isSignet {
                        // Keep the error line reserved on Signet so a faucet error
                        // never shifts the buttons below it.
                        ZStack(alignment: .center) {
                            InlineNotice(message: SignetFaucetError.unreachable.message, severity: .error)
                                .multilineTextAlignment(.center)
                                .hidden()
                                .accessibilityHidden(true)
                            if let faucetError {
                                InlineNotice(message: faucetError, severity: .error)
                                    .multilineTextAlignment(.center)
                                    .transition(.opacity)
                                    .accessibilityIdentifier("receive-faucet-error")
                            }
                        }
                        .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.flip, value: faucetError)
                    }

                    HStack(spacing: 12) {
                        Button(action: copyAddress) {
                            // Both words keep their place, so the button never
                            // changes width as one gives way to the other. The old
                            // word blurs out quickly and the new one comes into focus
                            // a beat later; the reading above is the confirmation, so
                            // the word carries no check.
                            ZStack {
                                Text("Copy")
                                    .blur(radius: didCopy && !reduceMotion ? 2 : 0)
                                    .opacity(didCopy ? 0 : 1)
                                    .animation(labelAnimation(leaving: didCopy), value: didCopy)
                                Text("Copied")
                                    .blur(radius: !didCopy && !reduceMotion ? 2 : 0)
                                    .opacity(didCopy ? 1 : 0)
                                    .animation(labelAnimation(leaving: !didCopy), value: didCopy)
                            }
                        }
                        .flatSheetSecondaryButton()
                        .accessibilityLabel(didCopy ? "Copied" : "Copy")
                        .accessibilityHint("Copies the Bitcoin address")
                        .accessibilityIdentifier("receive-copy")

                        Button("Share") {
                            HapticFeedback.selection()
                            activeSheet = .share
                        }
                        .flatSheetSecondaryButton()
                        .accessibilityIdentifier("receive-share")
                    }
                    .disabled(address == nil)

                    if walletManager.network.isSignet {
                        Button(action: requestSignetBitcoin) {
                            LoadingButtonLabel(title: "Get test bitcoin", isLoading: isRequestingFaucet)
                        }
                        .flatSheetSecondaryButton()
                        .disabled(address == nil || isRequestingFaucet)
                        .accessibilityLabel("Get test bitcoin")
                        .accessibilityValue(isRequestingFaucet ? "In progress" : "")
                        .accessibilityHint("Requests test bitcoin from the \(walletManager.network.displayName) faucet to this address")
                        .accessibilityIdentifier("receive-faucet")
                    }
                }
                .transition(.opacity)
            }
        }
        .animation(
            isTabVisible ? (reduceMotion ? FeltMotion.reducedFade : FeltMotion.actionSwap) : nil,
            value: showsPaymentFace
        )
    }

    private var takeoverTransition: AnyTransition {
        guard isTabVisible else { return .identity }
        if reduceMotion { return .opacity }
        return .asymmetric(
            insertion: .opacity
                .combined(with: .scale(scale: 0.95))
                .combined(with: .materializeBlur(radius: 2))
                .animation(FeltMotion.takeoverIn),
            removal: .opacity
                .combined(with: .scale(scale: 0.96))
                .combined(with: .materializeBlur(radius: 2))
                .animation(FeltMotion.takeoverOut)
        )
    }

    private func labelAnimation(leaving: Bool) -> Animation {
        if reduceMotion { return FeltMotion.reducedFade }
        return leaving ? FeltMotion.labelOut : FeltMotion.labelIn
    }

    // MARK: - Behaviour

    private func tabDidOpen() {
        openedAt = Date()
        rememberKnownPayments()
        // Ready for a copy before one comes, so the first reading starts on time.
        HapticFeedback.prepareCopyReading()
        Task { await walletManager.loadReceiveAddress() }
    }

    private func tabDidClose() {
        resetFaucetState()
        // Leaving with a payment showing is acknowledging it, and the tab
        // hands out a fresh address the next time it is opened.
        guard let payment = shownPayment else { return }
        dismissedPaymentID = payment.id
        rememberKnownPayments()
        Task { await walletManager.loadReceiveAddress() }
    }

    private func rememberKnownPayments() {
        knownPayments = Set(walletManager.transactions.map(\.id))
    }

    private func requestSignetBitcoin() {
        let network = walletManager.network
        guard network.isSignet,
              let targetAddress = address?.address,
              !isRequestingFaucet else { return }

        HapticFeedback.selection()
        faucetError = nil
        isRequestingFaucet = true
        faucetTask?.cancel()
        faucetTask = Task { @MainActor in
            do {
                if network == .shrincsnet {
                    _ = try await ShrincsnetFaucetClient.shared.claim(address: targetAddress)
                } else {
                    _ = try await SignetFaucetClient.shared.claim(address: targetAddress)
                }
                guard !Task.isCancelled else { return }
                HapticFeedback.impact(.light)

                // Poll immediately and a few short beats later so the Receive
                // takeover appears as soon as Esplora indexes the broadcast.
                let delays: [Duration] = [.zero, .seconds(1.5), .seconds(3), .seconds(5)]
                for delay in delays {
                    if delay > .zero {
                        try? await Task.sleep(for: delay)
                    }
                    guard !Task.isCancelled, !showsPaymentFace else { return }
                    await walletManager.pollReceiveAddress()
                    if showsPaymentFace { return }
                }
                isRequestingFaucet = false
            } catch let error as SignetFaucetError {
                guard !Task.isCancelled else { return }
                HapticFeedback.notification(.error)
                isRequestingFaucet = false
                switch error {
                case .unreachable, .empty, .busy:
                    // The other faucets the sheet offers are Signet's;
                    // SHRINCSnet has only its own, so its failures are said
                    // in place.
                    if network == .signet {
                        activeSheet = .faucetFallback(error)
                    } else {
                        faucetError = error.message
                    }
                case .rateLimited, .refused, .invalidAddress:
                    faucetError = error.message
                }
            } catch {
                guard !Task.isCancelled else { return }
                HapticFeedback.notification(.error)
                isRequestingFaucet = false
                if network == .signet {
                    activeSheet = .faucetFallback(.unreachable)
                } else {
                    faucetError = SignetFaucetError.unreachable.message
                }
            }
        }
    }

    private func resetFaucetState() {
        faucetTask?.cancel()
        faucetTask = nil
        isRequestingFaucet = false
        faucetError = nil
        if case .faucetFallback = activeSheet { activeSheet = nil }
    }

    private func acknowledgePayment() {
        HapticFeedback.selection()
        guard shownPayment != nil else { return }
        // Leaving the tab runs `tabDidClose()` once `!isTabVisible`, which
        // dismisses the payment and loads the fresh address without running
        // offscreen reverse-takeover animations.
        navigationManager.openWallet()
    }

    private func useNewAddress() {
        HapticFeedback.selection()
        newAddressCount += 1
        Task { await walletManager.useNewAddress() }
    }

    /// How many groups the shown address is read in.
    private var readingGroups: Int {
        GroupedAddressText.groups(of: address?.address ?? "").count
    }

    /// Copies the full address. Share is what carries a requested amount. The
    /// copy reading confirms it: one pass through the code and the address,
    /// with a faint tick for each group (`FeltMotion.CopyReading`), and the
    /// Copy button says Copied.
    private func copyAddress() {
        guard let address else { return }
        UIPasteboard.general.string = address.address
        startReading()
        didCopy = true
        copiedResetTask?.cancel()
        copiedResetTask = Task { @MainActor in
            try? await Task.sleep(for: .seconds(1.5))
            guard !Task.isCancelled else { return }
            didCopy = false
        }
    }

    /// Runs the copy reading once. A copy while it is still running copies
    /// again but neither restarts it nor plays its ticks twice: a restart would
    /// snap half-open rows back to squares. Under Reduce Motion nothing is
    /// read, and one light tick stands for it.
    private func startReading() {
        guard readingStart == nil else { return }
        guard !reduceMotion, !IntegrationTestConfig.shouldDisableAnimations else {
            HapticFeedback.impact(.light)
            return
        }
        let groups = readingGroups
        HapticFeedback.copyReading(groups: groups)
        // The clock starts last, once everything else this tap does is done,
        // so the first frame of the reading is its first moment.
        readingStart = .now
        readingEndTask?.cancel()
        readingEndTask = Task { @MainActor in
            try? await Task.sleep(for: .seconds(FeltMotion.CopyReading.duration(groups: groups)))
            guard !Task.isCancelled else { return }
            readingStart = nil
        }
    }

    /// Stops a reading at once, for an address that has changed under it.
    private func stopReading() {
        readingEndTask?.cancel()
        readingStart = nil
    }
}

/// Where a payment to the shown address stands: seen on the network, or in a
/// block. The Receive tab and the receipt say it with the same words.
enum OnchainDepositStatus: Equatable {
    case pending(amount: UInt64)
    case received(amount: UInt64)

    var amount: UInt64 {
        switch self {
        case .pending(let amount), .received(let amount): amount
        }
    }

    /// The line under the amount.
    var progressLine: String {
        switch self {
        case .pending: "Pending"
        case .received: "Received"
        }
    }

    /// Spins while the wallet is waiting on the network.
    var showsProgress: Bool {
        if case .pending = self { return true }
        return false
    }
}

/// A payment seen arriving, in the QR's place: its amount, with the block
/// confirmation card under it, waiting beside the newest blocks. Where the
/// card does not fit the QR's square (the largest text sizes), the amount
/// keeps the plain "Pending" line instead.
struct ReceivePaymentFace: View {
    let status: OnchainDepositStatus
    let useBitcoinSymbol: Bool
    var story: BlockConfirmation.Story?
    var blocks: [ChainBlock] = []

    var body: some View {
        Group {
            if let story {
                ViewThatFits(in: .vertical) {
                    VStack(spacing: 10) {
                        amount
                        BlockConfirmationCard(story: story, blocks: blocks, compact: true)
                    }
                    plain
                }
            } else {
                plain
            }
        }
        .accessibilityIdentifier("receive-payment")
    }

    private var plain: some View {
        VStack(spacing: 4) {
            amount
            OnchainDepositProgress(status: status)
        }
        .accessibilityElement(children: .combine)
    }

    private var amount: some View {
        AmountLockup(
            parts: AmountFormatter.satsParts(status.amount, useBitcoinSymbol: useBitcoinSymbol),
            role: .amountConfirm,
            value: Double(status.amount)
        )
    }
}

/// What a seen payment is waiting on, under its amount: a spinning "Pending",
/// then "Received". Shared by the Receive tab and the receipt.
struct OnchainDepositProgress: View {
    let status: OnchainDepositStatus
    @ScaledMetric(relativeTo: .body) private var spinnerSize: CGFloat = 18
    @ScaledMetric(relativeTo: .body) private var spinnerGap: CGFloat = 7
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        let line = status.progressLine
        let indicatorSize = min(spinnerSize, 28)
        let gap = min(spinnerGap, 14)
        Text(line)
            .contentTransition(.opacity)
            // The spinner hangs left of the word, so the word stays centred
            // under the amount. Scaling the gap with Dynamic Type prevents the
            // spinner from touching the first letter at AX3/AX5.
            .overlay(alignment: .leading) {
                if status.showsProgress {
                    ProgressView()
                        .controlSize(.small)
                        .frame(width: indicatorSize, height: indicatorSize)
                        .offset(x: -(indicatorSize + gap))
                        .transition(.opacity)
                }
            }
            .font(.body)
            .foregroundStyle(.secondary)
            .multilineTextAlignment(.center)
            .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade, value: line)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(line)
            .onChange(of: line) { _, newValue in
                AccessibilityNotification.Announcement(newValue).post()
            }
    }
}

struct ShareSheet: UIViewControllerRepresentable {
    let items: [Any]

    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: items, applicationActivities: nil)
    }

    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}
