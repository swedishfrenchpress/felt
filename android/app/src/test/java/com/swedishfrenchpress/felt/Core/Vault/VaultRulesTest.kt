package com.swedishfrenchpress.felt.Core.Vault

import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.Bitcoin.FeeRates
import com.swedishfrenchpress.felt.Core.Bitcoin.FeeSpeed
import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction
import com.swedishfrenchpress.felt.ui.vault.VaultExplainer
import com.swedishfrenchpress.felt.ui.vault.vaultLine
import com.swedishfrenchpress.felt.ui.vault.vaultStatusLine
import com.swedishfrenchpress.felt.vaultkit.VaultLevel
import java.util.Locale
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test

/**
 * The rules the vault's screens and the Send screens follow, with the words
 * they show: the iPhone app's (`VaultView`, `VaultScreen`, `SendView`), with
 * "your phone" where it says "your iPhone".
 */
class VaultRulesTest {
    private val formatter = AmountFormatter()
    private val sats: (Long) -> String = { formatter.formatWalletSats(it, useBitcoinSymbol = false) }

    private val address = "bcrt1qvaultaddress"
    private val other = "bcrt1qsomeoneelse"
    private val none = emptyList<WalletTransaction>()
    private val empty = VaultState(address = address, emptyAt = none)

    private fun status(stage: VaultStatus.Stage, fee: Long = 2_122L) = VaultStatus(
        stage = stage,
        amount = 20_000L,
        fee = fee,
        address = address,
        expectedTries = VaultManager.LEVEL.expectedTries,
        forgeryBits = VaultManager.LEVEL.forgeryBits,
    )

    private fun incoming(status: TransactionStatus) = WalletTransaction(
        id = "a".repeat(64),
        amount = 5_000L,
        type = TransactionType.Incoming,
        dateEpochMillis = 0L,
        status = status,
    )

    // region Send

    @Test
    fun anyoneElseIsPaidAsBefore() {
        val holding = empty.copy(status = status(VaultStatus.Stage.Protected), emptyAt = null)
        assertNull(VaultSendRule.note(holding, other, 1L, sats))
        assertTrue(VaultSendRule.allows(holding, other, 1L, none))
        assertTrue(VaultSendRule.allows(VaultState(), other, 1L, none))
        assertTrue(VaultSendRule.allows(empty, null, 1L, none))
    }

    @Test
    fun anEmptyVaultTakesTheLeastOrMore() {
        assertEquals("The vault takes 10,000 sat or more", VaultSendRule.note(empty, address, 9_999L, sats))
        assertFalse(VaultSendRule.allows(empty, address, 9_999L, none))
        assertNull(VaultSendRule.note(empty, address, 10_000L, sats))
        assertTrue(VaultSendRule.allows(empty, address, 10_000L, none))
        // Nothing typed yet: nothing to say.
        assertNull(VaultSendRule.note(empty, address, 0L, sats))
    }

    @Test
    fun theLeastFollowsTheFeeOfMovingBack() {
        val dear = empty.copy(feeEstimate = 5_000L)
        assertEquals(15_000L, dear.minimumAmount)
        assertEquals("The vault takes 15,000 sat or more", VaultSendRule.note(dear, address, 12_000L, sats))
        assertFalse(VaultSendRule.allows(dear, address, 12_000L, none))
    }

    @Test
    fun aVaultThatHoldsBitcoinTakesNoSecondPayment() {
        val holding = VaultState(address = address, status = status(VaultStatus.Stage.MovingIn))
        assertEquals(VaultSendRule.ALREADY_HOLDS, VaultSendRule.note(holding, address, 50_000L, sats))
        assertFalse(VaultSendRule.allows(holding, address, 50_000L, none))
    }

