package com.swedishfrenchpress.felt.vaultkit

import kotlin.math.ceil
import kotlin.math.log2
import kotlin.math.pow

/** The Bitcoin network a vault lives on. */
enum class VaultNetwork(
    /** The name the app and the derivation of a vault's entropy use: bitcoin, signet or regtest. */
    val id: String,
    /** The human-readable part of a SegWit address. */
    internal val addressPrefix: String,
    /** The version bytes of base58 addresses: pay to key hash, pay to script hash. */
    internal val base58KeyHashVersion: Int,
    internal val base58ScriptHashVersion: Int,
    /** One byte for the derivation of a vault's secrets. Never renumber. */
    internal val derivationByte: Int,
    /** The name Espresso's lock files use. */
    internal val lockFileName: String,
) {
    BITCOIN("bitcoin", "bc", 0x00, 0x05, 0, "main"),
    SIGNET("signet", "tb", 0x6f, 0xc4, 1, "signet"),
    REGTEST("regtest", "bcrt", 0x6f, 0xc4, 2, "regtest");

    companion object {
        /** The network of a name the app uses, or null. */
        fun of(id: String): VaultNetwork? = entries.firstOrNull { it.id == id }

        internal fun ofLockFileName(name: String): VaultNetwork? = entries.firstOrNull { it.lockFileName == name }
    }
}

/**
 * How hard a vault is to forge, and how long its spend takes to find.
 *
 * A level is named for the forger's bound in bits: someone who has seen the
 * vault's one spend succeeds with a chance of at most 2^-level for each
 * transaction they try (2^-64.09, 2^-72.09, 2^-80.09). All three levels have
 * the same script layout: 79 commitments, 9 positions, 4 of them pinned.
 * They differ only in the length of the first position's short signature:
 * each byte less is 8 bits more for the forger and 8 bits more work for us.
 */
enum class VaultLevel(
    /** 64, 72 or 80. */
    val bits: Int,
    private val firstLength: Int,
) {
    LEVEL_64(64, 58),
    LEVEL_72(72, 57),
    LEVEL_80(80, 56);

    internal val layout: LockLayout
        get() = LockLayout(commitments = 79, positions = 9, pins = 4, lengths = listOf(firstLength) + List(8) { 59 })

    /**
     * The transactions the search tries on average before it finds the
     * spend: about 57,000 at level 64, 14.5 million at 72, 3.7 billion at 80
     * (2^15.79, 2^23.79, 2^31.79). The real number varies a lot from one
     * search to the next: about one search in twenty needs three times this.
     */
    val expectedTries: Double
        get() = 1 / (KEPT_FRACTION * layout.chancePerTry)

    /** The forger's bound for one try, in bits: 64.09, 72.09 or 80.09. */
    val forgeryBits: Double
        get() = layout.forgeryBits

    companion object {
        /**
         * The fraction of solutions that leave a forger the fewest arrangements,
         * 120, and may be published. Espresso measured it by sampling (0.952 for
         * this layout, docs/pins.md); the tests sample it again.
         */
        internal const val KEPT_FRACTION = 0.952

        /** The level of a number of bits, or null. */
        fun of(bits: Int): VaultLevel? = entries.firstOrNull { it.bits == bits }

        /** The level whose layout this is, if any. */
        internal fun of(layout: LockLayout): VaultLevel? = entries.firstOrNull { it.layout == layout }
    }
}

/**
 * The chance that one transaction fills every position, before the rule
 * on arrangements: W times the product of each position's chance.
 *
 * A scalar passes a position when |d ± s| has exactly the position's
 * number of bytes; that is 4 (L_b - L_(b-1)) of the q values of d, with
 * L_b = 2^(8b-1) - 1. W counts the ways to fill the positions: a pinned
 * position i can take any commitment left that has i more below it.
 */
