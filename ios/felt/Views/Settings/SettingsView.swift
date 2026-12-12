import SwiftUI

struct SettingsView: View {
    @EnvironmentObject var walletManager: WalletManager
    @ObservedObject var settings = SettingsManager.shared
    @Environment(\.dynamicTypeSize) private var typeSize

    @State private var showBackup = false
    @State private var showDeleteConfirm = false
    @State private var showCurrencySheet = false
    @State private var showAppIconSheet = false
    @State private var showNotificationsSheet = false
    @State private var showAppLockSheet = false
    @State private var showNetworkSheet = false
    /// Read when the App Icon sheet closes; iOS keeps the icon, not felt.
    @State private var appIcon = AppIconChoice.current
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

                sectionGroup(title: "App") {
                    sheetRow("App Icon", icon: "app", value: appIcon.title, identifier: "settings-app-icon") {
                        showAppIconSheet = true
                    }
                    sheetRow(
                        "Notifications",
                        icon: "bell",
                        value: settings.notificationsEnabled ? "On" : "Off",
                        identifier: "settings-notifications"
                    ) {
                        showNotificationsSheet = true
                    }
                }

                sectionGroup(title: "Backup & Security") {
                    navRow("Backup & Restore", icon: "key", identifier: "settings-backup") {
                        backupDetailView
                    }
                    sheetRow(
                        "App Lock",
                        icon: "lock.shield",
                        value: settings.appLockEnabled ? "On" : "Off",
                        identifier: "settings-app-lock"
                    ) {
                        showAppLockSheet = true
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
        .screenTitle("Settings")
        .bareBackButton()
        .accessibilityIdentifier("settings-screen")
        .backdropSheet(isPresented: $showCurrencySheet) {
            CurrencyPickerSheet()
                .presentationDetents([.medium, .large])
                .presentationDragIndicator(.visible)
        }
        .backdropSheet(isPresented: $showAppIconSheet, onDismiss: { appIcon = .current }) {
            AppIconSheet { appIcon = $0 }
        }
        .backdropSheet(isPresented: $showNotificationsSheet) {
            NotificationsSheet()
        }
        .backdropSheet(isPresented: $showAppLockSheet) {
            AppLockSheet()
        }
        .backdropSheet(isPresented: $showNetworkSheet) {
            NetworkSheet()
                .environmentObject(walletManager)
        }
        .backdropSheet(isPresented: $showDeleteConfirm) {
            ActionConfirmationSheet(
                title: "Delete wallet?",
                message: deleteWalletConfirmationMessage,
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
                RowMarkView(mark: .page)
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
                value: settings.showFiatBalance ? settings.bitcoinPriceCurrency : "Off",
                mark: .sheet
            )
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("settings-currency")
    }

    /// The chain the wallet runs on. The row is in every build; the networks
    /// its sheet offers are `BitcoinNetwork.available`.
    private var networkRow: some View {
        sheetRow(
            "Network",
            icon: "point.3.connected.trianglepath.dotted",
            value: walletManager.network.displayName,
            identifier: "settings-network"
        ) {
            showNetworkSheet = true
        }
    }

    /// A row that opens a bottom sheet: its value, then three dots.
    private func sheetRow(
        _ title: String,
        icon: String,
        value: String,
        identifier: String,
        action: @escaping () -> Void
    ) -> some View {
        Button {
            HapticFeedback.selection()
            action()
        } label: {
            valueRow(title, icon: icon, value: value, mark: .sheet)
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier(identifier)
    }

    /// A row with a trailing value and the mark for where a tap goes: a
    /// chevron for a page, three dots for a bottom sheet (DESIGN.md, Settings
    /// rows).
    private func valueRow(_ title: String, icon: String, value: String, mark: RowMark = .page) -> some View {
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

            RowMarkView(mark: mark)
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
        .screenTitle("Backup & Restore")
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

    private var deleteWalletConfirmationMessage: String {
        let base = "This deletes the wallet from this device. Make sure you have backed up your seed phrase before continuing. This cannot be undone."
        guard VaultManager.shared.hasUnbroadcastVaultSpend else { return base }
        return base + "\n\nYour quantum vault has an unbroadcast spend saved on this device. Deleting the wallet will erase it."
    }

    private func deleteWallet() {
        Task { @MainActor in
            guard await AppLockManager.shared.authenticate(reason: "Delete your wallet") else { return }
            do {
                try await walletManager.deleteWallet()
            } catch {
                walletActionError = error.userFacingWalletMessage
            }
        }
    }
}

// MARK: - Row Marks

/// Where a settings row goes: a page (chevron) or a bottom sheet (three dots).
enum RowMark {
    case page
    case sheet
}

struct RowMarkView: View {
    let mark: RowMark

    var body: some View {
        Group {
            switch mark {
            case .page:
                Image(systemName: "chevron.right")
            case .sheet:
                Image(systemName: "ellipsis")
                    .rotationEffect(.degrees(90))
            }
        }
        .font(.caption.weight(.semibold))
        .foregroundStyle(.tertiary)
        .frame(width: 14)
        .accessibilityHidden(true)
    }
}

// MARK: - Server Settings

/// The Esplora server felt asks about the wallet's addresses. A custom URL is
/// checked before it is saved, and "Use default" restores the network's own.
struct ServerSettingsView: View {
    static let unreachableMessage = "Couldn't connect to this server"
    static let httpsRequiredMessage = "Public servers must use https://. Plain http:// is only allowed on your local network."
    static let localHTTPNotice = "Using plain HTTP on your local network."

    @EnvironmentObject var walletManager: WalletManager
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @State private var urlInput = ""
    @State private var isChecking = false
    @State private var errorMessage: String?
    @State private var didSave = false
    @State private var showServerInfo = false
    @FocusState private var fieldFocused: Bool

    private var isUsingLocalHTTP: Bool {
        ServerURLPolicy.isLocalHTTP(walletManager.serverURL, network: walletManager.network)
    }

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
                    } else if isUsingLocalHTTP {
                        InlineNotice(message: Self.localHTTPNotice, severity: .info)
                            .transition(.opacity)
                            .accessibilityIdentifier("server-local-http-note")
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
        .screenTitle("Server")
        .bareBackButton()
        .toolbarBackground(.hidden, for: .navigationBar)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button {
                    HapticFeedback.selection()
                    fieldFocused = false
                    showServerInfo = true
                } label: {
                    Image(systemName: "questionmark.circle")
                        .font(.body)
                        .foregroundStyle(.secondary)
                        .toolbarIconTapTarget()
                }
                .accessibilityLabel("About custom servers")
                .accessibilityIdentifier("server-info-button")
            }
            .withoutSharedBackground()
        }
        .backdropSheet(isPresented: $showServerInfo) {
            ServerInfoSheet()
        }
        .bottomSheetBackdropHost()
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
            let result = await walletManager.setServer(url: candidate)
            isChecking = false
            switch result {
            case .saved:
                HapticFeedback.notification(.success)
                didSave = true
            case .requiresHTTPS:
                HapticFeedback.notification(.error)
                errorMessage = Self.httpsRequiredMessage
            case .unreachable:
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
        .screenTitle("Restore")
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
                message: "Restoring puts another wallet in this one's place. Make sure you have backed up this wallet's seed phrase before continuing. This cannot be undone.",
                actionLabel: "Replace",
                destructive: true,
                action: confirmReplaceWallet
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
        .sensitiveScreenPrivacy()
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

    private func confirmReplaceWallet() {
        Task { @MainActor in
            guard await AppLockManager.shared.authenticate(reason: "Replace your wallet") else { return }
            installAndScan()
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
        .screenTitle("Rescan")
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
    @Environment(\.scenePhase) private var scenePhase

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
                .transition(reduceMotion ? .opacity : .opacity.combined(with: .offset(y: 8)))
            }

            Button {
                if showWords {
                    copyToClipboard()
                } else {
                    revealWords()
                }
            } label: {
                ZStack {
                    Text("Reveal Recovery Phrase")
                        .blur(radius: showWords && !reduceMotion ? 2 : 0)
                        .opacity(showWords ? 0 : 1)
                        .animation(labelAnimation(leaving: showWords), value: showWords)
                    Text("Copy Recovery Phrase")
                        .blur(radius: !showWords && !reduceMotion ? 2 : 0)
                        .opacity(showWords ? 1 : 0)
                        .animation(labelAnimation(leaving: !showWords), value: showWords)
                }
            }
            .flatSheetSecondaryButton()
            .accessibilityLabel(showWords ? "Copy Recovery Phrase" : "Reveal Recovery Phrase")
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
        // and the sheet move as one. Under Reduce Motion, keep a gentle fade.
        .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.reflow, value: showWords)
        .sensitiveScreenPrivacy()
        .onChange(of: scenePhase) { _, phase in
            if phase != .active, !AppLockManager.shared.isAuthenticating {
                showWords = false
            }
        }
    }

    private func labelAnimation(leaving: Bool) -> Animation {
        if reduceMotion { return FeltMotion.reducedFade }
        return leaving ? FeltMotion.labelOut : FeltMotion.labelIn
    }

    /// Revealing always requires authentication, regardless of the App Lock setting.
    private func revealWords() {
        Task {
            if await AppLockManager.shared.authenticate(reason: "Reveal your seed phrase") {
                showWords = true
            }
        }
    }

    /// Copies the already-revealed phrase without prompting a second time;
    /// leaving the app hides the words again so the next reveal re-authenticates.
    private func copyToClipboard() {
        let words = walletManager.getMnemonicWords().joined(separator: " ")
        guard !words.isEmpty else { return }
        SeedPhrase.copyToClipboard(words)
        HapticFeedback.notification(.success)
        ConfirmationToast.show("Copied recovery phrase")
    }
}

// MARK: - iCloud Backup Settings

struct ICloudBackupSettingsView: View {
    @EnvironmentObject var walletManager: WalletManager
    @State private var showEnableConfirm = false
    @State private var showDisableConfirm = false
    @State private var replacingExistingBackup = false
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
                Text("Your seed phrase is stored in iCloud Keychain, protected by Apple's end-to-end encryption. Passwords & Keychain must be turned on in iOS Settings for it to sync across your devices.")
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
        .screenTitle("iCloud Backup")
        .bareBackButton()
        .navigationBarTitleDisplayMode(.inline)
        .toolbarBackground(.hidden, for: .navigationBar)
        .backdropSheet(isPresented: $showEnableConfirm) {
            ActionConfirmationSheet(
                title: replacingExistingBackup ? "Replace iCloud backup?" : "Enable iCloud backup?",
                message: replacingExistingBackup
                    ? "Another wallet is already backed up in iCloud Keychain. Enabling backup replaces it with this wallet's seed phrase. This cannot be undone."
                    : "Your seed phrase will be stored in iCloud Keychain, which is end-to-end encrypted and inaccessible to Apple.",
                actionLabel: replacingExistingBackup ? "Replace" : "Enable",
                destructive: replacingExistingBackup
            ) {
                let replacing = replacingExistingBackup
                Task { @MainActor in
                    let reason = replacing
                        ? "Replace your iCloud backup"
                        : "Back up your seed phrase to iCloud"
                    guard await AppLockManager.shared.authenticate(reason: reason) else { return }
                    backupError = backupErrorMessage(for: walletManager.enableICloudBackup())
                }
            }
        }
        .backdropSheet(isPresented: $showDisableConfirm) {
            ActionConfirmationSheet(
                title: "Disable iCloud backup?",
                message: "Your backup will be removed from iCloud Keychain. Your local wallet is not affected.",
                actionLabel: "Disable",
                destructive: true
            ) {
                Task { @MainActor in
                    guard await AppLockManager.shared.authenticate(reason: "Remove your iCloud backup") else { return }
                    walletManager.iCloudBackupEnabled = false
                }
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
                if newValue {
                    replacingExistingBackup = walletManager.hasDifferentICloudBackup()
                    showEnableConfirm = true
                } else {
                    showDisableConfirm = true
                }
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
