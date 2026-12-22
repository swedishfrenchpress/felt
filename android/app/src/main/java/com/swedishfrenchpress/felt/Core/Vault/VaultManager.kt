package com.swedishfrenchpress.felt.Core.Vault

import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext
import kotlin.math.ceil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.swedishfrenchpress.felt.Core.AppLogger
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.Bitcoin.FeeEstimates
import com.swedishfrenchpress.felt.Core.Bitcoin.FeeRates
import com.swedishfrenchpress.felt.Core.Bitcoin.FeeSpeed
import com.swedishfrenchpress.felt.Core.Bitcoin.RawBroadcastOutcome
import com.swedishfrenchpress.felt.Core.Bitcoin.ScriptCoin
import com.swedishfrenchpress.felt.Core.WalletManager
import com.swedishfrenchpress.felt.Models.WalletTransaction
import com.swedishfrenchpress.felt.vaultkit.Vault
import com.swedishfrenchpress.felt.vaultkit.VaultDestination
import com.swedishfrenchpress.felt.vaultkit.VaultEntropy
import com.swedishfrenchpress.felt.vaultkit.VaultError
import com.swedishfrenchpress.felt.vaultkit.VaultFunding
import com.swedishfrenchpress.felt.vaultkit.VaultLevel
import com.swedishfrenchpress.felt.vaultkit.VaultNetwork
import com.swedishfrenchpress.felt.vaultkit.VaultSearchCheckpoint
import com.swedishfrenchpress.felt.vaultkit.VaultSearchProgress
import com.swedishfrenchpress.felt.vaultkit.VaultSpend
import com.swedishfrenchpress.felt.vaultkit.VaultSpendOptions

/**
 * Runs the wallet's quantum vault: makes it, watches the bitcoin moved into
 * it, and moves it back.
 *
 * There is one vault at a time, and each is used once. Its secrets are never
 * stored: they are worked out from the wallet's 12 words and the vault's
 * number, so the words alone bring a vault back. What the vault holds is read
 * from the wallet's own record of its payments, not kept here.
 *
 * The same as `VaultManager` in the iPhone app, which is the specification
 * (docs/product/VAULT.md). The engine is `android/vaultkit`.
 */
