import SwiftUI

/// A payment as the Send tab puts it together. The address comes first: it is
/// scanned, pasted or typed, because that is how an on chain payment starts.
/// Then the amount, then the review, then what happened, each a step of the
/// same page with Back between them.
///
/// The steps and their rules live here, apart from the views, so they can be
/// walked in a test.
@MainActor
final class SendFlow: ObservableObject {
    enum Step: Equatable {
        /// The window, waiting for an address.
        case landing
        /// An address was just read: its code and its groups show for a beat.
        case reading
        case amount
        case review
        case sending
        case sent
        /// It left the wallet, but the server could not be asked whether it arrived.
        case unconfirmed
        case failed
    }

    /// Send takes Continue's place on the page, so it waits this long before
    /// it listens: a double tap on Continue must not pay.
    static let commitGuard: TimeInterval = 0.35
    /// How long a refusal stays under the window: two seconds for a few
    /// words, longer for one that says more, never more than five.
    nonisolated static func refusalHold(for message: String) -> Duration {
        .seconds(min(5, max(2, Double(message.count) / 18)))
    }

    @Published private(set) var step: Step = .landing
    /// Where the payment goes, once known.
    @Published private(set) var destination: BitcoinRequest?
    /// Whether Back from the keypad returns to the vault instead of the
    /// scanner window (the payment started from Move bitcoin in).
    @Published private(set) var returnsToVault = false
    /// Whether turning between the scanner window and the payment page plays
    /// the carry choreography. False for destinations handed in from outside
    /// the Send tab (Move bitcoin in, a `bitcoin:` link), which land at once.
    @Published private(set) var animatesPageTurn = true
    @Published private(set) var amountString = ""
    /// The amount is everything spendable, set by Max. The fee comes out of it.
    @Published private(set) var isUsingMax = false
    /// The exact amount a scanned or pasted link asked for. Fiat entry rounds
    /// to cents, so the satoshis are kept as given until a key is pressed.
    @Published private(set) var requestedSats: UInt64?
    @Published private(set) var speed: FeeSpeed = .normal
    /// The payment built once per fee speed, for the amount they were built for.
    @Published private(set) var prepared: [FeeSpeed: Result<PreparedSend, WalletError>] = [:]
    @Published private(set) var isLoadingFees = false
    @Published private(set) var feesUnavailable = false
    @Published private(set) var sent: PreparedSend?
    @Published private(set) var sentAt: Date?
    /// How long a payment of this fee usually waits for its block.
    @Published private(set) var expectedWait: TimeInterval?
    @Published private(set) var failureMessage: String?
    /// Why what was scanned or pasted was not taken, said under the window.
    @Published private(set) var refusal: String?
    /// When the address on show was read, so its groups can light in turn.
    @Published private(set) var readAt: Date?

    /// The wallet that parses, builds and sends. Set by the view that owns the flow.
    weak var wallet: WalletManager?
    /// What the keypad is entering in. Kept by the view, which knows the
    /// setting and whether there is a price.
    private(set) var entryUnit: AmountDisplayPrimary = .sats

    private var commitAllowedAt = Date.distantPast
    private var preparedAmount: SendAmount?
    private var keepingAmountForRecipientChange = false
    private var flowGeneration: UInt64 = 0
    private var feeTask: Task<Void, Never>?
    private var turnTask: Task<Void, Never>?
    private var readingTask: Task<Void, Never>?
    private var refusalTask: Task<Void, Never>?

    #if DEBUG
    /// A step of the flow with made-up values, for the debug catalog.
    init(
        preview step: Step,
        destination: BitcoinRequest,
        amount: UInt64,
        prepared: [FeeSpeed: Result<PreparedSend, WalletError>],
        feesUnavailable: Bool = false,
        sent: PreparedSend? = nil,
        sentAt: Date? = nil,
        expectedWait: TimeInterval? = nil
    ) {
        self.step = step
        self.destination = destination
        self.requestedSats = amount
        self.amountString = AmountFormatter.maxEntryString(maxSats: amount, unit: .sats)
        self.prepared = prepared
        self.feesUnavailable = feesUnavailable
        self.sent = sent
        self.sentAt = sentAt
        self.expectedWait = expectedWait
        self.preparedAmount = .exact(amount)
        self.isPreview = true
    }
    private var isPreview = false
    #else
    private let isPreview = false
    #endif

