package com.swedishfrenchpress.felt.Core.Shrincs

import com.swedishfrenchpress.felt.Core.DateDisplay
import com.swedishfrenchpress.felt.Core.RailStamp
import com.swedishfrenchpress.felt.Core.TransactionDisplay
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max

/**
 * A move back out of the Liquid vault, step by step, as it happened: when
 * each step began and ended (iOS `ShrincsMoveTimeline`). Every time is a real
 * event: nothing here is drawn for show. Times are milliseconds since the epoch.
 *
 * Android is Liquid Testnet only, so there are four steps: sent to Liquid,
 * seen by Blockstream, the signature checked by Blockstream, and in a Liquid
 * block. The iPhone's mainnet steps through SideSwap are not ported.
 */
data class ShrincsMoveTimeline(
    val txid: String,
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
        Sent, Seen, Checks, Block;

        /** Blockstream's own steps carry its mark. */
        val isBlockstream: Boolean get() = this == Seen || this == Checks || this == Block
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
            return listOf(
                Step(Kind.Sent, broadcastStartedAt, sentAt),
                Step(Kind.Seen, seenStart, seenAt),
                Step(Kind.Checks, seenAt, seenAt),
                Step(Kind.Block, seenAt ?: (if (blockAt != null) seenStart else null), blockAt),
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

    /** Every step done: Liquid's block, once Blockstream has seen the spend. */
    val isFinished: Boolean get() = finishedAt != null

    val finishedAt: Long? get() = if (seenAt == null) null else blockAt

    /** Seconds from the broadcast to the last step, or to [now] while it runs. */
    fun total(now: Long): Double = max((finishedAt ?: now) - broadcastStartedAt, 0L) / 1000.0

    val checksPassed: Int
        get() = (witnessChecks ?: emptyList()).count { it } + (if (blockAt != null) 1 else 0)

    val witnessFailures: Int get() = (witnessChecks ?: emptyList()).count { !it }

    // region Words

    /** The card's title, the same in every state: the steps are Blockstream's reading of the move. */
    val title: String get() = "Checked by Blockstream"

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
            val failed = witnessFailures
            when (failed) {
                0 -> "$count of $count checks passed"
                1 -> "1 check did not pass"
                else -> "$failed checks did not pass"
            }
        }
        Kind.Block -> blockHeight?.let { "Block ${"%,d".format(Locale.getDefault(), it)}" } ?: "In a block"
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
    }

    // endregion

    companion object {
        /** Blockstream's six checks: the five on the witness and the block. */
        const val CHECK_COUNT = 6
        const val WITNESS_CHECK_COUNT = 5

        /** A Liquid block comes every minute, in seconds. */
        const val BLOCK_INTERVAL = 60.0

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

        /** "0.9 s" for a finished step under ten seconds, "38 s", "2 min 12 s". */
        fun duration(seconds: Double): String {
            val s = max(seconds, 0.0)
            if (s < 10) return String.format(Locale.getDefault(), "%.1f s", s)
            if (s < 60) return "${s.toInt()} s"
            val whole = s.toInt()
            return "${whole / 60} min ${whole % 60} s"
        }

        /** A running clock in whole seconds, so it does not flicker. */
        fun runningDuration(seconds: Double): String {
            val s = max(seconds, 0.0)
            if (s < 60) return "${s.toInt()} s"
            val whole = s.toInt()
            return "${whole / 60} min ${whole % 60} s"
        }

        /** The same, spoken. */
        fun spokenDuration(seconds: Double): String {
            val s = max(seconds, 0.0)
            if (s < 10) {
                val tenths = String.format(Locale.getDefault(), "%.1f", s)
                return "$tenths seconds"
            }
            val whole = s.toInt()
            val minutes = whole / 60
            val rest = whole % 60
            val secondsPart = if (rest == 1) "1 second" else "$rest seconds"
            if (minutes == 0) return secondsPart
            val minutesPart = if (minutes == 1) "1 minute" else "$minutes minutes"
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

        /** A Liquid Testnet move, for the catalogue: finished, or seen and waiting for its block. */
        fun sample(finished: Boolean = true, now: Long = System.currentTimeMillis()): ShrincsMoveTimeline {
            val start = now - (if (finished) 140_000L else 22_000L)
            val t = ShrincsMoveTimeline(
                txid = SAMPLE_TXID,
                broadcastStartedAt = start,
                sentAt = start + 400,
                lookupStartedAt = start + 1_300,
                seenAt = start + 2_200,
                witnessChecks = List(WITNESS_CHECK_COUNT) { true },
            )
            if (!finished) return t
            return t.copy(blockAt = start + 40_000, blockHeight = 2_738_390)
        }
    }
}
