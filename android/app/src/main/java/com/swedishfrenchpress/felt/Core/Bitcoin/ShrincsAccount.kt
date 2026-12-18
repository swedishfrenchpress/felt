package com.swedishfrenchpress.felt.Core.Bitcoin

import java.io.File
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * felt's wallet on SHRINCSnet: one Pay-to-Merkle-Root address with a
 * SHRINCS leaf and a P-521 leaf, spent through the SHRINCS leaf (iOS
 * `ShrincsAccount`, in ShrincsKit).
 *
 * It is its two key seeds and the directory where the SHRINCS signing
 * counter lives. Every call blocks in Rust ([ShrincsCore]), and the two
 * that ask the server block for as long as it takes to answer, so none is
 * ever made on the main thread: the wallet engine brings its own threads and
 * deadlines.
 */
class ShrincsAccount(
    /** 48 bytes: the SHRINCS key's seed. */
    val shrincsSeed: ByteArray,
    /** 32 bytes: the P-521 key's seed. */
    val p521Seed: ByteArray,
    /**
     * Where the signing counter lives. On this phone only: never backed up,
     * copied or restored, or the same one-time key could sign twice.
     */
    val stateDirectory: File,
    /** The core itself; a test stands in for it. */
    private val core: (String) -> String = ::callCore,
) {
    init {
        require(shrincsSeed.size == 48 && p521Seed.size == 32) { "SHRINCS seeds are 48 and 32 bytes." }
    }

    /** The address and signing state, without asking a server. */
    fun describe(): ShrincsDescription = call(request("describe"), ShrincsDescription.serializer())

    /**
     * Starts keeping a counter for the key, so it can make compact stateful
     * signatures. Only for a key made from words this app made: never for
     * words restored from a backup, which may have signed elsewhere. Doing
     * it again changes nothing.
     */
    fun register(): ShrincsRegistration = call(request("register"), ShrincsRegistration.serializer())

    /** Balance and every transaction, from the Esplora server. Blocks until it has answered. */
    fun sync(server: String): ShrincsSync =
        call(request("sync") { put("server", server) }, ShrincsSync.serializer())

    /**
     * Builds, without signing, one payment for each fee rate. Null [sats]
     * sends everything, less the fee. Spends no counter. [avoid] names coins
     * ("txid:vout") a payment just sent already spends, which the server may
     * not list as spent yet: nothing is built from them. Blocks until the
     * server has answered.
     */
    fun plan(
        to: String,
        sats: Long?,
        satPerVb: List<Double>,
        server: String,
        avoid: List<String> = emptyList(),
    ): List<ShrincsPlan> {
        val fields = request("plan") {
            put("server", server)
            put("to", to)
            putJsonArray("sat_per_vb") { satPerVb.forEach { add(JsonPrimitive(it)) } }
            putJsonArray("avoid") { avoid.forEach { add(JsonPrimitive(it)) } }
            if (sats != null) put("sats", sats) else put("all", true)
        }
        return call(fields, PlanAnswer.serializer()).plans
    }

    /**
     * Signs a planned payment through the SHRINCS leaf. A stateful signature
     * spends a counter whether or not the payment is broadcast.
     */
    fun sign(psbt: String): ShrincsSigned =
        call(request("sign_psbt") { put("psbt", psbt) }, ShrincsSigned.serializer())

    private fun request(op: String, more: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {}): JsonObject =
        buildJsonObject {
            put("op", op)
            more()
            put("shrincs_seed", shrincsSeed.toHex())
            put("p521_seed", p521Seed.toHex())
            put("state_dir", stateDirectory.path)
        }

    /** Blocks in Rust until the core has answered. */
    private fun <Answer> call(request: JsonObject, serializer: KSerializer<Answer>): Answer {
        val text = try {
            core(request.toString())
        } catch (missing: LinkageError) {
            // The engine's library did not load: nothing can be signed or read.
            throw ShrincsException("SHRINCSnet's engine could not be loaded")
        }
        val envelope = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
            ?: throw ShrincsException("no answer")
        val ok = envelope["ok"]
        if (ok != null && ok !is JsonNull) return json.decodeFromJsonElement(serializer, ok)
        throw ShrincsException((envelope["error"] as? JsonPrimitive)?.contentOrNull ?: "no answer")
    }

    companion object {
        internal val json = Json { ignoreUnknownKeys = true }
    }
}

/** The SHRINCS core said no, in its own words. */
class ShrincsException(message: String) : Exception(message)

/**
 * Asks the core. A phone that cannot load its library answers with an
 * ordinary error, as a server that does not answer does. Every caller
 * handles that, so making a wallet goes on, on any network, and a wallet
 * left on SHRINCSnet opens to an error instead of stopping the app.
 */
