import SwiftUI
import LocalAuthentication

struct SettingsView: View {
    @EnvironmentObject var walletManager: WalletManager
    @ObservedObject var settings = SettingsManager.shared
    @Environment(\.dynamicTypeSize) private var typeSize

    @State private var showBackup = false
    @State private var showDeleteConfirm = false
    @State private var showCurrencySheet = false
    @State private var walletActionError: String?

    var body: some View {
        ScrollView {
            LazyVStack(spacing: 0) {
                sectionGroup(title: "Display") {
                    themeRow
                    currencyRow
                    toggleRow(
                        "Use ₿ symbol",
                        icon: "bitcoinsign",
                        isOn: $settings.useBitcoinSymbol
                    )
                }

                sectionGroup(title: "Backup & Security") {
                    navRow("Backup & Restore", icon: "key", identifier: "settings-backup") {
                        backupDetailView
                    }
                    navRow("App Lock", icon: "lock.shield", identifier: "settings-app-lock") {
                        securityDetailView
                    }
                }

                sectionGroup(title: "Network") {
                    navValueRow(
                        "Server",
                        icon: "server.rack",
                        value: walletManager.isUsingDefaultServer ? "Default" : "Custom",
                        identifier: "settings-server"
                    ) {
                        ServerSettingsView()
                            .environmentObject(walletManager)
                    }
                    networkRow
                }

                sectionGroup(title: "Danger") {
                    Button(role: .destructive) {
                        HapticFeedback.selection()
                        showDeleteConfirm = true
                    } label: {
                        settingsRow("Delete Wallet", icon: "trash", isDestructive: true)
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("settings-delete-wallet")
                }

                Text(versionFooter)
                    .font(.caption2)
                    .foregroundStyle(.tertiary)
                    .frame(maxWidth: .infinity)
                    .padding(.top, 24)
                    .padding(.bottom, 32)
            }
            .padding(.horizontal)
            .frame(maxWidth: 720)
            .frame(maxWidth: .infinity)
        }
        .navigationTitle("Settings")
        .bareBackButton()
        .accessibilityIdentifier("settings-screen")
        .backdropSheet(isPresented: $showCurrencySheet) {
            CurrencyPickerSheet()
                .presentationDetents([.medium, .large])
                .presentationDragIndicator(.visible)
        }
        .backdropSheet(isPresented: $showDeleteConfirm) {
            ActionConfirmationSheet(
                title: "Delete wallet?",
                message: "This deletes the wallet from this device. Make sure you have backed up your seed phrase before continuing. This cannot be undone." + ShrincsVaultController.openMoveWarning,
                actionLabel: "Delete",
                destructive: true,
                action: deleteWallet
            )
        }
        .errorBanner($walletActionError)
        // Softens this page while any sheet reported from its subtree is up —
        // the same canvas blur Home and History wear behind their sheets.
        .bottomSheetBackdropHost()
    }

    // MARK: - Section + Row Helpers

    /// The app's name and version, from bundle metadata so a version bump
    /// never leaves Settings showing a stale literal.
    private var versionFooter: String {
        if let version = AppVersion.displayString() {
            return "felt \(version)"
        }
        return "felt"
    }

    @ViewBuilder
    private func sectionGroup<Content: View>(
        title: String,
        @ViewBuilder content: () -> Content
    ) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(title)
                .cashuText(.overline)
                .foregroundStyle(.secondary)
                .padding(.horizontal, 4)
                .padding(.top, 16)
                .padding(.bottom, 8)

            VStack(spacing: 0) {
                content()
            }
            .padding(.horizontal, 4)
        }
    }

    private func navRow<Destination: View>(
        _ title: String,
        icon: String,
        identifier: String,
        @ViewBuilder destination: () -> Destination
    ) -> some View {
        NavigationLink {
            destination()
        } label: {
            settingsRow(title, icon: icon, showChevron: true)
        }
        .buttonStyle(.plain)
        .simultaneousGesture(TapGesture().onEnded { HapticFeedback.selection() })
        .accessibilityIdentifier(identifier)
    }

    /// A `navRow` variant with a trailing value, matching the iOS Settings
    /// idiom for a choice that lives behind a push.
    private func navValueRow<Destination: View>(
        _ title: String,
        icon: String,
        value: String,
        identifier: String,
        @ViewBuilder destination: () -> Destination
    ) -> some View {
        NavigationLink {
            destination()
        } label: {
            valueRow(title, icon: icon, value: value)
        }
        .buttonStyle(.plain)
        .simultaneousGesture(TapGesture().onEnded { HapticFeedback.selection() })
        .accessibilityIdentifier(identifier)
    }

    private func settingsRow(
        _ title: String,
        icon: String,
        showChevron: Bool = false,
        isDestructive: Bool = false
    ) -> some View {
        HStack(spacing: 14) {
            SettingsRowIcon(systemName: icon, tint: isDestructive ? .red : .secondary)

            Text(title)
                .font(.body)
                .foregroundStyle(isDestructive ? .red : .primary)

            Spacer(minLength: 8)

            if showChevron {
                Image(systemName: "chevron.right")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.tertiary)
            }
        }
        .padding(.horizontal, 4)
        .padding(.vertical, 14)
        .contentShape(Rectangle())
    }

    /// Theme row in the Display group: opens the Theme page, where the theme
    /// (Blocks or Tulip) and the appearance are chosen.
    private var themeRow: some View {
        navValueRow("Theme", icon: "paintpalette", value: settings.theme.title, identifier: "settings-theme") {
            ThemeSettingsView()
        }
    }

    /// Currency row in the Display group — shows the active fiat code (or "Off"
    /// when fiat display is disabled) and opens the bottom-sheet selector.
    private var currencyRow: some View {
        Button {
            HapticFeedback.selection()
            showCurrencySheet = true
        } label: {
            valueRow(
                "Currency",
                icon: "coloncurrencysign",
                value: settings.showFiatBalance ? settings.bitcoinPriceCurrency : "Off"
            )
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("settings-currency")
    }

    /// The chain the wallet runs on. The row is in every build; the networks
    /// it offers are `BitcoinNetwork.available`.
    private var networkRow: some View {
        Menu {
            Picker("Network", selection: Binding(
                get: { walletManager.network },
                set: { network in Task { await walletManager.setNetwork(network) } }
            )) {
                ForEach(BitcoinNetwork.available) { network in
                    Text(network.displayName).tag(network)
                }
            }
        } label: {
            valueRow("Network", icon: "point.3.connected.trianglepath.dotted", value: walletManager.network.displayName, opensMenu: true)
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("settings-network")
    }

    /// A row with a trailing value + chevron (a tap target that opens a sheet,
    /// a menu or a page). A row that opens a menu in place says so with the
    /// up-and-down chevron, as a system pop-up button does; the plain chevron
    /// promises a page.
    private func valueRow(_ title: String, icon: String, value: String, opensMenu: Bool = false) -> some View {
        HStack(spacing: 14) {
            SettingsRowIcon(systemName: icon)

            if typeSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .font(.body)
                        .foregroundStyle(.primary)
                    Text(value)
                        .font(.body)
                        .foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            } else {
                Text(title)
                    .font(.body)
                    .foregroundStyle(.primary)

                Spacer(minLength: 8)

                Text(value)
                    .font(.body)
                    .foregroundStyle(.secondary)
            }

            Image(systemName: opensMenu ? "chevron.up.chevron.down" : "chevron.right")
                .font(.caption.weight(.semibold))
                .foregroundStyle(.tertiary)
        }
        .padding(.horizontal, 4)
        .padding(.vertical, 14)
        .contentShape(Rectangle())
    }

    /// A row carrying a trailing toggle, matching the tile + 14pt rhythm.
    private func toggleRow(
        _ title: String,
        icon: String,
        isOn: Binding<Bool>
    ) -> some View {
        HStack(spacing: 14) {
            SettingsRowIcon(systemName: icon)

            Text(title)
                .font(.body)
                .foregroundStyle(.primary)

            Spacer(minLength: 8)

            Toggle(title, isOn: isOn)
                .labelsHidden()
                // A switch is taller than a line of body text. Give the
                // difference back so this row keeps the rhythm of the rows
                // around it; the switch is still the size a finger expects.
                .padding(.vertical, -5)
        }
        .padding(.horizontal, 4)
        .padding(.vertical, 14)
    }

    // MARK: - Detail Views

    private var backupDetailView: some View {
        ScrollView {
            BackupSettingsSection(showBackup: $showBackup)
                .padding(.horizontal)
                .padding(.bottom, 32)
        }
        .navigationTitle("Backup & Restore")
        .bareBackButton()
        .toolbarBackground(.hidden, for: .navigationBar)
        // Presented here, not on the root page: this pushed page is what is
        // visible behind the sheet, so it owns the presentation and the blur.
        .backdropSheet(isPresented: $showBackup) {
            BackupView()
                .environmentObject(walletManager)
        }
        .bottomSheetBackdropHost()
    }

    private var securityDetailView: some View {
        ScrollView {
            SecuritySettingsSection()
                .padding(.horizontal)
                .padding(.bottom, 32)
        }
        .navigationTitle("App Lock")
        .bareBackButton()
        .toolbarBackground(.hidden, for: .navigationBar)
    }

    private func deleteWallet() {
        Task { @MainActor in
            do {
                try await walletManager.deleteWallet()
            } catch {
                walletActionError = error.userFacingWalletMessage
            }
        }
    }
}

