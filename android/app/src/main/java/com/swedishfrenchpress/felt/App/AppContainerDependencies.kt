package com.swedishfrenchpress.felt.App

import android.content.Context
import java.io.File
import com.swedishfrenchpress.felt.BuildConfig
import com.swedishfrenchpress.felt.Core.AppLockManager
import com.swedishfrenchpress.felt.Core.Bitcoin.BdkWalletEngine
import com.swedishfrenchpress.felt.Core.Bitcoin.ShrincsKeys
import com.swedishfrenchpress.felt.Core.Bitcoin.WalletEngine
import com.swedishfrenchpress.felt.Core.Platform.AndroidSecureStorage
import com.swedishfrenchpress.felt.Core.PriceService
import com.swedishfrenchpress.felt.Core.Protocols.SecureStorage
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.SettingsStore
import com.swedishfrenchpress.felt.Core.Update.AndroidApkInstaller
import com.swedishfrenchpress.felt.Core.Update.AppUpdateManager
import com.swedishfrenchpress.felt.Core.Update.OkHttpAppUpdateTransport
import com.swedishfrenchpress.felt.Core.Vault.VaultRecordStore
import com.swedishfrenchpress.felt.Core.Vault.VaultStore
import com.swedishfrenchpress.felt.Core.WalletCache
import com.swedishfrenchpress.felt.Core.WalletStore

/**
 * Runtime switches for work that is unrelated to an explicitly requested UI
 * action. Production retains every behavior; deterministic instrumentation
 * turns off the sync schedule, the real camera, and motion that runs by
 * itself (the onboarding field draws one still frame).
 */
data class UiRuntimePolicy(
    val syncAutomatically: Boolean = true,
    val useDeterministicCameraPermission: Boolean = false,
    val ambientMotion: Boolean = true,
) {
    companion object {
        val Production = UiRuntimePolicy()
        val DeterministicTest = UiRuntimePolicy(
            syncAutomatically = false,
            useDeterministicCameraPermission = true,
            ambientMotion = false,
        )
    }
}

/**
 * Manual dependency-injection seam shared by production and instrumentation.
 *
 * Stores remain Android-backed by default. Test Orchestrator clears their
 * package data between tests, while fixtures can still supply named stores or
 * an in-memory wallet engine when a journey needs tighter control.
 */
data class AppContainerDependencies(
    val runtimePolicy: UiRuntimePolicy = UiRuntimePolicy.Production,
    val walletEngine: (Context) -> WalletEngine = { context ->
        BdkWalletEngine(
            directory = File(context.filesDir, BdkWalletEngine.DIRECTORY_NAME),
            // The SHRINCS counters, where Android's backup and device
            // transfer never copy them: a copied counter could sign twice
            // with the same one-time key.
            shrincsStateDirectory = File(context.noBackupFilesDir, ShrincsKeys.STATE_DIRECTORY_NAME),
        )
    },
    val secureStorage: (Context) -> SecureStorage = { AndroidSecureStorage(it) },
    val walletStore: (Context) -> WalletCache = { WalletStore(it) },
    val vaultStore: (Context) -> VaultRecordStore = { VaultStore(it) },
    val settingsStore: (Context) -> SettingsStore = { SettingsStore(it) },
    val priceService: (SettingsStore) -> PriceService = { PriceService(it) },
    val appLockManager: (Context, SettingsManager) -> AppLockManager = { context, settings ->
        AppLockManager(context, settings)
    },
    val appUpdateManager: (Context, SettingsStore, UiRuntimePolicy) -> AppUpdateManager = { context, settings, policy ->
        AppUpdateManager(
            settingsStore = settings,
            transport = OkHttpAppUpdateTransport(allowLoopbackHttp = BuildConfig.DEBUG),
            installer = AndroidApkInstaller(context),
            updatesDir = File(context.cacheDir, AppUpdateManager.DIRECTORY_NAME),
            manifestUrl = BuildConfig.UPDATE_MANIFEST_URL,
            currentVersionCode = BuildConfig.VERSION_CODE,
            checkAutomatically = policy.syncAutomatically,
        )
    },
)
