import ShrincsKit
import SwiftUI

/// Experimental Liquid SHRINCS vault screen aligned 1:1 with `VaultIntroView`
/// and `VaultView`:
/// - Empty: tree visual on top, title + one line, "What to know", single bottom CTA.
/// - Active: hero amount, one line, the vault's picture and the words under
///   it, the move's timeline under them (only once a spend is sent), spend
///   rows, "What is happening", and one single bottom CTA.
///
/// A spend is signed in place: the picture's live leaf opens into its 64 hash
/// chains and folds back (`ShrincsVaultPicture`). No screen is pushed, and the
/// title and the line under the amount hold still while it plays.
struct ShrincsVaultView<TopAccessory: View>: View {
    @ObservedObject var controller: ShrincsVaultController
    var way: VaultIntroView.Way = .moveIn
    var onMoveIn: (() -> Void)? = nil
    var onReceive: (() -> Void)? = nil
    var onDone: (() -> Void)? = nil
    private let topAccessory: TopAccessory
    @ObservedObject private var settings = SettingsManager.shared
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var showsDirectDeposit = false
    /// The picture's words have said Liquid confirmed; the line under the amount follows them.
    @State private var liquidAnswered = true
    @State private var directDepositHeight: CGFloat = 0
    /// The move's finish is on screen (`VaultMoveFinish`).
    @State private var finishShown = false
    /// Bitcoin was seen moving in while this screen was open, so its finish
    /// stays once it locks, until the screen is left.
    @State private var heldMoveIn = false
    @State private var appearedAt = Date()

    init(
        controller: ShrincsVaultController,
        way: VaultIntroView.Way = .moveIn,
        onMoveIn: (() -> Void)? = nil,
        onReceive: (() -> Void)? = nil,
        onDone: (() -> Void)? = nil,
        @ViewBuilder topAccessory: () -> TopAccessory
    ) {
        self.controller = controller
        self.way = way
        self.onMoveIn = onMoveIn
        self.onReceive = onReceive
        self.onDone = onDone
        self.topAccessory = topAccessory()
    }

    private var state: ShrincsVaultState { controller.state }

