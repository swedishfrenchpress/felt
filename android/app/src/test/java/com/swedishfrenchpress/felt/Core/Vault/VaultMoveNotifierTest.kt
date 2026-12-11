package com.swedishfrenchpress.felt.Core.Vault

import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsPath
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultState
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultState.Stage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the two vaults say when a move left in the background lands. */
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

    // region The Bitcoin vault

    private val address = "bcrt1qvaultaddress"

    private fun bitcoin(stage: VaultStatus.Stage, at: String = address) = VaultStatus(
        stage = stage,
        amount = 20_000L,
        fee = 2_122L,
        address = at,
        expectedTries = VaultManager.LEVEL.expectedTries,
        forgeryBits = VaultManager.LEVEL.forgeryBits,
    )

    private fun vault(status: VaultStatus?, used: Set<String> = emptySet()) =
        VaultState(status = status, address = status?.address ?: "bcrt1qnextvault", usedAddresses = used)

    @Test
    fun aBitcoinMoveOutInItsBlockIsBackInTheWallet() {
        val landing = VaultMoveNotifier.bitcoinLanding(
            bitcoin(VaultStatus.Stage.MovingOut),
            vault(bitcoin(VaultStatus.Stage.MovedOut)),
            sats,
            hideBalances = false,
        )
        assertEquals(VaultMoveNotifier.Landing("Back in your wallet", "17878 sat from the quantum vault is in a block."), landing)
    }

    @Test
    fun aBitcoinMoveOutLandsWhenTheUsedVaultMakesWayForTheNext() {
        // Left with Back to Home, the vault does not hold the result: once
        // the spend is in a block it is used up and the next vault shows.
        val landing = VaultMoveNotifier.bitcoinLanding(
            bitcoin(VaultStatus.Stage.MovingOut),
            vault(null, used = setOf(address)),
            sats,
            hideBalances = false,
        )
        assertEquals("Back in your wallet", landing?.title)
        assertEquals("17878 sat from the quantum vault is in a block.", landing?.body)
    }

    @Test
    fun aBitcoinMoveInInItsBlockIsLockedInTheVault() {
        val landing = VaultMoveNotifier.bitcoinLanding(
            bitcoin(VaultStatus.Stage.MovingIn),
            vault(bitcoin(VaultStatus.Stage.Protected)),
            sats,
            hideBalances = false,
        )
        assertEquals(VaultMoveNotifier.Landing("Locked in the vault", "20000 sat is behind the quantum vault's lock."), landing)
        val hidden = VaultMoveNotifier.bitcoinLanding(
            bitcoin(VaultStatus.Stage.MovingIn),
            vault(bitcoin(VaultStatus.Stage.Protected)),
            sats,
            hideBalances = true,
        )
        assertEquals("Your vault move has landed.", hidden?.body)
    }

    @Test
    fun nothingElseIsABitcoinLanding() {
        fun landing(last: VaultStatus?, now: VaultState) = VaultMoveNotifier.bitcoinLanding(last, now, sats, hideBalances = false)
        // The first state seen.
        assertNull(landing(null, vault(bitcoin(VaultStatus.Stage.MovedOut))))
        // A finished move cleared, and a move back starting.
        assertNull(landing(bitcoin(VaultStatus.Stage.MovedOut), vault(null, used = setOf(address))))
        assertNull(landing(bitcoin(VaultStatus.Stage.Protected), vault(bitcoin(VaultStatus.Stage.Opening(0L)))))
        // The wallet deleted or switched while bitcoin was on its way: nothing landed.
        assertNull(landing(bitcoin(VaultStatus.Stage.MovingOut), VaultState()))
        assertNull(landing(bitcoin(VaultStatus.Stage.MovingIn), VaultState()))
        // Another vault on screen is not this move landing.
        assertNull(landing(bitcoin(VaultStatus.Stage.MovingIn), vault(bitcoin(VaultStatus.Stage.Protected, at = "bcrt1qother"))))
    }

    // endregion
}
