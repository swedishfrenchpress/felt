package com.swedishfrenchpress.felt.Core.Shrincs

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * What felt asks SideSwap, on Bitcoin's main network: its minimums, a new
 * peg-in or peg-out order, and how an order is getting on. The vault's
 * controller takes this, so its tests can answer for SideSwap.
 */
interface SideSwapApi {
    suspend fun serverStatus(): SideSwapClient.ServerStatus

    /** An order that turns bitcoin paid to its address into L-BTC at [liquidReceiveAddress]. */
    suspend fun createPegIn(liquidReceiveAddress: String): SideSwapClient.PegOrder

    /** An order that turns L-BTC paid to its address into bitcoin at [bitcoinReceiveAddress]. */
    suspend fun createPegOut(bitcoinReceiveAddress: String, blocks: Int = 2): SideSwapClient.PegOrder

    suspend fun pegStatus(orderId: String, isPegIn: Boolean): SideSwapClient.PegStatus
}

/**
 * One JSON-RPC exchange with SideSwap: sends [request] and answers with the
 * first message [accept] takes. Other messages on the socket are skipped.
 */
fun interface SideSwapTransport {
    suspend fun exchange(request: String, accept: (String) -> Boolean): String
}

/**
 * SideSwap's JSON-RPC over a WebSocket (`wss://api.sideswap.io/json-rpc-ws`),
 * on Bitcoin's main network (iOS `SideSwapClient`). Each call opens a socket,
 * asks one thing and closes it, as the iPhone does.
 *
 * A peg-in turns the wallet's bitcoin into L-BTC delivered to the Liquid
 * vault's staging address; a peg-out turns the vault's L-BTC back into
 * bitcoin at one of the wallet's own addresses.
 */
