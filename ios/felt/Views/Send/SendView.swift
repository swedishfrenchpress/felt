import SwiftUI

/// The Send tab: amount first, on the tab itself. Continue opens the sheet
/// that asks who to send to and then shows the review; a destination that is
/// already known (scanned, pasted, a `bitcoin:` link) is pinned in the To row
/// and Continue goes straight to the review.
struct SendView: View {
    /// This tab is the one showing.
    var isSelected = true

    @EnvironmentObject var walletManager: WalletManager
    @EnvironmentObject var navigationManager: NavigationManager
    @ObservedObject private var settings = SettingsManager.shared
    @ObservedObject private var priceService = PriceService.shared
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @State private var amountString = ""
    /// The amount is everything spendable, set by Max. The review then works
    /// out what is left after the fee.
    @State private var isUsingMax = false
    /// The exact amount a scanned or pasted request asked for. Fiat entry
    /// rounds to cents, so the satoshis are kept as given until a key is
    /// pressed.
    @State private var requestedSats: UInt64?
    /// Where the payment goes, once known.
    @State private var destination: BitcoinRequest?
    @State private var sheet: SendSheetRequest?
    /// The payment in the open sheet went out, so closing it clears the tab.
    @State private var didSend = false
    @State private var showsScanner = false
    /// A scan taken on this tab, held until its scanner has closed.
    @State private var scannedRequest: BitcoinRequest?
    /// "Enter an amount" was tapped on the empty state, so the keypad shows
    /// although there is nothing to spend.
    @State private var entersAmount = false
    @ObservedObject private var vault = VaultManager.shared

    // MARK: Amount

    /// The unit the keypad is entering in: fiat only when fiat is primary AND
    /// a price is loaded, else bitcoin.
    private var entryUnit: AmountDisplayPrimary {
        (settings.amountDisplayPrimary == .fiat && priceService.btcPriceUSD > 0) ? .fiat : .sats
    }

    private var amountSats: UInt64 {
        if isUsingMax { return walletManager.balance }
        return requestedSats ?? AmountFormatter.entrySats(raw: amountString, unit: entryUnit)
    }

    /// Nothing to spend and nothing started: the keypad gives way to the
    /// empty state. Only once the wallet's history has been read, so a funded
    /// wallet never flashes it on launch.
    private var showsEmptyState: Bool {
        walletManager.hasLoadedTransactions && walletManager.balance == 0
            && destination == nil && amountString.isEmpty && !isUsingMax && !entersAmount
    }

    private var exceedsBalance: Bool {
        amountSats > 0 && amountSats > walletManager.balance
    }

    private var canContinue: Bool {
        walletManager.isRuntimeReady && amountSats > 0 && !exceedsBalance && vaultNote == nil
            && destination.map { vault.allowsPayment(to: $0.address, amount: amountSats) } ?? true
    }

    private var amountNote: AmountNote? {
        if exceedsBalance { return AmountNote(text: "Not enough bitcoin", severity: .caution) }
        return vaultNote.map { AmountNote(text: $0, severity: .caution) }
    }

    /// What stops a payment into the vault. A vault takes one payment, and it
    /// has to be worth the fee of moving it back.
    private var vaultNote: String? {
        guard let destination else { return nil }
        if vault.isUsedVault(destination.address) { return "This vault was used already" }
        guard vault.isVault(destination.address) else { return nil }
        if vault.status != nil { return "The vault already holds bitcoin" }
        guard amountSats > 0, amountSats < vault.minimumAmount else { return nil }
        let least = AmountFormatter.sats(vault.minimumAmount, useBitcoinSymbol: settings.useBitcoinSymbol)
        return "The vault takes \(least) or more"
    }