    @Test
    fun aVaultSeenUsedIsRefusedAndStillNamed() {
        val used = "bcrt1qusedvault"
        val moved = empty.copy(usedAddresses = setOf(used))
        assertEquals(VaultSendRule.ALREADY_USED, VaultSendRule.note(moved, used, 50_000L, sats))
        assertFalse(VaultSendRule.allows(moved, used, 50_000L, none))
        assertTrue(moved.isNamedVault(used))
        assertFalse(moved.isVault(used))
        assertTrue(VaultSendRule.allows(moved, other, 50_000L, none))
    }

    @Test
    fun nothingGoesInBeforeTheWalletsRecordsWereRead() {
        val unread = VaultState(address = address)
        assertFalse(VaultSendRule.allows(unread, address, 50_000L, none))
        assertNull(unread.addressForMovingIn)
        assertEquals(address, empty.addressForMovingIn)
    }

    // endregion

    // region The empty vault

    @Test
    fun aWalletWithEnoughMovesBitcoinIn() {
        assertEquals(VaultWay.MoveIn, VaultWay.of(10_000L, emptyList(), empty))
        // Not yet read: no button at all, rather than one that does nothing.
        assertEquals(VaultWay.Unknown, VaultWay.of(10_000L, emptyList(), VaultState(address = address)))
    }

    @Test
    fun enoughIsTheMinimumAndTheFeeOfMovingIn() {
        // 153 vB at 4 sat/vB: the fee Send would pay to move the minimum in.
        val known = empty.copy(moveInFee = 612L)
        assertEquals(10_612L, known.amountNeededToMoveIn)
        assertEquals(VaultWay.MoveIn, VaultWay.of(10_612L, emptyList(), known))
        // The minimum alone is not enough: Send could not pay the fee on top.
        assertEquals(
            VaultWay.NotEnough(VaultShortfall(least = 10_000L, held = 10_000L, moveInFee = 612L)),
            VaultWay.of(10_000L, emptyList(), known),
        )
    }

    @Test
    fun aWalletWithTooLittleIsToldWhatIsStillNeeded() {
        val known = empty.copy(moveInFee = 612L)
        val way = VaultWay.of(9_999L, listOf(incoming(TransactionStatus.Completed)), known)
        assertEquals(VaultWay.NotEnough(VaultShortfall(least = 10_000L, held = 9_999L, moveInFee = 612L)), way)
        assertEquals(613L, (way as VaultWay.NotEnough).shortfall.needed)
        // Before the fee rates are known, only the minimum counts.
        assertEquals(1L, VaultShortfall(least = 10_000L, held = 9_999L, moveInFee = null).needed)
        assertEquals(0L, VaultShortfall(least = 10_000L, held = 20_000L, moveInFee = 612L).needed)
    }

    @Test
    fun theMinimumFollowsTheCostOfMovingBack() {
        // Moving back would cost 4,000 sat, so the vault takes three times that.
        val dear = empty.copy(feeEstimate = 4_000L, moveInFee = 1_530L)
        assertEquals(12_000L, dear.minimumAmount)
        assertEquals(
            VaultWay.NotEnough(VaultShortfall(least = 12_000L, held = 12_000L, moveInFee = 1_530L)),
            VaultWay.of(12_000L, emptyList(), dear),
        )
    }

    @Test
    fun theFeeToMoveInIsTheNormalRateOnAPaymentOf153VirtualBytes() {
        fun rates(normalSatPerVb: Double) = FeeRates(
            mapOf(
                FeeSpeed.Fast to (normalSatPerVb * 2 * 250).toLong(),
                FeeSpeed.Normal to (normalSatPerVb * 250).toLong(),
                FeeSpeed.Slow to 250L,
            ),
        )
        assertEquals(612L, VaultManager.moveInFee(rates(4.0)))
        // 1.5 sat/vB on 153 vB is 229.5: rounded up to a whole satoshi.
        assertEquals(230L, VaultManager.moveInFee(rates(1.5)))
        // Never under 1 sat/vB.
        assertEquals(153L, VaultManager.moveInFee(FeeRates(FeeSpeed.entries.associateWith { 100L })))
    }

