package com.swedishfrenchpress.felt.Models.Chain

import com.swedishfrenchpress.felt.Core.AppTheme
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.DateDisplay
import com.swedishfrenchpress.felt.Core.IcuDatePatternsRule
import com.swedishfrenchpress.felt.ui.blocks.CheckGridSpec
import com.swedishfrenchpress.felt.ui.blocks.GridCell
import com.swedishfrenchpress.felt.ui.blocks.VaultGrid
import com.swedishfrenchpress.felt.ui.blocks.VaultGuardGridPosition
import com.swedishfrenchpress.felt.ui.home.newestBlockFaceTheme
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test

/** The twin of iOS `BlockConfirmationTests`: the same cases, the same words. */
class BlockConfirmationTest {
    @get:Rule
    val icu = IcuDatePatternsRule()

    private val now = 1_800_000_000_000L
    private val dates = DateDisplay(locale = Locale.US, uses24HourClock = null, zone = ZoneOffset.UTC)
    private val minute = 60_000L

    private fun chain(tip: Long = 978_929): List<ChainBlock> =
        listOf(4, 15, 23, 31).mapIndexed { index, minutes -> ChainBlock(tip - index, now - minutes * minute) }

    private fun payment(
        minutesAgo: Double,
        wait: Long? = 600_000,
        height: Long? = null,
        incoming: Boolean = false,
        confirmedMinutesAgo: Double? = null,
        amount: Long? = 47_800,
    ): BlockConfirmation.Story = BlockConfirmation.Story.Payment(
        isIncoming = incoming,
        sentAtMillis = now - (minutesAgo * minute).toLong(),
        expectedWaitMillis = wait,
        confirmedHeight = height,
        confirmedAtMillis = confirmedMinutesAgo?.let { now - (it * minute).toLong() },
        amount = amount,
    )

    private fun model(story: BlockConfirmation.Story, blocks: List<ChainBlock>) =
        BlockConfirmation.of(story, blocks, now, dates)

    // region Reading the server

    @Test
    fun readsEsploraBlocksNewestFirstAndIgnoresTheRest() {
        val json = """
        [{"id":"a","height":978928,"timestamp":1800000000,"tx_count":3000,"size":1},
         {"id":"b","height":978929,"timestamp":1800000600,"extras":{"x":1}},
         {"id":"b","height":978929,"timestamp":1800000600}]
        """
        val blocks = ChainBlock.decodeEsploraBlocks(json)
        assertEquals(listOf(978_929L, 978_928L), blocks.map { it.height })
        assertEquals(1_800_000_600_000L, blocks.first().timeMillis)
    }

    @Test
    fun refusesAnAnswerThatIsNotABlockList() {
        try {
            ChainBlock.decodeEsploraBlocks("<html>")
            fail("an answer that is not a block list was read")
        } catch (expected: Exception) {
            // As it should.
        }
    }

    @Test
    fun dropsBlocksWithOutOfRangeTimestamps() {
        val json = """
        [{"height":100,"timestamp":-50},
         {"height":101,"timestamp":1800000000},
         {"height":102,"timestamp":9999999999999}]
        """
        val blocks = ChainBlock.decodeEsploraBlocks(json)
        assertEquals(listOf(101L), blocks.map { it.height })
        assertEquals(1_800_000_000_000L, blocks.single().timeMillis)
    }

    // endregion

    // region A payment waiting

    @Test
    fun waitingPaymentLeadsThenTheThreeNewestBlocks() {
        val model = model(payment(minutesAgo = 4.0), chain())
        assertEquals(BlockConfirmation.Scene.Strip, model.scene)
        assertTrue(model.leads)
        assertEquals(listOf("tx", "h978929", "h978928", "h978927"), model.items.map { it.id })
        assertEquals(listOf("Yours", "978,929", "978,928", "978,927"), model.items.map { it.top })
        assertEquals("the waiting block's time to go is under it", "in 6 min", model.items[0].bottom)
        assertFalse(model.items[0].bottomIsCaution)
        assertEquals("4 min ago", model.items[1].bottom)
        assertEquals("Waiting for a block", model.title)
        assertTrue(model.detail, model.detail.startsWith("Expected by "))
        assertFalse("the strip already shows the blocks", model.detail.contains("is next"))
        val kind = model.items[0].kind as? BlockConfirmation.Kind.Waiting ?: return fail("not waiting")
        assertEquals(0.4, kind.fill, 0.001)
    }

