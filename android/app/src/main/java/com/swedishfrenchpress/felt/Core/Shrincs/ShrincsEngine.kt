package com.swedishfrenchpress.felt.Core.Shrincs

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.ByteBuffer
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Which Liquid network the SHRINCS vault lives on (iOS `LiquidNetwork`). */
enum class LiquidNetwork(val code: Byte, val esploraBaseUrl: String, private val explorerBase: String) {
    Testnet(0, "https://blockstream.info/liquidtestnet/api", "https://blockstream.info/liquidtestnet/tx/"),
    Mainnet(1, "https://blockstream.info/liquid/api", "https://blockstream.info/liquid/tx/");

    val label: String get() = if (this == Mainnet) "Liquid" else "Liquid Testnet"

    fun explorerTransactionUrl(txid: String): String = explorerBase + txid
}

data class ShrincsVaultInfo(
    val pkSeed: String,
    val pkRoot: String,
    val sfRoot: String,
    val slRoot: String,
    val cmr: String,
    val address: String,
    /** Confidential staging address, swept into [address] automatically. */
    val stagingAddress: String,
    /** The staging address's unconfidential form, for Esplora lookups. */
    val stagingUnconfidentialAddress: String,
)

data class ShrincsSweepResult(
    val txid: String,
    val rawHex: String,
    val amountIn: Long,
    val amountOut: Long,
    val fee: Long,
    val vsize: Int,
)

data class ShrincsUnblindResult(val value: Long, val isLbtc: Boolean, val confidential: Boolean)

data class ShrincsSpendResult(
    val txid: String,
    val rawHex: String,
    val vsize: Int,
    val weight: Int,
    val prunedProgramBytes: Int,
    val witnessBytes: Int,
    val costMwu: Long,
    val signingMs: Long,
    /** How far the signer walked each of the 64 hash chains: 0 to 3 each. */
    val chainSteps: List<Int>,
)

class ShrincsException(message: String) : Exception(message)

/**
 * What the Liquid vault asks of the SHRINCS signer: [ShrincsEngine] in the
 * app, a fake in the controller's tests.
 */
interface ShrincsCore {
    /** Whether the signer is in this build. */
    val isAvailable: Boolean
    fun vaultInfo(seed: ByteArray, network: LiquidNetwork): ShrincsVaultInfo
    fun sweepStaging(seed: ByteArray, fundingTxHex: String, vout: Int, feeSats: Long, network: LiquidNetwork): ShrincsSweepResult
    fun unblindOutput(seed: ByteArray, txHex: String, vout: Int, network: LiquidNetwork): ShrincsUnblindResult
    fun spend(
        seed: ByteArray,
        leafIndex: Int,
        fundingTxHex: String,
        vout: Int,
        destinationAddress: String,
        feeSats: Long,
        network: LiquidNetwork,
    ): ShrincsSpendResult
}

/**
 * The SHRINCS signer: the same Rust as the iPhone's `ShrincsKit`
 * (`ios/ShrincsKit/RustCore`), built for Android by `app/build-shrincs-core.sh`
 * and called through JNA. Every call blocks while the Rust runs, so call it
 * off the main thread.
 */
object ShrincsEngine : ShrincsCore {
    private interface Core : Library {
        fun shrincs_vault_info(seed: ByteArray, network: Byte): Pointer?
        fun shrincs_vault_spend(
            seed: ByteArray,
            q: Int,
            fundingTxHex: String,
            vout: Int,
            destAddr: String,
            feeSats: Long,
            network: Byte,
        ): Pointer?
        fun shrincs_sweep_staging(seed: ByteArray, fundingTxHex: String, vout: Int, feeSats: Long, network: Byte): Pointer?
        fun shrincs_unblind_output(seed: ByteArray, txHex: String, vout: Int, network: Byte): Pointer?
        fun shrincs_free_string(ptr: Pointer?)
    }

    private val core: Core? by lazy {
        runCatching { Native.load("shrincs_core", Core::class.java) }.getOrNull()
    }

    /** Whether the signer's library is in this build (it is built separately; see `build-shrincs-core.sh`). */
    override val isAvailable: Boolean get() = core != null

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * The 48-byte SHRINCS seed (`sk_seed || sk_prf || pk_seed`) for a wallet's
     * words: HKDF-SHA256 exactly as the iPhone derives it, so the same words
     * make the same vault on both.
     */
    fun deriveSeed(input: ByteArray, accountIndex: Int = 0): ByteArray {
        val salt = "felt ShrincsKit v1".toByteArray(Charsets.UTF_8)
        val info = "shrincs-liquid-vault".toByteArray(Charsets.UTF_8) +
            ByteBuffer.allocate(4).putInt(accountIndex).array()
        return hkdfSha256(input, salt, info, 48)
    }

