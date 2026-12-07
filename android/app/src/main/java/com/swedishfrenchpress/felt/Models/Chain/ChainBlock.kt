package com.swedishfrenchpress.felt.Models.Chain

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A block on the chain, as the confirmation views show it: its height and
 * when it was mined. Nothing else about it is shown.
 */
data class ChainBlock(
    val height: Long,
    /** The time its miner put in it. Good to the minute, which is all it is shown to. */
    val timeMillis: Long,
) {
    companion object {
        @Serializable
        private data class Entry(val height: Long, val timestamp: Long)

        private val json = Json { ignoreUnknownKeys = true }

        /**
         * Reads an Esplora server's answer to `GET /blocks`: the newest
         * blocks, newest first. Anything else in each entry is ignored. The
         * answer is put in height order, newest first, whatever order it
         * came in. Throws on anything that is not a block list.
         */
        fun decodeEsploraBlocks(text: String): List<ChainBlock> {
            val entries = json.decodeFromString<List<Entry>>(text)
            val seen = HashSet<Long>()
            return entries
                .filter { seen.add(it.height) }
                .map { ChainBlock(it.height, it.timestamp * 1000) }
                .sortedByDescending { it.height }
        }
    }
}
