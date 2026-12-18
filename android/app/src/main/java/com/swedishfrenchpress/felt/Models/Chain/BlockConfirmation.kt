package com.swedishfrenchpress.felt.Models.Chain

import com.swedishfrenchpress.felt.Core.Bitcoin.MempoolHistogram
import com.swedishfrenchpress.felt.Core.DateDisplay
import com.swedishfrenchpress.felt.ui.vault.VaultExplainer
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.Instant
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * What the block confirmation card shows: the payment being waited on, set
 * beside the newest blocks on the chain, and a stage with one line under it
 * saying where it stands. Worked out here from plain values so it can be
 * tested without a screen; `BlockConfirmationCard` draws it. The twin of iOS
 * `BlockConfirmation` (DESIGN.md, Block confirmation card).
 *
 * The card has these scenes:
 * - **The strip:** four blocks. While a payment waits, the first is the
 *   payment itself, set a little apart, and the other three are the newest
 *   blocks, newest first. Once it is in a block, that block takes its place
 *   in the chain and newer blocks come in ahead of it.
 * - **Guarding:** once the vault's own block has left the strip, the strip
 *   gives way to the vault's 79 secrets, a grid in which a padlock is drawn
 *   one tone brighter.
 * - **Settled:** once a payment's own block has left the strip, the strip
 *   gives way to that green block alone.
 * - **Checked:** the vault's bitcoin back and settled: its grid with a check.
 */
