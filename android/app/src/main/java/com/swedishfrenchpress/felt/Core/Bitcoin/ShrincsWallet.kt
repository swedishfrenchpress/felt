package com.swedishfrenchpress.felt.Core.Bitcoin

import com.swedishfrenchpress.felt.Core.AppLogger
import java.io.File
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.Serializable

/**
 * The keys of the wallet on SHRINCSnet, where its coins are locked by
 * SHRINCS: one Pay-to-Merkle-Root address with one leaf, a SHRINCS key
 * (iOS `ShrincsKeys`). The key comes from the wallet's words, so the
 * words bring it back. The SHRINCS counter does not: it lives on this phone
 * only, and only for words this app made. Words restored here sign the long
 * stateless way, which is always safe.
 */
object ShrincsKeys {
    /**
     * Version 1; never change it, or the words stop bringing the coins back.
     * The key it makes also names the key's counter, so a change would lose
     * count of the signatures already made.
     */
    private const val SALT = "felt shrincsnet account v1"

    /** The name of the counters' folder, under the app's no-backup files. */
    const val STATE_DIRECTORY_NAME = "shrincs-state"

    /** The key, from the wallet's words: the same one the iPhone derives. */
    fun account(mnemonic: String, stateDirectory: File): ShrincsAccount = ShrincsAccount(
        shrincsSeed = derive(mnemonic, "shrincs", 48),
        stateDirectory = stateDirectory,
    )

    /** HKDF-SHA256 (RFC 5869) of the words' UTF-8, with felt's salt and [info]. */
    internal fun derive(mnemonic: String, info: String, length: Int): ByteArray =
        hkdfSha256(mnemonic.toByteArray(Charsets.UTF_8), SALT.toByteArray(Charsets.UTF_8), info.toByteArray(Charsets.UTF_8), length)

    internal fun hkdfSha256(inputKey: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        require(length in 1..255 * 32)
        val extract = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(salt, "HmacSHA256")) }
        val pseudoRandomKey = extract.doFinal(inputKey)
        val expand = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(pseudoRandomKey, "HmacSHA256")) }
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
            previous.copyInto(out, written, 0, take)
            written += take
            counter += 1
        }
        return out
    }

    /**
     * The wallet is being deleted or replaced: its counters go with it, so
     * nothing named after its key stays on the phone. Safe, because only new
     * words ever start a counter: the same words can only come back by being
     * restored, and restored words sign the stateless way. A counter left
     * behind would instead let restored words go on signing compactly.
     */
    fun forgetCounters(stateDirectory: File) {
        if (stateDirectory.exists() && !stateDirectory.deleteRecursively()) {
            AppLogger.wallet.error("[shrincs] the SHRINCS counters could not all be deleted")
        }
    }
}

/** What SHRINCS put into one transaction, for its receipt's details. */
@Serializable
data class ShrincsTransactionDetails(
    /** The transaction's size. */
    val vsize: Long,
    /** How many outputs it has, to size an ordinary payment like it. */
    val outputs: Int,
    /** One per input that spent the wallet's coins, read from the chain. */
    val spends: List<ShrincsSpend>,
    /** The compact signatures' counters, known for payments this phone signed. */
    val counters: List<Long>,
    /** It pays the wallet's SHRINCS address. */
    val paysShrincsAddress: Boolean,
)

/** The SHRINCS side of the wallet on SHRINCSnet, beside its snapshot. */
data class ShrincsWalletDetails(
    val address: String,
    val signing: ShrincsSigning,
    val transactions: Map<String, ShrincsTransactionDetails>,
)

/**
 * The wallet on SHRINCSnet, in BDK's place (iOS `ShrincsBackend`): the
 * SHRINCS core reads the chain, plans and signs; this keeps its last answer,
 * and a little of what only this phone knows (payments just sent, and which
 * counters signed them), in a file next to where BDK's store would be.
 * Owned by [BdkWalletEngine], used on its thread only.
 */
