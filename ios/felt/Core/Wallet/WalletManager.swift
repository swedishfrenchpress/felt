import Foundation
import SwiftUI

/// Tracks whether onboarding was fully passed. The seed is saved the moment a
/// wallet is installed, so its presence alone cannot tell "wallet ready" from
/// "left mid-onboarding"; this marker can.
enum OnboardingCompletionState {
    /// A Keychain seed can outlive the app's own files across a reinstall,
    /// while this marker cannot. Never activate a seed left behind by itself:
    /// show onboarding and keep the seed in Keychain until the user creates or
    /// restores a wallet.
    static func shouldLoadStoredWallet(
        hasStoredMnemonic: Bool,
        defaults: UserDefaults = .standard
    ) -> Bool {
        hasStoredMnemonic && hasMarker(defaults: defaults)
    }

    static func isCompleted(defaults: UserDefaults = .standard) -> Bool {
        defaults.bool(forKey: StorageKeys.onboardingCompleted)
    }

    static func hasMarker(defaults: UserDefaults = .standard) -> Bool {
        defaults.object(forKey: StorageKeys.onboardingCompleted) != nil
    }

    static func setCompleted(_ completed: Bool, defaults: UserDefaults = .standard) {
        defaults.set(completed, forKey: StorageKeys.onboardingCompleted)
    }

    static func clear(defaults: UserDefaults = .standard) {
        defaults.removeObject(forKey: StorageKeys.onboardingCompleted)
    }
}

// MARK: - Wallet Manager

/// The wallet as the views see it: published balance and history, and the
/// actions a screen can take. Every one of those actions is carried out by
/// `WalletEngine`, off the main thread and one at a time; this type only
/// decides when to ask and publishes what comes back.
@MainActor
final class WalletManager: ObservableObject {

    // MARK: - Published state

    /// What can be spent, in satoshis.
    @Published private(set) var balance: UInt64 = 0

    /// Every transaction, newest first.
    @Published private(set) var transactions: [WalletTransaction] = []

    /// False until the wallet's history has been read once, and again after a
    /// reset. Nothing animates as an arrival before then.
    @Published private(set) var hasLoadedTransactions = false

    /// Whether the wallet is initialized
    @Published var isInitialized = false

    /// The wallet is open and can act.
    @Published var isRuntimeReady = false

    /// Whether the user needs to go through onboarding
    @Published var needsOnboarding = false

    /// Whether an operation is in progress
    @Published var isLoading = false

    /// Why the wallet could not start.
    @Published var errorMessage: String?

    /// The last sync could not reach the server. The balance and history on
    /// screen are the last known ones.
    @Published private(set) var isServerUnreachable = false

    @Published private(set) var network: BitcoinNetwork

    /// The Esplora server the wallet asks about its addresses.
    @Published private(set) var serverURL: String

    /// The address the Receive tab shows.
    @Published private(set) var receiveAddress: ReceiveAddress?

    // MARK: - State

    let engine: WalletEngine
    let keychainService = KeychainService()
    private let settingsStore: SettingsStore
    private let defaults: UserDefaults
    private(set) var mnemonic: String?
    private var hasInitialized = false

    /// The address the Receive tab has on screen right now. A payment to it is
    /// confirmed there, so home does not buzz for it a second time.
    var watchedReceiveAddress: String?

    private var syncLoopTask: Task<Void, Never>?
    private var syncTask: Task<Void, Never>?
    private var lastSyncAttempt: Date = .distantPast

    /// While something is unconfirmed the wallet looks again every minute;
    /// otherwise every three.
    private static let busySyncInterval: TimeInterval = 60
    private static let idleSyncInterval: TimeInterval = 180

    var hasUnconfirmedTransactions: Bool {
        transactions.contains { $0.status == .pending }
    }

    // MARK: - Initialization

    init(
        engine: WalletEngine = WalletEngine(),
        settingsStore: SettingsStore = .shared,
        defaults: UserDefaults = .standard
    ) {
        self.engine = engine
        self.settingsStore = settingsStore
        self.defaults = defaults
        let network = Self.launchNetwork(settingsStore: settingsStore)
        self.network = network
        self.serverURL = IntegrationTestConfig.serverURL
            ?? settingsStore.serverURL(network: network)
            ?? network.defaultServerURL
    }