// MARK: - Security Settings Section

struct SecuritySettingsSection: View {
    @ObservedObject var settings = SettingsManager.shared

    @State private var biometryNoun = "Face ID"
    @State private var biometryAvailable = true
    @State private var authError: String?

    var body: some View {
        LazyVStack(spacing: 0) {
            SettingsSectionGroup(nil) {
                Toggle(isOn: appLockBinding) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Require \(biometryNoun)")
                        Text("Ask for \(biometryNoun) when opening the wallet.")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
                .padding(.horizontal, 4)
                .padding(.vertical, 14)
            }

            SettingsSectionFooter {
                VStack(alignment: .leading, spacing: 8) {
                    if let authError {
                        InlineNotice(message: authError, severity: .error)
                    }
                    if !biometryAvailable {
                        Text("Set a device passcode in iOS Settings to use App Lock.")
                    }
                    Text("Your seed phrase always requires authentication to reveal, even when App Lock is off.")
                }
            }
        }
        .task { refreshBiometry() }
    }

    /// Enabling first confirms with a live auth and reverts to off on failure —
    /// you can't switch on a lock you can't satisfy.
    private var appLockBinding: Binding<Bool> {
        Binding(
            get: { settings.appLockEnabled },
            set: { newValue in
                authError = nil
                guard newValue else {
                    settings.appLockEnabled = false
                    return
                }
                Task {
                    let ok = await AppLockManager.shared.authenticateForAppLockEnablement()
                    settings.appLockEnabled = ok
                    if !ok {
                        authError = "Authentication failed. App Lock was not enabled. Try turning it on again."
                    }
                }
            }
        )
    }

