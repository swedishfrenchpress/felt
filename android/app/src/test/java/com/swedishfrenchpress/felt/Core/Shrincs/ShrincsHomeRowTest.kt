package com.swedishfrenchpress.felt.Core.Shrincs

import com.swedishfrenchpress.felt.Core.Vault.VaultStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The Liquid vault on the Wallet tab's row, as on the iPhone: shown while it
 * holds or moves bitcoin, and not while it is empty.
 */
class ShrincsHomeRowTest {
    private fun row(stage: ShrincsVaultState.Stage, since: Long? = null) = ShrincsVaultSnapshot(
        state = ShrincsVaultState.testnetSample.copy(stage = stage),
        movingSinceMillis = since,
    ).homeRowStatus

    @Test
    fun anEmptyVaultHasNoRow() {
        assertNull(row(ShrincsVaultState.Stage.Loading))
        assertNull(row(ShrincsVaultState.Stage.Empty))
        assertNull(row(ShrincsVaultState.Stage.Confirmed(ShrincsPath.Stateful(1))))
    }

    @Test
    fun aProtectedVaultShowsWhatItHolds() {
        val status = row(ShrincsVaultState.Stage.Protected)!!
        assertEquals(VaultStatus.Stage.Protected, status.stage)
        assertEquals(100_000L, status.amount)
    }

    @Test
    fun bitcoinOnTheMoveShowsSinceItStarted() {
        val moving = row(ShrincsVaultState.Stage.Funding, since = 1_000L)!!
        assertEquals(VaultStatus.Stage.MovingIn, moving.stage)
        assertEquals(1_000L, moving.payment?.sentAtMillis)
        val back = row(ShrincsVaultState.Stage.Confirming(ShrincsPath.Stateful(1)), since = 2_000L)!!
        assertEquals(VaultStatus.Stage.MovingOut, back.stage)
        assertEquals(2_000L, back.payment?.sentAtMillis)
        assertEquals(ShrincsVaultState.testnetSample.spendTxid, back.spendId)
    }
}
