package com.swedishfrenchpress.felt.testing

import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.CompletableDeferred
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.Bitcoin.ChainOutput
import com.swedishfrenchpress.felt.Core.Bitcoin.ChainTransaction
import com.swedishfrenchpress.felt.Core.Bitcoin.ConfirmedReceipt
import com.swedishfrenchpress.felt.Core.Bitcoin.FeeRates
import com.swedishfrenchpress.felt.Core.Bitcoin.FeeSpeed
import com.swedishfrenchpress.felt.Core.Bitcoin.MempoolHistogram
import com.swedishfrenchpress.felt.Core.Bitcoin.OutputOwner
import com.swedishfrenchpress.felt.Core.Bitcoin.PreparedSend
import com.swedishfrenchpress.felt.Core.Bitcoin.RawBroadcastOutcome
import com.swedishfrenchpress.felt.Core.Bitcoin.ScriptCoin
import com.swedishfrenchpress.felt.Core.Bitcoin.ReceiveAddress
import com.swedishfrenchpress.felt.Core.Bitcoin.SendAmount
import com.swedishfrenchpress.felt.Core.Bitcoin.SendDraft
import com.swedishfrenchpress.felt.Core.Bitcoin.SendOutcome
import com.swedishfrenchpress.felt.Core.Bitcoin.SendPreparation
import com.swedishfrenchpress.felt.Core.Bitcoin.SendProblem
import com.swedishfrenchpress.felt.Core.Bitcoin.WalletClosedException
import com.swedishfrenchpress.felt.Core.Bitcoin.WalletEngine
import com.swedishfrenchpress.felt.Core.Bitcoin.WalletOpenResult
import com.swedishfrenchpress.felt.Core.Bitcoin.WalletSnapshot
import com.swedishfrenchpress.felt.Core.Bitcoin.WalletSyncResult
import com.swedishfrenchpress.felt.Core.Bip39WordList
import com.swedishfrenchpress.felt.Models.Chain.ChainBlock

/**
 * A wallet engine with no chain behind it, for unit tests and UI journeys.
 * It keeps the same promises as the real one (a prepared transaction is sent
 * at most once, a sync reports what it confirmed) and lets a test decide
 * what the chain does next.
 */