    var body: some View {
        NavigationStack {
            // The page scrolls only when it cannot fit (large text, a small
            // screen). A scroll view holds every touch for a moment to see
            // whether it starts a scroll, so a keypad inside one answers each
            // key late; outside one, a key answers the instant it is touched.
            ViewThatFits(in: .vertical) {
                amountPage
                ScrollView {
                    amountPage
                }
                .scrollBounceBehavior(.basedOnSize)
                .scrollIndicators(.hidden)
            }
            .animation(FeltMotion.reflow, value: destination)
            .animation(FeltMotion.crossFade, value: showsEmptyState)
            .navigationTitle("Send")
            .navigationBarTitleDisplayMode(.inline)
            .toolbarBackground(.hidden, for: .navigationBar)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        showsScanner = true
                    } label: {
                        Image(systemName: "viewfinder")
                            .font(.body.weight(.semibold))
                            .toolbarIconTapTarget()
                    }
                    .accessibilityLabel("Scan QR Code")
                    .accessibilityHint("Opens the QR scanner")
                    .accessibilityIdentifier("send-scan-button")
                }
                .withoutSharedBackground()
            }
            .sheet(isPresented: $showsScanner, onDismiss: scannerDidDismiss) {
                ScannerWrapperView(onIntake: handleScan)
                    .presentationDetents([.large])
                    .canvasSheetBackground()
            }
            .sheet(item: $sheet, onDismiss: sheetDidDismiss) { request in
                SendSheet(
                    request: request,
                    onDestination: { request in
                        destination = request
                        // A request that names its amount is paid for that
                        // amount, so the tab shows it too.
                        if let sats = request?.amountSats { setAmount(sats) }
                    },
                    onSent: { didSend = true },
                    onDone: { finish(showingHistory: false) },
                    onViewHistory: { finish(showingHistory: true) }
                )
                .environmentObject(walletManager)
            }
        }
        .accessibilityIdentifier("send-screen")
        .onChange(of: entryUnit) { oldUnit, newUnit in
            guard !isUsingMax else {
                amountString = AmountFormatter.maxEntryString(maxSats: walletManager.balance, unit: newUnit)
                return
            }
            if let requestedSats {
                amountString = AmountFormatter.maxEntryString(maxSats: requestedSats, unit: newUnit)
                return
            }
            amountString = AmountFormatter.entryConverted(raw: amountString, from: oldUnit, to: newUnit)
        }
        .onChange(of: isSelected) { _, selected in
            // Leaving with nothing typed puts the empty state back for next time.
            if !selected, amountString.isEmpty { entersAmount = false }
        }
        .onChange(of: walletManager.balance) { _, balance in
            // Max means the whole balance, whatever it becomes.
            if isUsingMax {
                amountString = AmountFormatter.maxEntryString(maxSats: balance, unit: entryUnit)
                if balance == 0 { isUsingMax = false }
            }
        }
        .onChange(of: navigationManager.incomingRequest, initial: true) { _, request in
            guard request != nil, let request = navigationManager.consumeIncomingRequest() else { return }
            take(request)
        }
    }

    // MARK: Amount page

    /// The amount, what can be spent, the keypad and Continue.
    private var amountPage: some View {
        VStack(spacing: 0) {
            // The amount sits exactly where the Wallet tab's
            // balance does, so switching tabs changes the number
            // without moving it. Everything that comes and goes
            // (the recipient, a note) sits under it for the same
            // reason. A note takes the conversion line's place.
            CurrencyAmountDisplay(
                sats: amountSats,
                primary: $settings.amountDisplayPrimary,
                entryRaw: amountString,
                isDimmed: exceedsBalance,
                note: amountNote,
                holdsNoteLine: true
            )
            .animation(reduceMotion ? FeltMotion.crossFade : FeltMotion.flip, value: amountNote)
            .accessibilityIdentifier("send-amount")
            // Kept off the screen's edges, so a long amount
            // shrinks to fit instead of running under them.
            .padding(.horizontal, HeroAmountMetrics.sideInset)
            .padding(.top, HeroAmountMetrics.topInset)

            if let destination {
                toRow(destination)
                    .padding(.horizontal)
                    .padding(.top, 4)
                    .transition(.opacity)
            }

            // The two faces under the amount trade places by cross-fade; the
            // amount itself never moves.
            if showsEmptyState {
                Group {
                    Spacer(minLength: 24)
                    SendEmptyState()
                    Spacer(minLength: 24)
                    Button {
                        HapticFeedback.selection()
                        entersAmount = true
                    } label: {
                        Text("Enter an amount")
                    }
                    .flatSheetSecondaryButton()
                    .accessibilityIdentifier("send-enter-amount")
                    .padding(.horizontal)
                    .padding(.top, 12)
                    .padding(.bottom, 16)
                }
                .transition(.opacity)
            } else {
                Group {
                    Spacer(minLength: 0)

                    SpendableBalanceRow(
                        balanceText: AmountFormatter.sats(
                            walletManager.balance, useBitcoinSymbol: settings.useBitcoinSymbol
                        ),
                        onUseMax: walletManager.balance > 0 ? useMax : nil,
                        isUsingMax: isUsingMax
                    )
                    // Aligned to the number pad below, not the CTA.
                    .padding(.horizontal, NumberPadMetrics.gutter)
                    .padding(.bottom, 8)

                    NumberPadAmountInput(amountString: Binding(
                        get: { amountString },
                        set: { value in
                            // Typing takes over from Max, and from an
                            // amount a request asked for.
                            isUsingMax = false
                            requestedSats = nil
                            amountString = value
                        }
                    ), unit: entryUnit)
                    .padding(.horizontal, NumberPadMetrics.gutter)

                    Button(action: continueFromAmount) {
                        Text("Continue")
                    }
                    // Quiet tonal fill: the amount is not the commit.
                    .flatSheetSecondaryButton()
                    .disabled(!canContinue)
                    .accessibilityIdentifier("send-continue")
                    .padding(.horizontal)
                    .padding(.top, 12)
                    .padding(.bottom, 16)
                }
                .transition(.opacity)
            }
        }
    }

    // MARK: Pinned "To" row

    /// The recipient sits under the amount and remains tappable to change
    /// the destination.
    private func toRow(_ destination: BitcoinRequest) -> some View {
        Button {
            HapticFeedback.selection()
            sheet = SendSheetRequest(amount: sendAmount, destination: destination, startsAtSendTo: true)
        } label: {
            HStack(alignment: .firstTextBaseline, spacing: FlowRowMetrics.gap) {
                Text("To")
                    .cashuText(.textLink)
                    .foregroundStyle(.secondary)
                Text(vault.isNamedVault(destination.address)
                     ? "Quantum vault" : OpaqueString.middleTruncated(destination.address))
                    // Inside `cashuText`: a role applies its own line limit
                    // next to the text, which would win over one added after.
                    .lineLimit(1)
                    .truncationMode(.middle)
                    .cashuText(.body)
                    .fontWeight(.medium)
            }
            .padding(.vertical, FlowRowMetrics.verticalPadding)
            .frame(minHeight: FlowRowMetrics.minHeight)
            .frame(maxWidth: .infinity, alignment: .center)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Recipient \(destination.address)")
        .accessibilityHint("Double-tap to change the recipient")
        .accessibilityIdentifier("send-to-row")
    }

    // MARK: Actions

    private var sendAmount: SendAmount {
        isUsingMax ? .max : .exact(amountSats)
    }

    private func useMax() {
        HapticFeedback.selection()
        requestedSats = nil
        isUsingMax = true
        amountString = AmountFormatter.maxEntryString(maxSats: walletManager.balance, unit: entryUnit)
    }

    private func continueFromAmount() {
        guard canContinue else { return }
        HapticFeedback.selection()
        sheet = SendSheetRequest(amount: sendAmount, destination: destination, startsAtSendTo: false)
    }

    /// A destination from outside the tab's own sheet: a scan, a link.
    private func take(_ request: BitcoinRequest) {
        destination = request
        guard let sats = request.amountSats else { return }
        // The request names its amount, so the review opens at once.
        setAmount(sats)
        sheet = SendSheetRequest(amount: .exact(sats), destination: request, startsAtSendTo: false)
    }

    private func setAmount(_ sats: UInt64) {
        isUsingMax = false
        requestedSats = sats
        amountString = AmountFormatter.maxEntryString(maxSats: sats, unit: entryUnit)
    }

    private func handleScan(_ payload: String) -> ScanIntake {
        switch walletManager.parseRequest(payload) {
        case .success(let request):
            scannedRequest = request
            return .accept
        case .failure(let error):
            return .reject(message: error.message)
        }
    }

    /// The scanner is gone, so the review may now present.
    private func scannerDidDismiss() {
        guard let request = scannedRequest else { return }
        scannedRequest = nil
        take(request)
    }

    private func sheetDidDismiss() {
        walletManager.discardPreparedSends()
        // Swiping a finished payment away is Done.
        if didSend { finish(showingHistory: false) }
    }

    /// Done: close the sheet, clear the tab, and return to the wallet.
    private func finish(showingHistory: Bool) {
        sheet = nil
        didSend = false
        amountString = ""
        isUsingMax = false
        requestedSats = nil
        destination = nil
        entersAmount = false
        if showingHistory {
            navigationManager.openHistory()
        } else {
            navigationManager.selectedTab = .wallet
        }
    }
}

