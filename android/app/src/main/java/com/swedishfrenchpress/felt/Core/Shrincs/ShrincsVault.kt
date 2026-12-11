package com.swedishfrenchpress.felt.Core.Shrincs

import android.content.SharedPreferences
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.Shrincs.SideSwapPegs.notingNotPaid
import com.swedishfrenchpress.felt.Core.Shrincs.SideSwapPegs.notingPaying
import com.swedishfrenchpress.felt.Core.Shrincs.SideSwapPegs.notingPayout
import com.swedishfrenchpress.felt.Core.WalletManager
import com.swedishfrenchpress.felt.Core.Vault.VaultStatus
import com.swedishfrenchpress.felt.Models.Chain.ChainBlock
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction
import com.swedishfrenchpress.felt.ui.vault.ShrincsUnfold
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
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
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.util.Locale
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
    /**
     * The vault's confidential staging address, which SideSwap's peg-in pays:
     * L-BTC that lands there is unblinded and swept into [address].
     */
    val stagingAddress: String = "",
    /** The staging address's unconfidential form, for Esplora's lookups. */
    val stagingUnconfidentialAddress: String = "",
    val utxo: FundingUtxo? = null,
    val spendTxid: String? = null,
    val confirmedHeight: Int? = null,
    /** Mainnet: SideSwap's payout to the Bitcoin wallet, once it has paid. */
    val btcPayoutTxid: String? = null,
    /** Mainnet: what SideSwap paid the Bitcoin wallet, once it has. */
    val btcPayoutSats: Long? = null,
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

    /** On Liquid mainnet, holding real L-BTC, and moved in and out through SideSwap. */
    val isMainnet: Boolean get() = network == LiquidNetwork.Mainnet

    val statefulExhausted: Boolean get() = nextLeaf > MAX_STATEFUL_LEAVES

    val activePath: ShrincsPath
        get() = when {
            // A lost leaf counter is a testnet demonstration only.
            isMainnet -> if (statefulExhausted) ShrincsPath.StatelessFallback else ShrincsPath.Stateful(nextLeaf)
            stateLost || statefulExhausted -> ShrincsPath.StatelessFallback
            else -> ShrincsPath.Stateful(nextLeaf)
        }

    /**
     * The path of a spend already sent: the one its stage names, or, when the
     * app opens with such a spend under way, the leaf before the next unused
     * one. Its leaf was marked spent when it signed, so [activePath] already
     * names the next.
     */
    val sentSpendPath: ShrincsPath
        get() = when (stage) {
            is Stage.Signing -> stage.path
            is Stage.Confirming -> stage.path
            is Stage.Confirmed -> stage.path
            else -> if (nextLeaf > 1) ShrincsPath.Stateful(minOf(nextLeaf - 1, MAX_STATEFUL_LEAVES)) else activePath
        }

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

        /** A mainnet vault for the catalogue: the same contract on Liquid, its own made-up address. */
        val mainnetSample = testnetSample.copy(
            network = LiquidNetwork.Mainnet,
            amountSats = 48_500,
            feeSats = MAINNET_FEE_SATS,
            address = "ex1pyphlnkuzm23uf6aam2fl3qu0hwqf4a7nrnpd9ma78qp8ntc2rzxsqx7kfy",
            confirmedHeight = 3_412_880,
        )

        val loadingInitial = ShrincsVaultState(stage = Stage.Loading, amountSats = 0, feeSats = TESTNET_FEE_SATS, nextLeaf = 1)

        /** Liquid mainnet's fee for a vault spend: about 0.16 sat/vB for its 9,100 or so vB. */
        const val MAINNET_FEE_SATS = 1_500L

        /** Liquid's fee for sweeping the staging address into the vault. */
        const val STAGING_SWEEP_FEE_SATS = 300L

        const val TESTNET_FEE_SATS = 5_000L

        /**
         * The least that moves in on mainnet, so every deposit stays above
         * SideSwap's peg-out minimum after the peg-in's and Liquid's fees.
         */
        const val MAINNET_MINIMUM_MOVE_IN_SATS = 30_000L

        /** SideSwap's least peg-out on mainnet (its `min_peg_out_amount`). */
        const val MAINNET_MINIMUM_PEG_OUT_SATS = 25_000L

        const val TESTNET_MINIMUM_MOVE_IN_SATS = 10_000L

        fun feeSats(network: LiquidNetwork): Long =
            if (network == LiquidNetwork.Mainnet) MAINNET_FEE_SATS else TESTNET_FEE_SATS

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
    /** How long the sent spend's block usually takes, for the step ring: a minute, or the catalogue's made-up clock. */
    val sendWait: Double = 60.0,
    /** Which step a sent spend is on, for the ring over the picture's words; null before one is sent. */
    val sendProgress: ShrincsSendProgress? = null,
    /** When bitcoin started moving into or out of the vault, while it is; null otherwise. */
    val movingSinceMillis: Long? = null,
    /** Mainnet: when the wallet's payment to SideSwap for a move in was first seen. */
    val fundingStartedAtMillis: Long? = null,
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
     * bitcoin is on its way until Liquid confirms it, and on mainnet until
     * SideSwap pays it out.
     */
    val movingSats: Long? = null,
    /** The vault's deposits and spends, for Home's Recent activity, History and their receipts. */
    val activity: ShrincsActivity = ShrincsActivity(),
    /** Mainnet: SideSwap's open peg-in (bitcoin into the vault), kept across restarts. */
    val activePegIn: SideSwapClient.PegOrder? = null,
    /** Mainnet: SideSwap's open peg-out (back to the wallet), kept across restarts. */
    val activePegOut: SideSwapClient.PegOrder? = null,
    /** Every peg-in address made for this vault, so Send names it the vault. */
    val pegInAddresses: Set<String> = emptySet(),
    /** Mainnet: a peg-in order is being asked of SideSwap before Send opens on its address. */
    val isPreparingMoveIn: Boolean = false,
    /** Mainnet: what SideSwap last said about the peg-out. */
    val pegOutStatusText: String? = null,
    /**
     * Liquid has answered about the vault since it opened, so its stage is
     * what Liquid says. False while it opens, and when Blockstream could not
     * be reached on the way in, when the vault shows empty without knowing.
     */
    val isRead: Boolean = false,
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

    val isMainnet: Boolean get() = state.isMainnet

    /** The least that moves in: SideSwap's minimum and its fees on mainnet. */
    val minimumMoveInSats: Long
        get() = if (isMainnet) ShrincsVaultState.MAINNET_MINIMUM_MOVE_IN_SATS else ShrincsVaultState.TESTNET_MINIMUM_MOVE_IN_SATS

    /**
     * A move out is still with SideSwap: its order lives only on this phone,
     * so deleting the wallet or restoring another loses track of it.
     */
    val hasOpenPegOut: Boolean get() = activePegOut?.spendTxid != null

    /** The vault holds coins, or they are on their way in or out. */
    val hasActiveVault: Boolean
        get() = when (state.stage) {
            ShrincsVaultState.Stage.Funding, ShrincsVaultState.Stage.Protected,
            is ShrincsVaultState.Stage.Signing, is ShrincsVaultState.Stage.Confirming -> true
            else -> false
        }

    /** A SideSwap peg-in address made for this vault: Send names it the vault. */
    fun isPegInAddress(address: String): Boolean = activePegIn?.pegAddress == address || address in pegInAddresses

    /**
     * What stops a payment into the vault through SideSwap, for the line
     * under Send's amount: it takes one move in at a time, and at least the
     * minimum. Null for anyone else.
     */
    fun sendNote(address: String?, amountSats: Long, formatSats: (Long) -> String): String? {
        if (address == null || !isPegInAddress(address)) return null
        if (hasActiveVault) return ALREADY_HOLDS
        if (amountSats <= 0L || amountSats >= minimumMoveInSats) return null
        return "The vault takes ${formatSats(minimumMoveInSats)} or more"
    }

    /** Whether Send may pay [amountSats] to [address] as far as this vault is concerned. */
    fun allowsPayment(address: String?, amountSats: Long): Boolean {
        if (address == null || !isPegInAddress(address)) return true
        return state.stage == ShrincsVaultState.Stage.Empty && amountSats >= minimumMoveInSats
    }

    /** SideSwap's order for the spend [txid]: kept with its timeline, or the open one. */
    fun sideSwapOrderId(txid: String): String? =
        moveTimeline?.takeIf { it.txid == txid }?.sideSwapOrderId
            ?: activePegOut?.takeIf { it.spendTxid == txid }?.orderId

    /** The amount the vault screen shows: while bitcoin moves back out, what is moving, not the empty vault it left. */
    val shownSats: Long
        get() = when (state.stage) {
            is ShrincsVaultState.Stage.Confirming, is ShrincsVaultState.Stage.Confirmed ->
                movingSats?.takeIf { it > 0 } ?: state.amountSats
            else -> state.amountSats
        }

    /** What is on its way in: the deposit once seen, or what SideSwap's order expects. */
    val comingInSats: Long
        get() = if (state.amountSats > 0) state.amountSats else activePegIn?.expectedAmountSats ?: 0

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
                        id = activePegIn?.orderId ?: state.utxo?.txid ?: "liquid-funding",
                        sentAtMillis = fundingStartedAtMillis ?: since,
                        fee = 0,
                        // SideSwap waits for Bitcoin's blocks before it sends L-BTC.
                        usualWaitMillis = if (isMainnet) 20 * 60_000L else 20_000L,
                    ),
                    amount = comingInSats,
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
                        // A move picked up after a restart started when its order did.
                        sentAtMillis = listOfNotNull(movingSinceMillis, activePegOut?.createdAtMillis).minOrNull() ?: since,
                        fee = state.feeSats,
                        usualWaitMillis = if (isMainnet) 120_000L else 60_000L,
                    ),
                    spendId = state.spendTxid,
                    // What is moving, not the empty vault it left.
                    amount = shownSats,
                    fee = state.feeSats,
                    address = state.address,
                )
            }
        }

    companion object {
        const val ALREADY_HOLDS = "The vault already holds bitcoin"
    }
}