    var body: some View {
        content
            .softBottomBar {
                VStack(spacing: 12) {
                    if let error = controller.errorMessage {
                        InlineNotice(message: error, severity: .error)
                            .accessibilityIdentifier("shrincs-notice")
                    }
                    action
                        .id(actionKey)
                        .transition(.opacity)
                }
                // Done follows the words and the line under the amount, last.
                .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade.delay(actionKey == 6 ? 0.12 : 0), value: actionKey)
                .frame(maxWidth: .infinity)
                .padding(.horizontal)
                .padding(.top, 8)
                .padding(.bottom, 16)
            }
            // The title names the place and holds still while a spend is
            // signed: the heading under the picture says the stage.
            .navigationTitle("Quantum vault")
            .navigationBarTitleDisplayMode(.inline)
            .onChange(of: state.stage) { _, stage in
                if case .protected = stage, showsDirectDeposit {
                    showsDirectDeposit = false
                }
                if case .funding = stage { heldMoveIn = true }
            }
            .onAppear {
                appearedAt = Date()
                if case .funding = state.stage { heldMoveIn = true }
            }
            // A finished move resets once its screen is left: there is no
            // Done to tap, and the vault never sits on an old move.
            .onDisappear {
                if case .confirmed = state.stage { controller.resetAfterConfirm() }
                heldMoveIn = false
                finishShown = false
            }
            .task(id: finishReached) { await moveToFinish() }
            .sheet(isPresented: $showsDirectDeposit) {
                directDepositSheet
            }
    }

    private var directDepositAddress: String {
        state.stagingAddress.isEmpty ? state.address : state.stagingAddress
    }

    private var directDepositSheet: some View {
        ActivityDetailSheet(
            title: "Liquid vault address",
            contentHeight: directDepositHeight,
            fitsContent: true
        ) {
            ScrollView {
                VStack(spacing: 20) {
                    PaymentCodeCard(
                        content: directDepositAddress,
                        size: typeSize.isAccessibilitySize ? 168 : 208,
                        onCopy: copyDirectAddress,
                        onShare: copyDirectAddress
                    )
                    .padding(.top, 8)

                    VStack(spacing: 8) {
                        // In groups of four, as the Receive tab shows an address:
                        // one unbroken run wrapped with hyphens it does not have.
                        GroupedAddressText(address: directDepositAddress)
                            .accessibilityElement(children: .ignore)
                            .accessibilityLabel("Liquid vault address")
                            .accessibilityValue(directDepositAddress)
                            .accessibilityIdentifier("shrincs-direct-address")

                        Text(
                            controller.isMainnet
                                ? "Send L-BTC to this confidential Liquid address (27,000 sat or more). felt automatically locks it into your SHRINCS Simplicity vault."
                                : "Send Liquid Testnet L-BTC to this confidential address. felt automatically locks it into your SHRINCS vault."
                        )
                        .cashuText(.caption)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                        .fixedSize(horizontal: false, vertical: true)
                    }
                    .padding(.horizontal, 8)

                    Button("Copy address", action: copyDirectAddress)
                        .flatSheetSecondaryButton()
                        .accessibilityIdentifier("shrincs-copy-direct-address")
                }
                .padding(.horizontal, 20)
                .padding(.bottom, 16)
                .contentFitMeasured { directDepositHeight = $0 }
            }
            .scrollBounceBehavior(.basedOnSize)
            .task {
                while !Task.isCancelled {
                    try? await Task.sleep(for: .seconds(8))
                    await controller.refresh()
                }
            }
        }
    }

    private func copyDirectAddress() {
        guard !directDepositAddress.isEmpty else { return }
        UIPasteboard.general.string = directDepositAddress
        HapticFeedback.notification(.success)
        ConfirmationToast.show("Copied Liquid address")
    }

    private var content: some View {
        VStack(spacing: 0) {
            topAccessory
            ScrollView {
                if finishShown {
                    finishBody
                        .transition(reduceMotion ? .opacity : .opacity.combined(with: .offset(y: 6)))
                } else if isEmptyOrLoading {
                    emptyBody
                } else {
                    activeBody
                        .transition(.opacity)
                }
            }
            .refreshable {
                await controller.refresh()
                await controller.refreshBlockstreamCheck()
            }
            .scrollBounceBehavior(.basedOnSize)
            .accessibilityIdentifier("shrincs-vault-screen")
        }
    }

    // MARK: - Empty state (matches VaultIntroView 1:1)

    private var emptyBody: some View {
        VStack(alignment: .leading, spacing: 0) {
            VStack(spacing: 12) {
                ShrincsVaultPicture(leaf: max(state.nextLeaf, 1), stateless: state.activePath.isStateless)
                    .padding(.top, 8)

                VStack(spacing: 4) {
                    Text("Nothing in the Vault")
                        .font(.title2.weight(.semibold))
                        .multilineTextAlignment(.center)
                        .accessibilityAddTraits(.isHeader)
                    Text("Bitcoin here is locked by SHRINCS hash chains and verified by Simplicity on \(state.networkLabel).")
                        .font(.body)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            .padding(.horizontal, 8)
            .padding(.top, 12)
            .frame(maxWidth: .infinity)

            SectionHeader(title: "What to know")
                .padding(.top, 36)
                .padding(.bottom, 18)
            VaultFactList(facts: ShrincsVaultFacts.items(for: state.network))
        }
        .padding(.horizontal, 24)
        .padding(.bottom, 24)
        .frame(maxWidth: 560, alignment: .leading)
        .frame(maxWidth: .infinity)
    }

    // MARK: - Active state (matches VaultView 1:1)

    private var activeBody: some View {
        VStack(spacing: 0) {
            if state.amountSats > 0 || state.stage != .funding {
                // While it moves back out, the amount on its way, not the
                // empty vault it left: the bitcoin is not anywhere else yet.
                AmountLockup(
                    parts: AmountFormatter.satsParts(controller.shownSats, useBitcoinSymbol: settings.useBitcoinSymbol),
                    role: .amountHero
                )
                .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.valueRoll, value: controller.shownSats)
                .padding(.top, HeroAmountMetrics.topInset)
                .padding(.horizontal, HeroAmountMetrics.sideInset)
            } else {
                Text("Moving bitcoin in")
                    .font(.title2.weight(.semibold))
                    .multilineTextAlignment(.center)
                    .padding(.top, HeroAmountMetrics.topInset)
                    .padding(.horizontal, HeroAmountMetrics.sideInset)
            }

            Text(statusLine)
                .contentTransition(.opacity)
                // Just after the picture's words, when they change together.
                .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade.delay(0.06), value: statusLine)
                .accessibilityHidden(statusLine == Self.heldLine)
                .lineLimit(typeSize.isAccessibilitySize ? nil : 1)
                .minimumScaleFactor(0.6)
                .multilineTextAlignment(.center)
                .cashuText(.body)
                .monospacedDigit()
                .foregroundStyle(isConfirmed ? Color.green : .secondary)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.top, 6)
                .padding(.horizontal, 24)

            // The picture says each stage itself, and a spend is signed in it:
            // its words keep one height, so nothing under them moves.
            ShrincsVaultPicture(
                leaf: pictureLeaf,
                stateless: displayedPath.isStateless,
                phase: picturePhase,
                caption: ShrincsVaultPicture.Caption(
                    network: state.networkLabel,
                    movingIn: state.stage == .funding,
                    signingMs: state.lastSigningMs,
                    progress: controller.sendProgress,
                    swapsBack: controller.isMainnet,
                    timelineBelow: timeline != nil
                ),
                onAnswered: { liquidAnswered = $0 }
            )
            .padding(.top, 40)
            .padding(.horizontal, 24)

            // The move, step by step, right under the picture's heading: it
            // arrives open as felt first asks Blockstream about the spend,
            // and folds to one line once the move is done.
            if let timeline {
                ShrincsMoveTimelineCard(
                    timeline: timeline,
                    check: blockstreamCheck,
                    blockstreamUnreachable: blockstreamUnreachable,
                    lastBlock: controller.lastBlockTime
                )
                .padding(.top, 20)
                .padding(.horizontal, 20)
                .transition(reduceMotion ? .opacity : .opacity.combined(with: .offset(y: 8)))
            }

            // The row keeps its place while a spend is signed, so nothing
            // under the picture moves while it plays; it only cannot be tapped.
            if isProtected || isSigning, !controller.isMainnet {
                seedRestoreRow
                    .disabled(isSigning)
                    .opacity(isSigning ? 0.45 : 1)
                    .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade, value: isSigning)
                    .padding(.top, 20)
                    .padding(.horizontal, 20)
            }

            if let txid = state.spendTxid, isBroadcastOrConfirmed {
                liquidReceiptRows(txid: txid)
                    .padding(.top, 20)
                    .padding(.horizontal, 20)
            }

            VStack(alignment: .leading, spacing: 0) {
                SectionHeader(title: "Signature footprint")
                    .padding(.bottom, 16)
                ShrincsFootprintStrip(activePath: displayedPath, confirmed: isConfirmed)
            }
            .padding(.top, 28)
            .padding(.horizontal, 24)

            VStack(alignment: .leading, spacing: 0) {
                SectionHeader(title: "What is happening")
                    .padding(.bottom, 18)
                VaultFactList(facts: ShrincsVaultFacts.items(for: state.network))
            }
            .padding(.top, 28)
            .padding(.horizontal, 24)

        }
        // The timeline's arrival opens its room as it fades up.
        .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.timelineArrival, value: timeline != nil)
        .padding(.bottom, 24)
        .frame(maxWidth: 560)
        .frame(maxWidth: .infinity)
    }

    // MARK: - Subviews

    private var seedRestoreRow: some View {
        VStack(spacing: 0) {
            Rectangle()
                .fill(Color(.separator))
                .frame(height: 0.5)
            Button {
                if !state.statefulExhausted {
                    controller.toggleSeedRestore()
                }
            } label: {
                HStack(spacing: 12) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(state.statefulExhausted
                             ? "All 190 leaves spent"
                             : (state.stateLost ? "Seed restore, a demonstration" : "Signing path (leaf \(pictureLeaf))"))
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(.primary)
                            .multilineTextAlignment(.leading)
                            .fixedSize(horizontal: false, vertical: true)
                            .contentTransition(.opacity)
                        Text(state.statefulExhausted
                             ? "The stateless backup is a placeholder, so this vault can't sign again"
                             : (state.stateLost
                                ? "Tap to switch back to live stateful leaf \(pictureLeaf)"
                                : "Tap to simulate restoring 12 words on a new phone"))
                            .cashuText(.caption)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.leading)
                            .fixedSize(horizontal: false, vertical: true)
                            .contentTransition(.opacity)
                    }
                    .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.flip, value: state.stateLost)
                    Spacer(minLength: 8)
                    if !state.statefulExhausted {
                        Image(systemName: "arrow.triangle.2.circlepath")
                            .font(.footnote.weight(.medium))
                            .foregroundStyle(state.stateLost ? BlockstreamPalette.teal : BlockstreamPalette.blue)
                            .rotationEffect(.degrees(state.stateLost ? 180 : 0))
                            .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.flip, value: state.stateLost)
                    }
                }
                .padding(.vertical, 12)
                .padding(.horizontal, 4)
                .frame(minHeight: 44)
                .contentShape(Rectangle())
            }
            .buttonStyle(PressableButtonStyle())
            .disabled(state.statefulExhausted)
            .accessibilityIdentifier("shrincs-toggle-path")
            Rectangle()
                .fill(Color(.separator))
                .frame(height: 0.5)
        }
    }

    private func liquidReceiptRows(txid: String) -> some View {
        VStack(spacing: 0) {
            PaymentMetadataRow(label: "Path", value: displayedPath.shortLabel, layout: .history)
            PaymentMetadataRow(
                label: "\(state.networkLabel) block",
                value: state.confirmedHeight.map { $0.formatted() } ?? "Pending",
                layout: .history
            )
            PaymentMetadataRow(label: "Network fee", value: sats(state.feeSats), layout: .history)
            PaymentMetadataRow(
                label: "Transaction ID",
                value: OpaqueString.middleTruncated(txid),
                layout: .history,
                symbol: "doc.on.doc",
                hint: "Copies the transaction ID to clipboard"
            ) {
                UIPasteboard.general.string = txid
                HapticFeedback.notification(.success)
                ConfirmationToast.show("Copied transaction ID")
            }
            // SideSwap's order, kept with the move: its support asks for it.
            if let orderId = sideSwapOrderId(txid: txid) {
                PaymentMetadataRow(
                    label: "SideSwap order",
                    value: OpaqueString.middleTruncated(orderId),
                    layout: .history,
                    symbol: "doc.on.doc",
                    hint: "Copies the SideSwap order ID to clipboard"
                ) {
                    UIPasteboard.general.string = orderId
                    HapticFeedback.notification(.success)
                    ConfirmationToast.show("Copied SideSwap order ID")
                }
            }
            if let btcPayout = state.btcPayoutTxid {
                PaymentMetadataRow(
                    label: "Bitcoin payout",
                    value: OpaqueString.middleTruncated(btcPayout),
                    layout: .history,
                    symbol: "doc.on.doc",
                    hint: "Copies the Bitcoin transaction ID to clipboard"
                ) {
                    UIPasteboard.general.string = btcPayout
                    HapticFeedback.notification(.success)
                    ConfirmationToast.show("Copied Bitcoin transaction ID")
                }
            }
            if let url = state.explorerURL(txid: txid) {
                PaymentExplorerLink(label: "View transaction in block explorer", url: url, layout: .history)
            }
        }
    }

    private func sideSwapOrderId(txid: String) -> String? {
        if let kept = controller.timeline(forTransaction: txid)?.sideSwapOrderId { return kept }
        guard let open = controller.activePegOut, open.spendTxid == txid else { return nil }
        return open.orderId
    }

    // MARK: - Single bottom CTA (matches VaultIntroView & VaultView)

    @ViewBuilder
    private var action: some View {
        if finishShown {
            Button("Back to Home") {
                HapticFeedback.selection()
                if let onDone {
                    onDone()
                } else {
                    // Nowhere to go back to (the catalogue): finish here.
                    if case .confirmed = state.stage { controller.resetAfterConfirm() }
                    heldMoveIn = false
                    finishShown = false
                }
            }
            .flatSheetSecondaryButton()
            .opaqueInBar()
            .accessibilityIdentifier("shrincs-next")
        } else {
            stageAction
        }
    }

    @ViewBuilder
    private var stageAction: some View {
        switch state.stage {
        case .loading:
            HStack(spacing: 8) {
                ProgressView().controlSize(.small)
                Text("Preparing vault…")
                    .cashuText(.metadata)
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, minHeight: 54)
        case .empty:
            VStack(spacing: 4) {
                if controller.isPreparingMoveIn {
                    HStack(spacing: 8) {
                        ProgressView().controlSize(.small)
                        Text("Preparing swap…")
                            .cashuText(.metadata)
                            .foregroundStyle(.secondary)
                    }
                    .frame(maxWidth: .infinity, minHeight: 54)
                } else {
                    switch way {
                    case .moveIn:
                        Button("Move bitcoin in") {
                            HapticFeedback.selection()
                            if let onMoveIn {
                                onMoveIn()
                            } else {
                                controller.fundFromFaucet()
                            }
                        }
                        .flatSheetSecondaryButton()
                        .opaqueInBar()
                        .accessibilityIdentifier("shrincs-move-in")
                    case .receive, .notEnough:
                        Button("Receive bitcoin") {
                            HapticFeedback.selection()
                            onReceive?()
                        }
                        .flatSheetSecondaryButton()
                        .opaqueInBar()
                        .accessibilityIdentifier("shrincs-receive")
                    case .waiting(let note):
                        HStack(spacing: 8) {
                            ProgressView().controlSize(.small)
                            Text(note)
                                .cashuText(.metadata)
                                .foregroundStyle(.secondary)
                                .multilineTextAlignment(.center)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                        .frame(maxWidth: .infinity, minHeight: 54)
                    case .unknown:
                        EmptyView()
                    }
                }

                // Reserve the direct-deposit row whenever the vault address is ready so
                // switching into "Preparing swap…" never collapses the bottom bar by 44pt.
                if !state.address.isEmpty {
                    Button("Deposit L-BTC directly") {
                        HapticFeedback.selection()
                        showsDirectDeposit = true
                    }
                    .ctaStackTextLinkButton()
                    .disabled(controller.isPreparingMoveIn)
                    .opacity(controller.isPreparingMoveIn ? 0.45 : 1)
                    .accessibilityIdentifier("shrincs-direct-deposit")
                }
            }
        case .funding:
            // Nothing to tap while moving in — status is shown under the hero amount,
            // matching `VaultView`'s `.movingIn` stage 1:1.
            EmptyView()
        case .protected:
            Button("Move back to wallet") {
                HapticFeedback.selection()
                controller.signAndMoveBack(reduceMotion: reduceMotion)
            }
            .flatSheetSecondaryButton()
            .opaqueInBar()
            .accessibilityIdentifier("shrincs-sign")
        case .signing:
            // Once the spend is signed it is sent: Cancel fades from the bar,
            // as it does when the Bitcoin vault's search finds its spend.
            if controller.signingStep.isFound {
                EmptyView()
            } else {
                Button("Cancel", role: .cancel) {
                    HapticFeedback.selection()
                    controller.cancelSigning()
                }
                .flatSheetSecondaryButton()
                .opaqueInBar()
                .accessibilityIdentifier("shrincs-cancel")
            }
        case .confirming:
            // Nothing to tap until the spend settles — exact same pattern as VaultView.
            EmptyView()
        case .confirmed:
            // The finish brings Back to Home a moment after the picture
            // has said Liquid confirmed.
            EmptyView()
        }
    }

    private var actionKey: Int {
        if finishShown { return 20 }
        switch state.stage {
        case .loading: return 0
        case .empty:
            if controller.isPreparingMoveIn { return 10 }
            switch way {
            case .moveIn: return 1
            case .receive, .notEnough: return 11
            case .waiting: return 12
            case .unknown: return 13
            }
        case .funding: return 2
        case .protected: return 3
        case .signing: return controller.signingStep.isFound ? 14 : 4
        case .confirming: return 5
        case .confirmed: return liquidAnswered ? 6 : 15
        }
    }

    // MARK: - The finish

    /// Nothing is left for the person to do: a move out once Liquid has the
    /// spend in a block (on mainnet SideSwap may take hours more, and felt
    /// keeps watching), and a move in once the deposit is on its way.
    private var finishReached: Bool {
        switch state.stage {
        case .confirming:
            return controller.isMainnet && state.confirmedHeight != nil
        case .confirmed:
            return liquidAnswered
        case .funding:
            return true
        case .protected:
            return heldMoveIn
        default:
            return false
        }
    }

    /// Opened on a finished move, the finish shows at once; reached while
    /// watching, a moment later, once the picture has played the moment.
    private func moveToFinish() async {
        guard finishReached else {
            if finishShown { withAnimation(FeltMotion.reducedFade) { finishShown = false } }
            return
        }
        guard !finishShown else { return }
        if Date().timeIntervalSince(appearedAt) > 0.6 {
            try? await Task.sleep(for: VaultFinishTiming.afterTheMoment)
            guard !Task.isCancelled, finishReached else { return }
        }
        withAnimation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.timelineArrival) { finishShown = true }
        if isMovingOut, !isLanded { VaultMoveNotifier.shared.requestPermission() }
    }

    private var isMovingOut: Bool {
        switch state.stage {
        case .confirming, .confirmed: true
        default: false
        }
    }

    private var isLanded: Bool {
        switch state.stage {
        case .confirmed, .protected: true
        default: false
        }
    }

    private var finishBody: some View {
        VaultMoveFinish(movingOut: isMovingOut, landed: isLanded, words: finishWords) {
            if let timeline {
                ShrincsMoveTimelineCard(
                    timeline: timeline,
                    check: blockstreamCheck,
                    blockstreamUnreachable: blockstreamUnreachable,
                    lastBlock: controller.lastBlockTime
                )
            }
        }
    }

    private var finishWords: VaultFinishWords {
        let symbol = settings.useBitcoinSymbol
        let nothing = VaultMoveFinishWords.nothingToDo
        func amount(_ sats: UInt64, _ place: String) -> String {
            VaultMoveFinishWords.amount(sats, place, useBitcoinSymbol: symbol)
        }
        switch state.stage {
        case .confirming:
            return .init(
                amountLine: amount(controller.shownSats, "on its way to your Bitcoin wallet"),
                line: "\(nothing) SideSwap is sending your bitcoin, and felt will tell you when it lands."
            )
        case .confirmed where controller.isMainnet:
            return .init(
                amountLine: amount(state.btcPayoutSats ?? controller.shownSats, "back in your Bitcoin wallet"),
                line: "\(nothing) It is confirming on the Bitcoin network and will show in your balance shortly."
            )
        case .confirmed:
            let block = state.confirmedHeight.map { " in block \($0.formatted())" } ?? ""
            return .init(
                amountLine: amount(state.receivedSats, "back on \(state.networkLabel)"),
                line: "\(nothing) \(state.networkLabel) confirmed it\(block)."
            )
        case .protected:
            return .init(
                amountLine: amount(state.amountSats, "locked in the vault"),
                line: "\(nothing) It is held by SHRINCS on \(state.networkLabel)."
            )
        default:
            let coming = state.amountSats > 0 ? state.amountSats : (controller.activePegIn?.expectedAmountSats ?? 0)
            let line = controller.isMainnet
                ? "\(nothing) It locks into the vault once SideSwap sends it to Liquid."
                : "\(nothing) It locks into the vault once the coins are in a Liquid block."
            return .init(
                amountLine: coming > 0 ? amount(coming, "on its way into the vault") : "On its way into the vault",
                line: line
            )
        }
    }

    private var isEmptyOrLoading: Bool {
        switch state.stage {
        case .loading, .empty: true
        default: false
        }
    }

    private var isConfirmed: Bool {
        if case .confirmed = state.stage { true } else { false }
    }

    private var isSigning: Bool {
        if case .signing = state.stage { true } else { false }
    }

    private var isProtected: Bool {
        if case .protected = state.stage { true } else { false }
    }

    /// The leaf the picture draws as the live one: the one a spend is signing
    /// with until that spend is done with, then the next unused one. The row
    /// under the picture names the same leaf, though a signed leaf is marked
    /// spent at once.
    private var pictureLeaf: Int {
        if case .stateful(let leaf) = displayedPath { leaf } else { max(state.nextLeaf, 1) }
    }

    private var picturePhase: ShrincsVaultPicture.Phase {
        switch state.stage {
        case .loading, .empty, .funding, .protected: .resting
        case .signing: .signing(controller.signingStep)
        // On mainnet a spend in a Liquid block is confirmed there, while
        // SideSwap still sends the bitcoin back: the picture lights then.
        case .confirming: controller.isMainnet && state.confirmedHeight != nil ? .confirming : .sending
        case .confirmed: .confirmed
        }
    }

    /// The move's timeline, once the spend is sent and felt has asked
    /// Blockstream about it, until Done.
    private var timeline: ShrincsMoveTimeline? {
        guard isBroadcastOrConfirmed, let timeline = controller.moveTimeline,
              timeline.txid == state.spendTxid, timeline.lookupStartedAt != nil else { return nil }
        return timeline
    }

    private var blockstreamCheck: BlockstreamEsploraCheck? {
        if case .checked(let check) = controller.blockstreamCheck, check.txid == state.spendTxid { return check }
        return nil
    }

    private var blockstreamUnreachable: Bool {
        if case .unreachable = controller.blockstreamCheck { return true }
        return false
    }

    private var isBroadcastOrConfirmed: Bool {
        switch state.stage {
        case .confirming, .confirmed: true
        default: false
        }
    }

    private var displayedPath: ShrincsPath {
        switch state.stage {
        case .signing(let path), .confirming(let path), .confirmed(let path):
            path
        case .loading, .empty, .funding, .protected:
            state.activePath
        }
    }

    private var statusLine: String {
        switch state.stage {
        case .loading, .empty:
            state.networkLabel
        case .funding:
            controller.fundingStatusText
        case .protected, .signing:
            // Said once, and the same while it signs: the picture and its
            // words say which leaf, and that it is signing.
            "\(sats(state.feeSats)) to move back"
        case .confirming:
            // Where the amount above is: on its way. The timeline under the
            // picture says which step it is at.
            controller.isMainnet ? "On its way to your Bitcoin wallet" : "On its way out of the vault"
        case .confirmed where !liquidAnswered:
            // Said with the picture's words, once its ring has answered the key.
            Self.heldLine
        case .confirmed:
            if controller.isMainnet {
                if let payout = state.btcPayoutSats, payout > 0 {
                    "\(sats(payout)) back in your Bitcoin wallet"
                } else {
                    "\(sats(state.receivedSats)) sent from Liquid vault"
                }
            } else {
                "\(sats(state.receivedSats)) back on \(state.networkLabel)"
            }
        }
    }

    /// A line with nothing to say that still holds its place.
    private static var heldLine: String { " " }

    private func sats(_ amount: UInt64) -> String {
        AmountFormatter.sats(amount, useBitcoinSymbol: settings.useBitcoinSymbol)
    }
}