internal val LockLayout.chancePerTry: Double
    get() {
        var log = 0.0
        for (length in lengths) {
            val bytes = (length - ShortSignature.OVERHEAD).toDouble()
            // log2(4 (2^(8b-1) - 2^(8b-9)) / 2^256); q is 2^256 to within one part in 2^127.
            log += 2 + (8 * bytes - 1) + log2(1 - 1 / 256.0) - 256
        }
        for (position in 1..positions) {
            val ways = if (position <= pins) commitments - 3 * position + 2 else commitments - pins - position + 1
            log += log2(ways.toDouble())
        }
        return 2.0.pow(log)
    }

/**
 * The first term of the forger's bound, in bits: the arrangements a
 * published spend leaves, times each position's chance 4 L / q. The
 * second term of the bound is more than 2^20 times smaller.
 */
internal val LockLayout.forgeryBits: Double
    get() {
        var log = log2(fewestArrangements.toDouble())
        for (length in lengths) {
            log += (8 * (length - ShortSignature.OVERHEAD) + 1 - 256).toDouble()
        }
        return -log
    }

/** The coin in the vault: the output that paid the vault's address. */
class VaultFunding private constructor(
    /** The funding transaction's id, as explorers show it. */
    val txid: String,
    /** Which of its outputs pays the vault. */
    val vout: UInt,
    /** The amount of that output in satoshis. */
    val amount: ULong,
) {
    internal val outPoint: OutPoint
        get() = OutPoint(hexToBytes(txid)!!.reversedArray(), vout)

    override fun equals(other: Any?): Boolean =
        other is VaultFunding && other.txid == txid && other.vout == vout && other.amount == amount

    override fun hashCode(): Int = txid.hashCode() * 31 + vout.hashCode() * 17 + amount.hashCode()

    override fun toString(): String = "VaultFunding($txid:$vout, $amount sat)"

    companion object {
        /**
         * From the raw funding transaction. Prefer this: the id and the amount
         * are read from the transaction itself, so they cannot be wrong.
         *
         * A spend built for a wrong amount is refused by every node, and the node
         * it was sent to has by then seen the vault's nine openings.
         */
        fun fromTransaction(transaction: ByteArray, payingTo: Vault): VaultFunding {
            val parsed = try {
                ParsedTransaction.parse(transaction)
            } catch (e: ParsedTransaction.ParseError) {
                throw VaultError.FundingNotUnderstood()
            }
            val target = payingTo.scriptPubKey
            val paying = parsed.outputs.indices.filter { parsed.outputs[it].script.contentEquals(target) }
            if (paying.isEmpty()) throw VaultError.FundingDoesNotPayTheVault()
            if (paying.size != 1) throw VaultError.FundingPaysTheVaultTwice()
            return VaultFunding(parsed.txid, paying[0].toUInt(), parsed.outputs[paying[0]].value)
        }

        /**
         * From an outpoint and an amount you already trust, for example your own
         * node's answer. The amount must be exactly the output's amount.
         */
        fun of(txid: String, vout: UInt, amount: ULong): VaultFunding {
            val bytes = hexToBytes(txid)
            if (bytes == null || bytes.size != 32) throw VaultError.FundingNotUnderstood()
            return VaultFunding(bytes.toHex(), vout, amount)
        }
    }
}

/** Where a vault's spend pays. */
sealed class VaultDestination {
    /** A Bitcoin address on the vault's network. */
    class Address(val address: String) : VaultDestination() {
        override fun equals(other: Any?): Boolean = other is Address && other.address == address
        override fun hashCode(): Int = address.hashCode()
        override fun toString(): String = address
    }

    /** A scriptPubKey of a kind every node relays: P2PKH, P2SH, P2WPKH, P2WSH or P2TR. */
    class ScriptPubKey(script: ByteArray) : VaultDestination() {
        private val bytes = script.copyOf()
        val script: ByteArray get() = bytes.copyOf()
        override fun equals(other: Any?): Boolean = other is ScriptPubKey && other.bytes.contentEquals(bytes)
        override fun hashCode(): Int = bytes.contentHashCode()
        override fun toString(): String = bytes.toHex()
    }
}

