package com.swedishfrenchpress.felt.Core.Vault

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Espresso Systems' public list of vault payments on Bitcoin's main network:
 * every PQSB payment into a vault and every spend out of one, each spend
 * checked again by their own tools. felt reads it as a second opinion that
 * does not come from this app.
 *
 * One static file, about a megabyte, rebuilt about once a block by
 * Espresso's scanner (`python3 -m qsb2 scan`, in their repository under
 * `pqai-btc-everything/implementation-app/docs/explorer.md`). Downloading the
 * whole of it says nothing about which vault is ours.
 *
 * The same as `EspressoIndex` in the iPhone app, which is the specification.
 */
data class EspressoIndex(
    val version: Int,
    val chain: String,
    /** When it was last written, in Unix time (seconds). */
    val updated: Double?,
    val startHeight: Long?,
    val tip: Tip?,
    val entries: List<EspressoEntry>,
    /** Spends seen before their block, when Espresso's scanner looks there. */
    val mempool: List<EspressoEntry> = emptyList(),
) {
    data class Tip(val height: Long, val hash: String?)

    /**
     * What the list says about one vault: its spend and the payment into it.
     * Only a spend Espresso lists at its block counts. One still in their
     * mempool list has no block, miner or every check yet, and what is kept
     * is never read again.
     */
    fun outcome(spend: String, funding: String, spendHeight: Long?): EspressoOutcome {
        if (chain != "main") return EspressoOutcome.NotListed(scannedPast = false)
        val spendEntry = entries.firstOrNull { it.kind == "spend" && it.txid == spend }
        if (spendEntry == null) {
            // The list has read past the spend's block and still holds nothing
            // for it: Espresso did not take it for a vault spend.
            val past = spendHeight?.let { height -> (tip?.height ?: 0L) >= height } ?: false
            return EspressoOutcome.NotListed(scannedPast = past)
        }
        val fundingEntry = entries.firstOrNull { it.kind == "funding" && it.txid == funding }
        return EspressoOutcome.Listed(EspressoCheck(spend = spendEntry, funding = fundingEntry, list = listFacts))
    }

    val listFacts: EspressoCheck.ListFacts
        get() = EspressoCheck.ListFacts(
            version = version,
            chain = chain,
            updated = updated,
            startHeight = startHeight,
            tipHeight = tip?.height,
            entryCount = entries.size,
        )

    companion object {
        /** Where Espresso publishes it. Bitcoin's main network only. */
        const val URL = "https://quantum.espressosys.com/index.json"

        /** Their page for one transaction: the list opens straight on it. */
        fun pageUrl(txid: String): String = "https://quantum.espressosys.com/#$txid"

        /** More than this is not their list. */
        const val MAXIMUM_BYTES = 32 * 1024 * 1024

        private val parser = Json { ignoreUnknownKeys = true }

        /**
         * Reads the list. Throws for something that is not the list; one
         * entry in a shape felt does not know never costs the rest of it.
         */
        fun decode(bytes: ByteArray): EspressoIndex = decode(bytes.toString(Charsets.UTF_8))

        fun decode(text: String): EspressoIndex {
            val root = parser.parseToJsonElement(text) as? JsonObject ?: throw EspressoFormatException("not an object")
            val version = root.requireInt("version")
            val chain = root.requireString("chain")
            // Present in the wrong shape: not the list (as iOS's `decodeIfPresent`).
            val updated = root.strict("updated") { it.double() }
            val startHeight = root.strict("start_height") { it.unsigned32() }
            val tip = root.strict("tip") { element ->
                val tip = element as? JsonObject ?: return@strict null
                val height = tip["height"]?.unsigned32() ?: return@strict null
                Tip(height = height, hash = tip["hash"]?.let { hash -> if (hash is JsonNull) null else hash.string() ?: return@strict null })
            }
            val entries = (root["entries"] as? JsonArray ?: throw EspressoFormatException("entries"))
                .mapNotNull(EspressoEntry::lenient)
            val mempool = (root["mempool"] as? JsonArray)?.mapNotNull(EspressoEntry::lenient) ?: emptyList()
            return EspressoIndex(version, chain, updated, startHeight, tip, entries, mempool)
        }

        private fun JsonObject.requireInt(key: String): Int =
            this[key]?.int() ?: throw EspressoFormatException(key)

        private fun JsonObject.requireString(key: String): String =
            this[key]?.string() ?: throw EspressoFormatException(key)

        /** Absent or null is nothing; present in a shape [read] refuses is not the list. */
        private fun <T> JsonObject.strict(key: String, read: (JsonElement) -> T?): T? {
            val element = this[key] ?: return null
            if (element is JsonNull) return null
            return read(element) ?: throw EspressoFormatException(key)
        }
    }
}

/** Something that is not Espresso's list. */
class EspressoFormatException(what: String) : Exception("Not Espresso's list: $what")