    private func refreshBiometry() {
        let context = LAContext()
        let available = context.canEvaluatePolicy(.deviceOwnerAuthentication, error: nil)
        biometryAvailable = available
        switch context.biometryType {
        case .faceID: biometryNoun = "Face ID"
        case .touchID: biometryNoun = "Touch ID"
        default: biometryNoun = available ? "your passcode" : "Face ID"
        }
    }
}

// MARK: - Server Settings

/// The Esplora server felt asks about the wallet's addresses. A custom URL is
/// checked before it is saved, and "Use default" restores the network's own.
struct ServerSettingsView: View {
    static let unreachableMessage = "Couldn't connect to this server"

    @EnvironmentObject var walletManager: WalletManager
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @State private var urlInput = ""
    @State private var isChecking = false
    @State private var errorMessage: String?
    @State private var didSave = false
    @FocusState private var fieldFocused: Bool

    private var trimmedInput: String {
        WalletEngine.normalizedServerURL(urlInput)
    }

    private var canSave: Bool {
        !isChecking && !trimmedInput.isEmpty && trimmedInput != walletManager.serverURL
    }

    private var hasServerPresets: Bool {
        walletManager.network.publicServers.count > 1
    }

    var body: some View {
        ScrollView {
            LazyVStack(spacing: 0) {
                SettingsSectionGroup(nil) {
                    HStack(spacing: 10) {
                        TextField(walletManager.network.defaultServerURL, text: $urlInput)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .keyboardType(.URL)
                            .textContentType(.URL)
                            .submitLabel(.done)
                            .focused($fieldFocused)
                            .onSubmit(save)
                            .accessibilityLabel("Server address")
                            .accessibilityIdentifier("server-url-field")

                        // The check's answer has its place kept beside the
                        // field, so it never narrows the field or pushes the
                        // servers menu as it comes and goes.
                        ZStack {
                            if isChecking {
                                ProgressView()
                                    .controlSize(.small)
                                    .accessibilityLabel("Checking the server")
                            } else if didSave {
                                Image(systemName: "checkmark")
                                    .font(.body.weight(.semibold))
                                    .foregroundStyle(.green)
                                    .transition(.opacity)
                                    .accessibilityLabel("Saved")
                            }
                        }
                        .frame(width: hasServerPresets ? 24 : 44, height: 44)

                        // The public servers, by name: choosing one fills the
                        // field and saves it through the same check.
                        if hasServerPresets {
                            Menu {
                                ForEach(walletManager.network.publicServers) { server in
                                    Button {
                                        choose(server)
                                    } label: {
                                        if WalletEngine.normalizedServerURL(walletManager.serverURL) == server.url {
                                            Label(server.name, systemImage: "checkmark")
                                        } else {
                                            Text(server.name)
                                        }
                                    }
                                }
                            } label: {
                                Image(systemName: "chevron.up.chevron.down")
                                    .font(.footnote.weight(.semibold))
                                    .foregroundStyle(.secondary)
                                    .frame(width: 44, height: 44)
                                    .contentShape(Rectangle())
                            }
                            .disabled(isChecking)
                            .accessibilityLabel("Public servers")
                            .accessibilityIdentifier("server-presets")
                        }
                    }
                    .padding(.leading, 14)
                    .padding(.vertical, 4)
                    .frame(minHeight: 52)
                    .quietSurface(in: RoundedRectangle(cornerRadius: 14))
                }

                // The line the check's answer is said on is always there, so
                // an answer landing seconds after Save never moves Save.
                ZStack(alignment: .topLeading) {
                    InlineNotice(message: Self.unreachableMessage, severity: .error)
                        .hidden()
                        .accessibilityHidden(true)
                    if let errorMessage {
                        InlineNotice(message: errorMessage, severity: .error)
                            .transition(.opacity)
                            .accessibilityIdentifier("server-error")
                    }
                }
                .padding(.horizontal, 6)
                .padding(.top, 8)

                SettingsSectionFooter {
                    Text("felt asks this server about your addresses. Use your own server for more privacy.")
                }

                VStack(spacing: 12) {
                    Button(action: save) {
                        LoadingButtonLabel(title: "Save", isLoading: isChecking)
                    }
                    .capsuleButton()
                    .disabled(!canSave)
                    .accessibilityLabel("Save")
                    .accessibilityValue(isChecking ? "In progress" : "")
                    .accessibilityIdentifier("server-save")

                    Button("Use default", action: useDefault)
                        .flatSheetSecondaryButton()
                        .disabled(isChecking || walletManager.isUsingDefaultServer)
                        .accessibilityIdentifier("server-use-default")
                }
                .padding(.top, 16)
            }
            .padding(.horizontal)
            .padding(.bottom, 32)
            .frame(maxWidth: 720)
            .frame(maxWidth: .infinity)
        }
        .scrollDismissesKeyboard(.interactively)
        .navigationTitle("Server")
        .bareBackButton()
        .toolbarBackground(.hidden, for: .navigationBar)
        .accessibilityIdentifier("server-screen")
        .animation(reduceMotion ? nil : FeltMotion.flip, value: errorMessage)
        .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade, value: didSave)
        .onAppear { urlInput = walletManager.serverURL }
        .onChange(of: walletManager.serverURL) { _, url in urlInput = url }
        .onChange(of: urlInput) { _, _ in
            errorMessage = nil
            didSave = false
        }
    }

    private func save() {
        guard canSave else { return }
        HapticFeedback.selection()
        fieldFocused = false
        isChecking = true
        errorMessage = nil
        let candidate = trimmedInput
        Task { @MainActor in
            let connected = await walletManager.setServer(url: candidate)
            isChecking = false
            if connected {
                HapticFeedback.notification(.success)
                didSave = true
            } else {
                HapticFeedback.notification(.error)
                errorMessage = Self.unreachableMessage
            }
        }
    }

    private func choose(_ server: PublicServer) {
        urlInput = server.url
        save()
    }

    private func useDefault() {
        HapticFeedback.selection()
        fieldFocused = false
        Task { @MainActor in
            await walletManager.useDefaultServer()
            didSave = true
        }
    }
}

