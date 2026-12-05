package com.swedishfrenchpress.felt.App

import android.content.Context
import com.swedishfrenchpress.felt.Core.CDK.CdkWalletGatewayImpl
import com.swedishfrenchpress.felt.Core.CDK.WalletGateway
import com.swedishfrenchpress.felt.Core.Platform.AndroidSecureStorage
import com.swedishfrenchpress.felt.Core.Protocols.SecureStorage
import com.swedishfrenchpress.felt.Core.SettingsStore
import com.swedishfrenchpress.felt.Core.WalletStore
import com.swedishfrenchpress.felt.Core.PriceService
import com.swedishfrenchpress.felt.Core.AppLockManager
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.NPCService

/**
 * Runtime switches for work that is unrelated to an explicitly requested UI
 * action. Production retains every behavior; deterministic instrumentation
 * disables network listeners, telemetry and timer-driven maintenance.
 */
data class UiRuntimePolicy(
    val initializeTelemetry: Boolean = true,
    val startExternalListeners: Boolean = true,
    val runStartupMaintenance: Boolean = true,
    val startNwc: Boolean = true,
    val pollQuotesInForeground: Boolean = true,
    val allowCleartextLocalTestMints: Boolean = false,
    val useDeterministicCameraPermission: Boolean = false,
) {
    companion object {
        val Production = UiRuntimePolicy()
        val DeterministicTest = UiRuntimePolicy(
            initializeTelemetry = false,
            startExternalListeners = false,
            runStartupMaintenance = false,
            startNwc = false,
            pollQuotesInForeground = false,
            allowCleartextLocalTestMints = true,
            useDeterministicCameraPermission = true,
        )
    }
}

/**
 * Manual dependency-injection seam shared by production and instrumentation.
 *
 * Stores remain Android-backed by default. Test Orchestrator clears their
 * package data between tests, while fixtures can still supply named stores or
 * an in-memory gateway when a journey needs tighter control.
 */
data class AppContainerDependencies(
    val runtimePolicy: UiRuntimePolicy = UiRuntimePolicy.Production,
    val walletGateway: () -> WalletGateway = { CdkWalletGatewayImpl() },
    val secureStorage: (Context) -> SecureStorage = { AndroidSecureStorage(it) },
    val walletStore: (Context) -> WalletStore = { WalletStore(it) },
    val settingsStore: (Context) -> SettingsStore = { SettingsStore(it) },
    val priceService: (SettingsStore) -> PriceService = { PriceService(it) },
    val appLockManager: (Context, SettingsManager) -> AppLockManager = { context, settings ->
        AppLockManager(context, settings)
    },
    val npcService: (Context, SettingsManager) -> NPCService = { context, settings -> NPCService(context, settings) },
)