/**
 * One payment into a vault, or one spend out of one, as Espresso lists it.
 * Every field but the transaction, its kind and the verdict may be missing.
 * Serialized under Espresso's own names, so "Copy Espresso's entries as JSON"
 * gives back what their list says.
 */
@Serializable
data class EspressoEntry(
    val txid: String,
    /** "funding" or "spend". */
    val kind: String,
    /** The input (a spend) or the output (a funding) that is the vault's. */
    val n: Long? = null,
    val mode: String? = null,
    val layout: String? = null,
    val level: Int? = null,
    @SerialName("D") val lengths: List<Int>? = null,
    @SerialName("forgery_bits") val forgeryBits: Double? = null,
    @SerialName("script_bytes") val scriptBytes: Int? = null,
    @SerialName("script_ops") val scriptOps: Int? = null,
    @SerialName("script_sha256") val scriptSha256: String? = null,
    val height: Long? = null,
    @SerialName("block_hash") val blockHash: String? = null,
    val position: Int? = null,
    val time: Double? = null,
    val miner: Miner? = null,
    val fee: Long? = null,
    val vsize: Int? = null,
    @SerialName("fee_rate") val feeRate: Double? = null,
    val value: Long? = null,
    @SerialName("out_value") val outValue: Long? = null,
    val funding: Outpoint? = null,
    @SerialName("spent_by") val spentBy: Outpoint? = null,
    val derived: Boolean? = null,
    val details: Details? = null,
    /** Each check Espresso ran, by its own name, and whether it passed. */
    val checks: Map<String, Boolean> = emptyMap(),
    /** Espresso's verdict: every check passed. */
    val ok: Boolean,
) {
    @Serializable
    data class Miner(val tag: String? = null, val pool: String? = null)

    @Serializable
    data class Outpoint(
        val txid: String,
        val vout: Long? = null,
        val input: Long? = null,
        val height: Long? = null,
    )

    @Serializable
    data class Details(
        @SerialName("witness_items") val witnessItems: Int? = null,
        @SerialName("witness_bytes") val witnessBytes: Int? = null,
        val model: String? = null,
        val arrangements: Int? = null,
        val cutoff: Int? = null,
        @SerialName("forgery_bits_spend") val forgeryBitsSpend: Double? = null,
        @SerialName("t_lengths") val tLengths: List<Int>? = null,
    )

    internal companion object {
        /** One entry, or null when it lacks its transaction, kind or verdict. */
        fun lenient(element: JsonElement): EspressoEntry? {
            val o = element as? JsonObject ?: return null
            val txid = o["txid"]?.string() ?: return null
            val kind = o["kind"]?.string() ?: return null
            val ok = o["ok"]?.bool() ?: return null
            // Each field on its own: one in a shape felt does not know is
            // left out, never the entry.
            val checks = (o["checks"] as? JsonObject)?.let { map ->
                val read = map.mapValues { (_, value) -> value.bool() }
                if (read.values.any { it == null }) null else read.mapValues { it.value!! }
            } ?: emptyMap()
            return EspressoEntry(
                txid = txid,
                kind = kind,
                ok = ok,
                checks = checks,
                n = o["n"]?.unsigned32(),
                mode = o["mode"]?.string(),
                layout = o["layout"]?.string(),
                level = o["level"]?.int(),
                lengths = o["D"]?.intList(),
                forgeryBits = o["forgery_bits"]?.double(),
                scriptBytes = o["script_bytes"]?.int(),
                scriptOps = o["script_ops"]?.int(),
                scriptSha256 = o["script_sha256"]?.string(),
                height = o["height"]?.unsigned32(),
                blockHash = o["block_hash"]?.string(),
                position = o["position"]?.int(),
                time = o["time"]?.double(),
                miner = (o["miner"] as? JsonObject)?.let { m ->
                    Miner(tag = m["tag"]?.string(), pool = m["pool"]?.string())
                },
                fee = o["fee"]?.unsigned64(),
                vsize = o["vsize"]?.int(),
                feeRate = o["fee_rate"]?.double(),
                value = o["value"]?.unsigned64(),
                outValue = o["out_value"]?.unsigned64(),
                funding = o["funding"]?.outpoint(),
                spentBy = o["spent_by"]?.outpoint(),
                derived = o["derived"]?.bool(),
                details = (o["details"] as? JsonObject)?.let { d ->
                    Details(
                        witnessItems = d["witness_items"]?.int(),
                        witnessBytes = d["witness_bytes"]?.int(),
                        model = d["model"]?.string(),
                        arrangements = d["arrangements"]?.int(),
                        cutoff = d["cutoff"]?.int(),
                        forgeryBitsSpend = d["forgery_bits_spend"]?.double(),
                        tLengths = d["t_lengths"]?.intList(),
                    )
                },
            )
        }

        private fun JsonElement.outpoint(): Outpoint? {
            val o = this as? JsonObject ?: return null
            val txid = o["txid"]?.string() ?: return null
            return Outpoint(
                txid = txid,
                vout = o["vout"]?.unsigned32(),
                input = o["input"]?.unsigned32(),
                height = o["height"]?.unsigned32(),
            )
        }
    }
}