// MARK: - Restore Wallet View

/// Restore from Settings: enter 12 words, then "Looking for your bitcoin"
/// while the wallet scans. A different seed replaces the wallet on this
/// device, so that is confirmed first.
struct RestoreWalletView: View {
    @Environment(\.dismiss) private var dismiss
    @EnvironmentObject var walletManager: WalletManager

    @State private var restore = RestoreFlowState()
    @State private var step: RestoreStep = .seed
    @State private var seedFieldFocused = false
    @State private var isRestoringSeed = false
    @State private var seedError: String?
    @State private var showReplaceConfirm = false
    @State private var scanTask: Task<Void, Never>?
    @State private var restoredVaultBalance: UInt64 = 0

    private var restoredBalance: UInt64 {
        walletManager.balance + restoredVaultBalance
    }

    private enum RestoreStep: Equatable {
        case seed
        case scanning
        case failed(String)
        case done
    }

    var body: some View {
        ZStack {
            // Quiet cross-fade between restore steps, no lateral slide: an
            // in-place flow swap cross-fades; only cross-screen pushes slide.
            switch step {
            case .seed:
                seedStep
                    .transition(.opacity)
            case .scanning, .failed, .done:
                scanStep
                    .transition(.opacity)
            }
        }
        .animation(FeltMotion.stepSwap, value: step == .seed)
        .navigationTitle("Restore")
        .navigationBarTitleDisplayMode(.inline)
        // The bare back chevron, with the edge swipe, while going back is
        // allowed. Forward only once the seed is being checked or the wallet
        // has been replaced: then there is no back button and no swipe.
        .bareBackButton(step == .seed && !isRestoringSeed)
        .toolbarBackground(.hidden, for: .navigationBar)
        .toolbar(.hidden, for: .tabBar)
        .backdropSheet(isPresented: $showReplaceConfirm) {
            ActionConfirmationSheet(
                title: "Replace this wallet?",
                message: "Restoring puts another wallet in this one's place. Make sure you have backed up this wallet's seed phrase before continuing. This cannot be undone." + ShrincsVaultController.openMoveWarning,
                actionLabel: "Replace",
                destructive: true,
                action: installAndScan
            )
        }
        .bottomSheetBackdropHost()
        .onDisappear { scanTask?.cancel() }
    }

