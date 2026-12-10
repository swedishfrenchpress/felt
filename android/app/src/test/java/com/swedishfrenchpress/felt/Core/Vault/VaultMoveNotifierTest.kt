package com.swedishfrenchpress.felt.Core.Vault

import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsPath
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultState
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultState.Stage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the Liquid vault says when a move left in the background lands. */
class VaultMoveNotifierTest {
    private val sats: (Long) -> String = { "$it sat" }
    private val path = ShrincsPath.Stateful(1)
    private val base = ShrincsVaultState.testnetSample

    @Test
    fun aMoveOutLandingIsBackInTheWallet() {
        val landing = VaultMoveNotifier.landing(Stage.Confirming(path), base.copy(stage = Stage.Confirmed(path)), sats, hideBalances = false)
        assertEquals(VaultMoveNotifier.Landing("Back in your wallet", "95000 sat from the quantum vault is confirmed on Liquid Testnet."), landing)
    }

    @Test
    fun aMoveOutOnMainnetLandsWithSideSwapsPayout() {
        val paid = ShrincsVaultState.mainnetSample.copy(stage = Stage.Confirmed(path), btcPayoutSats = 46_100)
        val landing = VaultMoveNotifier.landing(Stage.Confirming(path), paid, sats, hideBalances = false)
        assertEquals(
            VaultMoveNotifier.Landing("Back in your wallet", "SideSwap sent 46100 sat from the quantum vault to your Bitcoin wallet."),
            landing,
        )
    }

    @Test
    fun aMoveInLandingIsLockedInTheVault() {
        val landing = VaultMoveNotifier.landing(Stage.Funding, base.copy(stage = Stage.Protected, amountSats = 100_000), sats, hideBalances = false)
        assertEquals(VaultMoveNotifier.Landing("Locked in the vault", "100000 sat is held by SHRINCS on Liquid Testnet."), landing)
    }

    @Test
    fun hiddenBalancesSayOnlyThatItLanded() {
        val landing = VaultMoveNotifier.landing(Stage.Funding, base.copy(stage = Stage.Protected), sats, hideBalances = true)
        assertEquals("Your vault move has landed.", landing?.body)
    }

    @Test
    fun nothingElseIsALanding() {
        // The first state seen, a Done back to protected, and a spend being signed say nothing.
        assertNull(VaultMoveNotifier.landing(null, base.copy(stage = Stage.Confirmed(path)), sats, hideBalances = false))
        assertNull(VaultMoveNotifier.landing(Stage.Confirmed(path), base.copy(stage = Stage.Empty), sats, hideBalances = false))
        assertNull(VaultMoveNotifier.landing(Stage.Protected, base.copy(stage = Stage.Signing(path)), sats, hideBalances = false))
    }
}
