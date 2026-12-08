import SwiftUI

/// The Receive tab: a Bitcoin address ready to be paid, with no steps before it.
///
/// The QR and the address under it are the current receive address. Once a
/// payment to that address is seen on the network, its amount takes the QR's
/// place, in the same square, until it is dismissed; the tab hands out a fresh
/// address the next time it is opened.
struct ReceiveView: View {
    /// This tab is the one showing. The address is only watched while it is.
    var isSelected = true

    @EnvironmentObject var walletManager: WalletManager
    @ObservedObject private var settings = SettingsManager.shared
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase

    @State private var showsShareSheet = false
    /// Counts requests for a new address; each one turns the button's icon once.
    @State private var newAddressCount = 0
    /// The payment the takeover is showing was acknowledged with Done.
    @State private var dismissedPaymentID: String?
    @State private var didCopy = false
    @State private var copiedResetTask: Task<Void, Never>?
    /// While the copy reading runs through the code and the address, when it started.
    @State private var readingStart: Date?
    @State private var readingEndTask: Task<Void, Never>?
    @State private var isOnScreen = false

    private static let pollInterval: Duration = .seconds(10)

    private var address: ReceiveAddress? { walletManager.receiveAddress }

    /// What the QR encodes and Share sends: the address, and nothing else. An
    /// address cannot ask for an amount; the payer decides what to send.
    private var payload: String { address?.address ?? "" }

    /// The payment seen arriving at the shown address, if any.
    private var incomingPayment: WalletTransaction? {
        guard let address else { return nil }
        return walletManager.transactions.first {
            $0.type == .incoming && $0.address == address.address
        }
    }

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
                                        onShare: { showsShareSheet = true },
                                        readingStart: readingStart,
                                        readingGroups: readingGroups
                                    )
                                    .id(payload)
                                    .transition(.opacity)
                                }
                                .buttonStyle(PressableButtonStyle())
                                .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade, value: payload)
                                .opacity(showsPaymentFace ? 0 : 1)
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
                                    .opacity(showsPaymentFace ? 1 : 0)
                                    .accessibilityHidden(!showsPaymentFace)
                                }
                            }
                            .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade, value: showsPaymentFace)

                            addressBlock
                                // As wide as the code's card, so the address
                                // starts at the card's left edge.
                                .frame(width: qrSize + 32, alignment: .leading)
                                // A new address fades into the old one's
                                // place; the lines never move.
                                .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade, value: address?.address)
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
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbarBackground(.hidden, for: .navigationBar)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    // One action, so one button: a new address takes the
                    // shown one's place. Gone while a payment is showing,
                    // where Done is the only thing left to do.
                    if shownPayment == nil {
                        Button(action: useNewAddress) {
                            Image(systemName: "arrow.clockwise")
                                .symbolEffect(.rotate, value: newAddressCount)
                                .toolbarIconTapTarget()
                        }
                        .disabled(address?.canUseNewAddress != true)
                        .accessibilityLabel("Use new address")
                        .accessibilityHint("Replaces the address with a new one")
                        .accessibilityIdentifier("receive-new-address")
                    }
                }
                .withoutSharedBackground()
            }
            .sheet(isPresented: $showsShareSheet) {
                ShareSheet(items: [payload])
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
        .onChange(of: address?.address) {
            // A new address is not the one being read.
            stopReading()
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

    /// Copy and Share while the QR is up. Once a payment shows, Done.
    @ViewBuilder
    private var actions: some View {
        if showsPaymentFace {
            Button("Done", action: acknowledgePayment)
                .flatSheetSecondaryButton()
                .accessibilityIdentifier("receive-done")
        } else {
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
                    showsShareSheet = true
                }
                .flatSheetSecondaryButton()
                .accessibilityIdentifier("receive-share")
            }
            .disabled(address == nil)
        }
    }

    private func labelAnimation(leaving: Bool) -> Animation {
        if reduceMotion { return FeltMotion.reducedFade }
        return leaving ? FeltMotion.labelOut : FeltMotion.labelIn
    }

    // MARK: - Behaviour

    private func tabDidOpen() {
        // Ready for a copy before one comes, so the first reading starts on time.
        HapticFeedback.prepareCopyReading()
        Task { await walletManager.loadReceiveAddress() }
    }

    private func tabDidClose() {
        // Leaving with a payment showing is acknowledging it, and the tab
        // hands out a fresh address the next time it is opened.
        guard let payment = incomingPayment else { return }
        dismissedPaymentID = payment.id
        Task { await walletManager.loadReceiveAddress() }
    }

    private func acknowledgePayment() {
        HapticFeedback.selection()
        guard let payment = shownPayment else { return }
        withAnimation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade) {
            dismissedPaymentID = payment.id
        }
        Task { await walletManager.loadReceiveAddress() }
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
