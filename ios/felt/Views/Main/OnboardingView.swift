import SwiftUI

struct OnboardingView: View {
    @EnvironmentObject var walletManager: WalletManager
    @EnvironmentObject var handoff: OnboardingHandoffCoordinator
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase

    @State private var restore = RestoreFlowState()
    @State private var currentStep: OnboardingStep = .welcome
    @State private var seedFieldFocused = false
    @State private var isCreating = false
    @State private var isRestoring = false
    @State private var errorMessage: String?

    // Seal seed phrase tile state (tap one at a time, or Show all)
    @State private var mnemonicWords: [String] = []
    @State private var openSeedTile: Int? = nil
    @State private var allSeedShown = false
    @State private var seenSeedIndices: Set<Int> = []

    // Hold-to-seal state
    @State private var sealHold = SealHoldController()

    // Restore 12-tile animation state (0ms on typed commit, 12ms stagger on Paste)
    @State private var restoreBatchFill = false
    @State private var previousRestoreCount = 0

    // iCloud restore state
    @State private var detectedICloudBackup: ICloudBackupInfo? = nil
    @State private var isDetectingICloudBackup = true

    // Scan state
    @State private var scanPhase = RestoreScanPhase.scanning
    @State private var scanOrigin: OnboardingStep = .restoreInput
    @State private var scanTask: Task<Void, Never>?
    @State private var restoredVaultBalance: UInt64 = 0

    // Measured global frame of the stage's 220pt SealCellGrid for the Wallet-tab flight
    @State private var stageGridFrame: CGRect? = nil
    @State private var isCompleting = false

    // Per-step entrance stagger triggers
    @State private var stepAppeared = false

    enum RestoreScanPhase: Equatable {
        case scanning
        case failed(String)
        case success
    }

    enum OnboardingStep: Equatable {
        case welcome
        case showMnemonic
        case sealWallet
        case restoreMethod
        case restoreInput
        case iCloudRestore
        case restoreScan
    }

    var body: some View {
        ZStack {
            Color(.systemBackground)
                .ignoresSafeArea()

            switch currentStep {
            case .welcome:
                welcomeStage
                    .transition(stepTransition)
            case .showMnemonic:
                showMnemonicStage
                    .transition(stepTransition)
            case .sealWallet:
                sealWalletStage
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
        .safeAreaInset(edge: .bottom) {
            OnboardingChassisView(model: chassisModel) {
                chassisAccessory
            }
            .background {
                Rectangle()
                    .fill(.background)
                    .ignoresSafeArea()
            }
        }
        .onAppear {
            sealHold.configure {
                // Sealing updates state immediately; chassis relabels to Open Wallet.
            }
            stepAppeared = true
        }
        .onDisappear {
            scanTask?.cancel()
            sealHold.stop()
        }
    }

    // MARK: - Step Transitions

    private var stepTransition: AnyTransition {
        guard !reduceMotion else { return .opacity }
        return .asymmetric(
            insertion: AnyTransition.scale(scale: 0.96)
                .combined(with: .materializeBlur(radius: 6))
                .combined(with: .opacity)
                .animation(.timingCurve(0.23, 1, 0.32, 1, duration: 0.22).delay(0.04)),
            removal: AnyTransition.materializeBlur(radius: 6)
                .combined(with: .opacity)
                .animation(.timingCurve(0.23, 1, 0.32, 1, duration: 0.16))
        )
    }

    private func advance(to step: OnboardingStep) {
        stepAppeared = false
        withAnimation(FeltMotion.stepSwap) {
            currentStep = step
        }
        Task { @MainActor in stepAppeared = true }
    }

    private func retreat(to step: OnboardingStep) {
        stepAppeared = false
        withAnimation(FeltMotion.stepSwap) {
            currentStep = step
        }
        Task { @MainActor in stepAppeared = true }
    }

    @ViewBuilder
    private func rise<V: View>(index: Double, @ViewBuilder content: () -> V) -> some View {
        content()
            .offset(y: reduceMotion ? 0 : (stepAppeared ? 0 : 8))
            .animation(
                reduceMotion
                    ? nil
                    : .timingCurve(0.23, 1, 0.32, 1, duration: 0.24).delay(0.04 + index * 0.04),
                value: stepAppeared
            )
    }

    // MARK: - Chassis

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
                    label: "Continue",
                    isDisabled: seenSeedIndices.count < 12,
                    accessibilityIdentifier: "onboarding-saved-seed",
                    action: {
                        HapticFeedback.selection()
                        sealHold.reset()
                        advance(to: .sealWallet)
                    }
                ),
                secondary: allSeedShown && !mnemonicWords.isEmpty
                    ? OnboardingChassisAction(
                        label: "Copy Seed Phrase",
                        accessibilityIdentifier: "onboarding-copy-seed",
                        action: copyMnemonic
                    )
                    : nil
            )