class SideSwapClient(
    private val transport: SideSwapTransport = OkHttpSideSwapTransport(),
    private val timeoutMillis: Long = TIMEOUT_MS,
) : SideSwapApi {

    data class ServerStatus(
        val minPegInAmount: Long,
        val minPegOutAmount: Long,
        val serverFeePercentPegIn: Double,
        val serverFeePercentPegOut: Double,
        val elementsFeeRate: Double,
    )

    /** An order with SideSwap, kept on this phone until it ends. */
    @Serializable
    data class PegOrder(
        val orderId: String,
        /** Where the coins to swap are paid: a Bitcoin address for a peg-in, a Liquid one for a peg-out. */
        val pegAddress: String,
        /** Where SideSwap pays the swapped coins. */
        val receiveAddress: String,
        val isPegIn: Boolean,
        val createdAtMillis: Long,
        /** A peg-out: the vault's spend that paid [pegAddress], once sent. */
        val spendTxid: String? = null,
        /** A peg-out: what the spend paid SideSwap, once sent. */
        val expectedAmountSats: Long? = null,
    )

    /** One payment SideSwap has seen to an order's address. */
    data class PegTxStatus(
        val txHash: String,
        val amount: Long,
        val payout: Long? = null,
        val payoutTxid: String? = null,
        /** "Detected", "Processing", "Done" or "InsufficientAmount". */
        val txState: String,
        val txStateCode: Int = 0,
        val detectedConfs: Int? = null,
        val totalConfs: Int? = null,
    )

    data class PegStatus(
        val orderId: String,
        val isPegIn: Boolean,
        val address: String,
        val receiveAddress: String,
        val list: List<PegTxStatus>,
    )

    sealed class SideSwapException(message: String) : Exception(message) {
        class Server(detail: String) : SideSwapException("SideSwap: $detail")
        class InvalidResponse : SideSwapException("Unexpected response from SideSwap.")
        class TimedOut : SideSwapException("SideSwap request timed out. Please try again.")
        class Unreachable(detail: String?) : SideSwapException(
            if (detail.isNullOrBlank()) "Couldn't reach SideSwap." else "Couldn't reach SideSwap: $detail",
        )
    }

    override suspend fun serverStatus(): ServerStatus = parseServerStatus(rpc("server_status", JsonNull))

    override suspend fun createPegIn(liquidReceiveAddress: String): PegOrder {
        val params = buildJsonObject {
            put("peg_in", true)
            put("recv_addr", liquidReceiveAddress)
        }
        return parsePegOrder(rpc("peg", params), receiveAddress = liquidReceiveAddress, isPegIn = true)
    }

    override suspend fun createPegOut(bitcoinReceiveAddress: String, blocks: Int): PegOrder {
        val params = buildJsonObject {
            put("peg_in", false)
            put("recv_addr", bitcoinReceiveAddress)
            put("blocks", blocks)
        }
        return parsePegOrder(rpc("peg", params), receiveAddress = bitcoinReceiveAddress, isPegIn = false)
    }

    override suspend fun pegStatus(orderId: String, isPegIn: Boolean): PegStatus {
        val params = buildJsonObject {
            put("peg_in", isPegIn)
            put("order_id", orderId)
        }
        return parsePegStatus(rpc("peg_status", params))
    }

    private suspend fun rpc(method: String, params: JsonElement): JsonElement {
        val request = request(method, params)
        val reply = try {
            withTimeout(timeoutMillis) { transport.exchange(request) { isAnswer(it) } }
        } catch (timeout: TimeoutCancellationException) {
            throw SideSwapException.TimedOut()
        }
        return result(reply)
    }

    companion object {
        const val MAINNET_URL = "wss://api.sideswap.io/json-rpc-ws"
        const val TIMEOUT_MS = 15_000L
        private const val REQUEST_ID = 1

        private val json = Json { ignoreUnknownKeys = true }

        /** The request's text: `{"id":1,"method":…,"params":…}`. */
        internal fun request(method: String, params: JsonElement): String =
            buildJsonObject {
                put("id", REQUEST_ID)
                put("method", method)
                put("params", params)
            }.toString()

        /** Whether [text] answers this client's request: a JSON object carrying its id. */
        internal fun isAnswer(text: String): Boolean = runCatching {
            json.parseToJsonElement(text).jsonObject["id"]?.jsonPrimitive?.intOrNull == REQUEST_ID
        }.getOrDefault(false)

        /** The answer's result, or SideSwap's error in its own words. */
        internal fun result(text: String): JsonElement {
            val envelope = runCatching { json.parseToJsonElement(text).jsonObject }
                .getOrElse { throw SideSwapException.InvalidResponse() }
            (envelope["error"] as? JsonObject)?.let { error ->
                val message = error["message"]?.jsonPrimitive?.content
                throw SideSwapException.Server(message ?: "error ${error["code"]?.jsonPrimitive?.int ?: 0}")
            }
            val result = envelope["result"]
            if (result == null || result is JsonNull) throw SideSwapException.InvalidResponse()
            return result
        }

        internal fun parseServerStatus(result: JsonElement): ServerStatus {
            val wire = decode<WireServerStatus>(result)
            return ServerStatus(
                minPegInAmount = wire.minPegInAmount,
                minPegOutAmount = wire.minPegOutAmount,
                serverFeePercentPegIn = wire.serverFeePercentPegIn,
                serverFeePercentPegOut = wire.serverFeePercentPegOut,
                elementsFeeRate = wire.elementsFeeRate,
            )
        }

        /** SideSwap gives the order's time in milliseconds; without one, now. */
        internal fun parsePegOrder(
            result: JsonElement,
            receiveAddress: String,
            isPegIn: Boolean,
            now: Long = System.currentTimeMillis(),
        ): PegOrder {
            val wire = decode<WirePegOrder>(result)
            return PegOrder(
                orderId = wire.orderId,
                pegAddress = wire.pegAddress,
                receiveAddress = receiveAddress,
                isPegIn = isPegIn,
                createdAtMillis = wire.createdAt ?: now,
            )
        }

        internal fun parsePegStatus(result: JsonElement): PegStatus {
            val wire = decode<WirePegStatus>(result)
            return PegStatus(
                orderId = wire.orderId,
                isPegIn = wire.pegIn,
                address = wire.address,
                receiveAddress = wire.receiveAddress,
                list = wire.list.map {
                    PegTxStatus(
                        txHash = it.txHash,
                        amount = it.amount,
                        payout = it.payout,
                        payoutTxid = it.payoutTxid,
                        txState = it.txState,
                        txStateCode = it.txStateCode ?: 0,
                        detectedConfs = it.detectedConfs,
                        totalConfs = it.totalConfs,
                    )
                },
            )
        }

        private inline fun <reified T> decode(result: JsonElement): T =
            runCatching { json.decodeFromJsonElement<T>(result) }.getOrElse { throw SideSwapException.InvalidResponse() }
    }

    @Serializable
    private data class WireServerStatus(
        @SerialName("min_peg_in_amount") val minPegInAmount: Long,
        @SerialName("min_peg_out_amount") val minPegOutAmount: Long,
        @SerialName("server_fee_percent_peg_in") val serverFeePercentPegIn: Double,
        @SerialName("server_fee_percent_peg_out") val serverFeePercentPegOut: Double,
        @SerialName("elements_fee_rate") val elementsFeeRate: Double,
    )

    @Serializable
    private data class WirePegOrder(
        @SerialName("order_id") val orderId: String,
        @SerialName("peg_addr") val pegAddress: String,
        @SerialName("created_at") val createdAt: Long? = null,
    )

    @Serializable
    private data class WirePegTx(
        @SerialName("tx_hash") val txHash: String,
        val amount: Long,
        val payout: Long? = null,
        @SerialName("payout_txid") val payoutTxid: String? = null,
        @SerialName("tx_state") val txState: String,
        @SerialName("tx_state_code") val txStateCode: Int? = null,
        @SerialName("detected_confs") val detectedConfs: Int? = null,
        @SerialName("total_confs") val totalConfs: Int? = null,
    )

    @Serializable
    private data class WirePegStatus(
        @SerialName("order_id") val orderId: String,
        @SerialName("peg_in") val pegIn: Boolean,
        @SerialName("addr") val address: String,
        @SerialName("addr_recv") val receiveAddress: String,
        val list: List<WirePegTx> = emptyList(),
    )
}

/** SideSwap's WebSocket through OkHttp: one socket per request, closed once answered. */
class OkHttpSideSwapTransport(
    private val client: OkHttpClient = defaultClient,
    private val url: String = SideSwapClient.MAINNET_URL,
) : SideSwapTransport {
    override suspend fun exchange(request: String, accept: (String) -> Boolean): String =
        suspendCancellableCoroutine { continuation ->
            val socket = client.newWebSocket(
                Request.Builder().url(url).build(),
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        webSocket.send(request)
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        if (!accept(text) || !continuation.isActive) return
                        continuation.resume(text)
                        webSocket.close(NORMAL_CLOSURE, null)
                    }

                    override fun onMessage(webSocket: WebSocket, bytes: ByteString) = onMessage(webSocket, bytes.utf8())

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        if (continuation.isActive) continuation.resumeWithException(SideSwapClient.SideSwapException.Unreachable(t.message))
                    }

                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        if (continuation.isActive) continuation.resumeWithException(SideSwapClient.SideSwapException.Unreachable(reason))
                    }
                },
            )
            continuation.invokeOnCancellation { socket.cancel() }
        }

    private companion object {
        const val NORMAL_CLOSURE = 1000

        val defaultClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.SECONDS)
                .build()
        }
    }
}