/// What the Send sheet was opened to do.
struct SendSheetRequest: Identifiable, Equatable {
    let id = UUID()
    let amount: SendAmount
    /// Where to send, when it is already known.
    let destination: BitcoinRequest?
    /// Open on "Send to" even though a destination is known: the user tapped
    /// the To row to change it.
    let startsAtSendTo: Bool
}

// MARK: - Send sheet

/// One sheet, one height, for the rest of a send: "Send to", then the review
/// with its fee speeds, then Sending and the result. The faces trade places
/// by cross-fade; the sheet itself never changes size.
struct SendSheet: View {
    let request: SendSheetRequest
    /// Tells the tab where the payment is going, for its To row.
    let onDestination: (BitcoinRequest?) -> Void
    let onSent: () -> Void
    let onDone: () -> Void
    let onViewHistory: () -> Void

    @EnvironmentObject var walletManager: WalletManager
    @ObservedObject private var settings = SettingsManager.shared
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    enum Step: Hashable { case sendTo, review, sending, sent, unconfirmed, failed }

    @State private var step: Step
    @State private var destination: BitcoinRequest?
    @State private var amount: SendAmount

    // Send to
    @State private var addressText: String
    @State private var inputError: String?
    /// The entry the error on screen is about. An edit that leaves the entry
    /// as it was (tidying a pasted line break) must not clear that error.
    @State private var refusedEntry: String?
    @State private var autoAdvanceTask: Task<Void, Never>?
    @State private var showsScanner = false
    @FocusState private var addressFocused: Bool