internal fun callCore(request: String): String = try {
    ShrincsCore.call(request)
} catch (error: LinkageError) {
    throw ShrincsException("SHRINCSnet's engine could not be loaded on this phone.")
}

internal fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

internal fun String.hexToBytes(): ByteArray {
    val clean = if (length % 2 == 0) this else dropLast(1)
    return ByteArray(clean.length / 2) { index ->
        clean.substring(index * 2, index * 2 + 2).toIntOrNull(16)?.toByte() ?: 0
    }
}

/** How the next signature will be made. */
@Serializable
data class ShrincsSigning(
    val kind: Kind,
    /** Counters used so far, when the key has state. */
    val used: Long? = null,
    @SerialName("stateful_left") val statefulLeft: Long,
    @SerialName("next_signature_bytes") val nextSignatureBytes: Int,
) {
    @Serializable
    enum class Kind {
        /** Compact: a counter is left. */
        @SerialName("stateful") Stateful,

        /** No counter: a key restored from words, which may have signed elsewhere. */
        @SerialName("stateless") Stateless,

        /** Every counter has been used. */
        @SerialName("exhausted") Exhausted,
    }

    companion object {
        /** Before anything is known: the long stateless signature. */
        val Stateless = ShrincsSigning(kind = Kind.Stateless, used = null, statefulLeft = 0, nextSignatureBytes = 5_777)
    }
}

@Serializable
data class ShrincsDescription(
    val address: String,
    val descriptor: String,
    val signing: ShrincsSigning,
)

@Serializable
data class ShrincsRegistration(
    val registered: Boolean,
    val signing: ShrincsSigning,
)

/** One output of a transaction. */
@Serializable
data class ShrincsOutput(
    val value: Long,
    val address: String? = null,
    val ours: Boolean,
)

/** How one of the wallet's coins was spent, read from the witness. */
@Serializable
data class ShrincsSpend(
    /** "pqc" (the SHRINCS leaf, 0xc2), "ecc" (the P-521 leaf, 0xc4), or "other". */
    val leaf: String,
    /** The signature, with its sighash byte. */
    @SerialName("signature_bytes") val signatureBytes: Int,
    /** "stateful" or "stateless". */
    val kind: String,
    /**
     * For a stateful signature, its leaf, read from the signature's header:
     * how many levels under the root, and its left-to-right index there.
     */
    @SerialName("leaf_depth") val leafDepth: Int? = null,
    @SerialName("leaf_index") val leafIndex: Long? = null,
) {
    /**
     * Which of the key's 65 compact signatures this was, from its leaf. In
     * felt's unbalanced tree (depth 64), compact signature n is the
     * right-hand leaf n levels down, and the 65th is the left-hand leaf 64
     * levels down.
     */
    val compactNumber: Int?
        get() {
            if (kind != "stateful") return null
            val depth = leafDepth ?: return null
            return if (depth == 64 && leafIndex == 0L) 65 else depth
        }
}

/** A transaction as the chain has it, for the app to map onto a row. */
@Serializable
data class ShrincsFacts(
    val txid: String,
    val sent: Long,
    val received: Long,
    val fee: Long? = null,
    val height: Long? = null,
    @SerialName("confirmed_at") val confirmedAt: Long? = null,
    @SerialName("first_seen") val firstSeen: Long? = null,
    val outputs: List<ShrincsOutput>,
    val vsize: Long,
    /** One per input that spent the wallet's coins. */
    val spends: List<ShrincsSpend>,
)

@Serializable
data class ShrincsSync(
    val address: String,
    /** Confirmed coins and the wallet's own unconfirmed change. */
    val balance: Long,
    val transactions: List<ShrincsFacts>,
    val signing: ShrincsSigning,
)

/** One payment built for one fee rate, not yet signed. */
@Serializable
data class ShrincsPlan(
    val psbt: String? = null,
    val txid: String? = null,
    val fee: Long? = null,
    val amount: Long? = null,
    /** How many outputs the payment has: one when it sends everything. */
    val outputs: Int? = null,
    /** "insufficient_funds", "dust", "failed" or a rate problem. */
    val error: String? = null,
)

@Serializable
data class ShrincsSigned(
    val txid: String,
    val hex: String,
    /** The coins it spends, each as "txid:vout". */
    val inputs: List<String>,
    val fee: Long,
    val vsize: Long,
    /** One per input: "stateful" or "stateless". */
    val signatures: List<String>,
    @SerialName("signature_bytes") val signatureBytes: List<Int>,
    /** The compact signatures' counters, in input order; empty when stateless. */
    val counters: List<Long>,
    val signing: ShrincsSigning,
) {
    val raw: ByteArray get() = hex.hexToBytes()
}

@Serializable
private data class PlanAnswer(val plans: List<ShrincsPlan>)
