package com.swedishfrenchpress.felt.Core.Bitcoin

import com.swedishfrenchpress.felt.Models.Chain.ChainBlock
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.UnknownServiceException
import java.net.URL
import androidx.annotation.VisibleForTesting
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.bitcoindevkit.Address
import org.bitcoindevkit.AddressParseException
import org.bitcoindevkit.Amount
import org.bitcoindevkit.CanonicalTx
import org.bitcoindevkit.ChainPosition
import org.bitcoindevkit.CreateTxException
import org.bitcoindevkit.Descriptor
import org.bitcoindevkit.DescriptorSecretKey
import org.bitcoindevkit.EsploraClient
import org.bitcoindevkit.EsploraException
import org.bitcoindevkit.EvictedTx
import org.bitcoindevkit.FeeRate
import org.bitcoindevkit.FullScanRequest
import org.bitcoindevkit.FullScanScriptInspector
import org.bitcoindevkit.KeychainKind
import org.bitcoindevkit.Mnemonic
import org.bitcoindevkit.Network
import org.bitcoindevkit.NetworkKind
import org.bitcoindevkit.Persister
import org.bitcoindevkit.Psbt
import org.bitcoindevkit.Script
import org.bitcoindevkit.SyncRequest
import org.bitcoindevkit.SyncScriptInspector
import org.bitcoindevkit.Transaction
import org.bitcoindevkit.TxBuilder
import org.bitcoindevkit.Txid
import org.bitcoindevkit.UnconfirmedTx
import org.bitcoindevkit.Update
import org.bitcoindevkit.Wallet
import org.bitcoindevkit.WalletEvent
import org.bitcoindevkit.WordCount
import com.swedishfrenchpress.felt.Core.AppLogger
import com.swedishfrenchpress.felt.Core.BitcoinAddressValidator

/**
 * [WalletEngine] on the Bitcoin Dev Kit. It owns the BDK `Wallet`, its SQLite
 * `Persister` and the `EsploraClient`.
 *
 * Every call on the wallet and its store runs on one thread of the engine's
 * own, so no two ever overlap and none reaches the main thread. Nothing on
 * that thread waits for the server: a question is put together from the
 * wallet there, the server is asked on another thread, and the answer is
 * applied back on the wallet's. So the wallet is never held while the server
 * is waited on (PRODUCT.md, Sync): closing it, deleting it or showing an
 * address answers at once, even when the server takes its full timeout.
 *
 * Conversations with the server still take turns, in the order they were
 * asked for, so a payment is reviewed and sent in that order and no two
 * rounds overlap.
 *
 * The wallet may be closed, deleted or replaced while the server is waited
 * on. The answer then belongs to no wallet: it is dropped, never applied to
 * whatever is open now, and nothing is written to disk.
 */