// Reading one JSON value as Swift's `Decodable` would: the type must match.

private fun JsonElement.primitive(): JsonPrimitive? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }

private fun JsonElement.string(): String? = primitive()?.takeIf { it.isString }?.content

private fun JsonElement.bool(): Boolean? = primitive()?.takeIf { !it.isString }?.booleanOrNull

private fun JsonElement.double(): Double? = primitive()?.takeIf { !it.isString }?.doubleOrNull

private fun JsonElement.whole(): Long? = primitive()?.takeIf { !it.isString }?.longOrNull

private fun JsonElement.int(): Int? = whole()?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()

private fun JsonElement.unsigned32(): Long? = whole()?.takeIf { it in 0L..0xFFFF_FFFFL }

private fun JsonElement.unsigned64(): Long? = whole()?.takeIf { it >= 0L }

private fun JsonElement.intList(): List<Int>? {
    val array = this as? JsonArray ?: return null
    val read = array.map { it.int() }
    return if (read.any { it == null }) null else read.map { it!! }
}

/** What Espresso's list said about one vault, kept on the phone once found. */
@Serializable
data class EspressoCheck(
    /** The spend that opened the vault: the transaction Espresso checked. */
    val spend: EspressoEntry,
    /** The payment into the vault, found by Espresso through the spend. */
    val funding: EspressoEntry? = null,
    /** The list as it was when the spend was found in it. */
    val list: ListFacts,
) {
    @Serializable
    data class ListFacts(
        val version: Int,
        val chain: String,
        /** When the list was written, in Unix time (seconds). */
        val updated: Double? = null,
        val startHeight: Long? = null,
        val tipHeight: Long? = null,
        val entryCount: Int,
    )

    enum class Verdict {
        /** Espresso's verdict is ok and every check it recorded passed. */
        Passed,

        /** Espresso's verdict is not ok, or a check did not pass. */
        Failed,

        /** Espresso's verdict is ok but felt could read none of its checks: never shown as passed on nothing. */
        Unreadable,
    }

    val verdict: Verdict
        get() = when {
            !spend.ok || spend.checks.values.any { !it } -> Verdict.Failed
            spend.checks.isEmpty() -> Verdict.Unreadable
            else -> Verdict.Passed
        }

    /** Every check passed, by Espresso's own verdict, and there were checks. */
    val passed: Boolean get() = verdict == Verdict.Passed

    data class KnownCheck(val id: String, val title: String, val detail: String)

    data class NamedCheck(val id: String, val title: String, val detail: String, val passed: Boolean)

    /**
     * The checks this spend got, in reading order. A check Espresso adds
     * later is shown by its own name.
     */
    val namedChecks: List<NamedCheck>
        get() {
            val named = KNOWN_CHECKS.mapNotNull { known ->
                spend.checks[known.id]?.let { NamedCheck(known.id, known.title, known.detail, it) }
            }.toMutableList()
            spend.checks.entries.sortedBy { it.key }
                .filter { (id, _) -> KNOWN_CHECKS.none { it.id == id } }
                .forEach { (id, passed) -> named += NamedCheck(id, id, "A check Espresso runs.", passed) }
            return named
        }

    companion object {
        /**
         * The checks Espresso runs on a SegWit vault spend, by their names in
         * the list, in the order a person reads them, each in plain words.
         */
        val KNOWN_CHECKS: List<KnownCheck> = listOf(
            KnownCheck("consensus", "Bitcoin's own rules", "Bitcoin Core's consensus library accepts the spend."),
            KnownCheck("relay", "Passed on by the network", "Ordinary nodes relay it. No deal with a miner was needed."),
            KnownCheck("model", "The vault's security model", "Espresso's model of the lock accepts how it was opened."),
            KnownCheck("rebuilt", "Rebuilt from scratch", "Espresso built the lock again and got the same script."),
            KnownCheck("script_hash", "Lock matches its address", "The script hashes to the vault's address."),
            KnownCheck("arrangements", "Pins hold", "A forger is left no more orderings than the design allows."),
            KnownCheck("t_lengths", "Signature lengths", "Each piece is the length the design expects."),
        )
    }
}

sealed interface EspressoOutcome {
    data class Listed(val check: EspressoCheck) : EspressoOutcome

    /** Not in the list. [scannedPast]: the list has read past the spend's block. */
    data class NotListed(val scannedPast: Boolean) : EspressoOutcome
}