    @Test
    fun onlyIncomingAndVaultBlocksCarryTheirAmount() {
        val sent = model(payment(minutesAgo = 4.0), chain())
        assertNull("a sent payment's bitcoin is leaving: its block stays plain", sent.items[0].mark)
        val received = model(payment(minutesAgo = 4.0, wait = null, incoming = true), chain())
        assertEquals("47,800", received.items[0].mark)
    }

    @Test
    fun latePaymentIsFullAndSaysSoInTheCautionColour() {
        val model = model(payment(minutesAgo = 26.0), chain())
        assertEquals("Waiting for a block", model.title)
        assertEquals("16 min late", model.items[0].bottom)
        assertTrue(model.items[0].bottomIsCaution)
        assertEquals(BlockConfirmation.Kind.Waiting(1.0), model.items[0].kind)
        assertTrue(model.detail.startsWith("Not in block 978,929."))
    }

    private fun blocks(minutesAgo: List<Double>, tip: Long = 978_929): List<ChainBlock> =
        minutesAgo.mapIndexed { index, minutes -> ChainBlock(tip - index, now - (minutes * minute).toLong()) }

    /**
     * On SHRINCSnet a five-minute wait is two blocks, so one block since is
     * not enough to call the payment late, and two are.
     */
    @Test
    fun lateCountsBlocksAtTheNetworksBlockTime() {
        val sentAt = now - 8 * minute
        val interval = BitcoinNetwork.Shrincsnet.blockIntervalMillis
        assertNull(BlockConfirmation.minutesLate(sentAt, 300_000L, now, blocks(listOf(4.0, 9.0, 12.0)), interval))
        assertEquals(3, BlockConfirmation.minutesLate(sentAt, 300_000L, now, blocks(listOf(2.0, 5.0, 9.0)), interval))
        // With ten-minute blocks the same wait is one block, and one is enough.
        assertEquals(3, BlockConfirmation.minutesLate(sentAt, 300_000L, now, blocks(listOf(4.0, 9.0, 12.0))))
    }

    @Test
    fun pastDueWithNoBlockSinceIsDueNowNotLate() {
        // Sent 26 min ago, due in one block; the newest block is 30 min old.
        val model = model(payment(minutesAgo = 26.0), blocks(listOf(30.0, 40.0, 50.0, 60.0)))
        assertEquals("due now", model.items[0].bottom)
        assertFalse(model.items[0].bottomIsCaution)
        assertTrue(model.detail.startsWith("Expected by "))
        assertEquals(BlockConfirmation.Kind.Waiting(1.0), model.items[0].kind)
    }

    @Test
    fun lateOnlyOnceTheBlocksItWasDueInHaveCome() {
        // Due in two blocks (20 min), sent 26 min ago.
        val one = model(payment(minutesAgo = 26.0, wait = 1_200_000), blocks(listOf(4.0, 30.0, 40.0, 50.0)))
        assertEquals("due now", one.items[0].bottom)
        assertFalse(one.items[0].bottomIsCaution)
        val two = model(payment(minutesAgo = 26.0, wait = 1_200_000), blocks(listOf(1.0, 4.0, 30.0, 40.0)))
        assertEquals("6 min late", two.items[0].bottom)
        assertTrue(two.items[0].bottomIsCaution)
    }

    @Test
    fun theClockDecidesWhenEveryKnownBlockCameAfterIt() {
        val model = model(payment(minutesAgo = 80.0, wait = 3_600_000), blocks(listOf(2.0, 12.0, 25.0, 40.0)))
        assertEquals("20 min late", model.items[0].bottom)
        assertTrue(model.items[0].bottomIsCaution)
    }

    @Test
    fun withNoBlocksKnownTheClockDecides() {
        val model = model(payment(minutesAgo = 26.0), emptyList())
        assertEquals("16 min late", model.items[0].bottom)
        assertTrue(model.items[0].bottomIsCaution)
    }

