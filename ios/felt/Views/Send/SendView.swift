import AVFoundation
import SwiftUI

/// The Send tab. An on chain payment starts from an address, so the tab does
/// too: it opens on a block with the camera live in its face (`SendWindow`),
/// with Paste and Enter address under it. Read, the address shows whole under
/// its code for a beat; then the block shrinks into the recipient's mark, the
/// address comes to sit beside it, and the amount is entered under them.
/// Continue trades the keypad for the fee speeds, and Send for what happened:
/// every step is the same page, with Back between them. Nothing slides up
/// over it.
///
/// A destination that comes from outside the tab (a scan on the Wallet tab, a
/// `bitcoin:` link) is taken the same way, without the beat. A link that names
/// its amount lands on the review.
///
/// The steps and their rules are `SendFlow`'s.
struct SendView: View {
    /// This tab is the one showing.
    var isSelected = true

    @EnvironmentObject var walletManager: WalletManager
    @EnvironmentObject var navigationManager: NavigationManager
    @ObservedObject private var settings = SettingsManager.shared
    @ObservedObject private var priceService = PriceService.shared
    @ObservedObject private var vault = VaultManager.shared
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.openURL) private var openURL
    @Environment(\.dynamicTypeSize) private var typeSize

    @StateObject private var flow: SendFlow
    @StateObject private var scanner = ScannerViewModel()
    @State private var cameraAuthorization: CameraAuthorizationState
    @State private var cameraFailure: String?
    @State private var showsEnterAddress = false
    /// An address accepted in the sheet, taken once the sheet has closed.
    @State private var typedRequest: BitcoinRequest?
    /// A finger is on the recipient's mark.
    @State private var recipientPressed = false
    /// The address as it is set on the page, measured: where it travels to
    /// beside the mark depends on how wide and tall it stands.
    @State private var addressSize: CGSize = .zero
    /// The page's width, and how wide two of the address's groups are set:
    /// together they say whether the address still fits beside the mark.
    @State private var pageWidth: CGFloat = 0
    @State private var groupPairWidth: CGFloat = 0
    /// How tall the words under the window stand: one line of hint at most
    /// sizes, several at the largest, and a read address taller still.
    @State private var wordsHeight: CGFloat = 0
    /// True while Face ID or passcode confirmation is in progress before sending.
    @State private var isAuthenticatingSend = false
    /// Measured tab viewport height so compact screens (such as iPhone SE)
    /// enable scrolling before the keypad and footer clip.
    @State private var viewportHeight: CGFloat = 0
    #if DEBUG
    /// The catalog's stand-in for the wallet seeing the payment's block.
    @State private var previewLandedHeight: UInt32?
    private var previewLandsAfter: TimeInterval?
    #endif

    /// The recipient's mark: the block at the height of the address's two lines.
    @ScaledMetric(relativeTo: .subheadline) private var markSide: CGFloat = 44

    /// The block on the landing: about the Receive tab's code.
    static let windowSide: CGFloat = 264

    /// At the largest text sizes the room beside the mark no longer holds two
    /// of the address's groups on a line. Beside it the address then ran one
    /// group to a line down the whole first screen, and the amount was a
    /// scroll away. From there the address goes under the mark, with the
    /// page's full width.
    private var stacksRecipient: Bool {
        guard pageWidth > 0, groupPairWidth > 0 else { return false }
        return groupPairWidth > RecipientPlace(width: pageWidth, markSide: markSide, words: .zero).wordsWidth
    }

    private func recipientPlace(width: CGFloat) -> RecipientPlace {
        let stacked = stacksRecipient
        return RecipientPlace(
            width: width,
            markSide: stacked ? min(markSide, RecipientPlace.stackedMarkCap) : markSide,
            words: addressSize,
            stacked: stacked
        )
    }

    init(isSelected: Bool = true) {
        self.isSelected = isSelected
        _flow = StateObject(wrappedValue: SendFlow())
        _cameraAuthorization = State(initialValue: Self.currentCameraAuthorization)
    }

    // MARK: Amount

    /// The unit the keypad is entering in: fiat only when fiat is enabled,
    /// primary, AND a live price is loaded, else bitcoin.
    private var entryUnit: AmountDisplayPrimary {
        (settings.showFiatBalance && settings.amountDisplayPrimary == .fiat
            && priceService.isEnabled && priceService.btcPriceUSD > 0) ? .fiat : .sats
    }

    private var enteredSats: UInt64 { flow.enteredSats(balance: walletManager.balance) }

    /// The amount on show: what was sent, what the review's payment carries,
    /// what Max leaves after the fee, or what is on the keypad.
    private var shownSats: UInt64 {
        if let sent = flow.sent { return sent.amount }
        if flow.step == .review, let send = flow.selectedSend { return send.amount }
        return flow.maxAfterFee ?? enteredSats
    }

    /// The keys as typed, while they are being typed. Max, everything after
    /// the keypad, and sub-cent link amounts whose fiat string is empty show
    /// a worked-out amount instead so the hero never reads "$0" while enabled.
    private var entryRaw: String? {
        guard flow.step == .amount, !flow.isUsingMax else { return nil }
        if flow.requestedSats != nil, flow.amountString.isEmpty { return nil }
        return flow.amountString
    }

    private var exceedsBalance: Bool {
        flow.step == .amount && enteredSats > 0 && enteredSats > walletManager.balance
    }

    private var canContinue: Bool {
        walletManager.isRuntimeReady && enteredSats > 0 && !exceedsBalance && vaultNote == nil
            && flow.destination.map {
                vault.allowsPayment(to: $0.address, amount: enteredSats)
            } ?? false
    }

    /// A note about the amount, said in the conversion line's place.
    private var amountNote: AmountNote? {
        switch flow.step {
        case .amount:
            if exceedsBalance { return AmountNote(text: "Not enough bitcoin", severity: .caution) }
            return vaultNote.map { AmountNote(text: $0, severity: .caution) }
        case .review:
            if let vaultNote {
                return AmountNote(text: vaultNote, severity: .caution)
            }
            if flow.feesUnavailable {
                return AmountNote(text: WalletError.feesUnavailable.userFacingWalletMessage, severity: .caution)
            }
            if !flow.isLoadingFees, case .failure(let error) = flow.selected {
                return AmountNote(text: error.userFacingWalletMessage, severity: .caution)
            }
            if !flow.isLoadingFees, let send = flow.selectedSend, send.hasUnusuallyHighFee {
                return AmountNote(text: "Network fee is unusually high", severity: .caution)
            }
            return nil
        default:
            return nil
        }
    }

    private var vaultCheckSats: UInt64 {
        if flow.step == .review, let send = flow.selectedSend {
            return send.amount
        }
        return enteredSats
    }

    /// What stops a payment into the vault. A vault takes one payment, and it
    /// has to be worth the fee of moving it back.
    private var vaultNote: String? {
        guard let destination = flow.destination else { return nil }
        if vault.isUsedVault(destination.address) { return "This vault was used already" }
        guard vault.isVault(destination.address) else { return nil }
        if vault.status != nil { return "The vault already holds bitcoin" }
        guard vaultCheckSats > 0, vaultCheckSats < vault.minimumAmount else { return nil }
        return "The vault takes \(format(vault.minimumAmount)) or more"
    }

    private var canSendReview: Bool {
        guard flow.step == .review,
              !flow.isLoadingFees,
              !isAuthenticatingSend,
              let send = flow.selectedSend,
              let destination = flow.destination,
              vaultNote == nil else {
            return false
        }
        return vault.allowsPayment(to: destination.address, amount: send.amount)
    }

    /// Nothing to spend and nothing started: the window gives way to the
    /// empty state. Only once the wallet's history has been read, so a funded
    /// wallet never flashes it on launch.
    private var showsEmptyState: Bool {
        walletManager.hasLoadedTransactions && walletManager.balance == 0 && flow.step == .landing
    }

    /// From the largest standard text sizes up, or on compact screens like
    /// iPhone SE, the page scrolls so the keypad and footer stay reachable.
    /// Elsewhere it stays fixed so the keypad answers touches immediately.
    private var scrolls: Bool {
        typeSize >= .xxLarge || (viewportHeight > 0 && viewportHeight < 610)
    }

    /// The tab's name, and "Review" while the payment is checked over. Never
    /// empty: a bar with nothing in it gives its room up, and the whole page
    /// would jump up as the payment went.
    private var title: String {
        flow.step == .review ? "Review" : "Send"
    }

    var body: some View {
        NavigationStack {
            Group {
                if showsEmptyState {
                    SendEmptyState()
                        .frame(maxHeight: .infinity)
                        .transition(.opacity)
                } else if scrolls {
                    GeometryReader { proxy in
                        ScrollView {
                            page.frame(minHeight: proxy.size.height)
                        }
                        .scrollBounceBehavior(.basedOnSize)
                        .scrollIndicators(.hidden)
                    }
                    .transition(.opacity)
                } else {
                    page.transition(.opacity)
                }
            }
            .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade, value: showsEmptyState)
            .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { viewportHeight = $0 }
            .screenTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbarBackground(.hidden, for: .navigationBar)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    if flow.canGoBack {
                        Button(action: back) {
                            Image(systemName: "chevron.backward")
                                .font(.body.weight(.semibold))
                                .toolbarIconTapTarget()
                        }
                        .accessibilityLabel("Back")
                        .accessibilityIdentifier("send-back")
                    }
                }
                .withoutSharedBackground()
            }
            .sheet(isPresented: $showsEnterAddress, onDismiss: enterAddressDidDismiss) {
                SendToSheet(
                    check: { walletManager.parseRequest($0) },
                    onAccept: { typedRequest = $0 }
                )
            }
        }
        .accessibilityIdentifier("send-screen")
        .onAppear {
            flow.wallet = walletManager
            if flow.step == .review, flow.prepared.isEmpty, !flow.isLoadingFees, !flow.feesUnavailable {
                flow.loadFees()
            }
        }
        .onChange(of: entryUnit, initial: true) { _, unit in
            flow.setEntryUnit(unit, balance: walletManager.balance)
        }
        .onChange(of: walletManager.balance) { _, balance in
            flow.balanceChanged(balance)
        }
        .onChange(of: walletManager.network) { _, _ in
            flow.reset()
        }
        .onChange(of: navigationManager.incomingRequest, initial: true) { _, request in
            guard request != nil, let incoming = navigationManager.consumeIncomingRequest() else { return }
            flow.wallet = walletManager
            // A payment that has gone is done with: the new one starts clean.
            if flow.hasCommitted, flow.step != .sending { flow.reset() }
            flow.take(incoming.request, holding: false, returningToVault: incoming.returnsToVault)
        }
        .onChange(of: wantsCamera, initial: true) { _, wants in
            if wants { refreshCameraAuthorization() }
        }
        .onChange(of: scanner.completedScan) { _, completed in
            guard let completed else { return }
            handleScan(completed.content)
        }
        .onChange(of: flow.step) { old, new in
            // Back at the window, the camera looks again.
            if new == .landing, old != .landing { scanner.reset() }
        }
        .onChange(of: isSelected) { _, selected in
            // Leaving a finished payment is Done.
            if !selected, flow.step == .sent || flow.step == .unconfirmed { flow.reset() }
        }
        .onDisappear { scanner.cancelScheduledTasks() }
        #if DEBUG
        .task {
            // The catalog's landing: the block comes a moment in.
            guard let previewLandsAfter else { return }
            try? await Task.sleep(for: .seconds(previewLandsAfter))
            previewLandedHeight = 978_930
        }
        #endif
    }

    // MARK: The page

    /// The window or the recipient's mark, over whichever face is under it.
    /// The block and the address are the same views throughout, so they can
    /// travel; the faces under them trade places by a staged fade and never move.
    private var page: some View {
        ZStack(alignment: .top) {
            ZStack {
                if flow.isPaying {
                    // When the address was read on the tab, wait for the mark
                    // to clear the amount (`FeltMotion.payFaceIn`). External
                    // handoffs (`!flow.animatesPageTurn`) land at once.
                    payFace.transition(.asymmetric(
                        insertion: flow.animatesPageTurn
                            ? .opacity.animation(FeltMotion.payFaceIn)
                            : .identity,
                        removal: SharedAxis.fadeThroughOut
                    ))
                } else {
                    landingFace.transition(SharedAxis.fadeThrough)
                }
            }
            .animation(
                !flow.animatesPageTurn ? nil : (reduceMotion ? FeltMotion.reducedFade : FeltMotion.reflow),
                value: flow.isPaying
            )

            recipientUnit

            if flow.step == .reading {
                // The hold is for looking, not for waiting: a tap anywhere
                // on the page turns it now.
                Color.clear
                    .contentShape(Rectangle())
                    .onTapGesture { flow.finishReading() }
                    .accessibilityHidden(true)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { pageWidth = $0 }
        .background {
            // Two of the address's groups, set as the address is, to measure.
            Text(verbatim: "0000 0000")
                .feltText(.monoBody)
                .fixedSize()
                .hidden()
                .accessibilityHidden(true)
                .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { groupPairWidth = $0 }
        }
    }

    // MARK: The window, and the mark it becomes

    private var windowFace: SendWindowFace {
        if let address = flow.destination?.address, flow.step != .landing {
            return flow.isPaying ? .mark(address) : .code(address)
        }
        return cameraIsLive ? .camera : .unread
    }

    /// The block with its words under it on the landing; the mark with the
    /// address beside it on the page that follows. They are the same two views
    /// throughout, laid out once where the landing has them. The page that
    /// follows moves them by scale and offset alone (`FeltMotion.markCarry`),
    /// so nothing is laid out or drawn again while they travel. Reduce Motion:
    /// nothing travels; one fades out as the other fades in.
    private var recipientUnit: some View {
        GeometryReader { proxy in
            let paying = flow.isPaying
            let place = recipientPlace(width: proxy.size.width)
            ZStack(alignment: .topLeading) {
                SendWindow(face: windowFace, side: Self.windowSide) {
                    cameraPreview
                }
                .scaleEffect(paying ? place.markScale : 1, anchor: .topLeading)
                .offset(paying ? place.mark : place.window)

                recipientWords(beside: place.wordsWidth)
                    .frame(width: proxy.size.width)
                    .frame(minHeight: RecipientPlace.minimumRow)
                    .offset(paying ? place.wordsBesideMark : place.wordsUnderWindow)
            }
            .opacity(recipientPressed ? 0.5 : 1)
            .accessibilityHidden(recipientIsButton || paying)
            .animation((reduceMotion || !flow.animatesPageTurn) ? nil : FeltMotion.markCarry, value: paying)
            .animation(reduceMotion ? nil : FeltMotion.press(isPressed: recipientPressed), value: recipientPressed)
            // What VoiceOver is given is laid over the block, so the block
            // under it keeps its identity through the journey.
            .overlay(alignment: .topLeading) {
                if recipientIsButton {
                    // With the camera turned off, the block opens Settings.
                    let target = place.windowFrame
                    Button(action: openCameraSettings) {
                        Color.clear.contentShape(Rectangle())
                    }
                    .buttonStyle(PressReportingStyle(isPressed: $recipientPressed))
                    .frame(width: target.width, height: target.height)
                    .offset(x: target.minX, y: target.minY)
                    .accessibilityLabel("Camera access is off")
                    .accessibilityHint("Opens Settings")
                    .accessibilityIdentifier("send-camera-off")
                } else if paying {
                    // Who is being paid, read whole as one thing. It is not a
                    // button: Back is the one way back, so a touch on the
                    // address while checking it does nothing.
                    Color.clear
                        .frame(width: place.markRow.width, height: place.markRow.height)
                        .offset(x: place.markRow.minX, y: place.markRow.minY)
                        .allowsHitTesting(false)
                        .accessibilityElement()
                        .accessibilityLabel(recipientLabel)
                        .accessibilityIdentifier("send-recipient")
                }
            }
            .id(reduceMotion ? (paying ? "mark" : "window") : "unit")
            .transition(.opacity)
        }
        .animation((reduceMotion && flow.animatesPageTurn) ? FeltMotion.reducedFade : nil, value: flow.isPaying)
    }

    /// With the camera turned off, the window opens Settings. Otherwise the
    /// block is only a picture, and so is the mark it becomes.
    private var recipientIsButton: Bool {
        flow.step == .landing && cameraAuthorization == .denied
    }

    private var recipientLabel: String {
        guard let address = flow.destination?.address else { return "Recipient" }
        return "Recipient \(isVaultAddress(address) ? "Quantum vault" : address)"
    }

    private func openCameraSettings() {
        HapticFeedback.selection()
        if let settingsURL = URL(string: UIApplication.openSettingsURLString) {
            openURL(settingsURL)
        }
    }

    private func isVaultAddress(_ address: String) -> Bool {
        vault.isNamedVault(address)
    }

    /// Under the window: what to do, why something was not taken, or the
    /// address just read, whole. Beside the mark: the address. It is never
    /// set wider than the room beside the mark, so the same lines fit both places.
    private func recipientWords(beside width: CGFloat) -> some View {
        ZStack {
            if let address = flow.destination?.address, flow.step != .landing {
                Group {
                    if isVaultAddress(address) {
                        Text("Quantum vault")
                            .font(.body.weight(.medium))
                    } else {
                        // Whole, in groups of four: this is where it is checked.
                        GroupedAddressText(address: address, readingStart: flow.readAt, role: .monoBody)
                    }
                }
                .onGeometryChange(for: CGSize.self) { $0.size } action: { addressSize = $0 }
                .frame(maxWidth: width)
                // Carried, it goes out of sight as it leaves and comes back
                // as it arrives, on the staged fade every face here uses.
                // In sight the whole way it was seen crossing the block's
                // corner. Reduce Motion: it does not travel, so it does not dip.
                .phaseAnimator(
                    [false, true],
                    trigger: (reduceMotion || !flow.animatesPageTurn) ? false : flow.isPaying
                ) { words, hidden in
                    words.opacity(hidden ? 0 : 1)
                } animation: { hidden in
                    hidden ? SharedAxis.stagedOut : SharedAxis.stagedIn
                }
                .transition(flow.animatesPageTurn ? SharedAxis.fadeThrough : .identity)
            } else {
                let words = landingWords
                Text(words.text)
                    .font(.body)
                    .foregroundStyle(words.isCaution ? AnyShapeStyle(ErrorSeverity.caution.noteForeground) : AnyShapeStyle(.secondary))
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.horizontal, 32)
                    .id(words.text)
                    .transition(flow.animatesPageTurn ? SharedAxis.fadeThrough : .identity)
                    .accessibilityIdentifier(words.isCaution ? "send-refusal" : "send-hint")
            }
        }
        // A line of text is moved where it is drawn, so the clock set here is
        // the one the address travels on. It is the carry's: on a slower one
        // the address trailed the block and was still crossing the amount
        // when the amount showed. The words trading places keep their own fades.
        .animation(
            !flow.animatesPageTurn ? nil : (reduceMotion ? FeltMotion.reducedFade : FeltMotion.markCarry),
            value: flow.step
        )
        .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.reflow, value: flow.refusal)
        .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { wordsHeight = $0 }
    }

    private var landingWords: (text: String, isCaution: Bool) {
        if let refusal = flow.refusal { return (refusal, true) }
        switch cameraAuthorization {
        case .denied: return ("Camera access is off. Tap the block to turn it on in Settings, or paste an address.", false)
        case .restricted: return ("The camera can't be used on this iPhone. Paste an address instead.", false)
        case .checking, .requesting, .authorized:
            if let cameraFailure { return (cameraFailure, true) }
            return ("Scan a code or paste an address", false)
        }
    }

    /// The live camera, in the block's face. Only while the tab is waiting for
    /// an address and nothing covers it.
    @ViewBuilder
    private var cameraPreview: some View {
        if cameraIsLive {
            LegacyQRScannerView(
                metadataQueue: scanner.metadataQueue,
                onResult: { [scanner] code in scanner.handleMetadataCode(code) },
                onFailure: { cameraFailure = $0 },
                // A visible camera must be an armed one.
                onAppear: { scanner.reset() }
            )
        }
    }

    // MARK: The landing

    /// The two other ways an address arrives, where the Receive tab has Copy
    /// and Share.
    private var landingFace: some View {
        // Side by side, as Receive's Copy and Share are. At the accessibility
        // sizes two words no longer fit in half the page (Paste broke in the
        // middle), so there the buttons stand one over the other.
        let row = typeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(spacing: 12))
            : AnyLayout(HStackLayout(spacing: 12))
        // The room the block and its words take. The words are measured: at
        // large text the hint runs to several lines and a read address to
        // more, and a fixed room let them run over the buttons.
        let room = RecipientPlace.windowTop + RecipientPlace.windowSide + RecipientPlace.gap
            + max(wordsHeight, RecipientPlace.minimumRow)
        return VStack(spacing: 0) {
            Spacer(minLength: room + 24)
            row {
                Button("Paste", action: paste)
                    .flatSheetSecondaryButton()
                    .accessibilityIdentifier("send-paste")
                Button("Enter address") {
                    HapticFeedback.selection()
                    showsEnterAddress = true
                }
                .flatSheetSecondaryButton()
                .accessibilityIdentifier("send-enter-address")
            }
            // An address is being read: the page is about to turn.
            .disabled(flow.step == .reading)
            .padding(.horizontal)
            .padding(.bottom, 16)
        }
    }

    // MARK: The page after the address

    /// The amount on the mark's margin, Max under it, and then one thing at a
    /// time: the keypad, the speeds, what happened. The amount and the
    /// recipient above it keep their places through all three.
    private var payFace: some View {
        VStack(alignment: .leading, spacing: 0) {
            markRoom

            CurrencyAmountDisplay(
                sats: shownSats,
                primary: $settings.amountDisplayPrimary,
                entryRaw: entryRaw,
                isDimmed: exceedsBalance,
                note: amountNote,
                holdsNoteLine: true,
                alignment: .leading
            )
            .animation(reduceMotion ? FeltMotion.crossFade : FeltMotion.flip, value: amountNote)
            .accessibilityIdentifier("send-amount")
            // Kept off the screen's edges, so a long amount shrinks to fit
            // instead of running under them.
            .padding(.horizontal, HeroAmountMetrics.sideInset)
            .padding(.top, 14)

            if flow.step == .amount, walletManager.balance > 0 {
                MaxCapsule(isOn: flow.isUsingMax, detail: maxDetail) {
                    HapticFeedback.selection()
                    flow.toggleMax(balance: walletManager.balance)
                }
                // Both margins: on the trailing one a long balance is set
                // smaller before it reaches the screen's edge.
                .padding(.horizontal, HeroAmountMetrics.sideInset)
                .padding(.top, 4)
                .transition(.opacity)
            }

            if flow.hasCommitted {
                statusBlock
                    .frame(maxHeight: .infinity)
                    .transition(SharedAxis.fadeThrough)
            } else {
                Spacer(minLength: 12)
                entryOrSpeeds
            }

            footer
        }
        .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.reflow, value: flow.step)
    }

    /// The room the mark and the address take at the top of the page: as
    /// tall as the mark's row stands (`RecipientPlace.markRow`).
    private var markRoom: some View {
        Color.clear
            .frame(height: RecipientPlace.markTop + recipientPlace(width: pageWidth).rowHeight)
            .accessibilityHidden(true)
    }

    /// What Max says after its word: what can be spent, then what the fee
    /// took. Until the fee is known it keeps saying what can be spent, so the
    /// capsule changes its words once and not twice.
    private var maxDetail: String? {
        guard flow.isUsingMax, let send = flow.selectedSend, flow.maxAfterFee != nil else {
            return format(walletManager.balance)
        }
        return "less \(format(send.fee)) fee"
    }

    /// The keypad, then the speeds in its place.
    @ViewBuilder
    private var entryOrSpeeds: some View {
        if flow.step == .review {
            FeeSpeedTiles(
                selected: flow.speed,
                fees: flow.fees,
                isLoading: flow.isLoadingFees,
                onSelect: { flow.choose($0) }
            )
            .padding(.horizontal)
            .transition(SharedAxis.fadeThrough)
        } else {
            // Max's amount is the wallet's, not something typed, and what
            // shows is less the fee. So the keys see nothing typed while Max
            // is on: a digit starts a new amount, and Delete turns Max off.
            // Adding a digit to digits the page was not showing gave an
            // amount nobody asked for.
            NumberPadAmountInput(
                amountString: Binding(
                    get: { flow.isUsingMax ? "" : flow.amountString },
                    set: { flow.type($0) }
                ),
                unit: entryUnit,
                onDeleteWhenEmpty: {
                    if flow.isUsingMax {
                        HapticFeedback.selection()
                        flow.toggleMax(balance: walletManager.balance)
                    } else if flow.requestedSats != nil {
                        HapticFeedback.selection()
                        flow.clearRequestedAmount()
                    }
                }
            )
            .padding(.horizontal, NumberPadMetrics.gutter)
            .transition(SharedAxis.fadeThrough)
        }
    }

    private var statusBlock: some View {
        SendStatusBlock(
            phase: statusPhase,
            sentAt: flow.sentAt,
            expectedWait: flow.expectedWait,
            blocks: walletManager.recentBlocks,
            landedHeight: landedHeight
        )
    }

    private var statusPhase: SendStatusBlock.Phase {
        switch flow.step {
        case .sent: .sent
        case .unconfirmed: .unconfirmed
        case .failed: .failed(message: flow.failureMessage ?? WalletError.broadcastRejected.userFacingWalletMessage)
        default: .sending
        }
    }

    /// The block the sent payment is in, once the wallet has seen it.
    private var landedHeight: UInt32? {
        #if DEBUG
        if let previewLandedHeight { return previewLandedHeight }
        #endif
        guard let sent = flow.sent else { return nil }
        return walletManager.transactions.first { $0.id == sent.txid }?.confirmedHeight
    }

    // MARK: The button

    /// One button's place for the whole page: Continue, then Send, then Done.
    /// Each fades through to the next where it stands.
    private var footer: some View {
        VStack(spacing: 20) {
            if flow.step == .sent, let sent = flow.sent {
                SendFactsLine(fee: format(sent.fee), total: format(sent.total))
                    .padding(.horizontal, 8)
                    .transition(.opacity)
            }
            ZStack {
                switch flow.step {
                case .landing, .reading, .amount:
                    Button("Continue", action: continueToReview)
                        // Quiet tonal fill: the amount is not the commit.
                        .flatSheetSecondaryButton()
                        .disabled(!canContinue)
                        .accessibilityIdentifier("send-continue")
                        .transition(SharedAxis.fadeThrough)
                case .review:
                    if flow.feesUnavailable {
                        Button("Try Again") { flow.loadFees() }
                            .flatSheetSecondaryButton()
                            .accessibilityIdentifier("send-review-retry")
                            .transition(SharedAxis.fadeThrough)
                    } else {
                        // Quiet tonal, as every payment commit is.
                        Button(action: send) {
                            // Two lines at most: the amount may go under
                            // "Send", but shrinks rather than breaking in the
                            // middle of its digits.
                            Text(commitTitle)
                                .lineLimit(2)
                                .minimumScaleFactor(0.4)
                        }
                        .flatSheetSecondaryButton()
                        .disabled(!canSendReview)
                        .accessibilityIdentifier("send-commit")
                        .transition(SharedAxis.fadeThrough)
                    }
                case .sending:
                    // Hold the button's place while the payment goes out, so
                    // Done does not shift the page as it comes in.
                    Button(action: {}) { Text(verbatim: " ") }
                        .flatSheetSecondaryButton()
                        .disabled(true)
                        .opacity(0)
                        .accessibilityHidden(true)
                case .sent:
                    // The payment already happened; Done just clears the tab.
                    Button("Done") { finish(showingHistory: false) }
                        .flatSheetSecondaryButton()
                        .accessibilityIdentifier("payment-status-done")
                        .transition(SharedAxis.fadeThrough)
                case .unconfirmed:
                    // Nothing to retry: History is where the payment shows
                    // until it resolves.
                    Button("View in History") { finish(showingHistory: true) }
                        .flatSheetSecondaryButton()
                        .accessibilityIdentifier("payment-status-history")
                        .transition(SharedAxis.fadeThrough)
                case .failed:
                    Button("Try Again") { flow.retry() }
                        .capsuleButton()
                        .accessibilityIdentifier("payment-status-retry")
                        .transition(SharedAxis.fadeThrough)
                }
            }
        }
        .padding(.horizontal)
        .padding(.top, 12)
        .padding(.bottom, 16)
    }

    private var commitTitle: String {
        guard let send = flow.selectedSend else { return "Send" }
        return "Send \(format(send.amount))"
    }

    private func format(_ sats: UInt64) -> String {
        AmountFormatter.sats(sats, useBitcoinSymbol: settings.useBitcoinSymbol)
    }

    // MARK: The camera

    /// No camera to show: a UI test, or the Simulator, which has none. The
    /// block then wears the drawn code, and Paste and Enter address do the work.
    private static var usesTestCamera: Bool {
        #if targetEnvironment(simulator)
        true
        #elseif DEBUG
        IntegrationTestConfig.shouldUseDeterministicUIRuntime
        #else
        false
        #endif
    }

    private static var currentCameraAuthorization: CameraAuthorizationState {
        CameraAuthorizationState.from(
            authorizationStatus: AVCaptureDevice.authorizationStatus(for: .video),
            usesTestCamera: usesTestCamera
        )
    }

    /// The camera has a reason to run: this tab is showing, it is waiting for
    /// an address, and nothing covers it.
    private var wantsCamera: Bool {
        isSelected && scenePhase == .active && flow.step == .landing && !showsEnterAddress && !showsEmptyState
            // A typed address is on its way from the sheet as it closes. The
            // camera has nothing to look for in that moment, and starting it
            // only to stop it flashed iOS's camera light.
            && typedRequest == nil
    }

    private var cameraIsLive: Bool {
        wantsCamera && cameraAuthorization == .authorized && cameraFailure == nil && !Self.usesTestCamera
    }

    /// Asks for the camera the first time the tab has a use for it.
    private func refreshCameraAuthorization() {
        cameraFailure = nil
        let next = Self.currentCameraAuthorization
        guard next == .checking else {
            cameraAuthorization = next
            return
        }
        guard cameraAuthorization != .requesting else { return }
        cameraAuthorization = .requesting
        Task { @MainActor in
            let granted = await AVCaptureDevice.requestAccess(for: .video)
            cameraAuthorization = granted ? .authorized : .denied
        }
    }

    /// A code the camera read. One that is not an address is said under the
    /// window, and the camera looks again.
    private func handleScan(_ content: String) {
        guard scanner.isScanning, flow.step == .landing else { return }
        scanner.disarm()
        if let refusal = flow.read(content) {
            HapticFeedback.notification(.error)
            scanner.scheduleReset(after: SendFlow.refusalHold(for: refusal.message))
        } else {
            HapticFeedback.notification(.success)
        }
    }

    // MARK: Actions

    /// The clipboard is only read when asked: a tap on Paste, never on arrival.
    private func paste() {
        HapticFeedback.selection()
        guard let pasted = UIPasteboard.general.string?
            .trimmingCharacters(in: .whitespacesAndNewlines), !pasted.isEmpty else {
            flow.refuse(BitcoinRequestError.notBitcoinAddress.message)
            return
        }
        if flow.read(pasted) == nil { HapticFeedback.notification(.success) }
    }

    /// The sheet is gone, so the address it gave can be read on the page.
    private func enterAddressDidDismiss() {
        guard let request = typedRequest else { return }
        typedRequest = nil
        flow.take(request, holding: true)
    }

    private func continueToReview() {
        guard canContinue else { return }
        HapticFeedback.selection()
        flow.continueToReview(balance: walletManager.balance)
    }

    /// With App Lock's sending switch on, Face ID or the passcode comes
    /// first; a cancelled check leaves the review as it was.
    private func send() {
        guard canSendReview, flow.isCommitAllowed(), let targetSend = flow.selectedSend else { return }
        HapticFeedback.selection()
        let settings = SettingsManager.shared
        guard settings.appLockEnabled, settings.lockBeforeSending else {
            flow.send(expectedID: targetSend.id)
            return
        }
        isAuthenticatingSend = true
        Task { @MainActor in
            defer { isAuthenticatingSend = false }
            guard await AppLockManager.shared.authenticateToSend() else { return }
            guard flow.step == .review,
                  !flow.isLoadingFees,
                  let current = flow.selectedSend,
                  current.id == targetSend.id,
                  let destination = flow.destination,
                  vaultNote == nil,
                  vault.allowsPayment(to: destination.address, amount: current.amount) else {
                return
            }
            flow.send(expectedID: targetSend.id)
        }
    }

    private func back() {
        HapticFeedback.selection()
        if flow.back() {
            navigationManager.openVault()
        }
    }

    /// Done: clear the tab, and return to the wallet (or the vault it paid).
    private func finish(showingHistory: Bool) {
        let paidTheVault = flow.destination.map { vault.isVault($0.address) } ?? false
        flow.reset()
        if showingHistory {
            navigationManager.openHistory()
        } else if paidTheVault {
            navigationManager.openVault()
        } else {
            navigationManager.selectedTab = .wallet
        }
    }
}