    @Test
    fun bitcoinOnItsWayIsWaitedFor() {
        assertEquals(
            VaultWay.Waiting("Your bitcoin is on its way. You can move it in once it is in a block."),
            VaultWay.of(0L, listOf(incoming(TransactionStatus.Pending)), empty),
        )
    }

    @Test
    fun theScreenLooksOftenOnlyWhileItWaitsOnTheNetwork() {
        fun waits(stage: VaultStatus.Stage?, balance: Long = 50_000L) = VaultWay.isWaitingOnTheNetwork(
            balance,
            empty.copy(status = stage?.let(::status)),
        )
        assertTrue(waits(VaultStatus.Stage.MovingIn))
        assertTrue(waits(VaultStatus.Stage.MovingOut))
        assertFalse(waits(VaultStatus.Stage.Protected))
        assertFalse(waits(VaultStatus.Stage.Opening(5L)))
        assertFalse(waits(VaultStatus.Stage.Sending))
        assertFalse(waits(VaultStatus.Stage.MovedOut))
        assertFalse(waits(null))
        assertTrue(waits(null, balance = 9_999L))
        // Short by the fee of moving in, it still waits for bitcoin to arrive.
        assertTrue(VaultWay.isWaitingOnTheNetwork(10_000L, empty.copy(moveInFee = 612L)))
    }

    // endregion

    // region The words on screen

    @Test
    fun theLineUnderTheAmount() {
        assertEquals("On its way into the vault", vaultLine(status(VaultStatus.Stage.MovingIn), sats, formatter))
        assertEquals("2,122 sat to move back", vaultLine(status(VaultStatus.Stage.Protected), sats, formatter))
        assertEquals("Protected", vaultLine(status(VaultStatus.Stage.Protected, fee = 0L), sats, formatter))
        // The tries are counted in the block card.
        assertEquals("2,122 sat to move back", vaultLine(status(VaultStatus.Stage.Opening(1_204_518L)), sats, formatter))
        assertEquals("Sending to the network", vaultLine(status(VaultStatus.Stage.Sending), sats, formatter))
        assertEquals(
            "17,878 sat on its way to your wallet",
            vaultLine(status(VaultStatus.Stage.MovingOut), sats, formatter),
        )
        assertEquals(
            "17,878 sat back in your wallet",
            vaultLine(status(VaultStatus.Stage.MovedOut), sats, formatter),
        )
    }

    @Test
    fun theRowOnTheWalletTab() {
        assertEquals("Empty", vaultStatusLine(null))
        assertEquals("Moving in", vaultStatusLine(status(VaultStatus.Stage.MovingIn)))
        assertEquals("Protected", vaultStatusLine(status(VaultStatus.Stage.Protected)))
        assertEquals("Opening", vaultStatusLine(status(VaultStatus.Stage.Opening(1L))))
        assertEquals("Opening", vaultStatusLine(status(VaultStatus.Stage.Sending)))
        assertEquals("Moving out", vaultStatusLine(status(VaultStatus.Stage.MovingOut)))
        assertEquals("Empty", vaultStatusLine(status(VaultStatus.Stage.MovedOut)))
    }

    @Test
    fun espressosExplorerOpensOnTheSpendOnceThereIsOne() {
        assertEquals("https://quantum.espressosys.com", VaultExplainer.publicListUrl(null))
        assertEquals("https://quantum.espressosys.com", VaultExplainer.publicListUrl(""))
        assertEquals("https://quantum.espressosys.com/#abc123", VaultExplainer.publicListUrl("abc123"))
        assertEquals("Espresso's public list of vault spends", VaultExplainer.publicListLabel(hasSpend = false))
        assertEquals("Your spend on Espresso's explorer", VaultExplainer.publicListLabel(hasSpend = true))
    }