    private static func launchNetwork(settingsStore: SettingsStore) -> BitcoinNetwork {
        if let override = IntegrationTestConfig.network { return override }
        let stored = BitcoinNetwork(rawValue: settingsStore.network) ?? .bitcoin
        return BitcoinNetwork.available.contains(stored) ? stored : .bitcoin
    }

    /// Initialize the wallet - call this from App.task
    func initialize() async {
        guard !hasInitialized else { return }
        hasInitialized = true

        // UI-test support: wipe any persisted wallet so onboarding always
        // shows from a known-empty state.
        if IntegrationTestConfig.isEnabled && IntegrationTestConfig.shouldResetWallet {
            try? await deleteWallet()
        }

        if IntegrationTestConfig.shouldSeedWallet {
            do {
                try await installSeededWallet()
                return
            } catch {
                AppLogger.wallet.error("Seeded wallet could not be installed")
            }
        }

        await loadWalletState()
    }

    private func loadWalletState() async {
        do {
            // Keychain I/O is synchronous. Read it away from the main actor so
            // the first frame is never held behind Security.framework.
            let storedMnemonic = try await Task.detached(priority: .userInitiated) {
                try KeychainService().loadMnemonic()
            }.value
            let shouldLoad = OnboardingCompletionState.shouldLoadStoredWallet(
                hasStoredMnemonic: storedMnemonic != nil,
                defaults: defaults
            )

            if let storedMnemonic, shouldLoad {
                mnemonic = storedMnemonic
                try await openEngine(mnemonic: storedMnemonic, freshSeed: false)
                needsOnboarding = !OnboardingCompletionState.isCompleted(defaults: defaults)
                isRuntimeReady = true
                isInitialized = true
                if !needsOnboarding { startSyncing() }
            } else {
                // A surviving Keychain seed is not a wallet in progress.
                // Leaving it out of memory makes Create Wallet generate a
                // fresh seed instead of reusing that secret.
                mnemonic = nil
                OnboardingCompletionState.clear(defaults: defaults)
                needsOnboarding = true
                isRuntimeReady = true
                isInitialized = true
            }
        } catch {
            AppLogger.wallet.error("Wallet initialization failed")
            errorMessage = error.userFacingWalletMessage
            isRuntimeReady = false
            isInitialized = true
            needsOnboarding = !OnboardingCompletionState.isCompleted(defaults: defaults)
        }
    }

    // MARK: - Storage

    /// The wallet's stores live in Application Support, out of iCloud and
    /// device backups: chain data is rebuilt from the seed.
    static func storeURL(for network: BitcoinNetwork) -> URL {
        let support = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        return support
            .appendingPathComponent("wallet", isDirectory: true)
            .appendingPathComponent(network.databaseFilename)
    }

    private var needsFullScan: Bool {
        get { defaults.bool(forKey: StorageKeys.needsFullScan(network: network.rawValue)) }
        set {
            let key = StorageKeys.needsFullScan(network: network.rawValue)
            if newValue { defaults.set(true, forKey: key) } else { defaults.removeObject(forKey: key) }
        }
    }

    private var pinnedReceiveIndex: UInt32? {
        get { (defaults.object(forKey: StorageKeys.pinnedReceiveIndex) as? Int).map(UInt32.init) }
        set {
            if let newValue {
                defaults.set(Int(newValue), forKey: StorageKeys.pinnedReceiveIndex)
            } else {
                defaults.removeObject(forKey: StorageKeys.pinnedReceiveIndex)
            }
        }
    }

    private func clearWalletDefaults() {
        for key in defaults.dictionaryRepresentation().keys where key.hasPrefix(StorageKeys.walletDataPrefix) {
            defaults.removeObject(forKey: key)
        }
    }

    private func openEngine(mnemonic: String, freshSeed: Bool) async throws {
        let opened = try await engine.open(
            mnemonic: mnemonic,
            network: network,
            storage: .sqlite(Self.storeURL(for: network)),
            serverURL: serverURL
        )
        if freshSeed {
            // A new seed has no history to look for.
            needsFullScan = false
        } else if opened.createdStore {
            needsFullScan = true
        }
        publish(opened.snapshot, announcingArrivals: false)
        // Ready before the first sync starts, so Receive never waits behind
        // a slow or unreachable server for an address it already knows.
        await loadReceiveAddress()
    }

    // MARK: - Wallet setup

