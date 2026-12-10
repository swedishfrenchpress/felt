import SwiftUI

/// The wallet tab: the balance, and the latest activity under it.
struct MainWalletView: View {
    /// This tab is the one showing. Another tab hides the wallet as a pushed
    /// page does.
    var isSelected = true

    @EnvironmentObject var walletManager: WalletManager
    @EnvironmentObject var navigationManager: NavigationManager
    @ObservedObject var settings = SettingsManager.shared
    @ObservedObject var priceService = PriceService.shared
    @ObservedObject private var appLock = AppLockManager.shared
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.cashuFonts) private var fonts
    @Environment(\.scenePhase) private var scenePhase

    @State private var receivedFeedback = ReceivedBalanceFeedback()
    @State private var arrival = HomeArrivalCoordinator()
    /// False while a pushed page (Settings, History) hides the wallet.
    @State private var isRootOnScreen = false
    /// True from opening a transaction's sheet until it has finished leaving.
    @State private var isDetailSheetUp = false
    @State private var showsScanner = false
    @State private var showsVault = false
    @ObservedObject private var vault = VaultManager.shared
    @ObservedObject private var shrincs = ShrincsVaultController.shared
    @State private var selectedTransaction: WalletTransaction?
    @State private var isSheetDismissing = false
    @State private var topInsetHeight: CGFloat = 0

    private let recentRowCap = 5
    /// Hero height (primary + status).
    ///
    /// Derived from the resolved type metrics rather than being a constant. It
    /// stays fixed for a given text size, so a fiat show/hide cannot reflow the
    /// home canvas, and it grows with the text size, so large-text users are
    /// not cropped by a box sized for the default.
    private var heroHeight: CGFloat {
        CashuTextRole.amountHero.lineHeight(at: typeSize, fonts: fonts)
            + balanceLineSpacing + statusLineHeight
    }

    /// Reserved status-line slot under the primary amount.
    private var statusLineHeight: CGFloat {
        CashuTextRole.body.lineHeight(at: typeSize, fonts: fonts)
    }
    /// Move the converted line upward without changing the hero footprint:
    /// remove 2pt above it and reserve the same 2pt below it.
    private let balanceLineSpacing: CGFloat = 2
    private let convertedAmountBottomPadding: CGFloat = 2

    private var isBottomSheetPresented: Bool {
        showsScanner || selectedTransaction != nil
    }

    /// The balance as home shows it: held while something covers home, then
    /// moved in the same beat as the rows.
    private var shownBalance: UInt64 {
        arrival.shown?.balance ?? walletManager.balance
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                recentContent
                    .frame(maxWidth: 760)
                    .frame(maxWidth: .infinity)
            }
            .scrollIndicators(.hidden)
            // Pushing Settings or History takes the wallet off screen.
            .onAppear { isRootOnScreen = true }
            .onDisappear { isRootOnScreen = false }
            // Rows dissolve into the pinned top section as they scroll up, and
            // run on under the tab bar, which fades them itself.
            .scrollEdgeFade(top: topInsetHeight, underTabBar: true)
            // The wallet and the vault are asked at the same time: neither
            // answer waits on the other, and the vault looks again by itself
            // when the wallet's payments change.
            .refreshable {
                async let wallet: Void = walletManager.refresh()
                async let vault: Void = shrincs.refresh()
                _ = await (wallet, vault)
            }
            .safeAreaInset(edge: .top, spacing: 0) {
                fixedTopSection
                    .background(
                        GeometryReader { proxy in
                            Color.clear.preference(
                                key: TopInsetHeightKey.self,
                                value: proxy.size.height
                            )
                        }
                    )
            }
            .onPreferenceChange(TopInsetHeightKey.self) { topInsetHeight = $0 }
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    NavigationLink {
                        SettingsView()
                    } label: {
                        Image(systemName: "gearshape")
                            .font(.body.weight(.semibold))
                            .toolbarIconTapTarget()
                    }
                    .accessibilityLabel("Settings")
                    .accessibilityHint("Opens wallet settings")
                    .accessibilityIdentifier("wallet-settings-button")
                }
                .withoutSharedBackground()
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
                    .accessibilityIdentifier("wallet-scan-button")
                }
                .withoutSharedBackground()
            }
            .navigationDestination(isPresented: $navigationManager.showsHistory) {
                HistoryView()
                    .bareBackButton()
            }
            .navigationDestination(isPresented: $showsVault) {
                VaultScreen()
                    .bareBackButton()
            }
            .task {
                vault.attach(to: walletManager)
                await vault.refresh()
                await shrincs.attach(to: walletManager)
            }
            // The scanner closes itself on a good read; what it read goes to
            // the Send tab only once this sheet is gone.
            .sheet(
                isPresented: $showsScanner,
                onDismiss: { navigationManager.scannerDidDismiss() }
            ) {
                ScannerWrapperView(
                    onIntake: { payload in
                        navigationManager.handleScannedPayload(payload, network: walletManager.network)
                    }
                )
                .presentationDetents([.large])
                .canvasSheetBackground()
                .observeBottomSheetDismissal { isSheetDismissing = $0 }
            }
            .sheet(item: $selectedTransaction, onDismiss: { isDetailSheetUp = false }) { transaction in
                TransactionDetailView(transaction: transaction)
                    .environmentObject(walletManager)
                    .observeBottomSheetDismissal { isSheetDismissing = $0 }
            }
        }
        .bottomSheetBackdrop(
            isPresented: isBottomSheetPresented && !isSheetDismissing
        )
        .onChange(of: isBottomSheetPresented) { _, presented in
            if presented { isSheetDismissing = false }
        }
        .onReceive(NotificationCenter.default.publisher(for: .walletPaymentReceived)) { note in
            guard let amount = note.userInfo?["amount"] as? UInt64 else { return }
            // A payment the Receive tab watched land is confirmed there; home
            // buzzes and announces only for the ones nothing else showed.
            arrival.receive(HomeReceipt(
                amount: amount,
                homeOwned: note.userInfo?["homeOwned"] as? Bool ?? true
            ))
        }
        .onChange(of: liveState, initial: true) { _, state in
            arrival.update(live: state.snapshot, rows: liveRecentItems, loaded: state.loaded)
        }
        .onChange(of: presence, initial: true) { _, newPresence in
            arrival.setPresence(newPresence)
        }
        .onAppear {
            arrival.onBeat = { playBeat($0) }
            arrival.onConfirm = { confirmReceipts($0) }
        }
        .onDisappear { receivedFeedback.clear() }
        .onChange(of: scenePhase) { _, phase in
            if phase == .background { receivedFeedback.clear() }
        }
    }

    // MARK: - Fixed Top Section

    // Pinned above the scroll. Sits on the bare canvas so the masked scroll
    // content reads as floating beneath it.
    private var fixedTopSection: some View {
        VStack(spacing: 0) {
            balanceSection
                .padding(.bottom, 16)
        }
        .frame(maxWidth: 760)
        .frame(maxWidth: .infinity)
    }

    // MARK: - Balance Section

    private var balanceSection: some View {
        balanceHero
            .frame(height: heroHeight, alignment: .top)
            // Shared with the Send tab's amount: the two numbers sit at the
            // same height, so switching tabs never moves them.
            .padding(.top, HeroAmountMetrics.topInset)
    }

    /// The balance hero: the configured bitcoin/fiat ordering, with the
    /// converted amount (or a just-received amount) on the line under it.
    /// The status-line slot is always reserved.
    private var balanceHero: some View {
        VStack(spacing: balanceLineSpacing) {
            let sats = shownBalance
            let display = balanceDisplay(sats)
            let primaryValue = balanceNumericValue(sats, primary: display.effectivePrimary)
            let step = HomeBalanceCycle.current(
                isHidden: settings.hideBalances,
                effectivePrimary: display.effectivePrimary
            )
            let next = HomeBalanceCycle.next(
                after: step,
                hasFiat: display.effectivePrimary == .fiat || display.secondary != nil
            )
            balanceHeroButton(
                parts: display.primaryParts,
                value: primaryValue,
                label: "Balance: \(display.primary)",
                next: next,
                phrase: HomeBalanceCycle.actionPhrase(
                    for: next,
                    fiatText: display.effectivePrimary == .fiat ? display.primary : display.secondary
                )
            )

            // Status line under the balance: a transient monochrome
            // received-delta beat takes over the fiat slot for 2.5s on receipt,
            // then fiat fades back. Same slot, so the swap doesn't reflow the
            // balance.
            balanceStatusLine(display, secondaryValue: balanceSecondaryNumericValue(sats, display: display))
        }
        .padding(.bottom, convertedAmountBottomPadding)
    }

    /// The tappable hero. It steps through the balance cycle, with or
    /// without a fiat line, so it is always one Button: the hidden and visible
    /// lockups swap inside its label, which keeps the Button's identity (and
    /// VoiceOver focus) through every step. Both lockups reserve the same line
    /// box, so the swap never reflows the hero.
    private func balanceHeroButton(
        parts: AmountParts,
        value: Double,
        label: String,
        next: HomeBalanceStep,
        phrase: String
    ) -> some View {
        let hidden = settings.hideBalances
        return Button {
            cycleHomeBalance(to: next)
        } label: {
            HomeBalanceColumn {
                ZStack {
                    if hidden {
                        AmountLockup(parts: AmountFormatter.hiddenBalanceParts)
                            .transition(balanceMaskTransition)
                    } else {
                        // Bitcoin ↔ fiat stays inside this branch, so the digits
                        // still roll; only hiding and showing blur.
                        AmountLockup(parts: parts, value: value, accessibilityPrefix: "Balance")
                            .transition(balanceMaskTransition)
                    }
                }
            }
            // The swap happens inside the Button's label, where the button's
            // own press animation would otherwise time it. Name the animation
            // here so hiding and showing run at the speed of every other step.
            .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.flip, value: hidden)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(hidden ? HomeBalanceCycle.hiddenLabel : label)
        .accessibilityHint("Double tap to \(phrase)")
        .accessibilityAction(named: Text(phrase.prefix(1).uppercased() + phrase.dropFirst())) {
            cycleHomeBalance(to: next)
        }
        .accessibilityIdentifier("wallet-balance")
    }

    private var balanceMaskTransition: AnyTransition {
        reduceMotion ? .opacity : AnyTransition(.blurReplace)
    }

    /// One step of the cycle. The haptic fires here rather than off a settings
    /// trigger, so fiat → hidden buzzes like every other step and a price that
    /// drops out doesn't.
    private func cycleHomeBalance(to next: HomeBalanceStep) {
        HapticFeedback.selection()
        withAnimation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.flip) {
            settings.applyHomeBalanceStep(next)
        }
    }

    // MARK: - Received Delta Beat

    /// The status line beneath the balance: the transient received-delta beat
    /// while a payment just landed, otherwise the fiat sub-amount. Always keeps
    /// [statusLineHeight] so hiding fiat never collapses the hero.
    @ViewBuilder
    private func balanceStatusLine(_ display: AmountDisplayText, secondaryValue: Double?) -> some View {
        ZStack {
            if let amount = receivedFeedback.amount {
                receivedDeltaBeat(amount)
                    .transition(reduceMotion ? .opacity : .asymmetric(insertion: .scale(scale: 0.9).combined(with: .opacity), removal: .opacity))
            } else if walletManager.isRuntimeReady, walletManager.isServerUnreachable {
                // Said here, in the line the balance already keeps for what
                // there is to say about it, so its coming and going moves
                // nothing. As a row above the list it pushed every payment
                // down a moment after launch, under a finger on its way to
                // one. The last known balance and history stay on screen.
                Text(Self.serverNotice)
                    .font(.body)
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, HeroAmountMetrics.sideInset)
                    .transition(.opacity)
                    .accessibilityLabel(Self.serverNoticeSpoken)
                    .accessibilityIdentifier("wallet-server-notice")
            } else if !settings.hideBalances, let secondary = display.secondary {
                Text(secondary)
                    .font(.body)
                    .monospacedDigit()
                    .contentTransition(reduceMotion ? .opacity : .numericText(value: secondaryValue ?? 0))
                    .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.valueRoll, value: secondaryValue)
                    .foregroundStyle(.secondary)
                    .transition(.opacity)
            }
        }
        .frame(height: statusLineHeight)
        .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade, value: walletManager.isServerUnreachable)
    }

    /// What the line under the balance says while the server cannot be
    /// reached. Short enough for one line; VoiceOver gets the whole thought.
    static let serverNotice = "Couldn't reach the server"
    static let serverNoticeSpoken = "Couldn't reach the server. Your balance may be out of date."

    /// Quiet "+2,500" beat. Monochrome (`.secondary`): no green, no checkmark,
    /// no bounce. The rolling balance above is the primary signal, this just
    /// names the exact amount that landed. Grouped via the canonical formatter,
    /// with no unit (the balance beside it carries it). VoiceOver-hidden; the balance
    /// announces the new total. While balances are hidden it reads "+****":
    /// the same beat, without the amount.
    @ViewBuilder
    private func receivedDeltaBeat(_ amount: UInt64) -> some View {
        Group {
            if settings.hideBalances {
                HiddenDigitsText(sign: "+", role: semiboldBody)
            } else {
                Text("+\(settings.formatAmountShort(amount))")
            }
        }
        .monospacedDigit()
        .font(.body.weight(.semibold))
        .foregroundStyle(.secondary)
        .accessibilityHidden(true)
    }

    /// The beat's type, so its hidden asterisks drop to the right centre line.
    private var semiboldBody: CashuTextRole {
        var role = CashuTextRole.body
        role.weight = .semibold
        return role
    }

    // MARK: - Arrival Beat

    /// One beat: the new rows push in and the balance rolls under one
    /// animation, and the "+N", haptic and announcement land on the same
    /// frame. Reads reduce-motion live because the coordinator calls this
    /// outside a body pass.
    private func playBeat(_ beat: HomeBeat) {
        let reduceMotion = UIAccessibility.isReduceMotionEnabled
        // The system list insertion: rows below glide down, the new row fades
        // in where it sits. No bounce.
        withAnimation(reduceMotion ? FeltMotion.crossFade : FeltMotion.arrival) {
            arrival.present(beat)
        }
        if beat.delta > 0 {
            // Reuses the sanctioned payment-received celebration spring
            // (Motion §6); reduce-motion collapses it to a cross-fade. Shows
            // the beat and re-arms a 2.5s dismiss timer; receipts that land
            // while it shows add to it.
            receivedFeedback.show(
                amount: beat.delta,
                animation: reduceMotion
                    ? FeltMotion.crossFade
                    : FeltMotion.celebration,
                exit: FeltMotion.crossFade
            )
        }
        confirmReceipts(beat.confirmations)
    }

    /// The "bitcoin landed" haptic and a polite spoken announcement, for a
    /// payment no other screen confirmed. One the Receive tab watched land has
    /// had both there already, so it never reaches here.
    private func confirmReceipts(_ receipts: [HomeReceipt]) {
        guard !receipts.isEmpty else { return }
        HapticFeedback.notification(.success)
        var announcement = AttributedString(HomeReceipt.announcement(
            for: receipts,
            hideBalances: settings.hideBalances
        ))
        // Queued behind whatever VoiceOver is reading, never cutting it off.
        announcement.accessibilitySpeechAnnouncementPriority = .low
        AccessibilityNotification.Announcement(announcement).post()
    }

    // MARK: - Recent Activity

    @ViewBuilder
    private var recentContent: some View {
        let items = recentItems
        VStack(spacing: 0) {
            // Always there, so the vault can be found before the wallet holds
            // anything to put in it.
            if walletManager.isRuntimeReady {
                VStack(alignment: .leading, spacing: 0) {
                    sectionHeader("Vault")
                    VaultRow(status: vault.status ?? shrincs.vaultRowStatus) {
                        HapticFeedback.selection()
                        showsVault = true
                    }
                }
                .padding(.top, 8)
                .padding(.horizontal, 16)
            }

            if !walletManager.isRuntimeReady, let message = walletManager.errorMessage {
                // The wallet could not be opened; nothing below can be trusted.
                InlineNotice(message: message, severity: .error)
                    .padding(.horizontal, 20)
                    .padding(.top, 8)
                    .accessibilityIdentifier("wallet-error-notice")
            }

            if items.isEmpty {
                Group {
                    if walletManager.hasLoadedTransactions {
                        // The newest blocks and the next one, and nothing
                        // else: the zero balance already says there is no
                        // activity (DESIGN.md, "Empty states").
                        NewestBlocksStrip(blocks: walletManager.recentBlocks, network: walletManager.network)
                            .padding(.horizontal, 8)
                    } else {
                        // Keep the pre-load slot quiet until the wallet's
                        // history has been read, so a returning wallet never
                        // flashes an empty state under a real balance.
                        Color.clear
                    }
                }
                // The room left under the vault's row, so the picture sits in
                // the middle of it and not pushed down against the tab bar.
                .containerRelativeFrame(.vertical) { height, _ in
                    max(height - Self.vaultSectionHeight, 280)
                }
                .padding(.horizontal, 16)
            } else {
                recentList(items)
                    .padding(.top, 8)
                    .padding(.horizontal, 16)
                    // Reduce motion: the list cross-fades as a whole instead
                    // of rows sliding to make room.
                    .id(reduceMotion ? items.map(\.id) : [])
                    .transition(.opacity)

                // Tail spacer so the last row can scroll under the
                // tab bar without sitting flush against it.
                Color.clear.frame(height: 32)
            }
        }
    }

    private func recentList(_ items: [WalletTransaction]) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            sectionHeader("Recent activity")

            ForEach(items) { item in
                TransactionRowView(transaction: item) {
                    HapticFeedback.selection()
                    isDetailSheetUp = true
                    selectedTransaction = item
                }
            }

            Button {
                navigationManager.showsHistory = true
            } label: {
                HStack(spacing: 4) {
                    Text("View all")
                    Image(systemName: "chevron.right").font(.caption2.weight(.semibold))
                }
                .font(.body.weight(.medium))
                .foregroundStyle(.secondary)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 16)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityHint("Opens History")
            .accessibilityIdentifier("wallet-view-all")
        }
    }

    /// About what the Vault header and its row take up, at ordinary text sizes.
    private static let vaultSectionHeight: CGFloat = 150

    private func sectionHeader(_ title: String) -> some View {
        Text(title)
            .cashuText(.overline)
            .foregroundStyle(.secondary)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 4)
            .padding(.top, 16)
            .padding(.bottom, 14)
    }

    // MARK: - Recent payments

    /// On-chain Bitcoin transactions merged with live Liquid SHRINCS vault activity.
    private var combinedTransactions: [WalletTransaction] {
        var seen = Set<String>()
        var merged: [WalletTransaction] = []
        for tx in walletManager.transactions + shrincs.transactions where seen.insert(tx.id).inserted {
            merged.append(tx)
        }
        return merged.sorted { $0.date > $1.date }
    }

    /// The rows home shows: the held set while a beat is pending, each row
    /// rendered from the wallet's current copy of it.
    private var recentItems: [WalletTransaction] {
        guard let shown = arrival.shown else { return liveRecentItems }
        let live = Dictionary(
            combinedTransactions.map { ($0.id, $0) },
            uniquingKeysWith: { first, _ in first }
        )
        return shown.rows.compactMap { live[$0.id] ?? arrival.cachedRow(id: $0.id) }
    }

    private var liveRecentItems: [WalletTransaction] {
        HomeActivity.recentTransactions(
            from: combinedTransactions,
            limit: recentRowCap
        )
    }

    private var liveState: LiveHomeState {
        LiveHomeState(
            snapshot: HomeSnapshot(
                rows: liveRecentItems.map { .init(id: $0.id, isIncoming: $0.type == .incoming) },
                balance: walletManager.balance
            ),
            loaded: walletManager.hasLoadedTransactions
        )
    }

    private var presence: HomePresence {
        // History plays arrivals itself, so home takes them silently.
        if isSelected, navigationManager.showsHistory { return .seenElsewhere }
        let covered = !isSelected
            || !isRootOnScreen
            || isBottomSheetPresented
            || isDetailSheetUp
            || scenePhase != .active
            || appLock.isLocked
        return covered ? .covered : .onScreen
    }

    // MARK: - Helpers

    private func balanceDisplay(_ sats: UInt64) -> AmountDisplayText {
        AmountFormatter.displayText(
            amountSats: sats,
            preferredPrimary: settings.homeBalancePrimary,
            showFiat: settings.showFiatBalance,
            btcPrice: priceService.btcPriceUSD,
            currencyCode: settings.bitcoinPriceCurrency,
            useBitcoinSymbol: settings.useBitcoinSymbol
        )
    }

    private func balanceNumericValue(_ sats: UInt64, primary: AmountDisplayPrimary) -> Double {
        primary == .fiat ? priceService.satsToFiat(sats) : Double(sats)
    }

    private func balanceSecondaryNumericValue(_ sats: UInt64, display: AmountDisplayText) -> Double? {
        guard display.secondary != nil else { return nil }
        return display.effectivePrimary == .fiat ? Double(sats) : priceService.satsToFiat(sats)
    }
}

