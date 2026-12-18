package com.swedishfrenchpress.felt.Core.Bitcoin

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Sends a signed transaction into SHRINCSnet (iOS `ShrincsnetBroadcaster`).
 *
 * The network's explorer answers every `POST /api/tx` with a bare
 * `sendrawtransaction` error (code -1), even for a transaction its node
 * accepts, so felt hands transactions to the network's MCP server instead:
 * its `broadcast_transaction` tool, JSON-RPC over HTTPS, no account needed.
 * Seen on 2026-12-15; if the explorer is fixed, this can go.
 */
class ShrincsnetBroadcaster internal constructor(
    private val post: suspend (body: String) -> ShrincsnetAnswer = ::defaultPost,
) {
    sealed interface Answer {
        /** The node has it: just now, with its txid, or already. */
        data class Accepted(val txid: String?) : Answer

        /** The node refused it, and said why. */
        data class Rejected(val message: String) : Answer

        /** No answer that says either way. */
        data object Unknown : Answer
    }

    suspend fun send(raw: ByteArray): Answer {
        val body = toolCall("broadcast_transaction") { put("hex", raw.toHex()) }
        val answer = try {
            post(body)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            return Answer.Unknown
        }
        if (answer.status != 200) return Answer.Unknown
        return read(ShrincsnetHttp.jsonFromMcp(answer.body))
    }

    companion object {
        const val ENDPOINT = "https://mcp.shrincsnet.com/mcp"

        val shared: ShrincsnetBroadcaster by lazy { ShrincsnetBroadcaster() }

        /**
         * How Bitcoin Core words a refusal of a transaction it already has:
         * in its mempool, or in a block.
         */
        private val alreadyHas = listOf(
            "txn-already-in-mempool", "txn-already-known", "already in block chain", "already in utxo set",
        )

        private val explorerStatus = Regex("""API 4\d\d""")

        internal val json = Json { ignoreUnknownKeys = true }

        private val client: OkHttpClient by lazy { ShrincsnetHttp.client(requestSeconds = 20, callSeconds = 30) }
        private val jsonType = "application/json".toMediaType()

        /** A JSON-RPC call of one of the MCP server's tools. */
        internal fun toolCall(name: String, arguments: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): String =
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", 1)
                put("method", "tools/call")
                putJsonObject("params") {
                    put("name", name)
                    putJsonObject("arguments", arguments)
                }
            }.toString()

        /** Posts a tool call to SHRINCSnet's MCP server. */
        internal suspend fun postToMcp(client: OkHttpClient, body: String): ShrincsnetAnswer {
            val request = Request.Builder()
                .url(ENDPOINT)
                .post(body.toRequestBody(jsonType))
                .header("Accept", "application/json, text/event-stream")
                .build()
            return ShrincsnetHttp.send(client, request)
        }

        private suspend fun defaultPost(body: String): ShrincsnetAnswer = postToMcp(client, body)

        /**
         * Reads the tool's answer: `{"result": {"content": [{"text": ...}], "isError": ...}}`.
         * A success's text is JSON with the `txid`. A failure's text names
         * the explorer's status: a 4xx is the node refusing the transaction.
         */
        fun read(text: String): Answer {
            val envelope = runCatching { json.decodeFromString(McpEnvelope.serializer(), text) }.getOrNull()
                ?: return Answer.Unknown
            val result = envelope.result ?: return Answer.Unknown
            val said = result.content?.firstOrNull()?.text ?: return Answer.Unknown
            if (result.isError != true) {
                val success = runCatching { json.decodeFromString(Success.serializer(), said) }.getOrNull()
                    ?: return Answer.Unknown
                return Answer.Accepted(success.txid)
            }
            // The node saying it has the transaction already is the node having it.
            val lowered = said.lowercase()
            if (alreadyHas.any { it in lowered }) return Answer.Accepted(null)
            val status = explorerStatus.find(said)?.value
            if (status != null && !status.endsWith("408") && !status.endsWith("429")) return Answer.Rejected(said)
            return Answer.Unknown
        }
    }

    @Serializable
    private data class Success(val txid: String)
}

/** An MCP server's answer to a tool call. */
@Serializable
internal data class McpEnvelope(val result: Result? = null) {
    @Serializable
    data class Result(val content: List<Content>? = null, val isError: Boolean? = null)

    @Serializable
    data class Content(val text: String? = null)
}