class FakeWalletEngine(
    var balanceSats: Long = 0L,
    transactions: List<ChainTransaction> = emptyList(),
) : WalletEngine {
    val transactions = transactions.toMutableList()

    /** False makes every call that needs the server fail, as offline does. */
    var serverReachable = true

    /** How many requests in a row go unanswered before the server answers again. */
    var unansweredRequests = 0

    /** Servers that do not answer, while the others do. */
    val deadServers = mutableSetOf<String>()

    /** The server each question went to, answered or not, in order. */
    val serversAsked = mutableListOf<String?>()

    /** Null means the server has no fee estimates to give. */
    var feeRates: FeeRates? = FeeRates(
        mapOf(FeeSpeed.Fast to 5_000L, FeeSpeed.Normal to 2_000L, FeeSpeed.Slow to 250L),
    )

    /** Per-server overrides for [feeRates]; servers not listed fall back to [feeRates]. */
    val feeRatesByServer = mutableMapOf<String, FeeRates?>()

    /** What the next broadcast comes back with; a sent payment when null. */
    var nextSendOutcome: ((PreparedSend) -> SendOutcome)? = null

    /**
     * What a full scan finds on the chain: run once, when the next scan
     * starts. Deleting a stored wallet does not delete the chain, so a
     * restore's history is set here and not before the wallet is installed.
     */
    var chainAtNextScan: (FakeWalletEngine.() -> Unit)? = null

    /** Makes the next [open] report a stored wallet it had to replace. */
    var replaceStoredWalletOnOpen = false

    /** How many of the next [open] calls fail, as a store that cannot be read would. */
    var openFailures = 0

    /**
     * Runs inside the next [sync], once the server has answered and before
     * the caller hears of it: a sync whose answer is ready but late.
     */
    var beforeSyncReturns: (suspend () -> Unit)? = null
    var beforeFullScanReturns: (suspend () -> Unit)? = null

    /** How many calls are waiting for the server now. See [holdServerAnswers]. */
    var waitingForServer = 0
        private set

    /** How many times the server has been asked anything, answered or not. */
    var serverQuestions = 0
        private set

    var isOpen = false
        private set
    var network = BitcoinNetwork.Bitcoin
        private set
    var serverUrl: String? = null
        private set
    var mnemonic: String? = null
        private set
    var openCount = 0
        private set
    var fullScanCount = 0
        private set
    var syncCount = 0
        private set
    var addressSyncs = mutableListOf<Int>()
        private set
    var broadcastCount = 0
        private set
    var storedWalletsDeleted = 0
        private set

    /** The networks with a store on disk, as the real engine keeps one file per network. */
    val storedNetworks = mutableSetOf<BitcoinNetwork>()

    /** The seeds [generateMnemonic] hands out, in turn; [TEST_MNEMONIC] once they run out. */
    val mnemonicsToGenerate = ArrayDeque<String>()

    /** How many seeds have been generated. */
    var generatedCount = 0
        private set

    /** Every transaction handed to [broadcastRaw], sent or not, in order. */
    val rawBroadcasts = mutableListOf<ByteArray>()

    /** What the next [broadcastRaw] comes back with, whatever the transaction; taken by the server when null. */
    var nextRawBroadcastOutcome: RawBroadcastOutcome? = null

    /** Runs when [broadcastRaw] is called, before anything is sent. */
    var beforeRawBroadcast: ((ByteArray) -> Unit)? = null

    /** Which transaction spent a coin, by `txid:vout`. */
    private val spenders = mutableMapOf<String, String>()
    private val virtualSizes = mutableMapOf<String, Long>()

    /** Counts every close, as the real engine does. */
    private var generation = 0
    private var heldAnswers: CompletableDeferred<Unit>? = null

    private var revealedAddresses = 1
    private val usedAddresses = mutableSetOf<Int>()
    private val prepared = mutableMapOf<Long, PreparedSend>()
    private var lastPreparedId = 0L
    private val pendingReceipts = mutableListOf<ConfirmedReceipt>()
    private var nextTxNumber = 0

    override suspend fun generateMnemonic(): String {
        generatedCount += 1
        return mnemonicsToGenerate.removeFirstOrNull() ?: TEST_MNEMONIC
    }

    override suspend fun isValidMnemonic(mnemonic: String): Boolean {
        val words = mnemonic.trim().split(' ')
        return words.size == 12 && words.all { it in Bip39WordList.words } && mnemonic != INVALID_CHECKSUM_MNEMONIC
    }

    override suspend fun open(mnemonic: String, network: BitcoinNetwork, serverUrl: String): WalletOpenResult {
        openCount += 1
        if (openFailures > 0) {
            openFailures -= 1
            isOpen = false
            throw IllegalStateException("The wallet's store could not be opened.")
        }
        isOpen = true
        this.mnemonic = mnemonic
        this.network = network
        this.serverUrl = serverUrl
        val replaced = replaceStoredWalletOnOpen.also { replaceStoredWalletOnOpen = false }
        val created = replaced || network !in storedNetworks
        storedNetworks += network
        return WalletOpenResult(replacedStoredWallet = replaced, createdStore = created)
    }

    override suspend fun close() {
        isOpen = false
        prepared.clear()
        generation += 1
        // Whoever waited for the server with this wallet stops waiting. The
        // server is no quicker for the next one.
        heldAnswers?.let { held ->
            heldAnswers = CompletableDeferred()
            held.complete(Unit)
        }
    }

    /**
     * From now on the server says nothing until [releaseServerAnswers]: every
     * call that needs it waits, as with a server that is slow or silent.
     */
    fun holdServerAnswers() {
        heldAnswers = CompletableDeferred()
    }

    fun releaseServerAnswers() {
        heldAnswers?.also { heldAnswers = null }?.complete(Unit)
    }

    /**
     * Waits for the server as the real engine does: off the wallet, and only
     * for as long as the wallet that asked stays open.
     */
    private suspend fun askServer(server: String? = serverUrl) {
        serverQuestions += 1
        serversAsked += server
        val asked = generation
        heldAnswers?.let { held ->
            waitingForServer += 1
            try {
                held.await()
            } finally {
                waitingForServer -= 1
            }
        }
        if (asked != generation) throw WalletClosedException()
        if (!serverReachable || server in deadServers) throw IOException("Esplora: connection refused")
        if (unansweredRequests > 0) {
            unansweredRequests -= 1
            throw IOException("Esplora: the timeout of the request was reached")
        }
    }

    /** The words whose SHRINCS key was allowed to start a counter: only words made here. */
    val freshSeedsRegistered = mutableListOf<String>()

    override suspend fun registerFreshSeed(mnemonic: String) {
        freshSeedsRegistered += mnemonic
    }

    override suspend fun deleteStoredWallets() {
        check(!isOpen) { "The wallet must be closed first." }
        storedWalletsDeleted += 1
        storedNetworks.clear()
        balanceSats = 0L
        transactions.clear()
        spenders.clear()
        revealedAddresses = 1
        usedAddresses.clear()
    }

    override suspend fun setServer(serverUrl: String) {
        this.serverUrl = serverUrl
    }

    override suspend fun canReachServer(serverUrl: String): Boolean = try {
        askServer(serverUrl)
        true
    } catch (error: Exception) {
        false
    }

    override suspend fun snapshot(): WalletSnapshot {
        check(isOpen) { "The wallet is not open." }
        val unused = (0 until revealedAddresses).firstOrNull { it !in usedAddresses }
            ?: revealedAddresses.also { revealedAddresses += 1 }
        return WalletSnapshot(
            balanceSats = balanceSats,
            transactions = transactions.toList(),
            receiveAddress = ReceiveAddress(unused, address(unused)),
            canRevealReceiveAddress = unusedCount() < UNUSED_ADDRESS_LIMIT,
            unusedReceiveAddresses = (0 until revealedAddresses)
                .filter { it !in usedAddresses }
                .map { ReceiveAddress(it, address(it)) },
        )
    }

    override suspend fun fullScan(): WalletSyncResult {
        askServer()
        fullScanCount += 1
        beforeFullScanReturns?.also { beforeFullScanReturns = null }?.invoke()
        chainAtNextScan?.also { chainAtNextScan = null }?.invoke(this)
        // What a scan finds is not news: nothing in it is announced.
        pendingReceipts.clear()
        return WalletSyncResult(snapshot(), emptyList())
    }

    override suspend fun sync(): WalletSyncResult {
        askServer()
        syncCount += 1
        beforeSyncReturns?.also { beforeSyncReturns = null }?.invoke()
        return WalletSyncResult(snapshot(), pendingReceipts.toList().also { pendingReceipts.clear() })
    }

    override suspend fun syncReceiveAddress(index: Int): WalletSyncResult {
        askServer()
        addressSyncs += index
        return WalletSyncResult(snapshot(), pendingReceipts.toList().also { pendingReceipts.clear() })
    }

    override suspend fun revealNextReceiveAddress(): ReceiveAddress? {
        if (unusedCount() >= UNUSED_ADDRESS_LIMIT) return null
        val index = revealedAddresses
        revealedAddresses += 1
        return ReceiveAddress(index, address(index))
    }

    override suspend fun reserveReceiveAddress(): ReceiveAddress {
        check(isOpen) { "The wallet is not open." }
        val index = if (unusedCount() < UNUSED_ADDRESS_LIMIT) {
            revealedAddresses.also { revealedAddresses += 1 }
        } else {
            (0 until revealedAddresses).first { it !in usedAddresses }
        }
        usedAddresses += index
        return ReceiveAddress(index, address(index))
    }

    override suspend fun markReceiveAddressUsed(address: String) {
        check(isOpen) { "The wallet is not open." }
        val index = (0 until revealedAddresses).firstOrNull { address(it) == address } ?: return
        usedAddresses += index
    }

    /** What the server says its newest blocks are, newest first. */
    var recentBlocks: List<ChainBlock> = emptyList()

    /** Runs inside the next [recentBlocks] before it answers: newest blocks that are slow to come. */
    var beforeRecentBlocksReturn: (suspend () -> Unit)? = null

    /**
     * Not counted as a question in [serversAsked]: the wallet asks for blocks
     * after every sync, and the tests count the syncs.
     */
    override suspend fun recentBlocks(): List<ChainBlock> {
        if (!serverReachable) throw IOException("The server did not answer.")
        beforeRecentBlocksReturn?.also { beforeRecentBlocksReturn = null }?.invoke()
        return recentBlocks
    }

    /** What the server reports for `/mempool`; null means unavailable so fee-rate fallback runs. */
    var mempoolHistogram: MempoolHistogram? = null

    override suspend fun mempoolHistogram(): MempoolHistogram {
        if (!serverReachable) throw IOException("The server did not answer.")
        return mempoolHistogram ?: throw IOException("The mempool could not be read.")
    }

    override suspend fun feeRates(serverUrl: String?): FeeRates? {
        val target = serverUrl ?: this.serverUrl
        askServer(target)
        return if (target != null && target in feeRatesByServer) feeRatesByServer[target] else feeRates
    }

    override suspend fun prepareSend(draft: SendDraft, rates: FeeRates): Map<FeeSpeed, SendPreparation> {
        prepared.clear()
        return FeeSpeed.entries.associateWith { speed ->
            val fee = rates.satPerKwu(speed) * TRANSACTION_VBYTES / 250
            when (val amount = draft.amount) {
                is SendAmount.Exact -> when {
                    amount.sats < DUST_LIMIT_SATS -> SendPreparation.Failed(SendProblem.Dust)
                    amount.sats + fee > balanceSats -> SendPreparation.Failed(SendProblem.InsufficientFunds)
                    else -> ready(draft.address, amount.sats, fee)
                }
                SendAmount.Max -> if (balanceSats - fee < DUST_LIMIT_SATS) {
                    SendPreparation.Failed(SendProblem.InsufficientFunds)
                } else {
                    ready(draft.address, balanceSats - fee, fee)
                }
            }
        }
    }

    override suspend fun send(prepared: PreparedSend, fallbackServerUrl: String?): SendOutcome {
        // Taken out first, as the real engine does: never broadcast twice.
        this.prepared.remove(prepared.id)
            ?: return SendOutcome.Failed(com.swedishfrenchpress.felt.Core.Bitcoin.SendFailure.Expired)
        this.prepared.clear()
        broadcastCount += 1
        val outcome = nextSendOutcome?.invoke(prepared).also { nextSendOutcome = null }
            ?: SendOutcome.Sent(txid())
        val held = when (outcome) {
            is SendOutcome.Sent -> outcome.txid
            is SendOutcome.Unconfirmed -> outcome.txid
            is SendOutcome.Failed -> null
        }
        if (held != null) {
            val change = balanceSats - prepared.totalSats
            transactions += ChainTransaction(
                txid = held,
                sentSats = balanceSats,
                receivedSats = change,
                feeSats = prepared.feeSats,
                isConfirmed = false,
                confirmationTimeSeconds = null,
                lastSeenSeconds = NOW_SECONDS,
                outputs = listOfNotNull(
                    ChainOutput(prepared.amountSats, prepared.address, OutputOwner.Other),
                    ChainOutput(change, CHANGE_ADDRESS, OutputOwner.Change).takeIf { change > 0 },
                ),
            )
            balanceSats = change
        }
        return outcome
    }

    // region Vault

    override suspend fun coinPaying(script: ByteArray): ScriptCoin? {
        check(isOpen) { "The wallet is not open." }
        val address = FakeAddresses.segwit(network, script) ?: return null
        for (transaction in transactions) {
            val vout = transaction.outputs.indexOfFirst { it.address == address }
            if (vout < 0) continue
            val spender = spenders["${transaction.txid}:$vout"]?.let { id -> transactions.firstOrNull { it.txid == id } }
            return ScriptCoin(
                txid = transaction.txid,
                vout = vout,
                amountSats = transaction.outputs[vout].valueSats,
                isConfirmed = transaction.isConfirmed,
                spentBy = spender?.txid,
                isSpendConfirmed = spender?.isConfirmed == true,
            )
        }
        return null
    }

    override suspend fun p2wshCoins(): Map<String, ScriptCoin> {
        check(isOpen) { "The wallet is not open." }
        val result = LinkedHashMap<String, ScriptCoin>()
        for (transaction in transactions) {
            for ((vout, output) in transaction.outputs.withIndex()) {
                val address = output.address ?: continue
                val scriptHex = FakeAddresses.p2wshScriptHex(network, address) ?: continue
                if (scriptHex in result) continue
                val spender = spenders["${transaction.txid}:$vout"]?.let { id -> transactions.firstOrNull { it.txid == id } }
                result[scriptHex] = ScriptCoin(
                    txid = transaction.txid,
                    vout = vout,
                    amountSats = output.valueSats,
                    isConfirmed = transaction.isConfirmed,
                    spentBy = spender?.txid,
                    isSpendConfirmed = spender?.isConfirmed == true,
                )
            }
        }
        return result
    }

    override suspend fun virtualSize(txid: String): Long? {
        check(isOpen) { "The wallet is not open." }
        if (transactions.none { it.txid == txid }) return null
        return virtualSizes[txid] ?: TRANSACTION_VBYTES
    }

    /**
     * Takes a real transaction, such as a vault's spend: reads what it spends
     * and what it pays from its bytes, as a server and the wallet would. A
     * server that cannot be reached leaves nothing in the wallet.
     */
    override suspend fun broadcastRaw(
        transaction: ByteArray,
        expectedNetwork: BitcoinNetwork?,
        fallbackServerUrl: String?,
    ): RawBroadcastOutcome {
        check(isOpen) { "The wallet is not open." }
        if (expectedNetwork != null && network != expectedNetwork) throw WalletClosedException()
        rawBroadcasts += transaction.copyOf()
        beforeRawBroadcast?.invoke(transaction)
        nextRawBroadcastOutcome?.also { nextRawBroadcastOutcome = null }?.let { return it }
        if (!serverReachable) return RawBroadcastOutcome.Unknown
        if (serverUrl in deadServers && (fallbackServerUrl == null || fallbackServerUrl in deadServers)) {
            return RawBroadcastOutcome.Unknown
        }
        val parsed = RawTransaction.parse(transaction) ?: return RawBroadcastOutcome.Rejected
        // Sending the same transaction again is harmless: the server has it.
        if (transactions.any { it.txid == parsed.txid }) return RawBroadcastOutcome.Sent(parsed.txid)
        // A coin is spent once: a second, different spend of it is refused.
        if (parsed.inputs.any { it in spenders }) return RawBroadcastOutcome.Rejected
        parsed.inputs.forEach { spenders[it] = parsed.txid }
        virtualSizes[parsed.txid] = parsed.virtualSize
        val outputs = parsed.outputs.map { (value, script) ->
            val address = FakeAddresses.segwit(network, script)
            val index = (0 until revealedAddresses).firstOrNull { address(it) == address }
            if (index != null) usedAddresses += index
            ChainOutput(
                valueSats = value,
                address = address,
                owner = if (index != null) OutputOwner.Receive else OutputOwner.Other,
                receiveIndex = index,
            )
        }
        transactions += ChainTransaction(
            txid = parsed.txid,
            sentSats = 0L,
            receivedSats = outputs.filter { it.owner == OutputOwner.Receive }.sumOf { it.valueSats },
            feeSats = null,
            isConfirmed = false,
            confirmationTimeSeconds = null,
            lastSeenSeconds = NOW_SECONDS,
            outputs = outputs,
        )
        return RawBroadcastOutcome.Sent(parsed.txid)
    }

    // endregion

    // region What the chain does next

    /**
     * A payment of [amountSats] reaches receive address [index]. Unconfirmed
     * it shows as a row only; the balance waits for [confirm].
     */
    fun receive(amountSats: Long, index: Int = 0, confirmed: Boolean = false): String {
        val txid = txid()
        usedAddresses += index
        if (index >= revealedAddresses) revealedAddresses = index + 1
        transactions += ChainTransaction(
            txid = txid,
            sentSats = 0L,
            receivedSats = amountSats,
            feeSats = null,
            isConfirmed = false,
            confirmationTimeSeconds = null,
            lastSeenSeconds = NOW_SECONDS,
            outputs = listOf(ChainOutput(amountSats, address(index), OutputOwner.Receive, receiveIndex = index)),
        )
        if (confirmed) confirm(txid)
        return txid
    }

    /** A confirmed payment this wallet made earlier, already in its history. */
    fun spend(amountSats: Long, feeSats: Long, to: String): String {
        val txid = txid()
        val change = balanceSats - amountSats - feeSats
        transactions += ChainTransaction(
            txid = txid,
            sentSats = balanceSats,
            receivedSats = change,
            feeSats = feeSats,
            isConfirmed = true,
            confirmationTimeSeconds = NOW_SECONDS + 1_200,
            lastSeenSeconds = null,
            outputs = listOfNotNull(
                ChainOutput(amountSats, to, OutputOwner.Other),
                ChainOutput(change, CHANGE_ADDRESS, OutputOwner.Change).takeIf { change > 0 },
            ),
        )
        balanceSats = change
        return txid
    }

    /** The transaction gets its first block; the next sync announces a receipt for it. */
    fun confirm(txid: String) {
        val index = transactions.indexOfFirst { it.txid == txid }
        val transaction = transactions[index]
        if (transaction.isConfirmed) return
        transactions[index] = transaction.copy(
            isConfirmed = true,
            confirmationTimeSeconds = NOW_SECONDS + 600,
            lastSeenSeconds = null,
        )
        val net = transaction.receivedSats - transaction.sentSats
        if (net > 0L) {
            balanceSats += net
            pendingReceipts += ConfirmedReceipt(txid, net)
        }
    }

    /**
     * The network lets go of a transaction that never got its block, as a
     * sync shows once the server no longer lists it. A coin it spent is
     * unspent again.
     */
    fun drop(txid: String) {
        transactions.removeAll { it.txid == txid && !it.isConfirmed }
        spenders.entries.removeAll { it.value == txid }
    }

    // endregion

    fun address(index: Int): String = FakeAddresses.receive(network, index)

    private fun ready(address: String, amount: Long, fee: Long): SendPreparation {
        val send = PreparedSend(++lastPreparedId, address, amount, fee)
        prepared[send.id] = send
        return SendPreparation.Ready(send)
    }

    private fun unusedCount(): Int = (0 until revealedAddresses).count { it !in usedAddresses }

    private fun txid(): String = "%064x".format(0xfe17_0000L + nextTxNumber++)

    companion object {
        const val TEST_MNEMONIC =
            "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"

        /** Twelve real words whose checksum does not hold. */
        const val INVALID_CHECKSUM_MNEMONIC =
            "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon"
        const val NOW_SECONDS = 1_780_000_000L
        const val CHANGE_ADDRESS = "bc1q8c6fshw2dlwun7ekn9qwf37cu2rn755upcp6el"
        private const val UNUSED_ADDRESS_LIMIT = 20
        private const val TRANSACTION_VBYTES = 141L
        private const val DUST_LIMIT_SATS = 294L
    }
}

