package com.swedishfrenchpress.felt.Core.Shrincs

import android.content.SharedPreferences
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.WalletManager
import com.swedishfrenchpress.felt.Core.Vault.VaultStatus
import com.swedishfrenchpress.felt.Models.Chain.ChainBlock
import com.swedishfrenchpress.felt.ui.vault.ShrincsUnfold
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/** Which signing path a SHRINCS key takes to authorise a spend (iOS `ShrincsPath`). */
sealed interface ShrincsPath {
    /** An everyday spend with the next unused leaf of the stateful spine. */
    data class Stateful(val leaf: Int) : ShrincsPath

    /** The fallback, after restoring the words without the leaf counter. */
    data object StatelessFallback : ShrincsPath

    val isStateless: Boolean get() = this is StatelessFallback

    /** The SHRINCS signature's own bytes, before Simplicity's budget padding. */
    val signatureBytes: Int
        get() = when (this) {
            is Stateful -> 1_076 + minOf(leaf, 190) * 16
            StatelessFallback -> 5_777
        }

    val prunedProgramBytes: Int get() = if (isStateless) 7_420 else 3_202
    val costMwu: Long get() = if (isStateless) 51_451_322 else 26_388_706

    val shortLabel: String
        get() = when (this) {
            is Stateful -> "Stateful, leaf $leaf"
            StatelessFallback -> "Stateless fallback"
        }
}

/** Where a spend is while the vault signs it, for the picture (iOS `ShrincsSigningStep`). */
sealed interface ShrincsSigningStep {
    /** Getting what the spend needs: where it pays, and the payment it spends. */
    data object Preparing : ShrincsSigningStep

    /** The signer is running on this phone. */
    data object Grinding : ShrincsSigningStep

    /**
     * Signed, and checked on this phone. For a stateful spend, how far the
     * signer walked each of the 64 hash chains; empty for the fallback.
     */
    data class Found(val chainSteps: List<Int>) : ShrincsSigningStep

    val isFound: Boolean get() = this is Found
}

/** The Liquid SHRINCS vault as the screens draw it (iOS `ShrincsVaultState`). */
data class ShrincsVaultState(
    val network: LiquidNetwork = LiquidNetwork.Testnet,
    val stage: Stage,
    val amountSats: Long,
    val feeSats: Long,
    /** The next unused stateful leaf, 1 to 190; 191 once all are spent. */
    val nextLeaf: Int,
    /** Testnet and the catalogue only: the words were restored without the leaf counter. */
    val stateLost: Boolean = false,
    val cmr: String = "",
    val address: String = "",
    val utxo: FundingUtxo? = null,
    val spendTxid: String? = null,
    val confirmedHeight: Int? = null,
    val lastSigningMs: Long? = null,
    val lastPrunedProgramBytes: Int? = null,
    val lastCostMwu: Long? = null,
) {
    sealed interface Stage {
        data object Loading : Stage
        data object Empty : Stage
        data object Funding : Stage
        data object Protected : Stage
        data class Signing(val path: ShrincsPath) : Stage
        data class Confirming(val path: ShrincsPath) : Stage
        data class Confirmed(val path: ShrincsPath) : Stage
    }

    data class FundingUtxo(val txid: String, val vout: Int, val value: Long)

    val statefulExhausted: Boolean get() = nextLeaf > MAX_STATEFUL_LEAVES

    val activePath: ShrincsPath
        get() = if (stateLost || statefulExhausted) ShrincsPath.StatelessFallback else ShrincsPath.Stateful(nextLeaf)

    val receivedSats: Long get() = if (amountSats > feeSats) amountSats - feeSats else 0

    val networkLabel: String get() = network.label

    companion object {
        const val MAX_STATEFUL_LEAVES = 190

        /** The real Liquid Testnet spend checked in the spike, for the catalogue. */
        val testnetSample = ShrincsVaultState(
            network = LiquidNetwork.Testnet,
            stage = Stage.Protected,
            amountSats = 100_000,
            feeSats = 5_000,
            nextLeaf = 1,
            cmr = "e9040d010a1dac33fbeabb497c650882ee35b718ba673c725592876cabb47027",
            address = "tex1pyphlnkuzm23uf6aam2fl3qu0hwqf4a7nrnpd9ma78qp8ntc2rzxsy5s0a3",
            spendTxid = "c9ba05b2d46ccbfe718543e0393e3429146a6976368d1d8686aa59fb2093661f",
            confirmedHeight = 2_738_389,
        )

        val loadingInitial = ShrincsVaultState(stage = Stage.Loading, amountSats = 0, feeSats = TESTNET_FEE_SATS, nextLeaf = 1)

        const val TESTNET_FEE_SATS = 5_000L

        /** Where a testnet spend pays: the Liquid Testnet faucet's own return address. */
        const val FAUCET_RETURN_ADDRESS =
            "tlq1qq2tmze58e74rl0tw9cx23j47zxk0ddas95gdy0j2wzkcuejxwj8yypv93ju8yay2s3r4y6fwpuw0l322965qvse6u6zdd5mf5"
    }
}