    /// Create a new wallet with a fresh seed phrase.
    func createNewWallet() async throws {
        isLoading = true
        defer { isLoading = false }
        let phrase = await engine.generateMnemonic()
        try await install(mnemonic: phrase, freshSeed: true)
    }

    /// Installs a wallet for an existing seed phrase. Its coins are not known
    /// until `scanForFunds()` has run.
    ///
    /// From Settings the restore takes the place of a wallet whose onboarding
    /// was passed long ago (`keepingOnboardingCompleted`): should its search
    /// be cut short, the app still opens on the wallet and looks again itself.
    func restoreWallet(mnemonic phrase: String, keepingOnboardingCompleted: Bool = false) async throws {
        isLoading = true
        defer { isLoading = false }
        let normalized = SeedPhrase.normalize(phrase)
        guard SeedPhrase.isValid(normalized) else { throw WalletError.invalidMnemonic }
        try await install(mnemonic: normalized, freshSeed: false)
        if keepingOnboardingCompleted {
            OnboardingCompletionState.setCompleted(true, defaults: defaults)
        }
    }

    /// Looks for a restored wallet's coins: a full scan that stops after 20
    /// unused addresses in a row. Throws when the server cannot be reached,
    /// and can be run again.
    func scanForFunds() async throws {
        guard mnemonic != nil else { throw WalletError.notInitialized }
        guard IntegrationTestConfig.shouldSyncWithServer else {
            needsFullScan = false
            return
        }
        let snapshot = try await engine.fullScan()
        needsFullScan = false
        isServerUnreachable = false
        publish(snapshot, announcingArrivals: false)
        // The scan may have found the first addresses already used.
        await loadReceiveAddress()
    }

    private func install(mnemonic phrase: String, freshSeed: Bool) async throws {
        stopSyncing()
        await engine.close()
        for network in BitcoinNetwork.allCases {
            await engine.deleteStore(at: Self.storeURL(for: network))
        }
        clearWalletDefaults()
        resetPublishedWallet()

        try keychainService.saveMnemonic(phrase)
        mnemonic = phrase
        OnboardingCompletionState.setCompleted(false, defaults: defaults)
        try await openEngine(mnemonic: phrase, freshSeed: freshSeed)
        isRuntimeReady = true
        if iCloudBackupEnabled, !IntegrationTestConfig.shouldUseDeterministicUIRuntime {
            performICloudBackup()
        }
    }

    private func installSeededWallet() async throws {
        try await install(mnemonic: SeedPhrase.normalize(IntegrationTestConfig.seedMnemonic), freshSeed: false)
        needsFullScan = IntegrationTestConfig.shouldScanSeededWallet
        #if DEBUG
        if let sample = IntegrationTestConfig.sampleActivity {
            publish(CatalogSamples.snapshot(for: sample), announcingArrivals: false)
        }
        #endif
        completeOnboarding()
        isInitialized = true
    }

    func completeOnboarding() {
        OnboardingCompletionState.setCompleted(true, defaults: defaults)
        needsOnboarding = false
        startSyncing()
    }

    func deleteWallet() async throws {
        isLoading = true
        defer { isLoading = false }
        stopSyncing()
        await engine.close()
        for network in BitcoinNetwork.allCases {
            await engine.deleteStore(at: Self.storeURL(for: network))
        }
        try keychainService.deleteMnemonic()
        clearWalletDefaults()
        mnemonic = nil
        resetPublishedWallet()
        // The iCloud backup survives a local deletion, so the wallet can be
        // brought back from Restore Wallet.
        needsOnboarding = true
        isInitialized = true
        isRuntimeReady = true
    }

    private func resetPublishedWallet() {
        balance = 0
        transactions = []
        hasLoadedTransactions = false
        receiveAddress = nil
        isServerUnreachable = false
        errorMessage = nil
    }

    // MARK: - Seed phrase

    func getMnemonicWords() -> [String] {
        mnemonic?.split(separator: " ").map(String.init) ?? []
    }

    func validateMnemonic(_ phrase: String) -> Bool {
        SeedPhrase.isValid(phrase)
    }

    /// True when `phrase` is the seed of the wallet already on this device.
    func isCurrentSeed(_ phrase: String) -> Bool {
        mnemonic != nil && SeedPhrase.normalize(phrase) == mnemonic
    }

    // MARK: - Syncing

