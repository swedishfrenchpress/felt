import Foundation
import SwiftUI
import UIKit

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

    /// The Esplora server the wallet asks about its addresses (and public
    /// fee/block data when Private sync is active).
    @Published private(set) var serverURL: String

    /// How the wallet syncs on the current network: Server (default) or Private.
    @Published private(set) var syncBackend: SyncBackend

    /// Live Private sync status for the Wallet tab's status line.
    @Published private(set) var syncStatus: SyncStatus = .idle

    /// True while a restored wallet still owes its initial full historical scan.
    @Published private(set) var isLookingForFunds = false

    var isPrivateSync: Bool { syncBackend.isPrivate }

    var customPeerAddress: String {
        syncBackend.customPeer?.description ?? ""
    }

    var isUsingDefaultPeer: Bool {
        syncBackend.customPeer == nil
    }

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
    private let defaults: UserDefaults
    private let storeDirectory: URL
    private(set) var mnemonic: String?
    private var hasInitialized = false

    /// The address the Receive tab has on screen right now. A payment to it is
    /// confirmed there, so home does not buzz for it a second time.
    var watchedReceiveAddress: String?

    private var syncLoopTask: Task<Void, Never>?
    /// See `usualWait(forTransaction:fee:sentAt:)`.
    private var usualWaits: [String: TimeInterval] = [:]
    private var waitRates: (rates: FeeRates, at: Date)?
    private var syncTask: Task<Void, Never>?
    private var lastSyncAttempt: Date = .distantPast

    /// Counts every time the open wallet is deleted, replaced or moved to
    /// another network. The server can take half a minute to answer; what it
    /// says is published only if the wallet that asked is still the one open.
    private var walletSession = 0
    /// The `WalletEngine` session returned by `open(...)`, used to fence
    /// asynchronous `engine.events`.
    private var engineSession = 0
    private var engineEventsTask: Task<Void, Never>?
    private var suspendNetworkTask: Task<Void, Never>?
    private var lifecycleGeneration = 0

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
    private(set) var standInServer: String?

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
        self.serverURL = IntegrationTestConfig.serverURL
            ?? settingsStore.serverURL(network: network)
            ?? network.defaultServerURL
        self.syncBackend = settingsStore.syncBackend(network: network)
        startListeningToEngineEvents()
    }

    deinit {
        engineEventsTask?.cancel()
    }

    private func startListeningToEngineEvents() {
        let stream = engine.events
        engineEventsTask = Task { [weak self] in
            for await event in stream {
                guard let self else { return }
                await self.handleEngineEvent(event)
            }
        }
    }

    private func handleEngineEvent(_ event: EngineEvent) async {
        switch event {
        case .snapshot(let session, let snapshot, let reachedTip, let fromRecovery):
            guard session == engineSession, syncBackend.isPrivate else { return }
            if reachedTip {
                if needsFullScan { needsFullScan = false }
                lastTipAt = Date()
            }
            isServerUnreachable = false
            publish(snapshot, announcingArrivals: !fromRecovery)
            // Avoid hammering `/blocks` or backing up the event stream on
            // every 500-block intermediate recovery save.
            if reachedTip {
                await loadReceiveAddress()
                let currentWalletSession = walletSession
                // Never stall the single `engine.events` consumer on a 15-30 s
                // Esplora `/blocks` timeout.
                Task { [weak self] in
                    await self?.loadRecentBlocks(session: currentWalletSession)
                }
            }
        case .status(let session, let status):
            guard session == engineSession, syncBackend.isPrivate else { return }
            if syncStatus != status { syncStatus = status }
            if case .unreachable = status {
                isServerUnreachable = true
            } else if status == .upToDate || status == .idle {
                isServerUnreachable = false
            }
        }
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
            if isLookingForFunds != newValue { isLookingForFunds = newValue }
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

    private var walletBornAt: Date? {
        get { defaults.object(forKey: StorageKeys.bornAt) as? Date }
        set {
            if let newValue {
                defaults.set(newValue, forKey: StorageKeys.bornAt)
            } else {
                defaults.removeObject(forKey: StorageKeys.bornAt)
            }
        }
    }

    private var lastTipAt: Date? {
        get { defaults.object(forKey: StorageKeys.lastTipAt(network: network.rawValue)) as? Date }
        set {
            let key = StorageKeys.lastTipAt(network: network.rawValue)
            if let newValue {
                defaults.set(newValue, forKey: key)
            } else {
                defaults.removeObject(forKey: key)
            }
        }
    }

    private func openEngine(mnemonic: String, freshSeed: Bool) async throws {
        let opened = try await engine.open(
            mnemonic: mnemonic,
            network: network,
            storage: .sqlite(storeURL(for: network)),
            serverURL: serverURL,
            backend: syncBackend
        )
        engineSession = opened.session
        if freshSeed {
            // A new seed has no history to look for; record its creation date
            // so Private sync can anchor its birthday without scanning from 2017.
            walletBornAt = Date()
            needsFullScan = false
        } else if opened.createdStore, !(syncBackend.isPrivate && walletBornAt != nil) {
            // In Server mode every newly created store owes a full scan; in
            // Private mode a felt-created seed switching networks uses `bornAt`.
            needsFullScan = true
        }
        isLookingForFunds = needsFullScan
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
        let session = walletSession
        if syncBackend.isPrivate {
            // Under Private, start the recovery search and return once peers
            // connect; `needsFullScan` stays true until `events` reports tip.
            let snapshot = try await engine.catchUp(
                needsFullScan: true,
                bornAt: nil,
                lastTipAt: nil,
                timeoutSeconds: 15
            )
            guard walletSession == session else { throw WalletError.notInitialized }
            isServerUnreachable = false
            publish(snapshot, announcingArrivals: false)
            await loadReceiveAddress()
            return
        }
        // A restore's own scan falls back to the backup server like any other.
        let snapshot = try await askServer(scanning: true, session: session)
        guard walletSession == session else { throw WalletError.notInitialized }
        needsFullScan = false
        isServerUnreachable = false
        publish(snapshot, announcingArrivals: false)
        // The scan may have found the first addresses already used.
        await loadReceiveAddress()
    }

    private func install(mnemonic phrase: String, freshSeed: Bool) async throws {
        endWalletSession()
        await engine.close()
        for network in BitcoinNetwork.allCases {
            await engine.deleteStore(at: storeURL(for: network))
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
            recentBlocks = CatalogSamples.blocks()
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

    /// Deletes the wallet from this device and returns to onboarding. Never
    /// waits for the server: closing the engine drops whatever it was asking.
    func deleteWallet() async throws {
        isLoading = true
        defer { isLoading = false }
        endWalletSession()
        await engine.close()
        for network in BitcoinNetwork.allCases {
            await engine.deleteStore(at: storeURL(for: network))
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

    /// The open wallet is going away. From here on nothing asked of the
    /// server on its behalf is published, and nothing waits for an answer it
    /// was still owed.
    private func endWalletSession() {
        walletSession += 1
        engineSession = -1
        // Callers immediately `await engine.close()`, which tears down any
        // running peer link synchronously; do not spawn a detached suspend task
        // that could race with a newly opened recovery session.
        stopSyncing(suspendPeer: false)
        suspendNetworkTask?.cancel()
        suspendNetworkTask = nil
        syncTask = nil
        // The engine opens on the wallet's own server again.
        standInServer = nil
    }

    /// Asks the server for the wallet's payments (or catches up via Kyoto in
    /// Private mode). When the wallet's own server does not answer and there is
    /// another to ask, that one is asked at once and kept until it fails in its
    /// turn, so one server's trouble is not the wallet's.
    private func askServer(scanning: Bool, session: Int) async throws -> WalletSnapshot {
        if syncBackend.isPrivate {
            // Pull-to-refresh intentionally catches up (or reconnects) rather
            // than forcing a multi-hour historical filter rescan from SegWit
            // activation; a full rescan is available via Settings -> Restore.
            return try await engine.catchUp(
                needsFullScan: needsFullScan,
                bornAt: walletBornAt,
                lastTipAt: lastTipAt
            )
        }
        let own = serverURL
        do {
            return try await scanning ? engine.fullScan() : engine.sync()
        } catch WalletError.serverUnreachable {
            guard walletSession == session, !syncBackend.isPrivate, serverURL == own,
                  let other = otherServer() else {
                throw WalletError.serverUnreachable
            }
            await engine.setServer(url: other)
            guard walletSession == session, !syncBackend.isPrivate else {
                throw WalletError.serverUnreachable
            }
            // The user saved another server while this one was being
            // swapped. Theirs wins: put it back and give this round up.
            guard serverURL == own else {
                await engine.setServer(url: serverURL)
                throw WalletError.serverUnreachable
            }
            standInServer = WalletEngine.normalizedServerURL(other) == WalletEngine.normalizedServerURL(serverURL)
                ? nil : other
            return try await scanning ? engine.fullScan() : engine.sync()
        }
    }

    /// Runs a wallet-agnostic public read (`/fee-estimates`, `/blocks`, `/mempool`).
    /// Under Private mode, falls back to the network's backup server if the
    /// default server fails; under Server mode, leaves `standInServer` untouched
    /// so a public-read hiccup never moves address queries.
    private func askPublicServer<Answer>(
        session: Int,
        _ call: (WalletEngine) async throws -> Answer
    ) async throws -> Answer {
        do {
            return try await call(engine)
        } catch WalletError.serverUnreachable {
            guard syncBackend.isPrivate, walletSession == session,
                  let other = otherServer() else {
                throw WalletError.serverUnreachable
            }
            let own = serverURL
            await engine.setServer(url: other)
            guard walletSession == session else { throw WalletError.serverUnreachable }
            guard serverURL == own else {
                await engine.setServer(url: serverURL)
                throw WalletError.serverUnreachable
            }
            standInServer = WalletEngine.normalizedServerURL(other) == WalletEngine.normalizedServerURL(serverURL)
                ? nil : other
            return try await call(engine)
        }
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
        recentBlocks = []
        usualWaits = [:]
        waitRates = nil
        hasLoadedTransactions = false
        receiveAddress = nil
        isServerUnreachable = false
        syncStatus = .idle
        isLookingForFunds = false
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
        lifecycleGeneration += 1
        let pendingSuspend = suspendNetworkTask
        suspendNetworkTask = nil
        syncLoopTask = Task { [weak self] in
            // Wait for any in-flight background suspension to finish before
            // starting a fresh foreground sync so it cannot kill the new node.
            await pendingSuspend?.value
            guard !Task.isCancelled else { return }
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

    /// Stops the regular sync while the app is in the background, and shuts
    /// down any running Private peer node while keeping the wallet open.
    func stopSyncing() {
        stopSyncing(suspendPeer: true)
    }

    private func stopSyncing(suspendPeer: Bool) {
        lifecycleGeneration += 1
        let expectedGeneration = lifecycleGeneration
        syncLoopTask?.cancel()
        syncLoopTask = nil
        if syncBackend.isPrivate {
            syncTask?.cancel()
            syncTask = nil
            if suspendPeer {
                suspendNetworkTask = Task { [weak self] in
                    guard let self, self.lifecycleGeneration == expectedGeneration else { return }
                    await self.engine.suspendNetwork()
                }
            }
        }
    }

    /// Stops background sync loops and shuts down any running Private peer node
    /// after a background Live Activity refresh finishes, unless the app has
    /// returned to the foreground.
    func suspendNetworkForBackground() async {
        guard UIApplication.shared.applicationState == .background else { return }
        lifecycleGeneration += 1
        let expectedGeneration = lifecycleGeneration
        syncLoopTask?.cancel()
        syncLoopTask = nil
        syncTask?.cancel()
        syncTask = nil
        if syncBackend.isPrivate {
            let task = Task { [weak self] in
                guard let self, self.lifecycleGeneration == expectedGeneration else { return }
                await self.engine.suspendNetwork()
            }
            suspendNetworkTask = task
            await task.value
        }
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
        let session = walletSession
        let startingBackend = syncBackend
        let task = Task { [weak self] in
            guard let self else { return }
            self.lastSyncAttempt = Date()
            do {
                let owesFullScan = self.needsFullScan
                let scanning = owesFullScan || lookingFromScratch
                let snapshot = try await self.askServer(scanning: scanning, session: session)
                guard self.walletSession == session, self.syncBackend == startingBackend else { return }
                // Under Private sync, `needsFullScan` is cleared by `events`
                // only once the steady `.sync` session confirms tip.
                if owesFullScan, !self.syncBackend.isPrivate { self.needsFullScan = false }
                // A restore's history is not news: nothing in it is announced.
                self.publish(snapshot, announcingArrivals: !owesFullScan)
                self.isServerUnreachable = false
                // A scan may have found the first addresses already used.
                if scanning { await self.loadReceiveAddress() }
                await self.loadRecentBlocks(session: session)
            } catch {
                guard !Task.isCancelled, self.walletSession == session, self.syncBackend == startingBackend else { return }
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
        if !hasLoadedTransactions { hasLoadedTransactions = true }

        // The Live Activities follow what the wallet now knows: a payment
        // found coming in starts one, and every running one is brought up to date.
        // A move back from the vault is the wallet's own bitcoin returning:
        // it is never an arrival, so it starts no Live Activity and plays no
        // received beat, haptic or announcement.
        let vaultMoves = VaultManager.shared
        PaymentActivities.shared.walletDidSync(
            previous: previous,
            transactions: snapshot.transactions,
            tip: recentBlocks.first?.height,
            startingArrivals: announcingArrivals && wasLoaded,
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
        let rates: FeeRates
        if let primary = await fetchFeeRates(from: nil) {
            rates = primary
        } else if walletSession == session, serverURL == own, let other = otherServer(),
                  let fallback = await fetchFeeRates(from: other) {
            rates = fallback
        } else {
            throw WalletError.feesUnavailable
        }
        if syncBackend.isPrivate {
            let floor = await engine.minBroadcastFeerateSatPerVb()
            return SyncPlan.applyRelayFloor(to: rates, minRelaySatPerVb: floor)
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
    private func loadRecentBlocks(session: Int) async {
        guard let blocks = try? await askPublicServer(session: session, { try await $0.recentBlocks() }),
              !blocks.isEmpty,
              walletSession == session else { return }
        if recentBlocks != blocks { recentBlocks = blocks }
        // A new block is a new count on a payment's Live Activity, and may
        // be the one a waiting payment was due in.
        PaymentActivities.shared.blocks = blocks
        PaymentActivities.shared.update(transactions: transactions, tip: blocks.first?.height)
    }

    /// How long a payment this wallet made usually waits for its block,
    /// counted from `sentAt`. Read from the mempool: the payments paying more
    /// than it fill the coming blocks first, ten minutes a block. If the
    /// mempool cannot be read, from its fee against the going rates instead:
    /// about ten minutes at the fast rate, an hour at the normal one, a day
    /// below that. `nil` when the fee or both readings are not known, as for a
    /// payment someone else made. Worked out once per payment, so its
    /// countdown never jumps.
    func usualWait(forTransaction txid: String, fee: UInt64, sentAt: Date) async -> TimeInterval? {
        if let known = usualWaits[txid] { return known }
        guard fee > 0,
              let size = try? await engine.virtualSize(ofTransaction: txid), size > 0 else { return nil }
        let feeRate = Double(fee) / Double(size)
        let wait: TimeInterval
        if let histogram = try? await askPublicServer(session: walletSession, { try await $0.mempoolHistogram() }),
           !histogram.bands.isEmpty {
            // The queue is as it stands now, so the wait runs from now: a
            // payment looked at an hour after it was sent is not an hour late.
            wait = max(0, Date().timeIntervalSince(sentAt)) + histogram.usualWait(feeRate: feeRate)
        } else {
            if waitRates.map({ Date().timeIntervalSince($0.at) > 600 }) ?? true,
               let rates = try? await loadFeeRates() {
                waitRates = (rates, Date())
            }
            guard let rates = waitRates?.rates else { return nil }
            wait = FeeRates.usualWait(feeRate: feeRate, rates: rates)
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
        let outcome = try await engine.broadcast(id: send.id)
        let sentAt = Date()
        if let snapshot = try? await engine.snapshot(), walletSession == session {
            publish(snapshot, announcingArrivals: false)
        }
        if case .sent = outcome {
            // Follow it on the Lock Screen until six blocks are on it. The
            // usual wait is asked for first: it is what "in 6 min" counts down.
            Task { [weak self] in
                guard let self else { return }
                let wait = await self.usualWait(forTransaction: send.txid, fee: send.fee, sentAt: sentAt)
                guard self.walletSession == session else { return }
                PaymentActivities.shared.startSent(
                    txid: send.txid,
                    amount: send.amount,
                    address: send.address,
                    sentAt: sentAt,
                    expectedWait: wait,
                    transactions: self.transactions,
                    tip: self.recentBlocks.first?.height
                )
            }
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
        let session = walletSession
        guard await engine.canConnect(to: normalized), walletSession == session else { return false }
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
        standInServer = nil
        await engine.setServer(url: url)
        await sync()
    }

    // MARK: - Connection (Server / Private)

    /// Switches between Server and Private sync for the current network without
    /// closing the wallet or modifying its SQLite store.
    func setSyncMode(_ mode: SyncBackendMode) async {
        let newBackend: SyncBackend
        switch mode {
        case .server:
            newBackend = .server
        case .peers:
            let parsed = settingsStore.peerAddress(network: network)
                .flatMap { PeerAddress.parse($0, defaultPort: network.defaultPeerPort) }
            newBackend = .peers(parsed)
        }
        guard newBackend != syncBackend else { return }
        settingsStore.setSyncBackendMode(mode, network: network)
        await applyBackend(newBackend)
    }

    /// Verifies a custom Bitcoin node (`host` or `host:port`) on the current
    /// network and saves it for Private sync. Never overrides a later switch
    /// back to Server that happened while the check was in flight.
    func setCustomPeer(_ input: String) async -> PeerConnectionCheck {
        guard let parsed = PeerAddress.parse(input, defaultPort: network.defaultPeerPort) else {
            return .unreachable
        }
        let session = walletSession
        let result = await engine.canConnect(toPeer: parsed)
        guard result == .connected else { return result }
        guard !Task.isCancelled, walletSession == session, syncBackend.isPrivate else { return .unreachable }
        let stored: String? = (parsed == network.defaultPeer) ? nil : parsed.description
        let nextBackend: SyncBackend = .peers(stored == nil ? nil : parsed)
        settingsStore.setPeerAddress(stored, network: network)
        settingsStore.setSyncBackendMode(.peers, network: network)
        await applyBackend(nextBackend)
        return .connected
    }

    /// Clears any custom node and returns Private sync to the network's default
    /// peer discovery (DNS seeds on Bitcoin/Signet, `127.0.0.1:18444` on Regtest).
    func useDefaultPeer() async {
        settingsStore.setPeerAddress(nil, network: network)
        if syncBackend.isPrivate {
            await applyBackend(.peers(nil))
        }
    }

    private func applyBackend(_ newBackend: SyncBackend) async {
        // Supersede any in-flight sync from the previous mode so switching
        // takes effect immediately instead of joining the old mode's task.
        let session = walletSession
        syncTask?.cancel()
        syncTask = nil
        syncBackend = newBackend
        syncStatus = .idle
        isServerUnreachable = false
        await engine.setBackend(newBackend)
        guard walletSession == session,
              syncBackend == newBackend,
              UIApplication.shared.applicationState != .background else { return }
        await sync()
    }

    // MARK: - Network

    /// Moves the wallet to another network, with that network's own store and
    /// server. The seed stays the same. Offered in Settings in every build.
    func setNetwork(_ newNetwork: BitcoinNetwork) async {
        guard newNetwork != network, BitcoinNetwork.available.contains(newNetwork),
              let mnemonic else { return }
        endWalletSession()
        await engine.close()
        network = newNetwork
        settingsStore.network = newNetwork.rawValue
        serverURL = settingsStore.serverURL(network: newNetwork) ?? newNetwork.defaultServerURL
        syncBackend = settingsStore.syncBackend(network: newNetwork)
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
