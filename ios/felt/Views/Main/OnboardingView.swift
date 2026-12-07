import SwiftUI

struct OnboardingView: View {
    @EnvironmentObject var walletManager: WalletManager
    @EnvironmentObject var handoff: OnboardingHandoffCoordinator
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @State private var restore = RestoreFlowState()
    @State private var currentStep: OnboardingStep = .welcome
    @State private var seedFieldFocused = false
    @State private var isCreating = false
    @State private var isRestoring = false
    @State private var errorMessage: String?

    // Seed phrase reveal / acknowledge state
    @State private var seedRevealed = false
    @State private var seedAcknowledged = false
    // Snapshot of the seed words taken when the seed step appears, so wallet
    // manager publishes during the step can't rebuild (and re-animate) the grid.
    @State private var mnemonicWords: [String] = []

    // iCloud restore state
    @State private var detectedICloudBackup: ICloudBackupInfo? = nil
    @State private var isDetectingICloudBackup = true
    /// Where the search for a restored wallet's bitcoin stands.
    @State private var scanPhase = RestoreScanPhase.scanning
    /// The step the scan was started from, for its Back.
    @State private var scanOrigin: OnboardingStep = .restoreInput
    @State private var scanTask: Task<Void, Never>?
    // Staged exit on the success screen: chrome recedes while the balance hero
    // holds, then the handoff curtain sweeps down over what remains.
    @State private var isCompleting = false

    // The field's entrance (first launch of onboarding only): the title
    // y-rise settles at ~400ms, then this flips at 450ms under a 900ms easeOut
    // so the field comes up like light in a room. A slow plain fade: it is a
    // background, not an object.
    @State private var fieldEntered = false

    // Per-step entrance animation triggers
    @State private var welcomeAppeared = false
    @State private var mnemonicAppeared = false
    @State private var restoreMethodAppeared = false
    @State private var restoreInputAppeared = false
    @State private var restoreScanAppeared = false
    @State private var iCloudPreviewAppeared = false

    enum RestoreScanPhase: Equatable {
        case scanning
        /// The server could not be reached; the search can be run again.
        case failed(String)
        case success
    }

    enum OnboardingStep {
        case welcome
        case showMnemonic
        case restoreMethod
        case restoreInput
        case iCloudRestore
        /// "Looking for your bitcoin", then its result.
        case restoreScan
    }

