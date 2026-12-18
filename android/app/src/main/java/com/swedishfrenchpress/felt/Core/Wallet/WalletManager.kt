package com.swedishfrenchpress.felt.Core

import com.swedishfrenchpress.felt.Core.Notifications.PaymentNotifier
import kotlinx.coroutines.plus
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.Bitcoin.FeeRates
import com.swedishfrenchpress.felt.Core.Bitcoin.FeeSpeed
import com.swedishfrenchpress.felt.Core.Bitcoin.PreparedSend
import com.swedishfrenchpress.felt.Core.Bitcoin.RawBroadcastOutcome
import com.swedishfrenchpress.felt.Core.Bitcoin.ScriptCoin
import com.swedishfrenchpress.felt.Core.Bitcoin.ReceiveAddress
import com.swedishfrenchpress.felt.Core.Bitcoin.SendDraft
import com.swedishfrenchpress.felt.Core.Bitcoin.SendOutcome
import com.swedishfrenchpress.felt.Core.Bitcoin.SendPreparation
import com.swedishfrenchpress.felt.Core.Bitcoin.ShrincsnetReadingStore
import com.swedishfrenchpress.felt.Core.Bitcoin.TransactionMapping
import com.swedishfrenchpress.felt.Core.Bitcoin.WalletEngine
import com.swedishfrenchpress.felt.Core.Bitcoin.WalletSnapshot
import com.swedishfrenchpress.felt.Core.Bitcoin.WalletSyncResult
import com.swedishfrenchpress.felt.Core.Protocols.SecureStorage
import com.swedishfrenchpress.felt.Core.Protocols.deleteMnemonic
import com.swedishfrenchpress.felt.Core.Protocols.hasMnemonic
import com.swedishfrenchpress.felt.Core.Protocols.loadMnemonic
import com.swedishfrenchpress.felt.Core.Protocols.saveMnemonic

/**
 * A known state to launch a debug build into, from the command line or a UI
 * test: which network, which server, and optionally which seed.
 */
data class DebugLaunch(
    val network: BitcoinNetwork? = null,
    val serverUrl: String? = null,
    /** Restores this seed and skips onboarding. */
    val mnemonic: String? = null,
    /** Deletes whatever wallet is on the device first. */
    val reset: Boolean = false,
    /** Shows a made-up balance and history over the wallet. See [SampleActivity]. */
    val sample: SampleActivity? = null,
)

/**
 * The wallet as the screens see it. It owns no Bitcoin logic of its own: the
 * [WalletEngine] does the work, and this class decides when to ask it, keeps
 * the state the screens observe, and applies the sync schedule in
 * PRODUCT.md's wallet rules.
 */