private enum ShrincsVaultFacts {
    static func items(for network: LiquidNetwork) -> [VaultFact] {
        let railFact: VaultFact = network == .mainnet
            ? VaultFact(
                mark: .symbol("arrow.left.arrow.right"),
                title: "Automatic swap on Liquid Mainnet",
                detail: "Moving in and out swaps BTC and L-BTC through SideSwap (30,000 sat minimum). Your spending key is post-quantum SHRINCS; the Liquid peg remains federated."
            )
            : VaultFact(
                mark: .symbol("exclamationmark"),
                title: "Experimental on Liquid Testnet",
                detail: "SHRINCS signatures are verified live by Simplicity on Liquid Testnet, using free testnet coins from Blockstream's faucet."
            )

        return [
            VaultFact(
                mark: .text("190×"),
                title: "Reusable vault address",
                detail: "Unlike a single-use PQSB vault, one SHRINCS address supports up to 190 compact stateful spends along the shallow spine."
            ),
            VaultFact(
                mark: .symbol("arrow.triangle.branch"),
                title: "Two paths, one public key",
                detail: "Normal spends use the shallow stateful spine. The same 32-byte key commits to a stateless branch too, but in felt it is a placeholder that can't sign yet."
            ),
            railFact,
        ] + (network == .mainnet ? [phoneFact] : [])
    }

    /// A move out is followed on this phone alone: its SideSwap order is
    /// saved here, so deleting or replacing the wallet mid-move loses it.
    private static let phoneFact = VaultFact(
        mark: .symbol("iphone"),
        title: "Each move is followed on this iPhone",
        detail: "felt saves a move's SideSwap order here and keeps checking it until the bitcoin is back. Deleting or replacing the wallet before then loses track of it. The order ID is on the move's receipt."
    )
}

extension ShrincsVaultView where TopAccessory == EmptyView {
    init(controller: ShrincsVaultController) {
        self.init(controller: controller) { EmptyView() }
    }
}
