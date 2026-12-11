import SwiftUI
import VaultKit

/// The vault while it is in use, on one screen: the amount, one line about
/// it, the block confirmation card for the stage it is at, and one button.
struct VaultView: View {
    let status: VaultStatus
    /// The search for the vault's spend, while it runs and once it has found it.
    var search: VaultSearchBoard?
    /// The newest blocks on the chain, for the card.
    var blocks: [ChainBlock] = []
    /// Why moving back did not go through, if it did not.
    var notice: String?
    /// Where the payment being waited on can be looked up.
    var explorerURL: URL?
    /// Espresso's public list of vault spends, where it applies (Bitcoin's main network).
    var publicListURL: URL?
    /// What Espresso's list says about the vault's spend, from the moment its
    /// bitcoin moves back out. Takes the place of the link to their list.
    var espresso: EspressoChecks.State?
    var isLookingUpEspresso = false
    var onLookAgain: () -> Void = {}
    /// Move back was tapped and the search is about to start: its button shows it is working.
    var isPreparingMoveBack = false
    let onMoveOut: () -> Void
    let onCancel: () -> Void
    let onDone: () -> Void

    @ObservedObject private var settings = SettingsManager.shared
    @AppStorage("vault.nerdMode") private var nerdOn = false
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    /// The vault's card grows to fill the screen while the phone searches
    /// (`VaultSearchView`), and stays a moment once the spend is found.
    @State private var showsSearch = false
    /// When it started growing, so the found spend waits for it to land.
    @State private var shownAt: Date?
    /// The found spend is shown: only once the screen has landed.
    @State private var revealsFound = true
    /// The move's finish is on screen (`VaultMoveFinish`) after waiting for a
    /// move-out moment to play.
    @State private var finishShown = false
    /// Bitcoin was seen moving in while this screen was open, so its finish
    /// stays once it locks, until the screen is left.
    @State private var heldMoveIn = false
    @State private var appearedAt = Date()

    /// How long the found spend stays on screen before the vault comes back.
    static let foundHold: Duration = .seconds(1.8)
    /// About how long the card takes to grow: `FeltMotion.timelineArrival`,
    /// or the Reduce Motion fade.
    private var pushLength: TimeInterval { reduceMotion ? 0.2 : 0.42 }

