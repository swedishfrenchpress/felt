package com.swedishfrenchpress.felt.ui.settings

import com.swedishfrenchpress.felt.Core.NPCState
import com.swedishfrenchpress.felt.Core.WalletStartupFailure
import com.swedishfrenchpress.felt.Core.WalletState
import org.junit.Assert.assertEquals
import org.junit.Test

class LightningAddressSetupStatusTest {
    @Test
    fun enabledAddressShowsProgressWhileWalletRuntimeIsStarting() {
        assertEquals(
            LightningAddressSetupStatus.SettingUp,
            lightningAddressSetupStatus(
                walletState = WalletState(isInitialized = true, isRuntimeReady = false),
                npcState = NPCState(isEnabled = true),
            ),
        )
    }

    @Test
    fun startupFailureOffersRecoveryInsteadOfIndefiniteProgress() {
        assertEquals(
            LightningAddressSetupStatus.NeedsRecovery,
            lightningAddressSetupStatus(
                walletState = WalletState(
                    isInitialized = true,
                    isRuntimeReady = false,
                    startupFailure = WalletStartupFailure("The saved wallet couldn't be opened."),
                ),
                npcState = NPCState(isEnabled = true),
            ),
        )
    }

    @Test
    fun missingAddressAfterRuntimeReadyOffersSetupRecovery() {
        assertEquals(
            LightningAddressSetupStatus.NeedsRecovery,
            lightningAddressSetupStatus(
                walletState = WalletState(isInitialized = true, isRuntimeReady = true),
                npcState = NPCState(isEnabled = true),
            ),
        )
    }

    @Test
    fun disabledFeatureKeepsNeutralEmptyState() {
        assertEquals(
            LightningAddressSetupStatus.Empty,
            lightningAddressSetupStatus(
                walletState = WalletState(isInitialized = true, isRuntimeReady = true),
                npcState = NPCState(isEnabled = false),
            ),
        )
    }
}