    @Test
    fun numbersInWords() {
        assertEquals("about 14 million", VaultExplainer.triesText(14_500_000.0))
        assertEquals("about 3.7 billion", VaultExplainer.triesText(3_700_000_000.0))
        assertEquals("about 900 thousand", VaultExplainer.triesText(900_000.0))
        assertEquals("4.7 sextillion", VaultExplainer.oddsText(72.0))
        assertEquals("16 min late", VaultExplainer.lateText(16L))
        assertEquals("89 min late", VaultExplainer.lateText(89L))
        assertEquals("2 h late", VaultExplainer.lateText(120L))
    }

    @Test
    fun theSearchIsExplainedForAPhoneAtTheAppsLevel() {
        val words = VaultExplainer.facts(status(VaultStatus.Stage.Opening(0L)), sats)
        assertEquals("Your phone is searching", words.first().title)
        assertTrue(words.first().detail.contains("It takes about 3.7 billion tries on average."))
        assertTrue(words.last().detail.contains("Pause is safe"))
        val protected = VaultExplainer.facts(status(VaultStatus.Stage.Protected), sats)
        // Second, what no one can see until it is opened (as on iPhone).
        assertEquals("Hidden until you move it back", protected[1].title)
        assertEquals("It will cost about 2,122 sat", protected[3].title)
        val experimental = VaultExplainer.beforeFirstUse.last()
        assertEquals("Experimental (Level 80)", experimental.title)
        assertTrue(experimental.detail.contains("Espresso's default"))
        assertTrue(experimental.detail.contains("per try"))
        assertTrue(experimental.detail.contains("unaudited"))
        val out = VaultExplainer.facts(status(VaultStatus.Stage.MovingOut), sats)
        assertEquals(
            "It is waiting for a block. 17,878 sat will arrive in your wallet: what the vault held, less the 2,122 sat fee.",
            out.first().detail,
        )
        assertTrue(out[1].detail.contains("about one in 1.3 septillion for each try"))
        val everything = VaultStage.all.flatMap { VaultExplainer.facts(status(it), sats) } +
            VaultExplainer.beforeFirstUse +
            VaultExplainer.searchFacts(expectedTries = VaultLevel.LEVEL_80.expectedTries, coreCount = 8) +
            VaultExplainer.searchFacts(expectedTries = VaultLevel.LEVEL_80.expectedTries, coreCount = 1)
        assertFalse(everything.any { "iPhone" in it.title || "iPhone" in it.detail })
    }

    @Test
    fun searchFactsExplainBoardsCoresAndPauseSafety() {
        val expected = VaultExplainer.triesText(VaultLevel.LEVEL_80.expectedTries)
        val plural = VaultExplainer.searchFacts(expectedTries = VaultLevel.LEVEL_80.expectedTries, coreCount = 8)
        assertEquals(4, plural.size)
        assertTrue(plural[0].detail.contains("79 secrets"))
        assertEquals("The 256-square ledger", plural[1].title)
        assertTrue(plural[1].detail.contains("$expected tries"))
        assertEquals("8 cores working together", plural[2].title)
        assertTrue(plural[2].detail.contains("in parallel"))
        assertTrue(plural[3].detail.contains("Pause is safe"))
        for (fact in plural) {
            assertFalse("·" in fact.title || "•" in fact.title)
            assertFalse("·" in fact.detail || "•" in fact.detail)
        }

        val singular = VaultExplainer.searchFacts(expectedTries = VaultLevel.LEVEL_80.expectedTries, coreCount = 1)
        assertEquals("1 core working", singular[2].title)
    }

    // endregion

    private object VaultStage {
        val all = listOf(
            VaultStatus.Stage.MovingIn,
            VaultStatus.Stage.Protected,
            VaultStatus.Stage.Opening(0L),
            VaultStatus.Stage.Sending,
            VaultStatus.Stage.MovingOut,
            VaultStatus.Stage.MovedOut,
        )
    }

    companion object {
        private var locale: Locale? = null

        @BeforeClass
        @JvmStatic
        fun useUsNumbers() {
            locale = Locale.getDefault()
            Locale.setDefault(Locale.US)
        }

        @AfterClass
        @JvmStatic
        fun restore() {
            locale?.let(Locale::setDefault)
        }
    }
}