/**
 * Where a search has got to, so that it can be taken up again later: after
 * the app was suspended or closed, say. Every progress report carries one.
 * Store the latest next to the request it belongs to, and hand it back in
 * `VaultSpendOptions.resumeFrom`.
 *
 * A search that resumes finds the same transaction as one that runs in one
 * go: the checkpoint only says which transactions were already tried in
 * vain. It is tied to its request (vault, coin, destination and fee); given
 * to any other request it is ignored, and that search starts from the beginning.
 */
class VaultSearchCheckpoint(
    /** The first transactions of the search order, this many, hold no spend. */
    val tries: ULong,
    request: ByteArray,
) {
    private val fingerprint = request.copyOf()

    /** A fingerprint of the request the checkpoint belongs to. It holds no secret. */
    val request: ByteArray get() = fingerprint.copyOf()

    /** The checkpoint as a short line of text, to store. */
    fun encode(): String = "$tries:${fingerprint.toHex()}"

    override fun equals(other: Any?): Boolean =
        other is VaultSearchCheckpoint && other.tries == tries && other.fingerprint.contentEquals(fingerprint)

    override fun hashCode(): Int = tries.hashCode() * 31 + fingerprint.contentHashCode()

    override fun toString(): String = "VaultSearchCheckpoint(${encode()})"

    companion object {
        /** Reads what `encode` wrote. Null when the text is not a checkpoint. */
        fun decode(text: String): VaultSearchCheckpoint? {
            val parts = text.split(":")
            if (parts.size != 2) return null
            val tries = parts[0].toULongOrNull() ?: return null
            val request = hexToBytes(parts[1]) ?: return null
            if (request.size != 32) return null
            return VaultSearchCheckpoint(tries, request)
        }
    }
}

/** Choices for a spend that have sensible defaults. */
data class VaultSpendOptions(
    /**
     * The lowest fee rate accepted, in satoshis per virtual byte. Nodes
     * commonly refuse to relay below 1. A spend that is refused has still
     * shown the vault's openings to the node it was sent to.
     */
    val minimumFeeRate: Double = 1.0,
    /** How many threads search. Null uses every core. */
    val threads: Int? = null,
    /** A checkpoint of an earlier search for the same request, to go on from. */
    val resumeFrom: VaultSearchCheckpoint? = null,
) {
    init {
        require(minimumFeeRate.isFinite() && minimumFeeRate >= 0) { "the lowest fee rate is a number from zero up" }
    }

    /** The least fee, in satoshis, this rate asks of a transaction of `virtualSize`. */
    internal fun minimumFee(virtualSize: Int): ULong = ceil(minimumFeeRate * virtualSize).toULong()
}

/** How a running search is doing. */
class VaultSearchProgress internal constructor(
    /** Transactions tried so far in this run, on all threads together. */
    val tries: ULong,
    /** The average number a search of this level needs. Not a limit. */
    val expectedTries: Double,
    /** Seconds since this run started. */
    val elapsed: Double,
    /**
     * Transactions that were tried before this run, when it resumed from a
     * checkpoint; otherwise zero. `resumedFrom + tries` is the whole search so far.
     */
    val resumedFrom: ULong,
    /** Where to take the search up again if this run is cut short. */
    val checkpoint: VaultSearchCheckpoint,
    /**
     * The pieces each search thread has gone through in vain in this run,
     * by thread number: one thread for each core.
     */
    val piecesByThread: List<Int> = emptyList(),
    /**
     * The thread that found the spend, once one has. A piece other threads
     * had started before it may still turn up an earlier spend, which then wins.
     */
    val foundBy: Int? = null,
    /** Nonces in one piece for the active kernel (2^18 on native). */
    val pieceSize: ULong = 262_144uL,
) {
    /** Tries per second in this run. */
    val triesPerSecond: Double
        get() = if (elapsed > 0) tries.toDouble() / elapsed else 0.0
}