private struct LiveHomeState: Equatable {
    let snapshot: HomeSnapshot
    let loaded: Bool
}

/// Home's balance takes at most 80% of the width it sits in: the screen, on a
/// phone. A short balance stays at full size well inside it; a long one shrinks
/// to fit it (the hero's own `minimumScaleFactor`) instead of running to the
/// screen's edges, so ₿17,042,542 settles near 52 pt on a 390 pt phone rather
/// than filling it at 64. Android caps the hero the same way
/// (`HomeBalanceWidthFraction`).
private struct HomeBalanceColumn: Layout {
    static let fraction: CGFloat = 0.8

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        guard let content = subviews.first else { return .zero }
        let size = content.sizeThatFits(narrowed(proposal))
        // Keeps the whole width for itself, so the button's tap area and the
        // centring are what they were.
        guard let width = proposal.width, width.isFinite else { return size }
        return CGSize(width: width, height: size.height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        subviews.first?.place(
            at: CGPoint(x: bounds.midX, y: bounds.midY),
            anchor: .center,
            proposal: narrowed(ProposedViewSize(width: bounds.width, height: bounds.height))
        )
    }

    private func narrowed(_ proposal: ProposedViewSize) -> ProposedViewSize {
        guard let width = proposal.width, width.isFinite else { return proposal }
        return ProposedViewSize(width: width * Self.fraction, height: proposal.height)
    }
}

private struct TopInsetHeightKey: PreferenceKey {
    static var defaultValue: CGFloat = 0
    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) {
        value = nextValue()
    }
}

#Preview {
    MainWalletView()
        .environmentObject(WalletManager())
        .environmentObject(NavigationManager())
}