class BdkWalletEngine(
    /** Private app storage for the wallet files; left out of cloud backups. */
    private val directory: File,
    private val nowSeconds: () -> Long = { System.currentTimeMillis() / 1000 },
    /**
     * Where the SHRINCS counters live, for the wallet on SHRINCSnet. In the
     * app, the no-backup files: Android's backup and device transfer never
     * copy them, since a copied counter could sign twice with a one-time key.
     */
    private val shrincsStateDirectory: File = File(directory.parentFile ?: directory, ShrincsKeys.STATE_DIRECTORY_NAME),
    /** Hands a signed SHRINCSnet transaction to the network. */
    private val shrincsnetBroadcaster: () -> ShrincsnetBroadcaster = { ShrincsnetBroadcaster.shared },
) : WalletEngine {
    /** The wallet's own thread. */
    private val lane = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "felt-wallet").apply { isDaemon = true }
    }.asCoroutineDispatcher()

    /**
     * Where the calls to the server block, off the wallet's thread. A call a
     * closed wallet left behind runs out here by itself and holds up nobody.
     */
    private val serverThreads = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "felt-server").apply { isDaemon = true }
    }

    private class Session(
        val network: BitcoinNetwork,
        val bdkNetwork: Network,
        val wallet: Wallet,
        val persister: Persister,
        var client: EsploraClient,
        /** The server the client asks, for the one call BDK's client does not make. */
        var serverUrl: String,
    )

    /** One round's deadline: its base wait, the addresses asked about so far, and where it is noted if given up on. */
    private class RoundDeadline(val baseMs: Long, val asked: ScriptCount, val leftRunning: (Boolean) -> Unit)

    /**
     * Counts the addresses a round has asked the server about so far. BDK
     * calls it from its own threads as each address's turn comes.
     */
    private class ScriptCount : FullScanScriptInspector, SyncScriptInspector {
        private val asked = AtomicInteger()
        val count: Int get() = asked.get()

        override fun inspect(keychain: KeychainKind, index: UInt, script: Script) {
            asked.incrementAndGet()
        }

        override fun inspect(script: Script, total: ULong) {
            asked.incrementAndGet()
        }
    }

    /**
     * The servers a round is still running against after its deadline gave
     * up on it (iOS `RoundsLeftRunning`). A blocking call cannot be stopped,
     * so it runs on until BDK's client ends it. The wallet retries every few
     * seconds while a server does not answer: without this, a slow
     * connection would pile such calls up, each still pulling from the same
     * server. While one runs, that server is not asked again.
     */
    private class RoundsLeftRunning {
        private val counts = HashMap<String, Int>()

        @Synchronized
        fun contains(server: String): Boolean = (counts[server] ?: 0) > 0

        @Synchronized
        fun note(server: String, running: Boolean) {
            counts[server] = ((counts[server] ?: 0) + if (running) 1 else -1).coerceAtLeast(0)
        }
    }

    private val leftRunning = RoundsLeftRunning()

    /** A payment this wallet sent, and when. See [keepRecentlySent]. */
    private class SentPayment(val transaction: Transaction, val txid: String, val sentAtSeconds: Long)

    /**
     * On SHRINCSnet, the SHRINCS core in BDK's place (iOS `ShrincsBackend`),
     * with the server it asks. Never open at the same time as [session].
     */
    private class ShrincsSession(val backend: ShrincsBackend, var serverUrl: String)

    // Only ever touched on the lane.
    private var session: Session? = null
    private var shrincs: ShrincsSession? = null
    private val preparedPsbts = mutableMapOf<Long, Psbt>()
    private var lastPreparedId = 0L
    private val recentlySent = mutableListOf<SentPayment>()

    /**
     * Counts every close, so each open wallet has a number of its own. A turn
     * with the server remembers the number it was taken under; when the
     * numbers differ on the way back, the wallet that asked is gone.
     */
    private var generation = 0L

    /** Whether a conversation with the server is under way, and who waits behind it. */
    private var turnTaken = false
    private val waitingForTurn = ArrayDeque<CompletableDeferred<Unit>>()

    /** The answers the open wallet is still owed. A close stops waiting for them. */
    private val owedAnswers = mutableSetOf<CompletableDeferred<Result<Any?>>>()

    private suspend fun <T> onLane(block: () -> T): T = withContext(lane) { block() }

    // region Turns with the server

    /**
     * Runs [block] on the wallet's thread once no other conversation with the
     * server is under way. [block] is handed the turn it runs under, to check
     * with [requireStillOpen] after it has waited for the server.
     */
    private suspend fun <T> inTurn(block: suspend (turn: Long) -> T): T = withContext(lane) {
        val turn = takeTurn()
        try {
            block(turn)
        } finally {
            endTurn(turn)
        }
    }

    /**
     * Waits until no other conversation with the server is under way, so
     * they run as they always have: one at a time, in the order asked for.
     * Throws when the wallet was closed during the wait.
     */
    private suspend fun takeTurn(): Long {
        val asked = generation
        if (turnTaken) {
            val gate = CompletableDeferred<Unit>()
            waitingForTurn.addLast(gate)
            try {
                gate.await()
            } catch (cancellation: CancellationException) {
                // Whoever asked has gone away. If the turn had just been
                // handed over, it goes on to the next in line.
                if (!waitingForTurn.remove(gate)) endTurn(asked)
                throw cancellation
            }
        } else {
            turnTaken = true
        }
        requireStillOpen(asked)
        return asked
    }

    private fun endTurn(turn: Long) {
        // A turn taken before a close ended with that close.
        if (turn != generation) return
        val next = waitingForTurn.removeFirstOrNull()
        if (next == null) turnTaken = false else next.complete(Unit)
    }

    /** Throws when the wallet [turn] was taken for has been closed since. */
    private fun requireStillOpen(turn: Long) {
        if (turn != generation) throw WalletClosedException()
    }

    /**
     * Runs a blocking call to the server off the wallet's thread, which is
     * free meanwhile. If the wallet is closed before the server answers, the
     * wait ends there with [WalletClosedException]; the call is left to
     * finish by itself and what it brings back is dropped.
     */
    @Suppress("UNCHECKED_CAST")
    private suspend fun <T> askServer(deadline: RoundDeadline? = null, call: () -> T): T {
        val answer = CompletableDeferred<Result<Any?>>()
        owedAnswers += answer
        // Whether the call has ended, and whether its deadline gave up on it
        // first. Both are settled under one lock, so a call is noted as left
        // running before it can be noted as ended, never after.
        val fate = object {
            var ended = false
            var gaveUp = false
        }
        serverThreads.execute {
            val result = runCatching { call() }
            synchronized(fate) {
                fate.ended = true
                if (fate.gaveUp) deadline?.leftRunning?.invoke(false)
            }
            answer.complete(result)
        }
        try {
            if (deadline == null) return answer.await().getOrThrow() as T
            // The allowance grows as the round moves on, so it is looked at
            // again each time the one it had runs out.
            val started = System.nanoTime()
            while (true) {
                val leftMs = allowanceMs(deadline.baseMs, deadline.asked.count) - (System.nanoTime() - started) / 1_000_000
                if (leftMs <= 0) break
                val answered = withTimeoutOrNull(leftMs) { answer.await() }
                if (answered != null) return answered.getOrThrow() as T
            }
            val leftBehind = synchronized(fate) {
                if (!fate.ended) {
                    fate.gaveUp = true
                    deadline.leftRunning(true)
                }
                !fate.ended
            }
            // It ended in the same moment: its answer is taken after all.
            if (!leftBehind) return answer.await().getOrThrow() as T
            // The call cannot be stopped: it runs on, and what it brings back is dropped.
            throw SocketTimeoutException("The server did not answer in time")
        } finally {
            owedAnswers -= answer
        }
    }

    // endregion

    override suspend fun generateMnemonic(): String = onLane {
        Mnemonic(WordCount.WORDS12).toString()
    }

    override suspend fun isValidMnemonic(mnemonic: String): Boolean = onLane {
        runCatching { Mnemonic.fromString(mnemonic) }.isSuccess
    }

    override suspend fun open(
        mnemonic: String,
        network: BitcoinNetwork,
        serverUrl: String,
    ): WalletOpenResult = onLane {
        closeSession()
        if (network == BitcoinNetwork.Shrincsnet) return@onLane openShrincs(mnemonic, serverUrl)
        val bdkNetwork = network.bdk
        val kind = if (network == BitcoinNetwork.Bitcoin) NetworkKind.MAIN else NetworkKind.TEST
        // One BIP39 seed, no passphrase, native SegWit: m/84'/coin'/0'/0/* to
        // receive and m/84'/coin'/0'/1/* for change.
        val secretKey = DescriptorSecretKey(kind, Mnemonic.fromString(mnemonic), null)
        val descriptor = Descriptor.newBip84(secretKey, KeychainKind.EXTERNAL, kind)
        val changeDescriptor = Descriptor.newBip84(secretKey, KeychainKind.INTERNAL, kind)

        directory.mkdirs()
        val file = databaseFile(network)
        var replaced = false
        val stored = if (file.exists()) load(file, descriptor, changeDescriptor, bdkNetwork) else null
        val (wallet, persister) = stored ?: run {
            if (file.exists()) {
                // Another seed's wallet, another network's, or a damaged file.
                // Everything in it can be found on the chain again.
                replaced = true
                deleteDatabase(file)
            }
            create(file, descriptor, changeDescriptor, bdkNetwork)
        }
        session = Session(network, bdkNetwork, wallet, persister, client(serverUrl), normalized(serverUrl))
        WalletOpenResult(replacedStoredWallet = replaced, createdStore = stored == null)
    }

    override suspend fun close() = onLane { closeSession() }

    override suspend fun deleteStoredWallets() = onLane {
        closeSession()
        BitcoinNetwork.entries.forEach {
            deleteDatabase(databaseFile(it))
            ShrincsBackend.cacheFile(databaseFile(it)).delete()
        }
        // Nothing named after the wallet's key stays on the phone.
        ShrincsKeys.forgetCounters(shrincsStateDirectory)
    }

    /**
     * Starts the counter of new words' SHRINCS key. Asks no server, but works
     * in Rust for a moment, so off the wallet's thread. A failure only means
     * the key signs the long stateless way, which is always safe.
     */
    override suspend fun registerFreshSeed(mnemonic: String) {
        try {
            withContext(lane) {
                askServer {
                    shrincsStateDirectory.mkdirs()
                    ShrincsKeys.account(mnemonic, shrincsStateDirectory).register()
                }
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            AppLogger.wallet.error("[shrincs] could not start the SHRINCS counter", error)
        }
    }

    /**
     * SHRINCSnet's wallet: the SHRINCS core's single P2MR address, with the
     * last answer kept beside where BDK's store would be.
     */
    private fun openShrincs(mnemonic: String, serverUrl: String): WalletOpenResult {
        shrincsStateDirectory.mkdirs()
        val account = ShrincsKeys.account(mnemonic, shrincsStateDirectory)
        val described = account.describe()
        directory.mkdirs()
        val backend = ShrincsBackend(
            account = account,
            address = described.address,
            signing = described.signing,
            cacheFile = ShrincsBackend.cacheFile(databaseFile(BitcoinNetwork.Shrincsnet)),
        )
        shrincs = ShrincsSession(backend, normalized(serverUrl))
        return WalletOpenResult(replacedStoredWallet = false, createdStore = !backend.hasCache)
    }

    /**
     * One look at the chain for the SHRINCS wallet, as a round with BDK's
     * server goes: asked off the wallet's thread, given up on past [baseMs]
     * so a server that stalls cannot hold the wallet's turn, and not asked
     * again while a round given up on still runs against it.
     */
    private suspend fun shrincsRound(baseMs: Long, announceReceipts: Boolean): WalletSyncResult = inTurn { turn ->
        val current = shrincs ?: throw WalletClosedException()
        val server = current.serverUrl
        if (leftRunning.contains(server)) throw SocketTimeoutException("A round with this server is still running")
        val account = current.backend.account
        val deadline = RoundDeadline(baseMs, ScriptCount()) { running -> leftRunning.note(server, running) }
        val answer = askServer(deadline) { account.sync(server) }
        requireStillOpen(turn)
        if (shrincs !== current) throw WalletClosedException()
        val receipts = current.backend.apply(answer, nowSeconds() * 1000)
        WalletSyncResult(current.backend.snapshot(), if (announceReceipts) receipts else emptyList())
    }

    override suspend fun setServer(serverUrl: String) {
        try {
            // In turn, so the server is never changed under a conversation.
            inTurn {
                shrincs?.let { current ->
                    current.serverUrl = normalized(serverUrl)
                    return@inTurn
                }
                val current = requireSession()
                current.client.destroy()
                current.client = client(serverUrl)
                current.serverUrl = normalized(serverUrl)
            }
        } catch (closed: WalletClosedException) {
            // The wallet went away while this waited: it has no server to change.
        }
    }

    override suspend fun canReachServer(serverUrl: String): Boolean = try {
        inTurn { turn ->
            // SHRINCSnet has one server, its own: a Signet server shares its
            // first block, so felt could not tell a wrong one by its answers.
            if (shrincs != null) return@inTurn false
            val active = session ?: return@inTurn false
            val validated = ServerUrlPolicy.validate(serverUrl, active.network) as? ServerUrlValidation.Allowed
                ?: return@inTurn false
            // Fail closed when the wallet's genesis checkpoint is missing.
            val ours = active.wallet.checkpoints().firstOrNull { it.height == 0u }?.hash
                ?: return@inTurn false
            val theirs = askServer {
                client(validated.normalized, SERVER_CHECK_TIMEOUT_SECONDS).use { candidate ->
                    candidate.getHeight()
                    candidate.getBlockHash(0u)
                }
            }
            requireStillOpen(turn)
            // A server for another network would feed the wallet a chain it
            // cannot connect to its own.
            theirs == ours
        }
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Exception) {
        false
    }

    override suspend fun snapshot(): WalletSnapshot = onLane {
        shrincs?.let { return@onLane it.backend.snapshot() }
        requireSession().snapshot()
    }

    override suspend fun fullScan(): WalletSyncResult =
        if (onLane { shrincs != null }) shrincsRound(scanDeadlineMs, announceReceipts = false) else serverRound(
        announceReceipts = false,
        baseMs = scanDeadlineMs,
        asking = { wallet, asked -> wallet.startFullScan().inspectSpksForAllKeychains(asked).build() },
        fetch = { client, request: FullScanRequest -> client.fullScan(request, STOP_GAP, PARALLEL_REQUESTS) },
    )

    override suspend fun sync(): WalletSyncResult =
        if (onLane { shrincs != null }) shrincsRound(syncDeadlineMs, announceReceipts = true) else serverRound(
        announceReceipts = true,
        baseMs = syncDeadlineMs,
        asking = { wallet, asked -> wallet.startSyncWithRevealedSpks().inspectSpks(asked).build() },
        fetch = { client, request: SyncRequest -> client.sync(request, PARALLEL_REQUESTS) },
    )

    override suspend fun syncReceiveAddress(index: Int): WalletSyncResult =
        if (onLane { shrincs != null }) shrincsRound(addressDeadlineMs, announceReceipts = true) else serverRound(
        announceReceipts = true,
        baseMs = addressDeadlineMs,
        asking = { wallet, asked ->
            wallet.startSyncWithSpkIndices(externalIndices = listOf(index.toUInt())).inspectSpks(asked).build()
        },
        fetch = { client, request: SyncRequest -> client.sync(request, 1uL) },
    )

    /**
     * One round with the server. The question is put together from the
     * wallet here on its thread, the server is asked off it, and the answer
     * is applied back here, unless the wallet that asked has been closed
     * meanwhile.
     */
    private suspend fun <Request> serverRound(
        announceReceipts: Boolean,
        baseMs: Long,
        asking: (Wallet, ScriptCount) -> Request,
        fetch: (EsploraClient, Request) -> Update,
    ): WalletSyncResult = inTurn { turn ->
        val current = requireSession()
        val client = current.client
        val server = current.serverUrl
        // A round given up on is still running against this server, so it is
        // still not answering in time. Asking again would only add another
        // call that cannot be stopped.
        if (leftRunning.contains(server)) throw SocketTimeoutException("A round with this server is still running")
        val asked = ScriptCount()
        val request = asking(current.wallet, asked)
        val deadline = RoundDeadline(baseMs, asked) { running -> leftRunning.note(server, running) }
        val update = askServer(deadline) { fetch(client, request) }
        requireStillOpen(turn)
        current.apply(update, announceReceipts)
    }

    override suspend fun revealNextReceiveAddress(): ReceiveAddress? = onLane {
        // SHRINCSnet's wallet has one address, as SHRINCSnet's own wallet does.
        if (shrincs != null) return@onLane null
        val current = requireSession()
        if (!current.canRevealReceiveAddress()) return@onLane null
        val revealed = current.wallet.revealNextAddress(KeychainKind.EXTERNAL)
        current.wallet.persist(current.persister)
        ReceiveAddress(revealed.index.toInt(), revealed.address.toString())
    }

    override suspend fun reserveReceiveAddress(): ReceiveAddress = onLane {
        shrincs?.let { return@onLane it.backend.snapshot().receiveAddress }
        val current = requireSession()
        val reserved = if (current.canRevealReceiveAddress()) {
            current.wallet.revealNextAddress(KeychainKind.EXTERNAL)
        } else {
            current.wallet.nextUnusedAddress(KeychainKind.EXTERNAL)
        }
        current.wallet.markUsed(KeychainKind.EXTERNAL, reserved.index)
        current.wallet.persist(current.persister)
        ReceiveAddress(reserved.index.toInt(), reserved.address.toString())
    }

    override suspend fun markReceiveAddressUsed(address: String) = onLane {
        if (shrincs != null) return@onLane
        val current = requireSession()
        val script = runCatching { Address(address, current.bdkNetwork).scriptPubkey() }.getOrNull()
            ?: return@onLane
        val derivation = current.wallet.derivationOfSpk(script) ?: return@onLane
        if (derivation.keychain == KeychainKind.EXTERNAL) {
            current.wallet.markUsed(KeychainKind.EXTERNAL, derivation.index)
        }
    }

    override suspend fun recentBlocks(): List<ChainBlock> = withContext(lane) {
        val turn = generation
        val serverUrl = currentServerUrl()
        val network = currentNetwork()
        val blocks = askServer {
            try {
                ChainBlock.decodeEsploraBlocks(fetchText("$serverUrl/blocks"))
            } catch (refused: UnknownServiceException) {
                if (!ServerUrlPolicy.allowsPlainHttp(serverUrl, network)) throw refused
                // Plain http to a server someone set themselves, which Android
                // refuses outside the debug build's own hosts. BDK's client
                // may: ask it, one block at a time.
                client(serverUrl).use(::blocksThroughClient)
            }
        }
        requireStillOpen(turn)
        blocks
    }

    override suspend fun mempoolHistogram(): MempoolHistogram = inTurn { turn ->
        val serverUrl = currentServerUrl()
        val histogram = askServer {
            MempoolHistogram.decodeEsplora(fetchText("$serverUrl/mempool"))
        }
        requireStillOpen(turn)
        histogram
    }

    override suspend fun feeRates(serverUrl: String?): FeeRates? = withContext(lane) {
        val turn = generation
        val targetUrl = serverUrl?.let(::normalized) ?: currentServerUrl()
        val client = if (serverUrl == null) session?.client else null
        val network = currentNetwork()
        val estimates = try {
            askServer { fetchFeeEstimates(targetUrl, network, client) }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (closed: WalletClosedException) {
            throw closed
        } catch (error: Exception) {
            // Regtest falls back to fixed rates when its server has none.
            if (network != BitcoinNetwork.Regtest) throw error
            emptyMap()
        }
        requireStillOpen(turn)
        FeeEstimates.select(estimates, network)
    }

    override suspend fun prepareSend(
        draft: SendDraft,
        rates: FeeRates,
    ): Map<FeeSpeed, SendPreparation> = inTurn { turn ->
        // In turn with the server calls: a payment on its way to the server
        // is not in the wallet yet, and a new one must not be built from the
        // same coins meanwhile.
        shrincs?.let { return@inTurn prepareShrincs(it, draft, rates, turn) }
        val current = requireSession()
        discardPrepared()
        val script = try {
            Address(draft.address, current.bdkNetwork).scriptPubkey()
        } catch (error: AddressParseException) {
            val problem = if (error is AddressParseException.NetworkValidation) {
                SendProblem.WrongNetwork
            } else {
                SendProblem.InvalidAddress
            }
            return@inTurn FeeSpeed.entries.associateWith { SendPreparation.Failed(problem) }
        }
        // The balance leaves out a payment still on its way in, so a
        // transaction must not spend one either. Our own unconfirmed change
        // sits on the change keychain and stays spendable.
        val incomingUnconfirmed = current.wallet.listUnspent()
            .filter { it.keychain == KeychainKind.EXTERNAL && it.chainPosition is ChainPosition.Unconfirmed }
            .map { it.outpoint }
        FeeSpeed.entries.associateWith { speed ->
            val feeRate = FeeRate.fromSatPerKwu(rates.satPerKwu(speed).toULong())
            // BDK takes the next unused change address for every transaction
            // it builds and sets it aside as used. A review builds one
            // transaction per fee speed and sends at most one, so the address
            // is handed back after each build: every candidate shares it, and
            // a review that is closed leaves no unused change address behind.
            // Left alone, a few closed reviews would open a gap that a later
            // restore, which stops after 20 unused addresses in a row, could
            // fail to scan past.
            val changeIndex = current.wallet.listUnusedAddresses(KeychainKind.INTERNAL).firstOrNull()?.index
                ?: current.wallet.nextDerivationIndex(KeychainKind.INTERNAL)
            try {
                val builder = when (val amount = draft.amount) {
                    is SendAmount.Exact ->
                        TxBuilder().addRecipient(script, Amount.fromSat(amount.sats.toULong()))
                    SendAmount.Max -> TxBuilder().drainWallet().drainTo(script)
                }
                val psbt = builder.unspendable(incomingUnconfirmed).feeRate(feeRate).finish(current.wallet)
                val fee = psbt.fee().toLong()
                val amountSats = when (val amount = draft.amount) {
                    is SendAmount.Exact -> amount.sats
                    // A drain has one output: everything spendable less the fee.
                    SendAmount.Max -> psbt.extractTxUncheckedFeeRate().output().sumOf { it.value.toSat().toLong() }
                }
                val id = ++lastPreparedId
                preparedPsbts[id] = psbt
                SendPreparation.Ready(PreparedSend(id, draft.address, amountSats, fee))
            } catch (error: CreateTxException) {
                SendPreparation.Failed(sendProblem(error, draft.amount))
            } catch (error: Exception) {
                AppLogger.wallet.error("Building a transaction failed", error)
                SendPreparation.Failed(SendProblem.Other)
            } finally {
                current.wallet.unmarkUsed(KeychainKind.INTERNAL, changeIndex)
            }
        }
    }

    /**
     * Once a payment is signed it is seen through to its end whatever becomes
     * of the caller: a signed transaction that may have reached the server
     * must end up in the wallet. Only closing the wallet ends the wait.
     */
    override suspend fun send(
        prepared: PreparedSend,
        fallbackServerUrl: String?,
    ): SendOutcome = withContext(NonCancellable) {
        inTurn { turn ->
            shrincs?.let { return@inTurn sendShrincs(it, prepared, turn) }
            val current = requireSession()
            // Taken out before anything else, so a second call for the same
            // review can never sign or broadcast again.
            val psbt = preparedPsbts.remove(prepared.id) ?: return@inTurn SendOutcome.Failed(SendFailure.Expired)
            discardPrepared()
            val transaction = try {
                if (!current.wallet.sign(psbt)) return@inTurn SendOutcome.Failed(SendFailure.Signing)
                psbt.extractTx()
            } catch (error: Exception) {
                AppLogger.wallet.error("Signing a transaction failed", error)
                return@inTurn SendOutcome.Failed(SendFailure.Signing)
            }
            val txid = transaction.computeTxid()
            val client = current.client
            var answer = askServer { broadcast(transaction, txid, client) }
            // The wallet was deleted or replaced while its payment was on the
            // way. There is no wallet left to keep the payment in.
            requireStillOpen(turn)
            if (answer == BroadcastAnswer.Unknown && fallbackServerUrl != null) {
                val fallbackAnswer = runCatching {
                    askServer { client(fallbackServerUrl).use { fallback -> broadcast(transaction, txid, fallback) } }
                }.getOrNull()
                if (fallbackAnswer == BroadcastAnswer.Accepted) {
                    answer = BroadcastAnswer.Accepted
                }
                requireStillOpen(turn)
            }
            when (answer) {
                BroadcastAnswer.Rejected -> SendOutcome.Failed(SendFailure.Rejected)
                // Nothing came back that says either way. A signed
                // transaction that may have arrived must never look unsent,
                // or its coins could be paid out a second time.
                BroadcastAnswer.Unknown -> {
                    current.admit(transaction)
                    SendOutcome.Unconfirmed(txid.toString())
                }
                BroadcastAnswer.Accepted -> {
                    current.admit(transaction)
                    SendOutcome.Sent(txid.toString())
                }
            }
        }
    }

    // region SHRINCSnet

    /**
     * SHRINCSnet: one unsigned payment per speed, from one look at the
     * chain. Signing waits for the one sent, so a review spends no counter.
     * Call in turn, on the wallet's thread.
     */
    private suspend fun prepareShrincs(
        current: ShrincsSession,
        draft: SendDraft,
        rates: FeeRates,
        turn: Long,
    ): Map<FeeSpeed, SendPreparation> {
        discardPrepared()
        val speeds = FeeSpeed.entries
        val family = BitcoinAddressValidator.family(draft.address)
            ?: return speeds.associateWith { SendPreparation.Failed(SendProblem.InvalidAddress) }
        if (!family.matches(BitcoinNetwork.Shrincsnet)) {
            return speeds.associateWith { SendPreparation.Failed(SendProblem.WrongNetwork) }
        }
        val canonical = BitcoinAddressValidator.normalized(draft.address)
        val sats = (draft.amount as? SendAmount.Exact)?.sats
        val satPerVb = speeds.map { rates.satPerKwu(it).toDouble() / 250.0 }
        // Coins a payment sent moments ago already spends are left alone,
        // even if the server does not list that payment yet.
        val avoid = current.backend.coinsToAvoid(nowSeconds() * 1000)
        val server = current.serverUrl
        val account = current.backend.account
        val plans = try {
            if (leftRunning.contains(server)) throw SocketTimeoutException("A round with this server is still running")
            val deadline = RoundDeadline(syncDeadlineMs, ScriptCount()) { running -> leftRunning.note(server, running) }
            askServer(deadline) { account.plan(canonical, sats, satPerVb, server, avoid) }
        } catch (closed: WalletClosedException) {
            throw closed
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            AppLogger.wallet.error("[shrincs] a payment could not be planned", error)
            return speeds.associateWith { SendPreparation.Failed(SendProblem.ServerUnreachable) }
        }
        // The wallet was closed or replaced while the server was asked.
        requireStillOpen(turn)
        if (shrincs !== current) throw WalletClosedException()
        return speeds.withIndex().associate { (index, speed) ->
            val plan = plans.getOrNull(index)
            val psbt = plan?.psbt
            val fee = plan?.fee
            val paid = plan?.amount
            speed to when {
                plan != null && psbt != null && plan.txid != null && fee != null && paid != null -> {
                    val send = PreparedSend(id = ++lastPreparedId, address = canonical, amountSats = paid, feeSats = fee)
                    current.backend.prepared[send.id] = ShrincsBackend.Prepared(psbt, send, plan.outputs)
                    SendPreparation.Ready(send)
                }
                plan?.error == "insufficient_funds" -> SendPreparation.Failed(SendProblem.InsufficientFunds)
                plan?.error == "dust" -> SendPreparation.Failed(
                    if (draft.amount == SendAmount.Max) SendProblem.InsufficientFunds else SendProblem.Dust,
                )
                else -> SendPreparation.Failed(SendProblem.Other)
            }
        }
    }

    /**
     * SHRINCSnet: signs the chosen payment through the SHRINCS leaf and
     * hands it to the network, once. Call in turn, on the wallet's thread.
     */
    private suspend fun sendShrincs(current: ShrincsSession, prepared: PreparedSend, turn: Long): SendOutcome {
        // Taken out before anything else, so a second call for the same
        // review can never sign or broadcast again.
        val entry = current.backend.prepared.remove(prepared.id) ?: return SendOutcome.Failed(SendFailure.Expired)
        discardPrepared()
        val account = current.backend.account
        val signed = try {
            askServer { account.sign(entry.psbt) }
        } catch (closed: WalletClosedException) {
            throw closed
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            AppLogger.wallet.error("[shrincs] signing a payment failed", error)
            return SendOutcome.Failed(SendFailure.Signing)
        }
        // The wallet was deleted or replaced while its payment was signed:
        // nothing is handed to the network for a wallet that is gone.
        requireStillOpen(turn)
        if (shrincs !== current) throw WalletClosedException()
        var answer = shrincsnetBroadcaster().send(signed.raw)
        requireStillOpen(turn)
        if (shrincs !== current) throw WalletClosedException()
        if (answer == ShrincsnetBroadcaster.Answer.Unknown) {
            val server = current.serverUrl
            if (askServer { serverHasTransaction(server, signed.txid) }) {
                answer = ShrincsnetBroadcaster.Answer.Accepted(signed.txid)
            }
            requireStillOpen(turn)
            if (shrincs !== current) throw WalletClosedException()
        }
        return when (answer) {
            is ShrincsnetBroadcaster.Answer.Rejected -> {
                AppLogger.wallet.error("[shrincs] SHRINCSnet refused a payment: ${answer.message.take(200)}")
                // The signature was made, so its counter is spent.
                current.backend.noteSigning(signed.signing)
                SendOutcome.Failed(SendFailure.Rejected)
            }
            is ShrincsnetBroadcaster.Answer.Accepted -> {
                current.backend.admit(signed, entry.send, entry.outputs, nowSeconds() * 1000)
                SendOutcome.Sent(signed.txid)
            }
            // It may have arrived: kept as pending, never sent twice.
            ShrincsnetBroadcaster.Answer.Unknown -> {
                current.backend.admit(signed, entry.send, entry.outputs, nowSeconds() * 1000)
                SendOutcome.Unconfirmed(signed.txid)
            }
        }
    }

    /**
     * Whether the server has a transaction, asked a few times over a few
     * seconds: for a payment whose hand-over ended without a clear answer.
     * The transaction itself is asked for, which a server answers only when
     * it has it. Blocks; runs off the wallet's thread.
     */
    private fun serverHasTransaction(server: String, txid: String): Boolean {
        repeat(BROADCAST_CHECKS) { attempt ->
            if (attempt > 0) Thread.sleep(BROADCAST_CHECK_DELAY_MS)
            if (runCatching { fetchResponse("$server/tx/$txid").status == 200 }.getOrDefault(false)) return true
        }
        return false
    }

    // endregion

    // region Vault

    override suspend fun coinPaying(script: ByteArray): ScriptCoin? = onLane {
        // SHRINCSnet has no vault.
        if (shrincs != null) return@onLane null
        val known = requireSession().wallet.transactions()
        val candidates = ArrayList<ScriptCoin>()
        for (entry in known) {
            val outputs = entry.transaction.output()
            var txid: String? = null
            for ((vout, output) in outputs.withIndex()) {
                if (!output.scriptPubkey.toBytes().contentEquals(script)) continue
                val id = txid ?: entry.transaction.computeTxid().toString().also { txid = it }
                candidates.add(
                    ScriptCoin(
                        txid = id,
                        vout = vout,
                        amountSats = output.value.toSat().toLong(),
                        isConfirmed = entry.chainPosition is ChainPosition.Confirmed,
                        spentBy = null,
                        isSpendConfirmed = false,
                    ),
                )
            }
        }
        if (candidates.isEmpty()) return@onLane null

        data class Outpoint(val txid: String, val vout: Int)
        val spentBy = HashMap<Outpoint, Pair<String, Boolean>>()
        for (entry in known) {
            val inputs = entry.transaction.input()
            if (inputs.isEmpty()) continue
            var spenderId: String? = null
            val confirmed = entry.chainPosition is ChainPosition.Confirmed
            for (input in inputs) {
                val outpoint = Outpoint(input.previousOutput.txid.toString(), input.previousOutput.vout.toInt())
                val existing = spentBy[outpoint]
                if (existing != null && (existing.second || !confirmed)) continue
                val id = spenderId ?: entry.transaction.computeTxid().toString().also { spenderId = it }
                spentBy[outpoint] = id to confirmed
            }
        }

        var best: ScriptCoin? = null
        for (candidate in candidates) {
            val spend = spentBy[Outpoint(candidate.txid, candidate.vout)]
            val coin = if (spend != null) {
                candidate.copy(spentBy = spend.first, isSpendConfirmed = spend.second)
            } else {
                candidate
            }
            best = best?.let { preferredCoin(it, coin) } ?: coin
        }
        best
    }

    override suspend fun p2wshCoins(): Map<String, ScriptCoin> = onLane {
        if (shrincs != null) return@onLane emptyMap()
        val known = requireSession().wallet.transactions()
        val candidates = ArrayList<Pair<String, ScriptCoin>>()
        for (entry in known) {
            val outputs = entry.transaction.output()
            var txid: String? = null
            for ((vout, output) in outputs.withIndex()) {
                val bytes = output.scriptPubkey.toBytes()
                if (bytes.size != 34 || bytes[0].toInt() != 0x00 || bytes[1].toInt() != 0x20) continue
                val id = txid ?: entry.transaction.computeTxid().toString().also { txid = it }
                val scriptHex = bytes.joinToString("") { "%02x".format(it) }
                candidates.add(
                    scriptHex to ScriptCoin(
                        txid = id,
                        vout = vout,
                        amountSats = output.value.toSat().toLong(),
                        isConfirmed = entry.chainPosition is ChainPosition.Confirmed,
                        spentBy = null,
                        isSpendConfirmed = false,
                    ),
                )
            }
        }
        if (candidates.isEmpty()) return@onLane emptyMap()

        data class Outpoint(val txid: String, val vout: Int)
        val spentBy = HashMap<Outpoint, Pair<String, Boolean>>()
        for (entry in known) {
            val inputs = entry.transaction.input()
            if (inputs.isEmpty()) continue
            var spenderId: String? = null
            val confirmed = entry.chainPosition is ChainPosition.Confirmed
            for (input in inputs) {
                val outpoint = Outpoint(input.previousOutput.txid.toString(), input.previousOutput.vout.toInt())
                val existing = spentBy[outpoint]
                if (existing != null && (existing.second || !confirmed)) continue
                val id = spenderId ?: entry.transaction.computeTxid().toString().also { spenderId = it }
                spentBy[outpoint] = id to confirmed
            }
        }

        val result = LinkedHashMap<String, ScriptCoin>(candidates.size)
        for ((scriptHex, candidate) in candidates) {
            val spend = spentBy[Outpoint(candidate.txid, candidate.vout)]
            val coin = if (spend != null) {
                candidate.copy(spentBy = spend.first, isSpendConfirmed = spend.second)
            } else {
                candidate
            }
            val existing = result[scriptHex]
            result[scriptHex] = if (existing != null) preferredCoin(existing, coin) else coin
        }
        result
    }

    override suspend fun virtualSize(txid: String): Long? = onLane {
        shrincs?.let { return@onLane it.backend.virtualSize(txid) }
        requireSession().wallet.transactions()
            .firstOrNull { it.transaction.computeTxid().toString() == txid }
            ?.transaction?.vsize()?.toLong()
    }

    /**
     * Seen through to its end whatever becomes of the caller, as [send] is:
     * a transaction the server took ends up in the wallet's records.
     */
    override suspend fun broadcastRaw(
        transaction: ByteArray,
        expectedNetwork: BitcoinNetwork?,
        fallbackServerUrl: String?,
    ): RawBroadcastOutcome = withContext(NonCancellable) {
        inTurn { turn ->
            // SHRINCSnet has no vault, and its server takes no broadcasts.
            if (shrincs != null) return@inTurn RawBroadcastOutcome.Rejected
            val current = requireSession()
            if (expectedNetwork != null && current.network != expectedNetwork) {
                throw WalletClosedException()
            }
            val parsed = try {
                Transaction(transaction)
            } catch (error: Exception) {
                return@inTurn RawBroadcastOutcome.Rejected
            }
            val txid = parsed.computeTxid()
            val client = current.client
            var answer = askServer { broadcast(parsed, txid, client) }
            requireStillOpen(turn)
            if (expectedNetwork != null && current.network != expectedNetwork) {
                throw WalletClosedException()
            }
            if (answer == BroadcastAnswer.Unknown && fallbackServerUrl != null) {
                val fallbackAnswer = runCatching {
                    askServer { client(fallbackServerUrl).use { fallback -> broadcast(parsed, txid, fallback) } }
                }.getOrNull()
                if (fallbackAnswer == BroadcastAnswer.Accepted) {
                    answer = BroadcastAnswer.Accepted
                }
                requireStillOpen(turn)
                if (expectedNetwork != null && current.network != expectedNetwork) {
                    throw WalletClosedException()
                }
            }
            when (answer) {
                BroadcastAnswer.Rejected -> RawBroadcastOutcome.Rejected
                // Not put into the wallet's records: it may never have left
                // this phone, and its maker sends the same bytes again.
                BroadcastAnswer.Unknown -> RawBroadcastOutcome.Unknown
                BroadcastAnswer.Accepted -> {
                    current.admit(parsed)
                    RawBroadcastOutcome.Sent(txid.toString())
                }
            }
        }
    }

    // endregion

    private enum class BroadcastAnswer { Accepted, Rejected, Unknown }

    /**
     * Hands the transaction to the server, once, and says what is known of
     * it afterwards. Blocks; runs off the wallet's thread.
     */
    private fun broadcast(transaction: Transaction, txid: Txid, client: EsploraClient): BroadcastAnswer {
        try {
            client.broadcast(transaction)
            return BroadcastAnswer.Accepted
        } catch (error: Exception) {
            AppLogger.wallet.error("Broadcast did not complete", error)
            val response = error as? EsploraException.HttpResponse
            return when (BroadcastFailure.of(response?.status?.toInt(), response?.errorMessage)) {
                // The server has it from before: that is a payment sent.
                BroadcastFailure.AlreadyKnown -> BroadcastAnswer.Accepted
                BroadcastFailure.Rejected -> BroadcastAnswer.Rejected
                BroadcastFailure.Unknown ->
                    if (serverHas(txid, client)) BroadcastAnswer.Accepted else BroadcastAnswer.Unknown
            }
        }
    }

    /**
     * Asks the server for the transaction, a few times a moment apart. True
     * only when the server shows it. "Not found" this soon after a request
     * that may have reached it proves nothing: several machines can answer
     * for one server, and they do not all learn of a new transaction at the
     * same moment. Blocks; runs off the wallet's thread.
     */
    private fun serverHas(txid: Txid, client: EsploraClient): Boolean {
        repeat(BROADCAST_CHECKS) { attempt ->
            if (attempt > 0) Thread.sleep(BROADCAST_CHECK_DELAY_MS)
            if (runCatching { client.getTx(txid) != null }.getOrDefault(false)) return true
        }
        return false
    }

    /**
     * Adds a payment this wallet sent to its own records. The payment is
     * already out, so a failure to write it to disk must not turn the send
     * into an error: the next sync finds it again.
     */
    private fun Session.admit(transaction: Transaction) {
        val now = nowSeconds()
        recentlySent += SentPayment(transaction, transaction.computeTxid().toString(), now)
        try {
            wallet.applyUnconfirmedTxs(listOf(UnconfirmedTx(transaction, now.toULong())))
            wallet.persist(persister)
        } catch (error: Exception) {
            AppLogger.wallet.error("A sent payment could not be recorded", error)
        }
    }

    /**
     * Puts back a payment sent moments ago that a sync has just dropped.
     *
     * A server can take a few seconds to list a transaction it has only just
     * accepted. A sync in that window finds the payment missing and BDK
     * drops it, which would hand its coins back to the balance and take its
     * row out of History while the payment is in fact on its way. For two
     * minutes after sending, the wallet's own record wins; after that the
     * server's word is final.
     */
    private fun Session.keepRecentlySent(now: Long = nowSeconds()) {
        recentlySent.removeAll { now - it.sentAtSeconds > SENT_GRACE_SECONDS }
        if (recentlySent.isEmpty()) return
        val listed = wallet.transactions().mapTo(HashSet()) { it.transaction.computeTxid().toString() }
        val dropped = recentlySent.filter { it.txid !in listed }
        if (dropped.isEmpty()) return
        // A sighting only counts when it is later than the drop it answers.
        val seen = (now + 1).toULong()
        wallet.applyUnconfirmedTxs(dropped.map { UnconfirmedTx(it.transaction, seen) })
    }

    private fun Session.apply(update: Update, announceReceipts: Boolean): WalletSyncResult {
        val events = wallet.applyUpdateEvents(update)
        keepRecentlySent()
        // Persisted before anyone is told about it.
        wallet.persist(persister)
        val receipts = if (announceReceipts) {
            events.filterIsInstance<WalletEvent.TxConfirmed>()
                // A reorg confirming it again is not a second payment.
                .filter { it.oldBlockTime == null }
                .mapNotNull { event ->
                    val values = wallet.sentAndReceived(event.tx)
                    val net = values.received.toSat().toLong() - values.sent.toSat().toLong()
                    if (net > 0L) ConfirmedReceipt(event.txid.toString(), net) else null
                }
        } else {
            emptyList()
        }
        return WalletSyncResult(snapshot(), receipts)
    }

    private fun Session.snapshot(): WalletSnapshot {
        val next = wallet.nextUnusedAddress(KeychainKind.EXTERNAL)
        // Asking may have revealed an address; that must outlive the process
        // or the same address would be handed out twice.
        wallet.persist(persister)
        val unused = wallet.listUnusedAddresses(KeychainKind.EXTERNAL)
        return WalletSnapshot(
            balanceSats = wallet.balance().trustedSpendable.toSat().toLong(),
            transactions = wallet.transactions().map { chainTransaction(it) },
            receiveAddress = ReceiveAddress(next.index.toInt(), next.address.toString()),
            canRevealReceiveAddress = effectiveExternalGap(unused.size) < UNUSED_ADDRESS_LIMIT,
            unusedReceiveAddresses = unused
                .map { ReceiveAddress(it.index.toInt(), it.address.toString()) }
                .sortedBy { it.index },
        )
    }

    private fun Session.canRevealReceiveAddress(): Boolean =
        effectiveExternalGap(wallet.listUnusedAddresses(KeychainKind.EXTERNAL).size) < UNUSED_ADDRESS_LIMIT

    /**
     * Counts revealed external addresses past the highest on chain-used index,
     * including in-memory reserved vault destinations not yet broadcast, so
     * Receive and vault move-back never exceed the restore stop gap of 20.
     */
    private fun Session.effectiveExternalGap(unusedCount: Int): Int {
        val revealed = wallet.nextDerivationIndex(KeychainKind.EXTERNAL).toInt()
        if (revealed <= 0) return unusedCount
        var highestUsed = -1
        for (entry in wallet.transactions()) {
            for (output in entry.transaction.output()) {
                val derivation = wallet.derivationOfSpk(output.scriptPubkey)
                if (derivation != null && derivation.keychain == KeychainKind.EXTERNAL) {
                    highestUsed = maxOf(highestUsed, derivation.index.toInt())
                }
            }
        }
        val trailingOnChainUnused = (revealed - 1 - highestUsed).coerceAtLeast(0)
        return maxOf(unusedCount, trailingOnChainUnused)
    }

    private fun Session.chainTransaction(canonical: CanonicalTx): ChainTransaction {
        val transaction = canonical.transaction
        val values = wallet.sentAndReceived(transaction)
        val fee = runCatching { wallet.calculateFee(transaction).toSat().toLong() }.getOrNull()
        val position = canonical.chainPosition
        return ChainTransaction(
            txid = transaction.computeTxid().toString(),
            sentSats = values.sent.toSat().toLong(),
            receivedSats = values.received.toSat().toLong(),
            feeSats = fee,
            isConfirmed = position is ChainPosition.Confirmed,
            confirmationTimeSeconds = (position as? ChainPosition.Confirmed)
                ?.confirmationBlockTime?.confirmationTime?.toLong(),
            confirmationHeight = (position as? ChainPosition.Confirmed)
                ?.confirmationBlockTime?.blockId?.height?.toLong(),
            lastSeenSeconds = (position as? ChainPosition.Unconfirmed)?.timestamp?.toLong(),
            outputs = transaction.output().map { output ->
                val derivation = wallet.derivationOfSpk(output.scriptPubkey)
                ChainOutput(
                    valueSats = output.value.toSat().toLong(),
                    address = runCatching {
                        Address.fromScript(output.scriptPubkey, bdkNetwork).toString()
                    }.getOrNull(),
                    owner = when (derivation?.keychain) {
                        KeychainKind.EXTERNAL -> OutputOwner.Receive
                        KeychainKind.INTERNAL -> OutputOwner.Change
                        null -> OutputOwner.Other
                    },
                    receiveIndex = derivation
                        ?.takeIf { it.keychain == KeychainKind.EXTERNAL }
                        ?.index?.toInt(),
                )
            },
        )
    }

    private fun sendProblem(error: CreateTxException, amount: SendAmount): SendProblem = when (error) {
        is CreateTxException.InsufficientFunds,
        is CreateTxException.CoinSelection,
        is CreateTxException.NoUtxosSelected -> SendProblem.InsufficientFunds
        // Everything the wallet has, less the fee, is too little to send:
        // the fee is what it cannot cover.
        is CreateTxException.OutputBelowDustLimit ->
            if (amount == SendAmount.Max) SendProblem.InsufficientFunds else SendProblem.Dust
        else -> {
            AppLogger.wallet.error("Building a transaction failed", error)
            SendProblem.Other
        }
    }

    private fun load(
        file: File,
        descriptor: Descriptor,
        changeDescriptor: Descriptor,
        network: Network,
    ): Pair<Wallet, Persister>? {
        var persister: Persister? = null
        return try {
            persister = Persister.newSqlite(file.path)
            val wallet = Wallet.load(descriptor, changeDescriptor, persister)
            if (wallet.network() == network) {
                wallet to persister
            } else {
                wallet.destroy()
                persister.destroy()
                null
            }
        } catch (error: Exception) {
            AppLogger.wallet.error("The stored wallet did not open", error)
            persister?.destroy()
            null
        }
    }

    private fun create(
        file: File,
        descriptor: Descriptor,
        changeDescriptor: Descriptor,
        network: Network,
    ): Pair<Wallet, Persister> {
        val persister = Persister.newSqlite(file.path)
        val wallet = Wallet(descriptor, changeDescriptor, network, persister)
        wallet.persist(persister)
        return wallet to persister
    }

    private fun normalized(serverUrl: String): String = serverUrl.trim().trimEnd('/')

    private data class HttpAnswer(val status: Int, val body: String)

    /** A plain GET to the server, returning its status and body (bounded to 2 MiB). */
    private fun fetchResponse(url: String): HttpAnswer {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = BLOCKS_TIMEOUT_MS
            connection.readTimeout = BLOCKS_TIMEOUT_MS
            connection.useCaches = false
            val status = connection.responseCode
            val contentLength = connection.contentLengthLong
            if (contentLength > MAX_HTTP_RESPONSE_BYTES) {
                throw IOException("Server response exceeded size limit.")
            }
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8_192)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_HTTP_RESPONSE_BYTES) {
                        throw IOException("Server response exceeded size limit.")
                    }
                    out.write(buffer, 0, read)
                }
                out.toString(Charsets.UTF_8.name())
            }.orEmpty()
            return HttpAnswer(status, body)
        } finally {
            connection.disconnect()
        }
    }

    /** A plain GET to the server, for what BDK's client does not ask. Throws unless it answers 2xx. */
    private fun fetchText(url: String): String {
        val answer = fetchResponse(url)
        check(answer.status in 200..299) { "The server answered ${answer.status}." }
        return answer.body
    }

    /**
     * Reads fee estimates over HTTP rather than through BDK's blocking Esplora
     * client, which rejects non-200 2xx answers (such as mempool.space's 203
     * deprecation status on `/fee-estimates`). Falls back to mempool.space's
     * `/v1/fees/precise` if `/fee-estimates` is removed, and to BDK's native
     * client only when policy allows plain `http://` (local/private/Regtest).
     */
    private fun fetchFeeEstimates(
        serverUrl: String,
        network: BitcoinNetwork,
        existingClient: EsploraClient?,
    ): Map<Int, Double> {
        val answer = try {
            fetchResponse("$serverUrl/fee-estimates")
        } catch (refused: UnknownServiceException) {
            if (!ServerUrlPolicy.allowsPlainHttp(serverUrl, network)) throw refused
            return feeEstimatesThroughClient(serverUrl, existingClient)
        }
        return when (answer.status) {
            in 200..299 -> FeeEstimates.decodeEsplora(answer.body)
            404, 410 -> FeeEstimates.decodeMempoolPrecise(fetchText("$serverUrl/v1/fees/precise"))
            else -> throw IOException("The server answered ${answer.status}.")
        }
    }

    private fun feeEstimatesThroughClient(serverUrl: String, existingClient: EsploraClient?): Map<Int, Double> {
        if (existingClient != null) {
            return existingClient.getFeeEstimates().entries.associate { it.key.toInt() to it.value }
        }
        return client(serverUrl).use { candidate ->
            candidate.getFeeEstimates().entries.associate { it.key.toInt() to it.value }
        }
    }

    /** The three newest blocks, asked of BDK's client: the tip, then each block's header for its time. */
    private fun blocksThroughClient(client: EsploraClient): List<ChainBlock> {
        val tip = client.getHeight().toLong()
        return (tip downTo maxOf(0L, tip - 2)).map { height ->
            val hash = client.getBlockHash(height.toUInt())
            ChainBlock(height, client.getHeaderByHash(hash).time.toLong() * 1000)
        }
    }

    private fun client(serverUrl: String, timeoutSeconds: ULong = SERVER_TIMEOUT_SECONDS): EsploraClient =
        EsploraClient(serverUrl.trim().trimEnd('/'), null, timeoutSeconds)

    private fun requireSession(): Session = checkNotNull(session) { "The wallet is not open." }

    /**
     * Never waits for the server: whatever was being asked on this wallet's
     * behalf is left to finish by itself, and its answer is dropped.
     */
    private fun closeSession() {
        generation += 1
        turnTaken = false
        // Whoever waited for a turn, or for the server, with the wallet that
        // is going away stops waiting here.
        waitingForTurn.forEach { it.complete(Unit) }
        waitingForTurn.clear()
        owedAnswers.forEach { it.complete(Result.failure(WalletClosedException())) }
        owedAnswers.clear()
        discardPrepared()
        recentlySent.clear()
        session?.let { current ->
            current.client.destroy()
            current.wallet.destroy()
            // Closes the SQLite connection, so the file can be removed.
            current.persister.destroy()
        }
        session = null
        shrincs = null
    }

    private fun discardPrepared() {
        preparedPsbts.values.forEach { it.destroy() }
        preparedPsbts.clear()
        shrincs?.backend?.prepared?.clear()
    }

    /** The server the open wallet asks, on any network. */
    private fun currentServerUrl(): String = shrincs?.serverUrl ?: requireSession().serverUrl

    private fun currentNetwork(): BitcoinNetwork = if (shrincs != null) BitcoinNetwork.Shrincsnet else requireSession().network

    private fun databaseFile(network: BitcoinNetwork): File = File(directory, "wallet-${network.id}.sqlite3")

    private fun deleteDatabase(file: File) {
        listOf("", "-wal", "-shm", "-journal").forEach { File(file.path + it).delete() }
    }

    private val BitcoinNetwork.bdk: Network
        get() = when (this) {
            BitcoinNetwork.Bitcoin -> Network.BITCOIN
            // SHRINCSnet spells its addresses as Signet does. Its wallet is
            // the SHRINCS core's, never BDK's, so this only names its chain.
            BitcoinNetwork.Signet, BitcoinNetwork.Shrincsnet -> Network.SIGNET
            BitcoinNetwork.Regtest -> Network.REGTEST
        }

    // region Test support

    /** Puts an unconfirmed transaction into the wallet, as seeing it on the network would. */
    @VisibleForTesting
    internal suspend fun admitForTesting(transactionBytes: ByteArray) = onLane {
        requireSession().wallet.applyUnconfirmedTxs(
            listOf(UnconfirmedTx(Transaction(transactionBytes), nowSeconds().toULong())),
        )
    }

    /** Puts a prepared payment into the wallet as a successful broadcast does, without a server. */
    @VisibleForTesting
    internal suspend fun admitPreparedForTesting(prepared: PreparedSend): String = onLane {
        val current = requireSession()
        val psbt = checkNotNull(preparedPsbts.remove(prepared.id)) { "The review is gone." }
        discardPrepared()
        check(current.wallet.sign(psbt)) { "The payment could not be signed." }
        val transaction = psbt.extractTx()
        current.admit(transaction)
        transaction.computeTxid().toString()
    }

    /**
     * Drops a pending transaction as a sync does when the server does not
     * list it, then does what follows every sync.
     */
    @VisibleForTesting
    internal suspend fun evictForTesting(txid: String, atSeconds: Long): WalletSnapshot = onLane {
        val current = requireSession()
        current.wallet.applyEvictedTxs(listOf(EvictedTx(Txid.fromString(txid), atSeconds.toULong())))
        current.keepRecentlySent(atSeconds)
        current.snapshot()
    }

    /** How many change addresses the wallet has handed out so far. */
    @VisibleForTesting
    internal suspend fun revealedChangeAddressCountForTesting(): Int = onLane {
        requireSession().wallet.nextDerivationIndex(KeychainKind.INTERNAL).toInt()
    }

    /** The script that pays the address at [index] on a keychain. */
    @VisibleForTesting
    internal suspend fun scriptForTesting(change: Boolean, index: Int): ByteArray = onLane {
        val wallet = requireSession().wallet
        val keychain = if (change) KeychainKind.INTERNAL else KeychainKind.EXTERNAL
        wallet.revealAddressesTo(keychain, index.toUInt())
        wallet.peekAddress(keychain, index.toUInt()).address.scriptPubkey().toBytes()
    }

    // endregion

    companion object {
        /** The folder under the app's files that holds the wallet stores. */
        const val DIRECTORY_NAME = "felt-wallet"
        private const val STOP_GAP = 20uL
        private const val PARALLEL_REQUESTS = 4uL
        private const val UNUSED_ADDRESS_LIMIT = 20
        /**
         * For one whole request, connecting included. The HTTP client tries a
         * server's addresses one after another, so on a network that cannot
         * carry one of them a request takes this long to fail.
         */
        private const val SERVER_TIMEOUT_SECONDS = 30uL

        /**
         * How long felt waits for one round with the server before it gives
         * up on it (iOS `WalletEngine.syncDeadline`). The client limits each
         * request (30 s), not a round, and a round is many requests: on a
         * connection where each one crawls but gets through, a sync ran for
         * minutes, holding the wallet's turn, so every later sync and the
         * newest blocks waited behind it.
         *
         * A round is allowed a base wait plus [DEADLINE_PER_SCRIPT_MS] for
         * every address the server has been asked about so far. A large
         * wallet that keeps moving is never cut off; a round that stalls or
         * crawls is. Past its allowance the round fails as the server not
         * answering, and the wallet can ask another. Changed by tests only.
         */
        @Volatile internal var syncDeadlineMs = 30_000L
        @Volatile internal var scanDeadlineMs = 60_000L
        @Volatile internal var addressDeadlineMs = 15_000L
        internal const val DEADLINE_PER_SCRIPT_MS = 1_000L

        /** The wait a round is allowed once the server has been asked about [scripts] addresses. */
        internal fun allowanceMs(baseMs: Long, scripts: Int): Long = baseMs + DEADLINE_PER_SCRIPT_MS * scripts
        private const val BLOCKS_TIMEOUT_MS = 15_000
        private const val MAX_HTTP_RESPONSE_BYTES = 2L * 1024L * 1024L

        /** Checking a server the user typed in: an answer or not, promptly. */
        private const val SERVER_CHECK_TIMEOUT_SECONDS = 10uL
        private const val BROADCAST_CHECKS = 3
        private const val BROADCAST_CHECK_DELAY_MS = 1_500L

        /** How long the wallet's own record of a payment it sent outranks a sync. */
        private const val SENT_GRACE_SECONDS = 120L

        /**
         * Deterministic preference when multiple UTXOs pay the same vault script
         * (e.g. a reused vault address): unspent coins outrank spent ones so a
         * second funding is never masked by an earlier spent coin.
         */
        internal fun preferredCoin(a: ScriptCoin, b: ScriptCoin): ScriptCoin {
            val aUnspent = a.spentBy == null
            val bUnspent = b.spentBy == null
            if (aUnspent != bUnspent) return if (aUnspent) a else b
            if (aUnspent) {
                if (a.isConfirmed != b.isConfirmed) return if (a.isConfirmed) a else b
            } else {
                if (a.isSpendConfirmed != b.isSpendConfirmed) return if (!a.isSpendConfirmed) a else b
            }
            if (a.amountSats != b.amountSats) return if (a.amountSats > b.amountSats) a else b
            if (a.txid != b.txid) return if (a.txid < b.txid) a else b
            return if (a.vout <= b.vout) a else b
        }
    }
}