    @Test
    fun notLateWithinAMinuteOfDue() {
        assertFalse(model(payment(minutesAgo = 10.5), chain()).items[0].bottomIsCaution)
    }

    @Test
    fun paymentOfUnknownTimingNeverFillsOrCallsItselfLate() {
        val model = model(payment(minutesAgo = 300.0, wait = null, incoming = true), chain())
        assertEquals("Pending", model.title)
        assertEquals("", model.items[0].bottom)
        assertFalse(model.items[0].bottomIsCaution)
        assertEquals(BlockConfirmation.Kind.Waiting(BlockConfirmation.UNKNOWN_FILL_CEILING), model.items[0].kind)
    }

    // endregion

    // region A payment in a block

    @Test
    fun confirmedPaymentKeepsItsIdentityAndJoinsTheChain() {
        val waiting = model(payment(minutesAgo = 8.0), chain())
        val landed = model(payment(minutesAgo = 8.0, height = 978_930, confirmedMinutesAgo = 1.0), chain(tip = 978_930))
        assertEquals(BlockConfirmation.Scene.Strip, landed.scene)
        assertFalse(landed.leads)
        assertEquals("the waiting block turns in place", waiting.items.first().id, landed.items.first().id)
        assertEquals(BlockConfirmation.Kind.Yours, landed.items.first().kind)
        assertEquals("In block 978,930", landed.title)
        assertFalse(landed.items[0].bottomIsCaution)
    }

    @Test
    fun ourBlockShowsEvenBeforeTheServerListsIt() {
        val model = model(payment(minutesAgo = 8.0, height = 978_930, confirmedMinutesAgo = 0.0), chain(tip = 978_929))
        assertEquals(listOf("tx", "h978929", "h978928", "h978927"), model.items.map { it.id })
        assertEquals("just now", model.items[0].bottom)
    }

    @Test
    fun newerBlocksComeInAheadOfOurs() {
        val model = model(
            payment(minutesAgo = 30.0, height = 978_930, incoming = true, confirmedMinutesAgo = 20.0),
            chain(tip = 978_932),
        )
        assertEquals(listOf("h978932", "h978931", "tx", "h978929"), model.items.map { it.id })
        assertEquals("In block 978,930", model.title)
        assertEquals("It counts toward your balance now. 2 blocks have come since.", model.detail)
    }

    @Test
    fun oncePastTheStripAPaymentSettles() {
        val threeOn = model(
            payment(minutesAgo = 40.0, height = 978_930, incoming = true, confirmedMinutesAgo = 30.0),
            chain(tip = 978_933),
        )
        assertEquals("three blocks on, its block is still the oldest shown", BlockConfirmation.Scene.Strip, threeOn.scene)
        val fourOn = model(
            payment(minutesAgo = 50.0, height = 978_930, incoming = true, confirmedMinutesAgo = 40.0),
            chain(tip = 978_934),
        )
        assertEquals(BlockConfirmation.Scene.Settled, fourOn.scene)
        assertEquals("In block 978,930", fourOn.title)
        assertTrue("a settled payment says the date it landed", fourOn.detail.startsWith("Settled "))
    }

    @Test
    fun anOldPaymentSettlesEvenWithNoBlocksKnown() {
        val old = model(payment(minutesAgo = 2_000.0, height = 900_000, confirmedMinutesAgo = 1_990.0), emptyList())
        assertEquals(BlockConfirmation.Scene.Settled, old.scene)
        val fresh = model(payment(minutesAgo = 12.0, height = 978_930, confirmedMinutesAgo = 2.0), emptyList())
        assertEquals(BlockConfirmation.Scene.Strip, fresh.scene)
    }

    @Test
    fun noBlocksKnownStillSaysWhereThePaymentStands() {
        val model = model(payment(minutesAgo = 4.0), emptyList())
        assertEquals(listOf("tx"), model.items.map { it.id })
        assertFalse(model.detail.contains("is next"))
        assertTrue(model.detail.startsWith("Expected by "))
    }

    // endregion

    // region The vault

