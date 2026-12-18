package com.swedishfrenchpress.felt.App

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.text.format.DateFormat
import java.io.File
import androidx.compose.material3.SnackbarHostState
import com.swedishfrenchpress.felt.BuildConfig
import com.swedishfrenchpress.felt.Core.Bitcoin.ShrincsnetReadingStore
import com.swedishfrenchpress.felt.Core.DateDisplay
import com.swedishfrenchpress.felt.Core.DebugLaunch
import com.swedishfrenchpress.felt.Core.Navigation.NavigationManager
import com.swedishfrenchpress.felt.Core.Notifications.PaymentNotifier
import com.swedishfrenchpress.felt.Core.Notifications.PaymentWatch
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.Vault.EspressoChecks
import com.swedishfrenchpress.felt.Core.Vault.EspressoStore
import com.swedishfrenchpress.felt.Core.Vault.VaultManager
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
        // SHRINCSnet's readings of the wallet's payments, in the app's
        // cache: they can be read again, and go with the wallet.
        shrincsnetReadings = ShrincsnetReadingStore(File(appContext.cacheDir, "shrincsnet-readings.json")),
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
        isThermallyCritical = { isDeviceThermallyCritical(appContext) },
    ).also { vault ->
        walletManager.onWalletDeleted = {
            vault.clearAll()
            navigationManager.consumeDeepLink()
        }
        walletManager.onWalletReplaced = { vault.clearMemoryCache() }
        walletManager.onWalletReplacedDifferentSeed = {
            vault.clearAll()
            navigationManager.consumeDeepLink()
        }
        walletManager.onNetworkChanged = { vault.clearMemoryCache() }
        vault.start()
    }

    /**
     * Looks for a waiting payment's block while felt is off screen, through
     * WorkManager ([PaymentWatchWorker]). Nothing runs by itself in UI tests.
     */
    private val paymentWatchSchedule = PaymentWatchWorker.Schedule(appContext)

    /** One notification per payment: on its way, then in a block. */
    val paymentNotifier = PaymentNotifier(
        settings = settingsManager,
        store = PaymentNotifier.preferencesStore(appContext),
        deliver = PaymentNotifier.systemDelivery(appContext),
        clearDelivered = PaymentNotifier.systemClear(appContext),
        onCleared = { if (runtimePolicy.syncAutomatically) paymentWatchSchedule.cancel() },
        isVaultAddress = { vaultManager.state.value.isNamedVault(it) },
        enabled = runtimePolicy.syncAutomatically,
    ).also { walletManager.paymentNotifier = it }

    val paymentWatch = PaymentWatch(
        wallet = walletManager,
        notifier = paymentNotifier,
        schedule = paymentWatchSchedule,
        enabled = runtimePolicy.syncAutomatically,
    )

    /** A debug launch waiting for the wallet to initialize. See [DebugLaunch]. */
    @Volatile
    private var pendingDebugLaunch: DebugLaunch? = null

    init {
        com.swedishfrenchpress.felt.Core.AppIconSwitcher.ensureOneEnabled(
            appContext,
            fallback = settingsManager.state.value.appIcon,
        )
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
        // A payment still waiting drops in as "on its way", and is looked
        // for in the background until it is in a block.
        paymentWatch.onAppEnteredBackground()
    }

    @Synchronized
    fun queueDebugLaunch(launch: DebugLaunch) {
        pendingDebugLaunch = launch
    }

    @Synchronized
    fun takeDebugLaunch(): DebugLaunch? = pendingDebugLaunch.also { pendingDebugLaunch = null }

    companion object {
        private fun isDeviceThermallyCritical(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
            val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
            return powerManager.currentThermalStatus >= PowerManager.THERMAL_STATUS_CRITICAL
        }
    }
}
