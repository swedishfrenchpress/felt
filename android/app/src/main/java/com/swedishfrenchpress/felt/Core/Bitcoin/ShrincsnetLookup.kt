package com.swedishfrenchpress.felt.Core.Bitcoin

import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient

/**
 * What SHRINCSnet's own tools say about a transaction: its block, how each
 * Pay-to-Merkle-Root input was spent, and with which keys (iOS
 * `ShrincsnetReading`). A second opinion that does not come from felt: the
 * network's explorer reads the transaction with its own code, through its
 * MCP server's `get_transaction` tool.
 */
@Serializable
data class ShrincsnetReading(
    val height: Long? = null,
    /** Its block's time, in seconds. */
    val blockTimeSeconds: Long? = null,
    /**
     * One per input the explorer read a leaf of, as it names it: "p2mr_c2"
     * for a Pay-to-Merkle-Root leaf of version 0xc2, "p2mr_c0", "taproot_c2".
     */
    val spends: List<String> = emptyList(),
    /**
     * The keys in the 0xc2 leaves spent: "shrincs", "secp256k1" or "p521".
     * It has no default, so a reading kept under the network's earlier rules
     * is not taken for one of today's.
     */
    val keyTypes: List<String>,
    /** How many of its outputs are P2MR outputs. */
    val p2mrOutputs: Int = 0,
) {
    val spentThroughShrincs: Boolean
        get() = spends.isNotEmpty() && spends.all { it == "p2mr_c2" } && keyTypes == listOf("shrincs")

    /**
     * The reading can no longer change: its transaction is in a block, and,
     * for a payment out, the explorer has said how its coins were spent. A
     * block with no spend read yet is the explorer not having got to it.
     */
    fun isFinal(outgoing: Boolean): Boolean = height != null && (!outgoing || spends.isNotEmpty())
}

/** Asks SHRINCSnet's explorer, through its MCP server, what it reads in a transaction. */
class ShrincsnetLookup internal constructor(
    private val post: suspend (body: String) -> ShrincsnetAnswer = ::defaultPost,
) {
    /**
     * Null when SHRINCSnet cannot be reached, does not know the transaction,
     * or answers in a form felt does not know.
     */
    suspend fun reading(txid: String): ShrincsnetReading? {
        val body = ShrincsnetBroadcaster.toolCall("get_transaction") { put("txid", txid) }
        val answer = try {
            post(body)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            return null
        }
        if (answer.status != 200) return null
        return read(ShrincsnetHttp.jsonFromMcp(answer.body))
    }

    companion object {
        val shared: ShrincsnetLookup by lazy { ShrincsnetLookup() }

        private val client: OkHttpClient by lazy { ShrincsnetHttp.client(requestSeconds = 20, callSeconds = 30) }

        private suspend fun defaultPost(body: String): ShrincsnetAnswer = ShrincsnetBroadcaster.postToMcp(client, body)

        /**
         * Reads the tool's answer: its text is JSON with a `summary` holding
         * the block (`status`) and the reading under the network's rules
         * (`hashstone`). An answer without that reading is no reading: the
         * network has renamed it before, and its absence says nothing about
         * the payment.
         */
        fun read(text: String): ShrincsnetReading? {
            val json = ShrincsnetBroadcaster.json
            val envelope = runCatching { json.decodeFromString(McpEnvelope.serializer(), text) }.getOrNull() ?: return null
            if (envelope.result?.isError == true) return null
            val said = envelope.result?.content?.firstOrNull()?.text ?: return null
            val summary = runCatching { json.decodeFromString(Answer.serializer(), said) }.getOrNull()?.summary ?: return null
            val hashstone = summary.hashstone ?: return null
            val confirmed = summary.status?.confirmed == true
            return ShrincsnetReading(
                height = if (confirmed) summary.status?.blockHeight else null,
                blockTimeSeconds = if (confirmed) summary.status?.blockTime?.toLong() else null,
                spends = hashstone.spends.toSortedMap().flatMap { (kind, count) -> List(count.coerceIn(0, 1_000)) { kind } },
                keyTypes = hashstone.keyTypes,
                p2mrOutputs = hashstone.p2mrOutputs,
            )
        }
    }

    @Serializable
    private data class Answer(val summary: Summary? = null)

    @Serializable
    private data class Summary(val status: Status? = null, val hashstone: Hashstone? = null)

    @Serializable
    private data class Status(
        val confirmed: Boolean? = null,
        @SerialName("block_height") val blockHeight: Long? = null,
        @SerialName("block_time") val blockTime: Double? = null,
    )

    @Serializable
    private data class Hashstone(
        @SerialName("p2mr_outputs") val p2mrOutputs: Int,
        val spends: Map<String, Int>,
        @SerialName("c2_key_types") val keyTypes: List<String>,
    )
}

/**
 * SHRINCSnet's readings of transactions already in a block, kept on this
 * phone (iOS `ShrincsnetReadingStore`): such a reading never changes, so a
 * receipt opened again shows it at once, folded, rather than opening,
 * reading and folding every time. Kept in the app's cache, and deleted with
 * the wallet.
 */
class ShrincsnetReadingStore(private val file: File) {
    @Serializable
    data class Kept(val reading: ShrincsnetReading, val readAtMillis: Long)

    private var kept: Map<String, Kept>? = null

    @Synchronized
    fun reading(txid: String): Kept? = loaded()[txid]

    /** Keeps a reading only once its transaction is in a block. The caller keeps only a reading that is final. */
    @Synchronized
    fun keep(reading: ShrincsnetReading, txid: String, atMillis: Long = System.currentTimeMillis()) {
        if (reading.height == null) return
        val all = loaded() + (txid to Kept(reading, atMillis))
        kept = all
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(ShrincsAccount.json.encodeToString(serializer, all))
        }
    }

    @Synchronized
    fun forget() {
        kept = emptyMap()
        file.delete()
    }

    private fun loaded(): Map<String, Kept> {
        kept?.let { return it }
        val read = runCatching { ShrincsAccount.json.decodeFromString(serializer, file.readText()) }.getOrNull().orEmpty()
        kept = read
        return read
    }

    private companion object {
        val serializer = MapSerializer(String.serializer(), Kept.serializer())
    }
}
