import Foundation
import Security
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
    /// On SHRINCSnet: the SHRINCS address, its signing counter, and what
    /// SHRINCS put into each transaction, for receipts' details.
    @Published private(set) var shrincs: ShrincsWalletDetails?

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

    /// True while an initial full scan (first visit to a network or an
    /// unfinished restore) is running on an empty local store.
    @Published private(set) var isScanningHistory = false

    @Published private(set) var network: BitcoinNetwork {
        didSet { PaymentNotifier.shared.network = network.rawValue }
    }

    /// The Esplora server the wallet asks about its addresses.
    @Published private(set) var serverURL: String

    /// The address the Receive tab shows.
    @Published private(set) var receiveAddress: ReceiveAddress?
    /// The newest blocks on the server's chain, newest first, for the
    /// confirmation view. Asked for after each sync; the last ones known stay
    /// when the server does not answer.
    @Published private(set) var recentBlocks: [ChainBlock] = []

    // MARK: - State

    let engine: WalletEngine
    let keychainService: KeychainService
    private let settingsStore: SettingsStore
    let defaults: UserDefaults
    private let storeDirectory: URL
    private(set) var mnemonic: String?
    private var hasInitialized = false
    private var isInitializing = false

    /// The address the Receive tab has on screen right now. A payment to it is
    /// confirmed there, so home does not buzz for it a second time.
    var watchedReceiveAddress: String?

    private var syncLoopTask: Task<Void, Never>?
    /// See `usualWait(forTransaction:fee:sentAt:)`.
    private var usualWaits: [String: TimeInterval] = [:]
    private var waitRates: (rates: FeeRates, at: Date)?
    private var syncTask: Task<Void, Never>?
    /// The newest blocks being asked for after the last sync that answered.
    private var blocksTask: Task<Void, Never>?
    private var lastSyncAttempt: Date = .distantPast

    /// Counts every time the open wallet is deleted, replaced or moved to
    /// another network. The server can take half a minute to answer; what it
    /// says is published only if the wallet that asked is still the one open.
    private var walletSession = 0

    /// While something is unconfirmed the wallet looks again every minute;
    /// otherwise every three.
    private static let busySyncInterval: TimeInterval = 60
    private static let idleSyncInterval: TimeInterval = 180
    /// After a sync the server did not answer. Three minutes of "Couldn't
    /// reach the server" is too long to leave someone waiting on a payment.
    private static let retrySyncInterval: TimeInterval = 15

    /// How long to leave between syncs right now.
    private var syncInterval: TimeInterval {
        if isServerUnreachable { return Self.retrySyncInterval }
        // A wallet with nothing in it yet is most likely waiting for its
        // first payment, so it looks as often as one that is waiting on a block.
        if hasUnconfirmedTransactions || transactions.isEmpty { return Self.busySyncInterval }
        return Self.idleSyncInterval
    }

    var hasUnconfirmedTransactions: Bool {
        transactions.contains { $0.status == .pending }
    }

    // MARK: - Initialization

    /// The servers to ask when the wallet's own does not answer: the
    /// network's backup while the wallet is on the default server, none when
    /// the user chose a server.
    static func standardBackupServers(network: BitcoinNetwork, server: String) -> [String] {
        guard WalletEngine.normalizedServerURL(server) == network.defaultServerURL,
              let backup = network.backupServerURL else { return [] }
        return [backup]
    }

    private let backupServers: (BitcoinNetwork, String) -> [String]
    /// The server being asked in the wallet's own server's place, after that
    /// one failed to answer. `nil` while the wallet's own is in use.
    private(set) var standInServer: String? {
        didSet { standInSince = standInServer == nil ? nil : Date() }
    }
    /// When the stand-in took over.
    private var standInSince: Date?
    /// How long a stand-in is kept before the wallet's own server is asked
    /// first again: one bad moment on the wallet's own server should not keep
    /// the wallet on the backup all session, above all when the backup is the
    /// one that later stalls.
    static var standInLifetime: TimeInterval = 5 * 60

    init(
        engine: WalletEngine = WalletEngine(),
        settingsStore: SettingsStore = .shared,
        defaults: UserDefaults = .standard,
        keychainService: KeychainService = KeychainService(),
        storeDirectory: URL = WalletManager.defaultStoreDirectory,
        backupServers: @escaping (BitcoinNetwork, String) -> [String] = WalletManager.standardBackupServers
    ) {
        self.backupServers = backupServers
        self.engine = engine
        self.settingsStore = settingsStore
        self.defaults = defaults
        self.keychainService = keychainService
        self.storeDirectory = storeDirectory
        let network = Self.launchNetwork(settingsStore: settingsStore)
        self.network = network
        PaymentNotifier.shared.network = network.rawValue
        self.serverURL = IntegrationTestConfig.serverURL
            ?? Self.validatedStoredServerURL(for: network, settingsStore: settingsStore)
    }

    private static func validatedStoredServerURL(for network: BitcoinNetwork, settingsStore: SettingsStore) -> String {
        guard network.allowsCustomServer, let stored = settingsStore.serverURL(network: network) else {
            return network.defaultServerURL
        }
        if case .allowed(let normalized, _) = ServerURLPolicy.validate(stored, network: network) {
            return normalized
        }
        return network.defaultServerURL
    }

    private static func launchNetwork(settingsStore: SettingsStore) -> BitcoinNetwork {
        if let override = IntegrationTestConfig.network { return override }
        let stored = BitcoinNetwork(rawValue: settingsStore.network) ?? .bitcoin
        return BitcoinNetwork.available.contains(stored) ? stored : .bitcoin
    }

    /// Initialize the wallet - call this from App.task
    func initialize() async {
        guard !hasInitialized, !isInitializing else { return }
        isInitializing = true
        defer { isInitializing = false }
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

    /// Retries initialization after returning to the foreground if a cold
    /// background launch ran while the device Keychain was locked.
    func retryInitializeIfNeeded() async {
        guard !isRuntimeReady, !hasInitialized else { return }
        await initialize()
    }

    private func loadWalletState() async {
        do {
            // Keychain I/O is synchronous. Read it away from the main actor so
            // the first frame is never held behind Security.framework.
            let keychain = keychainService
            let storedMnemonic = try await Task.detached(priority: .userInitiated) {
                try keychain.loadMnemonic()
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
        } catch KeychainError.loadFailed(errSecInteractionNotAllowed) {
            // Cold background launch while the device is locked: leave
            // initialization unlatched so foreground unlock retries cleanly.
            AppLogger.wallet.info("Wallet initialization deferred while device is locked")
            hasInitialized = false
            isRuntimeReady = false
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
    nonisolated static var defaultStoreDirectory: URL {
        FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("wallet", isDirectory: true)
    }

    func storeURL(for network: BitcoinNetwork) -> URL {
        storeDirectory.appendingPathComponent(network.databaseFilename)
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

    // MARK: - Vault disclaimer

    /// Whether this wallet has accepted the mainnet experimental-vault
    /// disclaimer. Stored under `wallet.` so deleting or replacing the wallet
    /// resets it.
    var hasAcceptedVaultDisclaimer: Bool {
        defaults.bool(forKey: StorageKeys.vaultDisclaimerAccepted)
    }

    /// True before the first mainnet move into the vault on this wallet.
    var requiresVaultDisclaimer: Bool {
        Self.requiresVaultDisclaimer(network: network, accepted: hasAcceptedVaultDisclaimer)
    }

    /// Mainnet only; Signet and Regtest skip the disclaimer.
    nonisolated static func requiresVaultDisclaimer(network: BitcoinNetwork, accepted: Bool) -> Bool {
        network == .bitcoin && !accepted
    }

    func acceptVaultDisclaimer() {
        guard !hasAcceptedVaultDisclaimer else { return }
        defaults.set(true, forKey: StorageKeys.vaultDisclaimerAccepted)
        objectWillChange.send()
    }

    private func openEngine(mnemonic: String, freshSeed: Bool) async throws {
        let session = walletSession
        let opened = try await engine.open(
            mnemonic: mnemonic,
            network: network,
            storage: .sqlite(storeURL(for: network)),
            serverURL: serverURL
        )
        // The wallet was moved to another network, replaced or deleted while
        // this one was being opened: what was opened is not shown.
        guard walletSession == session else { throw WalletError.notInitialized }
        if freshSeed {
            // A new seed has no history to look for.
            needsFullScan = false
        } else if opened.createdStore {
            needsFullScan = true
        }
        isScanningHistory = needsFullScan
            && IntegrationTestConfig.shouldSyncWithServer
            && opened.snapshot.transactions.isEmpty
        publish(opened.snapshot, announcingArrivals: false)
        // Ready before the first sync starts, so Receive never waits behind
        // a slow or unreachable server for an address it already knows.
        await loadReceiveAddress()
    }

    // MARK: - Wallet setup

    /// True when onboarding generated a fresh seed that has not yet been sealed
    /// or replaced by a restore.
    var hasPendingCreatedWallet: Bool {
        mnemonic != nil && defaults.bool(forKey: StorageKeys.createdDuringOnboarding)
    }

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

    /// Looks for the wallet's coins from scratch: a full scan that stops
    /// after 20 unused addresses in a row. Run after a restore, and by
    /// "Rescan wallet" in Settings. Throws when the server cannot be reached,
    /// and can be run again.
    func scanForFunds() async throws {
        guard mnemonic != nil else { throw WalletError.notInitialized }
        guard IntegrationTestConfig.shouldSyncWithServer else {
            needsFullScan = false
            return
        }
        let session = walletSession
        // A restore's own scan falls back to the backup server like any other.
        let snapshot: WalletSnapshot
        do {
            snapshot = try await askServer(scanning: true, session: session)
        } catch WalletError.serverUnreachable where walletSession == session {
            // A server that stalls for a moment should not end a restore:
            // the scan is tried once more, quietly, before anything is said.
            AppLogger.network.notice("[scan] trying the restore's scan once more")
            try await Task.sleep(for: Self.scanRetryPause)
            guard walletSession == session else { throw WalletError.notInitialized }
            snapshot = try await askServer(scanning: true, session: session)
        }
        guard walletSession == session else { throw WalletError.notInitialized }
        needsFullScan = false
        isScanningHistory = false
        isServerUnreachable = false
        publish(snapshot, announcingArrivals: false)
        // The scan may have found the first addresses already used.
        await loadReceiveAddress()
        blocksTask = Task { [weak self] in
            await self?.loadRecentBlocks(session: session)
        }
    }

    private func install(mnemonic phrase: String, freshSeed: Bool) async throws {
        let isReplacingDifferentSeed = mnemonic != nil && mnemonic != phrase
        endWalletSession()
        await engine.close()
        if isReplacingDifferentSeed {
            VaultManager.shared.clearAll()
            PaymentNotifier.shared.forgetAll()
        } else {
            VaultManager.shared.clearMemoryCache()
        }
        for network in BitcoinNetwork.allCases {
            await engine.deleteStore(at: storeURL(for: network))
        }
        forgetShrincsnet()
        clearWalletDefaults()
        resetPublishedWallet()

        try keychainService.saveMnemonic(phrase)
        mnemonic = phrase
        OnboardingCompletionState.setCompleted(false, defaults: defaults)
        if freshSeed {
            defaults.set(true, forKey: StorageKeys.createdDuringOnboarding)
            // The words were made here and have signed nowhere: their SHRINCS
            // key may keep a counter on this phone, for SHRINCSnet.
            await ShrincsKeys.registerFreshWords(phrase)
        }
        try await openEngine(mnemonic: phrase, freshSeed: freshSeed)
        isRuntimeReady = true
    }

    private func installSeededWallet() async throws {
        try await install(mnemonic: SeedPhrase.normalize(IntegrationTestConfig.seedMnemonic), freshSeed: false)
        needsFullScan = IntegrationTestConfig.shouldScanSeededWallet
        isScanningHistory = needsFullScan
            && IntegrationTestConfig.shouldSyncWithServer
            && transactions.isEmpty
        #if DEBUG
        if let sample = IntegrationTestConfig.sampleActivity {
            publish(CatalogSamples.snapshot(for: sample), announcingArrivals: false)
            isScanningHistory = false
            recentBlocks = CatalogSamples.blocks()
        }
        #endif
        completeOnboarding()
        isInitialized = true
    }

    func completeOnboarding() {
        defaults.removeObject(forKey: StorageKeys.createdDuringOnboarding)
        OnboardingCompletionState.setCompleted(true, defaults: defaults)
        needsOnboarding = false
        startSyncing()
    }

    /// Deletes the wallet from this device and returns to onboarding. Never
    /// waits for the server: closing the engine drops whatever it was asking.
    func deleteWallet() async throws {
        isLoading = true
        defer { isLoading = false }
        endWalletSession()
        await engine.close()
        try keychainService.deleteMnemonic()
        for network in BitcoinNetwork.allCases {
            await engine.deleteStore(at: storeURL(for: network))
        }
        forgetShrincsnet()
        clearWalletDefaults()
        VaultManager.shared.clearAll()
        PaymentNotifier.shared.forgetAll()
        mnemonic = nil
        if network.isSignet {
            network = .bitcoin
            settingsStore.network = BitcoinNetwork.bitcoin.rawValue
            serverURL = Self.validatedStoredServerURL(for: .bitcoin, settingsStore: settingsStore)
        }
        pinnedReceiveIndex = nil
        resetPublishedWallet()
        needsOnboarding = true
        isInitialized = true
        isRuntimeReady = true
    }

    /// What the phone keeps for the wallet on SHRINCSnet beside its store,
    /// gone with the wallet: its SHRINCS counters, and SHRINCSnet's readings
    /// of its payments.
    private func forgetShrincsnet() {
        ShrincsKeys.forgetCounters()
        ShrincsnetReadingStore.shared.forget()
    }

    /// The open wallet is going away. From here on nothing asked of the
    /// server on its behalf is published, and nothing waits for an answer it
    /// was still owed.
    private func endWalletSession() {
        walletSession += 1
        stopSyncing()
        syncTask = nil
        blocksTask?.cancel()
        blocksTask = nil
        // The engine opens on the wallet's own server again.
        standInServer = nil
    }

    /// Asks the server for the wallet's payments. When the wallet's own
    /// server does not answer and there is another to ask, that one is asked
    /// at once and kept until it fails in its turn, so one server's trouble
    /// is not the wallet's.
    private func askServer(scanning: Bool, session: Int) async throws -> WalletSnapshot {
        let own = serverURL
        await returnToOwnServerIfStandInIsOld(session: session)
        let asked = standInServer ?? own
        let started = Date()
        do {
            return try await scanning ? engine.fullScan() : engine.sync()
        } catch WalletError.serverUnreachable {
            logServerFailure(asked, scanning: scanning, since: started)
            guard walletSession == session, serverURL == own, let other = otherServer() else {
                throw WalletError.serverUnreachable
            }
            await engine.setServer(url: other)
            guard walletSession == session else { throw WalletError.serverUnreachable }
            // The user saved another server while this one was being
            // swapped. Theirs wins: put it back and give this round up.
            guard serverURL == own else {
                await engine.setServer(url: serverURL)
                throw WalletError.serverUnreachable
            }
            standInServer = WalletEngine.normalizedServerURL(other) == WalletEngine.normalizedServerURL(serverURL)
                ? nil : other
            let retried = Date()
            do {
                return try await scanning ? engine.fullScan() : engine.sync()
            } catch WalletError.serverUnreachable {
                logServerFailure(other, scanning: scanning, since: retried)
                throw WalletError.serverUnreachable
            }
        }
    }

    /// Past its lifetime, the stand-in gives way: the engine asks the
    /// wallet's own server first again. If that one still does not answer,
    /// the round falls over to the backup as before.
    private func returnToOwnServerIfStandInIsOld(session: Int, now: Date = Date()) async {
        guard standInServer != nil, let since = standInSince,
              now.timeIntervalSince(since) >= Self.standInLifetime else { return }
        let own = serverURL
        await engine.setServer(url: own)
        guard walletSession == session, serverURL == own else { return }
        standInServer = nil
    }

    /// How long a restore's scan waits before it is tried once more.
    static var scanRetryPause: Duration = .seconds(2)

    /// Which server failed, at what, and after how long: a request that timed
    /// out takes its full 15 seconds, a refused one fails at once. A public
    /// server is named; one the person chose for themselves never is.
    private func logServerFailure(_ server: String, scanning: Bool, since started: Date) {
        let seconds = Int(Date().timeIntervalSince(started).rounded())
        let normalized = WalletEngine.normalizedServerURL(server)
        let name = network.publicServers
            .first { WalletEngine.normalizedServerURL($0.url) == normalized }?.name ?? "own server"
        let message = "[server] \(name) (\(network.rawValue)) failed a \(scanning ? "full scan" : "sync") after \(seconds) s"
        AppLogger.network.error("\(message, privacy: .public)")
    }

    /// The server to try after the one in use failed: the stand-in when the
    /// wallet's own failed, the wallet's own when the stand-in did.
    private func otherServer() -> String? {
        if standInServer != nil { return serverURL }
        return backupServers(network, serverURL).first
    }

    private func resetPublishedWallet() {
        balance = 0
        transactions = []
        shrincs = nil
        recentBlocks = []
        usualWaits = [:]
        waitRates = nil
        hasLoadedTransactions = false
        receiveAddress = nil
        isServerUnreachable = false
        isScanningHistory = false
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
                if Date().timeIntervalSince(self.lastSyncAttempt) >= self.syncInterval {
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

    /// Asks the server about every address the wallet has handed out, then
    /// for its newest blocks. Callers arriving while a sync is under way wait
    /// for that one instead.
    func sync() async {
        await syncWallet()
        await blocksTask?.value
    }

    /// Pull to refresh: the same sync, over as soon as the balance and the
    /// payments are in. The newest blocks follow on their own, so the pull is
    /// not held for them.
    ///
    /// A sync only asks about the addresses this copy of the wallet has
    /// handed out. A payment to an address another copy handed out (the seed
    /// restored on a second phone, or in another app) is found by
    /// `scanForFunds()`, which Settings offers as "Rescan wallet". Looking
    /// from scratch on every pull took many times longer and kept every other
    /// question for the server waiting behind it.
    func refresh() async {
        await syncWallet()
    }

    private func syncWallet() async {
        guard isRuntimeReady, mnemonic != nil, IntegrationTestConfig.shouldSyncWithServer else { return }
        if let syncTask {
            await syncTask.value
            return
        }
        let session = walletSession
        let task = Task { [weak self] in
            guard let self else { return }
            self.lastSyncAttempt = Date()
            let scanning = self.needsFullScan
            if scanning && self.transactions.isEmpty && !self.isServerUnreachable {
                self.isScanningHistory = true
            }
            // Ask for the newest blocks alongside the sync so an empty wallet
            // does not wait behind a full scan or sync round.
            let standInBefore = self.standInServer
            let initialBlocks = Task { [weak self] () -> Bool in
                await self?.loadRecentBlocks(session: session) ?? false
            }
            self.blocksTask = Task { _ = await initialBlocks.value }
            do {
                #if DEBUG
                let startMsg = "[sync] start network=\(self.network.rawValue) scanning=\(scanning) addr=\(self.receiveAddress?.address ?? "nil")"
                AppLogger.network.notice("\(startMsg, privacy: .public)")
                print(startMsg)
                #endif
                let snapshot = try await self.askServer(scanning: scanning, session: session)
                guard self.walletSession == session else { return }
                if scanning { self.needsFullScan = false }
                #if DEBUG
                let pending = snapshot.transactions.filter { $0.status == .pending }.count
                let okMsg = "[sync] ok balance=\(snapshot.balance) txs=\(snapshot.transactions.count) pending=\(pending)"
                AppLogger.network.notice("\(okMsg, privacy: .public)")
                print(okMsg)
                #endif
                // A restore's history is not news: nothing in it is announced.
                self.isScanningHistory = false
                self.publish(snapshot, announcingArrivals: !scanning)
                self.isServerUnreachable = false
                // A scan may have found the first addresses already used.
                if scanning { await self.loadReceiveAddress() }
                // If askServer switched to another server, re-ask the active
                // server for its blocks in case the initial fetch hit the down one.
                if self.standInServer != standInBefore {
                    initialBlocks.cancel()
                    self.blocksTask = Task { [weak self] in
                        _ = await self?.loadRecentBlocks(session: session)
                    }
                }
            } catch {
                guard self.walletSession == session else { return }
                #if DEBUG
                let errMsg = "[sync] error=\(error.localizedDescription)"
                AppLogger.network.error("\(errMsg, privacy: .public)")
                print(errMsg)
                #endif
                self.isScanningHistory = false
                self.isServerUnreachable = true
            }
        }
        syncTask = task
        await task.value
        // A wallet opened since has a sync of its own to keep track of.
        if syncTask == task { syncTask = nil }
    }

    /// Publishes what the engine returned. The engine has already written it
    /// to disk.
    private func publish(_ snapshot: WalletSnapshot, announcingArrivals: Bool) {
        let previous = Dictionary(transactions.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        let wasLoaded = hasLoadedTransactions

        if balance != snapshot.balance { balance = snapshot.balance }
        if transactions != snapshot.transactions { transactions = snapshot.transactions }
        if shrincs != snapshot.shrincs { shrincs = snapshot.shrincs }
        if !hasLoadedTransactions { hasLoadedTransactions = true }

        // A payment found coming in is told, and so is each one waited on
        // that is now in a block. A move back from the vault is the wallet's
        // own bitcoin returning: it is never an arrival, so it plays no
        // received beat, haptic or announcement, and its notification is the
        // vault's own.
        let vaultMoves = VaultManager.shared
        PaymentNotifier.shared.walletDidSync(
            previous: previous,
            transactions: snapshot.transactions,
            announcing: announcingArrivals && wasLoaded,
            isOwnMove: { vaultMoves.isMove($0) }
        )

        guard announcingArrivals, wasLoaded else { return }
        // An incoming payment counts from its first confirmation.
        for transaction in snapshot.transactions
        where transaction.type == .incoming && transaction.status == .completed
            && previous[transaction.id]?.status != .completed
            && !vaultMoves.isMove(transaction.id) {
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
        let session = walletSession
        guard let address = try? await engine.receiveAddress(pinnedIndex: pinnedReceiveIndex),
              walletSession == session else { return }
        if address.index != pinnedReceiveIndex { pinnedReceiveIndex = nil }
        if receiveAddress != address { receiveAddress = address }
    }

    /// "Use new address": reveals the next address and shows it from now on.
    func useNewAddress() async {
        let session = walletSession
        guard let address = try? await engine.revealNewAddress(),
              walletSession == session else { return }
        pinnedReceiveIndex = address.index
        receiveAddress = address
    }

    /// Reserves a dedicated receive address for a vault move-back, marked used
    /// in the engine at once so Receive never hands it out.
    func reserveVaultReceiveAddress() async throws -> ReceiveAddress {
        let session = walletSession
        let reserved = try await engine.reserveReceiveAddress()
        if walletSession == session {
            await loadReceiveAddress()
        }
        return reserved
    }

    /// Re-marks a persisted vault move-back destination as used in the engine
    /// after an app restart, before its spend has been broadcast.
    func markVaultReceiveAddressUsed(_ address: String) async {
        let session = walletSession
        try? await engine.markReceiveAddressUsed(address)
        if walletSession == session, receiveAddress?.address == address {
            await loadReceiveAddress()
        }
    }

    /// The Receive tab's own check, every 10 seconds while it is on screen:
    /// asks the server about the shown address only.
    func pollReceiveAddress() async {
        guard let index = receiveAddress?.index, IntegrationTestConfig.shouldSyncWithServer else { return }
        let session = walletSession
        guard let snapshot = try? await engine.syncAddress(index: index),
              walletSession == session else { return }
        publish(snapshot, announcingArrivals: true)
    }

    // MARK: - Sending

    /// The fee rate for each speed, from the server's estimates. Throws when
    /// they cannot be loaded: the wallet never guesses a fee. When the active
    /// server has no estimates and the wallet is on the default server, the
    /// other server (backup or own) is asked once without disturbing sync's
    /// active server. A local Regtest, whose server has no estimates, uses
    /// fixed rates instead.
    func loadFeeRates() async throws -> FeeRates {
        // A UI-test launch never talks to a server.
        guard IntegrationTestConfig.shouldSyncWithServer else { throw WalletError.feesUnavailable }
        let session = walletSession
        let own = serverURL
        if let rates = await fetchFeeRates(from: nil) { return rates }
        guard walletSession == session, serverURL == own, let other = otherServer(),
              let rates = await fetchFeeRates(from: other) else {
            throw WalletError.feesUnavailable
        }
        return rates
    }

    private func fetchFeeRates(from overrideURL: String?) async -> FeeRates? {
        var estimates: [UInt16: Double] = [:]
        do {
            estimates = try await engine.feeEstimates(serverURL: overrideURL)
        } catch {
            guard network == .regtest else { return nil }
        }
        return FeeRates.select(from: estimates, network: network)
    }

    // MARK: - Blocks

    #if DEBUG
    /// Made-up blocks for the catalogue, which never asks a server.
    func showRecentBlocksForPreview(_ blocks: [ChainBlock]) {
        recentBlocks = blocks
    }

    /// A made-up balance and history for the catalogue, so a page that reads
    /// the wallet (History, a receipt) shows the data the catalogue picked.
    func showActivityForPreview(_ snapshot: WalletSnapshot) {
        publish(snapshot, announcingArrivals: false)
    }
    #endif

    /// Asks the server for its newest blocks. A failure keeps the ones known.
    @discardableResult
    private func loadRecentBlocks(session: Int) async -> Bool {
        guard let blocks = try? await engine.recentBlocks(), !blocks.isEmpty,
              walletSession == session else { return false }
        if recentBlocks != blocks { recentBlocks = blocks }
        return true
    }

    /// How long a payment this wallet made usually waits for its block,
    /// counted from `sentAt`. Read from the mempool: the payments paying more
    /// than it fill the coming blocks first, at the network's block time. If
    /// the mempool cannot be read, from its fee against the going rates
    /// instead: about ten minutes at the fast rate, an hour at the normal
    /// one, a day below that, with ten-minute blocks. `nil` when the fee or both readings are not known, as for a
    /// payment someone else made. Worked out once per payment, so its
    /// countdown never jumps.
    func usualWait(forTransaction txid: String, fee: UInt64, sentAt: Date) async -> TimeInterval? {
        if let known = usualWaits[txid] { return known }
        guard fee > 0,
              let size = try? await engine.virtualSize(ofTransaction: txid), size > 0 else { return nil }
        let feeRate = Double(fee) / Double(size)
        let wait: TimeInterval
        if let histogram = try? await engine.mempoolHistogram(), !histogram.bands.isEmpty {
            // The queue is as it stands now, so the wait runs from now: a
            // payment looked at an hour after it was sent is not an hour late.
            wait = max(0, Date().timeIntervalSince(sentAt)) + histogram.usualWait(feeRate: feeRate, blockInterval: network.blockInterval)
        } else {
            if waitRates.map({ Date().timeIntervalSince($0.at) > 600 }) ?? true,
               let rates = try? await loadFeeRates() {
                waitRates = (rates, Date())
            }
            guard let rates = waitRates?.rates else { return nil }
            wait = FeeRates.usualWait(feeRate: feeRate, rates: rates, blockInterval: network.blockInterval)
        }
        usualWaits[txid] = wait
        return wait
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
        let session = walletSession
        let fallback = otherServer()
        let outcome = try await engine.broadcast(id: send.id, fallbackServerURL: fallback)
        if let snapshot = try? await engine.snapshot(), walletSession == session {
            publish(snapshot, announcingArrivals: false)
        }
        if case .sent = outcome {
            // One notification: on its way now, in a block later.
            PaymentNotifier.shared.paymentSent(txid: send.txid, amount: send.amount, address: send.address)
        }
        Task { [weak self] in
            // A moment for the server to index what it just accepted.
            try? await Task.sleep(for: .seconds(2))
            await self?.sync()
        }
        return outcome
    }

    /// Broadcasts a signed vault spend, verifying the active network matches
    /// before and during broadcast, falling back to the backup server on
    /// transport ambiguity, and immediately publishing the admitted transaction.
    func broadcastVaultRaw(_ raw: Data, expectedNetwork: BitcoinNetwork) async throws -> BroadcastOutcome {
        guard network == expectedNetwork else { throw WalletError.notInitialized }
        let session = walletSession
        let fallback = otherServer()
        let outcome = try await engine.broadcastRaw(
            raw,
            expectedNetwork: expectedNetwork,
            fallbackServerURL: fallback
        )
        if case .sent = outcome,
           walletSession == session,
           network == expectedNetwork,
           let snapshot = try? await engine.snapshot(),
           walletSession == session {
            publish(snapshot, announcingArrivals: false)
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

    enum ServerUpdateResult: Equatable, Sendable {
        case saved
        case requiresHTTPS
        case unreachable
    }

    /// Checks a server and, if it satisfies the transport policy and answers
    /// for this network, switches to it. Nothing is saved on failure.
    func setServer(url: String) async -> ServerUpdateResult {
        guard network.allowsCustomServer else { return .unreachable }
        let normalized: String
        switch ServerURLPolicy.validate(url, network: network) {
        case .allowed(let valid, _):
            normalized = valid
        case .requiresHTTPS:
            return .requiresHTTPS
        case .invalid:
            return .unreachable
        }
        let session = walletSession
        guard await engine.canConnect(to: normalized), walletSession == session else { return .unreachable }
        await applyServer(normalized, stored: normalized == network.defaultServerURL ? nil : normalized)
        return .saved
    }

    /// "Use default": back to the network's own server.
    func useDefaultServer() async {
        await applyServer(network.defaultServerURL, stored: nil)
    }

    private func applyServer(_ url: String, stored: String?) async {
        settingsStore.setServerURL(stored, network: network)
        serverURL = url
        standInServer = nil
        await engine.setServer(url: url)
        await sync()
    }

    // MARK: - Network

    /// Moves the wallet to another network, with that network's own store and
    /// server. The seed stays the same. Offered in Settings in every build.
    ///
    /// Two choices made one straight after the other must end on the second.
    /// So the network is changed before anything is waited for: a second
    /// choice then sees the first, and the first, finding the wallet has
    /// moved on while it waited, stops without opening, showing or reporting
    /// anything.
    func setNetwork(_ newNetwork: BitcoinNetwork) async {
        guard newNetwork != network, BitcoinNetwork.available.contains(newNetwork),
              let mnemonic else { return }
        endWalletSession()
        let session = walletSession
        VaultManager.shared.clearMemoryCache()
        network = newNetwork
        settingsStore.network = newNetwork.rawValue
        serverURL = Self.validatedStoredServerURL(for: newNetwork, settingsStore: settingsStore)
        pinnedReceiveIndex = nil
        resetPublishedWallet()
        await engine.close()
        guard walletSession == session else { return }
        do {
            try await openEngine(mnemonic: mnemonic, freshSeed: false)
            guard walletSession == session else { return }
            startSyncing()
        } catch {
            guard walletSession == session else { return }
            errorMessage = error.userFacingWalletMessage
        }
    }
}

extension Notification.Name {
    /// An incoming payment got its first confirmation. `userInfo` carries
    /// "amount" (UInt64, satoshis) and "homeOwned" (Bool).
    static let walletPaymentReceived = Notification.Name("walletPaymentReceived")
}