/**
 * What the Liquid vault needs of the Bitcoin wallet on mainnet: an address of
 * its own for SideSwap to pay back to, a sync once SideSwap has paid, and the
 * wallet's payment to SideSwap for a move in.
 */
interface ShrincsWalletLink {
    /** A fresh address of the wallet's own, kept from Receive, for SideSwap's payout. */
    suspend fun moveBackAddress(): String

    /** Keeps [address] from Receive again after a restart, while SideSwap still owes it. */
    suspend fun keepAddress(address: String)

    /** Looks for SideSwap's payout now. */
    suspend fun sync()

    /** The wallet's payment to [address], if it has sent one. */
    fun paymentTo(address: String): WalletTransaction?
}

private class WalletManagerLink(private val wallet: WalletManager) : ShrincsWalletLink {
    override suspend fun moveBackAddress(): String = wallet.reserveVaultReceiveAddress().address

    override suspend fun keepAddress(address: String) = wallet.markVaultReceiveAddressUsed(address)

    override suspend fun sync() = wallet.sync()

    override fun paymentTo(address: String): WalletTransaction? =
        wallet.state.value.transactions.firstOrNull { it.type == TransactionType.Outgoing && it.address == address }
}

/**
 * The Liquid SHRINCS vault (iOS `ShrincsVaultController`): the Rust signer,
 * Blockstream's Liquid Esplora, and the network the wallet is on. A wallet on
 * Bitcoin puts the vault on Liquid mainnet, where bitcoin moves in and back
 * through SideSwap's peg-in and peg-out; a wallet on Signet or Regtest puts
 * it on Liquid Testnet, funded from the faucet.
 *
 * Not live ([isLive] false), it plays the catalogue's made-up spend: nothing
 * is signed or sent, and the digits shown are a real signature's made elsewhere.
 */