    private fun vault(
        stage: BlockConfirmation.VaultStage,
        inHeight: Long? = null,
        outHeight: Long? = null,
        tries: Long = 0,
    ): BlockConfirmation.Story {
        val waiting = stage == BlockConfirmation.VaultStage.MovingIn || stage == BlockConfirmation.VaultStage.MovingOut
        return BlockConfirmation.Story.Vault(
            stage = stage,
            sentAtMillis = if (waiting) now - 120_000 else null,
            expectedWaitMillis = if (waiting) 600_000 else null,
            inHeight = inHeight,
            outHeight = outHeight,
            tries = tries,
            expectedTries = 14_484_520.0,
            amount = 17_866,
        )
    }

    @Test
    fun vaultJourneyKeepsEachBlockItsOwnIdentity() {
        val movingIn = model(vault(BlockConfirmation.VaultStage.MovingIn), chain())
        assertEquals("in", movingIn.items[0].id)
        assertEquals("Into vault", movingIn.items[0].top)
        assertEquals("17,866", movingIn.items[0].mark)
        assertEquals("Moving in", movingIn.title)
        assertEquals("in 8 min", movingIn.items[0].bottom)
        assertTrue(movingIn.detail.startsWith("Protected by about "))

        val protected = model(vault(BlockConfirmation.VaultStage.Protected, inHeight = 978_930), chain(tip = 978_930))
        assertEquals("in", protected.items[0].id)
        assertEquals(BlockConfirmation.Kind.Vault, protected.items[0].kind)
        assertEquals("Vault", protected.items[0].top)
        assertEquals("Locked by hashes in block 978,930. Only your 12 words can open it.", protected.detail)

        val searching = model(
            vault(BlockConfirmation.VaultStage.Searching, inHeight = 978_930, tries = 3_200_000),
            chain(tip = 978_930),
        )
        assertEquals(listOf("out", "in", "h978929", "h978928"), searching.items.map { it.id })
        assertEquals(BlockConfirmation.Kind.Searching, searching.items[0].kind)
        assertTrue(searching.detail, searching.detail.startsWith("3.2 million tries so far, about "))
        assertEquals("Searching", searching.title)
        assertTrue(searching.detail.endsWith("Keep felt open."))

        val movingOut = model(vault(BlockConfirmation.VaultStage.MovingOut, inHeight = 978_930), chain(tip = 978_930))
        assertEquals("out", movingOut.items[0].id)
        assertEquals("the vault's block is ordinary once the bitcoin has left", BlockConfirmation.Kind.Mined, movingOut.items[1].kind)
        assertEquals("Out of vault", movingOut.items[0].top)

        val movedOut = model(
            vault(BlockConfirmation.VaultStage.MovedOut, inHeight = 978_930, outHeight = 978_931),
            chain(tip = 978_931),
        )
        assertEquals("out", movedOut.items[0].id)
        assertEquals(BlockConfirmation.Kind.Yours, movedOut.items[0].kind)
        assertEquals("Back in your wallet", movedOut.title)
    }

    @Test
    fun theVaultEndsOnItsGridWithACheckOnceItsBlockHasLeftTheStrip() {
        val three = model(vault(BlockConfirmation.VaultStage.MovedOut, inHeight = 978_927, outHeight = 978_930), chain(tip = 978_933))
        assertEquals(BlockConfirmation.Scene.Strip, three.scene)
        val four = model(vault(BlockConfirmation.VaultStage.MovedOut, inHeight = 978_927, outHeight = 978_930), chain(tip = 978_934))
        assertEquals(BlockConfirmation.Scene.Checked, four.scene)
        assertEquals("Back in your wallet", four.title)
        assertEquals("Settled in block 978,930. This vault is used up.", four.detail)
        val paid = model(payment(minutesAgo = 60.0, height = 978_930), chain(tip = 978_934))
        assertEquals("an ordinary payment keeps its green block", BlockConfirmation.Scene.Settled, paid.scene)
    }

    @Test
    fun aSpendBeingHandedToTheNetworkPromisesNoTimeYet() {
        val sending = model(vault(BlockConfirmation.VaultStage.Sending, inHeight = 978_930), chain(tip = 978_930))
        assertEquals("the same block that waits once the server has it", "out", sending.items[0].id)
        assertEquals(BlockConfirmation.Kind.Waiting(0.0), sending.items[0].kind)
        assertEquals("Sending", sending.title)
        assertEquals("no time is promised yet", "", sending.items[0].bottom)
    }

