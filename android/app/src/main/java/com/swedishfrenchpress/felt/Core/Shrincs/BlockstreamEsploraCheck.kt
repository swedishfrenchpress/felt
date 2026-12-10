package com.swedishfrenchpress.felt.Core.Shrincs

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.util.Locale

/**
 * What Blockstream's Liquid Esplora says about a SHRINCS spend, read from its
 * `/tx/<txid>` JSON (iOS `BlockstreamEsploraCheck`): the witness on input 0,
 * checked against this vault, and whether the spend is in a block.
 */
data class BlockstreamEsploraCheck(
    val network: LiquidNetwork,
    val txid: String,
    val confirmed: Boolean,
    val blockHeight: Int?,
    /** Byte lengths of each witness item on input 0: `[witness, program, cmr, control_block]`. */
    val witnessLengths: List<Int>,
    /** The Taproot leaf version, `control_block[0] & 0xfe` (expect "0xbe"). */
    val leafVersionHex: String?,
    /** The 32-byte CMR in witness item 2. */
    val witnessCmrHex: String?,
    /** The CMR this vault compiles to, for comparison. */
    val expectedCmr: String,
    val version: Int = 0,
    val locktime: Long = 0,
    /** The spend's size in raw bytes, and its weight in weight units. */
    val size: Int = 0,
    val weight: Int = 0,
    /** What the spend paid the network, in sat. */
    val fee: Long = 0,
    val blockHash: String? = null,
    /** When its block was made, in seconds since 1970. */
    val blockTimeSeconds: Long? = null,
    /** Blockstream's answer as it came, pretty-printed with its keys sorted, for "Copy Blockstream's transaction JSON". */
    val rawJson: String = "",
) {
    data class NamedCheck(val id: String, val title: String, val passed: Boolean)

    val witnessPayloadBytes: Int? get() = witnessLengths.getOrNull(0)
    val prunedProgramBytes: Int? get() = witnessLengths.getOrNull(1)

    private val networkName: String get() = if (network == LiquidNetwork.Mainnet) "Liquid" else "Liquid Testnet"

    /** Blockstream's six checks: five on the witness, then the block. */
    val namedChecks: List<NamedCheck>
        get() = listOf(
            NamedCheck("leaf", "Simplicity Taproot leaf", leafVersionHex?.lowercase() == "0xbe"),
            NamedCheck("cmr", "Program commitment (CMR)", witnessCmrHex?.lowercase() == expectedCmr.lowercase()),
            NamedCheck("annex", "Zero Taproot annex", witnessLengths.size == 4),
            NamedCheck("program", "Pruned Simplicity program", (prunedProgramBytes ?: 0) > 0),
            NamedCheck("witness", "SHRINCS signature & budget", (witnessPayloadBytes ?: 0) > 0),
            NamedCheck("confirmed", "Confirmed on $networkName", confirmed),
        )

    /** The five witness checks, passed or not, in Blockstream's order. */
    val witnessChecks: List<Boolean> get() = namedChecks.dropLast(1).map { it.passed }

    val explorerUrl: String get() = network.explorerTransactionUrl(txid)

    /** Where Blockstream's answer came from. */
    val apiUrl: String get() = "${network.esploraBaseUrl}/tx/$txid"

    /** The spend's virtual size, a quarter of its weight rounded up. */
    val vsize: Int get() = (weight + 3) / 4

    /** What it paid for each virtual byte. */
    val feeRate: Double get() = if (vsize > 0) fee.toDouble() / vsize else 0.0

    /** One check in a few words, for the line under "Signature checked" as it lands. */
    fun shortLine(index: Int): String? {
        val item = namedChecks.getOrNull(index) ?: return null
        if (!item.passed) return "${item.title} did not pass"
        return when (item.id) {
            "leaf" -> "Simplicity Taproot leaf, ${leafVersionHex ?: "0xbe"}"
            "cmr" -> "Program commitment matches this vault"
            "annex" -> "No Taproot annex, ${witnessLengths.size} witness items"
            "program" -> "Pruned program, ${"%,d".format(Locale.getDefault(), prunedProgramBytes ?: 0)} bytes"
            "witness" -> "SHRINCS signature, ${"%,d".format(Locale.getDefault(), witnessPayloadBytes ?: 0)} bytes"
            else -> item.title
        }
    }

    companion object {
        @Serializable
        private data class WireTx(
            val txid: String,
            val status: Status,
            val vin: List<Vin> = emptyList(),
            val version: Int = 0,
            val locktime: Long = 0,
            val size: Int = 0,
            val weight: Int = 0,
            val fee: Long = 0,
        ) {
            @Serializable
            data class Vin(val witness: List<String>? = null)

            @Serializable
            data class Status(
                val confirmed: Boolean,
                @SerialName("block_height") val blockHeight: Int? = null,
                @SerialName("block_hash") val blockHash: String? = null,
                @SerialName("block_time") val blockTime: Long? = null,
            )
        }

        private val json = Json { ignoreUnknownKeys = true }

        private val pretty = Json {
            prettyPrint = true
            @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
            prettyPrintIndent = "  "
        }

        /**
         * Blockstream's own JSON, keys sorted and indented, with nothing left
         * out, so it can be read or piped to jq. Anything that will not parse
         * is kept as it came.
         */
        private fun prettyJson(text: String): String = runCatching {
            pretty.encodeToString(JsonElement.serializer(), sortedKeys(json.parseToJsonElement(text)))
        }.getOrDefault(text)

        private fun sortedKeys(element: JsonElement): JsonElement = when (element) {
            is JsonObject -> JsonObject(element.entries.sortedBy { it.key }.associate { it.key to sortedKeys(it.value) })
            is JsonArray -> JsonArray(element.map(::sortedKeys))
            else -> element
        }

        /** Reads Blockstream's live Esplora `/tx/<txid>` JSON. Throws on anything else. */
        fun decode(text: String, expectedCmr: String, network: LiquidNetwork = LiquidNetwork.Testnet): BlockstreamEsploraCheck {
            val tx = json.decodeFromString<WireTx>(text)
            val witness = tx.vin.firstOrNull()?.witness ?: emptyList()
            val leaf = witness.getOrNull(3)
                ?.takeIf { it.length >= 2 }
                ?.substring(0, 2)
                ?.toIntOrNull(16)
                ?.let { "0x%02x".format(it and 0xfe) }
            return BlockstreamEsploraCheck(
                network = network,
                txid = tx.txid,
                confirmed = tx.status.confirmed,
                blockHeight = tx.status.blockHeight,
                witnessLengths = witness.map { it.length / 2 },
                leafVersionHex = leaf,
                witnessCmrHex = witness.getOrNull(2)?.lowercase(),
                expectedCmr = expectedCmr,
                version = tx.version,
                locktime = tx.locktime,
                size = tx.size,
                weight = tx.weight,
                fee = tx.fee,
                blockHash = tx.status.blockHash,
                blockTimeSeconds = tx.status.blockTime,
                rawJson = prettyJson(text),
            )
        }

        /** The real Liquid Testnet SHRINCS spend in block 2,738,388, for the catalogue. */
        val liveTestnetSample = BlockstreamEsploraCheck(
            network = LiquidNetwork.Testnet,
            txid = ShrincsMoveTimeline.SAMPLE_TXID,
            confirmed = true,
            blockHeight = 2_738_388,
            witnessLengths = listOf(23_498, 3_202, 32, 33),
            leafVersionHex = "0xbe",
            witnessCmrHex = ShrincsVaultState.testnetSample.cmr,
            expectedCmr = ShrincsVaultState.testnetSample.cmr,
            version = 2,
            locktime = 0,
            size = 26_943,
            weight = 27_429,
            fee = 5_000,
            blockHash = "62c0ec472188bd60154fb99abc9383ff153a983d0f35528fbc18f2b165c9b16f",
            blockTimeSeconds = 1_796_666_101,
            rawJson = """
                {
                  "fee": 5000,
                  "locktime": 0,
                  "size": 26943,
                  "status": {
                    "block_hash": "62c0ec472188bd60154fb99abc9383ff153a983d0f35528fbc18f2b165c9b16f",
                    "block_height": 2738388,
                    "block_time": 1796666101,
                    "confirmed": true
                  },
                  "txid": "${ShrincsMoveTimeline.SAMPLE_TXID}",
                  "version": 2,
                  "weight": 27429
                }
            """.trimIndent(),
        )
    }
}