    var body: some View {
        ZStack {
            Group {
                if showsFinish {
                    finish
                        .transition(reduceMotion ? .opacity : .opacity.combined(with: .offset(y: 6)))
                } else {
                    vault
                        .transition(.opacity)
                }
            }
                // While the card grows, the rest of the vault steps back: a
                // quick fade with a small lift, as the amount gives the card
                // its room. It comes back the same way.
                .opacity(showsSearch ? 0 : 1)
                .offset(y: showsSearch && !reduceMotion ? -18 : 0)
                // Out quickly as the card grows; back a beat after the card
                // starts giving the screen back, so the two never ghost.
                .animation(reduceMotion ? FeltMotion.reducedFade : (showsSearch ? FeltMotion.labelOut : FeltMotion.labelIn), value: showsSearch)
                .allowsHitTesting(!showsSearch)
                .accessibilityHidden(showsSearch)
            if showsSearch, let search {
                // It grows in by itself; it leaves shrinking a little as it fades.
                VaultSearchView(board: search, revealsFound: revealsFound)
                    .transition(reduceMotion ? .opacity : .asymmetric(
                        insertion: .identity,
                        removal: .opacity.combined(with: .scale(scale: 0.96, anchor: .top))
                    ))
                    .zIndex(1)
            }
        }
        // The explanation runs on behind the button under the system's
        // soft scroll edge, as the details do on the payment screens.
        .softBottomBar {
            VStack(spacing: 12) {
                if let notice {
                    InlineNotice(message: notice, severity: .error)
                        .opaqueTextInBar()
                        .accessibilityIdentifier("vault-notice")
                }
                // Details for nerds, on the search itself: it stays put above
                // the button, so the boards can be turned on mid-search.
                if showsSearch {
                    // In once the card has mostly grown, out at once.
                    NerdSwitch(isOn: $nerdOn)
                        .transition(.asymmetric(
                            insertion: .opacity.animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.labelIn.delay(0.2)),
                            removal: .opacity.animation(FeltMotion.labelOut)
                        ))
                }
                // One button gives way to the next with a fade, never a cut:
                // Cancel leaving as the spend is found most of all.
                action
                    .opaqueInBar()
                    .id(actionKey)
                    .transition(.opacity)
            }
            .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade, value: actionKey)
            .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade, value: showsSearch)
            .frame(maxWidth: .infinity)
            // Where the Receive and Send tabs put theirs: the page's own
            // inset at the sides, 16 points above the bottom.
            .padding(.horizontal)
            .padding(.top, 8)
            .padding(.bottom, 16)
        }
        // The search stays on the vault screen, so the title stays too.
        .screenTitle("Quantum vault")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if status.level == .level80 {
                ToolbarItem(placement: .topBarTrailing) {
                    Text("Level 80")
                        .cashuText(.caption)
                        .foregroundStyle(.secondary)
                        .monospacedDigit()
                        .lineLimit(1)
                        .fixedSize()
                        .padding(.horizontal, 8)
                        .padding(.vertical, 4)
                        .background(Color(.secondarySystemFill), in: Capsule())
                        .accessibilityLabel("Security level 80")
                }
                .withoutSharedBackground()
            }
        }
        .onChange(of: status.stage) { _, stage in
            if stage == .movingIn { heldMoveIn = true }
        }
        .task(id: finishReached) { await moveToFinish() }
        .onDisappear {
            heldMoveIn = false
            finishShown = false
        }
        .onAppear {
            appearedAt = Date()
            if status.stage == .movingIn { heldMoveIn = true }
            // Back on the screen while a search runs: it is already in place.
            if isOpening, search != nil {
                showsSearch = true
                shownAt = .distantPast
            }
        }
        // A search starting brings its screen; one stopped or failed before it
        // found anything takes it straight away. Keyed on the search itself,
        // so a search over before the screen ever drew it still shows.
        .onChange(of: search?.id) { _, id in
            if id != nil {
                shownAt = Date()
                revealsFound = false
            }
            withAnimation(id != nil ? push : giveBack) { showsSearch = id != nil }
        }
        .task(id: search?.isFound == true) {
            guard search?.isFound == true, showsSearch else { return }
            // The moment it is found waits for the screen to have landed.
            let waited = shownAt.map { Date().timeIntervalSince($0) } ?? .infinity
            if waited < pushLength { try? await Task.sleep(for: .seconds(pushLength - waited)) }
            guard !Task.isCancelled else { return }
            revealsFound = true
            HapticFeedback.notification(.success)
            try? await Task.sleep(for: Self.foundHold)
            guard !Task.isCancelled else { return }
            withAnimation(giveBack) { showsSearch = false }
        }
    }

    private var isOpening: Bool {
        if case .opening = status.stage { true } else { false }
    }

    /// The card growing and giving the screen back: one strong ease-out.
    private var push: Animation { reduceMotion ? FeltMotion.reducedFade : FeltMotion.timelineArrival }
    /// Giving the screen back is the system answering, not the person
    /// deciding: quicker than the growing.
    private var giveBack: Animation { reduceMotion ? FeltMotion.reducedFade : FeltMotion.searchGiveBack }

    /// Which button the bar holds, for its fade.
    private var actionKey: Int {
        if showsFinish { return 20 }
        return switch status.stage {
        case .movingIn, .sending: 0
        case .protected: 1
        case .opening: 2
        case .movingOut, .movedOut: 3
        }
    }

    private var vault: some View {
        ScrollView {
            VStack(spacing: 0) {
                AmountLockup(
                    parts: AmountFormatter.satsParts(status.amount, useBitcoinSymbol: settings.useBitcoinSymbol),
                    role: .amountHero
                )
                .padding(.top, HeroAmountMetrics.topInset)
                .padding(.horizontal, HeroAmountMetrics.sideInset)

                Text(line)
                    // Inside `cashuText`: a role applies its own line limit
                    // and scale next to the text, which would win over ones
                    // added after. One line, so the card under it holds its
                    // place from stage to stage; a long amount shrinks rather
                    // than being cut. The largest text sizes wrap instead.
                    .lineLimit(typeSize.isAccessibilitySize ? nil : 1)
                    .minimumScaleFactor(0.5)
                    .multilineTextAlignment(.center)
                    .cashuText(.body)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
                    .padding(.top, 6)
                    .padding(.horizontal, 24)

                // Each stage says itself here: the payment waiting beside the
                // newest blocks, the vault's block locked in the chain, the
                // search, and the spend landing. One height for all of them.
                BlockConfirmationCard(story: status.confirmationStory, blocks: blocks)
                    .padding(.top, 28)
                    .padding(.horizontal, 20)

                // Espresso's second opinion, right under the card, from the
                // moment the bitcoin moves back out: the next thing to read
                // after the spend's own block, not something to scroll for.
                if let espresso {
                    EspressoCheckSection(state: espresso, isLooking: isLookingUpEspresso, isLive: true, onLookAgain: onLookAgain)
                        .padding(.top, 20)
                        .padding(.horizontal, 20)
                        .transition(reduceMotion ? .opacity : .opacity.combined(with: .offset(y: 8)))
                }

                // Under everything else, so nothing above moves when these
                // come and go: the payment while a block is waited for.
                if let payment = status.payment {
                    paymentRows(payment)
                        .padding(.top, 20)
                        .padding(.horizontal, 20)
                }

                // What is going on, in plain words, behind the Nerd switch.
                NerdDetails {
                    VStack(alignment: .leading, spacing: 0) {
                        SectionHeader(title: "What is happening")
                            .padding(.bottom, 18)
                        VaultFactList(facts: VaultExplainer.facts(for: status, useBitcoinSymbol: settings.useBitcoinSymbol))
                    }
                    .padding(.top, 32)
                    .padding(.horizontal, 24)
                    .accessibilityIdentifier("vault-explainer")

                    if espresso == nil, let publicListURL {
                        VaultPublicList(
                            label: VaultExplainer.publicListLabel(hasSpend: status.spendID != nil),
                            url: publicListURL, note: VaultExplainer.publicListNote(for: status.stage)
                        )
                            .padding(.top, 28)
                            .padding(.horizontal, 20)
                    }
                }
                .padding(.top, 28)
            }
            .padding(.bottom, 24)
            .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.timelineArrival, value: espresso != nil)
        }
        .scrollBounceBehavior(.basedOnSize)
        // Named on the scroll view alone: on the whole screen it would
        // replace the button's own identifier.
        .accessibilityIdentifier("vault-screen")
    }

    /// The payment a block is waited for, as its receipt would show it: when
    /// it went out, when to expect it, what it paid, and where to look it up.
    private func paymentRows(_ payment: VaultStatus.Payment) -> some View {
        VStack(spacing: 0) {
            PaymentMetadataRow(label: "Sent", value: Self.sentText(payment.sentAt), layout: .history)
            if payment.fee > 0 {
                PaymentMetadataRow(label: "Network fee", value: sats(payment.fee), layout: .history)
            }
            PaymentMetadataRow(
                label: "Transaction ID", value: OpaqueString.middleTruncated(payment.id), layout: .history,
                symbol: "doc.on.doc", hint: "Copies the transaction ID to clipboard"
            ) {
                UIPasteboard.general.string = payment.id
                HapticFeedback.notification(.success)
                ConfirmationToast.show("Copied transaction ID")
            }
            .accessibilityIdentifier("vault-transaction-id")
            if let explorerURL {
                PaymentExplorerLink(label: "View transaction in block explorer", url: explorerURL, layout: .history)
                    .accessibilityIdentifier("vault-explorer")
            }
        }
    }

    /// What matters about the vault right now, in one line.
    private var line: String {
        switch status.stage {
        case .movingIn:
            "On its way into the vault"
        case .protected:
            if let paused = status.pausedTries, paused > 0 {
                "Paused at \(paused.millionsText) tries"
            } else {
                status.fee > 0 ? "\(sats(status.fee)) to move back" : "Protected"
            }
        case .opening:
            // The tries are counted in the card.
            status.fee > 0 ? "\(sats(status.fee)) to move back" : "Protected"
        case .sending:
            VaultExplainer.sendingLine
        case .movingOut:
            status.fee > 0 ? "\(sats(status.received)) on its way to your wallet" : "On its way to your wallet"
        case .movedOut:
            status.fee > 0 ? "\(sats(status.received)) back in your wallet" : "Back in your wallet"
        }
    }

    @ViewBuilder
    private var action: some View {
        if showsFinish {
            Button("Back to Home") {
                HapticFeedback.selection()
                onDone()
            }
            .flatSheetSecondaryButton()
            .accessibilityIdentifier("vault-done")
        } else {
            stageAction
        }
    }

    @ViewBuilder
    private var stageAction: some View {
        switch status.stage {
        case .movingIn, .sending:
            // Nothing can be done until the payment in is in a block, or
            // while the spend is handed to the network, so no button is
            // shown switched off. The rows above say where it is.
            EmptyView()
        case .protected:
            // Every button here is the app's quiet filled one, as Send's
            // "Continue" and "Done" are: none of them shouts.
            // The tap is answered at once: deciding the fee may wait on the
            // server before the search has a screen to show.
            let title = status.pausedTries ?? 0 > 0 ? "Resume opening" : "Move back to wallet"
            Button(action: onMoveOut) {
                LoadingButtonLabel(title: title, isLoading: isPreparingMoveBack)
            }
            .flatSheetSecondaryButton()
            .allowsHitTesting(!isPreparingMoveBack)
            .accessibilityLabel(title)
            .accessibilityValue(isPreparingMoveBack ? "In progress" : "")
            .accessibilityIdentifier("vault-move-out")
        case .opening:
            Button(status.level == .level80 ? "Pause" : "Cancel", role: .cancel, action: onCancel)
                .flatSheetSecondaryButton()
                .accessibilityIdentifier("vault-cancel")
        case .movingOut, .movedOut:
            // The finish brings Back to Home once the search's screen has gone.
            EmptyView()
        }
    }

    // MARK: - The finish

    /// Nothing is left for the person to do: a move out once its spend is
    /// sent (its block may take a while, and felt keeps watching), and a move
    /// in once the payment in is sent.
    private var finishReached: Bool {
        switch status.stage {
        case .movingOut, .movedOut: !showsSearch
        case .movingIn: true
        case .protected: heldMoveIn
        default: false
        }
    }

    /// Whether the move's finish is on screen right now. A move in never
    /// shows the in-progress view first (its moment, Bitcoin sent, played on
    /// Send), so it renders the finish on the very first frame with no flash.
    private var showsFinish: Bool {
        guard finishReached else { return false }
        return !VaultFinishTiming.waitsForTheMoment(status.stage) || finishShown
    }

    /// Opened on a finished move, the finish shows at once; reached while
    /// watching, a move out's a moment later. A move in is already on the
    /// finish through `showsFinish`.
    private func moveToFinish() async {
        guard finishReached else {
            if finishShown { withAnimation(FeltMotion.reducedFade) { finishShown = false } }
            return
        }
        guard VaultFinishTiming.waitsForTheMoment(status.stage) else { return }
        guard !finishShown else { return }
        if Date().timeIntervalSince(appearedAt) > 0.6 {
            try? await Task.sleep(for: VaultFinishTiming.afterTheMoment)
            guard !Task.isCancelled, finishReached else { return }
        }
        withAnimation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.timelineArrival) { finishShown = true }
    }

    private var finish: some View {
        ScrollView {
            VaultMoveFinish(
                movingOut: status.stage == .movingOut || status.stage == .movedOut,
                landed: status.stage == .movedOut || status.stage == .protected,
                words: finishWords
            ) {
                if let espresso, status.stage == .movingOut || status.stage == .movedOut {
                    EspressoCheckSection(state: espresso, isLooking: isLookingUpEspresso, isLive: true, onLookAgain: onLookAgain)
                }
            }
        }
        .scrollBounceBehavior(.basedOnSize)
        .accessibilityIdentifier("vault-screen")
    }

    private var finishWords: VaultFinishWords {
        let symbol = settings.useBitcoinSymbol
        let nothing = VaultMoveFinishWords.nothingToDo
        let title = VaultMoveFinishWords.title(for: status.stage)
        func amount(_ sats: UInt64, _ place: String) -> String {
            VaultMoveFinishWords.amount(sats, place, useBitcoinSymbol: symbol)
        }
        switch status.stage {
        case .movedOut:
            let block = status.outHeight.map { " It is in block \($0.formatted())." } ?? ""
            return .init(title: title, amountLine: amount(status.received, "back in your wallet"), line: nothing + block)
        case .movingIn:
            return .init(
                title: title,
                amountLine: amount(status.amount, "on its way into the vault"),
                line: "\(nothing) It locks in the vault once it is in a Bitcoin block."
            )
        case .protected:
            return .init(
                title: title, amountLine: amount(status.amount, "locked in the vault"),
                line: "\(nothing) It is behind the vault's lock."
            )
        default:
            return .init(
                title: title,
                amountLine: amount(status.received, "on its way to your wallet"),
                line: "\(nothing) It is confirming on the Bitcoin network and will show in your balance shortly."
            )
        }
    }

    private func sats(_ amount: UInt64) -> String {
        AmountFormatter.sats(amount, useBitcoinSymbol: settings.useBitcoinSymbol)
    }

    /// The time alone today; with its day once it is not today, so a payment
    /// waiting since the day before never reads as sent this morning.
    static func sentText(_ sentAt: Date, now: Date = Date()) -> String {
        Calendar.current.isDate(sentAt, inSameDayAs: now)
            ? sentAt.formatted(date: .omitted, time: .shortened)
            : BlockConfirmation.settledDate(sentAt, now: now)
    }
}

/// The way out of the app to a record of vault spends that is not ours:
/// Espresso's public explorer, with a line saying what it is.
struct VaultPublicList: View {
    var label = VaultExplainer.publicListLabel(hasSpend: false)
    let url: URL
    let note: String

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            SectionHeader(title: "See for yourself")
                .padding(.horizontal, 4)
                .padding(.bottom, 6)
            PaymentExplorerLink(label: label, url: url, layout: .history)
                .accessibilityIdentifier("vault-public-list")
            Text(note)
                .cashuText(.metadata)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.horizontal, 4)
                .padding(.top, 2)
        }
    }
}