    // Review
    @State private var prepared: [FeeSpeed: Result<PreparedSend, WalletError>] = [:]
    @State private var speed: FeeSpeed = .normal
    @State private var isLoadingReview = false
    @State private var feesUnavailable = false
    @State private var reviewTask: Task<Void, Never>?
    @State private var showsFeePicker = false
    @State private var didStartReview = false

    // Result
    @State private var sent: PreparedSend?
    /// When the payment went out, and how long one of its fee usually waits:
    /// the sent face's grid climbs with that wait.
    @State private var sentAt: Date?
    @State private var expectedWait: TimeInterval?
    #if DEBUG
    /// The catalog's stand-in for the wallet seeing the payment's block.
    @State private var previewLandedHeight: UInt32?
    private var previewLandsAfter: TimeInterval?
    #endif
    @State private var failureMessage: String?

    init(
        request: SendSheetRequest,
        onDestination: @escaping (BitcoinRequest?) -> Void,
        onSent: @escaping () -> Void,
        onDone: @escaping () -> Void,
        onViewHistory: @escaping () -> Void
    ) {
        self.request = request
        self.onDestination = onDestination
        self.onSent = onSent
        self.onDone = onDone
        self.onViewHistory = onViewHistory
        let startsAtReview = request.destination != nil && !request.startsAtSendTo
        _step = State(initialValue: startsAtReview ? .review : .sendTo)
        _destination = State(initialValue: request.destination)
        _amount = State(initialValue: request.amount)
        _addressText = State(initialValue: request.startsAtSendTo ? (request.destination?.address ?? "") : "")
        _isLoadingReview = State(initialValue: startsAtReview)
    }

    #if DEBUG
    /// A face of the sheet with made-up values, for the debug catalog.
    enum Preview {
        case sendTo, review, insufficient, feesUnavailable, sending, sent, landing, landed, failed, unconfirmed
    }

    init(preview: Preview, data: CatalogData = .demo) {
        let sample = CatalogSamples.send(data)
        let address = sample.address
        let destination = BitcoinRequest(address: address, amountSats: nil)
        self.init(
            request: SendSheetRequest(amount: .exact(sample.amount), destination: destination, startsAtSendTo: false),
            onDestination: { _ in }, onSent: {}, onDone: {}, onViewHistory: {}
        )
        func send(_ fee: UInt64) -> PreparedSend {
            PreparedSend(id: UUID(), address: address, amount: sample.amount, fee: fee, txid: "preview")
        }
        var results: [FeeSpeed: Result<PreparedSend, WalletError>] = [:]
        for speed in FeeSpeed.allCases {
            results[speed] = sample.fees[speed].map { .success(send($0)) } ?? .failure(.insufficientFunds)
        }
        var step = Step.review
        var feesUnavailable = false
        switch preview {
        case .sendTo: step = .sendTo
        case .review: break
        case .insufficient:
            results[.fast] = .failure(.insufficientFunds)
            results[.normal] = .failure(.insufficientFunds)
        case .feesUnavailable:
            results = [:]
            feesUnavailable = true
        case .sending: step = .sending
        case .sent, .landing, .landed: step = .sent
        case .failed: step = .failed
        case .unconfirmed: step = .unconfirmed
        }
        _step = State(initialValue: step)
        _prepared = State(initialValue: results)
        _feesUnavailable = State(initialValue: feesUnavailable)
        _isLoadingReview = State(initialValue: false)
        // Nothing to load: the values above are the review.
        _didStartReview = State(initialValue: true)
        _sent = State(initialValue: send(sample.fees[.normal] ?? sample.fees.values.min() ?? 705))
        if step == .sent {
            _sentAt = State(initialValue: Date().addingTimeInterval(-sample.sentAgo))
            _expectedWait = State(initialValue: 10 * 60)
        }
        if preview == .landed { _previewLandedHeight = State(initialValue: 978_930) }
        if preview == .landing { previewLandsAfter = 3 }
    }
    #endif

    /// The block the sent payment is in, once the wallet has seen it.
    private var landedHeight: UInt32? {
        #if DEBUG
        if let previewLandedHeight { return previewLandedHeight }
        #endif
        guard let sent else { return nil }
        return walletManager.transactions.first { $0.id == sent.txid }?.confirmedHeight
    }

    private var selected: Result<PreparedSend, WalletError>? { prepared[speed] }

    private var selectedSend: PreparedSend? {
        if case .success(let send) = selected { return send }
        return nil
    }

    private var navigationTitle: String {
        switch step {
        case .sendTo: "Send to"
        case .review: "Review"
        case .sending, .sent, .unconfirmed, .failed: ""
        }
    }