    init() {}

    // MARK: Where it stands

    /// The page after the address: the recipient's mark is up and the amount under it.
    var isPaying: Bool { step != .landing && step != .reading }
    /// The payment has gone, or tried to: there is no going back from here.
    var hasCommitted: Bool {
        switch step {
        case .sending, .sent, .unconfirmed, .failed: true
        default: false
        }
    }
    var canGoBack: Bool { step == .amount || step == .review }

    var selected: Result<PreparedSend, WalletError>? { prepared[speed] }
    var selectedSend: PreparedSend? {
        if case .success(let send) = selected { return send }
        return nil
    }
    /// The fee of each speed that could be built.
    var fees: [FeeSpeed: UInt64] {
        prepared.compactMapValues { result in
            if case .success(let send) = result { return send.fee }
            return nil
        }
    }

    /// The amount on the keypad, in satoshis.
    func enteredSats(balance: UInt64) -> UInt64 {
        if isUsingMax { return balance }
        return requestedSats ?? AmountFormatter.entrySats(raw: amountString, unit: entryUnit)
    }

    func sendAmount(balance: UInt64) -> SendAmount {
        isUsingMax ? .max : .exact(enteredSats(balance: balance))
    }

    /// What Max leaves after the fee at the chosen speed, once that is known.
    var maxAfterFee: UInt64? {
        guard isUsingMax, preparedAmount == .max else { return nil }
        return selectedSend?.amount
    }

    // MARK: The address

    /// Reads what a scan, a paste or the field gave. Returns the refusal, if
    /// any, after saying it under the window.
    @discardableResult
    func read(_ text: String, holding: Bool = true) -> BitcoinRequestError? {
        guard let wallet else { return .notBitcoinAddress }
        switch wallet.parseRequest(text) {
        case .success(let request):
            take(request, holding: holding)
            return nil
        case .failure(let error):
            refuse(error.message)
            return error
        }
    }

    /// Takes a destination. Read on the tab, it is held under its code for a
    /// beat first; handed in from outside (a scan on the Wallet tab, a link,
    /// the vault), the page turns at once.
    func take(_ request: BitcoinRequest, holding: Bool, returningToVault: Bool = false) {
        guard !hasCommitted else { return }
        refusalTask?.cancel()
        refusal = nil
        turnTask?.cancel()
        destination = request
        self.returnsToVault = returningToVault
        animatesPageTurn = holding
        dropPrepared()
        if let sats = request.amountSats {
            // A link that names its amount is paid for that amount.
            isUsingMax = false
            requestedSats = sats
            amountString = AmountFormatter.maxEntryString(maxSats: sats, unit: entryUnit)
        } else if !keepingAmountForRecipientChange {
            // Fresh request (deep link, vault move-in, or new scan) never
            // inherits a stale amount from an earlier unfinished send.
            isUsingMax = false
            requestedSats = nil
            amountString = ""
        }
        keepingAmountForRecipientChange = false
        guard holding else {
            turnPage()
            return
        }
        step = .reading
        readAt = Date()
        turnTask = Task { [weak self] in
            try? await Task.sleep(for: FeltMotion.readHold)
            guard !Task.isCancelled else { return }
            self?.turnPage()
        }
        // The groups light in turn on their own clock, and finish it: the
        // page turning under them must not cut the last ones off mid-light.
        let groups = GroupedAddressText.groups(of: request.address).count
        readingTask?.cancel()
        readingTask = Task { [weak self] in
            try? await Task.sleep(for: .seconds(FeltMotion.CopyReading.duration(groups: groups)))
            guard !Task.isCancelled else { return }
            self?.readAt = nil
        }
    }

    /// Ends the hold early. A tap on the page while the address is held turns
    /// it at once: the hold is there to be seen, never to be waited out.
    func finishReading() {
        guard step == .reading else { return }
        turnTask?.cancel()
        turnPage()
    }

    /// One screen is next: the amount to enter or, when the link named it, the review.
    private func turnPage() {
        if destination?.amountSats != nil {
            enterReview()
        } else {
            step = .amount
            // Max kept from an earlier address is built again for this one.
            if isUsingMax { loadFees(for: .max) }
        }
    }

