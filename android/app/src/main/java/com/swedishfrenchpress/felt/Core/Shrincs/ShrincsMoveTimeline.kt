package com.swedishfrenchpress.felt.Core.Shrincs

import com.swedishfrenchpress.felt.Core.DateDisplay
import com.swedishfrenchpress.felt.Core.RailStamp
import com.swedishfrenchpress.felt.Core.TransactionDisplay
import kotlinx.serialization.Serializable
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max

/**
 * A move back out of the Liquid vault, step by step, as it happened: when
 * each step began and ended (iOS `ShrincsMoveTimeline`). Every time is a real
 * event: nothing here is drawn for show. Times are milliseconds since the epoch.
 *
 * The steps, in order: sent to Liquid, seen by Blockstream, the signature
 * checked by Blockstream, in a Liquid block, and on mainnet SideSwap's
 * further blocks and its payout to the Bitcoin wallet. It is kept with the
 * spend, so it survives a restart and the order's ID stays with it.
 */
@Serializable
data class ShrincsMoveTimeline(
    val txid: String,
    /** Mainnet: the spend goes on through SideSwap to the Bitcoin wallet. */
    val swap: Boolean = false,
    /** When the broadcast call went out, and when Liquid took the spend. */
    val broadcastStartedAt: Long,
    val sentAt: Long,
    /** When felt first asked Blockstream about the spend: the card arrives then. */
    val lookupStartedAt: Long? = null,
    /** When Blockstream first answered with the spend. */
    val seenAt: Long? = null,
    /** Blockstream's five witness checks, in its order, once read. */
    val witnessChecks: List<Boolean>? = null,
    val blockAt: Long? = null,
    val blockHeight: Int? = null,
    /** How many Liquid blocks SideSwap waits for before paying out. */
    val sideSwapBlocks: Int = 2,
    /** When SideSwap had counted them. */
    val sideSwapBlocksAt: Long? = null,
    val payoutAt: Long? = null,
    val payoutTxid: String? = null,
    /** What SideSwap last said about the payout ("Processing", "Done"). */
    val sideSwapState: String? = null,
    /**
     * SideSwap's order for the swap, kept with the move so its receipt still
     * has it after the open order is cleared: it is what SideSwap's support
     * asks for.
     */
    val sideSwapOrderId: String? = null,
    /**
     * When SideSwap said it would not pay the swap out (its
     * `InsufficientAmount`, a final state). Null while it is still going.
     */
    val sideSwapFailedAt: Long? = null,
    /**
     * The app picked the move up partway through: what happened before this
     * was not seen happening, so those steps show as done with no time, and
     * the card shows no total.
     */
    val resumedAt: Long? = null,
    /**
     * Built afterwards from Blockstream's record, for a receipt: a move felt
     * did not watch, or the payment into the vault. See [record].
     */
    val readAfterwards: Boolean = false,
) {
    enum class Kind {
        Sent, Seen, Checks, Block, SideSwapBlocks, Payout;

        /** Blockstream's own steps carry its mark. */
        val isBlockstream: Boolean get() = this == Seen || this == Checks || this == Block

        /**
         * SideSwap's steps, not Blockstream's: marked with an asterisk, and
         * said so under the timeline.
         */
        val isSideSwap: Boolean get() = this == SideSwapBlocks || this == Payout
    }

    data class Step(
        val kind: Kind,
        /** Null until the step has begun. */
        val start: Long?,
        /** Null until the step is done. */
        val end: Long?,
    ) {
        val isDone: Boolean get() = end != null
        val isRunning: Boolean get() = start != null && end == null

        /** Seconds from start to end, once done. */
        val duration: Double?
            get() = if (start != null && end != null) max(end - start, 0L) / 1000.0 else null
    }

    val steps: List<Step>
        get() {
            val seenStart = lookupStartedAt ?: sentAt
            val liquid = listOf(
                Step(Kind.Sent, broadcastStartedAt, sentAt),
                Step(Kind.Seen, seenStart, seenAt),
                Step(Kind.Checks, seenAt, seenAt),
                Step(Kind.Block, seenAt ?: (if (blockAt != null) seenStart else null), blockAt),
            )
            if (!swap) return liquid
            return liquid + listOf(
                Step(Kind.SideSwapBlocks, blockAt, sideSwapBlocksAt),
                Step(Kind.Payout, sideSwapBlocksAt, payoutAt),
            )
        }

    /**
     * Whether a step's time was seen: always, unless the move was picked up
     * partway through and the step began at or before that.
     */
    fun showsTime(step: Step): Boolean {
        val resumed = resumedAt ?: return true
        val start = step.start ?: return false
        if (start <= resumed) return false
        val end = step.end
        if (end != null && end <= start) return false
        return true
    }

    /** The running total and the folded line's time, unless picked up partway. */
    val showsTotal: Boolean get() = resumedAt == null

    /** Every step done: Liquid's block on Liquid Testnet, the payout on mainnet. */
    val isFinished: Boolean get() = finishedAt != null

    /** SideSwap said it will not pay this swap out. */
    val sideSwapFailed: Boolean get() = swap && sideSwapFailedAt != null && payoutAt == null

    /** The move has come to its end, paid out or not: nothing more will happen. */
    val hasEnded: Boolean get() = isFinished || sideSwapFailed

    /** The SideSwap step under way, if one is. */
    val runningSideSwapStep: Kind?
        get() {
            if (!swap || hasEnded) return null
            return steps.lastOrNull { it.kind.isSideSwap && it.isRunning }?.kind
        }

    val finishedAt: Long?
        get() = if (seenAt == null) null else if (swap) payoutAt else blockAt

    /** Seconds from the broadcast to the last step, or to [now] while it runs. */
    fun total(now: Long): Double {
        val end = finishedAt ?: sideSwapFailedAt?.takeIf { sideSwapFailed } ?: now
        return max(end - broadcastStartedAt, 0L) / 1000.0
    }

    /**
     * The swap has taken longer than SideSwap's usual time and has not paid
     * out. Counted from the broadcast, a real time even for a move picked up
     * partway, since it comes from the saved order.
     */
    fun isPastSideSwapUsualTime(now: Long): Boolean {
        if (!swap || hasEnded) return false
        return now - broadcastStartedAt > USUAL_SIDESWAP_MILLIS
    }

    /**
     * Whether a SideSwap step offers a way to SideSwap's support: the one
     * running once the swap is past its usual time, or the one that failed.
     */
    fun offersSideSwapContact(kind: Kind, now: Long): Boolean {
        if (!kind.isSideSwap) return false
        if (sideSwapFailed) return kind == Kind.Payout
        return isPastSideSwapUsualTime(now) && runningSideSwapStep == kind
    }

    val checksPassed: Int
        get() = (witnessChecks ?: emptyList()).count { it } + (if (blockAt != null) 1 else 0)

    val witnessFailures: Int get() = (witnessChecks ?: emptyList()).count { !it }

    /** Where Blockstream's explorer shows the spend: Liquid for a swap, Liquid Testnet otherwise. */
    val network: LiquidNetwork get() = if (swap) LiquidNetwork.Mainnet else LiquidNetwork.Testnet

    // region Words

    /**
     * The card's title, the same in every state: the steps are Blockstream's
     * reading of the move. SideSwap's steps are marked, and the note under
     * the timeline says whose they are.
     */
    val title: String get() = TITLE

    /** The folded card's line: the checks, how long it all took, and when it was done. */
    val finishedLine: String get() = finishedLine()

    fun finishedLine(nowMillis: Long = System.currentTimeMillis(), dates: DateDisplay = DateDisplay()): String {
        val time = if (showsTotal) {
            ", " + duration(total(finishedAt ?: nowMillis)) + (finishedAt?.let { ", " + RailStamp.doneAt(it, nowMillis, dates) } ?: "")
        } else {
            ""
        }
        val failed = CHECK_COUNT - checksPassed
        if (failed == 0) return "Passed all $CHECK_COUNT checks$time"
        return "$failed of $CHECK_COUNT checks did not pass$time"
    }

    fun stepTitle(kind: Kind): String = when (kind) {
        Kind.Sent -> "Sent to Liquid"
        Kind.Seen -> "Seen by Blockstream"
        Kind.Checks -> "Signature checked"
        Kind.Block -> "In a Liquid block"
        Kind.SideSwapBlocks -> if (sideSwapBlocks == 2) "A second Liquid block" else "$sideSwapBlocks Liquid blocks"
        Kind.Payout -> "Bitcoin sent to your wallet"
    }

    /** What a step says once it is done. */
    fun doneLine(kind: Kind): String = when (kind) {
        Kind.Sent -> TransactionDisplay.middleTruncated(txid)
        Kind.Seen -> when {
            readAfterwards -> "Read from Blockstream's Liquid API"
            blockAt != null && seenAt != null && blockAt <= seenAt -> "Already in a Liquid block"
            else -> "In the Liquid mempool"
        }
        Kind.Checks -> {
            val count = witnessChecks?.size ?: WITNESS_CHECK_COUNT
            when (val failed = witnessFailures) {
                0 -> "$count of $count checks passed"
                1 -> "1 check did not pass"
                else -> "$failed checks did not pass"
            }
        }
        Kind.Block -> blockHeight?.let { "Block ${grouped(it)}" } ?: "In a block"
        Kind.SideSwapBlocks -> blockHeight?.let { "Block ${grouped(it + max(sideSwapBlocks - 1, 0))}, SideSwap pays out" } ?: "SideSwap pays out"
        Kind.Payout -> when {
            sideSwapFailed -> "SideSwap says the amount was too small to pay out"
            payoutTxid != null -> "Payout ${TransactionDisplay.middleTruncated(payoutTxid)}"
            else -> "Paid out"
        }
    }

    /**
     * What a step says while it runs. [lastBlock] is the newest Liquid block
     * felt knows of, for when the next one is due.
     */
    fun runningLine(kind: Kind, now: Long, lastBlock: Long?, blockstreamUnreachable: Boolean = false): String = when (kind) {
        Kind.Sent -> "Broadcasting"
        Kind.Seen -> when {
            !blockstreamUnreachable -> "Reading Blockstream's Liquid API"
            readAfterwards -> "Couldn't reach Blockstream"
            else -> "Couldn't reach Blockstream, trying again"
        }
        Kind.Checks -> "Reading the witness"
        Kind.Block -> "Next Liquid block ${nextBlock(now, lastBlock)}"
        Kind.SideSwapBlocks -> when {
            isPastSideSwapUsualTime(now) -> PAST_USUAL_LINE
            else -> {
                val more = max(sideSwapBlocks - 1, 1)
                val wait = if (more == 1) "one more" else "$more more"
                "SideSwap waits for $wait, ${nextBlock(now, blockAt ?: lastBlock)}"
            }
        }
        // Said plainly whose step it is and what SideSwap last said: its
        // payout has no usual time to promise. Past SideSwap's own usual
        // time, it says so, and that felt is still watching.
        Kind.Payout -> when {
            isPastSideSwapUsualTime(now) -> PAST_USUAL_LINE
            sideSwapState == "Processing" -> "Waiting for SideSwap, which is processing the payout"
            else -> "Waiting for SideSwap to send your bitcoin"
        }
    }

    // endregion

    companion object {
        const val TITLE = "Checked by Blockstream"

        /** Under the rail, on mainnet: whose the asterisked steps are. */
        const val SIDESWAP_NOTE = "SideSwap's steps. Blockstream checks the spend on Liquid; SideSwap swaps it back to bitcoin."

        /** Under a SideSwap step that is late or failed: copies the order ID and opens SideSwap's support page. */
        const val CONTACT_SIDESWAP = "Contact SideSwap"

        /** SideSwap's support form, which asks for a transaction ID and answers within a day. */
        const val SIDESWAP_SUPPORT_URL = "https://sideswap.io/support/"

        /** A SideSwap step past SideSwap's usual time: plain, without alarm. */
        const val PAST_USUAL_LINE = "Slower than SideSwap's usual 30 minutes. felt is still watching"

        /**
         * How long SideSwap's payout usually takes once Liquid has the spend.
         * SideSwap's API documentation: a peg-out its hot wallet can cover is
         * paid after two Liquid confirmations, about two minutes; a larger one
         * is usually paid within 20 to 30 minutes. So past half an hour from
         * the spend is past SideSwap's own normal.
         */
        const val USUAL_SIDESWAP_MILLIS = 30 * 60 * 1000L

        /** Blockstream's six checks: the five on the witness and the block. */
        const val CHECK_COUNT = 6
        const val WITNESS_CHECK_COUNT = 5

        /** A Liquid block comes every minute, in seconds. */
        const val BLOCK_INTERVAL = 60.0

        private fun grouped(value: Int): String = "%,d".format(Locale.getDefault(), value)

        /**
         * When the next Liquid block is due, from the newest one felt knows of:
         * "in about 30 s", or "any moment now" in the few seconds either side of
         * the minute (felt looks for the block every 5 seconds, so it may have
         * come and not yet been seen).
         */
        fun nextBlock(now: Long, lastBlock: Long?): String {
            if (lastBlock == null) return "within about a minute"
            val since = (now - lastBlock) / 1000.0
            val phase = since % BLOCK_INTERVAL
            val into = if (phase < 0) phase + BLOCK_INTERVAL else phase
            if (into < 8 || into > BLOCK_INTERVAL - 6) return "any moment now"
            val left = BLOCK_INTERVAL - into
            return "in about ${ceil(left / 10).toInt() * 10} s"
        }

        /** "0.9 s" for a finished step under ten seconds, "38 s", "2 min 12 s", "2 h 14 min". */
        fun duration(seconds: Double): String {
            val s = max(seconds, 0.0)
            if (s < 10) return String.format(Locale.getDefault(), "%.1f s", s)
            return wholeDuration(s.toInt())
        }

        /** A running clock in whole seconds, so it does not flicker. */
        fun runningDuration(seconds: Double): String = wholeDuration(max(seconds, 0.0).toInt())

        /** A slow payout runs for hours: hours and minutes then, no seconds. */
        private fun wholeDuration(whole: Int): String = when {
            whole < 60 -> "$whole s"
            whole >= 3_600 -> "${whole / 3_600} h ${whole % 3_600 / 60} min"
            else -> "${whole / 60} min ${whole % 60} s"
        }

        /** The same, spoken. */
        fun spokenDuration(seconds: Double): String {
            val s = max(seconds, 0.0)
            if (s < 10) {
                val tenths = String.format(Locale.getDefault(), "%.1f", s)
                return "$tenths seconds"
            }
            val whole = s.toInt()
            fun unit(count: Int, one: String) = if (count == 1) "1 $one" else "$count ${one}s"
            if (whole >= 3_600) {
                val hours = unit(whole / 3_600, "hour")
                val minutes = whole % 3_600 / 60
                return if (minutes == 0) hours else "$hours, ${unit(minutes, "minute")}"
            }
            val minutes = whole / 60
            val rest = whole % 60
            val secondsPart = unit(rest, "second")
            if (minutes == 0) return secondsPart
            val minutesPart = unit(minutes, "minute")
            return if (rest == 0) minutesPart else "$minutesPart, $secondsPart"
        }

        /**
         * The rail for a receipt, built from Blockstream's record of the
         * spend [txid], with no times: a move felt did not watch, or the
         * payment into the vault (iOS `ShrincsMoveTimeline.record`). Null
         * [check] while Blockstream has not answered.
         */
        fun record(txid: String, check: BlockstreamEsploraCheck?): ShrincsMoveTimeline {
            // Long ago, and picked up just after: every step done shows no time, and no total.
            val then = 0L
            val timeline = ShrincsMoveTimeline(
                txid = txid,
                broadcastStartedAt = then,
                sentAt = then,
                lookupStartedAt = then,
                resumedAt = then + 1_000,
                readAfterwards = true,
            )
            check ?: return timeline
            val seen = timeline.copy(seenAt = then, witnessChecks = check.witnessChecks)
            return if (check.confirmed) seen.copy(blockAt = then + 500, blockHeight = check.blockHeight) else seen
        }

        const val SAMPLE_TXID = "c9ba05b2d46ccbfe718543e0393e3429146a6976368d1d8686aa59fb2093661f"
        const val SAMPLE_PAYOUT_TXID = "7f3ac1d0b2e94a51c6d7a8e3f0b1c2d3e4f5a6b7c8d9e0f1a2b3c4d5e09c21e4"
        const val SAMPLE_ORDER_ID = "c328f861519afb1847ca306a0022fc7201e207215c2a651c2e3e7f7b0152c4da"

        /**
         * A move for the catalogue: finished, or seen and waiting for its
         * block. With [swap], a mainnet move through SideSwap.
         */
        fun sample(finished: Boolean = true, swap: Boolean = false, now: Long = System.currentTimeMillis()): ShrincsMoveTimeline {
            val start = now - (if (finished) 140_000L else 22_000L)
            val t = ShrincsMoveTimeline(
                txid = SAMPLE_TXID,
                swap = swap,
                broadcastStartedAt = start,
                sentAt = start + 400,
                lookupStartedAt = start + 1_300,
                seenAt = start + 2_200,
                witnessChecks = List(WITNESS_CHECK_COUNT) { true },
                sideSwapOrderId = if (swap) SAMPLE_ORDER_ID else null,
            )
            if (!finished) return t
            if (!swap) return t.copy(blockAt = start + 40_000, blockHeight = 2_738_390)
            return t.copy(
                blockAt = start + 40_000,
                blockHeight = 3_412_880,
                sideSwapBlocksAt = start + 97_000,
                payoutAt = start + 128_000,
                payoutTxid = SAMPLE_PAYOUT_TXID,
            )
        }

        /**
         * A mainnet move whose payout is past SideSwap's usual time, or that
         * SideSwap said it will not pay, for the catalogue.
         */
        fun lateSample(failed: Boolean = false, now: Long = System.currentTimeMillis()): ShrincsMoveTimeline {
            val start = now - (2 * 60 * 60 + 14 * 60) * 1000L
            return ShrincsMoveTimeline(
                txid = SAMPLE_TXID,
                swap = true,
                broadcastStartedAt = start,
                sentAt = start + 400,
                lookupStartedAt = start + 1_300,
                seenAt = start + 2_200,
                witnessChecks = List(WITNESS_CHECK_COUNT) { true },
                blockAt = start + 40_000,
                blockHeight = 3_412_880,
                sideSwapBlocksAt = start + 97_000,
                sideSwapState = if (failed) SideSwapPegs.NOT_PAID_STATE else "Processing",
                sideSwapOrderId = SAMPLE_ORDER_ID,
                sideSwapFailedAt = if (failed) start + 99_000 else null,
            )
        }
    }
}