    var body: some View {
        NavigationStack {
            Group {
                if let statusPhase {
                    // One branch keeps the status screen's identity through
                    // sending, sent and failed, so it owns the morph.
                    statusView(statusPhase)
                        .transition(SharedAxis.fadeThrough)
                        #if DEBUG
                        .task {
                            // The catalog's landing: the block comes a moment in.
                            guard let previewLandsAfter else { return }
                            try? await Task.sleep(for: .seconds(previewLandsAfter))
                            previewLandedHeight = 978_930
                        }
                        #endif
                } else {
                    switch step {
                    case .sendTo: sendToFace.transition(SharedAxis.fadeThrough)
                    default: reviewFace.transition(SharedAxis.fadeThrough)
                    }
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
            .animation(FeltMotion.reflow, value: step)
            .navigationTitle(navigationTitle)
            .navigationBarTitleDisplayMode(.inline)
            .toolbarBackground(.hidden, for: .navigationBar)
            .sheet(isPresented: $showsScanner) {
                ScannerWrapperView(onIntake: handleScan)
                    .presentationDetents([.large])
                    .canvasSheetBackground()
            }
            .sheet(isPresented: $showsFeePicker) {
                FeeSpeedPickerSheet(
                    selected: speed,
                    fees: prepared.compactMapValues { result in
                        if case .success(let send) = result { return send.fee }
                        return nil
                    },
                    onSelect: { picked in
                        withAnimation(FeltMotion.reflow) { speed = picked }
                    }
                )
            }
        }
        .presentationDetents([.large])
        .presentationDragIndicator(.visible)
        // A stray swipe must not tear the sheet down while the payment is
        // going out.
        .interactiveDismissDisabled(step == .sending)
        .walletSheetSurface(fillsScreen: true)
        .accessibilityIdentifier("send-sheet")
        .onAppear {
            if step == .review, !didStartReview {
                didStartReview = true
                loadReview()
            }
            if step == .sendTo { addressFocused = true }
        }
        .onDisappear {
            autoAdvanceTask?.cancel()
            reviewTask?.cancel()
        }
    }

    // MARK: Send to

    private var sendToFace: some View {
        VStack(alignment: .leading, spacing: 0) {
            // Scan sits beside the field, the field's height: no row of its
            // own, so the sheet under the field stays empty.
            HStack(alignment: .top, spacing: 8) {
                addressField
                ScanBlockButton {
                    HapticFeedback.selection()
                    addressFocused = false
                    showsScanner = true
                }
                .accessibilityIdentifier("send-to-scan")
            }
            .padding(.horizontal)
            .padding(.top, 12)

            // The line a refusal is said on is always there, at the height of
            // one line of it, so saying it never moves the sheet's layout. A
            // refusal that needs two lines grows it.
            ZStack(alignment: .topLeading) {
                InlineNotice(message: BitcoinRequestError.notBitcoinAddress.message, severity: .caution)
                    .hidden()
                    .accessibilityHidden(true)
                if let inputError {
                    InlineNotice(message: inputError, severity: .caution)
                        .transition(.opacity)
                        .accessibilityIdentifier("send-to-error")
                }
            }
            .padding(.horizontal, 20)
            .padding(.top, 10)

            Spacer(minLength: 0)
        }
        .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.flip, value: inputError)
        .onChange(of: addressText) { handleAddressChange() }
    }

    private var addressField: some View {
        HStack(alignment: .top, spacing: 12) {
            TextField("Bitcoin address", text: $addressText, axis: .vertical)
                .font(.body)
                .lineLimit(1...4)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .keyboardType(.asciiCapable)
                .submitLabel(.continue)
                .focused($addressFocused)
                .onSubmit { submit(addressText, showingErrors: true) }
                .accessibilityIdentifier("send-to-field")

            if addressText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                // The clipboard is only read when asked: a tap here, never on
                // arrival.
                if UIPasteboard.general.hasStrings {
                    Button(action: pasteFromClipboard) {
                        // As Clear in its place: the padding makes the word a
                        // finger-sized target, and the negative padding keeps
                        // the field row its height.
                        Text("Paste")
                            .padding(12)
                            .contentShape(Rectangle())
                            .padding(-12)
                    }
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.primary)
                    .buttonStyle(.plain)
                    .accessibilityLabel("Paste from clipboard")
                    .accessibilityIdentifier("send-to-paste")
                }
            } else {
                Button {
                    HapticFeedback.selection()
                    addressText = ""
                } label: {
                    // Padding expands the hit area; the negative outer padding
                    // cancels the layout growth so the field row keeps its height.
                    Image(systemName: "xmark.circle.fill")
                        .font(.title3)
                        .foregroundStyle(.secondary)
                        .padding(10)
                        .contentShape(Rectangle())
                        .padding(-10)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Clear")
            }
        }
        .padding()
        .inputSurface(in: RoundedRectangle(cornerRadius: 12))
    }

