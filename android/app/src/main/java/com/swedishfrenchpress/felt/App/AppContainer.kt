package com.swedishfrenchpress.felt.App

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.material3.SnackbarHostState
import com.swedishfrenchpress.felt.BuildConfig
import com.swedishfrenchpress.felt.Core.DateDisplay
import com.swedishfrenchpress.felt.Core.DebugLaunch
import com.swedishfrenchpress.felt.Core.Navigation.NavigationManager
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultController
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.Vault.EspressoChecks
import com.swedishfrenchpress.felt.Core.Vault.EspressoStore
import com.swedishfrenchpress.felt.Core.Vault.VaultManager
import com.swedishfrenchpress.felt.Core.Vault.VaultMoveNotifier
import com.swedishfrenchpress.felt.Core.Vault.VaultMoveWatch
import com.swedishfrenchpress.felt.Core.WalletManager

class AppContainer(
    context: Context,
    dependencies: AppContainerDependencies = AppContainerDependencies(),
) {
    private val appContext = context.applicationContext
    val runtimePolicy = dependencies.runtimePolicy
    val secureStorage = dependencies.secureStorage(appContext)
    val walletStore = dependencies.walletStore(appContext)
    val settingsStore = dependencies.settingsStore(appContext)
    val settingsManager = SettingsManager(settingsStore)
    val appLockManager = dependencies.appLockManager(appContext, settingsManager)
    val navigationManager = NavigationManager()
    val snackbarHostState = SnackbarHostState()
    val walletManager = WalletManager(
        secureStorage = secureStorage,
        walletStore = walletStore,
        settingsManager = settingsManager,
        engine = dependencies.walletEngine(appContext),
        syncsAutomatically = runtimePolicy.syncAutomatically,
        // Only a debug build can be launched into a known state.
        allowsDebugLaunch = BuildConfig.DEBUG,
    )
    val priceService = dependencies.priceService(settingsStore)
    val appUpdateManager = dependencies.appUpdateManager(appContext, settingsStore, runtimePolicy)

    /**
     * What Espresso's public list says about the wallet's vaults, kept under
     * the wallet's data prefix so deleting the wallet deletes it.
     */
    val espressoChecks = EspressoChecks(store = EspressoStore.of(walletStore))

    /** The wallet's quantum vault. It follows the wallet from here on. */
    val vaultManager = VaultManager(
        wallet = walletManager,
        store = dependencies.vaultStore(appContext),
        espresso = espressoChecks,
    ).also { it.start() }

    /**
     * The Liquid SHRINCS vault: on Liquid mainnet for a wallet on Bitcoin,
     * moved in and out through SideSwap, and on Liquid Testnet for a test
     * network. Its leaf counter and SideSwap's open orders are kept apart
     * from the wallet's data: a one-time leaf must never be used twice, even
     * after a reset, and an order is the only way back to the bitcoin it carries.
     */
    val shrincsVault = ShrincsVaultController(
        prefs = appContext.getSharedPreferences("shrincs", Context.MODE_PRIVATE),
    ).also { it.attach(walletManager) }

    /** Tells the person when a vault move they left lands. Started by the application. */
    val vaultMoveNotifier = VaultMoveNotifier(
        vault = vaultManager,
        shrincs = shrincsVault,
        settings = settingsManager,
        deliver = VaultMoveNotifier.systemDelivery(appContext),
    )

    /**
     * Looks for a vault move landing while felt is off screen, through
     * WorkManager ([VaultMoveWorker]). Nothing runs by itself in UI tests.
     */
    val vaultMoveWatch = VaultMoveWatch(
        wallet = walletManager,
        vault = vaultManager,
        shrincs = shrincsVault,
        notifier = vaultMoveNotifier,
        schedule = VaultMoveWorker.Schedule(appContext),
        memory = VaultMoveWorker.Memory(appContext),
        enabled = runtimePolicy.syncAutomatically,
        // A screen opened after this look finds the wallet open already and
        // shows it on its first frame: the lock has to be in place by then
        // (CashuApp starts the same session once it shows the wallet).
        afterOpening = {
            val wallet = walletManager.state.value
            if (wallet.isInitialized && !wallet.needsOnboarding) appLockManager.startAuthenticatedSession()
        },
    )

    /** A debug launch waiting for the wallet to initialize. See [DebugLaunch]. */
    @Volatile
    private var pendingDebugLaunch: DebugLaunch? = null

    init {
        readPhoneClockFormat()
    }

    /**
     * Whether the phone shows a 24-hour clock, for every time the app writes.
     * Read on launch and on every return to the foreground, since it may have
     * been switched in Settings meanwhile.
     */
    fun readPhoneClockFormat() {
        DateDisplay.systemUses24HourClock = DateFormat.is24HourFormat(appContext)
    }

    /**
     * felt has left the screen, wherever the person was in it: called on the
     * app process's stop (see [FeltApplication]), not by one screen.
     */
    fun onAppEnteredBackground() {
        // The search stops once the phone sleeps: a checkpoint saved now lets
        // it go on later without losing what it has done (iOS `VaultManager`).
        vaultManager.pauseSearch()
        // A move on its way is looked at in the background until it lands.
        vaultMoveWatch.onAppEnteredBackground()
    }

    @Synchronized
    fun queueDebugLaunch(launch: DebugLaunch) {
        pendingDebugLaunch = launch
    }

    @Synchronized
    fun takeDebugLaunch(): DebugLaunch? = pendingDebugLaunch.also { pendingDebugLaunch = null }
}
