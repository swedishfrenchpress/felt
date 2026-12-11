package com.swedishfrenchpress.felt.ui.home

import com.swedishfrenchpress.felt.Core.WalletState
import com.swedishfrenchpress.felt.Core.walletStartupFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What Home says about a wallet that is not open yet (iOS `wallet-error-notice`). */
class HomeWalletOpeningTest {
    @Test
    fun aWalletStillOpeningIsBeingPrepared() {
        val opening = WalletState(isInitialized = true, needsOnboarding = false)
        assertEquals(HomeWalletOpening.Opening, opening.homeWalletOpening)
    }

    /** It was left on "Preparing wallet…" for good; now it says what broke, with Try Again. */
    @Test
    fun aWalletThatFailedToOpenSaysSoInsteadOfPreparingForever() {
        val failure = walletStartupFailure(hasStoredWallet = true)
        val failed = WalletState(
            isInitialized = true,
            needsOnboarding = false,
            isRuntimeReady = false,
            startupFailure = failure,
        )
        assertEquals(HomeWalletOpening.Failed(failure), failed.homeWalletOpening)
        assertEquals("Try Again", failure.recoveryActionLabel)
    }

    @Test
    fun anOpenWalletHasNothingToSay() {
        assertNull(WalletState(isInitialized = true, needsOnboarding = false, isRuntimeReady = true).homeWalletOpening)
        // A failure left over from before is not shown over an open wallet.
        assertNull(
            WalletState(
                isInitialized = true,
                isRuntimeReady = true,
                startupFailure = walletStartupFailure(hasStoredWallet = true),
            ).homeWalletOpening,
        )
    }
}