/** Everything the vault's screen reads, as one value. */
data class ShrincsVaultSnapshot(
    val state: ShrincsVaultState,
    val signingStep: ShrincsSigningStep = ShrincsSigningStep.Preparing,
    val errorMessage: String? = null,
    val fundingStatusText: String = "Moving bitcoin in",
    val recentBlocks: List<ChainBlock> = emptyList(),
    /** False on Bitcoin's main network, where Android does not offer the Liquid vault. */
    val isAvailable: Boolean = true,
    /** How long the sent spend's block usually takes, for the step ring: a minute, or the catalogue's made-up clock. */
    val sendWait: Double = 60.0,
    /** When bitcoin started moving into or out of the vault, while it is; null otherwise. */
    val movingSinceMillis: Long? = null,
    /** The move back out, step by step, from the broadcast; null until a spend is sent. */
    val moveTimeline: ShrincsMoveTimeline? = null,
    /** Blockstream's answer about the sent spend, once it has given one. */
    val blockstreamCheck: BlockstreamEsploraCheck? = null,
    /** The last request to Blockstream about the sent spend failed. */
    val blockstreamUnreachable: Boolean = false,
    /** Blockstream is being asked again, from Look again. */
    val isLookingUpBlockstream: Boolean = false,
    /**
     * What is moving back out, from the broadcast until Done: the coin's
     * value less the fee. The vault's own coin is spent at once, but the
     * bitcoin is on its way until Liquid confirms it.
     */
    val movingSats: Long? = null,
    /** The vault's deposits and spends, for Home's Recent activity, History and their receipts. */
    val activity: ShrincsActivity = ShrincsActivity(),
) {
    /** True for a payment into or out of this vault (iOS `isShrincsTransaction`). */
    fun isShrincsTransaction(txid: String): Boolean =
        txid in activity.spendTxids || txid in activity.fundingToSpend ||
            state.spendTxid == txid || state.utxo?.txid == txid ||
            activity.transactions.any { it.id == txid }

    /**
     * The vault's spend that Blockstream checks for this payment's receipt:
     * the payment itself when it is a spend, the spend that took it back out
     * when it is a deposit. Null for a deposit still in the vault.
     */
    fun blockstreamSpendTxid(txid: String): String? =
        if (txid in activity.spendTxids || state.spendTxid == txid) txid else activity.fundingToSpend[txid]

    /** The amount the vault screen shows: while bitcoin moves back out, what is moving, not the empty vault it left. */
    val shownSats: Long
        get() = when (state.stage) {
            is ShrincsVaultState.Stage.Confirming, is ShrincsVaultState.Stage.Confirmed ->
                movingSats?.takeIf { it > 0 } ?: state.amountSats
            else -> state.amountSats
        }

    /** The newest Liquid block felt knows of, for when the next is due. */
    val lastBlockMillis: Long? get() = recentBlocks.firstOrNull()?.timeMillis

    /**
     * The vault for the Wallet tab's row (iOS `vaultRowStatus`), so the
     * Liquid vault shows on Home as the Bitcoin one does. Null while there is
     * nothing in it.
     */
    val homeRowStatus: VaultStatus?
        get() {
            val since = movingSinceMillis ?: 0L
            return when (state.stage) {
                ShrincsVaultState.Stage.Loading, ShrincsVaultState.Stage.Empty, is ShrincsVaultState.Stage.Confirmed -> null
                ShrincsVaultState.Stage.Funding -> VaultStatus(
                    stage = VaultStatus.Stage.MovingIn,
                    payment = VaultStatus.Payment(
                        id = state.utxo?.txid ?: "liquid-funding",
                        sentAtMillis = since,
                        fee = 0,
                        usualWaitMillis = 20_000,
                    ),
                    amount = state.amountSats,
                    fee = state.feeSats,
                    address = state.address,
                )
                ShrincsVaultState.Stage.Protected -> VaultStatus(
                    stage = VaultStatus.Stage.Protected,
                    amount = state.amountSats,
                    fee = state.feeSats,
                    address = state.address,
                )
                is ShrincsVaultState.Stage.Signing -> VaultStatus(
                    stage = VaultStatus.Stage.Opening(tries = 0),
                    amount = state.amountSats,
                    fee = state.feeSats,
                    address = state.address,
                )
                is ShrincsVaultState.Stage.Confirming -> VaultStatus(
                    stage = VaultStatus.Stage.MovingOut,
                    payment = VaultStatus.Payment(
                        id = state.spendTxid ?: "liquid-spend",
                        sentAtMillis = since,
                        fee = state.feeSats,
                        usualWaitMillis = 60_000,
                    ),
                    spendId = state.spendTxid,
                    // What is moving, not the empty vault it left.
                    amount = shownSats,
                    fee = state.feeSats,
                    address = state.address,
                )
            }
        }
}

