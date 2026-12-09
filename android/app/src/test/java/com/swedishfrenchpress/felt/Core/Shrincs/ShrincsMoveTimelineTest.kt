package com.swedishfrenchpress.felt.Core.Shrincs

import com.swedishfrenchpress.felt.Core.DateDisplay
import com.swedishfrenchpress.felt.Core.IcuDatePatternsRule
import com.swedishfrenchpress.felt.Core.RailStamp
import com.swedishfrenchpress.felt.ui.vault.ShrincsRailMark
import com.swedishfrenchpress.felt.ui.vault.railMarks
import com.swedishfrenchpress.felt.ui.vault.railMoment
import org.junit.Rule
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** The move's timeline: the same cases as the iPhone's `ShrincsMoveTimelineTests`, on Liquid Testnet. */
class ShrincsMoveTimelineTest {
    @get:Rule
    val icu = IcuDatePatternsRule()

    private val start = 1_800_000_000_000L

    private fun timeline() = ShrincsMoveTimeline(
        txid = ShrincsMoveTimeline.SAMPLE_TXID,
        broadcastStartedAt = start,
        sentAt = start + 400,
        lookupStartedAt = start + 1_300,
    )

    @Test
    fun liquidTestnetHasFourSteps() {
        assertEquals(
            listOf(ShrincsMoveTimeline.Kind.Sent, ShrincsMoveTimeline.Kind.Seen, ShrincsMoveTimeline.Kind.Checks, ShrincsMoveTimeline.Kind.Block),
            timeline().steps.map { it.kind },
        )
    }

    @Test
    fun eachStepRunsFromTheEndOfTheOneBefore() {
        var t = timeline()
        assertTrue(t.steps[1].isRunning)
        assertNull(t.steps[2].start)
        assertEquals(0.4, t.steps[0].duration!!, 0.001)
        t = t.copy(seenAt = start + 2_200, witnessChecks = List(5) { true })
        assertEquals(0.9, t.steps[1].duration!!, 0.001)
        assertTrue(t.steps[2].isDone)
        assertTrue(t.steps[3].isRunning)
        assertFalse(t.isFinished)
        t = t.copy(blockAt = start + 40_000, blockHeight = 2_738_390)
        assertTrue(t.isFinished)
        assertEquals(40.0, t.total(Long.MAX_VALUE), 0.001)
        assertEquals("In the Liquid mempool", t.doneLine(ShrincsMoveTimeline.Kind.Seen))
    }

    @Test
    fun theSecondStepRunsFromTheFirstRequestToBlockstream() {
        val t = timeline()
        assertEquals(start + 1_300, t.steps[1].start)
        // Not yet asked: it runs from the moment Liquid took the spend.
        assertEquals(start + 400, t.copy(lookupStartedAt = null).steps[1].start)
    }

    @Test
    fun isFinishedAtItsBlockOnlyOnceBlockstreamHasSeenIt() {
        var t = timeline().copy(blockAt = start + 30_000)
        assertFalse(t.isFinished)
        t = t.copy(seenAt = start + 31_000)
        assertTrue(t.isFinished)
        assertEquals("Already in a Liquid block", t.doneLine(ShrincsMoveTimeline.Kind.Seen))
    }

    @Test
    fun theFoldedLineCountsTheChecksAndTheTime() {
        var t = timeline().copy(
            seenAt = start + 2_200,
            witnessChecks = List(5) { true },
            blockAt = start + 128_000,
            blockHeight = 2_738_390,
        )
        assertEquals("Checked by Blockstream", t.title)
        assertTrue(t.finishedLine.startsWith("Passed all 6 checks, 2 min 8 s, done "))
        t = t.copy(witnessChecks = listOf(true, false, true, true, true))
        assertTrue(t.finishedLine.startsWith("1 of 6 checks did not pass, 2 min 8 s, done "))
        assertEquals("1 check did not pass", t.doneLine(ShrincsMoveTimeline.Kind.Checks))
        t = t.copy(witnessChecks = listOf(true, false, false, true, true))
        assertEquals("2 checks did not pass", t.doneLine(ShrincsMoveTimeline.Kind.Checks))
    }

    @Test
    fun theDoneLinesNameTheTransactionAndTheBlock() {
        val t = timeline().copy(seenAt = start + 2_200, witnessChecks = List(5) { true }, blockAt = start + 40_000, blockHeight = 2_738_390)
        assertEquals("c9ba05b2…93661f", t.doneLine(ShrincsMoveTimeline.Kind.Sent))
        assertEquals("5 of 5 checks passed", t.doneLine(ShrincsMoveTimeline.Kind.Checks))
        assertEquals("Block ${"%,d".format(Locale.getDefault(), 2_738_390)}", t.doneLine(ShrincsMoveTimeline.Kind.Block))
    }

    @Test
    fun theRunningLinesSayWhatIsAwaited() {
        val t = timeline()
        assertEquals("Reading Blockstream's Liquid API", t.runningLine(ShrincsMoveTimeline.Kind.Seen, start, null))
        assertEquals(
            "Couldn't reach Blockstream, trying again",
            t.runningLine(ShrincsMoveTimeline.Kind.Seen, start, null, blockstreamUnreachable = true),
        )
        assertEquals("Next Liquid block within about a minute", t.runningLine(ShrincsMoveTimeline.Kind.Block, start, null))
    }