    var body: some View {
        ZStack {
            switch currentStep {
            case .welcome:
                welcomeStage
                    .transition(stepTransition)
            case .showMnemonic:
                showMnemonicStage
                    .transition(stepTransition)
            case .restoreMethod:
                restoreMethodStage
                    .transition(stepTransition)
            case .restoreInput:
                restoreInputStage
                    .transition(stepTransition)
            case .iCloudRestore:
                iCloudStage
                    .transition(stepTransition)
            case .restoreScan:
                restoreScanStage
                    .transition(stepTransition)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        // Behind the stage switch, in front of the window ground — error
        // banners and stage content render over it.
        .background { fieldLayer }
        .safeAreaInset(edge: .bottom) {
            // The chassis container never animates (brief §3) — only its text
            // and labels cross-fade in place, choreographed inside
            // OnboardingChassisView with value-scoped animations.
            OnboardingChassisView(model: chassisModel) {
                chassisAccessory
            }
            // The chassis ground: solid on scrolling steps (content must not
            // bleed under the CTAs), clear on the field pair so the field
            // continues faintly behind the
            // buttons. Driven by opacity, not a style swap, so it dissolves
            // inside the same 0.28s transaction as the field itself when the
            // pair is entered or left.
            .background {
                Rectangle()
                    .fill(.background)
                    .opacity(stepShowsField ? 0 : 1)
                    .ignoresSafeArea()
            }
        }
        .onAppear {
            startFieldEntrance()
        }
        .onDisappear { scanTask?.cancel() }
    }

    // MARK: - Field Layer

    /// The two adjacent steps that share the field. Nothing else gets it:
    /// not seed, not the restore substeps.
    private var stepShowsField: Bool {
        currentStep == .welcome || currentStep == .restoreMethod
    }

    /// Deterministic-evidence hook: launching with `FIELD_STATIC_TIME=2.5`
    /// freezes the field at that moment. Absent in normal launches.
    private static let fieldStaticTime: Double? =
        ProcessInfo.processInfo.environment["FIELD_STATIC_TIME"].flatMap(Double.init)

    /// The field layer: quiet ribbons in the colours of the icon's roses,
    /// rising from the bottom of the screen. Mounted once here at the root
    /// rather than inside the stages: Welcome and Restore Wallet are adjacent
    /// steps, and mounted per stage the field would unmount and fade back in
    /// on that swap, so the two screens would read as two wallpapers that
    /// happen to match. Hoisted, it keeps its clock and only the text above
    /// it changes. Visibility is opacity only: leaving the pair fades over
    /// the 0.28s step transition (the clock stops); returning fades back in.
    ///
    /// The layer covers the whole window and ignores the keyboard, so a
    /// keyboard coming or going never moves or resizes it. The mask keeps it
    /// clear of the title and lets it run on, faint, behind the buttons.
    private var fieldLayer: some View {
        WrapFieldView(staticTime: Self.fieldStaticTime, active: stepShowsField)
            .mask {
                LinearGradient(
                    stops: [
                        .init(color: .clear, location: 0),
                        .init(color: .clear, location: 0.3),
                        .init(color: .black, location: 0.6),
                        .init(color: .black, location: 1),
                    ],
                    startPoint: .top,
                    endPoint: .bottom
                )
            }
            .opacity(stepShowsField && fieldEntered ? 1 : 0)
            .ignoresSafeArea()
            // Reduce Motion, UI tests and frozen-frame launches never animate
            // the field's own fade.
            .transaction { t in
                if reduceMotion || IntegrationTestConfig.shouldDisableAnimations
                    || Self.fieldStaticTime != nil {
                    t.animation = nil
                }
            }
    }

    /// First-launch entrance: title y-rise settles (~400ms), then a 450ms
    /// delay and a 900ms easeOut fade. Under Reduce Motion the field is
    /// simply present — full opacity, no fade.
    private func startFieldEntrance() {
        guard !fieldEntered else { return }
        if reduceMotion || Self.fieldStaticTime != nil {
            fieldEntered = true
            return
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.45) {
            withAnimation(.easeOut(duration: 0.9)) {
                fieldEntered = true
            }
        }
    }

    // Quiet materialize between steps — no lateral slide. A horizontal push
    // read as jarring here; the incoming stage scales 0.96 → 1 while resolving
    // from blur (onboarding-restyle-brief §5), the outgoing stage just blurs
    // and fades (exits subtler than entrances). The entrance overlaps the tail
    // of the exit by ~80 ms. Reduce Motion is a plain crossfade.
    private var stepTransition: AnyTransition {
        guard !reduceMotion else { return .opacity }
        return .asymmetric(
            insertion: AnyTransition.scale(scale: 0.96)
                .combined(with: .materializeBlur(radius: 6))
                .combined(with: .opacity)
                .animation(.smooth(duration: 0.28).delay(0.10)),
            removal: AnyTransition.materializeBlur(radius: 6)
                .combined(with: .opacity)
                .animation(.easeOut(duration: 0.18))
        )
    }

    private func advance(to step: OnboardingStep) {
        resetAppeared(for: step)
        withAnimation(CashuMotion.stepSwap) {
            currentStep = step
        }
    }

    private func retreat(to step: OnboardingStep) {
        resetAppeared(for: step)
        withAnimation(CashuMotion.stepSwap) {
            currentStep = step
        }
    }

    private func resetAppeared(for step: OnboardingStep) {
        switch step {
        case .welcome: welcomeAppeared = false
        case .showMnemonic: mnemonicAppeared = false
        case .restoreMethod: restoreMethodAppeared = false
        case .restoreInput: restoreInputAppeared = false
        case .iCloudRestore: iCloudPreviewAppeared = false
        case .restoreScan: restoreScanAppeared = false
        }
    }

    private func triggerEntrance(_ action: @escaping () -> Void) {
        // Fire immediately — the step crossfade owns opacity, so we start
        // the y-rise the moment the view appears.
        action()
    }

    // Y-rise + a touch of blur ("materializing"), no opacity — the step
    // transition owns the fade; doubling opacity here flickers. Tightened to
    // 0.4 s / 12 pt / 0.07 s stagger so each screen settles crisply rather than
    // drifting, and so the rise doesn't compound the new directional slide.
    // Reduce Motion drops both the rise and the blur.
    @ViewBuilder
    private func stagger<V: View>(appeared: Bool, index: Int, @ViewBuilder content: () -> V) -> some View {
        content()
            .offset(y: reduceMotion ? 0 : (appeared ? 0 : 12))
            .blur(radius: reduceMotion ? 0 : (appeared ? 0 : 3))
            .animation(.smooth(duration: 0.4).delay(Double(index) * 0.07), value: appeared)
    }

    // MARK: - Chassis

    /// Per-step chassis content. Every button, label, disabled rule, and
    /// accessibility identifier moved here verbatim from the old inline CTA
    /// stacks — the chassis changes where actions live, never what they do.
    private var chassisModel: OnboardingChassisModel {
        switch currentStep {
        case .welcome:
            return OnboardingChassisModel(
                primary: OnboardingChassisAction(
                    label: "Create Wallet",
                    isLoading: isCreating,
                    isDisabled: isCreating,
                    accessibilityIdentifier: "onboarding-create-wallet",
                    action: createWallet
                ),
                secondary: OnboardingChassisAction(
                    label: "Restore Wallet",
                    isDisabled: isCreating,
                    action: {
                        HapticFeedback.selection()
                        advance(to: .restoreMethod)
                    }
                )
            )

        case .showMnemonic:
            return OnboardingChassisModel(
                primary: OnboardingChassisAction(
                    label: "I've Saved My Seed Phrase",
                    isDisabled: !seedAcknowledged,
                    accessibilityIdentifier: "onboarding-saved-seed",
                    action: {
                        HapticFeedback.selection()
                        finishOnboarding()
                    }
                )
            )

        case .restoreMethod:
            return OnboardingChassisModel(
                primary: OnboardingChassisAction(
                    label: "Restore from iCloud",
                    action: {
                        HapticFeedback.selection()
                        isDetectingICloudBackup = true
                        detectedICloudBackup = nil
                        advance(to: .iCloudRestore)
                    }
                ),
                secondary: OnboardingChassisAction(
                    label: "Use Seed Phrase",
                    action: {
                        HapticFeedback.selection()
                        advance(to: .restoreInput)
                    }
                )
            )

        case .restoreInput:
            return OnboardingChassisModel(
                primary: OnboardingChassisAction(
                    label: "Continue",
                    isLoading: isRestoring,
                    isDisabled: !restore.seedEntry.isComplete || restore.seedEntry.isReviewing || isRestoring,
                    // The seed keyboard's return key is also labelled
                    // "Continue", so a label-only query matches two elements.
                    accessibilityIdentifier: "onboarding-restore-continue",
                    action: initializeAndProceed
                )
                // Paste lives in the stage's chip row, not here: as a chassis
                // tertiary it vanished on the first keystroke and shifted
                // Continue (device review 2026-08-08), and it buried the most
                // common restore path under a disabled CTA.
            )

        case .iCloudRestore:
            // No backup is not a dead end. The seed phrase is the way
            // through, so the primary becomes that route rather than a
            // permanently disabled "Restore Wallet".
            if case .notFound = iCloudPreviewState {
                return OnboardingChassisModel(
                    primary: OnboardingChassisAction(
                        label: "Use Seed Phrase Instead",
                        action: {
                            HapticFeedback.selection()
                            advance(to: .restoreInput)
                        }
                    )
                )
            }
            return OnboardingChassisModel(
                primary: OnboardingChassisAction(
                    label: "Restore Wallet",
                    isLoading: isRestoring,
                    isDisabled: isDetectingICloudBackup || detectedICloudBackup == nil || isRestoring,
                    accessibilityIdentifier: "onboarding-restore-icloud",
                    action: runICloudRestore
                )
            )

        case .restoreScan:
            switch scanPhase {
            case .scanning:
                // No actions while looking: the stage's spinner carries it.
                return OnboardingChassisModel()
            case .failed:
                return OnboardingChassisModel(
                    primary: OnboardingChassisAction(
                        label: "Try Again",
                        accessibilityIdentifier: "onboarding-scan-retry",
                        action: startScan
                    )
                )
            case .success:
                return OnboardingChassisModel(
                    primary: OnboardingChassisAction(
                        label: "Open Wallet",
                        isDisabled: isCompleting,
                        accessibilityIdentifier: "onboarding-open-wallet",
                        action: openRestoredWallet
                    ),
                    contentOpacity: isCompleting ? 0 : 1
                )
            }
        }
    }

    /// The seed-acknowledge row is the one control that must sit adjacent to
    /// the primary it gates — it rides the chassis accessory slot, above the
    /// primary so it can never move the button. The "never share" warning sits
    /// with it for the same reason: pinned here it argues for the checkbox
    /// directly below it and can never push the CTA around.
    @ViewBuilder
    private var chassisAccessory: some View {
        if currentStep == .showMnemonic {
            VStack(spacing: 20) {
                seedWarningNotice
                seedAcknowledgeRow
            }
        }
    }

    /// Mirrors the acknowledge row's geometry — icon column, gap, and text
    /// style all match — so the two read as one aligned block. Deliberately a
    /// triangle, not a check-shield: a shield reads as "you're protected",
    /// which is the opposite of what this sentence says.
    private var seedWarningNotice: some View {
        HStack(spacing: 12) {
            Image(systemName: "exclamationmark.triangle.fill")
                .font(.title3)
            Text("Never share these words with anyone.")
                .font(.subheadline)
                .multilineTextAlignment(.leading)
            Spacer(minLength: 0)
        }
        .foregroundStyle(.orange)
        .accessibilityElement(children: .combine)
    }

    private var seedAcknowledgeRow: some View {
        Button(action: {
            HapticFeedback.selection()
            withAnimation(CashuMotion.flip) { seedAcknowledged.toggle() }
        }) {
            HStack(spacing: 12) {
                Image(systemName: seedAcknowledged ? "checkmark.circle.fill" : "circle")
                    .font(.title3)
                    .foregroundStyle(seedAcknowledged ? Color.primary : Color.secondary)
                    .contentTransition(.symbolEffect(.replace))
                    // Value-scoped so the checkbox flip stays animated
                    // under the chassis' step-change shield.
                    .animation(CashuMotion.flip, value: seedAcknowledged)
                Text("I've written down my seed phrase and stored it safely.")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.leading)
                Spacer(minLength: 0)
            }
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("onboarding-ack-seed")
    }

    // MARK: - Welcome Stage

    private var welcomeStage: some View {
        VStack(spacing: 0) {
            stagger(appeared: welcomeAppeared, index: 0) {
                // The only title that keeps a hardcoded break, at the
                // sentence boundary: left to wrap naturally it would split
                // the second sentence.
                OnboardingStepHeader(
                    title: "Your bitcoin.\nIn your pocket.",
                    subhead: "A simple, self-custodial Bitcoin wallet."
                )
            }
            // No bar button on this step, so the title takes the full inset
            // and lands on the same line as every other step's.
            .padding(.top, OnboardingMetrics.titleTopInset)

            Spacer(minLength: 0)

            if let error = walletManager.errorMessage {
                ErrorBannerView(message: "Couldn't start the wallet. \(error)", severity: .error)
                    .padding(.horizontal)
                    .padding(.bottom, 8)
                    .transition(reduceMotion ? .opacity : .opacity.combined(with: .move(edge: .top)))
            }

            if let error = errorMessage {
                InlineNotice(message: error, severity: .error)
                    .padding(.horizontal)
                    .padding(.bottom, 8)
                    .transition(reduceMotion ? .opacity : .opacity.combined(with: .move(edge: .top)))
            }
        }
        .frame(maxWidth: .infinity)
        .animation(CashuMotion.settle, value: errorMessage)
        .animation(CashuMotion.settle, value: walletManager.errorMessage)
        .onAppear {
            triggerEntrance { welcomeAppeared = true }
        }
    }

    // MARK: - Restore Method Stage

    private var restoreMethodStage: some View {
        VStack(spacing: 0) {
            OnboardingBackButton { retreat(to: .welcome) }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, OnboardingMetrics.gutter)
                .padding(.top, OnboardingMetrics.barTopInset)

            stagger(appeared: restoreMethodAppeared, index: 0) {
                OnboardingStepHeader(
                    title: "Restore wallet.",
                    subhead: "Choose how to restore your wallet."
                )
            }
            .padding(.top, OnboardingMetrics.titleGap)

            Spacer(minLength: 0)
        }
        .frame(maxWidth: .infinity)
        .onAppear {
            triggerEntrance { restoreMethodAppeared = true }
        }
    }

    // MARK: - iCloud Restore Stage

    private var iCloudStage: some View {
        iCloudPreviewStage
        .task {
            // Detection blocks on a keychain query. Run it off the main actor
            // so it can't hitch the crossfade into this screen.
            let info = await WalletManager.detectICloudBackupOffMain()
            withAnimation(reduceMotion ? nil : CashuMotion.settle) {
                detectedICloudBackup = info
                isDetectingICloudBackup = false
            }
        }
    }

    private enum ICloudPreviewState {
        case detecting
        case found(ICloudBackupInfo)
        case notFound
    }

    private var iCloudPreviewState: ICloudPreviewState {
        if isDetectingICloudBackup { return .detecting }
        if let backup = detectedICloudBackup { return .found(backup) }
        return .notFound
    }

    private var iCloudPreviewIcon: String {
        switch iCloudPreviewState {
        case .detecting: return "icloud"
        case .found: return "icloud.and.arrow.down"
        case .notFound: return "exclamationmark.icloud"
        }
    }

    private var iCloudPreviewTitle: String {
        switch iCloudPreviewState {
        case .detecting: return "Checking iCloud…"
        case .found: return "Wallet found in iCloud."
        case .notFound: return "No backup in iCloud."
        }
    }

    private var iCloudPreviewStage: some View {
        VStack(spacing: 0) {
            OnboardingBackButton { retreat(to: .restoreMethod) }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, OnboardingMetrics.gutter)
                .padding(.top, OnboardingMetrics.barTopInset)

            stagger(appeared: iCloudPreviewAppeared, index: 0) {
                VStack(alignment: .leading, spacing: 14) {
                    // Header reflects detection state — no longer a hardcoded
                    // "Wallet found" that contradicts a "no backup" body.
                    OnboardingStepHeader(title: iCloudPreviewTitle)

                    Image(systemName: iCloudPreviewIcon)
                        .font(.largeTitle)
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 28)
                        .padding(.top, 10)
                        .contentTransition(.symbolEffect(.replace))

                    Group {
                        switch iCloudPreviewState {
                        case .detecting:
                            HStack(spacing: 8) {
                                ProgressView().scaleEffect(0.75)
                                Text("Checking iCloud…")
                            }
                        case .found(let backup):
                            if let timestamp = backup.timestamp {
                                Text("Backed up \(timestamp.formatted(date: .abbreviated, time: .shortened))")
                            } else {
                                Text("Your seed phrase is in iCloud Keychain.")
                            }
                        case .notFound:
                            Text("Make sure you're signed in to the same Apple ID with iCloud Keychain enabled. Otherwise, restore with your seed phrase.")
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    }
                    .font(.callout)
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 28)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.top, OnboardingMetrics.titleGap)

            Spacer()

            if let error = errorMessage {
                ErrorBannerView(message: error, severity: .error)
                    .padding(.horizontal)
                    .padding(.bottom, 8)
                    .transition(reduceMotion ? .opacity : .opacity.combined(with: .move(edge: .top)))
            }
        }
        .frame(maxWidth: .infinity)
        .animation(CashuMotion.settle, value: errorMessage)
        .onAppear {
            triggerEntrance { iCloudPreviewAppeared = true }
        }
    }