    @Test
    fun theVaultGuardsImmediatelyOnceProtected() {
        val fresh = model(vault(BlockConfirmation.VaultStage.Protected, inHeight = 978_930), chain(tip = 978_930))
        assertEquals(BlockConfirmation.Scene.Guarding(0), fresh.scene)
        assertEquals("Locked by hashes in block 978,930. Only your 12 words can open it.", fresh.detail)
        val three = model(vault(BlockConfirmation.VaultStage.Protected, inHeight = 978_930), chain(tip = 978_933))
        assertEquals(BlockConfirmation.Scene.Guarding(3), three.scene)
        assertEquals("Locked by hashes since block 978,930, 3 blocks ago. Only your 12 words can open it.", three.detail)
        val four = model(vault(BlockConfirmation.VaultStage.Protected, inHeight = 978_930), chain(tip = 978_934))
        assertEquals(BlockConfirmation.Scene.Guarding(4), four.scene)
        assertEquals("Locked by hashes since block 978,930, 4 blocks ago. Only your 12 words can open it.", four.detail)
        val searching = model(vault(BlockConfirmation.VaultStage.Searching, inHeight = 978_930), chain(tip = 978_940))
        assertEquals("the search always shows the strip", BlockConfirmation.Scene.Strip, searching.scene)
    }

    @Test
    fun spokenSummaryNamesTheStageWhereItStandsAndTheBlocks() {
        val model = model(payment(minutesAgo = 4.0), chain())
        assertTrue(model.spoken, model.spoken.startsWith("Waiting for a block. Expected by "))
        assertTrue(model.spoken, model.spoken.contains("Yours, not in a block yet, in 6 min"))
        assertTrue(model.spoken.contains("Block 978,929, 4 min ago"))
    }

    // endregion

    // region Words

    @Test
    fun amountsOnABlockStayShort() {
        assertEquals("8,400", BlockConfirmation.compactAmount(8_400))
        assertEquals("99,999", BlockConfirmation.compactAmount(99_999))
        assertEquals("250k", BlockConfirmation.compactAmount(250_000))
        assertEquals("847k", BlockConfirmation.compactAmount(847_500))
        assertEquals("1.25M", BlockConfirmation.compactAmount(1_250_000))
        assertEquals("10M", BlockConfirmation.compactAmount(10_000_000))
        assertEquals("210M", BlockConfirmation.compactAmount(210_000_000))
        assertEquals("2,100,000B", BlockConfirmation.compactAmount(2_100_000_000_000_000))
    }

    @Test
    fun latenessRollsUpToDays() {
        assertEquals("16 min late", BlockConfirmation.lateText(16))
        assertEquals("47 h late", BlockConfirmation.lateText(47 * 60))
        assertEquals("2 d late", BlockConfirmation.lateText(71 * 60))
    }

    @Test
    fun aSettledDateFromAnotherYearSaysItsYear() {
        val lastYear = now - 366L * 24 * 3600 * 1000
        assertTrue(BlockConfirmation.settledDate(lastYear, now, dates).contains("2026"))
        assertFalse(BlockConfirmation.settledDate(now - minute, now, dates).contains("2027"))
    }

    @Test
    fun timesAreSaidToTheMinute() {
        assertEquals("just now", BlockConfirmation.ago(now - 30_000, now, dates))
        assertEquals("61 min ago", BlockConfirmation.ago(now - 61 * minute, now, dates))
        assertEquals("3 h ago", BlockConfirmation.ago(now - 3 * 3_600_000L, now, dates))
        assertEquals("in 60 min", BlockConfirmation.dueText(now, 3_600_000, now))
        assertEquals("in 24 h", BlockConfirmation.dueText(now, 86_400_000, now))
    }

    @Test
    fun oldBlocksRollUpToDaysThenTheDate() {
        assertEquals("47 h ago", BlockConfirmation.ago(now - 47 * 3_600_000L, now, dates))
        assertEquals("3 d ago", BlockConfirmation.ago(now - 3 * 86_400_000L, now, dates))
        val genesis = 1_296_688_602_000L
        assertEquals("Feb 2, 2011", BlockConfirmation.ago(genesis, now, dates))
    }

