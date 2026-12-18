package com.swedishfrenchpress.felt.Models.Chain

import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.DateDisplay
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * What Home shows while the wallet has no activity: the next block, filling
 * as the minutes since the newest block pass, beside the three newest
 * blocks, and nothing else (DESIGN.md, "Empty states"). Worked out here from
 * plain values so it can be tested; `NewestBlocksStrip` draws it. The twin of
 * iOS `NewestBlocks`.
 */
data class NewestBlocks(
    val items: List<Item>,
    /** What a screen reader says for the whole strip. */
    val spoken: String,
) {
    /** One block in the strip. */
    data class Item(
        /** The block's height, so the next block stays the same block once it is found and moves into the chain. */
        val id: String,
        val kind: Kind,
        /** The height. Empty on a placeholder. */
        val top: String,
        /** When it was mined, or when the next one is likely. Empty on a placeholder. */
        val bottom: String,
    )

    sealed interface Kind {
        /** The block being mined now. [fill] rises with the minutes since the newest block and stops at [FILL_CEILING]. */
        data class Next(val fill: Double) : Kind

        /** A block on the chain. */
        data object Mined : Kind

        /** Nothing known yet, before the first answer from the server: the shape alone. The leading one is glass. */
        data class Placeholder(val leading: Boolean) : Kind
    }

    companion object {
        /** The next block and the three newest. */
        const val SLOTS = 4

        /** About how many minutes apart blocks come on [network]. An average, never a promise. */
        fun usualGap(network: BitcoinNetwork): Double = network.blockIntervalMillis / 60_000.0

        /**
         * The next block's liquid stops here, as a waiting block's does when
         * no one knows when it is due: a full block would claim it is late.
         */
        const val FILL_CEILING = BlockConfirmation.UNKNOWN_FILL_CEILING

        fun of(
            blocks: List<ChainBlock>,
            network: BitcoinNetwork,
            nowMillis: Long,
            dates: DateDisplay = DateDisplay(),
            serverUnreachable: Boolean = false,
        ): NewestBlocks {
            val newest = blocks.take(SLOTS - 1)
            val tip = newest.firstOrNull()
                ?: return NewestBlocks(
                    items = (0 until SLOTS).map { Item("p$it", Kind.Placeholder(leading = it == 0), "", "") },
                    spoken = if (serverUnreachable) "Newest blocks unavailable." else "Newest blocks, loading.",
                )
            // A miner's clock can run a little ahead; that block is just in.
            val minutes = max(0.0, (nowMillis - tip.timeMillis) / 60_000.0)
            val nextHeight = tip.height + 1
            val list = mutableListOf(
                Item(
                    id = "h$nextHeight",
                    kind = Kind.Next(upcomingFill(minutes, network)),
                    top = BlockConfirmation.height(nextHeight),
                    bottom = upcomingLabel(minutes, network),
                ),
            )
            list += newest.map {
                Item(
                    "h${it.height}", Kind.Mined, BlockConfirmation.height(it.height),
                    BlockConfirmation.ago(it.timeMillis, nowMillis, dates),
                )
            }
            while (list.size < SLOTS) list += Item("p${list.size}", Kind.Placeholder(leading = false), "", "")

            val next = "Next block ${BlockConfirmation.height(nextHeight)}, " + upcomingSpoken(minutes, network)
            val mined = list.filter { it.kind == Kind.Mined }.map { "Block ${it.top}, ${it.bottom}" }
            return NewestBlocks(list, (listOf(next) + mined).joinToString(". ") + ".")
        }

        /**
         * "in ~7 min" for the network's usual gap after the newest block, then
         * "soon" until a block is found. Never "late": blocks keep no
         * timetable. On Regtest a block comes only when someone mines one: "next".
         */
        fun upcomingLabel(minutesSinceNewest: Double, network: BitcoinNetwork): String {
            if (network == BitcoinNetwork.Regtest) return "next"
            val left = usualGap(network) - max(0.0, minutesSinceNewest)
            return if (left >= 1) "in ~${left.roundToInt()} min" else "soon"
        }

        /** How full the next block is: rising over the usual gap to the ceiling, then still. Empty on Regtest. */
        fun upcomingFill(minutesSinceNewest: Double, network: BitcoinNetwork): Double {
            if (network == BitcoinNetwork.Regtest) return 0.0
            return min(max(0.0, minutesSinceNewest) / usualGap(network), 1.0) * FILL_CEILING
        }

        private fun upcomingSpoken(minutesSinceNewest: Double, network: BitcoinNetwork): String {
            if (network == BitcoinNetwork.Regtest) return "when it is mined"
            val left = usualGap(network) - max(0.0, minutesSinceNewest)
            if (left < 1) return "soon"
            val whole = left.roundToInt()
            return "in about $whole ${if (whole == 1) "minute" else "minutes"}"
        }
    }
}