    private var seedStep: some View {
        let canContinue = restore.seedEntry.isComplete && !restore.seedEntry.isReviewing && !isRestoringSeed

        // The same word-by-word field the onboarding step uses. This screen and
        // that one ask for the identical thing, so they ask for it the same way.
        return VStack(spacing: 16) {
            VStack(spacing: 6) {
                Text("Restore Wallet")
                    .font(.title.weight(.semibold))

                Text(SeedEntryCopy.subhead)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
            }
            .padding(.top, 12)

            ScrollView {
                SeedWordEntryField(
                    entry: $restore.seedEntry,
                    isFocused: $seedFieldFocused,
                    notice: restore.seedNotice,
                    onOutcome: handleSeedOutcome,
                    onPaste: pasteMnemonicFromClipboard
                )
                .padding(.top, 24)
                .padding(.bottom, ScrollFadeMetrics.band)
            }
            .scrollDismissesKeyboard(.never)
            .scrollBounceBehavior(.basedOnSize)
            .scrollEdgeFade(bottom: 0)
            .frame(maxHeight: .infinity)

            if let seedError {
                ErrorBannerView(message: seedError, severity: .error)
                    .padding(.horizontal)
            }

            Button(action: proceedFromSeed) {
                LoadingButtonLabel(title: "Next", isLoading: isRestoringSeed)
            }
            .capsuleButton()
            .disabled(!canContinue)
            .accessibilityLabel("Next")
            .accessibilityValue(isRestoringSeed ? "In progress" : "")
            .accessibilityIdentifier("settings-restore-next")
            .padding(.horizontal)
            .padding(.bottom, 32)
        }
        .padding(.top)
        .onAppear { seedFieldFocused = true }
        .onDisappear { seedFieldFocused = false }
        .onChange(of: restore.seedEntry.isReviewing) { _, reviewing in
            if !reviewing { restore.seedNotice = nil }
        }
    }

    /// "Looking for your bitcoin", then what was found.
    private var scanStep: some View {
        WalletScanStep(
            phase: scanPhase,
            doneTitle: "Wallet restored",
            doneSubhead: restoredBalance > 0 ? "Your wallet is ready." : "No bitcoin found for this seed phrase.",
            identifierPrefix: "settings-restore",
            retry: startScan,
            done: { dismiss() }
        )
    }

    private var scanPhase: WalletScanStep.Phase {
        switch step {
        case .seed, .scanning: .scanning
        case .failed(let message): .failed(message)
        case .done: .done(balance: restoredBalance)
        }
    }

    /// Twin of `OnboardingView.handleSeedOutcome`.
    private func handleSeedOutcome(_ outcome: SeedCommitOutcome) {
        if outcome != .ignored { restore.seedNotice = nil }
        guard outcome == .completed else { return }
        runSeedChecksum()
    }

    /// A checksum failure names no single word, so it hands back all twelve.
    private func runSeedChecksum() {
        if restore.reviewChecksum(validate: walletManager.validateMnemonic) { seedFieldFocused = false }
    }