    internal fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val extract = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(salt, "HmacSHA256")) }
        val prk = extract.doFinal(ikm)
        val expand = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(prk, "HmacSHA256")) }
        val out = ByteArray(length)
        var previous = ByteArray(0)
        var written = 0
        var counter = 1
        while (written < length) {
            expand.update(previous)
            expand.update(info)
            expand.update(counter.toByte())
            previous = expand.doFinal()
            val take = minOf(previous.size, length - written)
            System.arraycopy(previous, 0, out, written, take)
            written += take
            counter++
        }
        return out
    }

    override fun vaultInfo(seed: ByteArray, network: LiquidNetwork): ShrincsVaultInfo {
        val wire = call<WireInfo>(seed) { it.shrincs_vault_info(seed, network.code) }
        return ShrincsVaultInfo(
            pkSeed = wire.pkSeed.orEmpty(),
            pkRoot = wire.pkRoot.orEmpty(),
            sfRoot = wire.sfRoot.orEmpty(),
            slRoot = wire.slRoot.orEmpty(),
            cmr = wire.cmr.orEmpty(),
            address = wire.address.orEmpty(),
            stagingAddress = wire.stagingAddress.orEmpty(),
            stagingUnconfidentialAddress = wire.stagingUnconfidentialAddress.orEmpty(),
        )
    }

    override fun sweepStaging(seed: ByteArray, fundingTxHex: String, vout: Int, feeSats: Long, network: LiquidNetwork): ShrincsSweepResult {
        val wire = call<WireSweep>(seed) { it.shrincs_sweep_staging(seed, fundingTxHex, vout, feeSats, network.code) }
        return ShrincsSweepResult(
            txid = wire.txid.orEmpty(),
            rawHex = wire.rawHex.orEmpty(),
            amountIn = wire.amountIn ?: 0,
            amountOut = wire.amountOut ?: 0,
            fee = wire.fee ?: 0,
            vsize = wire.vsize ?: 0,
        )
    }

    override fun unblindOutput(seed: ByteArray, txHex: String, vout: Int, network: LiquidNetwork): ShrincsUnblindResult {
        val wire = call<WireUnblind>(seed) { it.shrincs_unblind_output(seed, txHex, vout, network.code) }
        return ShrincsUnblindResult(wire.value ?: 0, wire.isLbtc ?: false, wire.confidential ?: false)
    }

    /**
     * Builds, signs with stateful leaf [leafIndex] (1 to 190), prunes and
     * checks on the BitMachine a Liquid transaction spending
     * [fundingTxHex]:[vout] to [destinationAddress].
     */
    override fun spend(
        seed: ByteArray,
        leafIndex: Int,
        fundingTxHex: String,
        vout: Int,
        destinationAddress: String,
        feeSats: Long,
        network: LiquidNetwork,
    ): ShrincsSpendResult {
        val wire = call<WireSpend>(seed) {
            it.shrincs_vault_spend(seed, leafIndex, fundingTxHex, vout, destinationAddress, feeSats, network.code)
        }
        return ShrincsSpendResult(
            txid = wire.txid.orEmpty(),
            rawHex = wire.rawHex.orEmpty(),
            vsize = wire.vsize ?: 0,
            weight = wire.weight ?: 0,
            prunedProgramBytes = wire.prunedProgramBytes ?: 0,
            witnessBytes = wire.witnessBytes ?: 0,
            costMwu = wire.costMwu ?: 0,
            signingMs = wire.signingMs ?: 0,
            chainSteps = wire.chainSteps.orEmpty(),
        )
    }

    private inline fun <reified T : Wire> call(seed: ByteArray, run: (Core) -> Pointer?): T {
        if (seed.size != 48) throw ShrincsException("SHRINCS seed must be 48 bytes (got ${seed.size}).")
        val lib = core ?: throw ShrincsException("The SHRINCS signer is not in this build.")
        val pointer = run(lib) ?: throw ShrincsException("The SHRINCS signer returned nothing.")
        val text = try {
            pointer.getString(0, "UTF-8")
        } finally {
            lib.shrincs_free_string(pointer)
        }
        val wire = runCatching { json.decodeFromString<T>(text) }.getOrElse {
            throw ShrincsException("Failed to decode response from the SHRINCS signer.")
        }
        if (!wire.ok) throw ShrincsException(wire.error ?: "Unknown SHRINCS signer error")
        return wire
    }

    private interface Wire {
        val ok: Boolean
        val error: String?
    }

    @Serializable
    private data class WireInfo(
        override val ok: Boolean,
        override val error: String? = null,
        @SerialName("pk_seed") val pkSeed: String? = null,
        @SerialName("pk_root") val pkRoot: String? = null,
        @SerialName("sf_root") val sfRoot: String? = null,
        @SerialName("sl_root") val slRoot: String? = null,
        val cmr: String? = null,
        val address: String? = null,
        @SerialName("staging_address") val stagingAddress: String? = null,
        @SerialName("staging_unconfidential_address") val stagingUnconfidentialAddress: String? = null,
    ) : Wire

    @Serializable
    private data class WireSweep(
        override val ok: Boolean,
        override val error: String? = null,
        val txid: String? = null,
        @SerialName("raw_hex") val rawHex: String? = null,
        @SerialName("amount_in") val amountIn: Long? = null,
        @SerialName("amount_out") val amountOut: Long? = null,
        val fee: Long? = null,
        val vsize: Int? = null,
    ) : Wire

    @Serializable
    private data class WireUnblind(
        override val ok: Boolean,
        override val error: String? = null,
        val value: Long? = null,
        @SerialName("is_lbtc") val isLbtc: Boolean? = null,
        val confidential: Boolean? = null,
    ) : Wire

    @Serializable
    private data class WireSpend(
        override val ok: Boolean,
        override val error: String? = null,
        val txid: String? = null,
        @SerialName("raw_hex") val rawHex: String? = null,
        val vsize: Int? = null,
        val weight: Int? = null,
        @SerialName("pruned_program_bytes") val prunedProgramBytes: Int? = null,
        @SerialName("witness_bytes") val witnessBytes: Int? = null,
        @SerialName("cost_mwu") val costMwu: Long? = null,
        @SerialName("signing_ms") val signingMs: Long? = null,
        @SerialName("chain_steps") val chainSteps: List<Int>? = null,
    ) : Wire
}