    func refuse(_ message: String) {
        refusal = message
        refusalTask?.cancel()
        refusalTask = Task { [weak self] in
            try? await Task.sleep(for: Self.refusalHold(for: message))
            guard !Task.isCancelled else { return }
            self?.refusal = nil
        }
    }

    // MARK: The amount

    /// A key was pressed. Typing takes over from Max, and from an amount a link asked for.
    func type(_ value: String) {
        guard step == .amount else { return }
        isUsingMax = false
        requestedSats = nil
        amountString = value
        dropPrepared()
    }

    /// Clears a link-supplied exact satoshi amount (for example when Backspace
    /// is pressed in fiat mode on a sub-cent BIP21 link whose text string is empty).
    func clearRequestedAmount() {
        guard step == .amount, requestedSats != nil else { return }
        isUsingMax = false
        requestedSats = nil
        amountString = ""
        dropPrepared()
    }

    /// Max is a switch: on, the amount is everything; off again, it is cleared.
    func toggleMax(balance: UInt64) {
        guard step == .amount else { return }
        requestedSats = nil
        dropPrepared()
        if isUsingMax {
            isUsingMax = false
            amountString = ""
        } else {
            isUsingMax = true
            amountString = AmountFormatter.maxEntryString(maxSats: balance, unit: entryUnit)
            // The fee comes out of Max, so it is asked for now: the amount
            // and the capsule say what is left as soon as it is known.
            loadFees(for: .max)
        }
    }

    /// The keypad's unit changed: the same amount, in the other unit.
    func setEntryUnit(_ unit: AmountDisplayPrimary, balance: UInt64) {
        let old = entryUnit
        entryUnit = unit
        guard old != unit else { return }
        if isUsingMax {
            amountString = AmountFormatter.maxEntryString(maxSats: balance, unit: unit)
        } else if let requestedSats {
            amountString = AmountFormatter.maxEntryString(maxSats: requestedSats, unit: unit)
        } else {
            amountString = AmountFormatter.entryConverted(raw: amountString, from: old, to: unit)
        }
    }

    /// Max means the whole balance, whatever it becomes.
    func balanceChanged(_ balance: UInt64) {
        guard isUsingMax, !hasCommitted else { return }
        amountString = AmountFormatter.maxEntryString(maxSats: balance, unit: entryUnit)
        dropPrepared()
        if balance == 0 {
            isUsingMax = false
        } else if step == .amount || step == .review {
            loadFees(for: .max)
        }
    }

    // MARK: The review

    func continueToReview(balance: UInt64) {
        guard step == .amount else { return }
        enterReview()
    }

    private func enterReview() {
        step = .review
        commitAllowedAt = Date().addingTimeInterval(Self.commitGuard)
        let amount: SendAmount = isUsingMax
            ? .max
            : .exact(requestedSats ?? AmountFormatter.entrySats(raw: amountString, unit: entryUnit))
        // What Max already built is this review's payment too.
        if preparedAmount != amount || prepared.isEmpty { loadFees(for: amount) }
    }

    func choose(_ speed: FeeSpeed) {
        guard step == .review || step == .amount else { return }
        self.speed = speed
    }

    /// Loads the fee rates and builds the payment once per speed.
    func loadFees(for amount: SendAmount? = nil) {
        guard !isPreview, let wallet, let destination else { return }
        let amount = amount ?? preparedAmount ?? .exact(requestedSats ?? AmountFormatter.entrySats(raw: amountString, unit: entryUnit))
        feeTask?.cancel()
        isLoadingFees = true
        feesUnavailable = false
        feeTask = Task { [weak self] in
            let rates: FeeRates
            do {
                rates = try await wallet.loadFeeRates()
            } catch {
                guard !Task.isCancelled, let self else { return }
                self.isLoadingFees = false
                self.feesUnavailable = true
                return
            }
            let results = await wallet.prepareSend(address: destination.address, amount: amount, rates: rates)
            guard !Task.isCancelled, let self, !self.hasCommitted else { return }
            // On SHRINCSnet a payment is built from a look at the chain, so
            // building one can fail for want of the server. That is the
            // fees not being there: nothing is kept, and Try Again is offered.
            if !results.isEmpty, results.values.allSatisfy({ $0.isServerUnreachable }) {
                self.isLoadingFees = false
                self.feesUnavailable = true
                return
            }
            self.prepared = results
            self.preparedAmount = amount
            self.isLoadingFees = false
        }
    }