class VaultManager(
    private val wallet: WalletManager,
    private val store: VaultRecordStore,
    /** How hard every vault is to forge. Only tests pass another level. */
    private val level: VaultLevel = LEVEL,
    /** Where the manager's own work runs; the main thread in the app. */
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    /** Where the search blocks while its own threads run. */
    private val searchContext: CoroutineContext = Dispatchers.Default,
    /**
     * Where the wallet's words and the vault's record are read and written,
     * and a vault is made from them: off the main thread.
     */
    private val workContext: CoroutineContext = Dispatchers.Default,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val monotonicMillis: () -> Long = { System.nanoTime() / 1_000_000L },
    /**
     * Espresso's list of vault spends, handed every vault of this wallet
     * from the moment its spend exists. Null in tests that leave it out.
     */
    private val espresso: EspressoChecks? = null,
    /** Checked during search progress so a critically hot phone pauses cleanly. */
    private val isThermallyCritical: () -> Boolean = { false },
) {
    private val mutableState = MutableStateFlow(VaultState())

    /** The vault as the screens draw it. */
    val state: StateFlow<VaultState> = mutableState.asStateFlow()

    /**
     * Held whenever the vault's state is worked out or changed, so that one
     * look at the wallet is finished before the next begins. The search
     * itself, and the wait for the server, run outside it.
     */
    private val mutex = Mutex()
    private var following: Job? = null
    private var moveBackJob: Job? = null
    @Volatile
    private var activeMoveBackId = 0L
    /** New rates being asked for while the last estimate stays on screen. */
    private var renewingEstimate: Job? = null

    @Volatile
    private var search: Deferred<*>? = null

    @Volatile
    private var isSearching = false

    /**
     * A stop was asked for. The search is on screen a moment before [search]
     * is set, and a stop in that moment would otherwise be lost.
     */
    @Volatile
    private var stopAsked = false

    /** The found spend is with the server, which has not answered yet. */
    @Volatile
    private var isSending = false

    /** True when the current search was paused because the device became critically hot. */
    @Volatile
    private var thermalPaused = false

    /**
     * The spend went out in this session, so its result stays on screen
     * until Done instead of the vault quietly making way for the next one.
     */
    @Volatile
    private var holdsResult = false
    private var made: MutableMap<String, Vault> = mutableMapOf()
    @Volatile
    private var lastCheckpointSavedAtMillis: Long = 0L

    /** The vault the state on screen belongs to: wallet, network and number. */
    private var shownKey: String? = null

    /**
     * The addresses of the vaults passed over as used, for the wallet and
     * network they belong to, so that a Send screen still holding one of
     * them is refused. See [VaultState.usedAddresses].
     */
    private var passedOver: Pair<String, Set<String>> = "" to emptySet()

    /** The going fees as the server last gave them, the network they are for, and when. */
    private class KnownRates(val rates: FeeRates, val network: BitcoinNetwork, val atMillis: Long)

    /**
     * What the estimate on screen was worked out from. Moving back uses the
     * same rates while they are recent, so the tap pays what the screen said
     * and does not wait on the server again.
     */
    @Volatile
    private var knownRates: KnownRates? = null

    // region Following the wallet

    /**
     * Follows the wallet: the vault is looked at again whenever the wallet's
     * payments or network change, or another wallet takes its place.
     */
    fun start() {
        if (following?.isActive == true) return
        // The wallet asks the vault which payments are its moves: a move back
        // is the wallet's own bitcoin returning, never a payment received.
        wallet.isOwnMove = { txid -> mutableState.value.isMove(txid) }
        following = scope.launch {
            wallet.state
                .map {
                    Watched(
                        transactions = it.transactions,
                        network = it.network,
                        needsOnboarding = it.needsOnboarding,
                        isOpen = it.isRuntimeReady && it.receiveAddress != null,
                        session = wallet.session,
                    )
                }
                .distinctUntilChanged()
                .collect { refresh() }
        }
    }

    private data class Watched(
        val transactions: Any,
        val network: BitcoinNetwork,
        val needsOnboarding: Boolean,
        val isOpen: Boolean,
        val session: Int,
    )

    /** Reads the vault's state from the wallet's record of its payments. */
    suspend fun refresh() {
        mutex.withLock { look() }
    }

    /**
     * Reads the vault's state during a restore scan (while onboarding is still
     * up) and returns the sats currently held in or returning from the vault
     * that are not yet counted in `wallet.state.value.balance`.
     */
    suspend fun refreshForRestore(): Long = mutex.withLock {
        look(includeOnboarding = true)
        activeVaultSats(mutableState.value.status)
    }

    internal fun activeVaultSats(status: VaultStatus?): Long {
        status ?: return 0L
        return when (status.stage) {
            VaultStatus.Stage.MovedOut -> 0L
            VaultStatus.Stage.MovingOut ->
                status.spendId?.let { id ->
                    wallet.state.value.transactions.firstOrNull { it.id == id }?.amount
                } ?: status.received
            VaultStatus.Stage.MovingIn,
            VaultStatus.Stage.Protected,
            is VaultStatus.Stage.Opening,
            VaultStatus.Stage.Sending,
            -> status.amount
        }
    }

    private suspend fun look(includeOnboarding: Boolean = false) {
        val walletState = wallet.state.value
        val session = wallet.session
        val network = walletState.network
        // A wallet that is open has an address to show.
        val isOpen = walletState.isRuntimeReady && walletState.receiveAddress != null
        val mnemonic = if (isOpen && (!walletState.needsOnboarding || includeOnboarding)) words() else null
        if (mnemonic == null) {
            espresso?.use(owner = null, network = BitcoinNetwork.Bitcoin)
            forget()
            return
        }
        val tag = walletTag(mnemonic)
        val owner = "$tag.${network.id}"
        espresso?.use(owner = owner, network = network)
        // The moves known from before, at once, so a row never reads as a
        // payment with someone else while the vaults are looked at again.
        show(loadTrips(tag, network))
        var record = load(tag, network)
        // BDK only persists used state from transactions in its store; re-mark
        // a reserved move-back destination after restart until it is broadcast.
        record.destination?.let { destination ->
            wallet.markVaultReceiveAddressUsed(destination)
            if (!isStill(session, network)) return
        }
        val coinsByScript = try {
            wallet.p2wshCoins()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            // No wallet is open to ask. Nothing is known, so nothing changes.
            return
        }
        if (!isStill(session, network)) return
        if (passedOver.first != owner) passedOver = owner to emptySet()

        registerEarlierVaults(
            mnemonic = mnemonic,
            network = network,
            below = record.index,
            owner = owner,
            seen = walletState.transactions,
            coinsByScript = coinsByScript,
            session = session,
        )
        if (!isStill(session, network)) return

        val earlierScripts = matchedEarlierScripts[owner].orEmpty()
        val unmatchedCoins = if (earlierScripts.isEmpty()) {
            coinsByScript
        } else {
            coinsByScript.filterKeys { it !in earlierScripts }
        }

        val startIndex = record.index
        val startKey = vaultKey(tag, network, startIndex)
        val effectiveHoldsResult = holdsResult && shownKey == startKey
        val cachedGap = gapScanned
        val currentStartVault = vault(mnemonic, tag, network, startIndex)
        if (currentStartVault == null) {
            forget()
            return
        }
        val currentCoin = unmatchedCoins[currentStartVault.scriptPubKey.toHex()]
        val scan = when {
            currentCoin != null && (currentCoin.spentBy == null || !currentCoin.isSpendConfirmed || effectiveHoldsResult) ->
                ForwardScanResult(
                    passedOver = emptyList(),
                    active = DiscoveredVault(startIndex, currentStartVault, currentCoin),
                    nextIndex = startIndex,
                    exhaustedGap = false,
                )
            currentCoin == null &&
                cachedGap != null &&
                cachedGap.owner == owner &&
                cachedGap.index == startIndex &&
                cachedGap.transactions == walletState.transactions ->
                ForwardScanResult(passedOver = emptyList(), active = null, nextIndex = startIndex, exhaustedGap = true)
            unmatchedCoins.isEmpty() ->
                ForwardScanResult(passedOver = emptyList(), active = null, nextIndex = startIndex, exhaustedGap = false)
            else -> {
                val vaultNetwork = VaultNetwork.of(network.id)
                if (vaultNetwork == null) {
                    forget()
                    return
                }
                withContext(workContext) {
                    scanForward(
                        startIndex = startIndex,
                        holdsResult = effectiveHoldsResult,
                        coinsByScript = unmatchedCoins,
                        stopGap = STOP_GAP,
                    ) { index ->
                        if (index == startIndex) {
                            currentStartVault
                        } else {
                            runCatching { Vault(entropy(mnemonic, network, index), level, vaultNetwork) }.getOrNull()
                        }
                    }
                }
            }
        }
        if (!isStill(session, network)) return

        for (passed in scan.passedOver) {
            note(VaultTrip(passed.coin.txid, passed.coin.spentBy, passed.coin.amountSats, passed.vault.level.bits), tag, network)
            passed.coin.spentBy?.let { spend ->
                espresso?.watch(
                    funding = passed.coin.txid,
                    spend = spend,
                    spendConfirmed = passed.coin.isSpendConfirmed,
                    spendHeight = height(spend),
                )
            }
            passedOver = owner to (passedOver.second + passed.vault.address)
            matchedEarlierScripts.getOrPut(owner) { mutableSetOf() }.add(passed.vault.scriptPubKey.toHex())
        }

        if (scan.nextIndex != record.index) {
            record = VaultRecord(index = scan.nextIndex)
            save(tag, network, record)
            gapScanned = null
        }

        val vault = scan.active?.vault ?: vault(mnemonic, tag, network, record.index)
        if (vault == null) {
            forget()
            return
        }
        val key = vaultKey(tag, network, record.index)
        if (made.size > 16) made.clear()
        made[key] = vault
        if (key != shownKey) {
            // Another wallet, network or vault than the one on screen.
            shownKey = key
            holdsResult = false
            if (passedOver.first != owner) passedOver = owner to emptySet()
            mutableState.value = VaultState(
                address = vault.address,
                usedAddresses = passedOver.second,
                // This wallet's moves, shown above: the same on every vault of it.
                moves = mutableState.value.moves,
            )
        } else if (mutableState.value.usedAddresses != passedOver.second) {
            mutableState.update { it.copy(usedAddresses = passedOver.second) }
        }

        val coin = scan.active?.coin
        // From its spend on, Espresso can check the vault: kept, with the
        // payment in, for the vault screen and both receipts.
        val spend = coin?.spentBy
        if (coin != null && spend != null) {
            espresso?.watch(
                funding = coin.txid,
                spend = spend,
                spendConfirmed = coin.isSpendConfirmed,
                spendHeight = height(spend),
            )
        }

        if (coin == null) {
            if (scan.exhaustedGap) {
                gapScanned = GapScanCache(owner = owner, index = record.index, transactions = walletState.transactions)
            }
            if (!isSearching) mutableState.update {
                it.copy(
                    status = null,
                    address = vault.address,
                    emptyAt = walletState.transactions,
                )
            }
            // Known before the first payment in, for the least it may be,
            // with the fee of the payment that moves it in.
            if (!includeOnboarding) {
                if (mutableState.value.feeEstimate == null) {
                    val estimate = estimateFee(vault, network)
                    if (!isStill(session, network)) return
                    if (estimate != null) mutableState.update { estimate.appliedTo(it) }
                } else if (recentRates(network) == null) {
                    renewEstimate(vault, tag, network, session)
                }
            }
            return
        }
        note(VaultTrip(coin.txid, coin.spentBy, coin.amountSats, vault.level.bits), tag, network)

        if (!includeOnboarding && record.fee == null && coin.spentBy == null) {
            if (mutableState.value.feeEstimate == null) {
                // The first estimate is waited for, so the screen opens with it.
                val estimate = estimateFee(vault, network)
                if (!isStill(session, network)) return
                if (estimate != null) mutableState.update { estimate.appliedTo(it) }
            } else if (recentRates(network) == null) {
                // An old one is never waited on: the vault's screen is
                // shown at once with it, and the new one replaces it.
                renewEstimate(vault, tag, network, session)
            }
        }

        val stage = when {
            coin.spentBy != null ->
                if (coin.isSpendConfirmed) VaultStatus.Stage.MovedOut else VaultStatus.Stage.MovingOut
            // The search, or the wait for the server, owns the screen.
            isSearching && mutableState.value.status?.stage is VaultStatus.Stage.Opening -> return
            isSending -> return
            coin.isConfirmed -> VaultStatus.Stage.Protected
            else -> VaultStatus.Stage.MovingIn
        }
        // While a block is waited for, the screen shows the payment itself.
        var payment: VaultStatus.Payment? = null
        val waitingOn = when (stage) {
            VaultStatus.Stage.MovingIn -> coin.txid
            VaultStatus.Stage.MovingOut -> coin.spentBy
            else -> null
        }
        if (waitingOn != null) {
            val row = walletState.transactions.firstOrNull { it.id == waitingOn }
            val sentAt = row?.dateEpochMillis ?: nowMillis()
            val fee = if (stage == VaultStatus.Stage.MovingIn) row?.fee ?: 0L else record.fee ?: 0L
            val wait = wallet.usualWaitMillis(waitingOn, fee, sentAt)
            if (!isStill(session, network)) return
            payment = VaultStatus.Payment(
                id = waitingOn,
                sentAtMillis = sentAt,
                fee = fee,
                usualWaitMillis = wait,
            )
        }
        if (coin.spentBy == null && ((isSearching && mutableState.value.status?.stage is VaultStatus.Stage.Opening) || isSending)) {
            return
        }
        val savedCheckpoint = record.checkpoint?.let(VaultSearchCheckpoint::decode)
        val pausedTries = savedCheckpoint?.tries?.toLong()
            ?.takeIf { stage == VaultStatus.Stage.Protected && record.spendHex == null && it > 0L }
        mutableState.update {
            it.copy(
                status = VaultStatus(
                    stage = stage,
                    payment = payment,
                    spendId = coin.spentBy,
                    amount = coin.amountSats,
                    fee = record.fee ?: it.feeEstimate ?: 0L,
                    address = vault.address,
                    level = vault.level,
                    expectedTries = vault.level.expectedTries,
                    forgeryBits = vault.level.forgeryBits,
                    pausedTries = pausedTries,
                    inHeight = height(coin.txid),
                    outHeight = height(coin.spentBy),
                ),
                address = vault.address,
                emptyAt = null,
                // A spend the wallet has seen is out, whatever an earlier
                // attempt to send it said.
                errorMessage = it.errorMessage.takeIf { coin.spentBy == null },
            )
        }
    }

    /**
     * True when the active wallet has a signed vault spend saved locally on any
     * network that has not yet been observed on the network.
     */
    fun hasUnbroadcastVaultSpend(): Boolean {
        val mnemonic = wallet.backupMnemonic() ?: return false
        val activeNetwork = wallet.state.value.network
        val tag = walletTag(mnemonic)
        return BitcoinNetwork.entries.any { network ->
            val record = store.load(storageKey(tag, network))?.let(VaultRecord::decode) ?: return@any false
            if (record.spendHex == null) return@any false
            if (network == activeNetwork) mutableState.value.status?.spendId == null else true
        }
    }

    /** Clears in-memory derived vaults and transient caches (e.g. on wallet replace or network switch). */
    fun clearMemoryCache() {
        activeMoveBackId += 1
        moveBackJob?.cancel()
        moveBackJob = null
        renewingEstimate?.cancel()
        renewingEstimate = null
        search?.cancel()
        search = null
        isSearching = false
        isSending = false
        thermalPaused = false
        holdsResult = false
        made.clear()
        earlierChecked.clear()
        matchedEarlierScripts.clear()
        gapScanned = null
        shownKey = null
        passedOver = "" to emptySet()
        knownRates = null
        espresso?.use(owner = null, network = BitcoinNetwork.Bitcoin)
        mutableState.value = VaultState()
    }

    /** Wipes all locally stored vault records, trips, and in-memory vault state. */
    fun clearAll() {
        clearMemoryCache()
        mutableState.value = VaultState()
        store.clearAll()
    }

    /** No wallet is open: there is no vault to show. */
    private fun forget() {
        shownKey = null
        passedOver = "" to emptySet()
        holdsResult = false
        knownRates = null
        mutableState.value = VaultState()
    }

    private fun isStill(session: Int, network: BitcoinNetwork): Boolean =
        wallet.session == session && wallet.state.value.network == network

    private data class EarlierCheck(val below: Int, val transactions: List<WalletTransaction>)
    private data class GapScanCache(val owner: String, val index: Int, val transactions: List<WalletTransaction>)

    /** Last transaction snapshot and index checked by [registerEarlierVaults], per owner. */
    private val earlierChecked = mutableMapOf<String, EarlierCheck>()
    /** Lowercase hex scriptPubKeys already matched to earlier vaults below `record.index`, per owner. */
    private val matchedEarlierScripts = mutableMapOf<String, MutableSet<String>>()
    /** Last transaction snapshot for which a full gap scan at `index` found nothing. */
    private var gapScanned: GapScanCache? = null

    /**
     * The vaults this wallet used before the current one, looked for once
     * per wallet transaction snapshot: each one's trip is kept, so its payments
     * read as vault moves (a vault used before trips were kept, or one found
     * again after a restore), and on Bitcoin's main network it is handed to
     * [espresso] so its receipts show Espresso's check too.
     */
    private suspend fun registerEarlierVaults(
        mnemonic: String,
        network: BitcoinNetwork,
        below: Int,
        owner: String,
        seen: List<WalletTransaction>,
        coinsByScript: Map<String, ScriptCoin>,
        session: Int,
    ) {
        if (below <= 0) return
        val previous = earlierChecked[owner]
        if (previous != null && previous.below == below && previous.transactions == seen) return
        val vaultNetwork = VaultNetwork.of(network.id) ?: return
        val tag = walletTag(mnemonic)
        val earlierVaults = withContext(workContext) {
            buildList {
                for (earlier in 0 until below) {
                    val vault = runCatching { Vault(entropy(mnemonic, network, earlier), level, vaultNetwork) }.getOrNull()
                        ?: continue
                    add(vault to coinsByScript[vault.scriptPubKey.toHex()])
                }
            }
        }
        if (!isStill(session, network)) return
        for ((vault, coin) in earlierVaults) {
            // Every vault below `record.index` was already retired and must never be reused,
            // even on cold launch before a sync finishes populating wallet transactions.
            passedOver = owner to (passedOver.second + vault.address)
            if (coin != null) {
                matchedEarlierScripts.getOrPut(owner) { mutableSetOf() }.add(vault.scriptPubKey.toHex())
                note(VaultTrip(coin.txid, coin.spentBy, coin.amountSats, vault.level.bits), tag, network)
                val spend = coin.spentBy
                if (espresso?.isFollowing == true && spend != null) {
                    espresso.watch(
                        funding = coin.txid,
                        spend = spend,
                        spendConfirmed = coin.isSpendConfirmed,
                        spendHeight = height(spend),
                    )
                }
            }
        }
        earlierChecked[owner] = EarlierCheck(below, seen)
    }

    /** The height of the block a transaction of this wallet is in, for the block card. */
    private fun height(txid: String?): Long? =
        txid?.let { id -> wallet.state.value.transactions.firstOrNull { it.id == id }?.confirmedHeight }

    // endregion

    // region Moving back

    /**
     * Finds the vault's spend on this phone and sends it. The whole amount,
     * less the fee, goes to the wallet's own address.
     */
    fun moveBack() {
        if (moveBackJob?.isActive == true) return
        if (mutableState.value.status?.stage != VaultStatus.Stage.Protected) return
        val moveId = ++activeMoveBackId
        // Said at once: the fees, and the wallet's turn with the server, may
        // be waited on before the search has anything to show.
        mutableState.update { it.copy(errorMessage = null, isPreparingMoveBack = true) }
        moveBackJob = scope.launch { runMoveBack(moveId) }
    }

    /** Stops or pauses the search. Progress is saved in a checkpoint; nothing has been sent. */
    fun cancelSearch() {
        if (!isSearching) return
        stopAsked = true
        search?.cancel()
    }

    /** Pauses the search cleanly (for example on Pause or when backgrounding). */
    fun pauseSearch() {
        cancelSearch()
    }

    /**
     * Keep a move-out's finish on screen when its block confirms while the
     * vault screen is open, even if the screen was left and reopened mid-move.
     */
    fun holdResultWhileWatching() {
        scope.launch {
            mutex.withLock {
                if (mutableState.value.status?.stage == VaultStatus.Stage.MovingOut) {
                    holdsResult = true
                }
            }
        }
    }

    /** The result has been seen. */
    fun finish() {
        scope.launch {
            mutex.withLock {
                holdsResult = false
                mutableState.update { it.copy(search = null) }
                look()
            }
        }
    }

    private suspend fun runMoveBack(moveId: Long) {
        val notice = try {
            attemptMoveBack()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: FeesUnavailable) {
            FEES_UNAVAILABLE
        } catch (error: Exception) {
            AppLogger.wallet.error("Moving bitcoin back from the vault failed", error)
            if (activeMoveBackId == moveId) {
                holdsResult = false
                mutableState.update { it.copy(search = null) }
            }
            (error as? VaultError)?.message ?: FAILED
        } finally {
            if (activeMoveBackId == moveId) {
                isSending = false
                mutableState.update { it.copy(isPreparingMoveBack = false) }
            }
        }
        if (activeMoveBackId != moveId) return
        notice?.let { message -> mutableState.update { it.copy(errorMessage = message) } }
        refresh()
    }

    /** Null when the spend went out, or when there was nothing to say: otherwise why it did not. */
    private suspend fun attemptMoveBack(): String? {
        val session = wallet.session
        val network = wallet.state.value.network
        val begun = mutex.withLock { beginMoveBack(session, network) } ?: return null

        // Found before but not known to have gone out: the same spend again.
        val savedSpendBytes = begun.record.spendHex?.let(::hexToBytes)
        val raw = if (savedSpendBytes != null) {
            begun.record.spendId?.let { savedId ->
                mutex.withLock { note(begun.trip(spendId = savedId), begun.tag, network) }
            }
            savedSpendBytes
        } else {
            // Null when the user paused or stopped the search. Nothing was sent.
            val found = find(begun, session, network) ?: run {
                if (thermalPaused) {
                    thermalPaused = false
                    return THERMAL_PAUSED
                }
                return null
            }
            // Kept before it is sent. From here on this is the vault's one spend.
            mutex.withLock {
                save(
                    begun.tag,
                    network,
                    begun.record.copy(
                        spendHex = found.rawTransactionHex,
                        spendId = found.txid,
                        checkpoint = null,
                        elapsedBeforePause = null,
                    ),
                )
                // Known as a move back before the wallet first sees it, so
                // it never arrives as a payment received.
                note(begun.trip(spendId = found.txid), begun.tag, network)
            }
            found.rawTransaction
        }
        // The wallet was deleted or switched during the search. The spend is
        // kept with its own wallet; the one open now has nothing to send.
        if (!isStill(session, network)) return null

        // Shown as on its way only once the server has taken it: until then
        // it may never leave this phone (no network, say), and the screen
        // says it is being sent, with nothing to press.
        isSending = true
        mutex.withLock {
            mutableState.update {
                it.copy(
                    status = begun.status(VaultStatus.Stage.Sending),
                    emptyAt = null,
                    isPreparingMoveBack = false,
                )
            }
        }
        return when (val outcome = wallet.broadcastRaw(raw, expectedNetwork = network)) {
            is RawBroadcastOutcome.Sent -> {
                mutex.withLock {
                    // A kept spend sent again is the same move back.
                    note(begun.trip(spendId = outcome.txid), begun.tag, network)
                    holdsResult = true
                    wallet.paymentNotifier?.vaultMoveSent(outcome.txid, (begun.amount - begun.fee).coerceAtLeast(0L))
                    mutableState.update { current ->
                        // A look at the wallet may have shown it out already, with its payment.
                        if (current.status?.stage == VaultStatus.Stage.Sending) {
                            current.copy(status = begun.status(VaultStatus.Stage.MovingOut, spendId = outcome.txid))
                        } else {
                            current
                        }
                    }
                }
                wallet.sync()
                null
            }
            RawBroadcastOutcome.Rejected -> {
                holdsResult = false
                mutableState.update { it.copy(search = null) }
                REJECTED
            }
            // It may never have left this phone, so it is not shown as on its
            // way. The same bytes are sent the next time.
            RawBroadcastOutcome.Unknown -> {
                holdsResult = false
                mutableState.update { it.copy(search = null) }
                NOT_KNOWN_SENT
            }
        }
    }

    /** The vault's one spend, as it was decided before the search. */
    private class Begun(
        val tag: String,
        val vault: Vault,
        val record: VaultRecord,
        val funding: VaultFunding,
        val amount: Long,
        val destination: String,
        val fee: Long,
        /** The block that took the bitcoin in, for the block card. */
        val inHeight: Long?,
    ) {
        /** The vault's trip, with its spend. */
        fun trip(spendId: String) = VaultTrip(funding.txid, spendId, amount, vault.level.bits)

        fun status(stage: VaultStatus.Stage, spendId: String? = null) = VaultStatus(
            stage = stage,
            spendId = spendId,
            amount = amount,
            fee = fee,
            address = vault.address,
            level = vault.level,
            expectedTries = vault.level.expectedTries,
            forgeryBits = vault.level.forgeryBits,
            inHeight = inHeight,
        )
    }

    /** Null when there is nothing to move back: no vault, or no coin in a block. */
    private suspend fun beginMoveBack(session: Int, network: BitcoinNetwork): Begun? {
        val mnemonic = words() ?: return null
        val tag = walletTag(mnemonic)
        var record = load(tag, network)
        val vault = vault(mnemonic, tag, network, record.index) ?: return null
        val coin = try {
            wallet.coinPaying(vault.scriptPubKey)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            null
        } ?: return null
        if (coin.spentBy != null || !coin.isConfirmed || !isStill(session, network)) return null

        // Where it pays and what it pays in fees are decided once and kept.
        // Asking the engine again with the same answers gives the same spend,
        // byte for byte, so a search that was paused can be resumed without
        // ever making a second, different spend.
        val funding = VaultFunding.of(coin.txid, coin.vout.toUInt(), coin.amountSats.toULong())
        var destination = record.destination
        var fee = record.fee
        if (destination == null || fee == null) {
            val rates = recentRates(network) ?: loadRates(network) ?: throw FeesUnavailable()
            val previewAddress = wallet.state.value.receiveAddress?.address
                ?: throw IllegalStateException("The wallet has no address.")
            if (!isStill(session, network)) return null
            val previewSize = vault.spendVirtualSize(VaultDestination.Address(previewAddress))
            val previewFee = fee(rates, previewSize)
            // The engine is asked what it makes of the request before a
            // dedicated address is reserved or kept. One it refuses (a fee as
            // large as the amount, say, after fees rose) leaves no address
            // consumed and no record saved, so the next attempt decides again.
            vault.requireSpendable(funding, VaultDestination.Address(previewAddress), previewFee.toULong())
            val reserved = wallet.reserveVaultReceiveAddress().address
            if (!isStill(session, network)) return null
            val reservedSize = vault.spendVirtualSize(VaultDestination.Address(reserved))
            destination = reserved
            fee = fee(rates, reservedSize)
            vault.requireSpendable(funding, VaultDestination.Address(destination), fee.toULong())
        } else if (record.spendHex == null) {
            vault.requireSpendable(funding, VaultDestination.Address(destination), fee.toULong())
        }
        if (record.destination != destination || record.fee != fee) {
            record = record.copy(destination = destination, fee = fee)
            save(tag, network, record)
        }
        return Begun(tag, vault, record, funding, coin.amountSats, destination, fee, height(coin.txid))
    }

    /** Runs the search. Null when it was paused or stopped by the user. */
    private suspend fun find(begun: Begun, session: Int, network: BitcoinNetwork): VaultSpend? {
        stopAsked = false
        isSearching = true
        thermalPaused = false
        val resumeCheckpoint = begun.record.checkpoint?.let(VaultSearchCheckpoint::decode)
        val resumedTries = resumeCheckpoint?.tries?.toLong() ?: 0L
        val priorElapsed = begun.record.elapsedBeforePause ?: 0.0
        val board = VaultSearchBoard.starting(
            level = begun.vault.level,
            resumedFrom = resumedTries,
            priorElapsedSeconds = priorElapsed,
        )
        val last = AtomicReference<VaultSearchProgress?>(null)
        lastCheckpointSavedAtMillis = monotonicMillis()
        try {
            mutex.withLock {
                mutableState.update {
                    it.copy(
                        status = begun.status(VaultStatus.Stage.Opening(tries = resumedTries)),
                        emptyAt = null,
                        search = board,
                        isPreparingMoveBack = false,
                    )
                }
            }
            return supervisorScope {
                // A child of this attempt that can be stopped by itself, and
                // whose refusal comes out of `await` without ending anything else.
                val running = async(searchContext) {
                    runInterruptible {
                        begun.vault.spend(
                            funding = begun.funding,
                            destination = VaultDestination.Address(begun.destination),
                            fee = begun.fee.toULong(),
                            options = VaultSpendOptions(resumeFrom = resumeCheckpoint),
                        ) { progress ->
                            last.set(progress)
                            searched(progress, begun, network, priorElapsed)
                        }
                    }
                }
                search = running
                if (stopAsked) running.cancel()
                try {
                    val spend = running.await()
                    // The last report is made before the spend is handed back, so it
                    // names the thread that found it and every piece gone through.
                    val report = last.get()
                    mutableState.update { current ->
                        val active = current.search ?: return@update current
                        current.copy(
                            search = active.copy(
                                lanes = report?.piecesByThread?.takeIf { it.isNotEmpty() } ?: active.lanes,
                                tries = report?.tries?.toLong() ?: spend.tries.toLong(),
                                resumedFrom = report?.resumedFrom?.toLong() ?: active.resumedFrom,
                                elapsedSeconds = report?.elapsed ?: active.elapsedSeconds,
                                triesPerSecond = report?.triesPerSecond ?: active.triesPerSecond,
                                foundBy = report?.foundBy ?: 0,
                                pieceSize = report?.pieceSize?.toLong() ?: active.pieceSize,
                            ),
                        )
                    }
                    spend
                } catch (cancellation: CancellationException) {
                    // Save the latest checkpoint only if the same wallet and network are still active
                    // and the record still exists on disk (never resurrect a deleted wallet's record).
                    val report = last.get()
                    if (report != null && report.checkpoint.tries > 0uL && isStill(session, network)) {
                        runCatching {
                            val key = storageKey(begun.tag, network)
                            val latest = withContext(workContext) { store.load(key)?.let(VaultRecord::decode) }
                            if (latest != null && latest.index == begun.record.index && latest.spendHex == null) {
                                save(
                                    begun.tag,
                                    network,
                                    latest.copy(
                                        checkpoint = report.checkpoint.encode(),
                                        elapsedBeforePause = priorElapsed + report.elapsed,
                                    ),
                                )
                            }
                        }
                    }
                    // The search was stopped, or everything was. Only the first is ours to take.
                    coroutineContext.ensureActive()
                    null
                }
            }
        } finally {
            search = null
            isSearching = false
            // A search that was paused or failed leaves nothing to show.
            mutableState.update { current ->
                if (current.search?.isFound == true) current else current.copy(search = null)
            }
        }
    }

    /** Called from a search thread, about ten times a second. */
    private fun searched(
        progress: VaultSearchProgress,
        begun: Begun,
        network: BitcoinNetwork,
        priorElapsed: Double,
    ) {
        val totalTries = (progress.resumedFrom + progress.tries).toLong()
        mutableState.update { current ->
            val status = current.status
            if (isSearching && status != null && status.stage is VaultStatus.Stage.Opening) {
                val active = current.search
                // Reports can arrive after the spend: the board it ended on stays.
                val updatedSearch = if (active != null && !active.isFound) {
                    active.copy(
                        lanes = progress.piecesByThread.takeIf { it.isNotEmpty() } ?: active.lanes,
                        tries = progress.tries.toLong(),
                        resumedFrom = progress.resumedFrom.toLong(),
                        elapsedSeconds = progress.elapsed,
                        triesPerSecond = progress.triesPerSecond,
                        pieceSize = progress.pieceSize.toLong(),
                    )
                } else {
                    active
                }
                current.copy(
                    status = status.copy(stage = VaultStatus.Stage.Opening(totalTries)),
                    search = updatedSearch,
                )
            } else {
                current
            }
        }
        // Periodically save the checkpoint so a sudden kill loses at most seconds.
        val now = monotonicMillis()
        if (progress.checkpoint.tries > 0uL && now - lastCheckpointSavedAtMillis >= CHECKPOINT_SAVE_MS) {
            lastCheckpointSavedAtMillis = now
            runCatching {
                val key = storageKey(begun.tag, network)
                val latest = store.load(key)?.let(VaultRecord::decode) ?: return@runCatching
                val existingTries = latest.checkpoint?.let(VaultSearchCheckpoint::decode)?.tries ?: 0uL
                if (latest.index == begun.record.index && latest.spendHex == null && progress.checkpoint.tries > existingTries) {
                    store.save(
                        key,
                        latest.copy(
                            checkpoint = progress.checkpoint.encode(),
                            elapsedBeforePause = priorElapsed + progress.elapsed,
                        ).encode(),
                    )
                }
            }
        }
        if (!thermalPaused && isThermallyCritical()) {
            thermalPaused = true
            pauseSearch()
        }
    }

    /**
     * Works the estimate out again from new rates without holding up the
     * screen or the next look at the wallet: the last one stays shown until
     * the new one is in, and one that cannot be loaded leaves it in place.
     */
    private fun renewEstimate(vault: Vault, tag: String, network: BitcoinNetwork, session: Int) {
        if (renewingEstimate?.isActive == true) return
        renewingEstimate = scope.launch {
            val estimate = estimateFee(vault, network) ?: return@launch
            mutex.withLock {
                // Cleared meanwhile: another wallet or vault is on screen.
                if (!isStill(session, network) || mutableState.value.feeEstimate == null) return@withLock
                val feeDecided = load(tag, network).fee != null
                mutableState.update { state ->
                    val moveBack = estimate.moveBack ?: return@update state.copy(moveInFee = estimate.moveIn)
                    // On screen at once, unless the vault moved on or its fee was decided meanwhile.
                    val shown = state.status?.takeIf {
                        !feeDecided && it.address == vault.address &&
                            (it.stage == VaultStatus.Stage.Protected || it.stage == VaultStatus.Stage.MovingIn)
                    }
                    state.copy(
                        feeEstimate = moveBack,
                        moveInFee = estimate.moveIn,
                        status = shown?.copy(fee = moveBack) ?: state.status,
                    )
                }
            }
        }
    }

    /** The rates the estimate on screen came from, while they are recent enough to pay by. */
    private fun recentRates(network: BitcoinNetwork): FeeRates? =
        knownRates
            ?.takeIf { it.network == network && monotonicMillis() - it.atMillis in 0..RATES_MAX_AGE_MS }
            ?.rates

    /** Asks the server for the going fees, and keeps them for [recentRates]. */
    private suspend fun loadRates(network: BitcoinNetwork): FeeRates? {
        val rates = wallet.feeRates() ?: return null
        // Another network's fees, if the wallet was switched while it was asked.
        if (wallet.state.value.network != network) return null
        knownRates = KnownRates(rates, network, monotonicMillis())
        return rates
    }

    /**
     * What the going fees make of the vault's two payments: [moveBack], what
     * its spend would pay (null when its size cannot be worked out yet), and
     * [moveIn], about what the payment into it pays.
     */
    private class FeeEstimate(val moveBack: Long?, val moveIn: Long) {
        /** The estimate on [state]; one with no spend size keeps the last for moving back. */
        fun appliedTo(state: VaultState): VaultState =
            state.copy(feeEstimate = moveBack ?: state.feeEstimate, moveInFee = moveIn)
    }

    /** Null when the going fees cannot be loaded. */
    private suspend fun estimateFee(vault: Vault, network: BitcoinNetwork): FeeEstimate? {
        val rates = recentRates(network) ?: loadRates(network) ?: return null
        val moveIn = moveInFee(rates)
        val destination = wallet.state.value.receiveAddress?.address ?: return FeeEstimate(null, moveIn)
        val size = runCatching { vault.spendVirtualSize(VaultDestination.Address(destination)) }.getOrNull()
        return FeeEstimate(size?.let { fee(rates, it) }, moveIn)
    }

    private class FeesUnavailable : Exception()

    // endregion

    // region The vault and what is kept about it

    private suspend fun words(): String? = withContext(workContext) { wallet.backupMnemonic() }

    private suspend fun vault(
        mnemonic: String,
        tag: String,
        network: BitcoinNetwork,
        index: Int,
    ): Vault? {
        val key = vaultKey(tag, network, index)
        made[key]?.let { return it }
        val vaultNetwork = VaultNetwork.of(network.id) ?: return null
        val vault = withContext(workContext) {
            runCatching { Vault(entropy(mnemonic, network, index), level, vaultNetwork) }.getOrNull()
        } ?: return null
        if (made.size > 16) made.clear()
        made[key] = vault
        return vault
    }

    private fun vaultKey(tag: String, network: BitcoinNetwork, index: Int): String =
        "$tag.${network.id}.$index.${level.bits}"

    private fun storageKey(tag: String, network: BitcoinNetwork): String = "vault.v1.${network.id}.$tag"

    /**
     * Trips are kept apart from the vault's record, which is saved whole
     * from copies read earlier: a copy saved late never loses a trip.
     */
    private fun tripsKey(tag: String, network: BitcoinNetwork): String = "vault.trips.v1.${network.id}.$tag"

    private suspend fun loadTrips(tag: String, network: BitcoinNetwork): List<VaultTrip> = withContext(workContext) {
        VaultTrip.decode(store.load(tripsKey(tag, network)))
    }

    /** Keeps a trip, or what was learned about one, and shows it. */
    private suspend fun note(trip: VaultTrip, tag: String, network: BitcoinNetwork) {
        val trips = VaultMove.noting(trip, loadTrips(tag, network)) ?: return
        withContext(workContext) { store.save(tripsKey(tag, network), VaultTrip.encode(trips)) }
        show(trips)
    }

    private fun show(trips: List<VaultTrip>) {
        val index = VaultMove.index(trips)
        if (index != mutableState.value.moves) mutableState.update { it.copy(moves = index) }
    }

    private suspend fun load(tag: String, network: BitcoinNetwork): VaultRecord = withContext(workContext) {
        store.load(storageKey(tag, network))?.let(VaultRecord::decode) ?: VaultRecord()
    }

    private suspend fun save(tag: String, network: BitcoinNetwork, record: VaultRecord) = withContext(workContext) {
        store.save(storageKey(tag, network), record.encode())
    }

    // endregion

    internal data class DiscoveredVault(
        val index: Int,
        val vault: Vault,
        val coin: ScriptCoin,
    )

    internal data class ForwardScanResult(
        val passedOver: List<DiscoveredVault>,
        val active: DiscoveredVault?,
        val nextIndex: Int,
        val exhaustedGap: Boolean,
    )

    companion object {
        /** Vault strength: level 80 is Espresso's default (1 in 2^80 per try). */
        val LEVEL: VaultLevel = VaultLevel.LEVEL_80

        /**
         * How many consecutive unused vault indices discovery walks past before
         * deciding there are no further vaults, matching BIP84's stop gap.
         */
        const val STOP_GAP: Int = 20

        /**
         * Walks vault indices from [startIndex], skipping up to [stopGap]
         * consecutive unused indices so an empty index never hides vaults
         * funded after it.
         */
        internal fun scanForward(
            startIndex: Int,
            holdsResult: Boolean,
            coinsByScript: Map<String, ScriptCoin>,
            stopGap: Int = STOP_GAP,
            deriveVault: (Int) -> Vault?,
        ): ForwardScanResult {
            if (coinsByScript.isEmpty()) {
                return ForwardScanResult(emptyList(), active = null, nextIndex = startIndex, exhaustedGap = false)
            }
            val remaining = HashMap(coinsByScript)
            val passedOver = ArrayList<DiscoveredVault>()
            var probe = startIndex
            var consecutiveMisses = 0
            var lastMatchedIndex: Int? = null

            while (remaining.isNotEmpty() && consecutiveMisses < stopGap) {
                val vault = deriveVault(probe) ?: break
                val coin = remaining.remove(vault.scriptPubKey.toHex())
                if (coin != null) {
                    consecutiveMisses = 0
                    lastMatchedIndex = probe
                    val entry = DiscoveredVault(index = probe, vault = vault, coin = coin)
                    val shouldHold = holdsResult && probe == startIndex
                    if (coin.spentBy != null && coin.isSpendConfirmed && !shouldHold) {
                        passedOver.add(entry)
                        probe += 1
                        continue
                    }
                    return ForwardScanResult(
                        passedOver = passedOver,
                        active = entry,
                        nextIndex = probe,
                        exhaustedGap = false,
                    )
                }
                consecutiveMisses += 1
                probe += 1
            }

            val nextIndex = lastMatchedIndex?.plus(1) ?: startIndex
            val exhaustedGap = remaining.isNotEmpty() && consecutiveMisses >= stopGap
            return ForwardScanResult(
                passedOver = passedOver,
                active = null,
                nextIndex = nextIndex,
                exhaustedGap = exhaustedGap,
            )
        }

        /**
         * How old the fees the screen's estimate came from may be and still be
         * what moving back pays: about one block. Older, the server is asked again.
         */
        const val RATES_MAX_AGE_MS = 10 * 60_000L

        private const val CHECKPOINT_SAVE_MS: Long = 2_000L

        /**
         * The least a vault's spend pays for each virtual byte. Its fee can
         * never be raised afterwards: that would take a second, different spend.
         */
        const val MINIMUM_FEE_RATE: Double = 2.0

        /** The least a vault takes, in sat, whatever the fees are. */
        const val LEAST_AMOUNT: Long = 10_000L

        const val FEES_UNAVAILABLE = "Couldn't load network fees. Try again."
        const val REJECTED =
            "The network did not take the payment. The bitcoin is still in the vault. Try again later."
        const val NOT_KNOWN_SENT = "Couldn't reach the server, so the payment may not have gone out. Try again."
        const val FAILED = "Couldn't move the bitcoin back. Try again."
        const val THERMAL_PAUSED = "Paused while your phone cools down. You can resume anytime."

        private const val KWU_PER_VB = 250.0
        private const val TEN_MINUTES_MS = 10 * 60 * 1000L

        /**
         * About the size of the payment that moves bitcoin in, in virtual
         * bytes: one of the wallet's own inputs, the vault's output and change.
         */
        const val MOVE_IN_VIRTUAL_SIZE: Double = 153.0

        /**
         * About what the payment that moves bitcoin in pays the network: the
         * normal rate, the speed Send starts on, on [MOVE_IN_VIRTUAL_SIZE],
         * never under 1 sat/vB, rounded up to a whole satoshi.
         */
        fun moveInFee(rates: FeeRates): Long {
            val normal = (rates.satPerKwu(FeeSpeed.Normal) / KWU_PER_VB)
                .takeIf { it.isFinite() }
                ?.coerceIn(FeeEstimates.MIN_SAT_PER_VB, FeeEstimates.MAX_SAT_PER_VB)
                ?: FeeEstimates.MIN_SAT_PER_VB
            return ceil(normal * MOVE_IN_VIRTUAL_SIZE).toLong()
        }

        /**
         * What a vault's spend of [virtualSize] virtual bytes pays: the fast
         * rate, and never less than [MINIMUM_FEE_RATE], rounded up to a
         * whole satoshi.
         */
        fun fee(rates: FeeRates, virtualSize: Int): Long {
            val fast = (rates.satPerKwu(FeeSpeed.Fast) / KWU_PER_VB)
                .takeIf { it.isFinite() }
                ?.coerceIn(MINIMUM_FEE_RATE, FeeEstimates.MAX_SAT_PER_VB)
                ?: MINIMUM_FEE_RATE
            return ceil(fast * virtualSize.coerceAtLeast(1)).toLong()
        }

        /**
         * The 32 bytes a vault is made from: the wallet's words, the network
         * and the vault's number, through HKDF-SHA256. Version 1; never
         * change it, or the words stop bringing old vaults back, and stop
         * giving the same vault as on iPhone.
         */
        fun entropy(mnemonic: String, network: BitcoinNetwork, index: Int): ByteArray =
            VaultEntropy.fromWords(mnemonic, checkNotNull(VaultNetwork.of(network.id)), index)

        /**
         * Tells one wallet's records from another's without saying anything
         * about its words.
         */
        internal fun walletTag(mnemonic: String): String =
            MessageDigest.getInstance("SHA-256")
                .digest(("felt vault record|" + VaultEntropy.normalize(mnemonic)).toByteArray(Charsets.UTF_8))
                .take(8)
                .joinToString("") { "%02x".format(it) }

        internal fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

        internal fun hexToBytes(hex: String): ByteArray? {
            if (hex.length % 2 != 0) return null
            val bytes = ByteArray(hex.length / 2)
            for (index in bytes.indices) {
                val high = Character.digit(hex[2 * index], 16)
                val low = Character.digit(hex[2 * index + 1], 16)
                if (high < 0 || low < 0) return null
                bytes[index] = ((high shl 4) or low).toByte()
            }
            return bytes
        }
    }
}