    /// Starts the wallet's regular sync: once now, then every minute while
    /// something is unconfirmed and every three minutes otherwise. Called when
    /// the wallet opens and whenever the app returns to the foreground.
    func startSyncing() {
        guard syncLoopTask == nil, mnemonic != nil, !needsOnboarding,
              IntegrationTestConfig.shouldSyncWithServer else { return }
        syncLoopTask = Task { [weak self] in
            await self?.sync()
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(5))
                guard !Task.isCancelled, let self else { return }
                let interval = self.hasUnconfirmedTransactions
                    ? Self.busySyncInterval : Self.idleSyncInterval
                if Date().timeIntervalSince(self.lastSyncAttempt) >= interval {
                    await self.sync()
                }
            }
        }
    }

    /// Stops the regular sync while the app is in the background.
    func stopSyncing() {
        syncLoopTask?.cancel()
        syncLoopTask = nil
    }

    /// Asks the server about every address the wallet has handed out. Callers
    /// arriving while a sync is under way wait for that one instead.
    func sync() async {
        await sync(lookingFromScratch: false)
    }

    /// Pull to refresh. Looks for the wallet's coins from scratch instead of
    /// asking only about the addresses this copy has handed out, so a payment
    /// to an address another copy of the same wallet handed out (the seed
    /// restored on a second phone, or in another app) is found too.
    func refresh() async {
        // A sync already under way was not from scratch; let it finish first.
        if let syncTask { await syncTask.value }
        await sync(lookingFromScratch: true)
    }

    private func sync(lookingFromScratch: Bool) async {
        guard isRuntimeReady, mnemonic != nil, IntegrationTestConfig.shouldSyncWithServer else { return }
        if let syncTask {
            await syncTask.value
            return
        }
        let task = Task { [weak self] in
            guard let self else { return }
            self.lastSyncAttempt = Date()
            do {
                if self.needsFullScan {
                    // A restore's history is not news: nothing in it is announced.
                    let snapshot = try await self.engine.fullScan()
                    self.needsFullScan = false
                    self.publish(snapshot, announcingArrivals: false)
                    await self.loadReceiveAddress()
                } else if lookingFromScratch {
                    self.publish(try await self.engine.fullScan(), announcingArrivals: true)
                    await self.loadReceiveAddress()
                } else {
                    self.publish(try await self.engine.sync(), announcingArrivals: true)
                }
                self.isServerUnreachable = false
            } catch {
                self.isServerUnreachable = true
            }
        }
        syncTask = task
        await task.value
        syncTask = nil
    }

    /// Publishes what the engine returned. The engine has already written it
    /// to disk.
    private func publish(_ snapshot: WalletSnapshot, announcingArrivals: Bool) {
        let previous = Dictionary(transactions.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        let wasLoaded = hasLoadedTransactions

        if balance != snapshot.balance { balance = snapshot.balance }
        if transactions != snapshot.transactions { transactions = snapshot.transactions }
        if !hasLoadedTransactions { hasLoadedTransactions = true }

        guard announcingArrivals, wasLoaded else { return }
        // An incoming payment counts from its first confirmation.
        for transaction in snapshot.transactions
        where transaction.type == .incoming && transaction.status == .completed
            && previous[transaction.id]?.status != .completed {
            NotificationCenter.default.post(
                name: .walletPaymentReceived,
                object: nil,
                userInfo: [
                    "amount": transaction.amount,
                    "homeOwned": transaction.address == nil || transaction.address != watchedReceiveAddress,
                ]
            )
        }
    }

    // MARK: - Receiving

    /// Puts the address to show on Receive in `receiveAddress`: the one the
    /// user asked for while it is still unused, otherwise the next unused one.
    func loadReceiveAddress() async {
        guard mnemonic != nil else { return }
        guard let address = try? await engine.receiveAddress(pinnedIndex: pinnedReceiveIndex) else { return }
        if address.index != pinnedReceiveIndex { pinnedReceiveIndex = nil }
        if receiveAddress != address { receiveAddress = address }
    }

    /// "Use new address": reveals the next address and shows it from now on.
    func useNewAddress() async {
        guard let address = try? await engine.revealNewAddress() else { return }
        pinnedReceiveIndex = address.index
        receiveAddress = address
    }

    /// The Receive tab's own check, every 10 seconds while it is on screen:
    /// asks the server about the shown address only.
    func pollReceiveAddress() async {
        guard let index = receiveAddress?.index, IntegrationTestConfig.shouldSyncWithServer else { return }
        guard let snapshot = try? await engine.syncAddress(index: index) else { return }
        publish(snapshot, announcingArrivals: true)
    }

    // MARK: - Sending

    /// The fee rate for each speed, from the server's estimates. Throws when
    /// they cannot be loaded: the wallet never guesses a fee. A local Regtest,
    /// whose server has no estimates, uses fixed rates instead.
    func loadFeeRates() async throws -> FeeRates {
        // A UI-test launch never talks to a server.
        guard IntegrationTestConfig.shouldSyncWithServer else { throw WalletError.feesUnavailable }
        var estimates: [UInt16: Double] = [:]
        do {
            estimates = try await engine.feeEstimates()
        } catch {
            guard network == .regtest else { throw WalletError.feesUnavailable }
        }
        guard let rates = FeeRates.select(from: estimates, network: network) else {
            throw WalletError.feesUnavailable
        }
        return rates
    }

    /// Builds the payment once for each fee speed. Nothing is sent.
    func prepareSend(
        address: String,
        amount: SendAmount,
        rates: FeeRates
    ) async -> [FeeSpeed: Result<PreparedSend, WalletError>] {
        await engine.prepare(address: address, amount: amount, rates: rates)
    }

    /// Drops the payments built for a review that was closed without sending.
    func discardPreparedSends() {
        Task { await engine.discardPrepared() }
    }

    /// Sends a prepared payment. On return the wallet already holds it, so
    /// the balance and history are right before the next sync.
    func broadcast(_ send: PreparedSend) async throws -> BroadcastOutcome {
        let outcome = try await engine.broadcast(id: send.id)
        if let snapshot = try? await engine.snapshot() {
            publish(snapshot, announcingArrivals: false)
        }
        Task { [weak self] in
            // A moment for the server to index what it just accepted.
            try? await Task.sleep(for: .seconds(2))
            await self?.sync()
        }
        return outcome
    }

    /// What the address field or the scanner was given.
    func parseRequest(_ text: String) -> Result<BitcoinRequest, BitcoinRequestError> {
        BitcoinRequestParser.parse(text, network: network)
    }

    // MARK: - Server

    var isUsingDefaultServer: Bool {
        WalletEngine.normalizedServerURL(serverURL) == network.defaultServerURL
    }

    /// Checks a server and, if it answers for this network, switches to it.
    /// Returns false when it could not be reached; nothing is saved then.
    func setServer(url: String) async -> Bool {
        let normalized = WalletEngine.normalizedServerURL(url)
        guard let parsed = URL(string: normalized), let scheme = parsed.scheme?.lowercased(),
              scheme == "https" || scheme == "http", parsed.host != nil else { return false }
        guard await engine.canConnect(to: normalized) else { return false }
        await applyServer(normalized, stored: normalized == network.defaultServerURL ? nil : normalized)
        return true
    }

    /// "Use default": back to the network's own server.
    func useDefaultServer() async {
        await applyServer(network.defaultServerURL, stored: nil)
    }

    private func applyServer(_ url: String, stored: String?) async {
        settingsStore.setServerURL(stored, network: network)
        serverURL = url
        await engine.setServer(url: url)
        await sync()
    }

    // MARK: - Network (debug builds)

    /// Moves the wallet to another network, with that network's own store and
    /// server. The seed stays the same.
    func setNetwork(_ newNetwork: BitcoinNetwork) async {
        guard newNetwork != network, BitcoinNetwork.available.contains(newNetwork),
              let mnemonic else { return }
        stopSyncing()
        await syncTask?.value
        await engine.close()
        network = newNetwork
        settingsStore.network = newNetwork.rawValue
        serverURL = settingsStore.serverURL(network: newNetwork) ?? newNetwork.defaultServerURL
        pinnedReceiveIndex = nil
        resetPublishedWallet()
        do {
            try await openEngine(mnemonic: mnemonic, freshSeed: false)
            startSyncing()
        } catch {
            errorMessage = error.userFacingWalletMessage
        }
    }
}

extension Notification.Name {
    /// An incoming payment got its first confirmation. `userInfo` carries
    /// "amount" (UInt64, satoshis) and "homeOwned" (Bool).
    static let walletPaymentReceived = Notification.Name("walletPaymentReceived")
}