    /// Typing settles for a moment before it is read. A paused keystroke is
    /// not a submit, so only a finished address moves on (or says it belongs
    /// to another network); a half-typed one stays quiet.
    private func handleAddressChange() {
        let trimmed = addressText.trimmingCharacters(in: .whitespacesAndNewlines)
        // A newline is the keyboard's Continue on a multi-line field.
        let submitted = addressText.contains("\n")
        if !submitted, trimmed == refusedEntry { return }
        autoAdvanceTask?.cancel()
        inputError = nil
        refusedEntry = nil
        guard step == .sendTo, !trimmed.isEmpty else { return }
        if submitted {
            submit(trimmed, showingErrors: true)
            addressText = trimmed
            return
        }
        autoAdvanceTask = Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(400))
            guard !Task.isCancelled, step == .sendTo,
                  addressText.trimmingCharacters(in: .whitespacesAndNewlines) == trimmed else { return }
            submit(trimmed, showingErrors: false)
        }
    }

    /// Reads what the field, the clipboard or the scanner gave. Returns the
    /// refusal, if any, so the scanner can show it in place.
    @discardableResult
    private func submit(_ text: String, showingErrors: Bool) -> BitcoinRequestError? {
        autoAdvanceTask?.cancel()
        switch walletManager.parseRequest(text) {
        case .success(let request):
            accept(request)
            return nil
        case .failure(let error):
            // Another network's address is a finished entry, never a typo in
            // progress, so it is always said.
            if showingErrors || error == .wrongNetwork {
                inputError = error.message
                refusedEntry = text.trimmingCharacters(in: .whitespacesAndNewlines)
            }
            return error
        }
    }

    private func accept(_ request: BitcoinRequest) {
        HapticFeedback.selection()
        addressFocused = false
        onDestination(request)
        // Everything this changes rides in the one animation: a change made
        // outside it in the same update turns the cross-fade into a cut.
        withAnimation(FeltMotion.reflow) {
            inputError = nil
            refusedEntry = nil
            destination = request
            // A request that names its amount is paid for that amount.
            if let sats = request.amountSats { amount = .exact(sats) }
            isLoadingReview = true
            feesUnavailable = false
            prepared = [:]
            step = .review
        }
        didStartReview = true
        loadReview()
    }

    private func pasteFromClipboard() {
        HapticFeedback.selection()
        guard let pasted = UIPasteboard.general.string?
            .trimmingCharacters(in: .whitespacesAndNewlines), !pasted.isEmpty else {
            inputError = BitcoinRequestError.notBitcoinAddress.message
            return
        }
        addressText = pasted
        submit(pasted, showingErrors: true)
    }

    private func handleScan(_ payload: String) -> ScanIntake {
        switch walletManager.parseRequest(payload) {
        case .success(let request):
            addressText = request.address
            // The scanner closes on accept; the review takes over beneath it.
            accept(request)
            return .accept
        case .failure(let error):
            return .reject(message: error.message)
        }
    }

    // MARK: Review

    /// The amount over its rows once the fees have landed. While they load the
    /// hero is a lone spinner; when they cannot be loaded, or the balance
    /// cannot cover the fee, the hero says so in the status screens' anatomy.
    private var reviewFace: some View {
        VStack(spacing: 0) {
            PayFlowScaffold {
                VStack(spacing: 8) {
                    if isLoadingReview {
                        SpinnerRing()
                            .transition(.opacity)
                    } else if feesUnavailable {
                        ConfirmCautionFace(message: WalletError.feesUnavailable.userFacingWalletMessage)
                            .transition(.opacity)
                    } else if case .failure(let error) = selected {
                        ConfirmCautionFace(message: error.userFacingWalletMessage)
                            .transition(.opacity)
                    } else if let send = selectedSend {
                        CurrencyAmountDisplay(sats: send.amount, primary: $settings.amountDisplayPrimary)
                            // Kept off the sheet's edges, as on the Send tab,
                            // so a long amount shrinks to fit instead of
                            // running under them.
                            .padding(.horizontal, HeroAmountMetrics.sideInset)
                            .transition(.opacity)
                    }
                }
            } details: {
                if !isLoadingReview, !feesUnavailable, let destination {
                    reviewRows(destination)
                }
            } footer: {
                EmptyView()
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)

            Group {
                if isLoadingReview {
                    // Reserve the button's footprint while the hero spinner
                    // owns the wait: no second spinner in the button.
                    Button(action: {}) { Text(verbatim: " ") }
                        .flatSheetSecondaryButton()
                        .disabled(true)
                        .opacity(0)
                        .accessibilityHidden(true)
                } else if feesUnavailable {
                    Button(action: loadReview) { Text("Try Again") }
                        .flatSheetSecondaryButton()
                        .accessibilityIdentifier("send-review-retry")
                } else {
                    // Quiet tonal, as every payment commit is.
                    Button(action: send) {
                        // Two lines at most: the amount may go under "Send",
                        // but shrinks rather than breaking in the middle of
                        // its digits.
                        Text(commitTitle)
                            .lineLimit(2)
                            .minimumScaleFactor(0.4)
                    }
                        .flatSheetSecondaryButton()
                        .disabled(selectedSend == nil)
                        .accessibilityIdentifier("send-commit")
                }
            }
            .padding(.horizontal)
            .padding(.bottom, 16)
        }
        .animation(FeltMotion.reflow, value: isLoadingReview)
        .animation(FeltMotion.reflow, value: feesUnavailable)
    }

    private var commitTitle: String {
        guard let send = selectedSend else { return "Send" }
        return "Send \(AmountFormatter.sats(send.amount, useBitcoinSymbol: settings.useBitcoinSymbol))"
    }

    /// To, Amount, Network fee, Total. The fee row opens the three speeds; it
    /// shows the fee as an amount, never as a rate.
    private func reviewRows(_ destination: BitcoinRequest) -> some View {
        VStack(spacing: 0) {
            PaymentMetadataRow(
                label: "To",
                value: OpaqueString.middleTruncated(destination.address),
                symbol: "doc.on.doc",
                hint: "Copies the Bitcoin address"
            ) {
                UIPasteboard.general.string = destination.address
                HapticFeedback.notification(.success)
                ConfirmationToast.show("Copied Bitcoin address")
            }
            if let send = selectedSend {
                PaymentDetailTextRow(label: "Amount", value: format(send.amount))
            }
            PaymentMetadataRow(
                label: "Network fee",
                value: selectedSend.map { format($0.fee) } ?? speed.title,
                symbol: "chevron.up.chevron.down",
                hint: "Chooses how fast the payment confirms"
            ) {
                HapticFeedback.selection()
                showsFeePicker = true
            }
            .accessibilityIdentifier("send-review-fee")
            if let send = selectedSend {
                PaymentDetailTextRow(label: "Total", value: format(send.total))
            }
        }
        .padding(.top, 16)
        .padding(.horizontal)
    }

    private func format(_ sats: UInt64) -> String {
        AmountFormatter.sats(sats, useBitcoinSymbol: settings.useBitcoinSymbol)
    }

    /// Loads the fee rates and builds the payment once per speed.
    private func loadReview() {
        guard let destination else { return }
        reviewTask?.cancel()
        withAnimation(FeltMotion.reflow) {
            isLoadingReview = true
            feesUnavailable = false
        }
        let amount = amount
        reviewTask = Task { @MainActor in
            let loadedRates: FeeRates
            do {
                loadedRates = try await walletManager.loadFeeRates()
            } catch {
                guard !Task.isCancelled else { return }
                withAnimation(FeltMotion.reflow) {
                    isLoadingReview = false
                    feesUnavailable = true
                }
                return
            }
            let results = await walletManager.prepareSend(
                address: destination.address, amount: amount, rates: loadedRates
            )
            guard !Task.isCancelled, step == .review else { return }
            // The landing swaps the waiting face for the review. The loading
            // flag clears in the same animation, or the swap would be a cut.
            withAnimation(FeltMotion.reflow) {
                prepared = results
                isLoadingReview = false
            }
        }
    }

    // MARK: Sending and result

    private var statusPhase: PaymentStatusView.Phase? {
        switch step {
        case .sending: .processing
        case .sent: .success
        case .unconfirmed:
            .failure(
                message: "Couldn't confirm that this payment was sent. Look for it in History before sending again.",
                isCaution: true
            )
        case .failed: .failure(message: failureMessage ?? WalletError.broadcastRejected.userFacingWalletMessage)
        case .sendTo, .review: nil
        }
    }

    private func statusView(_ phase: PaymentStatusView.Phase) -> some View {
        var rows: [PaymentStatusView.DetailRow] = []
        if let send = sent ?? selectedSend {
            rows.append(.init(
                label: "To",
                value: VaultManager.shared.isNamedVault(send.address)
                    ? "Quantum vault" : OpaqueString.middleTruncated(send.address),
                isRecipient: true
            ))
            rows.append(.init(label: "Amount", isAmount: true, value: format(send.amount)))
            rows.append(.init(label: "Network fee", value: format(send.fee)))
            rows.append(.init(label: "Total", value: format(send.total)))
        }
        return PaymentStatusView(
            details: rows,
            phase: phase,
            processingTitle: "Sending",
            successTitle: "Bitcoin sent",
            failureTitle: "Payment failed",
            awaitingNetwork: step == .unconfirmed,
            onViewHistory: onViewHistory,
            sentAt: sentAt,
            expectedWait: expectedWait,
            blocks: walletManager.recentBlocks,
            landedHeight: landedHeight,
            onDone: onDone,
            onRetry: {
                // The payment built for the failed try is gone; build again.
                withAnimation(FeltMotion.reflow) {
                    step = .review
                    isLoadingReview = true
                    feesUnavailable = false
                    prepared = [:]
                }
                loadReview()
            }
        )
    }

    private func send() {
        guard let send = selectedSend, step == .review else { return }
        HapticFeedback.selection()
        withAnimation(FeltMotion.reflow) {
            sent = send
            step = .sending
        }
        Task { @MainActor in
            do {
                let outcome = try await walletManager.broadcast(send)
                // The wallet published its new balance just before returning.
                // Land on the next run-loop pass, or that unanimated change
                // would cut the face swap.
                try? await Task.sleep(for: .milliseconds(1))
                onSent()
                if case .sent = outcome { sentAt = Date() }
                withAnimation(FeltMotion.reflow) {
                    switch outcome {
                    case .sent: step = .sent
                    case .unconfirmed: step = .unconfirmed
                    }
                }
                if case .sent = outcome {
                    expectedWait = await walletManager.usualWait(forTransaction: send.txid, fee: send.fee, sentAt: sentAt ?? Date())
                }
            } catch {
                try? await Task.sleep(for: .milliseconds(1))
                withAnimation(FeltMotion.reflow) {
                    failureMessage = error.userFacingWalletMessage
                    step = .failed
                }
            }
        }
    }
}