        case .sealWallet:
            if sealHold.isSealed {
                return OnboardingChassisModel(
                    primary: OnboardingChassisAction(
                        label: "Open Wallet",
                        isDisabled: isCompleting,
                        accessibilityIdentifier: "onboarding-open-wallet",
                        holdController: sealHold,
                        action: { openWallet(restored: false) }
                    ),
                    contentOpacity: isCompleting ? 0 : 1
                )
            } else {
                return OnboardingChassisModel(
                    primary: OnboardingChassisAction(
                        label: "Hold to Seal",
                        accessibilityIdentifier: "onboarding-hold-to-seal",
                        holdController: sealHold,
                        action: {}
                    )
                )
            }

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
                    accessibilityIdentifier: "onboarding-restore-continue",
                    action: initializeAndProceed
                )
            )

        case .iCloudRestore:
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
                        action: { openWallet(restored: true) }
                    ),
                    contentOpacity: isCompleting ? 0 : 1
                )
            }
        }
    }

    @ViewBuilder
    private var chassisAccessory: some View {
        if currentStep == .showMnemonic {
            Text("Anyone with these words can take your bitcoin.")
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
                .frame(maxWidth: .infinity)
        }
    }

    // MARK: - Stage Chrome Helper

    @ViewBuilder
    private func topBar(back: (() -> Void)? = nil, visible: Bool = true) -> some View {
        HStack {
            if let back {
                OnboardingBackButton(action: back)
                    .opacity(visible ? 1 : 0)
                    .disabled(!visible)
                    .accessibilityHidden(!visible)
            }
            Spacer(minLength: 0)
        }
        .frame(height: OnboardingMetrics.barHeight)
        .padding(.horizontal, OnboardingMetrics.gutter)
        .padding(.top, OnboardingMetrics.barTopInset)
    }

    // MARK: - 1. Welcome Stage

    private var welcomeStage: some View {
        VStack(spacing: 0) {
            topBar()

            Spacer(minLength: 0)

            rise(index: 0) {
                SealCellGrid(mode: isCreating ? .flicker(count: SealCellPattern.fullCount) : .welcomeF)
            }

            rise(index: 1) {
                OnboardingStepHeader(
                    title: "Your bitcoin,\nin your pocket",
                    subhead: "A simple, self-custodial Bitcoin wallet."
                )
            }
            .padding(.top, 18)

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
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .animation(FeltMotion.settle, value: errorMessage)
        .animation(FeltMotion.settle, value: walletManager.errorMessage)
    }

    // MARK: - 2. Seed Phrase Stage (12 Tap-to-Reveal Tiles)

    private var showMnemonicStage: some View {
        ScrollView {
            VStack(spacing: 0) {
                topBar { retreat(to: .welcome) }

                rise(index: 0) {
                    SealSeedTilesGrid(
                        words: mnemonicWords,
                        openIndex: openSeedTile,
                        allShown: allSeedShown,
                        seenIndices: seenSeedIndices,
                        onTap: { index in
                            HapticFeedback.selection()
                            if allSeedShown {
                                setAllSeedShown(false)
                            }
                            if openSeedTile == index {
                                openSeedTile = nil
                            } else {
                                openSeedTile = index
                                seenSeedIndices.insert(index)
                            }
                        }
                    )
                    .padding(.horizontal, OnboardingMetrics.gutter)
                }
                .padding(.top, 20)

                rise(index: 0.9) {
                    SealSeenCounter(seenCount: seenSeedIndices.count)
                }
                .padding(.top, 16)

                rise(index: 1.4) {
                    Button {
                        HapticFeedback.selection()
                        let next = !allSeedShown
                        openSeedTile = nil
                        if next {
                            seenSeedIndices = Set(0..<12)
                        }
                        setAllSeedShown(next)
                    } label: {
                        Text(allSeedShown ? "Hide all" : "Show all")
                            .id(allSeedShown)
                            .transition(.opacity)
                    }
                    .textLinkButton()
                    .animation(.timingCurve(0.23, 1, 0.32, 1, duration: 0.16), value: allSeedShown)
                    .accessibilityIdentifier("onboarding-seed-toggle-all")
                }
                .padding(.top, 6)

                rise(index: 2) {
                    OnboardingStepHeader(
                        title: "Your seed phrase",
                        subhead: seenSeedIndices.count == 12
                            ? "All 12 seen. Keep them somewhere safe and offline."
                            : "Tap each word and write it down, in order."
                    )
                }
                .padding(.top, 16)
                .animation(.timingCurve(0.23, 1, 0.32, 1, duration: 0.16), value: seenSeedIndices.count == 12)
            }
            .padding(.bottom, 16)
        }
        .scrollBounceBehavior(.basedOnSize)
        .sensitiveScreenPrivacy()
        .onChange(of: scenePhase) { _, phase in
            if phase != .active, !AppLockManager.shared.isAuthenticating {
                openSeedTile = nil
                allSeedShown = false
            }
        }
        .onAppear {
            mnemonicWords = walletManager.getMnemonicWords()
            openSeedTile = nil
            allSeedShown = false
            seenSeedIndices = []
        }
    }

    private func setAllSeedShown(_ shown: Bool) {
        if reduceMotion {
            allSeedShown = shown
        } else {
            withAnimation(.timingCurve(0.23, 1, 0.32, 1, duration: shown ? 0.20 : 0.18)) {
                allSeedShown = shown
            }
        }
    }

    private func copyMnemonic() {
        guard !mnemonicWords.isEmpty else { return }
        SeedPhrase.copyToClipboard(mnemonicWords.joined(separator: " "))
        HapticFeedback.notification(.success)
        ConfirmationToast.show("Copied seed phrase")
    }

    // MARK: - 3. Seal Wallet Stage (Hold-to-Seal Padlock)

    private var sealWalletStage: some View {
        VStack(spacing: 0) {
            topBar(
                back: {
                    sealHold.stop()
                    retreat(to: .showMnemonic)
                },
                visible: !sealHold.isSealed && !isCompleting
            )

            Spacer(minLength: 0)

            rise(index: 0) {
                SealCellGrid(
                    mode: .sealPadlock,
                    interactive: !isCompleting,
                    holdController: sealHold
                )
                .opacity(isCompleting ? 0 : 1)
                .onGeometryChange(for: CGRect.self) { proxy in
                    proxy.frame(in: .global)
                } action: { frame in
                    if frame.width > 0 { stageGridFrame = frame }
                }
            }

            rise(index: 1) {
                OnboardingStepHeader(
                    title: sealHold.isSealed ? "Your wallet is ready" : "Seal your wallet",
                    subhead: sealHold.isSealed
                        ? "Your 12 words restore it on any phone."
                        : "When your 12 words are written down, hold the padlock."
                )
                .id(sealHold.isSealed)
                .transition(.opacity)
            }
            .padding(.top, 18)
            .opacity(isCompleting ? 0 : 1)
            .animation(.timingCurve(0.23, 1, 0.32, 1, duration: 0.18), value: sealHold.isSealed)

            Spacer(minLength: 0)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .animation(.timingCurve(0.23, 1, 0.32, 1, duration: 0.16), value: isCompleting)
        .onDisappear {
            sealHold.stop()
        }
    }

    // MARK: - 4. Restore Method Stage

    private var restoreMethodStage: some View {
        VStack(spacing: 0) {
            topBar { retreat(to: .welcome) }

            Spacer(minLength: 0)

            rise(index: 0) {
                SealCellGrid(mode: .openPadlock(animatedEntrance: true))
            }

            rise(index: 1) {
                OnboardingStepHeader(
                    title: "Restore wallet",
                    subhead: "From your iCloud backup, or your 12 words."
                )
            }
            .padding(.top, 18)

            Spacer(minLength: 0)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    // MARK: - 5. iCloud Restore Stage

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

    private var iCloudGridMode: SealGridMode {
        switch iCloudPreviewState {
        case .detecting: .flicker(count: SealCellPattern.vaultCount)
        case .found: .closedPadlock(pulse: true)
        case .notFound: .openPadlock(animatedEntrance: false)
        }
    }

    private var iCloudTitle: String {
        switch iCloudPreviewState {
        case .detecting: "Checking iCloud…"
        case .found: "Wallet found in iCloud"
        case .notFound: "No backup in iCloud"
        }
    }

    private var iCloudSubhead: String {
        switch iCloudPreviewState {
        case .detecting:
            "Looking in iCloud Keychain."
        case .found(let backup):
            if let timestamp = backup.timestamp {
                "Backed up \(timestamp.formatted(date: .abbreviated, time: .shortened)). Your seed phrase is in iCloud Keychain."
            } else {
                "Your seed phrase is in iCloud Keychain."
            }
        case .notFound:
            "Make sure you're signed in to the same Apple ID with iCloud Keychain enabled. Otherwise, restore with your seed phrase."
        }
    }

    private var iCloudStage: some View {
        VStack(spacing: 0) {
            topBar { retreat(to: .restoreMethod) }

            Spacer(minLength: 0)

            rise(index: 0) {
                SealCellGrid(mode: iCloudGridMode)
            }

            rise(index: 1) {
                OnboardingStepHeader(title: iCloudTitle, subhead: iCloudSubhead)
            }
            .padding(.top, 18)
            .animation(.timingCurve(0.23, 1, 0.32, 1, duration: 0.18), value: iCloudTitle)

            Spacer(minLength: 0)

            if let error = errorMessage {
                ErrorBannerView(message: error, severity: .error)
                    .padding(.horizontal)
                    .padding(.bottom, 8)
                    .transition(reduceMotion ? .opacity : .opacity.combined(with: .move(edge: .top)))
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .animation(FeltMotion.settle, value: errorMessage)
        .task {
            let info = await WalletManager.detectICloudBackupOffMain()
            withAnimation(reduceMotion ? nil : FeltMotion.settle) {
                detectedICloudBackup = info
                isDetectingICloudBackup = false
            }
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

    // MARK: - 6. Restore Seed Input Stage (12 Live Tiles + Persistent Keyboard Bar)

    private var restoreInputStage: some View {
        ScrollView {
            VStack(spacing: 0) {
                topBar {
                    seedFieldFocused = false
                    retreat(to: .restoreMethod)
                }

                rise(index: 0) {
                    SealRestoreTilesGrid(
                        words: restore.seedEntry.words,
                        activeIndex: restore.seedEntry.index,
                        isComplete: restore.seedEntry.isComplete && !restore.seedEntry.isReviewing,
                        isBatchFill: restoreBatchFill,
                        onSelectSlot: { slot in
                            HapticFeedback.selection()
                            restore.seedEntry.jump(to: slot)
                            seedFieldFocused = true
                        }
                    )
                    .padding(.horizontal, OnboardingMetrics.gutter)
                }
                .padding(.top, 12)

                rise(index: 1) {
                    OnboardingStepHeader(
                        title: "Enter your 12 words",
                        subhead: "One at a time, or paste them."
                    )
                }
                .padding(.top, 16)

                rise(index: 2) {
                    SealSeedEntryBar(
                        entry: $restore.seedEntry,
                        isFocused: $seedFieldFocused,
                        notice: restore.seedNotice,
                        onOutcome: handleSeedOutcome,
                        onPaste: pasteMnemonicFromClipboard
                    )
                    .padding(.horizontal, OnboardingMetrics.gutter)
                }
                .padding(.top, 16)

                if let error = errorMessage {
                    ErrorBannerView(message: error, severity: .error)
                        .padding(.horizontal)
                        .padding(.top, 12)
                        .transition(reduceMotion ? .opacity : .opacity.combined(with: .move(edge: .top)))
                }
            }
            .padding(.bottom, ScrollFadeMetrics.band)
        }
        .scrollDismissesKeyboard(.never)
        .scrollBounceBehavior(.basedOnSize)
        .scrollEdgeFade(bottom: 0)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .animation(FeltMotion.settle, value: errorMessage)
        .sensitiveScreenPrivacy()
        .onAppear {
            previousRestoreCount = restore.seedEntry.enteredCount
            restoreBatchFill = false
            seedFieldFocused = true
        }
        .onDisappear { seedFieldFocused = false }
        .onChange(of: restore.seedEntry.enteredCount) { oldCount, newCount in
            restoreBatchFill = (newCount - oldCount) > 1
            previousRestoreCount = newCount
        }
        .onChange(of: restore.seedEntry.isReviewing) { _, reviewing in
            if !reviewing { restore.seedNotice = nil }
        }
    }

    private func handleSeedOutcome(_ outcome: SeedCommitOutcome) {
        if case .tooManyWords(let count) = outcome {
            restore.seedNotice = SeedEntryNotice(
                message: SeedEntryCopy.pasteTooManyWords(count),
                severity: .caution
            )
            return
        }
        if outcome != .ignored { restore.seedNotice = nil }
        guard outcome == .completed else { return }
        runSeedChecksum()
    }

    private func runSeedChecksum() {
        if restore.reviewChecksum(validate: walletManager.validateMnemonic) {
            seedFieldFocused = false
        }
    }

    private func pasteMnemonicFromClipboard() {
        guard let content = UIPasteboard.general.string else {
            restore.seedNotice = SeedEntryNotice(message: SeedEntryCopy.pasteUnusable, severity: .caution)
            return
        }
        restoreBatchFill = true
        seedFieldFocused = restore.pasteSeed(content, validate: walletManager.validateMnemonic)
    }

    // MARK: - 7. Restore Scan Stage

    private var restoreScanStage: some View {
        VStack(spacing: 0) {
            topBar(
                back: { retreat(to: scanOrigin) },
                visible: scanDidFail
            )

            Spacer(minLength: 0)

            rise(index: 0) {
                SealCellGrid(
                    mode: scanGridMode,
                    interactive: !isCompleting
                )
                .opacity(isCompleting ? 0 : 1)
                .onGeometryChange(for: CGRect.self) { proxy in
                    proxy.frame(in: .global)
                } action: { frame in
                    if frame.width > 0 { stageGridFrame = frame }
                }
            }

            rise(index: 1) {
                OnboardingStepHeader(title: scanTitle, subhead: scanSubhead)
            }
            .padding(.top, 18)
            .opacity(isCompleting ? 0 : 1)
            .animation(.timingCurve(0.23, 1, 0.32, 1, duration: 0.18), value: scanPhase)

            Group {
                switch scanPhase {
                case .scanning:
                    Color.clear.frame(height: 48)
                case .failed(let message):
                    InlineNotice(message: message, severity: .error)
                        .padding(.horizontal, OnboardingMetrics.gutter)
                        .transition(.opacity)
                        .accessibilityIdentifier("onboarding-scan-error")
                case .success:
                    AmountLockup(
                        parts: AmountFormatter.satsParts(
                            restoredBalance,
                            useBitcoinSymbol: SettingsManager.shared.useBitcoinSymbol
                        ),
                        value: Double(restoredBalance),
                        accessibilityPrefix: "Balance"
                    )
                    .padding(.horizontal, OnboardingMetrics.gutter)
                    .transition(reduceMotion ? .opacity : .offset(y: 6).combined(with: .opacity))
                }
            }
            .padding(.top, 12)
            .opacity(isCompleting ? 0 : 1)

            Spacer(minLength: 0)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .animation(reduceMotion ? .easeOut(duration: 0.2) : FeltMotion.reflow, value: scanPhase)
        .animation(.timingCurve(0.23, 1, 0.32, 1, duration: 0.16), value: isCompleting)
    }

    private var scanGridMode: SealGridMode {
        switch scanPhase {
        case .scanning: .flicker(count: SealCellPattern.vaultCount)
        case .failed: .openPadlock(animatedEntrance: false)
        case .success: .foundCheck(animated: true)
        }
    }

    private var scanDidFail: Bool {
        if case .failed = scanPhase { return true }
        return false
    }

    private var scanTitle: String {
        switch scanPhase {
        case .scanning: "Looking for your bitcoin"
        case .failed: "Couldn't reach the server"
        case .success: "Wallet restored"
        }
    }

    private var restoredBalance: UInt64 {
        walletManager.balance + restoredVaultBalance
    }

    private var scanSubhead: String? {
        switch scanPhase {
        case .scanning: "This can take a minute."
        case .failed: nil
        case .success:
            restoredBalance > 0
                ? "Your bitcoin is back."
                : "No bitcoin found for this seed phrase."
        }
    }

    private func beginScan(from origin: OnboardingStep) {
        scanOrigin = origin
        scanPhase = .scanning
        restoredVaultBalance = 0
        isCompleting = false
        advance(to: .restoreScan)
        startScan()
    }

    private func startScan() {
        scanTask?.cancel()
        restoredVaultBalance = 0
        withAnimation(FeltMotion.stepSwap) { scanPhase = .scanning }
        scanTask = Task { @MainActor in
            do {
                try await walletManager.scanForFunds()
                guard !Task.isCancelled else { return }
                let vaultSats = await VaultManager.shared.refreshForRestore()
                guard !Task.isCancelled else { return }
                restoredVaultBalance = vaultSats
                withAnimation(FeltMotion.stepSwap) { scanPhase = .success }
                HapticFeedback.notification(.success)
            } catch {
                guard !Task.isCancelled else { return }
                withAnimation(FeltMotion.stepSwap) {
                    scanPhase = .failed(error.userFacingWalletMessage)
                }
            }
        }
    }

    // MARK: - Actions

    private func createWallet() {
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
        let cleanedMnemonic = restore.seedEntry.phrase

        guard walletManager.validateMnemonic(cleanedMnemonic) else {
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

    private func openWallet(restored: Bool) {
        guard !isCompleting else { return }
        HapticFeedback.selection()

        if reduceMotion {
            handoff.begin(reduceMotion: true) {
                walletManager.completeOnboarding()
            }
            return
        }

        isCompleting = true
        handoff.begin(
            reduceMotion: false,
            grid: restored ? .foundCheck : .closedPadlock,
            sourceFrame: stageGridFrame
        ) {
            walletManager.completeOnboarding()
        }
    }
}

#Preview {
    OnboardingView()
        .environmentObject(WalletManager())
        .environmentObject(OnboardingHandoffCoordinator())
}