    private func pasteMnemonicFromClipboard() {
        guard let content = UIPasteboard.general.string else {
            restore.seedNotice = SeedEntryNotice(message: SeedEntryCopy.pasteUnusable, severity: .caution)
            return
        }
        seedError = nil
        seedFieldFocused = restore.pasteSeed(content, validate: walletManager.validateMnemonic)
    }

    private func proceedFromSeed() {
        // Already normalised: every word was committed from the wordlist.
        let phrase = restore.seedEntry.phrase
        guard walletManager.validateMnemonic(phrase) else {
            runSeedChecksum()
            return
        }
        seedFieldFocused = false
        // The same seed is only a fresh look for its bitcoin; a different one
        // takes this wallet's place.
        if walletManager.isCurrentSeed(phrase) {
            installAndScan()
        } else {
            showReplaceConfirm = true
        }
    }

    private func installAndScan() {
        let phrase = restore.seedEntry.phrase
        isRestoringSeed = true
        seedError = nil
        Task { @MainActor in
            defer { isRestoringSeed = false }
            do {
                try await walletManager.restoreWallet(mnemonic: phrase, keepingOnboardingCompleted: true)
                step = .scanning
                startScan()
            } catch {
                seedError = "Couldn't open the wallet. \(error.userFacingWalletMessage)"
            }
        }
    }

    private func startScan() {
        scanTask?.cancel()
        restoredVaultBalance = 0
        step = .scanning
        scanTask = Task { @MainActor in
            do {
                try await walletManager.scanForFunds()
                guard !Task.isCancelled else { return }
                let vaultSats = await VaultManager.shared.refreshForRestore()
                guard !Task.isCancelled else { return }
                restoredVaultBalance = vaultSats
                // The wallet is whole again; resume its regular sync.
                walletManager.startSyncing()
                HapticFeedback.notification(.success)
                step = .done
            } catch {
                guard !Task.isCancelled else { return }
                step = .failed(error.userFacingWalletMessage)
            }
        }
    }
}

// MARK: - Wallet Scan Step

/// "Looking for your bitcoin", then what was found. A failure to reach the
/// server offers Try Again. A restore and "Rescan wallet" both end here: it
/// is the same search, so it is the same screen.
struct WalletScanStep: View {
    enum Phase: Equatable {
        case scanning
        case failed(String)
        case done(balance: UInt64)
    }

    let phase: Phase
    /// The title, and the line under it, once the search is over.
    let doneTitle: String
    let doneSubhead: String
    /// Leads the buttons' identifiers, so each flow's tests find their own.
    let identifierPrefix: String
    let retry: () -> Void
    let done: () -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @ObservedObject private var settings = SettingsManager.shared

    private var isDone: Bool {
        if case .done = phase { true } else { false }
    }

    var body: some View {
        VStack(spacing: 0) {
            VStack(spacing: 6) {
                Text(isDone ? doneTitle : "Looking for your bitcoin")
                    .font(.title2.weight(.semibold))
                    .multilineTextAlignment(.center)
                    .contentTransition(.opacity)

                Text(subhead)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                    .padding(.horizontal)
                    .contentTransition(.opacity)
            }
            .frame(maxWidth: .infinity)
            .padding(.top, 24)

            Spacer()

            switch phase {
            case .scanning:
                ProgressView()
                    .scaleEffect(1.5)
                    .transition(.opacity)
            case .failed(let message):
                InlineNotice(message: message, severity: .error)
                    .padding(.horizontal)
                    .transition(.opacity)
            case .done(let balance):
                VStack(spacing: 16) {
                    AmountLockup(
                        parts: AmountFormatter.satsParts(
                            balance, useBitcoinSymbol: settings.useBitcoinSymbol
                        ),
                        value: Double(balance),
                        accessibilityPrefix: "Balance"
                    )
                    Image(systemName: "checkmark.circle.fill")
                        .font(.statusGlyph)
                        .foregroundStyle(.green)
                        .accessibilityHidden(true)
                }
                .padding(.horizontal)
                .transition(.opacity)
            }

            Spacer()
        }
        .animation(reduceMotion ? nil : FeltMotion.reflow, value: phase)
        .safeAreaInset(edge: .bottom) {
            Group {
                switch phase {
                case .failed:
                    Button("Try Again", action: retry)
                        .capsuleButton()
                        .accessibilityIdentifier("\(identifierPrefix)-retry")
                case .done:
                    Button("Done", action: done)
                        .flatSheetSecondaryButton()
                        .accessibilityIdentifier("\(identifierPrefix)-done")
                case .scanning:
                    // Holds the button's place while the search runs.
                    Button(action: {}) { Text(verbatim: " ") }
                        .flatSheetSecondaryButton()
                        .disabled(true)
                        .opacity(0)
                        .accessibilityHidden(true)
                }
            }
            .padding(.horizontal)
            .padding(.top, 8)
            .padding(.bottom, 16)
        }
    }