class ShrincsVaultController(
    initial: ShrincsVaultState = ShrincsVaultState.loadingInitial,
    val isLive: Boolean = true,
    signingStep: ShrincsSigningStep = ShrincsSigningStep.Preparing,
    /** Where the next unused leaf, SideSwap's open orders and the moves' timelines are kept, per vault. Never reuse a leaf. */
    private val prefs: SharedPreferences? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    /** Where the Rust signer runs: it blocks while it works. */
    private val signerContext: CoroutineContext = Dispatchers.Default,
    /** Liquid itself: Blockstream's Esplora. */
    private val chain: LiquidChain = LiquidEsplora,
    /** SideSwap, on mainnet. */
    private val sideSwap: SideSwapApi = SideSwapClient(),
    /** The SHRINCS signer. */
    private val core: ShrincsCore = ShrincsEngine,
    /** Waits between looks at a move under way. */
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {
    private val mutable = MutableStateFlow(ShrincsVaultSnapshot(state = initial, signingStep = signingStep))
    val snapshot: StateFlow<ShrincsVaultSnapshot> = mutable.asStateFlow()

    private val state: ShrincsVaultState get() = mutable.value.state

    private var seed: ByteArray? = null
    private var attachedNetwork: LiquidNetwork? = null
    private var walletLink: ShrincsWalletLink? = null
    private var following: Job? = null
    private var task: Job? = null
    private var watching: Job? = null

    /**
     * Follows an open peg-out the spend's own task is not following: one
     * found after a restart, or one the spend's task was stopped on. It asks
     * SideSwap until the peg-out ends, wherever the app is showing.
     */
    private var pegOutWatch: Job? = null

    /** True while the spend's own task is following the move it sent. */
    private var isFollowingSpend = false
    private var isConfiguring = false
    private var isRefreshing = false

    /** Ends when the read under way ends. See [refreshAfterAnyUnderWay]. */
    private var readUnderWay: CompletableDeferred<Unit>? = null
    private var isSweepingStaging = false
    private val unblindedValues = HashMap<String, Long>()
    /** When each payment not yet in a block was first seen, so its row keeps one time. */
    private val firstSeenAt = HashMap<String, Long>()
    private val sweptStagingOutpoints = HashSet<String>()

    /** Older staging sweeps already replaced, so each is replaced once. */
    private val replacedStuckSweepTxids = HashSet<String>()

    /**
     * The vault address's history as last read, with the address it was read
     * for, so a payout can settle its row at once without asking Liquid again.
     */
    private var lastHistory: Pair<String, List<LiquidEsplora.AddressTx>>? = null

    /** When the sent spend was broadcast, for a timeline picked up partway. */
    private var spendStartedAt: Long? = null

    /** While a move found partway through is being picked up: the time its already-done steps are stamped with. */
    private var resumeStamp: Long? = null

    /** Every move's timeline by its spend, kept so a move followed across a restart keeps its times and its order. */
    private val timelinesByTxid: MutableMap<String, ShrincsMoveTimeline> = loadTimelines()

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

    /**
     * Follows the wallet: Liquid mainnet for a wallet on Bitcoin, Liquid
     * Testnet for any test network, nothing without words.
     */
    fun attach(wallet: WalletManager) {
        if (!isLive || following != null) return
        walletLink = WalletManagerLink(wallet)
        followed = this
        following = scope.launch {
            // A move in on mainnet is the wallet's own payment to SideSwap:
            // look again as soon as the wallet sees one.
            launch {
                wallet.state
                    .map { it.transactions }
                    .distinctUntilChanged()
                    .collect {
                        val pegIn = snapshot.value.activePegIn ?: return@collect
                        if (state.stage == ShrincsVaultState.Stage.Empty && walletLink?.paymentTo(pegIn.pegAddress) != null) refresh()
                    }
            }
            wallet.state
                .map { Triple(it.network, it.needsOnboarding, it.isInitialized) }
                .distinctUntilChanged()
                .collect { (network, needsOnboarding, initialized) ->
                    if (!initialized) return@collect
                    val words = if (needsOnboarding) null else withContext(Dispatchers.IO) { wallet.backupMnemonic() }
                    if (words == null) {
                        disconnect()
                    } else {
                        open(words, if (network == BitcoinNetwork.Bitcoin) LiquidNetwork.Mainnet else LiquidNetwork.Testnet)
                    }
                }
        }
    }

    /** Links the wallet without following it: for tests that answer for the wallet. */
    internal fun link(wallet: ShrincsWalletLink) {
        walletLink = wallet
    }

    private fun disconnect() {
        task?.cancel()
        pegOutWatch?.cancel()
        pegOutWatch = null
        seed = null
        attachedNetwork = null
        mutable.value = ShrincsVaultSnapshot(state = ShrincsVaultState.loadingInitial.copy(stage = ShrincsVaultState.Stage.Empty))
    }

    /** Opens the vault of [mnemonic]'s words on [network], and reads it. */
    internal suspend fun open(mnemonic: String, network: LiquidNetwork) {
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
        lastHistory = null
        task?.cancel()
        pegOutWatch?.cancel()
        pegOutWatch = null
        isConfiguring = true
        try {
            mutable.value = ShrincsVaultSnapshot(
                state = ShrincsVaultState(
                    network = network,
                    stage = ShrincsVaultState.Stage.Loading,
                    amountSats = 0,
                    feeSats = ShrincsVaultState.feeSats(network),
                    nextLeaf = 1,
                ),
            )
            if (!core.isAvailable) {
                setError("The SHRINCS signer is not in this build.")
                setState { copy(stage = ShrincsVaultState.Stage.Empty) }
                return
            }
            val info = withContext(signerContext) { core.vaultInfo(derived, network) }
            if (!seed.contentEquals(derived) || attachedNetwork != network) return
            load(info, network)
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

    /** The vault's addresses, its leaf counter and any SideSwap order still open, as kept on this phone. */
    private suspend fun load(info: ShrincsVaultInfo, network: LiquidNetwork) {
        // A peg-in kept for an address that is not this vault's staging
        // address is dropped, so it never blocks a new one.
        val pegIn = loadOrder(pegInKey(info.cmr, network))
        val keptPegIn = pegIn?.takeIf { it.receiveAddress == info.stagingAddress }
        if (pegIn != null && keptPegIn == null) prefs?.edit()?.remove(pegInKey(info.cmr, network))?.apply()
        val pegOut = loadOrder(pegOutKey(info.cmr, network))
        setState {
            copy(
                cmr = info.cmr,
                address = info.address,
                stagingAddress = info.stagingAddress,
                stagingUnconfidentialAddress = info.stagingUnconfidentialAddress,
                nextLeaf = loadNextLeaf(info.cmr, network),
                spendTxid = pegOut?.spendTxid ?: spendTxid,
            )
        }
        mutable.update {
            it.copy(activePegIn = keptPegIn, activePegOut = pegOut, pegInAddresses = loadPegInAddresses(info.cmr, network))
        }
        // SideSwap still owes the wallet: keep its address from Receive.
        pegOut?.takeIf { it.spendTxid != null }?.let { order ->
            runCatching { walletLink?.keepAddress(order.receiveAddress) }
        }
    }

    // endregion

    // region Watching the network

    /** True while bitcoin is on its way into or out of the vault, or SideSwap holds an open order. */
    val isWaitingOnNetwork: Boolean
        get() = state.stage == ShrincsVaultState.Stage.Funding ||
            state.stage is ShrincsVaultState.Stage.Confirming ||
            snapshot.value.activePegIn != null ||
            snapshot.value.activePegOut != null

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

    /** Reads the vault from Blockstream's Liquid Esplora, and on mainnet any open SideSwap order. */
    suspend fun refresh() {
        if (!isLive || state.address.isEmpty() || isRefreshing) return
        isRefreshing = true
        val read = CompletableDeferred<Unit>().also { readUnderWay = it }
        val address = state.address
        // Liquid answered about the vault's coins: what this read makes of
        // them is the vault's stage. Said once the read is over, so the stage
        // it gives is in place first.
        var answered = false
        try {
            val network = state.network
            val utxos = chain.utxos(address, network)
            answered = true
            runCatching { chain.recentBlocks(network) }.getOrNull()
                ?.takeIf { it.isNotEmpty() }
                ?.let { blocks -> mutable.update { it.copy(recentBlocks = blocks) } }
            val history = runCatching { chain.addressTransactions(address, network) }.getOrNull()
            val staging = state.stagingUnconfidentialAddress
            val stagingUtxos = if (staging.isEmpty()) emptyList() else runCatching { chain.utxos(staging, network) }.getOrDefault(emptyList())
            val stagingTxs =
                if (staging.isEmpty()) emptyList() else runCatching { chain.addressTransactions(staging, network) }.getOrDefault(emptyList())
            setError(null)

            // An older build's staging sweep that Liquid will not mine is
            // replaced with one that it will.
            if (stagingTxs.isNotEmpty() && replaceStuckLegacySweepIfNeeded(stagingTxs, history.orEmpty(), staging, network)) return

            history?.let { readHistory(it, address, network) }

            // L-BTC that arrived at the staging address (SideSwap's peg-in) is
            // unblinded and swept into the vault.
            if (stagingUtxos.isNotEmpty() && sweepStagingIfNeeded(stagingUtxos, network)) return

            val spendable = utxos.mapNotNull { utxo ->
                val value = utxo.value ?: resolveValue(utxo.txid, utxo.vout, network)
                value?.takeIf { it > state.feeSats }?.let { ShrincsVaultState.FundingUtxo(utxo.txid, utxo.vout, it) }
            }.maxByOrNull { it.value }

            if (spendable != null) {
                setState {
                    val keep = stage is ShrincsVaultState.Stage.Confirming || stage is ShrincsVaultState.Stage.Signing
                    copy(utxo = spendable, amountSats = spendable.value, stage = if (keep) stage else ShrincsVaultState.Stage.Protected)
                }
                // A peg-in in flight has landed.
                if (snapshot.value.activePegIn != null) clearActivePegIn()
            } else if (state.stage is ShrincsVaultState.Stage.Signing) {
                // A signed spend is sent at once, so its coin leaves the list
                // while the picture still plays to the key. The spend's own
                // task moves the vault on; reading it as empty here would drop it.
            } else {
                setState { copy(utxo = null) }
                if (network == LiquidNetwork.Mainnet) syncMainnetOrdersWhenVaultEmpty() else syncTestnetWhenVaultEmpty(network)
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            setError("Couldn't reach Blockstream ${state.networkLabel} Esplora: ${error.message}")
            if (state.stage == ShrincsVaultState.Stage.Loading) setState { copy(stage = ShrincsVaultState.Stage.Empty) }
        } finally {
            isRefreshing = false
            if (answered) mutable.update { if (it.state.address == address && !it.isRead) it.copy(isRead = true) else it }
            read.complete(Unit)
        }
    }

    /**
     * Reads the vault once any read under way has ended, so whoever asks
     * ends knowing what that read found as well as what Liquid says now. For
     * the background look, which can end with felt's process: [refresh]
     * leaves a read under way to finish by itself.
     */
    suspend fun refreshAfterAnyUnderWay() {
        while (isRefreshing) readUnderWay?.await() ?: break
        refresh()
    }

    private suspend fun syncTestnetWhenVaultEmpty(network: LiquidNetwork) {
        when (val stage = state.stage) {
            is ShrincsVaultState.Stage.Confirming -> state.spendTxid?.let { txid ->
                resumeTimeline(txid, swap = false, sentAbout = spendStartedAt ?: System.currentTimeMillis())
                try {
                    chain.confirmedHeight(txid, network)?.let { height ->
                        noteBlock(height, txid)
                        setState { copy(confirmedHeight = height, stage = ShrincsVaultState.Stage.Confirmed(stage.path)) }
                        lookUpBlockstream(txid)
                    }
                } finally {
                    resumeStamp = null
                }
            }
            // Kept until the screen is left; and the faucet's own task waits for its coins.
            is ShrincsVaultState.Stage.Confirmed, ShrincsVaultState.Stage.Funding -> Unit
            else -> setState { copy(amountSats = 0, stage = ShrincsVaultState.Stage.Empty) }
        }
    }

    /**
     * The vault holds nothing on Liquid mainnet: a move out still with
     * SideSwap, a move in on its way to it, or truly empty.
     */
    private suspend fun syncMainnetOrdersWhenVaultEmpty() {
        val pegOut = snapshot.value.activePegOut
        if (pegOut != null) {
            val path = state.sentSpendPath
            try {
                val spendTxid = pegOut.spendTxid
                if (spendTxid != null) {
                    setState { copy(spendTxid = spendTxid) }
                    resumeTimeline(spendTxid, swap = true, sentAbout = pegOut.createdAtMillis, orderId = pegOut.orderId)
                    if (snapshot.value.movingSats == null) {
                        pegOut.expectedAmountSats?.takeIf { it > 0 }?.let { expected -> mutable.update { it.copy(movingSats = expected) } }
                    }
                    runCatching { chain.confirmedHeight(spendTxid, LiquidNetwork.Mainnet) }.getOrNull()?.let { height ->
                        setState { copy(confirmedHeight = height) }
                        noteBlock(height, spendTxid)
                    }
                }
                // Whatever SideSwap says, or if it cannot be reached, the order
                // is followed until it ends: not only while a screen is open.
                val entry = runCatching { sideSwap.pegStatus(pegOut.orderId, isPegIn = false) }.getOrNull()?.list?.firstOrNull()
                if (entry != null) {
                    if (applyPegOut(entry, pegOut, path)) return
                    if (state.stage !is ShrincsVaultState.Stage.Confirmed) setState { copy(stage = ShrincsVaultState.Stage.Confirming(path)) }
                    return
                }
                if (state.stage is ShrincsVaultState.Stage.Confirming) return
                if (pegOut.spendTxid != null) {
                    setState { copy(stage = ShrincsVaultState.Stage.Confirming(path)) }
                    mutable.update {
                        it.copy(
                            pegOutStatusText = it.pegOutStatusText ?: "Confirming on Liquid",
                            sendProgress = it.sendProgress?.takeIf { progress -> progress.swap }
                                ?: ShrincsSendProgress(count = 3, stepStartedAt = spendStartedAt, swap = true),
                        )
                    }
                    return
                }
            } finally {
                resumeStamp = null
                keepWatchingOpenPegOut()
            }
        }

        val pegIn = snapshot.value.activePegIn
        if (pegIn != null) {
            val local = walletLink?.paymentTo(pegIn.pegAddress)
            val remote = runCatching { sideSwap.pegStatus(pegIn.orderId, isPegIn = true) }.getOrNull()?.list?.firstOrNull()
            if (local != null || remote != null) {
                val amount = remote?.amount ?: local?.amount ?: pegIn.expectedAmountSats ?: 0
                val text = when {
                    remote != null -> SideSwapPegs.describePegIn(remote)
                    local?.isPending == false -> "Confirming on Bitcoin (1/2)"
                    else -> "Confirming on Bitcoin (0/2)"
                }
                mutable.update {
                    it.copy(
                        fundingStatusText = text,
                        fundingStartedAtMillis = it.fundingStartedAtMillis ?: local?.dateEpochMillis ?: pegIn.createdAtMillis,
                    )
                }
                setState { copy(amountSats = amount, stage = ShrincsVaultState.Stage.Funding) }
                return
            }
        }

        // Kept until the screen is left.
        if (state.stage !is ShrincsVaultState.Stage.Confirmed) setState { copy(amountSats = 0, stage = ShrincsVaultState.Stage.Empty) }
    }

    /**
     * Unblinds L-BTC that arrived at the vault's confidential staging address
     * (SideSwap's peg-in pays there) and sweeps it into the vault. Returns
     * whether it swept.
     */
    private suspend fun sweepStagingIfNeeded(stagingUtxos: List<LiquidEsplora.Utxo>, network: LiquidNetwork): Boolean {
        if (isSweepingStaging) return false
        val seed = seed ?: return false
        val candidate = stagingUtxos.firstOrNull { "${it.txid}:${it.vout}" !in sweptStagingOutpoints } ?: return false
        val outpoint = "${candidate.txid}:${candidate.vout}"
        isSweepingStaging = true
        try {
            setFundingStatus("Locking into the vault")
            val fundingHex = chain.transactionHex(candidate.txid, network)
            val sweep = withContext(signerContext) {
                core.sweepStaging(seed, fundingHex, candidate.vout, ShrincsVaultState.STAGING_SWEEP_FEE_SATS, network)
            }
            val txid = chain.broadcast(sweep.rawHex, network)
            sweptStagingOutpoints += outpoint
            unblindedValues["$txid:0"] = sweep.amountOut
            setState {
                copy(
                    utxo = ShrincsVaultState.FundingUtxo(txid, 0, sweep.amountOut),
                    amountSats = sweep.amountOut,
                    stage = ShrincsVaultState.Stage.Protected,
                )
            }
            if (snapshot.value.activePegIn?.receiveAddress == state.stagingAddress) clearActivePegIn()
            setFundingStatus("Moving bitcoin in")
            runCatching { chain.addressTransactions(state.address, network) }.getOrNull()?.let { readHistory(it, state.address, network) }
            return true
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            val message = error.message.orEmpty()
            // Not L-BTC, or too little to pay the sweep's fee: never asked again.
            if ("not L-BTC" in message || "cover sweep fee" in message) {
                sweptStagingOutpoints += outpoint
            } else {
                setError("Couldn't lock staged L-BTC into vault: $message")
            }
            return false
        } finally {
            isSweepingStaging = false
        }
    }

    /**
     * Replaces a staging sweep from an older build that sits unconfirmed: it
     * carried a confidential `OP_RETURN` balancer, which Liquid mainnet's
     * functionaries skip, so it would never be mined. The staging coin is
     * swept again, paying more than the stuck sweep and every spend built on
     * it together (RBF). Those spends leave with it, so a spend of the vault
     * that depended on it, and its SideSwap order, are cleared, and the vault
     * holds the new sweep's coin (iOS `replaceStuckLegacySweepIfNeeded`).
     * Returns whether it replaced one.
     */
    private suspend fun replaceStuckLegacySweepIfNeeded(
        stagingTxs: List<LiquidEsplora.AddressTx>,
        vaultTxs: List<LiquidEsplora.AddressTx>,
        stagingAddress: String,
        network: LiquidNetwork,
    ): Boolean {
        if (isSweepingStaging) return false
        val seed = seed ?: return false
        // A spend being signed now pays from the stuck sweep's coin: let it be
        // sent first, so the replacement clears it with the rest.
        if (state.stage is ShrincsVaultState.Stage.Signing) return false
        val stuck = stagingTxs.firstOrNull { tx ->
            !tx.status.confirmed &&
                tx.txid !in replacedStuckSweepTxids &&
                tx.vin.any { it.prevout?.address == stagingAddress } &&
                tx.vout.any { it.type == "op_return" && it.value == null }
        } ?: return false
        val parent = stuck.vin.first { it.prevout?.address == stagingAddress }
        val parentTxid = parent.txid ?: return false
        val parentVout = parent.vout ?: return false
        isSweepingStaging = true
        try {
            // The vault's unconfirmed spends of the stuck sweep go with it.
            val children = vaultTxs.filter { tx -> !tx.status.confirmed && tx.vin.any { it.txid == stuck.txid } }
            val childFees = children.sumOf { it.fee ?: ShrincsVaultState.MAINNET_FEE_SATS }
            val packageFee = (stuck.fee ?: ShrincsVaultState.STAGING_SWEEP_FEE_SATS) + childFees
            val replacementFee = packageFee + REPLACEMENT_FEE_BUMP_SATS
            val fundingHex = chain.transactionHex(parentTxid, network)
            val sweep = withContext(signerContext) {
                core.sweepStaging(seed, fundingHex, parentVout, replacementFee, network)
            }
            val txid = chain.broadcast(sweep.rawHex, network)
            replacedStuckSweepTxids += stuck.txid
            unblindedValues["$txid:0"] = sweep.amountOut

            val evicted = children.mapTo(HashSet()) { it.txid }
            if (state.spendTxid in evicted) {
                // The move it was following no longer exists.
                if (isFollowingSpend) task?.cancel()
                setState { copy(spendTxid = null, confirmedHeight = null, btcPayoutTxid = null, btcPayoutSats = null) }
                mutable.update { it.copy(pegOutStatusText = null, sendProgress = null, blockstreamCheck = null) }
            }
            if (snapshot.value.activePegOut?.spendTxid?.let { it in evicted } == true) clearActivePegOut()

            setState {
                copy(
                    utxo = ShrincsVaultState.FundingUtxo(txid, 0, sweep.amountOut),
                    amountSats = sweep.amountOut,
                    stage = ShrincsVaultState.Stage.Protected,
                )
            }
            runCatching { chain.addressTransactions(state.address, network) }.getOrNull()?.let { readHistory(it, state.address, network) }
            return true
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            setError("Couldn't replace stuck sweep: ${error.message}")
            return false
        } finally {
            isSweepingStaging = false
        }
    }

    private suspend fun resolveValue(txid: String, vout: Int, network: LiquidNetwork): Long? {
        val key = "$txid:$vout"
        unblindedValues[key]?.let { return it }
        val seed = seed ?: return null
        val hex = runCatching { chain.transactionHex(txid, network) }.getOrNull() ?: return null
        val result = runCatching {
            withContext(signerContext) { core.unblindOutput(seed, hex, vout, network) }
        }.getOrNull() ?: return null
        if (!result.isLbtc) return null
        unblindedValues[key] = result.value
        return result.value
    }

    /**
     * Unblinds the amounts Liquid hides in the vault's history, a deposit's
     * output to the vault and the coin each spend took from it, then lists
     * it (iOS `unblindMissingVaultOutputs`). A confidential sweep's deposit
     * would otherwise drop out of History, and a spend of it would show 0.
     * A value, once read, is kept and never asked for again.
     */
    private suspend fun readHistory(txs: List<LiquidEsplora.AddressTx>, address: String, network: LiquidNetwork) {
        for (tx in txs) {
            tx.vout.forEachIndexed { index, out ->
                if (out.address == address && out.value == null) resolveValue(tx.txid, index, network)
            }
            for (input in tx.vin) {
                val prevout = input.prevout ?: continue
                val prevTxid = input.txid ?: continue
                val prevVout = input.vout ?: continue
                if (prevout.address == address && prevout.value == null) resolveValue(prevTxid, prevVout, network)
            }
        }
        applyHistory(txs, address, network)
    }

    /**
     * Lists the vault's payments for Home and History. A move out that
     * SideSwap has not yet paid out stays pending (iOS `awaitingPayout`).
     * Never reuses a leaf: if the chain shows more spends than were counted
     * here, the counter moves on.
     */
    private fun applyHistory(txs: List<LiquidEsplora.AddressTx>, address: String, network: LiquidNetwork) {
        lastHistory = address to txs
        val awaitingPayout = snapshot.value.activePegOut?.spendTxid?.takeIf { state.btcPayoutTxid == null }
        val activity = ShrincsActivity.read(txs, address, unblindedValues, state.feeSats, awaitingPayout) { txid ->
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

    /**
     * Mainnet: asks SideSwap for a peg-in order paying the vault's staging
     * address (or reuses the open one), and gives [deliver] the Bitcoin
     * address to pay. Moving in is then an ordinary payment on the Send tab.
     */
    fun moveIn(deliver: (String) -> Unit) {
        scope.launch { prepareMainnetMoveInAddress()?.let(deliver) }
    }

    /** The Bitcoin address that moves bitcoin into the vault through SideSwap, or null if SideSwap could not make one. */
    suspend fun prepareMainnetMoveInAddress(): String? {
        if (!isLive || !state.isMainnet || state.stagingAddress.isEmpty() || snapshot.value.isPreparingMoveIn) return null
        snapshot.value.activePegIn?.takeIf { it.receiveAddress == state.stagingAddress }?.let { return it.pegAddress }
        setError(null)
        mutable.update { it.copy(isPreparingMoveIn = true) }
        return try {
            val order = sideSwap.createPegIn(state.stagingAddress)
            val addresses = snapshot.value.pegInAddresses + order.pegAddress
            mutable.update { it.copy(activePegIn = order, pegInAddresses = addresses) }
            saveOrder(order, pegInKey(state.cmr, LiquidNetwork.Mainnet))
            savePegInAddresses(addresses, state.cmr, LiquidNetwork.Mainnet)
            order.pegAddress
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            setError(error.message)
            null
        } finally {
            mutable.update { it.copy(isPreparingMoveIn = false) }
        }
    }

    /** Liquid Testnet: asks the faucet for test L-BTC, and waits for it in the vault. */
    fun fundFromFaucet() {
        if (!isLive || state.address.isEmpty()) {
            setState { copy(amountSats = 100_000, stage = ShrincsVaultState.Stage.Protected) }
            return
        }
        if (state.isMainnet) return
        task?.cancel()
        setError(null)
        setFundingStatus("Requesting test sats")
        setState { copy(stage = ShrincsVaultState.Stage.Funding) }
        val address = state.address
        task = scope.launch {
            try {
                chain.requestFaucet(address)
                setFundingStatus("Waiting for Liquid mempool")
                repeat(15) {
                    delay(2_000)
                    val utxo = runCatching { chain.utxos(address, LiquidNetwork.Testnet) }.getOrNull()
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
     * and broadcasts at once. Mainnet pays a SideSwap peg-out back to one of
     * the wallet's own addresses; testnet pays the faucet's return address.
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
            val utxo = state.utxo
            if (seed == null || utxo == null) {
                setError("No spendable Liquid UTXO found in vault.")
                return
            }
            if (state.isMainnet) {
                if (utxo.value <= state.feeSats || utxo.value - state.feeSats < ShrincsVaultState.MAINNET_MINIMUM_PEG_OUT_SATS) {
                    setError(
                        "Vault balance (${grouped(utxo.value)} sat) is below SideSwap's " +
                            "${grouped(ShrincsVaultState.MAINNET_MINIMUM_PEG_OUT_SATS)} sat peg-out minimum after fees.",
                    )
                    return
                }
                if (walletLink == null) {
                    setError("Wallet is not ready yet.")
                    return
                }
            }
        }
        task?.cancel()
        setStep(ShrincsSigningStep.Preparing)
        mutable.update { it.copy(pegOutStatusText = null, sendProgress = null) }
        setState { copy(btcPayoutTxid = null, btcPayoutSats = null, stage = ShrincsVaultState.Stage.Signing(path)) }

        val seed = seed
        val utxo = state.utxo
        if (isLive && path is ShrincsPath.Stateful && seed != null && utxo != null) {
            val fee = state.feeSats
            val cmr = state.cmr
            val network = state.network
            val leaf = path.leaf
            task = scope.launch {
                var sent = false
                var createdPegOut: SideSwapClient.PegOrder? = null
                try {
                    // Where the spend pays: SideSwap's peg-out, back to the
                    // wallet, on mainnet; the faucet's return address on testnet.
                    val destination = if (network == LiquidNetwork.Mainnet) {
                        val link = walletLink ?: throw ShrincsException("Wallet unavailable.")
                        val order = sideSwap.createPegOut(link.moveBackAddress(), blocks = 2)
                        createdPegOut = order
                        mutable.update { it.copy(activePegOut = order) }
                        saveOrder(order, pegOutKey(cmr, network))
                        order.pegAddress
                    } else {
                        ShrincsVaultState.FAUCET_RETURN_ADDRESS
                    }
                    val fundingHex = chain.transactionHex(utxo.txid, network)
                    setStep(ShrincsSigningStep.Grinding)
                    val result = withContext(signerContext) {
                        core.spend(seed, leaf, fundingHex, utxo.vout, destination, fee, network)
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
                    val txid = chain.broadcast(result.rawHex, network)
                    sent = true
                    val sentAt = System.currentTimeMillis()
                    spendStartedAt = sentAt
                    val swap = createdPegOut != null
                    startTimeline(
                        ShrincsMoveTimeline(
                            txid = txid,
                            swap = swap,
                            broadcastStartedAt = broadcastStartedAt,
                            sentAt = sentAt,
                            sideSwapOrderId = createdPegOut?.orderId,
                        ),
                    )
                    val moving = (utxo.value - fee).takeIf { amount -> amount > 0 }
                    mutable.update {
                        it.copy(
                            blockstreamCheck = null,
                            blockstreamUnreachable = false,
                            movingSats = moving,
                            sendProgress = ShrincsSendProgress(count = if (swap) 3 else 1, stepStartedAt = sentAt, swap = swap),
                        )
                    }
                    setState { copy(spendTxid = txid, confirmedHeight = null) }
                    createdPegOut?.let { order ->
                        val sentOrder = order.copy(spendTxid = txid, expectedAmountSats = moving ?: 0)
                        mutable.update { it.copy(activePegOut = sentOrder, pegOutStatusText = "Confirming on Liquid (0/2)") }
                        saveOrder(sentOrder, pegOutKey(cmr, network))
                    }

                    // Sent already; the screen says Sending once the picture reaches the key.
                    val hold = (ShrincsUnfold.holdAfterFound(path, reduceMotion) * 1000).toLong()
                    val shown = System.currentTimeMillis() - foundAt
                    if (shown < hold) delay(hold - shown)
                    // The timeline arrives as felt first asks Blockstream about the spend.
                    updateTimeline(txid) { if (lookupStartedAt == null) copy(lookupStartedAt = System.currentTimeMillis()) else this }
                    setState { copy(stage = ShrincsVaultState.Stage.Confirming(path)) }
                    lookUpBlockstream(txid)
                    refreshRecentBlocks(network)
                    follow(txid, path, network, broadcastStartedAt)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    // A spend that was sent stays sent: only an unsent one goes
                    // back, and with it the SideSwap order nothing has paid.
                    if (!sent) {
                        if (createdPegOut != null) clearActivePegOut()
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
                    sendProgress = ShrincsSendProgress(stepStartedAt = sentAt, usualWait = 3.2),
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
     * Follows the sent spend until the move ends: Liquid's block, and on
     * mainnet SideSwap's payout, however long that takes. Often at first,
     * gently after ([SideSwapPegs.pollIntervalSeconds]). Stopped before the
     * move ends, the open order's watch takes over.
     */
    private suspend fun follow(txid: String, path: ShrincsPath, network: LiquidNetwork, broadcastStartedAt: Long) {
        isFollowingSpend = true
        try {
            while (true) {
                val failed = snapshot.value.moveTimeline?.sideSwapFailed == true
                val since = (System.currentTimeMillis() - broadcastStartedAt) / 1000.0
                pause(SideSwapPegs.pollIntervalSeconds(since, failed) * 1000)
                // A refresh found the payout first: the move is done.
                if (network == LiquidNetwork.Mainnet && snapshot.value.activePegOut?.spendTxid != txid) return
                // Blockstream not reached yet: ask again, so the second step does not wait on a tap.
                if (snapshot.value.moveTimeline?.let { it.txid == txid && it.seenAt == null } == true) {
                    lookUpBlockstream(txid)
                }
                if (state.confirmedHeight == null) {
                    val height = runCatching { chain.confirmedHeight(txid, network) }.getOrNull()
                    if (height != null) {
                        noteBlock(height, txid)
                        lookUpBlockstream(txid)
                        refreshRecentBlocks(network)
                        setState { copy(confirmedHeight = height, utxo = null) }
                        if (network == LiquidNetwork.Testnet) {
                            setState { copy(stage = ShrincsVaultState.Stage.Confirmed(path)) }
                            return
                        }
                    } else if (snapshot.value.moveTimeline?.seenAt != null) {
                        // The next block's countdown runs from the newest one.
                        refreshRecentBlocks(network)
                    }
                }
                if (network == LiquidNetwork.Mainnet) {
                    val order = snapshot.value.activePegOut ?: return
                    val entry = runCatching { sideSwap.pegStatus(order.orderId, isPegIn = false) }.getOrNull()?.list?.firstOrNull()
                    if (entry != null && applyPegOut(entry, order, path)) return
                }
            }
        } finally {
            isFollowingSpend = false
            keepWatchingOpenPegOut()
        }
    }

    /**
     * What SideSwap says about the open peg-out, applied: the payout has
     * landed, SideSwap will not pay it, or it is still going. Returns true
     * once the bitcoin is back, when there is nothing more to follow.
     */
    private suspend fun applyPegOut(entry: SideSwapClient.PegTxStatus, order: SideSwapClient.PegOrder, path: ShrincsPath): Boolean {
        val now = System.currentTimeMillis()
        val txid = order.spendTxid ?: state.spendTxid
        mutable.update {
            it.copy(
                pegOutStatusText = SideSwapPegs.describePegOut(entry),
                sendProgress = SideSwapPegs.progress(it.sendProgress ?: ShrincsSendProgress(), entry, spendStartedAt, now),
            )
        }
        if (txid != null) {
            // The order goes with the move, so its receipt keeps it.
            updateTimeline(txid) { (if (sideSwapOrderId == null) copy(sideSwapOrderId = order.orderId) else this).notingPaying(entry, stampNow()) }
        }
        when (val outcome = SideSwapPegs.outcome(entry)) {
            is SideSwapPegs.Outcome.PaidOut -> {
                if (txid != null) updateTimeline(txid) { notingPayout(outcome.payoutTxid, stampNow()) }
                mutable.update { it.copy(pegOutStatusText = "Sent back to your Bitcoin wallet") }
                clearActivePegOut()
                setState {
                    copy(
                        btcPayoutTxid = outcome.payoutTxid,
                        btcPayoutSats = outcome.payoutSats,
                        utxo = null,
                        stage = ShrincsVaultState.Stage.Confirmed(path),
                    )
                }
                // The bitcoin is back: its row reads done now, not at the next look.
                lastHistory?.takeIf { (address, _) -> address == state.address }
                    ?.let { (address, txs) -> applyHistory(txs, address, state.network) }
                if (txid != null) lookUpBlockstream(txid)
                runCatching { walletLink?.sync() }
                return true
            }
            SideSwapPegs.Outcome.NotPaid -> if (txid != null) updateTimeline(txid) { notingNotPaid(entry.txState, stampNow()) }
            SideSwapPegs.Outcome.Going -> Unit
        }
        return false
    }

    /**
     * Follows an open peg-out the spend's own task is not following, until
     * it ends: after a restart, or once the spend's task was stopped. Each
     * look is an ordinary refresh, so the vault screen, Home's vault row and
     * the timeline all see what it finds.
     */
    private fun keepWatchingOpenPegOut() {
        if (!isLive || pegOutWatch?.isActive == true || isFollowingSpend || !snapshot.value.hasOpenPegOut) return
        pegOutWatch = scope.launch {
            while (true) {
                val order = snapshot.value.activePegOut?.takeIf { it.spendTxid != null } ?: break
                if (isFollowingSpend) break
                val failed = snapshot.value.moveTimeline?.sideSwapFailed == true
                val since = (System.currentTimeMillis() - order.createdAtMillis) / 1000.0
                pause(SideSwapPegs.pollIntervalSeconds(since, failed) * 1000)
                refresh()
            }
        }
    }

    /**
     * Stops a spend that is not yet signed. Once it is signed it is sent at
     * once, so there is nothing left to stop. A SideSwap order made for it
     * and not yet paid goes with it.
     */
    fun cancelSigning() {
        if (state.stage !is ShrincsVaultState.Stage.Signing || snapshot.value.signingStep.isFound) return
        task?.cancel()
        if (snapshot.value.activePegOut?.spendTxid == null && snapshot.value.activePegOut != null) clearActivePegOut()
        setStep(ShrincsSigningStep.Preparing)
        setState { copy(stage = ShrincsVaultState.Stage.Protected) }
    }

    fun resetAfterConfirm() {
        task?.cancel()
        setStep(ShrincsSigningStep.Preparing)
        spendStartedAt = null
        mutable.update {
            it.copy(
                moveTimeline = null,
                blockstreamCheck = null,
                blockstreamUnreachable = false,
                movingSats = null,
                pegOutStatusText = null,
                sendProgress = null,
            )
        }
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
            val text = chain.transactionJson(txid, network)
            val check = BlockstreamEsploraCheck.decode(text, expectedCmr = cmr, network = network)
            mutable.update { snap ->
                if (snap.moveTimeline?.txid != txid) return@update snap
                snap.copy(blockstreamCheck = check, blockstreamUnreachable = false)
            }
            updateTimeline(txid) { copy(seenAt = seenAt ?: System.currentTimeMillis(), witnessChecks = check.witnessChecks) }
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
        if (state.spendTxid.isNullOrEmpty() || !isLive || snapshot.value.isLookingUpBlockstream) return
        scope.launch { refreshBlockstreamCheck() }
    }

    /**
     * Asks Blockstream about the sent spend again, now, and waits for its
     * answer: from a pull on the vault's screen, and from Look again (iOS
     * `refreshBlockstreamCheck`). Nothing to ask before a spend is sent.
     */
    suspend fun refreshBlockstreamCheck() {
        val txid = state.spendTxid?.takeIf { it.isNotEmpty() } ?: return
        if (!isLive || snapshot.value.isLookingUpBlockstream) return
        mutable.update { it.copy(isLookingUpBlockstream = true) }
        try {
            lookUpBlockstream(txid)
        } finally {
            mutable.update { it.copy(isLookingUpBlockstream = false) }
        }
    }

    /** The move's timeline for the spend [txid], if felt watched that move. */
    fun timeline(txid: String): ShrincsMoveTimeline? =
        snapshot.value.moveTimeline?.takeIf { it.txid == txid } ?: timelinesByTxid[txid]

    /**
     * SideSwap's order for the receipt of the vault payment [txid]: a move
     * out on mainnet, from its kept timeline. Null for a move in, which keeps
     * no timeline, and for a testnet spend, which has no order.
     */
    fun receiptSideSwapOrderId(txid: String): String? =
        if (snapshot.value.isShrincsTransaction(txid)) timeline(txid)?.sideSwapOrderId else null

    /**
     * When a step is seen to happen: now, except while a move is being picked
     * up partway through, when what is found already happened.
     */
    private fun stampNow(): Long = resumeStamp ?: System.currentTimeMillis()

    private fun startTimeline(timeline: ShrincsMoveTimeline) {
        mutable.update { it.copy(moveTimeline = timeline) }
        save(timeline)
    }

    /**
     * Picks up the timeline of a move found partway through: the one kept
     * with it, or a new one marked as picked up now, filled in from what
     * Liquid, Blockstream and SideSwap still say. Returns whether it was new.
     */
    private fun resumeTimeline(txid: String, swap: Boolean, sentAbout: Long, orderId: String? = null): Boolean {
        val kept = snapshot.value.moveTimeline?.takeIf { it.txid == txid } ?: timelinesByTxid[txid]
        if (kept != null) {
            if (snapshot.value.moveTimeline?.txid != txid) mutable.update { it.copy(moveTimeline = kept) }
            // A timeline kept before its order was.
            if (orderId != null) updateTimeline(txid) { if (sideSwapOrderId == null) copy(sideSwapOrderId = orderId) else this }
            return false
        }
        val now = System.currentTimeMillis()
        val sent = minOf(sentAbout, now)
        startTimeline(
            ShrincsMoveTimeline(
                txid = txid,
                swap = swap,
                broadcastStartedAt = sent,
                sentAt = sent,
                lookupStartedAt = now,
                sideSwapOrderId = orderId,
                resumedAt = now,
            ),
        )
        mutable.update {
            it.copy(blockstreamCheck = it.blockstreamCheck?.takeIf { check -> check.txid == txid }, blockstreamUnreachable = false)
        }
        resumeStamp = now
        scope.launch { lookUpBlockstream(txid) }
        return true
    }

    private suspend fun refreshRecentBlocks(network: LiquidNetwork) {
        runCatching { chain.recentBlocks(network) }.getOrNull()
            ?.takeIf { it.isNotEmpty() }?.let { blocks -> mutable.update { it.copy(recentBlocks = blocks) } }
    }

    /** Changes the timeline of the spend [txid], whether on screen or kept. */
    private fun updateTimeline(txid: String, change: ShrincsMoveTimeline.() -> ShrincsMoveTimeline) {
        val before = snapshot.value.moveTimeline?.takeIf { it.txid == txid } ?: timelinesByTxid[txid] ?: return
        val after = before.change()
        if (after == before) return
        mutable.update { snap -> if (snap.moveTimeline?.txid == txid) snap.copy(moveTimeline = after) else snap }
        save(after)
    }

    private fun noteBlock(height: Int, txid: String) {
        updateTimeline(txid) { copy(blockAt = blockAt ?: stampNow(), blockHeight = height) }
    }

    private fun save(timeline: ShrincsMoveTimeline) {
        if (!isLive) return
        timelinesByTxid[timeline.txid] = timeline
        if (timelinesByTxid.size > KEPT_TIMELINES) {
            timelinesByTxid.values.sortedBy { it.broadcastStartedAt }
                .take(timelinesByTxid.size - KEPT_TIMELINES)
                .forEach { timelinesByTxid.remove(it.txid) }
        }
        val prefs = prefs ?: return
        runCatching {
            prefs.edit().putString(TIMELINES_KEY, json.encodeToString(timelinesSerializer, timelinesByTxid.values.toList())).apply()
        }
    }

    private fun loadTimelines(): MutableMap<String, ShrincsMoveTimeline> {
        val text = prefs?.getString(TIMELINES_KEY, null) ?: return HashMap()
        val list = runCatching { json.decodeFromString(timelinesSerializer, text) }.getOrDefault(emptyList())
        return list.associateByTo(HashMap()) { it.txid }
    }

    // endregion

    // region What is kept on this phone

    private fun networkTag(network: LiquidNetwork) = if (network == LiquidNetwork.Mainnet) "mainnet" else "testnet"

    private fun leafKey(cmr: String, network: LiquidNetwork) = "shrincs.nextLeaf.${networkTag(network)}.$cmr"

    private fun pegInKey(cmr: String, network: LiquidNetwork) = "shrincs.pegIn.${networkTag(network)}.$cmr"

    private fun pegOutKey(cmr: String, network: LiquidNetwork) = "shrincs.pegOut.${networkTag(network)}.$cmr"

    private fun pegInAddressesKey(cmr: String, network: LiquidNetwork) = "shrincs.pegInAddrs.${networkTag(network)}.$cmr"

    private fun loadNextLeaf(cmr: String, network: LiquidNetwork): Int =
        prefs?.getInt(leafKey(cmr, network), 0)?.takeIf { it > 0 } ?: 1

    private fun saveNextLeaf(leaf: Int, cmr: String, network: LiquidNetwork) {
        // Written at once: a leaf must never be used twice, even if the app dies next.
        prefs?.edit()?.putInt(leafKey(cmr, network), leaf)?.commit()
    }

    private fun saveOrder(order: SideSwapClient.PegOrder, key: String) {
        // Written at once: the order is the only way back to the bitcoin it carries.
        prefs?.edit()?.putString(key, json.encodeToString(SideSwapClient.PegOrder.serializer(), order))?.commit()
    }

    private fun loadOrder(key: String): SideSwapClient.PegOrder? {
        val text = prefs?.getString(key, null) ?: return null
        return runCatching { json.decodeFromString(SideSwapClient.PegOrder.serializer(), text) }.getOrNull()
    }

    private fun loadPegInAddresses(cmr: String, network: LiquidNetwork): Set<String> {
        val text = prefs?.getString(pegInAddressesKey(cmr, network), null) ?: return emptySet()
        return runCatching { json.decodeFromString(addressesSerializer, text) }.getOrDefault(emptySet())
    }

    private fun savePegInAddresses(addresses: Set<String>, cmr: String, network: LiquidNetwork) {
        prefs?.edit()?.putString(pegInAddressesKey(cmr, network), json.encodeToString(addressesSerializer, addresses))?.apply()
    }

    private fun clearActivePegIn() {
        // The move in has landed: the next one starts its own clock.
        mutable.update { it.copy(activePegIn = null, fundingStartedAtMillis = null) }
        if (state.cmr.isNotEmpty()) prefs?.edit()?.remove(pegInKey(state.cmr, state.network))?.commit()
    }

    private fun clearActivePegOut() {
        mutable.update { it.copy(activePegOut = null) }
        if (state.cmr.isNotEmpty()) prefs?.edit()?.remove(pegOutKey(state.cmr, state.network))?.commit()
    }

    // endregion

    companion object {
        /** How long to leave between looks while bitcoin is moving into or out of the vault. */
        private const val WATCH_INTERVAL_MS = 20_000L

        /** What a replacement sweep pays on top of what it replaces, so Liquid takes it. */
        private const val REPLACEMENT_FEE_BUMP_SATS = 300L

        private const val TIMELINES_KEY = "shrincs.moveTimelines"

        /** Enough for every move anyone scrolls back to; the oldest go first. */
        private const val KEPT_TIMELINES = 100

        private val json = Json { ignoreUnknownKeys = true }
        private val timelinesSerializer = ListSerializer(ShrincsMoveTimeline.serializer())
        private val addressesSerializer = SetSerializer(String.serializer())

        private fun grouped(value: Long): String = "%,d".format(Locale.getDefault(), value)

        /** The vault that follows the wallet: Settings asks it about a move still with SideSwap. */
        @Volatile
        private var followed: ShrincsVaultController? = null

        /**
         * Added to Settings' Delete wallet and Replace this wallet
         * confirmations while a move out is still with SideSwap; empty otherwise.
         */
        val openMoveWarning: String
            get() = if (followed?.snapshot?.value?.hasOpenPegOut == true) OPEN_MOVE_WARNING else ""

        const val OPEN_MOVE_WARNING = "\n\nA move out of the Liquid vault is still with SideSwap, and only this phone is " +
            "following it. Copy its SideSwap order ID from the move's receipt first."
    }
}