/**
 * A transaction read from its bytes, as far as the fake chain needs it: its
 * ID, the coins it spends and what it pays.
 */
private class RawTransaction(
    val txid: String,
    /** The coins it spends, each as `txid:vout`. */
    val inputs: List<String>,
    /** What it pays: satoshis and the script paid. */
    val outputs: List<Pair<Long, ByteArray>>,
    val virtualSize: Long,
) {
    companion object {
        fun parse(raw: ByteArray): RawTransaction? = runCatching {
            var at = 4
            val hasWitness = raw[4].toInt() == 0 && raw[5].toInt() == 1
            if (hasWitness) at += 2
            val bodyStart = at
            fun number(bytes: Int): Long {
                var value = 0L
                for (index in 0 until bytes) value = value or ((raw[at + index].toLong() and 0xff) shl (8 * index))
                at += bytes
                return value
            }
            fun count(): Int = when (val first = number(1).toInt()) {
                0xfd -> number(2).toInt()
                0xfe -> number(4).toInt()
                0xff -> error("too many")
                else -> first
            }
            val inputs = List(count()) {
                val txid = raw.copyOfRange(at, at + 32).reversedArray().joinToString("") { "%02x".format(it) }
                at += 32
                val vout = number(4)
                // Its unlocking script and its sequence number are passed over.
                val scriptLength = count()
                at += scriptLength + 4
                "$txid:$vout"
            }
            val outputs = List(count()) {
                val value = number(8)
                val length = count()
                val script = raw.copyOfRange(at, at + length)
                at += length
                value to script
            }
            // The ID is the hash of the transaction without its witness.
            val body = raw.copyOfRange(0, 4) + raw.copyOfRange(bodyStart, at) + raw.copyOfRange(raw.size - 4, raw.size)
            val sha = MessageDigest.getInstance("SHA-256")
            val txid = sha.digest(sha.digest(body)).reversedArray().joinToString("") { "%02x".format(it) }
            RawTransaction(txid, inputs, outputs, virtualSize = (body.size * 3L + raw.size + 3) / 4)
        }.getOrNull()
    }
}