    private var subhead: String {
        switch phase {
        case .done: doneSubhead
        case .failed: " "
        case .scanning: "This can take a minute."
        }
    }
}

// MARK: - Rescan Wallet View

/// "Rescan wallet": looks for the wallet's bitcoin from scratch, as a restore
/// does, without asking for the words again. It finds what a sync cannot
/// see: a payment to an address another copy of this wallet handed out. The
/// search starts as the page opens; leaving the page does not stop it.
struct RescanWalletView: View {
    @Environment(\.dismiss) private var dismiss
    @EnvironmentObject var walletManager: WalletManager

    @State private var phase: WalletScanStep.Phase = .scanning
    @State private var scanTask: Task<Void, Never>?

    var body: some View {
        WalletScanStep(
            phase: phase,
            doneTitle: "Rescan complete",
            doneSubhead: doneSubhead,
            identifierPrefix: "settings-rescan",
            retry: startScan,
            done: { dismiss() }
        )
        .navigationTitle("Rescan")
        .navigationBarTitleDisplayMode(.inline)
        .bareBackButton()
        .toolbarBackground(.hidden, for: .navigationBar)
        .toolbar(.hidden, for: .tabBar)
        .onAppear { if scanTask == nil { startScan() } }
        .onDisappear { scanTask?.cancel() }
    }

    private var doneSubhead: String {
        if case .done(let balance) = phase, balance == 0 {
            return "No bitcoin found for this seed phrase."
        }
        return "Your balance is up to date."
    }

    private func startScan() {
        scanTask?.cancel()
        phase = .scanning
        scanTask = Task { @MainActor in
            do {
                try await walletManager.scanForFunds()
                guard !Task.isCancelled else { return }
                HapticFeedback.notification(.success)
                phase = .done(balance: walletManager.balance)
            } catch {
                guard !Task.isCancelled else { return }
                phase = .failed(error.userFacingWalletMessage)
            }
        }
    }
}

// MARK: - Backup View

struct BackupView: View {
    @EnvironmentObject var walletManager: WalletManager
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @State private var showWords = false
    @State private var contentHeight: CGFloat = 0

    var body: some View {
        let words = walletManager.getMnemonicWords()

        VStack(spacing: 24) {
            Text("Backup Wallet")
                .font(.title2.weight(.semibold))

            Text(showWords
                 ? "Write down these words in order and store them somewhere safe. Do not share them with anyone."
                 : "Your recovery phrase is the only way to restore your wallet. Keep it private and stored somewhere safe. Never share it with anyone.")
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)

            if showWords {
                ScrollView {
                    RecoveryWordGrid(words: words, boxed: true)
                }
                .frame(maxHeight: 260)
                // The words settle in where they will stay, as the sheet
                // grows to hold them; they do not travel up from its edge.
                .transition(.opacity.combined(with: .offset(y: 8)))
            }

            Button(showWords ? "Copy Recovery Phrase" : "Reveal Recovery Phrase") {
                if showWords {
                    copyToClipboard()
                } else {
                    revealWords()
                }
            }
            .flatSheetSecondaryButton()
            .contentTransition(.opacity)
            .accessibilityIdentifier("backup-reveal")
        }
        .padding(.horizontal, 24)
        .padding(.vertical, 20)
        .contentFitMeasured { contentHeight = $0 }
        .contentFitDetent(
            contentHeight,
            estimate: showWords ? 460 : 250,
            navigationBar: false,
            step: showWords,
            stepResize: .milliseconds(300)
        )
        .presentationDragIndicator(.visible)
        .flatBottomSheetSurface()
        // The sheet's own resize (`stepResize`) runs on `reflow`: the words
        // and the sheet move as one.
        .animation(reduceMotion ? nil : FeltMotion.reflow, value: showWords)
    }

    /// Revealing always requires authentication, regardless of the App Lock setting.
    private func revealWords() {
        Task {
            if await AppLockManager.shared.authenticate(reason: "Reveal your seed phrase") {
                showWords = true
            }
        }
    }

    private func copyToClipboard() {
        Task {
            guard await AppLockManager.shared.authenticate(reason: "Copy your seed phrase") else { return }
            let words = walletManager.getMnemonicWords().joined(separator: " ")
            SeedPhrase.copyToClipboard(words)
            HapticFeedback.notification(.success)
            ConfirmationToast.show("Copied recovery phrase")
        }
    }
}