    private func runICloudRestore() {
        guard detectedICloudBackup != nil, !isRestoring else { return }
        isRestoring = true
        errorMessage = nil
        Task { @MainActor in
            do {
                try await walletManager.restoreFromICloudBackup()
                beginScan(from: .iCloudRestore)
            } catch {
                errorMessage = error.userFacingWalletMessage
            }
            isRestoring = false
        }
    }

    // MARK: - Restore Scan Stage

    /// "Looking for your bitcoin": the full scan a restored seed needs before
    /// the wallet knows what it holds, then what it found.
    private var restoreScanStage: some View {
        VStack(spacing: 0) {
            // Back is only offered once the search has failed, but it holds
            // its place throughout, so the title never moves.
            OnboardingBackButton { retreat(to: scanOrigin) }
                .opacity(scanDidFail ? 1 : 0)
                .disabled(!scanDidFail)
                .accessibilityHidden(!scanDidFail)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, OnboardingMetrics.gutter)
                .padding(.top, OnboardingMetrics.barTopInset)

            stagger(appeared: restoreScanAppeared, index: 0) {
                OnboardingStepHeader(title: scanTitle, subhead: scanSubhead)
            }
            .padding(.top, OnboardingMetrics.titleGap)
            .opacity(isCompleting ? 0 : 1)

            Spacer()

            switch scanPhase {
            case .scanning:
                ProgressView()
                    .scaleEffect(1.5)
                    .transition(.opacity)
            case .failed(let message):
                InlineNotice(message: message, severity: .error)
                    .padding(.horizontal, OnboardingMetrics.gutter)
                    .transition(.opacity)
                    .accessibilityIdentifier("onboarding-scan-error")
            case .success:
                // Hero: the recovered balance, held at full opacity while the
                // chrome recedes, until the curtain covers it.
                AmountLockup(
                    parts: AmountFormatter.satsParts(
                        walletManager.balance,
                        useBitcoinSymbol: SettingsManager.shared.useBitcoinSymbol
                    ),
                    value: Double(walletManager.balance),
                    accessibilityPrefix: "Balance"
                )
                .padding(.horizontal, OnboardingMetrics.gutter)
                .padding(.bottom, 16)

                Image(systemName: "checkmark.circle.fill")
                    .font(.statusGlyph)
                    .foregroundStyle(.green)
                    // One hero gesture: the symbol bounce. Reduce Motion gets a
                    // plain fade, no bounce.
                    .symbolEffect(.bounce, value: reduceMotion ? false : scanPhase == .success)
                    .transition(reduceMotion ? .opacity : .scale(scale: 0.85).combined(with: .opacity))
                    .opacity(isCompleting ? 0 : 1)
            }

            Spacer()
        }
        .frame(maxWidth: .infinity)
        .animation(reduceMotion ? .easeOut(duration: 0.25) : CashuMotion.reflow, value: scanPhase)
        .onAppear {
            triggerEntrance { restoreScanAppeared = true }
        }
    }

    private var scanDidFail: Bool {
        if case .failed = scanPhase { return true }
        return false
    }

    private var scanTitle: String {
        scanPhase == .success ? "Wallet restored." : "Looking for your bitcoin"
    }

    private var scanSubhead: String? {
        switch scanPhase {
        case .scanning: "This can take a minute."
        case .failed: nil
        case .success:
            walletManager.balance > 0
                ? "Your wallet is ready."
                : "No bitcoin found for this seed phrase."
        }
    }

    /// Moves to the scan step and starts looking.
    private func beginScan(from origin: OnboardingStep) {
        scanOrigin = origin
        scanPhase = .scanning
        isCompleting = false
        advance(to: .restoreScan)
        startScan()
    }

    private func startScan() {
        scanTask?.cancel()
        withAnimation(CashuMotion.stepSwap) { scanPhase = .scanning }
        scanTask = Task { @MainActor in
            do {
                try await walletManager.scanForFunds()
                guard !Task.isCancelled else { return }
                withAnimation(CashuMotion.stepSwap) { scanPhase = .success }
                HapticFeedback.notification(.success)
            } catch {
                guard !Task.isCancelled else { return }
                withAnimation(CashuMotion.stepSwap) {
                    scanPhase = .failed(error.userFacingWalletMessage)
                }
            }
        }
    }

    private func openRestoredWallet() {
        guard !isCompleting else { return }
        HapticFeedback.selection()

        // Reduce Motion: skip the staged exit entirely; the coordinator also
        // skips the curtain, so ContentView's plain crossfade is the whole
        // transition (opacity is vestibular-safe).
        if reduceMotion {
            handoff.begin(reduceMotion: true) {
                walletManager.completeOnboarding()
            }
            return
        }

        // Chrome recedes while the balance hero holds; the curtain sweeps down
        // over both and the handoff flips `needsOnboarding` at full cover.
        withAnimation(.easeOut(duration: 0.22)) { isCompleting = true }
        handoff.begin(reduceMotion: false) {
            walletManager.completeOnboarding()
        }
    }

    // MARK: - Show Mnemonic Stage

    private var showMnemonicStage: some View {
        ScrollView {
            VStack(spacing: 0) {
            OnboardingBackButton { retreat(to: .welcome) }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, OnboardingMetrics.gutter)
                .padding(.top, OnboardingMetrics.barTopInset)

            // Title + subhead only, like every sibling step. The "never share"
            // warning used to sit here; it now rides the chassis accessory
            // directly above the acknowledge row it argues for.
            stagger(appeared: mnemonicAppeared, index: 0) {
                OnboardingStepHeader(
                    title: "Your seed phrase.",
                    subhead: "Write these 12 words down in order. This is the only way to recover your wallet."
                )
            }
            .padding(.top, OnboardingMetrics.titleGap)

            // The seed grid deliberately gets NO stagger entrance: any offset/
            // blur ramp on this block reads as a flicker on first paint, and
            // re-composition mid-entrance restarts it. The step crossfade owns
            // its appearance; the tap-to-reveal animation is untouched.
            ZStack {
                // While hidden, the real words are never put into the view at
                // all — masked strings stand in, exactly like Android's
                // "••••••" placeholders.
                //
                // `.redacted` stops the words being *drawn*, but a `Text` still
                // publishes its own string to the accessibility tree, and
                // `.accessibilityHidden` does not reliably reach the lazily
                // created children of a `LazyVGrid`. VoiceOver could therefore
                // read all 12 words aloud while they sat blurred on screen.
                // Substituting the content is the only version of "hidden" that
                // VoiceOver honours too. As a bonus the uniform mask width
                // stops the redaction bars leaking each word's length.
                mnemonicWordsGrid(
                    words: seedRevealed
                        ? mnemonicWords
                        : Array(repeating: "••••••", count: mnemonicWords.count)
                )
                    // A bare `.blur` is animatable, and on this screen's
                    // entrance transition SwiftUI ramps the radius up from its
                    // identity (0 = fully legible), briefly exposing the phrase
                    // before it settles at 9 — the "flicker" users reported.
                    // Redaction can't be defeated by an animation: while
                    // unrevealed the real characters are never drawn, so no
                    // animation timing can leak them. The blur stays purely for
                    // the reveal aesthetic and animates 9 → 0 on tap; the
                    // simultaneous un-redact is masked under that blur.
                    .redacted(reason: seedRevealed ? [] : .placeholder)
                    .blur(radius: seedRevealed ? 0 : 9)
                    .allowsHitTesting(seedRevealed)
                    // The hidden branch contains masks rather than secrets, so
                    // VoiceOver can verify that the phrase is concealed. The
                    // actual words enter the tree only after reveal.

                if !seedRevealed {
                    VStack(spacing: 6) {
                        Image(systemName: "eye")
                            .font(.title3)
                        Text("Tap to reveal")
                            .font(.subheadline)
                    }
                    .foregroundStyle(.secondary)
                    // Include the gap between the icon and caption in the tap target.
                    .contentShape(Rectangle())
                    .accessibilityElement(children: .ignore)
                    .accessibilityLabel("Reveal seed phrase")
                    .accessibilityHint("Shows your 12-word recovery phrase")
                    .accessibilityAddTraits(.isButton)
                    .accessibilityAction(.default, toggleSeedReveal)
                }
            }
            // Tapping a revealed card hides it again — the phrase should be
            // easy to put away once it's been written down, not stuck on
            // screen for the rest of the step. The label tracks the state so
            // VoiceOver announces the action it will actually perform.
            .accessibilityAction(
                named: seedRevealed ? "Hide seed phrase" : "Reveal seed phrase",
                toggleSeedReveal
            )
            // The Seed Card Exception (DESIGN.md §5): the phrase is a single
            // object you act on, not screen content, so it earns a container.
            // The card is also what gives tap-to-reveal a visible edge — the
            // gesture used to target an invisible rectangle.
            .padding(20)
            .frame(maxWidth: .infinity)
            .quietSurface(in: RoundedRectangle(cornerRadius: 14))
            // Must match the card's shape, not a bare rect, so the hit area is
            // exactly the surface the user can see.
            .contentShape(RoundedRectangle(cornerRadius: 14))
            .onTapGesture(perform: toggleSeedReveal)
            .padding(.horizontal, OnboardingMetrics.gutter)
            .padding(.top, 24)

            Button(action: copyMnemonic) {
                HStack(spacing: 6) {
                    Image(systemName: "doc.on.doc")
                    Text("Copy")
                }
            }
            .textLinkButton()
            .frame(maxWidth: .infinity)
            // The card edge already separates the link from the words, so this
            // is less than the 20 the bare grid needed.
            .padding(.top, 16)

            Spacer(minLength: 24)
            }
        }
        .onAppear {
            mnemonicWords = walletManager.getMnemonicWords()
            // Every entry to this step starts hidden and unacknowledged.
            // These three are @State on the root, so without this a back-out
            // to Welcome and a second Create Wallet would re-enter with the
            // phrase still revealed — and, worse, with the CTA already armed
            // over words the user hasn't looked at this time. Resetting here
            // rather than in `createWallet()` covers every entry path.
            //
            // Android gets the same reset for free: `seedAcknowledged` is
            // cleared in the Welcome chassis' onCreate, and `revealed` /
            // `copied` are `remember` state that dies with the stage
            // composable.
            seedRevealed = false
            seedAcknowledged = false
            triggerEntrance { mnemonicAppeared = true }
        }
    }

    /// Tapping the card toggles the phrase. Hiding is safe in the same way
    /// revealing is: `.redacted` flips instantly so the real characters stop
    /// being drawn on the same frame, and only the blur ramps — there is no
    /// window where the words sit unblurred.
    private func toggleSeedReveal() {
        HapticFeedback.selection()
        withAnimation(reduceMotion ? nil : CashuMotion.flip) {
            seedRevealed.toggle()
        }
    }

    private func copyMnemonic() {
        SeedPhrase.copyToClipboard(mnemonicWords.joined(separator: " "))
        // A finished copy, as every other Copy in the app confirms it.
        HapticFeedback.notification(.success)
        ConfirmationToast.show("Copied recovery phrase")
    }

    private func mnemonicWordsGrid(words: [String]) -> some View {
        RecoveryWordGrid(words: words)
    }

    // MARK: - Restore Input Stage

    private var restoreInputStage: some View {
        VStack(spacing: 0) {
            OnboardingBackButton {
                // The same exit as every other step: the tap answers at once
                // with the 0.28s materialize cross-fade, and the keyboard
                // drops concurrently as its own system motion. Three earlier
                // passes tried to *sequence* keyboard-then-cross-fade and each
                // read as a dead wait followed by a lurch; the sequencing was
                // only ever needed because the field's layout used to move
                // with the keyboard's safe area. Now that the field is
                // keyboard-blind (see `fieldLayer`), the dismissing
                // keyboard simply uncovers a stage that is already settling,
                // which is how every stock iOS pop-with-keyboard behaves.
                //
                // Back is one hop to the method chooser, not two to welcome
                // (product decision, reversing the restyle brief's rule).
                seedFieldFocused = false
                retreat(to: .restoreMethod)
            }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, OnboardingMetrics.gutter)
                .padding(.top, OnboardingMetrics.barTopInset)

            stagger(appeared: restoreInputAppeared, index: 0) {
                OnboardingStepHeader(
                    title: "Restore wallet.",
                    subhead: SeedEntryCopy.subhead
                )
            }
            .padding(.top, OnboardingMetrics.titleGap)

            // Scrolls because the keyboard is up for this whole step: on an SE
            // at a large Dynamic Type size the card, chips and helper line do
            // not fit the band above it, and clipping them would be worse than
            // a short scroll.
            ScrollView {
                stagger(appeared: restoreInputAppeared, index: 1) {
                    SeedWordEntryField(
                        entry: $restore.seedEntry,
                        isFocused: $seedFieldFocused,
                        notice: restore.seedNotice,
                        onOutcome: handleSeedOutcome,
                        onPaste: pasteMnemonicFromClipboard
                    )
                }
                .padding(.top, 32)
                .padding(.bottom, ScrollFadeMetrics.band)
            }
            .scrollDismissesKeyboard(.never)
            .scrollBounceBehavior(.basedOnSize)
            .scrollEdgeFade(bottom: 0)
            .frame(maxHeight: .infinity)

            if let error = errorMessage {
                ErrorBannerView(message: error, severity: .error)
                    .padding(.horizontal)
                    .padding(.top, 16)
                    .transition(reduceMotion ? .opacity : .opacity.combined(with: .move(edge: .top)))
            }
        }
        .animation(CashuMotion.settle, value: errorMessage)
        .onAppear {
            triggerEntrance { restoreInputAppeared = true }
            // Word-by-word entry is keyboard-driven, so the field autofocuses,
            // a deliberate exception to the "land calm" rule. Immediately, not
            // after a settle delay: the keyboard
            // rises alongside the stage materialize the way it rides a stock
            // push (becomeFirstResponder in viewWillAppear). The "two fighting
            // motions" of the earlier device review were the field reacting
            // to the keyboard's safe area, fixed at the root; the delayed
            // variant answered the tap twice, seconds apart.
            seedFieldFocused = true
        }
        .onDisappear { seedFieldFocused = false }
        .onChange(of: restore.seedEntry.isReviewing) { _, reviewing in
            // Leaving the review grid means the user is fixing a word; the
            // checksum message that sent them there is no longer true.
            if !reviewing { restore.seedNotice = nil }
        }
    }

    /// Every commit reports back so the host can clear stale copy and run the
    /// checksum at the only moment it can be run.
    private func handleSeedOutcome(_ outcome: SeedCommitOutcome) {
        if outcome != .ignored { restore.seedNotice = nil }
        guard outcome == .completed else { return }
        runSeedChecksum()
    }

    /// The wordlist check is local and per-word; the BIP-39 checksum needs all
    /// twelve and can only say "one of these is wrong", never which one. So the
    /// failure hands the user the whole phrase to look at.
    private func runSeedChecksum() {
        if restore.reviewChecksum(validate: walletManager.validateMnemonic) { seedFieldFocused = false }
    }

    private func pasteMnemonicFromClipboard() {
        guard let content = UIPasteboard.general.string else {
            restore.seedNotice = SeedEntryNotice(message: SeedEntryCopy.pasteUnusable, severity: .caution)
            return
        }
        seedFieldFocused = restore.pasteSeed(content, validate: walletManager.validateMnemonic)
    }

    // MARK: - Actions

    private func createWallet() {
        // An interrupted onboarding may have already created and persisted a
        // wallet. Never regenerate its seed — the user may have written those
        // words down. Re-show the existing phrase instead.
        if walletManager.mnemonic != nil {
            advance(to: .showMnemonic)
            return
        }

        isCreating = true
        errorMessage = nil

        Task { @MainActor in
            do {
                try await walletManager.createNewWallet()
                advance(to: .showMnemonic)
            } catch {
                errorMessage = "Couldn't create the wallet. \(error.userFacingWalletMessage)"
                AppLogger.wallet.error("Create wallet error: \(error)")
            }
            isCreating = false
        }
    }

    private func initializeAndProceed() {
        // Already normalised: every word was committed from the wordlist.
        let cleanedMnemonic = restore.seedEntry.phrase

        guard walletManager.validateMnemonic(cleanedMnemonic) else {
            // Not a banner — a checksum failure is fixable, and the review grid
            // is where it gets fixed.
            runSeedChecksum()
            return
        }

        isRestoring = true
        errorMessage = nil

        Task {
            do {
                try await walletManager.restoreWallet(mnemonic: cleanedMnemonic)
                seedFieldFocused = false
                beginScan(from: .restoreInput)
            } catch {
                errorMessage = "Couldn't restore the wallet. \(error.userFacingWalletMessage)"
            }
            isRestoring = false
        }
    }

    private func finishOnboarding() {
        // Onboarding complete — the handoff curtain flips the gate at full cover.
        handoff.begin(reduceMotion: reduceMotion) {
            walletManager.completeOnboarding()
        }
    }
}

#Preview {
    OnboardingView()
        .environmentObject(WalletManager())
        .environmentObject(OnboardingHandoffCoordinator())
}