/** A vault's spend: found, assembled and checked. */
class VaultSpend internal constructor(
    rawTransaction: ByteArray,
    /** Its id, as explorers show it. */
    val txid: String,
    /** Its size for fee purposes, in virtual bytes. */
    val virtualSize: Int,
    /** Its weight. */
    val weight: Int,
    /** The fee it pays, in satoshis. */
    val fee: ULong,
    /** What it pays to the destination, in satoshis. */
    val amountPaid: ULong,
    /** The nonce the search settled on: the locktime, a time in the past. */
    val locktime: UInt,
    /** The other half of the nonce: the input's sequence number. */
    val sequence: UInt,
    /**
     * Where in the search order the spend was found: the search tried this
     * many transactions in order before and including this one. The same
     * inputs always give the same number and the same transaction.
     */
    val tries: ULong,
    /**
     * How many orders of this spend's openings the script would accept.
     * Always the fewest possible, 120.
     */
    val arrangements: Int,
) {
    private val raw = rawTransaction.copyOf()

    /** The transaction, ready to broadcast. */
    val rawTransaction: ByteArray get() = raw.copyOf()

    val rawTransactionHex: String get() = raw.toHex()

    override fun equals(other: Any?): Boolean =
        other is VaultSpend && other.raw.contentEquals(raw) && other.txid == txid && other.virtualSize == virtualSize &&
            other.weight == weight && other.fee == fee && other.amountPaid == amountPaid && other.locktime == locktime &&
            other.sequence == sequence && other.tries == tries && other.arrangements == arrangements

    override fun hashCode(): Int = raw.contentHashCode()

    override fun toString(): String = "VaultSpend($txid)"
}

/** What VaultKit refuses, and why. */
sealed class VaultError(message: String) : Exception(message) {
    /** A vault is made from exactly 32 bytes of entropy. */
    class EntropyMustBe32Bytes : VaultError("A vault is made from exactly 32 bytes of entropy.")

    /** The destination is not a Bitcoin address. */
    class AddressNotUnderstood : VaultError("That is not a Bitcoin address.")

    /** The destination is an address of another network. */
    class AddressOnAnotherNetwork : VaultError("That address belongs to another Bitcoin network.")

    /** The destination script is not of a kind every node relays to. */
    class DestinationNotStandard : VaultError("Nodes do not relay payments to that kind of script.")

    /** The destination is the vault itself. A vault is used once. */
    class DestinationIsTheVault : VaultError("A vault cannot pay itself. It is used once.")

    /** The funding transaction or its id could not be read. */
    class FundingNotUnderstood : VaultError("The funding transaction could not be read.")

    /** No output of the funding transaction pays this vault. */
    class FundingDoesNotPayTheVault : VaultError("That transaction does not pay this vault.")

    /**
     * More than one output pays this vault. A vault can only be spent once,
     * so it can only release one of them.
     */
    class FundingPaysTheVaultTwice :
        VaultError("That transaction pays this vault more than once. A vault can only release one payment.")

    /** The fee is as large as the amount, or larger. */
    class FeeExceedsAmount : VaultError("The fee is as large as the amount in the vault.")

    /** What is left after the fee is less than nodes relay. `minimum` is the least the payment may be. */
    class PaymentTooSmall(val minimum: ULong) : VaultError("After the fee, less than $minimum sat is left, which nodes do not relay.")

    /** The fee is below the lowest rate accepted. `minimum` is the least the fee may be. */
    class FeeTooLow(val minimum: ULong) : VaultError("The fee is too low to be relayed. It has to be at least $minimum sat.")

    /** Every nonce was tried. This does not happen in practice. */
    class SearchExhausted : VaultError("No spend was found.")

    /** A spend failed VaultKit's own check and was not returned. This is a bug in VaultKit. */
    class CheckFailed(val reason: String) : VaultError("The spend failed its check and was not returned: $reason")

    /** The lock file could not be read. */
    class LockFileNotUnderstood(val reason: String) : VaultError("The lock file could not be read: $reason")

    /** The secrets do not keep the rule that every opening stays apart from every other. */
    class SecretsBreakTheSetupRule : VaultError("These secrets do not make a sound vault.")
}