class WalletManager(
    private val secureStorage: SecureStorage,
    private val walletStore: WalletCache,
    private val settingsManager: SettingsManager,
    private val engine: WalletEngine,
    /** False in deterministic UI tests, which sync only when a test asks. */
    private val syncsAutomatically: Boolean = true,
    /** Whether [applyDebugLaunch] does anything. Only in a debug build. */
    private val allowsDebugLaunch: Boolean = false,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    /** The wait between timed syncs, in milliseconds; a test stands in for the clock. */
    private val waitBetweenSyncs: suspend (Long) -> Unit = { delay(it) },
    /** The pause before a restore's scan is tried once more; a test skips it. */
    private val pauseBeforeScanRetry: suspend () -> Unit = { delay(SCAN_RETRY_PAUSE_MS) },
    /** The pause between a payment going out and the sync that follows it; a test skips it. */
    private val pauseAfterSend: suspend () -> Unit = { delay(SYNC_AFTER_SEND_MS) },
    /**
     * The servers to ask when the wallet's own does not answer, given the
     * network and the server in use. See [standardBackupServers].
     */
    private val backupServers: (BitcoinNetwork, String) -> List<String> = ::standardBackupServers,
    /** Where the wallet's own background work runs; the main thread in the app. */
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    /**
     * SHRINCSnet's readings of the wallet's payments, kept for receipts and
     * deleted with the wallet. Null where nothing keeps them (tests).
     */
    val shrincsnetReadings: ShrincsnetReadingStore? = null,
) {
    private val exceptionHandler = CoroutineExceptionHandler { _, error ->
        AppLogger.wallet.error("Unhandled wallet coroutine error", error)
        update { copy(isLoading = false, errorMessage = error.message ?: error::class.simpleName) }
    }
    private val scope = scope + exceptionHandler
    private val mutableState = MutableStateFlow(
        WalletState(
            network = settingsManager.state.value.network,
            vaultDisclaimerAccepted = walletStore.vaultDisclaimerAccepted,
        ),
    )
    val state: StateFlow<WalletState> = mutableState.asStateFlow()
    private val mutableReceivedPayments = MutableSharedFlow<ReceivedPaymentEvent>(
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** Incoming payments as they confirm, for the home arrival. */
    val receivedPayments: SharedFlow<ReceivedPaymentEvent> = mutableReceivedPayments.asSharedFlow()

    /**
     * True for a payment into or out of one of the wallet's vaults. A move
     * back is the wallet's own bitcoin returning, so it is never announced
     * as received. Set by the vault's manager when it starts.
     */
    @Volatile
    var isOwnMove: (txid: String) -> Boolean = { false }

    /**
     * Told of each payment as the wallet learns of it, for its one
     * notification. Set by the app's container.
     */
    @Volatile
    var paymentNotifier: PaymentNotifier? = null

    /**
     * The address the Receive tab has on screen right now. A payment to it
     * is confirmed there, so Home does not buzz for it a second time.
     */
    @Volatile
    var watchedReceiveAddress: String? = null

    /** Serializes opening, replacing and deleting the wallet. */
    private val walletMutex = Mutex()

    /** One sync at a time; the timer skips its turn when one is running. */
    private val syncMutex = Mutex()
    private var syncLoopJob: Job? = null

    /**
     * The sync of the revealed addresses under way, if any. Whoever asks for
     * a sync of the same wallet while it runs waits for that one instead of
     * asking the server the same thing again (iOS `syncWallet`).
     */
    private val syncUnderWay = AtomicReference<SyncUnderWay?>(null)

    /**
     * A sync for the wallet [session] counts. [ended] completes true when it
     * ran to its end, false when it was called off first.
     */
    private class SyncUnderWay(val session: Int) {
        val ended = CompletableDeferred<Boolean>()
    }

    /** The newest blocks being asked for after the last sync. A pull does not wait for them. */
    @Volatile
    private var blocksLoad: Job? = null

    /**
     * Counts every time the open wallet is deleted, replaced or moved to
     * another network. The server can take half a minute to answer; what it
     * says is shown only if the wallet that asked is still the one open
     * (PRODUCT.md, Sync).
     */
    private val walletSession = AtomicInteger(0)

    /**
     * Held while a result is cached and shown, and while a wallet's data is
     * wiped, so an answer for a wallet that is going away is either finished
     * before the wipe or never started.
     */
    private val publishMutex = Mutex()

    /**
     * The server being asked in the wallet's own server's place, after that
     * one failed to answer. Null while the wallet's own is in use. The stored
     * server setting is never changed by this.
     */
    @Volatile
    internal var standInServer: String? = null
        private set(value) {
            field = value
            standInSinceMillis = if (value == null) null else nowMillis()
        }

    /** When the stand-in took over. */
    @Volatile
    private var standInSinceMillis: Long? = null

    /**
     * Debug builds only: a made-up balance and history are on screen. The
     * wallet is not synced over them and nothing made up is saved.
     */
    @Volatile
    private var showsSampleActivity = false

    suspend fun initialize() {
        walletMutex.withLock {
            if (mutableState.value.isRuntimeReady) return@withLock
            withContext(Dispatchers.IO) {
                // A wallet left on a network this build does not offer opens
                // on Bitcoin. The balance and history cached for it belong to
                // the network it left.
                if (settingsManager.leaveNetworkNotOffered()) forgetCachedWallet()
                val hasStoredWallet = secureStorage.hasMnemonic()
                // The last balance and history go on screen before the seed
                // is decrypted or the wallet's store is opened.
                if (hasStoredWallet) {
                    loadCachedState(needsOnboarding = !settingsManager.onboardingCompleted)
                } else {
                    update { copy(isInitialized = true, isLoading = false, needsOnboarding = true) }
                }
                runCatching {
                    if (hasStoredWallet) {
                        val mnemonic = checkNotNull(secureStorage.loadMnemonic()) {
                            "Stored wallet seed could not be decrypted."
                        }
                        openWallet(mnemonic)
                    }
                    update { copy(isRuntimeReady = true, errorMessage = null, startupFailure = null) }
                }.onFailure { error ->
                    AppLogger.wallet.error("Wallet runtime initialization failed", error)
                    val startupFailure = walletStartupFailure(hasStoredWallet)
                    update {
                        copy(
                            isInitialized = true,
                            isRuntimeReady = false,
                            isLoading = false,
                            errorMessage = startupFailure.message,
                            startupFailure = startupFailure,
                        )
                    }
                }
            }
        }
        // Arm the schedule from here as well: the process may already have
        // come to the foreground before the wallet was ready.
        startSyncLoop()
    }

    /**
     * Create Wallet, in onboarding. The new seed is saved and its wallet
     * opened the moment it is made, as on iOS, so every later Create in the
     * same onboarding shows the same twelve words: after Back, a switch to
     * dark mode or a relaunch, the person may already have written them
     * down. That lasts until the wallet is sealed, deleted, or replaced by
     * a restore.
     */
    suspend fun createWalletForOnboarding(): String = withLoadingResult {
        unsealedCreatedMnemonic() ?: run {
            val mnemonic = requireValidMnemonic(engine.generateMnemonic())
            installWallet(mnemonic, needsOnboarding = true, restoring = false)
            mnemonic
        }
    }

    /**
     * The seed an earlier Create saved, while onboarding has not been passed
     * and no restore has taken its place. A seed that cannot be read or is
     * not valid cannot be shown again, so Create makes a new one instead.
     */
    private suspend fun unsealedCreatedMnemonic(): String? {
        val stored = withContext(Dispatchers.IO) {
            if (settingsManager.onboardingCompleted ||
                settingsManager.walletRestoreIncomplete ||
                !secureStorage.hasMnemonic()
            ) {
                return@withContext null
            }
            runCatching { secureStorage.loadMnemonic() }
                .onFailure { AppLogger.wallet.error("The saved seed could not be read", it) }
                .getOrNull()
        } ?: return null
        val normalized = MnemonicInput.normalize(stored)
        return normalized.takeIf { MnemonicInput.hasSupportedWordCount(it) && engine.isValidMnemonic(it) }
    }

    /**
     * BIP39 checksum check, without installing anything. Seed entry asks
     * before committing to a restore, so a mistyped word lands on the review
     * grid rather than on an install failure.
     */
    suspend fun validateMnemonic(mnemonic: String): Boolean {
        val normalized = MnemonicInput.normalize(mnemonic)
        if (!MnemonicInput.hasSupportedWordCount(normalized)) return false
        return engine.isValidMnemonic(normalized)
    }

    /**
     * The hold to seal: makes sure the wallet of the words on screen is the
     * one installed. Create already saved and opened it, so this installs it
     * only when it is not the one open, for example after the saved wallet
     * failed to open at launch. A new wallet needs no scan.
     */
    suspend fun initializeNewWalletForOnboarding(mnemonic: String) {
        val normalized = requireValidMnemonic(mnemonic)
        if (mutableState.value.isRuntimeReady &&
            secureStorage.loadMnemonic() == normalized
        ) {
            return
        }
        withLoading { installWallet(normalized, needsOnboarding = true, restoring = false) }
    }

    /** True when a restore installed its seed and never finished its scan. */
    val hasUnfinishedRestore: Boolean
        get() = settingsManager.walletRestoreIncomplete &&
            secureStorage.hasMnemonic()

    /**
     * First half of a restore: install the seed. [WalletState.needsOnboarding]
     * is kept as it is, so first-launch onboarding stays on its restore faces
     * and Settings keeps the wallet shell. [scanRestoredWallet] and
     * [completeRestore] finish the job.
     */
    suspend fun initializeRestoredWallet(mnemonic: String) {
        val normalized = requireValidMnemonic(mnemonic)
        val keepOnboarding = mutableState.value.needsOnboarding
        withLoading {
            if (secureStorage.loadMnemonic() == normalized &&
                mutableState.value.isRuntimeReady
            ) {
                // The wallet on this phone already is this seed: keep its
                // store and look for anything it has missed.
                walletStore.pendingFullScanNetworks += mutableState.value.network.id
                settingsManager.walletRestoreIncomplete = true
            } else {
                installWallet(normalized, needsOnboarding = keepOnboarding, restoring = true)
            }
        }
    }

    /**
     * "Looking for your bitcoin": the full scan a restore owes. Throws when
     * the server cannot be reached, so the screen can offer Try Again.
     */
    suspend fun scanRestoredWallet() = scanForFunds()

    /**
     * Settings' Rescan wallet: the restore's full scan, without the words. It
     * finds what a sync cannot see, a payment to an address another copy of
     * this wallet handed out (the seed restored on a second phone, or in
     * another app). It runs in the wallet's own scope, so leaving the screen
     * that asked does not stop it. Throws when the server cannot be reached.
     */
    suspend fun rescanWallet() {
        if (showsSampleActivity) return
        check(isWalletOpen) { "The wallet is not open." }
        scope.async { scanForFunds() }.await()
    }

    /**
     * A scan of every address, tried once more when the server stalls. What
     * it finds is not news: nothing in it is announced.
     */
    private suspend fun scanForFunds() {
        val session = walletSession.get()
        val network = mutableState.value.network
        val result = syncMutex.withLock {
            try {
                askServer(session, scanning = true) { engine.fullScan() }
            } catch (error: Exception) {
                // Cancelled, or the wallet is closed or replaced: nothing to try again.
                if (error is IllegalStateException || session != walletSession.get()) throw error
                // A server that stalls for a moment should not end a restore:
                // the scan is tried once more, quietly, before anything is said.
                AppLogger.network.info("[scan] trying the restore's scan once more")
                pauseBeforeScanRetry()
                if (session != walletSession.get()) throw error
                askServer(session, scanning = true) { engine.fullScan() }
            }
        }
        ifStillOpen(session) {
            walletStore.pendingFullScanNetworks -= network.id
            show(result.snapshot, scanningHistory = false)
            update { copy(isOutOfDate = false, isScanningHistory = false) }
        }
        blocksLoad = scope.launch { loadRecentBlocks(session) }
    }

    /** The restore's scan is done: leave onboarding, if this was first launch. */
    suspend fun completeRestore() {
        completeOnboarding()
    }

    suspend fun completeOnboarding() {
        settingsManager.onboardingCompleted = true
        settingsManager.walletRestoreIncomplete = false
        update { copy(needsOnboarding = false) }
        startSyncLoop()
    }

    fun reportRestoreCompletionFailure() = update {
        copy(errorMessage = "Couldn't finish restore. Your recovered wallet is still available. Try again.")
    }

    /** Invoked after a wallet is deleted so vault records and memory caches clear too. */
    @Volatile
    var onWalletDeleted: (() -> Unit)? = null

    /** Invoked when a wallet is installed/re-scanned with the same seed so transient vault caches clear. */
    @Volatile
    var onWalletReplaced: (() -> Unit)? = null

    /** Invoked when a different seed replaces the current wallet so old vault records are wiped. */
    @Volatile
    var onWalletReplacedDifferentSeed: (() -> Unit)? = null

    /** Invoked when switching networks so active vault searches and old-network state cancel/clear at once. */
    @Volatile
    var onNetworkChanged: (() -> Unit)? = null

    /** Records that this wallet has accepted the mainnet experimental-vault disclaimer. */
    fun acceptVaultDisclaimer() {
        if (mutableState.value.vaultDisclaimerAccepted) return
        walletStore.vaultDisclaimerAccepted = true
        update { copy(vaultDisclaimerAccepted = true) }
    }

    /**
     * Deletes the wallet from this phone and returns to onboarding. Never
     * waits for the server: closing the engine drops whatever it was asking.
     */
    suspend fun deleteWallet() {
        withLoading {
            walletMutex.withLock {
                endWalletSession()
                engine.close()
                secureStorage.deleteMnemonic()
                engine.deleteStoredWallets()
                // SHRINCSnet's readings of its payments go with it.
                shrincsnetReadings?.forget()
                paymentNotifier?.forgetAll()
                onWalletDeleted?.invoke()
                usualWaits.clear()
                waitRates = null
                publishMutex.withLock {
                    walletStore.removeAllWalletData()
                    settingsManager.onboardingCompleted = false
                    settingsManager.walletRestoreIncomplete = false
                    val nextNetwork = if (mutableState.value.network.isSignet) {
                        settingsManager.setNetwork(BitcoinNetwork.Bitcoin)
                        BitcoinNetwork.Bitcoin
                    } else {
                        mutableState.value.network
                    }
                    update {
                        WalletState(
                            isInitialized = true,
                            isRuntimeReady = true,
                            needsOnboarding = true,
                            network = nextNetwork,
                        )
                    }
                }
            }
        }
    }

    /**
     * The open wallet is going away. From here on nothing asked of the
     * server on its behalf is shown or cached.
     */
    private fun endWalletSession() {
        walletSession.incrementAndGet()
        stopSyncLoop()
        // The engine opens on the wallet's own server again.
        standInServer = null
    }

    /**
     * Asks the server with [ask]. When the wallet's own server does not
     * answer and there is another to ask, that one is asked at once and kept
     * until it fails in its turn, so one server's trouble is not the
     * wallet's. Throws only when neither answered.
     */
    private suspend fun askServer(
        session: Int,
        scanning: Boolean = false,
        ask: suspend () -> WalletSyncResult,
    ): WalletSyncResult {
        returnToOwnServerIfStandInIsOld(session)
        val asked = standInServer ?: settingsManager.state.value.serverUrl
        val started = nowMillis()
        return try {
            ask()
        } catch (error: Exception) {
            // Cancelled, or the wallet is closed: that is not the server failing.
            if (error is IllegalStateException) throw error
            logServerFailure(asked, scanning, started)
            val own = settingsManager.state.value.serverUrl
            val other = otherServer() ?: throw error
            if (session != walletSession.get()) throw error
            engine.setServer(other)
            // Deleted, replaced, moved, or given another server while that was
            // done: the wallet as it is now asks for itself.
            if (session != walletSession.get() || settingsManager.state.value.serverUrl != own) throw error
            standInServer = other.takeUnless { it == own }
            val retried = nowMillis()
            try {
                ask()
            } catch (again: Exception) {
                if (again !is IllegalStateException) logServerFailure(other, scanning, retried)
                throw again
            }
        }
    }

    /**
     * Past its lifetime, the stand-in gives way: the engine asks the wallet's
     * own server first again (iOS `returnToOwnServerIfStandInIsOld`). One bad
     * moment on the wallet's own server should not keep the wallet on the
     * backup all session, above all when the backup is the one that later
     * stalls. If the wallet's own still does not answer, the round falls
     * over to the backup as before.
     */
    private suspend fun returnToOwnServerIfStandInIsOld(session: Int) {
        val since = standInSinceMillis ?: return
        if (standInServer == null || nowMillis() - since < standInLifetimeMillis) return
        val own = settingsManager.state.value.serverUrl
        engine.setServer(own)
        if (session != walletSession.get() || settingsManager.state.value.serverUrl != own) return
        standInServer = null
    }

    /**
     * Which server failed, at what, and after how long: a request that timed
     * out takes the full wait, a refused one fails at once. A public server is
     * named; one the person chose for themselves never is.
     */
    private fun logServerFailure(server: String, scanning: Boolean, startedMillis: Long) {
        val network = settingsManager.state.value.network
        val seconds = (nowMillis() - startedMillis + 500) / 1_000
        val name = network.publicServers.firstOrNull { it.url.trimEnd('/') == server.trimEnd('/') }?.name ?: "own server"
        val what = if (scanning) "full scan" else "sync"
        AppLogger.network.error("[server] $name (${network.id}) failed a $what after $seconds s")
    }

    /**
     * The server to try after the one in use failed: the backup when the
     * wallet's own failed, the wallet's own when the backup did.
     */
    private fun otherServer(): String? {
        val settings = settingsManager.state.value
        if (standInServer != null) return settings.serverUrl
        return backupServers(settings.network, settings.serverUrl).firstOrNull()
    }

    /**
     * Runs [block] only while the wallet that [session] counts is still the
     * one open, and keeps it from being wiped until [block] is done. Null
     * when that wallet has been deleted, replaced or moved since.
     */
    private suspend fun <T> ifStillOpen(session: Int, block: suspend () -> T): T? = publishMutex.withLock {
        if (session == walletSession.get()) block() else null
    }

    fun backupMnemonic(): String? = secureStorage.loadMnemonic()

    fun clearError() = update { copy(errorMessage = null, startupFailure = null) }

    // region Sync

    /**
     * Asks the server about every address the wallet has handed out, then
     * for its newest blocks, and waits for both. Called while a sync is
     * under way, it waits for that one instead.
     */
    suspend fun sync() {
        if (!isWalletOpen || showsSampleActivity) return
        syncOrJoin()
        blocksLoad?.join()
    }

    /**
     * Pull to refresh: the same sync, over as soon as the balance and the
     * payments are in. The newest blocks follow on their own, so the pull is
     * not held for them.
     *
     * A sync only asks about the addresses this copy of the wallet has handed
     * out. A payment to an address another copy handed out is found by
     * [rescanWallet], which Settings offers as Rescan wallet. Looking from
     * scratch on every pull took many times longer, and kept every other
     * question for the server waiting behind it.
     */
    suspend fun refresh() {
        if (!isWalletOpen || showsSampleActivity) return
        syncOrJoin()
    }

    /**
     * Runs a sync of the revealed addresses, or waits for the one under way.
     * With [skipWhenBusy] (the timer's turn) it does neither while the
     * server is busy with anything for the wallet: the next turn comes soon
     * enough.
     */
    private suspend fun syncOrJoin(skipWhenBusy: Boolean = false) {
        while (true) {
            val running = syncUnderWay.get()
            if (running != null) {
                if (skipWhenBusy) return
                // One for a wallet that has gone away tells this one nothing:
                // it ends as soon as that wallet closes, and then this asks.
                if (running.ended.await() && running.session == walletSession.get()) return
                // That one was called off before it ended, or was not this
                // wallet's: ask again.
                continue
            }
            val mine = SyncUnderWay(walletSession.get())
            if (!syncUnderWay.compareAndSet(null, mine)) continue
            var ended = false
            try {
                if (skipWhenBusy) {
                    if (!syncMutex.tryLock()) return
                    try {
                        syncNow()
                    } finally {
                        syncMutex.unlock()
                    }
                } else {
                    syncMutex.withLock { syncNow() }
                }
                ended = true
            } finally {
                syncUnderWay.compareAndSet(mine, null)
                mine.ended.complete(ended)
            }
            return
        }
    }

    /**
     * Whether the app is on screen, as the process's lifecycle says. The
     * schedule runs only then. Off screen Android gives the app no network,
     * so every try would fail at once, 15 seconds apart, and leave "Couldn't
     * reach the server" showing when the phone is picked up again; and a
     * schedule already running would put off the sync that coming back
     * should start.
     */
    @Volatile
    private var isOnScreen = false

    /**
     * The app came to the foreground: sync, then keep syncing at the pace
     * [syncIntervalMillis] gives for the wallet as it stands. A change that
     * calls for another pace starts the wait again at that pace.
     */
    fun onAppEnteredForeground() {
        isOnScreen = true
        startSyncLoop()
    }

    /**
     * Arms the schedule once the wallet is ready, if the app is on screen.
     * Called as the wallet opens too: the process may have come to the
     * foreground before the wallet was ready, or may have been started
     * while the phone was asleep, when the schedule waits for the screen.
     */
    private fun startSyncLoop() {
        if (!isOnScreen || !syncsAutomatically || !isWalletOpen || showsSampleActivity) return
        // Not before onboarding is passed, as on iOS: Create opens the new
        // wallet while its words are still on screen, and a restore's own
        // scan does the looking until then. Completing onboarding arms it.
        if (mutableState.value.needsOnboarding) return
        if (syncLoopJob?.isActive == true) return
        syncLoopJob = scope.launch {
            syncQuietly()
            state.map { syncIntervalMillis(it) }.distinctUntilChanged().collectLatest { interval ->
                while (true) {
                    waitBetweenSyncs(interval)
                    syncQuietly()
                }
            }
        }
    }

    fun onAppEnteredBackground() {
        isOnScreen = false
        stopSyncLoop()
    }

    /** The Receive tab's poll: a sync of the one address it is showing. */
    suspend fun pollReceiveAddress(index: Int) {
        if (!isWalletOpen || showsSampleActivity) return
        val session = walletSession.get()
        try {
            val result = syncMutex.withLock { engine.syncReceiveAddress(index) }
            ifStillOpen(session) { accept(result, announcing = true) }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            if (session == walletSession.get()) AppLogger.wallet.error("Receive address poll failed", error)
        }
    }

    private val isWalletOpen: Boolean
        get() = mutableState.value.let { it.isRuntimeReady && it.receiveAddress != null }

    /** A scheduled sync: skipped when one is already running. */
    private suspend fun syncQuietly() {
        if (!isWalletOpen || showsSampleActivity) return
        syncOrJoin(skipWhenBusy = true)
    }

    /**
     * Call with [syncMutex] held. A wallet that owes a full scan gets one; a
     * restore's history is not news, so nothing in it is announced. Every
     * result carries the next unused receive address with it. The newest
     * blocks are asked for alongside the sync so an empty wallet does not
     * wait behind it, and are not waited for here.
     */
    private suspend fun syncNow() {
        val session = walletSession.get()
        val network = mutableState.value.network
        val owesScan = network.id in walletStore.pendingFullScanNetworks
        if (owesScan && mutableState.value.transactions.isEmpty() && !mutableState.value.isOutOfDate) {
            update { copy(isScanningHistory = true) }
        }
        val standInBefore = standInServer
        val initialBlocks = scope.async { loadRecentBlocks(session) }
        blocksLoad = initialBlocks
        try {
            val result = askServer(session) {
                if (owesScan) engine.fullScan() else engine.sync()
            }
            ifStillOpen(session) {
                if (owesScan) walletStore.pendingFullScanNetworks -= network.id
                // A restore's history is not news.
                accept(result, announcing = !owesScan, scanningHistory = false)
                update { copy(isOutOfDate = false, isScanningHistory = false) }
            }
            // If askServer switched to another server, re-ask the active
            // server for its blocks in case the initial fetch hit the down one.
            if (standInServer != standInBefore) {
                initialBlocks.cancel()
                blocksLoad = scope.launch { loadRecentBlocks(session) }
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            // The wallet that asked is gone: there is nobody to tell.
            ifStillOpen(session) {
                AppLogger.wallet.error("Wallet sync failed", error)
                update { copy(isOutOfDate = true, isScanningHistory = false) }
            }
        }
    }

    /**
     * The engine has persisted this already; now the screens may know. Call
     * inside [ifStillOpen].
     */
    private suspend fun accept(
        result: WalletSyncResult,
        announcing: Boolean,
        scanningHistory: Boolean = mutableState.value.isScanningHistory,
    ) {
        show(result.snapshot, announcing, scanningHistory = scanningHistory)
        val watched = watchedReceiveAddress
        result.confirmedReceipts
            // A move back from the vault plays no arrival.
            .filterNot { isOwnMove(it.txid) }
            .forEach { receipt ->
                val address = mutableState.value.transactions.firstOrNull { it.id == receipt.txid }?.address
                mutableReceivedPayments.tryEmit(
                    ReceivedPaymentEvent(
                        amount = receipt.amountSats,
                        // A payment the Receive tab watched land was confirmed there.
                        homeOwned = address == null || address != watched,
                    ),
                )
            }
    }

    private fun stopSyncLoop() {
        syncLoopJob?.cancel()
        syncLoopJob = null
    }

    // endregion

    // region Receive

    /**
     * "Use new address": reveals the next address, and Receive shows it from
     * now on, across tabs and launches, until it is paid or replaced. Null
     * while 20 or more revealed addresses are unused.
     */
    suspend fun useNewReceiveAddress(): ReceiveAddress? {
        val session = walletSession.get()
        val network = mutableState.value.network
        val revealed = engine.revealNextReceiveAddress()
        if (revealed != null && session == walletSession.get()) {
            withContext(Dispatchers.IO) { walletStore.setPinnedReceiveIndex(network.id, revealed.index) }
        }
        publish(engine.snapshot(), session)
        return revealed
    }

    /**
     * The address Receive shows: the one "Use new address" gave while nobody
     * has paid it, otherwise the lowest unused one. A paid one is let go of.
     * Call off the main thread.
     */
    private fun receiveAddressToShow(snapshot: WalletSnapshot): ReceiveAddress {
        val network = mutableState.value.network.id
        val pinned = walletStore.pinnedReceiveIndex(network) ?: return snapshot.receiveAddress
        snapshot.unusedReceiveAddresses.firstOrNull { it.index == pinned }?.let { return it }
        walletStore.setPinnedReceiveIndex(network, null)
        return snapshot.receiveAddress
    }

    /**
     * Reserves a receive address for a vault move-back, marked used in the
     * engine at once so Receive never hands it out.
     */
    suspend fun reserveVaultReceiveAddress(): ReceiveAddress {
        val session = walletSession.get()
        val reserved = engine.reserveReceiveAddress()
        publish(engine.snapshot(), session)
        return reserved
    }

    /**
     * Re-marks a persisted vault move-back destination as used in the engine
     * after an app restart, before its spend has been broadcast. The wallet
     * may be closed or deleted while the vault looks: then there is nothing
     * to mark, and nothing changes.
     */
    suspend fun markVaultReceiveAddressUsed(address: String) {
        val session = walletSession.get()
        try {
            engine.markReceiveAddressUsed(address)
            if (mutableState.value.receiveAddress?.address == address) {
                publish(engine.snapshot(), session)
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: IllegalStateException) {
            // No wallet is open to mark it in.
        }
    }

    // endregion

    // region Send

    /**
     * Null when the estimates cannot be loaded: the app never guesses a fee.
     * When the active server has none and the wallet is on the default server,
     * the other server (backup or own) is asked once without disturbing sync's
     * active server.
     */
    suspend fun feeRates(): FeeRates? {
        val session = walletSession.get()
        val own = settingsManager.state.value.serverUrl
        fetchFeeRates(serverUrl = null)?.let { return it }
        if (session != walletSession.get() || settingsManager.state.value.serverUrl != own) return null
        val other = otherServer() ?: return null
        return fetchFeeRates(serverUrl = other)
    }

    private suspend fun fetchFeeRates(serverUrl: String?): FeeRates? = try {
        engine.feeRates(serverUrl)
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Exception) {
        AppLogger.wallet.error("Fee estimates could not be loaded", error)
        null
    }

    suspend fun prepareSend(draft: SendDraft, rates: FeeRates): Map<FeeSpeed, SendPreparation> =
        engine.prepareSend(draft, rates)

    /**
     * Signs and broadcasts once. A payment that went out is in the balance
     * and the history at once, and a sync follows two seconds later, once
     * the server has had a moment to take in what it just accepted. Once
     * started it runs to its end even if the screen that asked goes away, so
     * the wallet never loses track of a payment it made.
     */
    suspend fun send(prepared: PreparedSend): SendOutcome = withContext(NonCancellable) {
        val session = walletSession.get()
        val outcome = engine.send(prepared, fallbackServerUrl = otherServer())
        if (outcome is SendOutcome.Sent || outcome is SendOutcome.Unconfirmed) {
            // The wallet may be deleted in the very moment the payment
            // lands: then there is nothing left to show it in.
            ifStillOpen(session) { runCatching { engine.snapshot() }.getOrNull()?.let { show(it) } }
            // One notification: on its way now, in a block later.
            if (outcome is SendOutcome.Sent) {
                paymentNotifier?.paymentSent(outcome.txid, prepared.amountSats, prepared.address)
            }
            if (syncsAutomatically) {
                scope.launch {
                    pauseAfterSend()
                    if (session == walletSession.get()) sync()
                }
            }
        }
        outcome
    }

    // endregion

    // region Vault

    /**
     * A number for the wallet that is open now: it changes whenever that
     * wallet is deleted, replaced or moved to another network. What was asked
     * for one wallet is not shown for the next.
     */
    val session: Int
        get() = walletSession.get()

    /** See [WalletEngine.coinPaying]. Throws while no wallet is open. */
    suspend fun coinPaying(script: ByteArray): ScriptCoin? = engine.coinPaying(script)

    /** See [WalletEngine.p2wshCoins]. Throws while no wallet is open. */
    suspend fun p2wshCoins(): Map<String, ScriptCoin> = engine.p2wshCoins()

    /**
     * Asks the server for its newest blocks. A failure keeps the ones known.
     * Never throws: the blocks are a picture, not the wallet.
     */
    private suspend fun loadRecentBlocks(session: Int) {
        val blocks = try {
            engine.recentBlocks()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            return
        }
        if (blocks.isEmpty()) return
        ifStillOpen(session) {
            if (mutableState.value.recentBlocks != blocks) update { copy(recentBlocks = blocks) }
        }
    }

    private val usualWaits = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private var waitRates: Pair<FeeRates, Long>? = null

    /**
     * How long a payment this wallet made usually waits for its block, counted
     * from [sentAtMillis]. Read from the mempool: the payments paying more
     * than it fill the coming blocks first, at the network's block time. If
     * the mempool cannot be read, from its fee against the going rates
     * instead: about ten minutes at the fast rate, an hour at the normal one,
     * a day below that, with ten-minute blocks. Null when the fee or both
     * readings are not known, as for a payment someone else made. Worked out
     * once per payment, so its countdown never jumps.
     */
    suspend fun usualWaitMillis(txid: String, fee: Long, sentAtMillis: Long = nowMillis()): Long? {
        usualWaits[txid]?.let { return it }
        if (fee <= 0L) return null
        val size = transactionVirtualSize(txid)?.takeIf { it > 0L } ?: return null
        val feeRate = fee.toDouble() / size.toDouble()
        val blockInterval = mutableState.value.network.blockIntervalMillis
        val histogram = try {
            engine.mempoolHistogram()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            null
        }
        val wait = if (histogram != null && histogram.bands.isNotEmpty()) {
            // The queue is as it stands now, so the wait runs from now: a
            // payment looked at an hour after it was sent is not an hour late.
            (nowMillis() - sentAtMillis).coerceAtLeast(0L) + histogram.usualWaitMillis(feeRate, blockInterval)
        } else {
            val known = waitRates
            if (known == null || nowMillis() - known.second > USUAL_WAIT_RATES_MAX_AGE_MS) {
                feeRates()?.let { waitRates = it to nowMillis() }
            }
            val rates = waitRates?.first ?: return null
            rates.usualWaitMillis(fee, size, blockInterval)
        }
        usualWaits[txid] = wait
        return wait
    }

    /** See [WalletEngine.virtualSize]. Null when it cannot be told. */
    suspend fun transactionVirtualSize(txid: String): Long? = try {
        engine.virtualSize(txid)
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Exception) {
        null
    }

    /**
     * Hands the server a vault's spend. One the server took is in the history
     * at once, as a payment on its way in, and a sync follows. Once started
     * it runs to its end even if the screen that asked goes away.
     */
    suspend fun broadcastRaw(
        transaction: ByteArray,
        expectedNetwork: BitcoinNetwork? = null,
    ): RawBroadcastOutcome = withContext(NonCancellable) {
        if (expectedNetwork != null && mutableState.value.network != expectedNetwork) {
            throw com.swedishfrenchpress.felt.Core.Bitcoin.WalletClosedException()
        }
        val session = walletSession.get()
        val outcome = engine.broadcastRaw(
            transaction = transaction,
            expectedNetwork = expectedNetwork,
            fallbackServerUrl = otherServer(),
        )
        if (outcome is RawBroadcastOutcome.Sent) {
            ifStillOpen(session) { runCatching { engine.snapshot() }.getOrNull()?.let { show(it) } }
            if (syncsAutomatically) scope.launch { syncQuietly() }
        }
        outcome
    }

    // endregion

    // region Server and network

    enum class ServerUpdateResult {
        Saved,
        RequiresHttps,
        Unreachable,
    }

    /**
     * Points the wallet at [url], or back at the default for null. A custom
     * URL is validated against [com.swedishfrenchpress.felt.Core.Bitcoin.ServerUrlPolicy]
     * and checked before saving.
     */
    suspend fun updateServer(url: String?): ServerUpdateResult {
        val raw = url?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() }
        val network = settingsManager.state.value.network
        // SHRINCSnet has one server, its own, so there is nothing to choose.
        if (!network.allowsCustomServer) return ServerUpdateResult.Unreachable
        val custom = if (raw == null) {
            null
        } else {
            when (val check = com.swedishfrenchpress.felt.Core.Bitcoin.ServerUrlPolicy.validate(raw, network)) {
                is com.swedishfrenchpress.felt.Core.Bitcoin.ServerUrlValidation.Allowed -> check.normalized
                com.swedishfrenchpress.felt.Core.Bitcoin.ServerUrlValidation.RequiresHttps ->
                    return ServerUpdateResult.RequiresHttps
                com.swedishfrenchpress.felt.Core.Bitcoin.ServerUrlValidation.Invalid ->
                    return ServerUpdateResult.Unreachable
            }
        }
        val session = walletSession.get()
        if (custom != null && !engine.canReachServer(custom)) return ServerUpdateResult.Unreachable
        // The check can take a while. A wallet opened since, or the same one
        // on another network, has a server setting of its own.
        if (session != walletSession.get()) return ServerUpdateResult.Unreachable
        settingsManager.setServerUrl(custom)
        applyServer()
        return ServerUpdateResult.Saved
    }

    /**
     * Points the wallet at [url], or back at the default for null. A custom
     * URL is checked first and refused when invalid or unreachable.
     */
    suspend fun setServer(url: String?): Boolean = updateServer(url) == ServerUpdateResult.Saved

    /**
     * Moves the wallet to another network this build offers (Regtest only in
     * a debug build). The seed stays the same; each network has its own
     * store and its own server.
     */
    suspend fun setNetwork(network: BitcoinNetwork) {
        if (network == mutableState.value.network || network !in settingsManager.availableNetworks) return
        walletMutex.withLock {
            endWalletSession()
            onNetworkChanged?.invoke()
            usualWaits.clear()
            waitRates = null
            engine.close()
            publishMutex.withLock {
                settingsManager.setNetwork(network)
                // The cached balance and history belong to the network just left.
                forgetCachedWallet()
                update {
                    copy(
                        network = network,
                        balance = 0,
                        receiveAddress = null,
                        canUseNewAddress = false,
                        isOutOfDate = false,
                        isScanningHistory = false,
                        recentBlocks = emptyList(),
                        transactions = emptyList(),
                        transactionUpdateVersion = 0L,
                        shrincs = null,
                    )
                }
            }
            secureStorage.loadMnemonic()?.let { openWallet(it) }
        }
        startSyncLoop()
    }

    private suspend fun applyServer() {
        if (!isWalletOpen) return
        // The wallet is on its own server again, whatever stood in for it.
        standInServer = null
        engine.setServer(settingsManager.state.value.serverUrl)
        if (syncsAutomatically) scope.launch { syncQuietly() }
    }

    /** Debug builds only. See [DebugLaunch]. */
    suspend fun applyDebugLaunch(launch: DebugLaunch) {
        if (!allowsDebugLaunch) return
        if (launch.reset && secureStorage.hasMnemonic()) deleteWallet()
        launch.network?.let { setNetwork(it) }
        launch.serverUrl?.let { url ->
            settingsManager.setServerUrl(url.takeUnless { it.equals("default", ignoreCase = true) })
            applyServer()
        }
        launch.mnemonic?.let { mnemonic ->
            val normalized = MnemonicInput.normalize(mnemonic)
            if (secureStorage.loadMnemonic() != normalized) {
                withLoading { installWallet(requireValidMnemonic(normalized), needsOnboarding = false, restoring = true) }
            }
            // The scan it owes runs with the first sync, behind the wallet.
            completeOnboarding()
        }
        launch.sample?.let { showSampleActivity(it) }
    }

    /**
     * Puts a made-up balance and history on screen, over whatever wallet is
     * open. From here on the wallet is not synced, and nothing is cached, so
     * the next launch shows the real wallet again.
     */
    private suspend fun showSampleActivity(sample: SampleActivity) {
        showsSampleActivity = true
        stopSyncLoop()
        // Let a sync that is already under way finish before writing over it.
        syncMutex.withLock {
            val made = SampleActivityData.wallet(sample, nowMillis())
            update {
                copy(
                    balance = made.balanceSats,
                    isOutOfDate = false,
                    isScanningHistory = false,
                    recentBlocks = SampleActivityData.blocks(nowMillis()),
                ).withLoadedTransactions(TransactionMapping.sorted(made.transactions))
            }
        }
    }

    // endregion

    private suspend fun requireValidMnemonic(mnemonic: String): String {
        val normalized = MnemonicInput.normalize(mnemonic)
        require(MnemonicInput.hasSupportedWordCount(normalized)) {
            "Seed phrase must be ${MnemonicInput.supportedWordCountLabel} words."
        }
        require(engine.isValidMnemonic(normalized)) { "Invalid seed phrase." }
        return normalized
    }

    /**
     * Replaces whatever wallet is on the phone with [mnemonic]'s. Ordered so
     * that a process death at any step leaves a wallet that opens: a store
     * that no longer matches its seed is rebuilt from the chain.
     */
    private suspend fun installWallet(mnemonic: String, needsOnboarding: Boolean, restoring: Boolean) =
        walletMutex.withLock {
            val previousMnemonic = secureStorage.loadMnemonic()
            val replacingDifferentSeed = previousMnemonic != null && previousMnemonic != mnemonic
            endWalletSession()
            usualWaits.clear()
            waitRates = null
            update { copy(isRuntimeReady = false) }
            engine.close()
            if (replacingDifferentSeed) {
                (onWalletReplacedDifferentSeed ?: onWalletReplaced)?.invoke()
            } else {
                onWalletReplaced?.invoke()
            }
            engine.deleteStoredWallets()
            shrincsnetReadings?.forget()
            paymentNotifier?.forgetAll()
            publishMutex.withLock {
                walletStore.removeAllWalletData()
                // After Restore every network owes a full scan. After Create
                // the network it was made on does not, because the seed is
                // new; another network's store owes one when it is first
                // opened (see [openWallet]).
                walletStore.pendingFullScanNetworks =
                    if (restoring) BitcoinNetwork.entries.mapTo(HashSet()) { it.id } else emptySet()
                settingsManager.walletRestoreIncomplete = restoring
                settingsManager.onboardingCompleted = !needsOnboarding
                secureStorage.saveMnemonic(mnemonic)
                update {
                    WalletState(
                        isInitialized = true,
                        needsOnboarding = needsOnboarding,
                        isLoading = isLoading,
                        network = network,
                    )
                }
            }
            if (!restoring) {
                // The words were made here and have signed nowhere: their
                // SHRINCS key may keep a counter on this phone, for SHRINCSnet.
                engine.registerFreshSeed(mnemonic)
            }
            openWallet(mnemonic, freshSeed = !restoring)
            update { copy(isRuntimeReady = true) }
        }

    /**
     * Opens [mnemonic]'s wallet on the network in use. [freshSeed] is true
     * only as Create installs a seed it has just made.
     */
    private suspend fun openWallet(mnemonic: String, freshSeed: Boolean = false) {
        val session = walletSession.get()
        val settings = settingsManager.state.value
        val opened = engine.open(mnemonic, settings.network, settings.serverUrl)
        val owed = walletStore.pendingFullScanNetworks
        val nowOwed = fullScansOwedAfterOpening(
            owed = owed,
            network = settings.network,
            freshSeed = freshSeed,
            createdStore = opened.createdStore,
        )
        if (nowOwed != owed) walletStore.pendingFullScanNetworks = nowOwed
        val snapshot = engine.snapshot()
        val scanningNow = syncsAutomatically &&
            isOnScreen &&
            settings.network.id in nowOwed &&
            snapshot.transactions.isEmpty()
        publish(snapshot, session, scanningHistory = scanningNow)
    }

    /** Forgets the last balance and history shown, which belong to a network the wallet has left. */
    private fun forgetCachedWallet() {
        walletStore.balance = 0
        walletStore.saveTransactions(emptyList())
        walletStore.saveFirstSeen(emptyMap())
    }

    private fun loadCachedState(needsOnboarding: Boolean) {
        val transactions = walletStore.loadTransactions()
        update {
            copy(
                balance = walletStore.balance,
                isInitialized = true,
                isLoading = false,
                needsOnboarding = needsOnboarding,
                transactions = transactions,
                vaultDisclaimerAccepted = walletStore.vaultDisclaimerAccepted,
            )
        }
    }

    /**
     * Shows and caches [snapshot], unless the wallet [session] counts has
     * been deleted, replaced or moved since it was asked for.
     */
    private suspend fun publish(
        snapshot: WalletSnapshot,
        session: Int,
        scanningHistory: Boolean = mutableState.value.isScanningHistory,
    ) {
        ifStillOpen(session) { show(snapshot, scanningHistory = scanningHistory) }
    }

    /**
     * Turns the engine's snapshot into what the screens show, and caches it.
     * Call inside [ifStillOpen].
     */
    private suspend fun show(
        snapshot: WalletSnapshot,
        announcing: Boolean = false,
        scanningHistory: Boolean = mutableState.value.isScanningHistory,
    ) {
        if (showsSampleActivity) {
            // The made-up balance and history stay; only the address is real.
            val receive = withContext(Dispatchers.IO) { receiveAddressToShow(snapshot) }
            update {
                copy(
                    receiveAddress = receive,
                    canUseNewAddress = snapshot.canRevealReceiveAddress,
                )
            }
            return
        }
        val (receive, transactions) = withContext(Dispatchers.IO) {
            val receive = receiveAddressToShow(snapshot)
            val knownFirstSeen = walletStore.loadFirstSeen()
            val now = nowMillis()
            // When this phone first saw each transaction, so a payment keeps
            // its place in the list when it confirms.
            val firstSeen = snapshot.transactions.mapNotNull { transaction ->
                val seen = knownFirstSeen[transaction.txid]
                    ?: (transaction.lastSeenSeconds?.times(1000) ?: now).takeUnless { transaction.isConfirmed }
                seen?.let { transaction.txid to it }
            }.toMap()
            if (firstSeen != knownFirstSeen) walletStore.saveFirstSeen(firstSeen)
            val mapped = TransactionMapping.sorted(
                snapshot.transactions.map { TransactionMapping.walletTransaction(it, firstSeen[it.txid]) },
            )
            if (walletStore.balance != snapshot.balanceSats) walletStore.balance = snapshot.balanceSats
            if (mutableState.value.transactions != mapped) walletStore.saveTransactions(mapped)
            receive to mapped
        }
        val before = mutableState.value
        // One write, so the balance and the row that explains it land together.
        update {
            copy(
                balance = snapshot.balanceSats,
                receiveAddress = receive,
                canUseNewAddress = snapshot.canRevealReceiveAddress,
                isScanningHistory = scanningHistory,
                shrincs = snapshot.shrincs,
            ).withLoadedTransactions(transactions)
        }
        // A payment found coming in is told, and so is each one waited on
        // that is now in a block. The wallet's first look is not news.
        paymentNotifier?.walletDidSync(
            previous = before.transactions,
            transactions = transactions,
            announcing = announcing && before.transactionUpdateVersion != 0L,
            isOwnMove = isOwnMove,
        )
    }

    private suspend fun withLoading(block: suspend () -> Unit) {
        withLoadingResult { block() }
    }

    private suspend fun <T> withLoadingResult(block: suspend () -> T): T {
        update { copy(isLoading = true, errorMessage = null) }
        return try {
            block().also { update { copy(isLoading = false) } }
        } catch (cancellation: CancellationException) {
            update { copy(isLoading = false) }
            throw cancellation
        } catch (error: Throwable) {
            AppLogger.wallet.error("Wallet operation failed", error)
            update { copy(isLoading = false, errorMessage = error.message) }
            throw error
        }
    }

    private fun update(transform: WalletState.() -> WalletState) {
        mutableState.update { it.transform() }
    }

    internal val deletionAction by lazy {
        WalletDeletionAction(::launch, ::deleteWallet)
    }

    fun launch(block: suspend CoroutineScope.() -> Unit) {
        scope.launch { block() }
    }

    internal companion object {
        /** How long a stand-in server is kept before the wallet's own is asked first again. Changed by tests only. */
        @Volatile internal var standInLifetimeMillis = 5 * 60 * 1_000L

        /** How long a restore's scan waits before it is tried once more. */
        const val SCAN_RETRY_PAUSE_MS = 2_000L

        /** How long after a send its sync waits, for the server to take in what it just accepted. */
        const val SYNC_AFTER_SEND_MS = 2_000L

        /**
         * After a sync the server did not answer. Three minutes of "Couldn't
         * reach the server" is too long to leave someone waiting on a payment.
         */
        const val RETRY_SYNC_INTERVAL_MS = 15_000L

        /** While the wallet is waiting on something: a block, or its first payment. */
        const val WAITING_SYNC_INTERVAL_MS = 60_000L
        const val IDLE_SYNC_INTERVAL_MS = 180_000L

        /** The going rates a payment's usual wait is judged against are asked again after this. */
        const val USUAL_WAIT_RATES_MAX_AGE_MS = 600_000L

        /**
         * The servers to ask when the wallet's own does not answer: the
         * network's backup while the wallet is on the default server, none
         * when the user chose a server.
         */
        fun standardBackupServers(network: BitcoinNetwork, serverUrl: String): List<String> =
            listOfNotNull(network.backupServerUrl.takeIf { serverUrl.trim().trimEnd('/') == network.defaultServerUrl })

        /**
         * The networks that owe a full scan once [network]'s store has been
         * opened, as on iOS: a store opened for the first time, or made
         * again because it did not match, owes one, since its coins can be
         * found only by looking at every address. A seed made just now on
         * this network does not: it has no history to look for.
         */
        fun fullScansOwedAfterOpening(
            owed: Set<String>,
            network: BitcoinNetwork,
            freshSeed: Boolean,
            createdStore: Boolean,
        ): Set<String> = when {
            freshSeed -> owed - network.id
            createdStore -> owed + network.id
            else -> owed
        }

        /** How long to leave before the next timed sync, as the wallet stands (PRODUCT.md, Sync). */
        fun syncIntervalMillis(state: WalletState): Long = when {
            state.isOutOfDate -> RETRY_SYNC_INTERVAL_MS
            // A wallet with nothing in it yet is most likely waiting for its
            // first payment, so it looks as often as one waiting on a block.
            state.hasUnconfirmed || state.transactions.isEmpty() -> WAITING_SYNC_INTERVAL_MS
            else -> IDLE_SYNC_INTERVAL_MS
        }
    }
}