/**
 * The Liquid SHRINCS vault (iOS `ShrincsVaultController`), on Liquid Testnet:
 * the Rust signer, Blockstream's Liquid Esplora and the testnet faucet.
 *
 * Android does not offer the vault on Bitcoin's main network. The iPhone's
 * mainnet path swaps through SideSwap with real bitcoin; it is not ported.
 *
 * Not live ([isLive] false), it plays the catalogue's made-up spend: nothing
 * is signed or sent, and the digits shown are a real signature's made elsewhere.
 */
class ShrincsVaultController(
    initial: ShrincsVaultState = ShrincsVaultState.loadingInitial,
    val isLive: Boolean = true,
    signingStep: ShrincsSigningStep = ShrincsSigningStep.Preparing,
    /** Where the next unused leaf is kept, per vault. Never reuse a leaf. */
    private val prefs: SharedPreferences? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    /** Where the Rust signer runs: it blocks while it works. */
    private val signerContext: CoroutineContext = Dispatchers.Default,
) {
    private val mutable = MutableStateFlow(ShrincsVaultSnapshot(state = initial, signingStep = signingStep))
    val snapshot: StateFlow<ShrincsVaultSnapshot> = mutable.asStateFlow()

    private val state: ShrincsVaultState get() = mutable.value.state

    private var seed: ByteArray? = null
    private var attachedNetwork: LiquidNetwork? = null
    private var following: Job? = null
    private var task: Job? = null
    private var watching: Job? = null
    private var isConfiguring = false
    private var isRefreshing = false
    private val unblindedValues = HashMap<String, Long>()
    /** When each payment not yet in a block was first seen, so its row keeps one time. */
    private val firstSeenAt = HashMap<String, Long>()
    /** When the sent spend was broadcast, for a timeline picked up partway. */
    private var spendStartedAt: Long? = null
    /** While a move found partway through is being picked up: the time its already-done steps are stamped with. */
    private var resumeStamp: Long? = null

    private fun setState(change: ShrincsVaultState.() -> ShrincsVaultState) =
        mutable.update { snapshot ->
            val next = snapshot.state.change()
            snapshot.copy(state = next, movingSinceMillis = movingSince(snapshot, next.stage))
        }

    /** Kept from the moment bitcoin starts moving in or out, until it stops. */
    private fun movingSince(snapshot: ShrincsVaultSnapshot, next: ShrincsVaultState.Stage): Long? {
        fun kind(stage: ShrincsVaultState.Stage) = when (stage) {
            ShrincsVaultState.Stage.Funding -> 1
            is ShrincsVaultState.Stage.Confirming -> 2
            else -> 0
        }
        return when {
            kind(next) == 0 -> null
            kind(next) == kind(snapshot.state.stage) && snapshot.movingSinceMillis != null -> snapshot.movingSinceMillis
            else -> System.currentTimeMillis()
        }
    }

    private fun setStep(step: ShrincsSigningStep) = mutable.update { it.copy(signingStep = step) }

    private fun setError(message: String?) = mutable.update { it.copy(errorMessage = message) }

    private fun setFundingStatus(text: String) = mutable.update { it.copy(fundingStatusText = text) }

    // region Following the wallet

    /** Follows the wallet: Liquid Testnet for any test network, nothing on Bitcoin's main one. */
    fun attach(wallet: WalletManager) {
        if (!isLive || following != null) return
        following = scope.launch {
            wallet.state
                .map { Triple(it.network, it.needsOnboarding, it.isInitialized) }
                .distinctUntilChanged()
                .collect { (network, needsOnboarding, initialized) ->
                    if (!initialized) return@collect
                    val words = if (needsOnboarding) null else withContext(Dispatchers.IO) { wallet.backupMnemonic() }
                    when {
                        words == null -> disconnect()
                        network == BitcoinNetwork.Bitcoin || network == null -> {
                            disconnect()
                            mutable.update { it.copy(isAvailable = false) }
                        }
                        else -> {
                            mutable.update { it.copy(isAvailable = true) }
                            configure(words, LiquidNetwork.Testnet)
                        }
                    }
                }
        }
    }

    private fun disconnect() {
        task?.cancel()
        seed = null
        attachedNetwork = null
        mutable.value = ShrincsVaultSnapshot(state = ShrincsVaultState.loadingInitial.copy(stage = ShrincsVaultState.Stage.Empty))
    }

    private suspend fun configure(mnemonic: String, network: LiquidNetwork) {
        val derived = ShrincsEngine.deriveSeed(mnemonic.toByteArray(Charsets.UTF_8))
        if (seed?.contentEquals(derived) == true && attachedNetwork == network) {
            if (isConfiguring) return
            if (state.address.isNotEmpty()) {
                refresh()
                return
            }
        }
        seed = derived
        attachedNetwork = network
        isConfiguring = true
        try {
            mutable.value = ShrincsVaultSnapshot(
                state = ShrincsVaultState(
                    network = network,
                    stage = ShrincsVaultState.Stage.Loading,
                    amountSats = 0,
                    feeSats = ShrincsVaultState.TESTNET_FEE_SATS,
                    nextLeaf = 1,
                ),
            )
            if (!ShrincsEngine.isAvailable) {
                setError("The SHRINCS signer is not in this build.")
                setState { copy(stage = ShrincsVaultState.Stage.Empty) }
                return
            }
            val info = withContext(signerContext) { ShrincsEngine.vaultInfo(derived, network) }
            if (!seed.contentEquals(derived) || attachedNetwork != network) return
            setState { copy(cmr = info.cmr, address = info.address, nextLeaf = loadNextLeaf(info.cmr, network)) }
            refresh()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            setError(error.message)
            setState { copy(stage = ShrincsVaultState.Stage.Empty) }
        } finally {
            isConfiguring = false
        }
    }

    // endregion

    // region Watching the network

    /** True while bitcoin is on its way into or out of the vault. */
    val isWaitingOnNetwork: Boolean
        get() = state.stage == ShrincsVaultState.Stage.Funding || state.stage is ShrincsVaultState.Stage.Confirming

    /**
     * Looks once now, then keeps looking while bitcoin is moving into or out
     * of the vault, on every screen, not only the vault's. Called whenever
     * the app comes to the foreground.
     */
    fun startWatching() {
        if (!isLive || watching != null) return
        watching = scope.launch {
            refresh()
            while (true) {
                delay(WATCH_INTERVAL_MS)
                if (isWaitingOnNetwork) refresh()
            }
        }
    }

    /** Stops looking while the app is in the background. */
    fun stopWatching() {
        watching?.cancel()
        watching = null
    }

    // endregion

    // region Reading the chain

    /** Reads the vault's address from Blockstream's Liquid Esplora. */
    suspend fun refresh() {
        if (!isLive || state.address.isEmpty() || isRefreshing) return
        isRefreshing = true
        try {
            val address = state.address
            val network = state.network
            val utxos = LiquidEsplora.utxos(address, network)
            runCatching { LiquidEsplora.recentBlocks(network) }.getOrNull()
                ?.takeIf { it.isNotEmpty() }
                ?.let { blocks -> mutable.update { it.copy(recentBlocks = blocks) } }
            runCatching { LiquidEsplora.addressTransactions(address, network) }.getOrNull()
                ?.let { applyHistory(it, address, network) }
            setError(null)

            val spendable = utxos.mapNotNull { utxo ->
                val value = utxo.value ?: resolveValue(utxo.txid, utxo.vout, network)
                value?.takeIf { it > state.feeSats }?.let { ShrincsVaultState.FundingUtxo(utxo.txid, utxo.vout, it) }
            }.maxByOrNull { it.value }

            if (spendable != null) {
                setState {
                    val keep = stage is ShrincsVaultState.Stage.Confirming || stage is ShrincsVaultState.Stage.Signing
                    copy(utxo = spendable, amountSats = spendable.value, stage = if (keep) stage else ShrincsVaultState.Stage.Protected)
                }
            } else {
                setState { copy(utxo = null) }
                when (val stage = state.stage) {
                    is ShrincsVaultState.Stage.Confirming -> state.spendTxid?.let { txid ->
                        resumeTimeline(txid, sentAbout = spendStartedAt ?: System.currentTimeMillis())
                        try {
                            LiquidEsplora.confirmedHeight(txid, network)?.let { height ->
                                noteBlock(height, txid)
                                setState { copy(confirmedHeight = height, stage = ShrincsVaultState.Stage.Confirmed(stage.path)) }
                                lookUpBlockstream(txid)
                            }
                        } finally {
                            resumeStamp = null
                        }
                    }
                    is ShrincsVaultState.Stage.Confirmed, ShrincsVaultState.Stage.Funding -> Unit
                    else -> setState { copy(amountSats = 0, stage = ShrincsVaultState.Stage.Empty) }
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            setError("Couldn't reach Blockstream ${state.networkLabel} Esplora: ${error.message}")
            if (state.stage == ShrincsVaultState.Stage.Loading) setState { copy(stage = ShrincsVaultState.Stage.Empty) }
        } finally {
            isRefreshing = false
        }
    }

    private suspend fun resolveValue(txid: String, vout: Int, network: LiquidNetwork): Long? {
        val key = "$txid:$vout"
        unblindedValues[key]?.let { return it }
        val seed = seed ?: return null
        val hex = runCatching { LiquidEsplora.transactionHex(txid, network) }.getOrNull() ?: return null
        val result = runCatching {
            withContext(signerContext) { ShrincsEngine.unblindOutput(seed, hex, vout, network) }
        }.getOrNull() ?: return null
        if (!result.isLbtc) return null
        unblindedValues[key] = result.value
        return result.value
    }

    /**
     * Lists the vault's payments for Home and History. Never reuses a leaf:
     * if the chain shows more spends than were counted here, the counter
     * moves on.
     */
    private fun applyHistory(txs: List<LiquidEsplora.AddressTx>, address: String, network: LiquidNetwork) {
        val activity = ShrincsActivity.read(txs, address, unblindedValues, state.feeSats) { txid ->
            firstSeenAt.getOrPut(txid) { System.currentTimeMillis() }
        }
        mutable.update { it.copy(activity = activity) }
        val spends = activity.spendTxids.size
        val floor = minOf(spends + 1, ShrincsVaultState.MAX_STATEFUL_LEAVES + 1)
        if (floor > state.nextLeaf && state.cmr.isNotEmpty()) {
            saveNextLeaf(floor, state.cmr, network)
            setState { copy(nextLeaf = floor) }
        }
    }

    // endregion

    // region Moving bitcoin in

    /** Liquid Testnet: asks the faucet for test L-BTC, and waits for it in the vault. */
    fun fundFromFaucet() {
        if (!isLive || state.address.isEmpty()) {
            setState { copy(amountSats = 100_000, stage = ShrincsVaultState.Stage.Protected) }
            return
        }
        task?.cancel()
        setError(null)
        setFundingStatus("Requesting test sats")
        setState { copy(stage = ShrincsVaultState.Stage.Funding) }
        val address = state.address
        task = scope.launch {
            try {
                LiquidEsplora.requestFaucet(address)
                setFundingStatus("Waiting for Liquid mempool")
                repeat(15) {
                    delay(2_000)
                    val utxo = runCatching { LiquidEsplora.utxos(address, LiquidNetwork.Testnet) }.getOrNull()
                        ?.firstOrNull { (it.value ?: 0) > state.feeSats }
                    if (utxo?.value != null) {
                        val value = utxo.value
                        setState {
                            copy(
                                utxo = ShrincsVaultState.FundingUtxo(utxo.txid, utxo.vout, value),
                                amountSats = value,
                                stage = ShrincsVaultState.Stage.Protected,
                            )
                        }
                        setFundingStatus("Moving bitcoin in")
                        return@launch
                    }
                }
                setFundingStatus("Moving bitcoin in")
                setError("Faucet sent coins, still waiting for Liquid Testnet Esplora. Pull to refresh in a moment.")
                setState { copy(stage = ShrincsVaultState.Stage.Empty) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                setFundingStatus("Moving bitcoin in")
                setError(error.message)
                setState { copy(stage = ShrincsVaultState.Stage.Empty) }
            }
        }
    }

    // endregion

    // region Moving bitcoin back

    /**
     * Signs on this phone with the Rust signer, checks it on the BitMachine,
     * and broadcasts at once. Testnet pays the faucet's return address.
     */
    fun signAndMoveBack(reduceMotion: Boolean) {
        if (state.stage != ShrincsVaultState.Stage.Protected) return
        val path = state.activePath
        setError(null)
        // A live vault only ever signs for real. felt's stateless branch is a
        // placeholder, so once the 190 leaves are spent there is nothing to sign with.
        if (isLive) {
            if (path.isStateless) {
                setError("All 190 stateful leaves have been spent. Stateless proving is not yet enabled.")
                return
            }
            if (seed == null || state.utxo == null) {
                setError("No spendable Liquid UTXO found in vault.")
                return
            }
        }
        task?.cancel()
        setStep(ShrincsSigningStep.Preparing)
        setState { copy(stage = ShrincsVaultState.Stage.Signing(path)) }

        val seed = seed
        val utxo = state.utxo
        if (isLive && path is ShrincsPath.Stateful && seed != null && utxo != null) {
            val fee = state.feeSats
            val cmr = state.cmr
            val network = state.network
            val leaf = path.leaf
            task = scope.launch {
                var sent = false
                try {
                    val fundingHex = LiquidEsplora.transactionHex(utxo.txid, network)
                    setStep(ShrincsSigningStep.Grinding)
                    val result = withContext(signerContext) {
                        ShrincsEngine.spend(seed, leaf, fundingHex, utxo.vout, ShrincsVaultState.FAUCET_RETURN_ADDRESS, fee, network)
                    }
                    // Signed and checked here: the picture plays the signature's own digits.
                    setStep(ShrincsSigningStep.Found(result.chainSteps))
                    val foundAt = System.currentTimeMillis()
                    setState {
                        copy(lastSigningMs = result.signingMs, lastPrunedProgramBytes = result.prunedProgramBytes, lastCostMwu = result.costMwu)
                    }
                    // The leaf is spent the moment it signs, before anything is sent: a
                    // one-time leaf must never sign a second, different spend, even if
                    // this broadcast fails and the next try pays somewhere else.
                    val next = minOf(leaf + 1, ShrincsVaultState.MAX_STATEFUL_LEAVES + 1)
                    saveNextLeaf(next, cmr, network)
                    setState { copy(nextLeaf = next) }
                    val broadcastStartedAt = System.currentTimeMillis()
                    val txid = LiquidEsplora.broadcast(result.rawHex, network)
                    sent = true
                    spendStartedAt = System.currentTimeMillis()
                    mutable.update {
                        it.copy(
                            moveTimeline = ShrincsMoveTimeline(txid = txid, broadcastStartedAt = broadcastStartedAt, sentAt = System.currentTimeMillis()),
                            blockstreamCheck = null,
                            blockstreamUnreachable = false,
                            movingSats = (utxo.value - fee).takeIf { amount -> amount > 0 },
                        )
                    }
                    setState { copy(spendTxid = txid, confirmedHeight = null) }

                    // Sent already; the screen says Sending once the picture reaches the key.
                    val hold = (ShrincsUnfold.holdAfterFound(path, reduceMotion) * 1000).toLong()
                    val shown = System.currentTimeMillis() - foundAt
                    if (shown < hold) delay(hold - shown)
                    // The timeline arrives as felt first asks Blockstream about the spend.
                    updateTimeline(txid) { if (lookupStartedAt == null) copy(lookupStartedAt = System.currentTimeMillis()) else this }
                    setState { copy(stage = ShrincsVaultState.Stage.Confirming(path)) }
                    lookUpBlockstream(txid)
                    refreshRecentBlocks(network)

                    repeat(60) {
                        delay(5_000)
                        // Blockstream not reached yet: ask again, so the second step does not wait on a tap.
                        if (snapshot.value.moveTimeline?.let { it.txid == txid && it.seenAt == null } == true) {
                            lookUpBlockstream(txid)
                        }
                        val height = LiquidEsplora.confirmedHeight(txid, network)
                        if (height != null) {
                            noteBlock(height, txid)
                            lookUpBlockstream(txid)
                            refreshRecentBlocks(network)
                            setState { copy(confirmedHeight = height, utxo = null, stage = ShrincsVaultState.Stage.Confirmed(path)) }
                            return@launch
                        }
                        // The next block's countdown runs from the newest one.
                        if (snapshot.value.moveTimeline?.seenAt != null) refreshRecentBlocks(network)
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    // A spend that was sent stays sent: only an unsent one goes back.
                    if (!sent) {
                        setStep(ShrincsSigningStep.Preparing)
                        setState { copy(stage = ShrincsVaultState.Stage.Protected) }
                    }
                    setError(error.message)
                }
            }
            return
        }

        // The catalogue only (a live vault never reaches this): nothing is
        // signed; the steps pass on a made-up clock.
        task = scope.launch {
            delay(if (reduceMotion) 200 else 450)
            setStep(ShrincsSigningStep.Grinding)
            delay(if (path.isStateless) 1_100 else 700)
            setStep(ShrincsSigningStep.Found(if (path.isStateless) emptyList() else ShrincsUnfold.sampleChainSteps))
            delay((ShrincsUnfold.holdAfterFound(path, reduceMotion) * 1000).toLong())
            val txid = ShrincsVaultState.testnetSample.spendTxid ?: ""
            val sentAt = System.currentTimeMillis()
            mutable.update {
                it.copy(
                    sendWait = 3.2,
                    moveTimeline = ShrincsMoveTimeline(txid = txid, broadcastStartedAt = sentAt - 400, sentAt = sentAt, lookupStartedAt = sentAt),
                    blockstreamCheck = null,
                    blockstreamUnreachable = false,
                )
            }
            setState { copy(stage = ShrincsVaultState.Stage.Confirming(path), spendTxid = txid) }
            delay(900)
            val check = BlockstreamEsploraCheck.liveTestnetSample
            mutable.update {
                it.copy(
                    blockstreamCheck = check,
                    moveTimeline = it.moveTimeline?.copy(seenAt = System.currentTimeMillis(), witnessChecks = check.witnessChecks),
                )
            }
            delay(2_300)
            val height = (state.confirmedHeight ?: 2_738_388) + 1
            mutable.update {
                it.copy(moveTimeline = it.moveTimeline?.copy(blockAt = System.currentTimeMillis(), blockHeight = height))
            }
            setState {
                copy(
                    stage = ShrincsVaultState.Stage.Confirmed(path),
                    confirmedHeight = height,
                    nextLeaf = if (path is ShrincsPath.Stateful) minOf(path.leaf + 1, ShrincsVaultState.MAX_STATEFUL_LEAVES + 1) else nextLeaf,
                )
            }
        }
    }

    /**
     * Stops a spend that is not yet signed. Once it is signed it is sent at
     * once, so there is nothing left to stop.
     */
    fun cancelSigning() {
        if (state.stage !is ShrincsVaultState.Stage.Signing || snapshot.value.signingStep.isFound) return
        task?.cancel()
        setStep(ShrincsSigningStep.Preparing)
        setState { copy(stage = ShrincsVaultState.Stage.Protected) }
    }

    fun resetAfterConfirm() {
        task?.cancel()
        setStep(ShrincsSigningStep.Preparing)
        spendStartedAt = null
        mutable.update { it.copy(moveTimeline = null, blockstreamCheck = null, blockstreamUnreachable = false, movingSats = null) }
        if (isLive) {
            setState { copy(stage = ShrincsVaultState.Stage.Empty) }
            scope.launch { refresh() }
        } else {
            setState { copy(stage = ShrincsVaultState.Stage.Protected) }
        }
    }

    fun clearError() = setError(null)

    /**
     * What Blockstream's Liquid Esplora says about the vault's spend for
     * [txid]'s receipt: the spend itself, or the spend that took a deposit
     * back out. Null when there is no spend to check. Throws when Blockstream
     * cannot be reached.
     */
    suspend fun receiptCheck(txid: String): BlockstreamEsploraCheck? {
        val spend = snapshot.value.blockstreamSpendTxid(txid) ?: return null
        if (!isLive) return BlockstreamEsploraCheck.liveTestnetSample
        val network = state.network
        return BlockstreamEsploraCheck.decode(LiquidEsplora.transactionJson(spend, network), expectedCmr = state.cmr, network = network)
    }

    /** Reads Liquid's newest blocks again, for a receipt's block card. */
    suspend fun refreshBlocks() {
        if (isLive) refreshRecentBlocks(state.network)
    }

    // endregion

    // region Blockstream and the move's timeline

    /**
     * Asks Blockstream's Liquid Esplora about the spend [txid] and checks its
     * witness against this vault. The first answer marks the spend seen; a
     * failed request only says so, and the next poll asks again.
     */
    private suspend fun lookUpBlockstream(txid: String) {
        if (!isLive) return
        val network = state.network
        val cmr = state.cmr
        try {
            val text = LiquidEsplora.transactionJson(txid, network)
            val check = BlockstreamEsploraCheck.decode(text, expectedCmr = cmr, network = network)
            mutable.update { snap ->
                if (snap.moveTimeline?.txid != txid) return@update snap
                val timeline = snap.moveTimeline.let { t ->
                    t.copy(seenAt = t.seenAt ?: System.currentTimeMillis(), witnessChecks = check.witnessChecks)
                }
                snap.copy(blockstreamCheck = check, blockstreamUnreachable = false, moveTimeline = timeline)
            }
        } catch (cancel: CancellationException) {
            // A lookup stopped because whatever asked for it went away is not
            // Blockstream being out of reach: leave what was known. (A blocking
            // request is not interrupted; its cancellation lands here.)
            throw cancel
        } catch (error: Exception) {
            mutable.update { if (it.moveTimeline?.txid == txid) it.copy(blockstreamUnreachable = true) else it }
        }
    }

    /** Asks Blockstream about the sent spend again, now, from the card's Look again. */
    fun lookAgain() {
        val txid = state.spendTxid ?: return
        if (!isLive || snapshot.value.isLookingUpBlockstream) return
        scope.launch {
            mutable.update { it.copy(isLookingUpBlockstream = true) }
            try {
                lookUpBlockstream(txid)
            } finally {
                mutable.update { it.copy(isLookingUpBlockstream = false) }
            }
        }
    }

    /**
     * When a step is seen to happen: now, except while a move is being picked
     * up partway through, when what is found already happened.
     */
    private fun stampNow(): Long = resumeStamp ?: System.currentTimeMillis()

    /**
     * Picks up the timeline of a move found partway through, when the vault
     * is confirming a spend it has no timeline for: a new one marked as picked
     * up now, filled in from what Liquid and Blockstream still say. Returns
     * whether it was new.
     */
    private fun resumeTimeline(txid: String, sentAbout: Long): Boolean {
        if (snapshot.value.moveTimeline?.txid == txid) return false
        val now = System.currentTimeMillis()
        val sent = minOf(sentAbout, now)
        mutable.update {
            it.copy(
                moveTimeline = ShrincsMoveTimeline(
                    txid = txid,
                    broadcastStartedAt = sent,
                    sentAt = sent,
                    lookupStartedAt = now,
                    resumedAt = now,
                ),
                blockstreamCheck = it.blockstreamCheck?.takeIf { check -> check.txid == txid },
                blockstreamUnreachable = false,
            )
        }
        resumeStamp = now
        scope.launch { lookUpBlockstream(txid) }
        return true
    }

    private suspend fun refreshRecentBlocks(network: LiquidNetwork) {
        runCatching { LiquidEsplora.recentBlocks(network) }.getOrNull()
            ?.takeIf { it.isNotEmpty() }?.let { blocks -> mutable.update { it.copy(recentBlocks = blocks) } }
    }

    private fun updateTimeline(txid: String, change: ShrincsMoveTimeline.() -> ShrincsMoveTimeline) {
        mutable.update { snap ->
            val timeline = snap.moveTimeline?.takeIf { it.txid == txid } ?: return@update snap
            snap.copy(moveTimeline = timeline.change())
        }
    }

    private fun noteBlock(height: Int, txid: String) {
        updateTimeline(txid) { copy(blockAt = blockAt ?: stampNow(), blockHeight = height) }
    }

    // endregion

    // region The leaf counter

    private fun leafKey(cmr: String, network: LiquidNetwork) =
        "shrincs.nextLeaf.${if (network == LiquidNetwork.Mainnet) "mainnet" else "testnet"}.$cmr"

    private fun loadNextLeaf(cmr: String, network: LiquidNetwork): Int =
        prefs?.getInt(leafKey(cmr, network), 0)?.takeIf { it > 0 } ?: 1

    private fun saveNextLeaf(leaf: Int, cmr: String, network: LiquidNetwork) {
        // Written at once: a leaf must never be used twice, even if the app dies next.
        prefs?.edit()?.putInt(leafKey(cmr, network), leaf)?.commit()
    }

    // endregion

    private companion object {
        /** How long to leave between looks while bitcoin is moving into or out of the vault. */
        const val WATCH_INTERVAL_MS = 20_000L
    }
}