/// Where the block and the address stand: under the nav bar on the landing,
/// and as the mark and its address at the top of the page that follows. The
/// block is laid out once, at the landing's size; the mark is the same block
/// scaled down, so going from one to the other is a scale and an offset.
struct RecipientPlace {
    /// The page's width.
    let width: CGFloat
    /// The mark's side: the block at the height of the address's lines.
    let markSide: CGFloat
    /// The address as set, once measured.
    let words: CGSize
    /// The address stands under the mark and not beside it: the largest text
    /// sizes, where the room beside the mark is too narrow for it.
    var stacked = false

    static let windowSide: CGFloat = SendView.windowSide
    static let windowTop: CGFloat = 10
    static let markTop: CGFloat = 8
    static let gap: CGFloat = 12
    /// A row a finger can find.
    static let minimumRow: CGFloat = 44
    static let trailing: CGFloat = 16
    /// Between the mark and the address under it.
    static let stackGap: CGFloat = 8
    /// The mark is a picture, not text. Where the address goes under it, it
    /// stops growing here and leaves the room to the address.
    static let stackedMarkCap: CGFloat = 72

    private var leading: CGFloat { HeroAmountMetrics.sideInset }
    /// What the mark and its address take: one row, or the mark with the
    /// address under it.
    var rowHeight: CGFloat {
        stacked
            ? markSide + Self.stackGap + max(words.height, Self.minimumRow)
            : max(markSide, words.height, Self.minimumRow)
    }