    @Test
    fun triesAreSaidInBillionsPastABillion() {
        assertEquals("640 thousand", BlockConfirmation.millionsText(640_000L))
        assertEquals("14.0 million", BlockConfirmation.millionsText(14_030_000L))
        assertEquals("3.1 billion", BlockConfirmation.millionsText(3_080_100_000L))
    }

    // endregion

    // region Home's newest blocks

    /**
     * DESIGN.md: the upcoming block never says "late". It says "in ~N min",
     * then "soon"; its liquid stops at 85%; Regtest says "next".
     */
    @Test
    fun upcomingBlockNeverLate() {
        var minutes = 0.0
        while (minutes <= 24 * 60) {
            val label = NewestBlocks.upcomingLabel(minutes, BitcoinNetwork.Bitcoin)
            assertFalse("$minutes min: $label", label.contains("late"))
            assertTrue("$minutes min: $label", label == "soon" || label.startsWith("in ~"))
            assertTrue(NewestBlocks.upcomingFill(minutes, BitcoinNetwork.Bitcoin) <= 0.85)
            minutes += 0.5
        }
        assertEquals("in ~10 min", NewestBlocks.upcomingLabel(0.0, BitcoinNetwork.Bitcoin))
        // SHRINCSnet's blocks come every two and a half minutes.
        assertEquals("in ~2 min", NewestBlocks.upcomingLabel(1.0, BitcoinNetwork.Shrincsnet))
        assertEquals("soon", NewestBlocks.upcomingLabel(2.0, BitcoinNetwork.Shrincsnet))
        assertEquals(
            NewestBlocks.upcomingFill(10.0, BitcoinNetwork.Bitcoin),
            NewestBlocks.upcomingFill(2.5, BitcoinNetwork.Shrincsnet),
            0.0001,
        )
        assertEquals("in ~7 min", NewestBlocks.upcomingLabel(3.0, BitcoinNetwork.Signet))
        assertEquals("soon", NewestBlocks.upcomingLabel(9.6, BitcoinNetwork.Bitcoin))
        assertEquals("next", NewestBlocks.upcomingLabel(30.0, BitcoinNetwork.Regtest))
        assertEquals(0.0, NewestBlocks.upcomingFill(30.0, BitcoinNetwork.Regtest), 0.0)
        assertEquals(0.425, NewestBlocks.upcomingFill(5.0, BitcoinNetwork.Bitcoin), 0.001)
    }

    @Test
    fun newestBlocksAreTheNextBlockThenTheThreeNewest() {
        val model = NewestBlocks.of(chain(), BitcoinNetwork.Bitcoin, now, dates)
        assertEquals(listOf("h978930", "h978929", "h978928", "h978927"), model.items.map { it.id })
        assertEquals(listOf("978,930", "978,929", "978,928", "978,927"), model.items.map { it.top })
        assertEquals(listOf("in ~6 min", "4 min ago", "15 min ago", "23 min ago"), model.items.map { it.bottom })
        val kind = model.items[0].kind as? NewestBlocks.Kind.Next ?: return fail("not the next block")
        assertEquals(0.34, kind.fill, 0.001)
        assertEquals(
            "Next block 978,930, in about 6 minutes. Block 978,929, 4 min ago. Block 978,928, 15 min ago. Block 978,927, 23 min ago.",
            model.spoken,
        )
    }

    @Test
    fun foundBlockKeepsItsIdentityIntoTheChain() {
        val before = NewestBlocks.of(chain(), BitcoinNetwork.Bitcoin, now, dates)
        val after = NewestBlocks.of(listOf(ChainBlock(978_930, now)) + chain(), BitcoinNetwork.Bitcoin, now, dates)
        assertEquals(before.items[0].id, after.items[1].id)
        assertEquals(NewestBlocks.Kind.Mined, after.items[1].kind)
        assertEquals("just now", after.items[1].bottom)
        assertEquals("h978931", after.items[0].id)
    }

