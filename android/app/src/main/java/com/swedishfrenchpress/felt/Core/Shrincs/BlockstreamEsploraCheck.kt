package com.swedishfrenchpress.felt.Core.Shrincs

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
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
        ) {
            @Serializable
            data class Vin(val witness: List<String>? = null)

            @Serializable
            data class Status(
                val confirmed: Boolean,
                @SerialName("block_height") val blockHeight: Int? = null,
            )
        }

        private val json = Json { ignoreUnknownKeys = true }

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
        )
    }
}
