package com.swedishfrenchpress.felt.Core.Shrincs

import com.swedishfrenchpress.felt.Models.Chain.ChainBlock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * What the Liquid vault reads from Liquid and sends to it. Blockstream's
 * Esplora in the app ([LiquidEsplora]); a fake in the controller's tests, so
 * nothing there reaches a real network.
 */
interface LiquidChain {
    suspend fun utxos(address: String, network: LiquidNetwork): List<LiquidEsplora.Utxo>
    suspend fun addressTransactions(address: String, network: LiquidNetwork): List<LiquidEsplora.AddressTx>
    suspend fun recentBlocks(network: LiquidNetwork): List<ChainBlock>
    suspend fun transactionHex(txid: String, network: LiquidNetwork): String
    suspend fun transactionJson(txid: String, network: LiquidNetwork): String

    suspend fun confirmedHeight(txid: String, network: LiquidNetwork): Int?
    suspend fun broadcast(rawHex: String, network: LiquidNetwork): String

    suspend fun requestFaucet(address: String): String
}

/**
 * Blockstream's Liquid Esplora, for the SHRINCS vault, and the Liquid Testnet
 * faucet (iOS `LiquidEsplora`). Every call runs on the IO dispatcher.
 */
object LiquidEsplora : LiquidChain {
    @Serializable
    data class Utxo(val txid: String, val vout: Int, val value: Long? = null, val asset: String? = null)

    @Serializable
    data class TxStatus(
        val confirmed: Boolean,
        @SerialName("block_height") val blockHeight: Int? = null,
        @SerialName("block_time") val blockTime: Long? = null,
    )

    @Serializable
    data class AddressTx(
        val txid: String,
        val fee: Long? = null,
        val vin: List<Vin> = emptyList(),
        val vout: List<Vout> = emptyList(),
        val status: TxStatus,
    ) {
        @Serializable
        data class Prevout(
            @SerialName("scriptpubkey_address") val address: String? = null,
            val value: Long? = null,
        )

        @Serializable
        data class Vin(val txid: String? = null, val vout: Int? = null, val prevout: Prevout? = null)

        @Serializable
        data class Vout(
            @SerialName("scriptpubkey_address") val address: String? = null,
            @SerialName("scriptpubkey_type") val type: String? = null,
            val value: Long? = null,
        )
    }

    class EsploraException(message: String) : Exception(message)

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun utxos(address: String, network: LiquidNetwork): List<Utxo> =
        json.decodeFromString(get("${network.esploraBaseUrl}/address/$address/utxo", "Esplora UTXO lookup failed."))

    override suspend fun addressTransactions(address: String, network: LiquidNetwork): List<AddressTx> =
        json.decodeFromString(get("${network.esploraBaseUrl}/address/$address/txs", "Esplora transaction history lookup failed."))

    override suspend fun recentBlocks(network: LiquidNetwork): List<ChainBlock> =
        ChainBlock.decodeEsploraBlocks(get("${network.esploraBaseUrl}/blocks", "Esplora recent blocks lookup failed."))

    override suspend fun transactionHex(txid: String, network: LiquidNetwork): String =
        get("${network.esploraBaseUrl}/tx/$txid/hex", "Couldn't fetch funding transaction hex.").trim()
            .ifEmpty { throw EsploraException("Couldn't fetch funding transaction hex.") }

    override suspend fun transactionJson(txid: String, network: LiquidNetwork): String =
        get("${network.esploraBaseUrl}/tx/$txid", "Esplora could not find the transaction.")

    /** The block a transaction is in, or null while it waits for one. */
    override suspend fun confirmedHeight(txid: String, network: LiquidNetwork): Int? {
        val status = runCatching {
            json.decodeFromString<TxStatus>(get("${network.esploraBaseUrl}/tx/$txid/status", ""))
        }.getOrNull() ?: return null
        return if (status.confirmed) status.blockHeight else null
    }

    override suspend fun broadcast(rawHex: String, network: LiquidNetwork): String = withContext(Dispatchers.IO) {
        val connection = URL("${network.esploraBaseUrl}/tx").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.setRequestProperty("Content-Type", "text/plain")
            connection.outputStream.use { it.write(rawHex.toByteArray()) }
            val code = connection.responseCode
            val body = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() }?.trim().orEmpty()
            if (code !in 200..299) {
                val trimmed = body.take(140).replace("\n", " ")
                throw EsploraException(
                    if (trimmed.isEmpty()) "The ${network.label} node refused this transaction." else "Broadcast refused: $trimmed",
                )
            }
            body
        } finally {
            connection.disconnect()
        }
    }

    /** Liquid Testnet only: asks the public faucet for test L-BTC. */
    override suspend fun requestFaucet(address: String): String =
        get(
            "https://liquidtestnet.com/faucet?address=${URLEncoder.encode(address, "UTF-8")}&action=lbtc",
            "Liquid Testnet faucet did not respond.",
        )

    private suspend fun get(url: String, failure: String): String = withContext(Dispatchers.IO) {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            val code = connection.responseCode
            if (code !in 200..299) throw EsploraException(failure.ifEmpty { "HTTP $code" })
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private const val TIMEOUT_MS = 20_000
}
