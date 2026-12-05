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

    /// The amount asked for, in satoshis. nil shows the plain address.
    @State private var requestedAmount: UInt64?
    @State private var showsAmountEntry = false
    @State private var showsShareSheet = false
    /// The person asked for the address's QR back while a payment is shown.
    /// Counts requests for a new address; each one turns the button's icon once.
    @State private var newAddressCount = 0
    /// The payment the takeover is showing was acknowledged with Done.
    @State private var dismissedPaymentID: String?
    @State private var didCopy = false
    @State private var copiedResetTask: Task<Void, Never>?
    @State private var isOnScreen = false

    private static let pollInterval: Duration = .seconds(10)

    private var address: ReceiveAddress? { walletManager.receiveAddress }

    /// What the QR encodes and Share sends: the plain address, or a `bitcoin:`
    /// request once an amount is set.
    private var payload: String {
        guard let address else { return "" }
        return BitcoinRequestParser.uri(address: address.address, amountSats: requestedAmount)
    }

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
                                        onShare: { showsShareSheet = true }
                                    )
                                    .id(payload)
                                    .transition(.opacity)
                                }
                                .buttonStyle(PressableButtonStyle())
                                .animation(reduceMotion ? nil : CashuMotion.crossFade, value: payload)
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
                                        useBitcoinSymbol: settings.useBitcoinSymbol
                                    )
                                    .frame(width: qrSize + 32, height: qrSize + 32)
                                    .opacity(showsPaymentFace ? 1 : 0)
                                    .accessibilityHidden(!showsPaymentFace)
                                }
                            }
                            .animation(reduceMotion ? nil : CashuMotion.crossFade, value: showsPaymentFace)

                            addressBlock
                                // As wide as the code's card, so the address
                                // starts at the card's left edge.
                                .frame(width: qrSize + 32, alignment: .leading)
                                // A new address fades into the old one's
                                // place; the lines never move.
                                .animation(reduceMotion ? nil : CashuMotion.crossFade, value: address?.address)
                        }
                        .padding(.horizontal, 16)
                        .padding(.vertical, 8)
                        .frame(maxWidth: .infinity)
                        .frame(minHeight: geometry.size.height)
                    }
                    .scrollBounceBehavior(.basedOnSize)
                    .scrollIndicators(.hidden)
                }

                actions
                    .padding(.horizontal)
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
            }
            .sheet(isPresented: $showsShareSheet) {
                ShareSheet(items: [payload])
            }
            .sheet(isPresented: $showsAmountEntry) {
                RequestAmountSheet(currentAmount: requestedAmount) { amount in
                    requestedAmount = amount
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

    /// The address under the QR, whole, in groups of four, with the requested
    /// amount above it when there is one.
    private var addressBlock: some View {
        VStack(spacing: 12) {
            if let requestedAmount, !showsPaymentFace {
                Button {
                    HapticFeedback.selection()
                    showsAmountEntry = true
                } label: {
                    AmountLockup(
                        parts: AmountFormatter.satsParts(requestedAmount, useBitcoinSymbol: settings.useBitcoinSymbol),
                        role: .amountCompact,
                        value: Double(requestedAmount),
                        accessibilityPrefix: "Requested amount"
                    )
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityHint("Changes the requested amount")
                .accessibilityIdentifier("receive-requested-amount")
                .transition(.opacity)
            }

            Button(action: copyAddress) {
                // Until the address is known, a stand-in of the same shape
                // holds its two lines, so nothing moves when it lands.
                GroupedAddressText(address: address?.address ?? Self.addressPlaceholder)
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
        .animation(reduceMotion ? nil : CashuMotion.crossFade, value: requestedAmount)
    }

    // MARK: - Actions

    /// Copy and Share while the QR is up, with Request amount beneath them.
    /// Once a payment shows, Done.
    @ViewBuilder
    private var actions: some View {
        if showsPaymentFace {
            Button("Done", action: acknowledgePayment)
                .flatSheetSecondaryButton()
                .accessibilityIdentifier("receive-done")
        } else {
            VStack(spacing: 0) {
                HStack(spacing: 12) {
                    Button(action: copyAddress) {
                        // Both words keep their place, so the button never
                        // changes width as one gives way to the other.
                        ZStack {
                            Text("Copy").opacity(didCopy ? 0 : 1)
                            Label("Copied", systemImage: "checkmark").opacity(didCopy ? 1 : 0)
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

                Button("Request amount") {
                    HapticFeedback.selection()
                    showsAmountEntry = true
                }
                .ctaStackTextLinkButton()
                .accessibilityIdentifier("receive-request-amount")
            }
            .disabled(address == nil)
            .animation(reduceMotion ? nil : CashuMotion.crossFade, value: didCopy)
        }
    }

    // MARK: - Behaviour

    private func tabDidOpen() {
        Task { await walletManager.loadReceiveAddress() }
    }

    private func tabDidClose() {
        // Leaving with a payment showing is acknowledging it, and the tab
        // hands out a fresh address the next time it is opened.
        guard let payment = incomingPayment else { return }
        dismissedPaymentID = payment.id
        requestedAmount = nil
        Task { await walletManager.loadReceiveAddress() }
    }

    private func acknowledgePayment() {
        HapticFeedback.selection()
        guard let payment = shownPayment else { return }
        withAnimation(reduceMotion ? nil : CashuMotion.crossFade) {
            dismissedPaymentID = payment.id
            requestedAmount = nil
        }
        Task { await walletManager.loadReceiveAddress() }
    }

    private func useNewAddress() {
        HapticFeedback.selection()
        newAddressCount += 1
        Task { await walletManager.useNewAddress() }
    }

    /// Copies the full address. Share is what carries a requested amount. The
    /// Copy button's own label confirms it, with the system haptic.
    private func copyAddress() {
        guard let address else { return }
        UIPasteboard.general.string = address.address
        HapticFeedback.notification(.success)
        didCopy = true
        copiedResetTask?.cancel()
        copiedResetTask = Task { @MainActor in
            try? await Task.sleep(for: .seconds(1.5))
            guard !Task.isCancelled else { return }
            didCopy = false
        }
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

/// A payment seen arriving, in the QR's place: its amount, with what it is
/// waiting on under it. Set straight on the page, with no surface of its own.
struct ReceivePaymentFace: View {
    let status: OnchainDepositStatus
    let useBitcoinSymbol: Bool

    var body: some View {
        VStack(spacing: 4) {
            AmountLockup(
                parts: AmountFormatter.satsParts(status.amount, useBitcoinSymbol: useBitcoinSymbol),
                role: .amountConfirm,
                value: Double(status.amount)
            )
            OnchainDepositProgress(status: status)
        }
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("receive-payment")
    }
}

/// What a seen payment is waiting on, under its amount: a spinning "Pending",
/// then "Received". Shared by the Receive tab and the receipt.
struct OnchainDepositProgress: View {
    let status: OnchainDepositStatus
    private static let spinnerSize: CGFloat = 18
    private static let spinnerGap: CGFloat = 7
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        let line = status.progressLine
        Text(line)
            .contentTransition(.opacity)
            // The spinner hangs left of the word, so the word stays centred
            // under the amount. An offset, not an alignment guide: the guide
            // was ignored and the spinner sat on the first letter.
            .overlay(alignment: .leading) {
                if status.showsProgress {
                    ProgressView()
                        .controlSize(.small)
                        .frame(width: Self.spinnerSize, height: Self.spinnerSize)
                        .offset(x: -(Self.spinnerSize + Self.spinnerGap))
                        .transition(.opacity)
                }
            }
            .font(.body)
            .foregroundStyle(.secondary)
            .multilineTextAlignment(.center)
            .animation(reduceMotion ? nil : CashuMotion.crossFade, value: line)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(line)
            .onChange(of: line) { _, newValue in
                AccessibilityNotification.Announcement(newValue).post()
            }
    }
}

/// The keypad behind "Request amount". Done with nothing entered clears the
/// amount, which returns the QR to the plain address.
struct RequestAmountSheet: View {
    @Environment(\.dismiss) private var dismiss
    @ObservedObject private var settings = SettingsManager.shared
    @ObservedObject private var priceService = PriceService.shared

    let currentAmount: UInt64?
    /// Called with the new amount on Done (nil for none).
    let onSelect: (UInt64?) -> Void

    @State private var amountString: String

    init(currentAmount: UInt64?, onSelect: @escaping (UInt64?) -> Void) {
        self.currentAmount = currentAmount
        self.onSelect = onSelect
        // Seed the keypad in whichever unit it is entering, so an existing
        // amount round-trips exactly.
        let entry: AmountDisplayPrimary =
            (SettingsManager.shared.amountDisplayPrimary == .fiat && PriceService.shared.btcPriceUSD > 0)
                ? .fiat : .sats
        let seed = currentAmount.map {
            AmountFormatter.entryConverted(raw: String($0), from: .sats, to: entry)
        } ?? ""
        _amountString = State(initialValue: seed)
    }

    /// The unit the keypad is entering in: fiat only when fiat is primary AND
    /// a price is loaded, else bitcoin.
    private var entryUnit: AmountDisplayPrimary {
        (settings.amountDisplayPrimary == .fiat && priceService.btcPriceUSD > 0) ? .fiat : .sats
    }

    private var amountSats: UInt64 {
        AmountFormatter.entrySats(raw: amountString, unit: entryUnit)
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                Spacer(minLength: 0)

                CurrencyAmountDisplay(
                    sats: amountSats,
                    primary: $settings.amountDisplayPrimary,
                    role: .amountHero,
                    entryRaw: amountString
                )
                .padding(.horizontal)
                .frame(maxWidth: .infinity)

                Spacer(minLength: 0)

                NumberPadAmountInput(amountString: $amountString, unit: entryUnit)
                    .padding(.horizontal, NumberPadMetrics.gutter)

                Button(action: confirm) {
                    Text("Done")
                }
                .glassButton()
                .accessibilityIdentifier("request-amount-done")
                .padding(.horizontal)
                .padding(.top, 16)
                .padding(.bottom, 16)
            }
            .navigationTitle("Request amount")
            .navigationBarTitleDisplayMode(.inline)
            .toolbarBackground(.hidden, for: .navigationBar)
        }
        .presentationDetents([.large])
        .presentationDragIndicator(.visible)
        .walletSheetSurface(fillsScreen: true)
        .accessibilityIdentifier("request-amount-screen")
        .onChange(of: entryUnit) { oldUnit, newUnit in
            amountString = AmountFormatter.entryConverted(raw: amountString, from: oldUnit, to: newUnit)
        }
    }

    private func confirm() {
        HapticFeedback.selection()
        let value = amountSats
        onSelect(value > 0 ? value : nil)
        dismiss()
    }
}

struct ShareSheet: UIViewControllerRepresentable {
    let items: [Any]

    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: items, applicationActivities: nil)
    }

    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}