// MARK: - Fee speed picker

/// The three speeds behind the Network fee row. Each shows what it costs as
/// an amount; a speed the balance cannot cover is unavailable.
struct FeeSpeedPickerSheet: View {
    @Environment(\.dismiss) private var dismiss
    @ObservedObject private var settings = SettingsManager.shared

    let selected: FeeSpeed
    /// The fee for each speed that could be built.
    let fees: [FeeSpeed: UInt64]
    let onSelect: (FeeSpeed) -> Void

    @State private var rowsHeight: CGFloat = 0

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 0) {
                    ForEach(FeeSpeed.allCases) { speed in
                        let fee = fees[speed]
                        Button(action: { select(speed) }) {
                            // The fee beside the speed while both fit whole;
                            // under it when they do not, so a fee is never
                            // broken across lines.
                            ViewThatFits(in: .horizontal) {
                                HStack(spacing: 12) {
                                    speedWords(speed)
                                        .fixedSize(horizontal: true, vertical: false)
                                    Spacer()
                                    feeText(fee)?
                                        .fixedSize()
                                    check(speed)
                                }
                                HStack(alignment: .top, spacing: 12) {
                                    VStack(alignment: .leading, spacing: 2) {
                                        speedWords(speed)
                                        feeText(fee)?
                                            .lineLimit(1)
                                            .minimumScaleFactor(0.5)
                                    }
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                    check(speed)
                                }
                            }
                            .padding(.horizontal, 20)
                            .padding(.vertical, 12)
                            .contentShape(Rectangle())
                            .opacity(fee == nil ? DisabledControlOpacity.content : 1)
                        }
                        .buttonStyle(.plain)
                        .disabled(fee == nil)
                        .accessibilityElement(children: .combine)
                        .accessibilityLabel(accessibilityLabel(for: speed, fee: fee))
                        .accessibilityAddTraits(speed == selected ? .isSelected : [])
                        .accessibilityIdentifier("fee-speed-\(speed.rawValue)")
                    }
                }
                .onGeometryChange(for: CGFloat.self) { proxy in
                    proxy.size.height
                } action: { newHeight in
                    rowsHeight = newHeight
                }
            }
            .scrollBounceBehavior(.basedOnSize)
            .navigationTitle("Network fee")
            .navigationBarTitleDisplayMode(.inline)
        }
        .contentFitDetent(rowsHeight, estimate: 300, navigationBar: true)
        .presentationDragIndicator(.visible)
        .compactBottomSheetSurface()
    }

    private func speedWords(_ speed: FeeSpeed) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(speed.title)
                .font(.body.weight(.medium))
            Text(speed.detail)
                .font(.subheadline)
                .foregroundStyle(.secondary)
        }
    }

    private func feeText(_ fee: UInt64?) -> Text? {
        fee.map {
            Text(AmountFormatter.sats($0, useBitcoinSymbol: settings.useBitcoinSymbol))
                .font(.body)
                .monospacedDigit()
                .foregroundStyle(.secondary)
        }
    }

    private func check(_ speed: FeeSpeed) -> some View {
        Image(systemName: "checkmark")
            .foregroundStyle(Color.accentColor)
            .opacity(speed == selected ? 1 : 0)
            .accessibilityHidden(true)
    }

    private func accessibilityLabel(for speed: FeeSpeed, fee: UInt64?) -> String {
        guard let fee else { return "\(speed.title). \(speed.detail). Not enough bitcoin for this fee." }
        let amount = AmountFormatter.satsParts(fee, useBitcoinSymbol: settings.useBitcoinSymbol).spoken
        return "\(speed.title). \(speed.detail). \(amount)"
    }

    private func select(_ speed: FeeSpeed) {
        if speed != selected { HapticFeedback.selection() }
        onSelect(speed)
        dismiss()
    }
}
