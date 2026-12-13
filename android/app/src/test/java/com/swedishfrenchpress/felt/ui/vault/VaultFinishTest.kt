package com.swedishfrenchpress.felt.ui.vault

import com.swedishfrenchpress.felt.Core.Vault.VaultManager
import com.swedishfrenchpress.felt.Core.Vault.VaultStatus
import com.swedishfrenchpress.felt.Core.Vault.VaultStatus.Stage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** The Bitcoin vault's finish: when it shows and what it says (iOS `VaultView`). */
class VaultFinishTest {
    private val sats: (Long) -> String = { "%,d sat".format(Locale.getDefault(), it) }

    private fun status(stage: Stage, outHeight: Long? = null) = VaultStatus(
        stage = stage,
        amount = 20_000L,
        fee = 2_122L,
        address = "bcrt1qvaultaddress",
        expectedTries = VaultManager.LEVEL.expectedTries,
        forgeryBits = VaultManager.LEVEL.forgeryBits,
        outHeight = outHeight,
    )

    @Test
    fun aMoveOutFinishesOnceTheSearchHasGivenTheScreenBack() {
        assertFalse(VaultFinish.reached(Stage.MovingOut, showsSearch = true, heldMoveIn = false))
        assertTrue(VaultFinish.reached(Stage.MovingOut, showsSearch = false, heldMoveIn = false))
        assertTrue(VaultFinish.reached(Stage.MovedOut, showsSearch = false, heldMoveIn = false))
    }

    @Test
    fun aMoveInFinishesOnceItIsSentAndKeepsItOnlyWhileWatched() {
        assertTrue(VaultFinish.reached(Stage.MovingIn, showsSearch = false, heldMoveIn = false))
        // Locked: the finish stays only for a move in seen while the screen was open.
        assertTrue(VaultFinish.reached(Stage.Protected, showsSearch = false, heldMoveIn = true))
        assertFalse(VaultFinish.reached(Stage.Protected, showsSearch = false, heldMoveIn = false))
    }

    @Test
    fun nothingElseIsAFinish() {
        for (stage in listOf(Stage.Opening(5L), Stage.Sending)) {
            assertFalse(stage.toString(), VaultFinish.reached(stage, showsSearch = false, heldMoveIn = true))
        }
    }

    @Test
    fun thePadlockIsOpenForAMoveOutAndBrightOnceLanded() {
        assertTrue(VaultFinish.movingOut(Stage.MovingOut))
        assertTrue(VaultFinish.movingOut(Stage.MovedOut))
        assertFalse(VaultFinish.movingOut(Stage.MovingIn))
        assertTrue(VaultFinish.landed(Stage.MovedOut))
        assertTrue(VaultFinish.landed(Stage.Protected))
        assertFalse(VaultFinish.landed(Stage.MovingOut))
        // Asked to notify only while something is still on its way.
        assertTrue(VaultFinish.stillOnItsWay(Stage.MovingOut))
        assertTrue(VaultFinish.stillOnItsWay(Stage.MovingIn))
        assertFalse(VaultFinish.stillOnItsWay(Stage.MovedOut))
    }

    @Test
    fun aMoveOutSaysWhatIsComingBackThenItsBlock() {
        val coming = VaultFinish.words(status(Stage.MovingOut), sats)
        assertEquals("${sats(17_878)} on its way to your wallet", coming.amountLine)
        assertEquals(
            "Nothing left for you to do. It is confirming on the Bitcoin network and will show in your balance shortly.",
            coming.line,
        )
        val back = VaultFinish.words(status(Stage.MovedOut, outHeight = 978_931L), sats)
        assertEquals("${sats(17_878)} back in your wallet", back.amountLine)
        assertEquals(
            "Nothing left for you to do. It is in block ${"%,d".format(Locale.getDefault(), 978_931L)}.",
            back.line,
        )
    }

    @Test
    fun aMoveInSaysItIsOnItsWayThenLocked() {
        val coming = VaultFinish.words(status(Stage.MovingIn), sats)
        assertEquals("${sats(20_000)} on its way into the vault", coming.amountLine)
        assertEquals("Nothing left for you to do. It locks in the vault once it is in a Bitcoin block.", coming.line)
        val locked = VaultFinish.words(status(Stage.Protected), sats)
        assertEquals("${sats(20_000)} locked in the vault", locked.amountLine)
        assertEquals("Nothing left for you to do. It is behind the vault's lock.", locked.line)
    }

    @Test
    fun aMoveIsCompleteOnlyOnceItIsInABlock() {
        assertEquals("Moving in", VaultFinish.words(status(Stage.MovingIn), sats).title)
        assertEquals("Move complete", VaultFinish.words(status(Stage.Protected), sats).title)
        assertEquals("Moving out", VaultFinish.words(status(Stage.MovingOut), sats).title)
        assertEquals("Move complete", VaultFinish.words(status(Stage.MovedOut, outHeight = 978_931L), sats).title)
    }

    @Test
    fun searchWaitsForBothFoundHoldAndBroadcastBeforeDismissing() {
        assertFalse(VaultFinish.dismissesSearch(showsSearch = true, foundHoldDone = false, stage = Stage.MovingOut))
        assertFalse(VaultFinish.dismissesSearch(showsSearch = true, foundHoldDone = true, stage = Stage.Sending))
        assertTrue(VaultFinish.dismissesSearch(showsSearch = true, foundHoldDone = true, stage = Stage.MovingOut))
        assertTrue(VaultFinish.dismissesSearch(showsSearch = true, foundHoldDone = true, stage = Stage.MovedOut))
        // Broadcast failure returns to protected so the error notice can be shown.
        assertTrue(VaultFinish.dismissesSearch(showsSearch = true, foundHoldDone = true, stage = Stage.Protected))
        assertFalse(VaultFinish.dismissesSearch(showsSearch = false, foundHoldDone = true, stage = Stage.MovingOut))
    }

    @Test
    fun vaultHidesBehindSearchOnceFound() {
        assertFalse(VaultFinish.hidesVaultBehindSearch(showsSearch = true, searchFound = false))
        assertTrue(VaultFinish.hidesVaultBehindSearch(showsSearch = true, searchFound = true))
        assertFalse(VaultFinish.hidesVaultBehindSearch(showsSearch = false, searchFound = true))
    }

    @Test
    fun theWordsUseNoSeparatorsOrArrows() {
        for (stage in listOf(Stage.MovingIn, Stage.Protected, Stage.MovingOut, Stage.MovedOut)) {
            val words = VaultFinish.words(status(stage, outHeight = 978_931L), sats)
            for (text in listOf(words.title, words.amountLine, words.line)) {
                assertFalse(text, text.any { it in "·•→←↗" })
            }
        }
    }
}