    var markScale: CGFloat { markSide / Self.windowSide }

    /// The block, centred under the nav bar.
    var window: CGSize { CGSize(width: (width - Self.windowSide) / 2, height: Self.windowTop) }
    var windowFrame: CGRect {
        CGRect(x: window.width, y: window.height, width: Self.windowSide, height: Self.windowSide)
    }
    /// The mark, on the page's leading margin.
    var mark: CGSize {
        CGSize(width: leading, height: Self.markTop + (stacked ? 0 : (rowHeight - markSide) / 2))
    }
    /// The mark and its address, as one row to press.
    var markRow: CGRect {
        CGRect(x: leading, y: Self.markTop, width: max(0, width - leading - Self.trailing), height: rowHeight)
    }

    /// The room for the address: beside the mark, or the page between its
    /// margins when it goes under. It is set no wider than this anywhere, so
    /// its lines break the same under the window.
    var wordsWidth: CGFloat {
        max(0, width - leading - Self.trailing - (stacked ? 0 : markSide + Self.gap))
    }

    /// The words' row, full width and centred, under the block.
    var wordsUnderWindow: CGSize { CGSize(width: 0, height: Self.windowTop + Self.windowSide + Self.gap) }
    /// The same row moved so the address starts beside the mark, centred on
    /// the mark's row. It is centred in its row, so it moves by the
    /// difference between where its leading edge is and where it belongs.
    var wordsBesideMark: CGSize {
        let row = max(words.height, Self.minimumRow)
        if stacked {
            // Under the mark, on its margin.
            return CGSize(
                width: leading - (width - words.width) / 2,
                height: Self.markTop + markSide + Self.stackGap
            )
        }
        return CGSize(
            width: (leading + markSide + Self.gap) - (width - words.width) / 2,
            height: Self.markTop + (rowHeight - row) / 2
        )
    }
}

