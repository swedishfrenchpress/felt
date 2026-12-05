package com.swedishfrenchpress.felt.Core.Bitcoin

import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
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
import org.bitcoindevkit.FeeRate
import org.bitcoindevkit.KeychainKind
import org.bitcoindevkit.Mnemonic
import org.bitcoindevkit.Network
import org.bitcoindevkit.NetworkKind
import org.bitcoindevkit.Persister
import org.bitcoindevkit.Psbt
import org.bitcoindevkit.Transaction
import org.bitcoindevkit.TxBuilder
import org.bitcoindevkit.Txid
import org.bitcoindevkit.UnconfirmedTx
import org.bitcoindevkit.Update
import org.bitcoindevkit.Wallet
import org.bitcoindevkit.WalletEvent
import org.bitcoindevkit.WordCount
import com.swedishfrenchpress.felt.Core.AppLogger

/**
 * [WalletEngine] on the Bitcoin Dev Kit. It owns the BDK `Wallet`, its SQLite
 * `Persister` and the `EsploraClient`, and runs every BDK call on one thread
 * of its own, so no two ever overlap and none reaches the main thread.
 */
class BdkWalletEngine(
    /** Private app storage for the wallet files; left out of cloud backups. */
    private val directory: File,
    private val nowSeconds: () -> Long = { System.currentTimeMillis() / 1000 },
) : WalletEngine {
    private val lane = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "felt-wallet").apply { isDaemon = true }
    }.asCoroutineDispatcher()

    private class Session(
        val network: BitcoinNetwork,
        val bdkNetwork: Network,
        val wallet: Wallet,
        val persister: Persister,
        var client: EsploraClient,
    )

    // Only ever touched on the lane.
    private var session: Session? = null
    private val preparedPsbts = mutableMapOf<Long, Psbt>()
    private var lastPreparedId = 0L

    private suspend fun <T> onLane(block: () -> T): T = withContext(lane) { block() }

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
        session = Session(network, bdkNetwork, wallet, persister, client(serverUrl))
        WalletOpenResult(replacedStoredWallet = replaced)
    }

    override suspend fun close() = onLane { closeSession() }

    override suspend fun deleteStoredWallets() = onLane {
        closeSession()
        BitcoinNetwork.entries.forEach { deleteDatabase(databaseFile(it)) }
    }

    override suspend fun setServer(serverUrl: String) = onLane {
        val current = requireSession()
        current.client.destroy()
        current.client = client(serverUrl)
    }

    override suspend fun canReachServer(serverUrl: String): Boolean = onLane {
        runCatching { client(serverUrl, SERVER_CHECK_TIMEOUT_SECONDS).use { it.getHeight() } }.isSuccess
    }

    override suspend fun snapshot(): WalletSnapshot = onLane { requireSession().snapshot() }

    override suspend fun fullScan(): WalletSyncResult = onLane {
        val current = requireSession()
        val request = current.wallet.startFullScan().build()
        val update = current.client.fullScan(request, STOP_GAP, PARALLEL_REQUESTS)
        // A restore's history is not news: nothing in it is announced.
        current.apply(update, announceReceipts = false)
    }

    override suspend fun sync(): WalletSyncResult = onLane {
        val current = requireSession()
        val request = current.wallet.startSyncWithRevealedSpks().build()
        current.apply(current.client.sync(request, PARALLEL_REQUESTS), announceReceipts = true)
    }

    override suspend fun syncReceiveAddress(index: Int): WalletSyncResult = onLane {
        val current = requireSession()
        val request = current.wallet.startSyncWithSpkIndices(externalIndices = listOf(index.toUInt())).build()
        current.apply(current.client.sync(request, 1uL), announceReceipts = true)
    }

    override suspend fun revealNextReceiveAddress(): ReceiveAddress? = onLane {
        val current = requireSession()
        if (!current.canRevealReceiveAddress()) return@onLane null
        val revealed = current.wallet.revealNextAddress(KeychainKind.EXTERNAL)
        current.wallet.persist(current.persister)
        ReceiveAddress(revealed.index.toInt(), revealed.address.toString())
    }

    override suspend fun feeRates(): FeeRates? = onLane {
        val current = requireSession()
        val estimates = try {
            current.client.getFeeEstimates().entries.associate { it.key.toInt() to it.value }
        } catch (error: EsploraException) {
            // Regtest falls back to fixed rates when its server has none.
            if (current.network != BitcoinNetwork.Regtest) throw error
            emptyMap()
        }
        FeeEstimates.select(estimates, current.network)
    }

    override suspend fun prepareSend(
        draft: SendDraft,
        rates: FeeRates,
    ): Map<FeeSpeed, SendPreparation> = onLane {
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
            return@onLane FeeSpeed.entries.associateWith { SendPreparation.Failed(problem) }
        }
        // The balance leaves out a payment still on its way in, so a
        // transaction must not spend one either. Our own unconfirmed change
        // sits on the change keychain and stays spendable.
        val incomingUnconfirmed = current.wallet.listUnspent()
            .filter { it.keychain == KeychainKind.EXTERNAL && it.chainPosition is ChainPosition.Unconfirmed }
            .map { it.outpoint }
        FeeSpeed.entries.associateWith { speed ->
            val feeRate = FeeRate.fromSatPerKwu(rates.satPerKwu(speed).toULong())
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
            }
        }
    }

    override suspend fun send(prepared: PreparedSend): SendOutcome = onLane {
        val current = requireSession()
        // Taken out before anything else, so a second call for the same
        // review can never sign or broadcast again.
        val psbt = preparedPsbts.remove(prepared.id) ?: return@onLane SendOutcome.Failed(SendFailure.Expired)
        discardPrepared()
        val transaction = try {
            if (!current.wallet.sign(psbt)) return@onLane SendOutcome.Failed(SendFailure.Signing)
            psbt.extractTx()
        } catch (error: Exception) {
            AppLogger.wallet.error("Signing a transaction failed", error)
            return@onLane SendOutcome.Failed(SendFailure.Signing)
        }
        val txid = transaction.computeTxid()
        try {
            current.client.broadcast(transaction)
        } catch (error: EsploraException) {
            AppLogger.wallet.error("Broadcast did not complete", error)
            // The call failed, which is not the same as the payment failing:
            // ask the server whether it has the transaction before saying so.
            return@onLane when (current.serverHas(txid, lookAgain = !error.isServerAnswer)) {
                true -> {
                    current.hold(transaction)
                    SendOutcome.Sent(txid.toString())
                }
                false -> SendOutcome.Failed(
                    if (error.isServerAnswer) SendFailure.Rejected else SendFailure.Unreachable,
                )
                // The server could not be asked. If it refused the broadcast
                // outright the transaction never left; otherwise nobody knows.
                null -> if (error.isServerAnswer) {
                    SendOutcome.Failed(SendFailure.Rejected)
                } else {
                    current.hold(transaction)
                    SendOutcome.Unconfirmed(txid.toString())
                }
            }
        }
        current.hold(transaction)
        SendOutcome.Sent(txid.toString())
    }

    /**
     * Whether the server has [txid]: null when it could not be asked. After a
     * broadcast whose outcome is unknown, one "no" is not taken at its word.
     * A server behind a load balancer can need a moment to show a transaction
     * it has just accepted, so it is asked once more before "nothing was sent".
     */
    private fun Session.serverHas(txid: Txid, lookAgain: Boolean): Boolean? {
        repeat(if (lookAgain) 2 else 1) { attempt ->
            if (attempt > 0) Thread.sleep(BROADCAST_RECHECK_DELAY_MS)
            val found = try {
                client.getTx(txid) != null
            } catch (error: EsploraException) {
                return null
            }
            if (found) return true
        }
        return false
    }

    /** Adds a transaction we broadcast to the wallet at once, and persists it. */
    private fun Session.hold(transaction: Transaction) {
        wallet.applyUnconfirmedTxs(listOf(UnconfirmedTx(transaction, nowSeconds().toULong())))
        wallet.persist(persister)
    }

    private fun Session.apply(update: Update, announceReceipts: Boolean): WalletSyncResult {
        val events = wallet.applyUpdateEvents(update)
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
        return WalletSnapshot(
            balanceSats = wallet.balance().trustedSpendable.toSat().toLong(),
            transactions = wallet.transactions().map { chainTransaction(it) },
            receiveAddress = ReceiveAddress(next.index.toInt(), next.address.toString()),
            canRevealReceiveAddress = canRevealReceiveAddress(),
        )
    }

    private fun Session.canRevealReceiveAddress(): Boolean =
        wallet.listUnusedAddresses(KeychainKind.EXTERNAL).size < UNUSED_ADDRESS_LIMIT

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

    private fun client(serverUrl: String, timeoutSeconds: ULong = SERVER_TIMEOUT_SECONDS): EsploraClient =
        EsploraClient(serverUrl.trim().trimEnd('/'), null, timeoutSeconds)

    private fun requireSession(): Session = checkNotNull(session) { "The wallet is not open." }

    private fun closeSession() {
        discardPrepared()
        session?.let { current ->
            current.client.destroy()
            current.wallet.destroy()
            // Closes the SQLite connection, so the file can be removed.
            current.persister.destroy()
        }
        session = null
    }

    private fun discardPrepared() {
        preparedPsbts.values.forEach { it.destroy() }
        preparedPsbts.clear()
    }

    private fun databaseFile(network: BitcoinNetwork): File = File(directory, "wallet-${network.id}.sqlite3")

    private fun deleteDatabase(file: File) {
        listOf("", "-wal", "-shm", "-journal").forEach { File(file.path + it).delete() }
    }

    private val BitcoinNetwork.bdk: Network
        get() = when (this) {
            BitcoinNetwork.Bitcoin -> Network.BITCOIN
            BitcoinNetwork.Signet -> Network.SIGNET
            BitcoinNetwork.Regtest -> Network.REGTEST
        }

    /**
     * The server answered, with a refusal: nothing is left in doubt. A 5xx
     * answer can come from a proxy in front of a server that did take the
     * transaction, so only a 4xx counts.
     */
    private val EsploraException.isServerAnswer: Boolean
        get() = this is EsploraException.HttpResponse && status.toInt() in 400..499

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

        /** Checking a server the user typed in: an answer or not, promptly. */
        private const val SERVER_CHECK_TIMEOUT_SECONDS = 10uL
        private const val BROADCAST_RECHECK_DELAY_MS = 2_000L
    }
}