// MARK: - iCloud Backup Settings

struct ICloudBackupSettingsView: View {
    @EnvironmentObject var walletManager: WalletManager
    @State private var showEnableConfirm = false
    @State private var showDisableConfirm = false
    @State private var didBackUp = false
    @State private var backedUpResetTask: Task<Void, Never>?
    @State private var backupError: String?

    var body: some View {
        List {
            Section {
                iCloudRow(
                    title: "Seed phrase",
                    detail: "iCloud Keychain, end-to-end encrypted",
                    systemImage: "key.fill"
                )
            } header: {
                Text("What's backed up")
            }

            Section {
                if !walletManager.iCloudAvailable() {
                    Text("Sign in to iCloud in Settings to enable backup.")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                } else {
                    Toggle("Back up to iCloud", isOn: enabledBinding)
                }
            } footer: {
                Text("Your seed phrase is stored in iCloud Keychain, protected by Apple's end-to-end encryption.")
            }

            if walletManager.iCloudBackupEnabled {
                Section {
                    if let date = walletManager.lastICloudBackupDate {
                        LabeledContent("Last backed up") {
                            Text(date.formatted(date: .abbreviated, time: .shortened))
                                .foregroundStyle(.secondary)
                        }
                    }
                    Button(action: backUpNow) {
                        if didBackUp {
                            Label("Backed up", systemImage: "checkmark")
                                .foregroundStyle(.green)
                                .transition(.opacity)
                        } else {
                            Text("Back Up Now")
                                .transition(.opacity)
                        }
                    }
                }
            }
        }
        .navigationTitle("iCloud Backup")
        .bareBackButton()
        .navigationBarTitleDisplayMode(.inline)
        .toolbarBackground(.hidden, for: .navigationBar)
        .backdropSheet(isPresented: $showEnableConfirm) {
            ActionConfirmationSheet(
                title: "Enable iCloud backup?",
                message: "Your seed phrase will be stored in iCloud Keychain, which is end-to-end encrypted and inaccessible to Apple.",
                actionLabel: "Enable"
            ) {
                walletManager.iCloudBackupEnabled = true
                backupError = backupErrorMessage(for: walletManager.performICloudBackup())
            }
        }
        .backdropSheet(isPresented: $showDisableConfirm) {
            ActionConfirmationSheet(
                title: "Disable iCloud backup?",
                message: "Your backup will be removed from iCloud Keychain. Your local wallet is not affected.",
                actionLabel: "Disable",
                destructive: true
            ) {
                walletManager.iCloudBackupEnabled = false
            }
        }
        .bottomSheetBackdropHost()
        .errorBanner($backupError, retry: { backUpNow() })
        .onDisappear { backedUpResetTask?.cancel() }
    }

    private var enabledBinding: Binding<Bool> {
        Binding(
            get: { walletManager.iCloudBackupEnabled },
            set: { newValue in
                if newValue { showEnableConfirm = true }
                else { showDisableConfirm = true }
            }
        )
    }

    private func backUpNow() {
        let outcome = walletManager.performICloudBackup()
        if let message = backupErrorMessage(for: outcome) {
            backupError = message
            return
        }
        withAnimation(FeltMotion.crossFade) { didBackUp = true }
        // One pending reset at a time: a second tap restarts the three seconds
        // instead of inheriting what is left of the first.
        backedUpResetTask?.cancel()
        backedUpResetTask = Task { @MainActor in
            try? await Task.sleep(for: .seconds(3))
            guard !Task.isCancelled else { return }
            withAnimation(FeltMotion.crossFade) { didBackUp = false }
        }
    }

    /// User-facing message for a non-success backup outcome, or nil on success.
    private func backupErrorMessage(for outcome: ICloudBackupOutcome) -> String? {
        switch outcome {
        case .success: return nil
        case .unavailable: return "iCloud is unavailable. Sign in to iCloud in Settings and try again."
        case .noSeed: return "There's no wallet seed to back up."
        case .failed(let message): return message
        }
    }

    private func iCloudRow(title: String, detail: String, systemImage: String) -> some View {
        HStack(spacing: 12) {
            Image(systemName: systemImage)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(.secondary)
                .frame(width: 24)
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                Text(detail)
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }
        .padding(.vertical, 2)
    }
}