/// A clear button that tells its owner while a finger is on it, so what it
/// covers can answer the press itself.
private struct PressReportingStyle: ButtonStyle {
    @Binding var isPressed: Bool

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .onChange(of: configuration.isPressed) { _, pressed in
                isPressed = pressed
            }
    }
}

#if DEBUG
extension SendView {
    /// A step of the tab with made-up values, for the debug catalog.
    enum Preview {
        case sendTo, amount, review, insufficient, feesUnavailable, sending, sent, landing, landed, failed, unconfirmed
    }

    init(preview: Preview, data: CatalogData = .demo) {
        let sample = CatalogSamples.send(data)
        let address = sample.address
        func send(_ fee: UInt64) -> PreparedSend {
            PreparedSend(id: UUID(), address: address, amount: sample.amount, fee: fee, txid: "preview")
        }
        var results: [FeeSpeed: Result<PreparedSend, WalletError>] = [:]
        for speed in FeeSpeed.allCases {
            results[speed] = sample.fees[speed].map { .success(send($0)) } ?? .failure(.insufficientFunds)
        }
        var step = SendFlow.Step.review
        var feesUnavailable = false
        switch preview {
        case .sendTo: step = .landing
        case .amount: step = .amount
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
        let sent = send(sample.fees[.normal] ?? sample.fees.values.min() ?? 705)
        let flow: SendFlow
        if step == .landing {
            flow = SendFlow()
        } else {
            flow = SendFlow(
                preview: step,
                destination: BitcoinRequest(address: address, amountSats: nil),
                amount: sample.amount,
                prepared: results,
                feesUnavailable: feesUnavailable,
                sent: step == .review || step == .amount ? nil : sent,
                sentAt: step == .sent ? Date().addingTimeInterval(-sample.sentAgo) : nil,
                expectedWait: step == .sent ? 10 * 60 : nil
            )
        }
        self.isSelected = true
        _flow = StateObject(wrappedValue: flow)
        _cameraAuthorization = State(initialValue: Self.currentCameraAuthorization)
        if preview == .landed { _previewLandedHeight = State(initialValue: 978_930) }
        if preview == .landing { previewLandsAfter = 3 }
    }
}
#endif