/** Well-formed native SegWit addresses for a network, by index. */
object FakeAddresses {
    private const val ALPHABET = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"
    private val generator = intArrayOf(0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3)

    private fun prefix(network: BitcoinNetwork): String = when (network) {
        BitcoinNetwork.Bitcoin -> "bc"
        BitcoinNetwork.Signet, BitcoinNetwork.Shrincsnet -> "tb"
        BitcoinNetwork.Regtest -> "bcrt"
    }

    fun receive(network: BitcoinNetwork, index: Int): String {
        // A 20-byte program that only says which index it is.
        val program = ByteArray(20) { position -> ((index * 31 + position * 7 + 1) and 0xff).toByte() }
        return encode(prefix(network), program)
    }

    /**
     * The address of a native SegWit script of version 0 (`OP_0` and a
     * program of 20 or 32 bytes): a wallet address, or a vault. Null for any
     * other script.
     */
    fun segwit(network: BitcoinNetwork, script: ByteArray): String? {
        if (script.size !in setOf(22, 34) || script[0].toInt() != 0 || script[1].toInt() != script.size - 2) return null
        return encode(prefix(network), script.copyOfRange(2, script.size))
    }

    /** Decodes a v0 P2WSH address for [network] back to its lowercase hex 34-byte `scriptPubKey`. */
    fun p2wshScriptHex(network: BitcoinNetwork, address: String): String? {
        val lower = address.lowercase()
        val sep = lower.lastIndexOf('1')
        if (sep <= 0 || sep + 7 > lower.length) return null
        val hrp = lower.substring(0, sep)
        if (hrp != prefix(network)) return null
        val values = IntArray(lower.length - sep - 1) { index ->
            val pos = ALPHABET.indexOf(lower[sep + 1 + index])
            if (pos < 0) return null
            pos
        }
        val hrpExpanded = hrp.map { it.code shr 5 } + listOf(0) + hrp.map { it.code and 31 }
        if (polymod(hrpExpanded + values.toList()) != 1) return null
        if (values[0] != 0) return null
        val program = convertBits5To8(values.slice(1 until values.size - 6)) ?: return null
        if (program.size != 32) return null
        return "0020" + program.joinToString("") { "%02x".format(it) }
    }

