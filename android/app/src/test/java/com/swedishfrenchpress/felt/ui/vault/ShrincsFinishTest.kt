package com.swedishfrenchpress.felt.ui.vault

import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsPath
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultState
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultState.Stage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** The Liquid vault's finish: when "Move complete" shows and what it says, on Liquid Testnet. */
class ShrincsFinishTest {
    private val sats: (Long) -> String = { "%,d sat".format(Locale.getDefault(), it) }
    private val path = ShrincsPath.Stateful(1)
    private val base = ShrincsVaultState.testnetSample

    @Test
    fun aMoveOutFinishesOnceConfirmedAndThePictureHasSaidSo() {
        assertFalse(ShrincsFinish.reached(Stage.Confirming(path), answered = true, heldMoveIn = false))
        assertFalse(ShrincsFinish.reached(Stage.Confirmed(path), answered = false, heldMoveIn = false))
        assertTrue(ShrincsFinish.reached(Stage.Confirmed(path), answered = true, heldMoveIn = false))
    }

    @Test
    fun aMoveInFinishesOnceTheCoinsAreOnTheirWayAndKeepsItOnlyWhileWatched() {
        assertTrue(ShrincsFinish.reached(Stage.Funding, answered = true, heldMoveIn = false))
        // Locked: the finish stays only for a move in seen while the screen was open.
        assertTrue(ShrincsFinish.reached(Stage.Protected, answered = true, heldMoveIn = true))
        assertFalse(ShrincsFinish.reached(Stage.Protected, answered = true, heldMoveIn = false))
    }

    @Test
    fun nothingElseIsAFinish() {
        for (stage in listOf(Stage.Loading, Stage.Empty, Stage.Signing(path))) {
            assertFalse(stage.toString(), ShrincsFinish.reached(stage, answered = true, heldMoveIn = true))
        }
    }

    @Test
    fun thePadlockIsOpenForAMoveOutAndBrightOnceLanded() {
        assertTrue(ShrincsFinish.movingOut(Stage.Confirmed(path)))
        assertFalse(ShrincsFinish.movingOut(Stage.Funding))
        assertTrue(ShrincsFinish.landed(Stage.Confirmed(path)))
        assertTrue(ShrincsFinish.landed(Stage.Protected))
        assertFalse(ShrincsFinish.landed(Stage.Funding))
        // Only a move in can finish with something still on its way on Liquid Testnet.
        assertTrue(ShrincsFinish.stillOnItsWay(Stage.Funding))
        assertFalse(ShrincsFinish.stillOnItsWay(Stage.Confirmed(path)))
    }

    @Test
    fun aMoveOutSaysWhatCameBackAndItsBlock() {
        val words = ShrincsFinish.words(base.copy(stage = Stage.Confirmed(path), confirmedHeight = 2_738_390), sats)
        assertEquals("${sats(95_000)} back on Liquid Testnet", words.amountLine)
        assertEquals(
            "Nothing left for you to do. Liquid Testnet confirmed it in block ${"%,d".format(Locale.getDefault(), 2_738_390)}.",
            words.line,
        )
    }

    @Test
    fun aMoveInSaysItIsOnItsWayThenLocked() {
        val coming = ShrincsFinish.words(base.copy(stage = Stage.Funding, amountSats = 0), sats)
        assertEquals("On its way into the vault", coming.amountLine)
        assertEquals("Nothing left for you to do. It locks into the vault once the coins are in a Liquid block.", coming.line)
        val known = ShrincsFinish.words(base.copy(stage = Stage.Funding, amountSats = 100_000), sats)
        assertEquals("${sats(100_000)} on its way into the vault", known.amountLine)
        val locked = ShrincsFinish.words(base.copy(stage = Stage.Protected, amountSats = 100_000), sats)
        assertEquals("${sats(100_000)} locked in the vault", locked.amountLine)
        assertEquals("Nothing left for you to do. It is held by SHRINCS on Liquid Testnet.", locked.line)
    }

    @Test
    fun theWordsUseNoSeparatorsOrArrows() {
        val stages = listOf(Stage.Confirmed(path), Stage.Funding, Stage.Protected)
        for (stage in stages) {
            val words = ShrincsFinish.words(base.copy(stage = stage), sats)
            for (text in listOf(words.amountLine, words.line)) {
                assertFalse(text, text.any { it in "·•→←↗" })
            }
        }
    }

    // region Mainnet, through SideSwap

    private val mainnet = ShrincsVaultState.mainnetSample

    @Test
    fun aMoveOutOnMainnetFinishesAtItsLiquidBlockWhileSideSwapPays() {
        assertFalse(ShrincsFinish.reached(Stage.Confirming(path), answered = true, heldMoveIn = false, inLiquidBlockOnMainnet = false))
        assertTrue(ShrincsFinish.reached(Stage.Confirming(path), answered = false, heldMoveIn = false, inLiquidBlockOnMainnet = true))
        // Still on its way: worth telling when SideSwap pays.
        assertTrue(ShrincsFinish.stillOnItsWay(Stage.Confirming(path)))
        val words = ShrincsFinish.words(mainnet.copy(stage = Stage.Confirming(path)), sats, shownSats = 47_000)
        assertEquals("${sats(47_000)} on its way to your Bitcoin wallet", words.amountLine)
        assertEquals("Nothing left for you to do. SideSwap is sending your bitcoin, and felt will tell you when it lands.", words.line)
    }

    @Test
    fun aMoveOutOnMainnetEndsWithWhatSideSwapPaid() {
        val words = ShrincsFinish.words(mainnet.copy(stage = Stage.Confirmed(path), btcPayoutSats = 46_100), sats, shownSats = 47_000)
        assertEquals("${sats(46_100)} back in your Bitcoin wallet", words.amountLine)
        assertEquals("Nothing left for you to do. It is confirming on the Bitcoin network and will show in your balance shortly.", words.line)
    }

    @Test
    fun aMoveInOnMainnetWaitsForSideSwap() {
        val words = ShrincsFinish.words(mainnet.copy(stage = Stage.Funding, amountSats = 0), sats, comingInSats = 40_000)
        assertEquals("${sats(40_000)} on its way into the vault", words.amountLine)
        assertEquals("Nothing left for you to do. It locks into the vault once SideSwap sends it to Liquid.", words.line)
    }

    @Test
    fun theVaultsFactsOnMainnetSayTheSwapAndThePhone() {
        val titles = shrincsFacts(mainnet).map { it.title }
        assertEquals(
            listOf("Reusable vault address", "Two paths, one public key", "Automatic swap on Liquid Mainnet", "Each move is followed on this phone"),
            titles,
        )
        assertEquals(3, shrincsFacts(base).size)
        for (fact in shrincsFacts(mainnet)) assertFalse(fact.detail, (fact.title + fact.detail).any { it in "·•→←↗[]" })
    }

    // endregion
}
