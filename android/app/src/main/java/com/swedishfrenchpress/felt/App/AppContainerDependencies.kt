package com.swedishfrenchpress.felt.App

import android.content.Context
import java.io.File
import com.swedishfrenchpress.felt.Core.AppLockManager
import com.swedishfrenchpress.felt.Core.Bitcoin.BdkWalletEngine
import com.swedishfrenchpress.felt.Core.Bitcoin.WalletEngine
import com.swedishfrenchpress.felt.Core.Platform.AndroidSecureStorage
import com.swedishfrenchpress.felt.Core.PriceService
import com.swedishfrenchpress.felt.Core.Protocols.SecureStorage
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.SettingsStore
import com.swedishfrenchpress.felt.Core.Trezor.AndroidTrezorUsbConnector
import com.swedishfrenchpress.felt.Core.Trezor.TrezorVaultClient
import com.swedishfrenchpress.felt.Core.Trezor.TrezorVaultKeyProvider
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
        BdkWalletEngine(File(context.filesDir, BdkWalletEngine.DIRECTORY_NAME))
    },
    val secureStorage: (Context) -> SecureStorage = { AndroidSecureStorage(it) },
    val walletStore: (Context) -> WalletCache = { WalletStore(it) },
    val vaultStore: (Context) -> VaultRecordStore = { VaultStore(it) },
    val settingsStore: (Context) -> SettingsStore = { SettingsStore(it) },
    val priceService: (SettingsStore) -> PriceService = { PriceService(it) },
    val appLockManager: (Context, SettingsManager) -> AppLockManager = { context, settings ->
        AppLockManager(context, settings)
    },
    val trezorKeyProvider: (Context) -> TrezorVaultKeyProvider = { context ->
        TrezorVaultClient(AndroidTrezorUsbConnector(context))
    },
)