class ShrincsBackend(
    val account: ShrincsAccount,
    address: String,
    signing: ShrincsSigning?,
    private val cacheFile: File?,
) {
    var address: String = address
        private set
    var signing: ShrincsSigning? = signing
        private set

    /** A payment built for a review: the unsigned transaction and how many outputs it has. */
    class Prepared(val psbt: String, val send: PreparedSend, val outputs: Int?)

    /** Payments built for a review, by their id. */
    val prepared = mutableMapOf<Long, Prepared>()

    @Serializable
    private data class Cache(
        /** The address it was read for. A file for another is not used. */
        var address: String? = null,
        var balance: Long = 0,
        var transactions: List<ChainTransaction> = emptyList(),
        var details: Map<String, ShrincsTransactionDetails> = emptyMap(),
        /** Payments sent from this phone, with when, in milliseconds. */
        var sent: Map<String, Long> = emptyMap(),
        /**
         * The coins ("txid:vout") spent by payments sent from this phone
         * that the server has not listed yet.
         */
        var sentInputs: Map<String, List<String>> = emptyMap(),
        /**
         * What was asked to be sent in payments to the wallet's own address.
         * The wallet has one address, so on the chain such a payment and its
         * change look the same; only the phone that sent it knows.
         */
        var paidToSelf: Map<String, Long> = emptyMap(),
    )

    private val cache: Cache

    /** A cache from an earlier look was found on disk. */
    val hasCache: Boolean

    init {
        val stored = cacheFile?.takeIf { it.exists() }?.let { file ->
            runCatching { ShrincsAccount.json.decodeFromString(Cache.serializer(), file.readText()) }.getOrNull()
        }?.takeIf { it.address == null || it.address == address }
        cache = stored ?: Cache()
        hasCache = stored != null
        cache.address = address
    }

    fun snapshot(): WalletSnapshot {
        val receive = ReceiveAddress(index = 0, address = address)
        return WalletSnapshot(
            balanceSats = cache.balance,
            transactions = cache.transactions,
            receiveAddress = receive,
            // SHRINCSnet's wallet has one address, as SHRINCSnet's own wallet does.
            canRevealReceiveAddress = false,
            unusedReceiveAddresses = listOf(receive),
            shrincs = ShrincsWalletDetails(
                address = address,
                signing = signing ?: ShrincsSigning.Stateless,
                transactions = cache.details,
            ),
        )
    }

    /**
     * Takes the server's answer in. A payment this phone sent in the last
     * two minutes that the answer does not list yet is kept as it was.
     * Returns the payments in that this look found in a block, for the home
     * arrival.
     */
    fun apply(sync: ShrincsSync, nowMillis: Long = System.currentTimeMillis()): List<ConfirmedReceipt> {
        address = sync.address
        cache.address = sync.address
        signing = sync.signing
        val listed = sync.transactions.mapTo(HashSet()) { it.txid }
        val before = cache.transactions.associateBy { it.txid }
        val keep = cache.transactions.filter { stored ->
            if (stored.txid in listed) return@filter false
            val sentAt = cache.sent[stored.txid] ?: return@filter false
            nowMillis - sentAt < SENT_GRACE_MILLIS
        }
        val read = sync.transactions.map { facts -> chainTransaction(facts, cache.paidToSelf[facts.txid]) }
        cache.transactions = read + keep
        // Spends of ours still kept back are not in the balance yet. A
        // payment to the wallet's own address only costs its fee.
        val keptOut = keep.sumOf { (it.sentSats - it.receivedSats).coerceAtLeast(0L) }
        cache.balance = (sync.balance - keptOut).coerceAtLeast(0L)
        // Once the server lists a payment, it knows which coins it spent.
        cache.sentInputs = cache.sentInputs.filterKeys { it !in listed }
        val details = cache.details.toMutableMap()
        for (facts in sync.transactions) {
            val known = details[facts.txid]
            details[facts.txid] = ShrincsTransactionDetails(
                vsize = facts.vsize,
                outputs = facts.outputs.size,
                spends = facts.spends,
                counters = known?.counters.orEmpty(),
                paysShrincsAddress = facts.outputs.any { it.ours },
            )
        }
        cache.details = details
        cache.sent = cache.sent.filterValues { nowMillis - it < SENT_KEPT_MILLIS }
        cache.sentInputs = cache.sentInputs.filterKeys { it in cache.sent }
        save()
        // A payment in that this look found in a block, which the wallet
        // knew only on its way or not at all.
        return read.mapNotNull { transaction ->
            val net = transaction.receivedSats - transaction.sentSats
            val wasConfirmed = before[transaction.txid]?.isConfirmed == true
            if (transaction.isConfirmed && !wasConfirmed && net > 0L) ConfirmedReceipt(transaction.txid, net) else null
        }
    }

    /**
     * A payment this phone signed and handed to the network: in the records
     * at once, with the counters that signed it. [outputs] is how many the
     * payment has, when its plan said.
     */
    fun admit(signed: ShrincsSigned, send: PreparedSend, outputs: Int? = null, nowMillis: Long = System.currentTimeMillis()) {
        signing = signed.signing
        // A payment to the wallet's own address comes straight back: only
        // its fee leaves the balance.
        val toSelf = send.address == address
        val transaction = ChainTransaction(
            txid = signed.txid,
            sentSats = send.amountSats + signed.fee,
            receivedSats = if (toSelf) send.amountSats else 0L,
            feeSats = signed.fee,
            isConfirmed = false,
            confirmationTimeSeconds = null,
            lastSeenSeconds = nowMillis / 1000,
            outputs = listOf(
                ChainOutput(
                    valueSats = send.amountSats,
                    address = send.address,
                    owner = if (toSelf) OutputOwner.Receive else OutputOwner.Other,
                    receiveIndex = if (toSelf) 0 else null,
                ),
            ),
        )
        cache.transactions = cache.transactions.filterNot { it.txid == signed.txid } + transaction
        val leaves = if (toSelf) signed.fee else send.totalSats
        cache.balance = (cache.balance - leaves).coerceAtLeast(0L)
        if (toSelf) cache.paidToSelf = cache.paidToSelf + (signed.txid to send.amountSats)
        cache.sentInputs = cache.sentInputs + (signed.txid to signed.inputs)
        cache.details = cache.details + (
            signed.txid to ShrincsTransactionDetails(
                vsize = signed.vsize,
                // A payment with change, unless its plan said otherwise, until
                // the next look at the chain says.
                outputs = outputs ?: 2,
                spends = signed.signatures.zip(signed.signatureBytes) { kind, bytes ->
                    ShrincsSpend(leaf = "pqc", signatureBytes = bytes, kind = kind)
                },
                counters = signed.counters,
                paysShrincsAddress = toSelf,
            )
            )
        cache.sent = cache.sent + (signed.txid to nowMillis)
        save()
    }

    /**
     * A signature was made for a payment the network then refused: its
     * counter is spent all the same.
     */
    fun noteSigning(signing: ShrincsSigning) {
        this.signing = signing
    }

    /**
     * The coins spent by payments this phone sent in the last two minutes
     * that the server has not listed yet. A new payment is never built from
     * them: it would be refused, and its signature's counter wasted.
     */
    fun coinsToAvoid(nowMillis: Long = System.currentTimeMillis()): List<String> =
        cache.sentInputs
            .filterKeys { txid -> cache.sent[txid]?.let { nowMillis - it < SENT_GRACE_MILLIS } ?: false }
            .values
            .flatten()
            .sorted()

    fun virtualSize(txid: String): Long? = cache.details[txid]?.vsize

    private fun save() {
        val file = cacheFile ?: return
        runCatching {
            file.parentFile?.mkdirs()
            val temporary = File(file.path + ".tmp")
            temporary.writeText(ShrincsAccount.json.encodeToString(Cache.serializer(), cache))
            if (!temporary.renameTo(file)) {
                file.delete()
                check(temporary.renameTo(file)) { "The SHRINCS wallet's file could not be written." }
            }
        }.onFailure { AppLogger.wallet.error("[shrincs] the wallet's file could not be written", it) }
    }

    companion object {
        /**
         * How long a payment just sent counts as the wallet's own record
         * when a sync does not list it yet. As BDK's wallet: two minutes.
         */
        const val SENT_GRACE_MILLIS = 120_000L

        /** How long this phone remembers having sent a payment. */
        private const val SENT_KEPT_MILLIS = 24 * 60 * 60 * 1_000L

        /** Where the SHRINCS wallet's file sits: beside where BDK's store would be. */
        fun cacheFile(storeFile: File): File =
            File(storeFile.parentFile, storeFile.name.substringBeforeLast('.') + ".shrincs.json")

        /**
         * The chain's view of a transaction, as the app maps every wallet's.
         * The wallet's own outputs are payments to its one receive address.
         * A payment to that address from this phone, whose amount it knows
         * ([paidToSelf]), names the output that was asked for as the payment
         * and the rest as change, since on the chain the two look the same.
         */
        fun chainTransaction(facts: ShrincsFacts, paidToSelf: Long? = null): ChainTransaction {
            val toSelf = paidToSelf != null && facts.sent > 0L && facts.outputs.isNotEmpty() && facts.outputs.all { it.ours }
            val asked = if (toSelf) facts.outputs.indexOfFirst { it.value == paidToSelf } else -1
            return ChainTransaction(
                txid = facts.txid,
                sentSats = facts.sent,
                receivedSats = facts.received,
                feeSats = facts.fee,
                isConfirmed = facts.height != null,
                confirmationTimeSeconds = facts.confirmedAt,
                confirmationHeight = facts.height,
                lastSeenSeconds = if (facts.height == null) facts.firstSeen else null,
                outputs = facts.outputs.mapIndexed { index, output ->
                    val owner = when {
                        !output.ours -> OutputOwner.Other
                        asked >= 0 && index != asked -> OutputOwner.Change
                        else -> OutputOwner.Receive
                    }
                    ChainOutput(
                        valueSats = output.value,
                        address = output.address,
                        owner = owner,
                        receiveIndex = if (owner == OutputOwner.Receive) 0 else null,
                    )
                },
            )
        }
    }
}
