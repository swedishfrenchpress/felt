package com.swedishfrenchpress.felt.Core.Bitcoin

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Whether an address has ever been paid, as an Esplora server tells it. Asked
 * of an address that is meant to be paid once, such as a vault's.
 */
object AddressUse {
    @Serializable
    private data class Stats(
        @SerialName("tx_count")
        val txCount: Long,
    )

    @Serializable
    private data class Body(
        @SerialName("chain_stats")
        val chain: Stats,
        @SerialName("mempool_stats")
        val mempool: Stats,
    )

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Reads Esplora's `GET /address/:address`: used when any transaction, in
     * a block or waiting for one, pays the address or spends from it. Throws
     * on anything that does not say both counts, so an answer that cannot be
     * read is never taken for an address nobody has paid.
     */
    fun decodeEsplora(text: String): Boolean {
        val body = json.decodeFromString<Body>(text)
        require(body.chain.txCount >= 0L && body.mempool.txCount >= 0L) { "The server's counts cannot be read." }
        return body.chain.txCount > 0L || body.mempool.txCount > 0L
    }
}
