package com.swedishfrenchpress.felt.Core.Shrincs

import com.swedishfrenchpress.felt.Core.Shrincs.SideSwapPegs.notingNotPaid
import com.swedishfrenchpress.felt.Core.Shrincs.SideSwapPegs.notingPaying
import com.swedishfrenchpress.felt.Core.Shrincs.SideSwapPegs.notingPayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What SideSwap's word means for a move, as on the iPhone. */
class SideSwapPegsTest {
    private fun entry(state: String, confs: Int? = null, total: Int? = 2, payout: String? = null) =
        SideSwapClient.PegTxStatus(
            txHash = "spend",
            amount = 47_000,
            payout = payout?.let { 46_100L },
            payoutTxid = payout,
            txState = state,
            detectedConfs = confs,
            totalConfs = total,
        )

    @Test
    fun saysWhereAMoveInIs() {
        assertEquals("Confirming on Bitcoin (1/2)", SideSwapPegs.describePegIn(entry("Detected", confs = 1)))
        assertEquals("On its way into the vault", SideSwapPegs.describePegIn(entry("Detected", total = null)))
        assertEquals("Moving into the vault", SideSwapPegs.describePegIn(entry("Processing")))
        assertEquals("Locked in the vault", SideSwapPegs.describePegIn(entry("Done")))
        assertEquals("Deposit below minimum", SideSwapPegs.describePegIn(entry("InsufficientAmount")))
    }

    @Test
    fun saysWhereAMoveOutIs() {
        assertEquals("Returning to your wallet (0/2)", SideSwapPegs.describePegOut(entry("Detected", confs = 0)))
        assertEquals("Confirming on Liquid", SideSwapPegs.describePegOut(entry("Detected", total = 0)))
        assertEquals("Sending back to your wallet", SideSwapPegs.describePegOut(entry("Processing")))
        assertEquals("Back in your wallet", SideSwapPegs.describePegOut(entry("Done")))
        assertEquals("Amount below minimum", SideSwapPegs.describePegOut(entry("InsufficientAmount")))
    }

    @Test
    fun asksOftenAtFirstThenGentlyAndRarelyOnceSideSwapSaidNo() {
        assertEquals(5L, SideSwapPegs.pollIntervalSeconds(10.0, failed = false))
        assertEquals(5L, SideSwapPegs.pollIntervalSeconds(299.0, failed = false))
        assertEquals(60L, SideSwapPegs.pollIntervalSeconds(300.0, failed = false))
        assertEquals(60L, SideSwapPegs.pollIntervalSeconds(3 * 3_600.0, failed = false))
        assertEquals(15 * 60L, SideSwapPegs.pollIntervalSeconds(10.0, failed = true))
    }

    @Test
    fun theRingCountsSideSwapsBlocksThenItsPayoutAndNeverGoesBack() {
        val spend = 1_000L
        var progress = SideSwapPegs.progress(ShrincsSendProgress(), entry("Detected", confs = 0), spend, now = 2_000)
        assertEquals(3, progress.count)
        assertEquals(0, progress.step)
        assertEquals(spend, progress.stepStartedAt)
        assertEquals(2, progress.blocksLeft)
        progress = SideSwapPegs.progress(progress, entry("Detected", confs = 1), spend, now = 60_000)
        assertEquals(1, progress.step)
        assertEquals(60_000L, progress.stepStartedAt)
        assertEquals(ShrincsSendProgress.USUAL_BLOCK_WAIT, progress.usualWait, 0.0)
        progress = SideSwapPegs.progress(progress, entry("Processing", confs = 2), spend, now = 120_000)
        assertEquals(2, progress.step)
        assertTrue(progress.isPayingOut)
        assertEquals(ShrincsSendProgress.USUAL_PAYOUT_WAIT, progress.usualWait, 0.0)
        // A late answer that counts fewer blocks does not move it back.
        val again = SideSwapPegs.progress(progress, entry("Detected", confs = 1), spend, now = 130_000)
        assertEquals(2, again.step)
    }

    @Test
    fun aPayoutEndsTheMoveAndANoEndsItUnpaid() {
        assertEquals(SideSwapPegs.Outcome.PaidOut("payout", 46_100), SideSwapPegs.outcome(entry("Done", payout = "payout")))
        assertEquals(SideSwapPegs.Outcome.NotPaid, SideSwapPegs.outcome(entry(SideSwapPegs.NOT_PAID_STATE)))
        assertEquals(SideSwapPegs.Outcome.Going, SideSwapPegs.outcome(entry("Processing")))
        // Done without a payout's txid is not yet paid.
        assertEquals(SideSwapPegs.Outcome.Going, SideSwapPegs.outcome(entry("Done", payout = "")))
    }

    @Test
    fun theTimelineTakesSideSwapsStepsAsTheyAreSeen() {
        val start = 1_800_000_000_000L
        var t = ShrincsMoveTimeline(txid = "spend", swap = true, broadcastStartedAt = start, sentAt = start + 400, seenAt = start + 2_000)
        assertEquals(t, t.notingPaying(entry("Detected", confs = 1), start + 30_000))
        t = t.notingPaying(entry("Processing", confs = 2), start + 97_000)
        assertEquals(start + 97_000, t.blockAt)
        assertEquals(start + 97_000, t.sideSwapBlocksAt)
        assertEquals("Processing", t.sideSwapState)
        assertFalse(t.isFinished)
        t = t.notingPayout("payout", start + 128_000)
        assertEquals(start + 97_000, t.sideSwapBlocksAt)
        assertEquals(start + 128_000, t.payoutAt)
        assertEquals("payout", t.payoutTxid)
        assertTrue(t.isFinished)
    }

    @Test
    fun aNoFromSideSwapEndsTheTimelineUnpaid() {
        val start = 1_800_000_000_000L
        val t = ShrincsMoveTimeline(txid = "spend", swap = true, broadcastStartedAt = start, sentAt = start + 400, seenAt = start + 2_000)
            .notingNotPaid(SideSwapPegs.NOT_PAID_STATE, start + 99_000)
        assertTrue(t.sideSwapFailed)
        assertTrue(t.hasEnded)
        assertEquals(start + 99_000, t.sideSwapFailedAt)
        assertEquals(99.0, t.total(start + 3_600_000), 0.001)
    }
}