    /// The payments built for an amount that has since changed are no use.
    private func dropPrepared() {
        feeTask?.cancel()
        isLoadingFees = false
        feesUnavailable = false
        preparedAmount = nil
        if !prepared.isEmpty { prepared = [:] }
    }

    // MARK: Back

    /// One screen back: from the review to the keypad, from the keypad to the
    /// window — or back to the vault when the payment started from there.
    /// Returns `true` when the caller should return to the vault screen.
    @discardableResult
    func back() -> Bool {
        switch step {
        case .review:
            step = .amount
            return false
        case .amount:
            if returnsToVault {
                reset()
                return true
            }
            changeRecipient()
            return false
        default:
            return false
        }
    }

    /// Back to the window for another address. The amount is kept for it.
    func changeRecipient() {
        guard canGoBack else { return }
        turnTask?.cancel()
        if !prepared.isEmpty { wallet?.discardPreparedSends() }
        dropPrepared()
        keepingAmountForRecipientChange = true
        destination = nil
        returnsToVault = false
        animatesPageTurn = true
        step = .landing
    }

    /// Clears the tab for the next payment.
    func reset() {
        flowGeneration &+= 1
        keepingAmountForRecipientChange = false
        turnTask?.cancel()
        readingTask?.cancel()
        refusalTask?.cancel()
        feeTask?.cancel()
        if !prepared.isEmpty { wallet?.discardPreparedSends() }
        step = .landing
        destination = nil
        returnsToVault = false
        animatesPageTurn = true
        amountString = ""
        isUsingMax = false
        requestedSats = nil
        speed = .normal
        prepared = [:]
        preparedAmount = nil
        isLoadingFees = false
        feesUnavailable = false
        sent = nil
        sentAt = nil
        expectedWait = nil
        failureMessage = nil
        refusal = nil
        readAt = nil
    }

    // MARK: Sending

    /// Whether the brief anti-double-tap guard after entering Review has elapsed.
    func isCommitAllowed(now: Date = Date()) -> Bool {
        now >= commitAllowedAt
    }

    /// Sends the payment built for the chosen speed. A tap that lands before
    /// the button has taken Continue's place is not a tap on Send. When
    /// `expectedID` is provided, refuses to broadcast if the prepared payment
    /// changed in the meantime.
    func send(expectedID: UUID? = nil, now: Date = Date()) {
        guard step == .review, isCommitAllowed(now: now), let send = selectedSend, let wallet else { return }
        if let expectedID, send.id != expectedID { return }
        let generation = flowGeneration
        sent = send
        step = .sending
        Task { [weak self] in
            do {
                let outcome = try await wallet.broadcast(send)
                // The wallet published its new balance just before returning.
                // Land on the next run-loop pass, or that change would cut
                // the face swap.
                try? await Task.sleep(for: .milliseconds(1))
                guard let self, self.flowGeneration == generation else { return }
                switch outcome {
                case .sent:
                    self.sentAt = Date()
                    self.step = .sent
                    let wait = await wallet.usualWait(
                        forTransaction: send.txid, fee: send.fee, sentAt: self.sentAt ?? Date()
                    )
                    guard self.flowGeneration == generation else { return }
                    self.expectedWait = wait
                case .unconfirmed:
                    self.step = .unconfirmed
                }
            } catch {
                try? await Task.sleep(for: .milliseconds(1))
                guard let self, self.flowGeneration == generation else { return }
                self.failureMessage = error.userFacingWalletMessage
                self.step = .failed
            }
        }
    }

    /// Try Again after a failure: the payment built for the failed try is
    /// gone, so the review builds it again.
    func retry() {
        guard step == .failed else { return }
        let amount = preparedAmount
        sent = nil
        failureMessage = nil
        prepared = [:]
        step = .review
        commitAllowedAt = Date().addingTimeInterval(Self.commitGuard)
        loadFees(for: amount)
    }
}

private extension Result where Success == PreparedSend, Failure == WalletError {
    /// Building the payment failed because the server could not be asked.
    var isServerUnreachable: Bool {
        if case .failure(.serverUnreachable) = self { return true }
        return false
    }
}