    @Test
    fun theNextBlockIsSaidToTheTenSecondsAndAnyMomentAroundTheMinute() {
        val last = start
        assertEquals("in about 40 s", ShrincsMoveTimeline.nextBlock(last + 25_000, last))
        assertEquals("in about 10 s", ShrincsMoveTimeline.nextBlock(last + 50_000, last))
        assertEquals("any moment now", ShrincsMoveTimeline.nextBlock(last + 57_000, last))
        // A few seconds past the minute the block may have come and not been seen yet.
        assertEquals("any moment now", ShrincsMoveTimeline.nextBlock(last + 63_000, last))
        // A block missed: the one after.
        assertEquals("in about 40 s", ShrincsMoveTimeline.nextBlock(last + 80_000, last))
        assertEquals("within about a minute", ShrincsMoveTimeline.nextBlock(last, null))
    }

    @Test
    fun runningClocksCountWholeSecondsAndFinishedStepsKeepTenths() {
        assertEquals("13 s", ShrincsMoveTimeline.runningDuration(13.7))
        assertEquals("2 min 12 s", ShrincsMoveTimeline.runningDuration(132.0))
        assertEquals("38 s", ShrincsMoveTimeline.duration(38.4))
        assertEquals("1 min 12 s", ShrincsMoveTimeline.duration(72.0))
        assertTrue(ShrincsMoveTimeline.duration(0.9).endsWith(" s"))
        assertEquals(String.format(Locale.getDefault(), "%.1f s", 0.9), ShrincsMoveTimeline.duration(0.9))
    }

    @Test
    fun theFoldedLineSaysWhenItWasDoneAndTheDayWhenNotToday() {
        val dates = DateDisplay(locale = Locale.UK, uses24HourClock = true, zone = ZoneId.of("Europe/Stockholm"))
        // 2027-01-15 09:20 in Stockholm.
        val doneAt = ZonedDateTime.of(2027, 1, 15, 9, 20, 30, 0, ZoneId.of("Europe/Stockholm")).toInstant().toEpochMilli()
        val t = timeline().copy(
            broadcastStartedAt = doneAt - 40_000,
            seenAt = doneAt - 38_000,
            witnessChecks = List(5) { true },
            blockAt = doneAt,
            blockHeight = 2_738_390,
        )
        assertEquals("Passed all 6 checks, 40 s, done at 09:20", t.finishedLine(nowMillis = doneAt + 60_000, dates = dates))
        assertEquals(
            "Passed all 6 checks, 40 s, done 15 Jan at 09:20",
            t.finishedLine(nowMillis = doneAt + 3 * 86_400_000L, dates = dates),
        )
    }

    @Test
    fun aMovePickedUpPartwayShowsNoTimeItDidNotSee() {
        val now = start + 3_000_000
        var t = timeline().copy(
            lookupStartedAt = now,
            resumedAt = now,
            blockAt = now,
            blockHeight = 2_738_390,
            seenAt = now + 800,
            witnessChecks = List(5) { true },
        )
        val steps = t.steps.associateBy { it.kind }
        assertFalse(t.showsTime(steps.getValue(ShrincsMoveTimeline.Kind.Sent)))
        assertFalse(t.showsTime(steps.getValue(ShrincsMoveTimeline.Kind.Seen)))
        assertFalse(t.showsTime(steps.getValue(ShrincsMoveTimeline.Kind.Checks)))
        assertFalse(t.showsTime(steps.getValue(ShrincsMoveTimeline.Kind.Block)))
        assertFalse(t.showsTotal)
        assertEquals("Already in a Liquid block", t.doneLine(ShrincsMoveTimeline.Kind.Seen))
        assertTrue(t.isFinished)
        assertEquals("Passed all 6 checks", t.finishedLine)
        // No stamp on a step not seen happening.
        assertNull(railMoment(t, steps.getValue(ShrincsMoveTimeline.Kind.Block), ShrincsRailMark.Done))

        // Picked up before the block: the block is seen happening, with its time.
        t = t.copy(blockAt = now + 30_000)
        val block = t.steps.first { it.kind == ShrincsMoveTimeline.Kind.Block }
        assertTrue(t.showsTime(block))
        assertEquals(29.2, block.duration!!, 0.001)
        assertEquals(RailStamp.Moment(now + 30_000, since = false), railMoment(t, block, ShrincsRailMark.Done))
    }

    @Test
    fun aRunningStepIsStampedSinceItBegan() {
        val t = timeline()
        val seen = t.steps.first { it.kind == ShrincsMoveTimeline.Kind.Seen }
        assertEquals(RailStamp.Moment(start + 1_300, since = true), railMoment(t, seen, ShrincsRailMark.Running))
        assertNull(railMoment(t, t.steps.first { it.kind == ShrincsMoveTimeline.Kind.Block }, ShrincsRailMark.Future))
    }

    @Test
    fun nothingAfterTheChecksStartsUntilTheLastHasLanded() {
        val t = timeline().copy(seenAt = start + 2_200, witnessChecks = List(5) { true })
        assertEquals(
            listOf(ShrincsRailMark.Done, ShrincsRailMark.Done, ShrincsRailMark.Running, ShrincsRailMark.Future),
            railMarks(t, ticked = 2, witnessCount = 5),
        )
        assertEquals(
            listOf(ShrincsRailMark.Done, ShrincsRailMark.Done, ShrincsRailMark.Done, ShrincsRailMark.Running),
            railMarks(t, ticked = 5, witnessCount = 5),
        )
        val failed = t.copy(witnessChecks = listOf(true, true, false, true, true))
        assertEquals(ShrincsRailMark.Failed, railMarks(failed, ticked = 5, witnessCount = 5)[2])
        // Before Blockstream answers, only the broadcast is done.
        assertEquals(
            listOf(ShrincsRailMark.Done, ShrincsRailMark.Running, ShrincsRailMark.Future, ShrincsRailMark.Future),
            railMarks(timeline(), ticked = 0, witnessCount = 5),
        )
    }
}