data class BlockConfirmation(
    val scene: Scene,
    val items: List<Item>,
    /** The payment's own block leads the strip and stands apart from the chain. */
    val leads: Boolean,
    /** The stage, centred under the blocks. */
    val title: String,
    /**
     * One line under it saying where it stands. A waiting payment's time to go
     * is under its own block, not here.
     */
    val detail: String,
) {
    /** The payment, told the way the card tells it. */
    sealed interface Story {
        /** An ordinary payment, sent or received. */
        data class Payment(
            val isIncoming: Boolean,
            val sentAtMillis: Long,
            /**
             * How long a payment like it usually waits for its block. Unknown
             * for a payment someone else made, whose fee the wallet cannot see.
             */
            val expectedWaitMillis: Long? = null,
            /** The height of its block, once it is in one. */
            val confirmedHeight: Long? = null,
            /** The time of its block, once it is in one. */
            val confirmedAtMillis: Long? = null,
            /** What it brings in, in sat, for an incoming payment: written on its block while it waits. */
            val amount: Long? = null,
        ) : Story

        /** The quantum vault, at one stage of its journey. */
        data class Vault(
            val stage: VaultStage,
            /** The payment being waited on, while one is. */
            val sentAtMillis: Long? = null,
            val expectedWaitMillis: Long? = null,
            /** The block that took the bitcoin in. */
            val inHeight: Long? = null,
            /** The block that took the vault's spend. */
            val outHeight: Long? = null,
            /** The tries so far, while searching, and the tries it takes on average. */
            val tries: Long = 0,
            val expectedTries: Double = 0.0,
            /** What is moving, in sat: written on the waiting block. */
            val amount: Long? = null,
        ) : Story
    }

    enum class VaultStage { MovingIn, Protected, Searching, Sending, MovingOut, MovedOut }

    sealed interface Scene {
        data object Strip : Scene

        /** The vault, its own block gone from the strip, [blocks] after it. */
        data class Guarding(val blocks: Int) : Scene

        /** The payment, its own block gone from the strip. */
        data object Settled : Scene

        /**
         * The vault's bitcoin back in the wallet, its block gone from the
         * strip: the vault's grid with a green check where its padlock stood.
         */
        data object Checked : Scene
    }

    /** One block in the strip. */
    data class Item(
        /**
         * Stays the same while a block moves along the strip and while the
         * payment goes from waiting to in a block, so it changes in place.
         */
        val id: String,
        val kind: Kind,
        /** The height, or what the block is to you. */
        val top: String,
        /** When it was mined. On a waiting payment, when it is due or how late it is. */
        val bottom: String,
        /** A waiting payment gone late: its time is drawn in the caution colour. */
        val bottomIsCaution: Boolean = false,
        /** The amount written on a waiting block of your own. */
        val mark: String? = null,
        val spoken: String,
    )

    sealed interface Kind {
        /**
         * The payment, not yet in a block. [fill] runs from 0 when it is sent
         * to 1 when it is due; it is held below 1 when no one knows when it is due.
         */
        data class Waiting(val fill: Double) : Kind

        /** The phone looking for the vault's spend. */
        data object Searching : Kind

        /** Somebody else's block. */
        data object Mined : Kind

        /** The block with the payment in it. */
        data object Yours : Kind

        /** The block that took the bitcoin into the vault, while it is there. */
        data object Vault : Kind
    }

    /** What a screen reader says for the whole card. */
    val spoken: String
        get() {
            val blocks = if (scene == Scene.Strip) items.map { it.spoken } else emptyList()
            // Each part without its own full stop, so a sentence that ends
            // in one is not read with two.
            return (listOf(title, detail) + blocks).map { it.trimEnd('.') }.filter { it.isNotEmpty() }
                .joinToString(". ")
        }

    companion object {
        /**
         * The share of the strip's fill a payment of unknown timing reaches,
         * so a full block always means late and nothing claims that without knowing.
         */
        const val UNKNOWN_FILL_CEILING = 0.85

        /**
         * When a payment of unknown timing is treated as due, only for its
         * fill: one block, ten minutes where the network's own time is not given.
         */
        const val ASSUMED_WAIT_MILLIS = 10 * 60_000L

        /** A minute's grace before a payment counts as late. */
        const val LATE_GRACE_MILLIS = 60_000L

        /** The strip shows four blocks; a block this many behind the newest has left it. */
        const val STRIP_DEPTH = 4

        /**
         * With no blocks known, a payment confirmed this long ago is taken to
         * have left the strip: four blocks, at ten minutes each.
         */
        const val SETTLED_AFTER_MILLIS = 40 * 60_000L

        /**
         * Works the card out for [story], beside [blocks] (newest first), at
         * [nowMillis]. [blockIntervalMillis] is the network's usual block
         * time; ten minutes unless the network says otherwise. With no blocks
         * known, a payment confirmed four of them ago is taken to have left
         * the strip.
         */
        fun of(
            story: Story,
            blocks: List<ChainBlock>,
            nowMillis: Long,
            dates: DateDisplay = DateDisplay(),
            blockIntervalMillis: Long = MempoolHistogram.BLOCK_INTERVAL_MILLIS,
        ): BlockConfirmation = Builder(blocks, nowMillis, dates, blockIntervalMillis).build(story)

        // region Words

        private val grouped: DecimalFormat
            get() = DecimalFormat("#,##0.##", DecimalFormatSymbols(Locale.US))

        fun number(value: Double): String = grouped.format(value)

        fun height(height: Long): String = number(height.toDouble())

        /**
         * An amount small enough for a block's face: in full up to 99,999,
         * then "250k", "1.25M", "10M". The exact amount is the large one above the card.
         */
        fun compactAmount(sats: Long): String {
            fun short(value: Double): String {
                val places = if (value < 10) 2 else if (value < 100) 1 else 0
                val down = BigDecimal(value).setScale(places, RoundingMode.DOWN).toDouble()
                return number(down)
            }
            val value = sats.toDouble()
            return when {
                sats < 100_000 -> number(value)
                sats < 1_000_000 -> short(value / 1_000) + "k"
                sats < 1_000_000_000 -> short(value / 1_000_000) + "M"
                else -> short(value / 1_000_000_000) + "B"
            }
        }

        /** "1 block", "12 blocks". */
        fun blocksText(count: Int): String = if (count == 1) "1 block" else "${number(count.toDouble())} blocks"

        /**
         * "Dec 6, 9:12 PM" ("6 Dec, 21:12" by the phone's region and clock);
         * the year too in another year, which would otherwise read as this one.
         */
        fun settledDate(millis: Long, nowMillis: Long, dates: DateDisplay = DateDisplay()): String {
            val zone = dates.zone
            val sameYear = Instant.ofEpochMilli(millis).atZone(zone).year == Instant.ofEpochMilli(nowMillis).atZone(zone).year
            val day = if (sameYear) dates.monthDay(millis) else dates.date(millis)
            return "$day, ${dates.time(millis)}"
        }

        /**
         * "just now", "4 min ago", "2 h ago", "3 d ago", then the date: a
         * server that has not answered for days, or Regtest's genesis block
         * from 2011, never reads "312 h ago".
         */
        fun ago(millis: Long, nowMillis: Long, dates: DateDisplay = DateDisplay()): String {
            val minutes = ((nowMillis - millis) / 60_000L).toInt()
            return when {
                minutes < 1 -> "just now"
                minutes < 90 -> "$minutes min ago"
                minutes < 48 * 60 -> "${minutes / 60} h ago"
                minutes < 30 * 24 * 60 -> "${minutes / (24 * 60)} d ago"
                else -> dates.date(millis)
            }
        }

        /** "16 min late", "2 h late", "3 d late": the steps of [ago]. */
        fun lateText(minutes: Int): String = when {
            minutes < 90 -> "$minutes min late"
            minutes < 48 * 60 -> "${minutes / 60} h late"
            else -> "${minutes / (24 * 60)} d late"
        }

        /**
         * Whole minutes past due, once a payment is late: past due and its
         * grace, and, when the newest blocks are known, the block it was due in
         * has come without it. Blocks come at random, ten minutes apart only on
         * average, so the clock alone never calls a payment late while no block
         * has come to leave it out: until one does, it is "due now".
         *
         * The blocks due are its wait in blocks of [blockIntervalMillis]. When
         * every known block came after it was sent, more may have come than
         * the list holds, so the clock decides; with no blocks known at all,
         * likewise.
         */
        fun minutesLate(
            sentAtMillis: Long,
            expectedMillis: Long?,
            nowMillis: Long,
            blocks: List<ChainBlock> = emptyList(),
            blockIntervalMillis: Long = MempoolHistogram.BLOCK_INTERVAL_MILLIS,
        ): Int? {
            expectedMillis ?: return null
            val over = nowMillis - sentAtMillis - expectedMillis
            if (over < LATE_GRACE_MILLIS) return null
            val since = blocks.count { it.timeMillis > sentAtMillis }
            val due = max(1, (expectedMillis.toDouble() / blockIntervalMillis).roundToInt())
            if (since < due && since < blocks.size) return null
            return (over / 60_000L).toInt()
        }

        fun fill(
            sentAtMillis: Long,
            expectedMillis: Long?,
            nowMillis: Long,
            blockIntervalMillis: Long = ASSUMED_WAIT_MILLIS,
        ): Double {
            val elapsed = max(0L, nowMillis - sentAtMillis).toDouble()
            if (expectedMillis == null || expectedMillis <= 0L) {
                return min(UNKNOWN_FILL_CEILING, elapsed / blockIntervalMillis * UNKNOWN_FILL_CEILING)
            }
            return min(1.0, elapsed / expectedMillis)
        }

        /**
         * "in 6 min", "in 3 h", "due now" once its time has passed with no
         * block to leave it out, or nothing when no one knows.
         */
        fun dueText(sentAtMillis: Long, expectedMillis: Long?, nowMillis: Long): String {
            expectedMillis ?: return ""
            val left = (expectedMillis - (nowMillis - sentAtMillis)).toDouble()
            if (left <= 0.0) return "due now"
            val minutes = max(1L, ceil(left / 60_000.0).toLong())
            return if (minutes < 90) "in $minutes min" else "in ${(minutes / 60.0).roundToLong()} h"
        }

        /** "3.1 billion", "3.2 million", "640 thousand". */
        fun millionsText(tries: Long): String = when {
            tries >= 1_000_000_000L -> String.format(Locale.US, "%.1f billion", tries / 1_000_000_000.0)
            tries >= 1_000_000L -> String.format(Locale.US, "%.1f million", tries / 1_000_000.0)
            else -> "${number((tries / 1_000).toDouble())} thousand"
        }

        // endregion
    }

    private class Builder(val blocks: List<ChainBlock>, val now: Long, val dates: DateDisplay, val blockInterval: Long) {
        val newest = blocks.firstOrNull()
        val next = newest?.let { it.height + 1 }

        /** How many blocks have come after [height]; null when no blocks are known. */
        fun depth(height: Long): Int? {
            val tip = newest ?: return null
            return if (tip.height > height) (tip.height - height).toInt() else 0
        }

        fun hasLeft(height: Long, at: Long?): Boolean {
            depth(height)?.let { return it >= STRIP_DEPTH }
            return at?.let { now - it >= STRIP_DEPTH * blockInterval } ?: false
        }

        /** The time under a waiting block: when it is due, or how late it is. */
        fun due(sentAt: Long?, expected: Long?): String {
            if (sentAt == null || expected == null) return ""
            minutesLate(sentAt, expected, now, blocks, blockInterval)?.let { late ->
                return lateText(late)
            }
            return dueText(sentAt, expected, now)
        }

        fun isLate(sentAt: Long?, expected: Long?): Boolean =
            sentAt != null && minutesLate(sentAt, expected, now, blocks, blockInterval) != null

        /** "14:01", the clock time a waiting payment is due, when anyone knows. */
        fun dueBy(sentAt: Long?, expected: Long?): String? {
            if (sentAt == null || expected == null) return null
            return dates.time(sentAt + expected)
        }

        fun lateDetail(): String =
            (newest?.let { "Not in block ${height(it.height)}. " } ?: "") +
                "Fees went up after it was sent, so it goes through once they come back down."

        /** " 2 blocks have come since." */
        fun since(height: Long): String {
            val tip = newest ?: return ""
            if (tip.height <= height) return ""
            val count = tip.height - height
            return if (count == 1L) " 1 block has come since." else " $count blocks have come since."
        }

        private class Lead(
            val id: String,
            val kind: Kind,
            val top: String,
            val sentAt: Long?,
            val expected: Long?,
            val amount: Long?,
        )

        private class Mark(val id: String, val kind: Kind, val top: String)

        fun build(story: Story): BlockConfirmation {
            var lead: Lead? = null
            val marks = mutableMapOf<Long, Mark>()
            var scene: Scene = Scene.Strip
            val title: String
            var detail: String

            when (story) {
                is Story.Payment -> {
                    val confirmed = story.confirmedHeight != null || story.confirmedAtMillis != null
                    val confirmedHeight = story.confirmedHeight
                    if (confirmed && confirmedHeight == null) {
                        // In a block the wallet knows only the time of: settled, by that time.
                        scene = Scene.Settled
                        title = "Settled"
                        detail = story.confirmedAtMillis?.let { "On ${settledDate(it, now, dates)}." } ?: ""
                    } else if (confirmedHeight != null) {
                        title = "In block ${height(confirmedHeight)}"
                        marks[confirmedHeight] = Mark("tx", Kind.Yours, "Yours")
                        if (hasLeft(confirmedHeight, story.confirmedAtMillis)) {
                            scene = Scene.Settled
                            detail = story.confirmedAtMillis?.let { "Settled ${settledDate(it, now, dates)}." } ?: "Settled."
                        } else {
                            detail = (if (story.isIncoming) "It counts toward your balance now." else "It is in the chain now.") +
                                since(confirmedHeight)
                        }
                    } else {
                        title = if (story.isIncoming) "Pending" else "Waiting for a block"
                        lead = Lead(
                            "tx", Kind.Waiting(0.0), "Yours", story.sentAtMillis, story.expectedWaitMillis,
                            if (story.isIncoming) story.amount else null,
                        )
                        val time = dueBy(story.sentAtMillis, story.expectedWaitMillis)
                        detail = when {
                            isLate(story.sentAtMillis, story.expectedWaitMillis) -> lateDetail()
                            story.isIncoming -> "Added to your balance once it is in a block."
                            time != null -> "Expected by $time."
                            else -> next?.let { "Block ${height(it)} is next." } ?: ""
                        }
                    }
                }

                is Story.Vault -> {
                    story.inHeight?.let { inHeight ->
                        // The vault's own block: locked while the bitcoin is in
                        // it, an ordinary block once the bitcoin has left.
                        marks[inHeight] = when (story.stage) {
                            VaultStage.Protected, VaultStage.Searching -> Mark("in", Kind.Vault, "Vault")
                            else -> Mark("in", Kind.Mined, height(inHeight))
                        }
                    }
                    if (story.outHeight != null && story.stage == VaultStage.MovedOut) {
                        marks[story.outHeight] = Mark("out", Kind.Yours, "Yours")
                    }
                    val late = isLate(story.sentAtMillis, story.expectedWaitMillis)
                    val time = dueBy(story.sentAtMillis, story.expectedWaitMillis)
                    when (story.stage) {
                        VaultStage.MovingIn -> {
                            lead = Lead("in", Kind.Waiting(0.0), "Into vault", story.sentAtMillis, story.expectedWaitMillis, story.amount)
                            title = "Moving in"
                            detail = when {
                                late -> lateDetail()
                                time != null -> "Protected by about $time."
                                else -> "Protected once it is in a block."
                            }
                        }

                        VaultStage.Protected -> {
                            title = "Protected"
                            val inHeight = story.inHeight
                            val count = inHeight?.let { depth(it) }
                            scene = Scene.Guarding(count ?: 0)
                            if (inHeight != null && count != null && count > 0) {
                                detail = "Locked by hashes since block ${height(inHeight)}, ${blocksText(count)} ago. Only your 12 words can open it."
                            } else if (inHeight != null) {
                                detail = "Locked by hashes in block ${height(inHeight)}. Only your 12 words can open it."
                            } else {
                                detail = "Locked by hashes. Only your 12 words can open it."
                            }
                        }

                        VaultStage.Searching -> {
                            lead = Lead("out", Kind.Searching, "Opening", null, null, null)
                            title = "Searching"
                            var tries = if (story.tries > 0) {
                                "${millionsText(story.tries).replaceFirstChar { it.uppercaseChar() }} tries so far"
                            } else {
                                ""
                            }
                            if (story.expectedTries > 0) {
                                val average = VaultExplainer.triesText(story.expectedTries).removePrefix("about ")
                                tries += if (tries.isEmpty()) "About $average tries on average" else ", about $average on average"
                            }
                            detail = (if (tries.isEmpty()) "" else "$tries. ") + "Keep felt open."
                        }

                        VaultStage.Sending -> {
                            // Found and kept, being handed to the network: not on
                            // its way until the server has it, so no time is promised yet.
                            lead = Lead("out", Kind.Waiting(0.0), "Out of vault", null, null, story.amount)
                            title = "Sending"
                            detail = "Handing the vault's spend to the network. Nothing has left your phone until it does."
                        }

                        VaultStage.MovingOut -> {
                            lead = Lead("out", Kind.Waiting(0.0), "Out of vault", story.sentAtMillis, story.expectedWaitMillis, story.amount)
                            title = "Moving out"
                            detail = when {
                                late -> lateDetail()
                                time != null -> "Back in your wallet by about $time."
                                else -> "Back in your wallet once it is in a block."
                            }
                        }

                        VaultStage.MovedOut -> {
                            title = "Back in your wallet"
                            val outHeight = story.outHeight
                            if (outHeight != null && hasLeft(outHeight, null)) {
                                scene = Scene.Checked
                                detail = "Settled in block ${height(outHeight)}. This vault is used up."
                            } else if (outHeight != null) {
                                detail = "In block ${height(outHeight)}. This vault is used up."
                            } else {
                                detail = "This vault is used up. felt makes a new one next time."
                            }
                        }
                    }
                }
            }

            // The chain: the newest blocks, with any block of ours the server
            // has not listed yet put in its place, so ours never waits on that list.
            val chain = blocks.toMutableList()
            for (markHeight in marks.keys.sorted()) {
                if (chain.none { it.height == markHeight } && markHeight > (newest?.height ?: 0L)) {
                    chain.add(0, ChainBlock(markHeight, now))
                }
            }
            chain.sortByDescending { it.height }

            val items = mutableListOf<Item>()
            lead?.let { lead ->
                val kind = if (lead.kind is Kind.Waiting) {
                    Kind.Waiting(lead.sentAt?.let { fill(it, lead.expected, now, blockInterval) } ?: 0.0)
                } else {
                    lead.kind
                }
                val whenText = due(lead.sentAt, lead.expected)
                val state = if (kind == Kind.Searching) "searching" else "not in a block yet"
                items += Item(
                    id = lead.id,
                    kind = kind,
                    top = lead.top,
                    bottom = whenText,
                    bottomIsCaution = isLate(lead.sentAt, lead.expected),
                    mark = lead.amount?.let(::compactAmount),
                    spoken = listOf(lead.top, state, whenText).filter { it.isNotEmpty() }.joinToString(", "),
                )
            }
            for (block in chain.take(if (lead == null) 4 else 3)) {
                val ago = ago(block.timeMillis, now, dates)
                val mark = marks[block.height]
                items += if (mark != null) {
                    Item(mark.id, mark.kind, mark.top, ago, spoken = "${mark.top}, block ${height(block.height)}, $ago")
                } else {
                    Item(
                        "h${block.height}", Kind.Mined, height(block.height), ago,
                        spoken = "Block ${height(block.height)}, $ago",
                    )
                }
            }

            return BlockConfirmation(
                scene = scene,
                items = items,
                leads = lead != null,
                title = title,
                detail = detail,
            )
        }
    }
}