    @Test
    fun noBlocksYetIsFourQuietShapes() {
        val model = NewestBlocks.of(emptyList(), BitcoinNetwork.Bitcoin, now, dates)
        assertEquals(listOf("p0", "p1", "p2", "p3"), model.items.map { it.id })
        assertEquals(NewestBlocks.Kind.Placeholder(leading = true), model.items[0].kind)
        assertTrue(model.items.all { it.top.isEmpty() && it.bottom.isEmpty() })
        assertEquals("Newest blocks, loading.", model.spoken)
    }

    @Test
    fun noBlocksWhenServerUnreachableSaysUnavailable() {
        val model = NewestBlocks.of(emptyList(), BitcoinNetwork.Bitcoin, now, dates, serverUnreachable = true)
        assertEquals(listOf("p0", "p1", "p2", "p3"), model.items.map { it.id })
        assertEquals("Newest blocks unavailable.", model.spoken)
    }

    @Test
    fun newestBlocksPlaceholdersAlwaysDrawAsBlocksEvenInTulip() {
        assertEquals(AppTheme.Blocks, newestBlockFaceTheme(NewestBlocks.Kind.Placeholder(leading = true), AppTheme.Tulip))
        assertEquals(AppTheme.Blocks, newestBlockFaceTheme(NewestBlocks.Kind.Placeholder(leading = false), AppTheme.Tulip))
        assertEquals(AppTheme.Blocks, newestBlockFaceTheme(NewestBlocks.Kind.Placeholder(leading = true), AppTheme.Blocks))
        assertEquals(AppTheme.Tulip, newestBlockFaceTheme(NewestBlocks.Kind.Next(0.5), AppTheme.Tulip))
        assertEquals(AppTheme.Tulip, newestBlockFaceTheme(NewestBlocks.Kind.Mined, AppTheme.Tulip))
        assertEquals(AppTheme.Blocks, newestBlockFaceTheme(NewestBlocks.Kind.Next(0.5), AppTheme.Blocks))
    }

    @Test
    fun freshRegtestChainFillsTheRestWithShapes() {
        val genesis = ChainBlock(0, 1_296_688_602_000L)
        val model = NewestBlocks.of(listOf(genesis), BitcoinNetwork.Regtest, now, dates)
        assertEquals(listOf("h1", "h0", "p2", "p3"), model.items.map { it.id })
        assertEquals("next", model.items[0].bottom)
        assertTrue(model.spoken, model.spoken.startsWith("Next block 1, when it is mined. Block 0, "))
    }

    @Test
    fun blockStampedAheadIsJustIn() {
        val ahead = listOf(ChainBlock(978_930, now + 120_000)) + chain()
        val model = NewestBlocks.of(ahead, BitcoinNetwork.Bitcoin, now, dates)
        assertEquals("in ~10 min", model.items[0].bottom)
        assertEquals("just now", model.items[1].bottom)
    }

    // endregion

    // region The check grid

    @Test
    fun theCheckIsDrawnDownTheShortLegThenUpTheLongOne() {
        val order = CheckGridSpec.strokeOrder.entries.sortedBy { it.value }.map { VaultGuardGridPosition.of(it.key) }
        assertEquals(13, order.size)
        assertEquals("it starts at the short leg's top", 1, order.first().column)
        assertEquals(5, order.first().row)
        assertEquals("it ends at the long leg's top", 7, order.last().column)
        assertEquals(2, order.last().row)
        assertEquals("the turn at the bottom", 7, order.maxOf { it.row })
        assertTrue("left to right", order.zipWithNext().all { (a, b) -> a.column <= b.column })
        assertTrue("the check is lit within a second of the block", CheckGridSpec.landLength < 1.0)
    }

    @Test
    fun theVaultsGridIsSeventyNineCellsWithTheLastRowCentred() {
        assertEquals(79, VaultGrid.COUNT)
        assertEquals(GridCell(8, 1), VaultGuardGridPosition.of(72))
        assertEquals(GridCell(8, 7), VaultGuardGridPosition.of(78))
        // The padlock: shackle, body and a two-cell keyhole.
        val lock = (0 until VaultGrid.COUNT).count { VaultGrid.isLock(it) }
        assertEquals(33, lock)
    }

    // endregion
}