    private fun convertBits5To8(data: List<Int>): ByteArray? {
        var accumulator = 0
        var bits = 0
        val out = ArrayList<Byte>()
        for (value in data) {
            accumulator = (accumulator shl 5) or value
            bits += 5
            while (bits >= 8) {
                bits -= 8
                out.add(((accumulator shr bits) and 0xff).toByte())
            }
        }
        if (bits >= 5 || ((accumulator shl (8 - bits)) and 0xff) != 0) return null
        return out.toByteArray()
    }

    private fun encode(hrp: String, program: ByteArray): String {
        val data = listOf(0) + convertBits(program)
        val checksum = checksum(hrp, data)
        return hrp + "1" + (data + checksum).joinToString("") { ALPHABET[it].toString() }
    }

    private fun convertBits(bytes: ByteArray): List<Int> {
        var accumulator = 0
        var bits = 0
        val result = mutableListOf<Int>()
        for (byte in bytes) {
            accumulator = (accumulator shl 8) or (byte.toInt() and 0xff)
            bits += 8
            while (bits >= 5) {
                bits -= 5
                result += (accumulator shr bits) and 31
            }
        }
        if (bits > 0) result += (accumulator shl (5 - bits)) and 31
        return result
    }

    private fun checksum(hrp: String, data: List<Int>): List<Int> {
        val values = hrp.map { it.code shr 5 } + listOf(0) + hrp.map { it.code and 31 } + data + List(6) { 0 }
        val polymod = polymod(values) xor 1
        return (0 until 6).map { (polymod shr (5 * (5 - it))) and 31 }
    }

    private fun polymod(values: List<Int>): Int {
        var checksum = 1
        for (value in values) {
            val top = checksum shr 25
            checksum = ((checksum and 0x1ffffff) shl 5) xor value
            for (index in 0 until 5) {
                if (((top shr index) and 1) == 1) checksum = checksum xor generator[index]
            }
        }
        return checksum
    }
}
