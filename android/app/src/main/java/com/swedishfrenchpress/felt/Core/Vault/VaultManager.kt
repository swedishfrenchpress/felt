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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.swedishfrenchpress.felt.Core.AppLogger
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.Bitcoin.FeeRates
import com.swedishfrenchpress.felt.Core.Bitcoin.FeeSpeed
import com.swedishfrenchpress.felt.Core.Bitcoin.RawBroadcastOutcome
import com.swedishfrenchpress.felt.Core.Trezor.TrezorError
import com.swedishfrenchpress.felt.Core.Trezor.TrezorPromptStep
import com.swedishfrenchpress.felt.Core.Trezor.TrezorVaultKeyProvider
import com.swedishfrenchpress.felt.Core.WalletManager
import com.swedishfrenchpress.felt.vaultkit.Vault
import com.swedishfrenchpress.felt.vaultkit.VaultDestination
import com.swedishfrenchpress.felt.vaultkit.VaultEntropy
import com.swedishfrenchpress.felt.vaultkit.VaultError
import com.swedishfrenchpress.felt.vaultkit.VaultFunding
import com.swedishfrenchpress.felt.vaultkit.VaultLevel
import com.swedishfrenchpress.felt.vaultkit.VaultNetwork
import com.swedishfrenchpress.felt.vaultkit.VaultSearchCheckpoint
import com.swedishfrenchpress.felt.vaultkit.VaultSearchProgress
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
    /**
     * Espresso's list of vault spends, handed every vault of this wallet
     * from the moment its spend exists. Null in tests that leave it out.
     */
    private val espresso: EspressoChecks? = null,
    /**
     * Optional USB-C Trezor provider for hardware-locked vaults. Null in tests
     * that do not exercise Trezor vaults.
     */
    private val trezorKeyProvider: TrezorVaultKeyProvider? = null,
    /**
     * How long the Trezor sheet stays on its finished key before the screen
     * moves on, in milliseconds. Tests pass zero.
     */
    private val trezorDoneBeatMillis: Long = TREZOR_DONE_BEAT_MILLIS,
) {
    private val mutableState = MutableStateFlow(VaultState())

    /** The vault as the screens draw it. */
    val state: StateFlow<VaultState> = mutableState.asStateFlow()

    /** Levels checked when looking for a vault at an index. */
    private val candidateLevels: List<VaultLevel> =
        if (level == LEVEL) AVAILABLE_LEVELS else listOf(level)

    /**
     * Held whenever the vault's state is worked out or changed, so that one
     * look at the wallet is finished before the next begins. The search
     * itself, and the wait for the server, run outside it.
     */
    private val mutex = Mutex()
    private var following: Job? = null
    private var moveBackJob: Job? = null
    private var trezorJob: Job? = null
    private var lastTrezorRetry: (() -> Unit)? = null

    @Volatile
    private var search: Deferred<*>? = null

    @Volatile
    private var isSearching = false

    /** The found spend is with the server, which has not answered yet. */
    @Volatile
    private var isSending = false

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

    // region Following the wallet

    /**
     * Follows the wallet: the vault is looked at again whenever the wallet's
     * payments or network change, or another wallet takes its place.
     */
    fun start() {
        if (following?.isActive == true) return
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

    /**
     * Chooses the security level for the next empty vault. Ignored once
     * bitcoin is in the vault, because the level is locked in the address.
     */
    fun selectLevel(newLevel: VaultLevel) {
        if (newLevel !in candidateLevels) return
        if (mutableState.value.status != null) return
        mutableState.update { it.copy(selectedLevel = newLevel) }
        scope.launch {
            mutex.withLock {
                if (mutableState.value.status != null) return@withLock
                val walletState = wallet.state.value
                val isOpen = walletState.isRuntimeReady && walletState.receiveAddress != null
                val mnemonic = if (isOpen && !walletState.needsOnboarding) words() else null
                if (mnemonic != null) {
                    val tag = walletTag(mnemonic)
                    val record = load(tag, walletState.network)
                    if (record.levelBits != newLevel.bits) {
                        save(tag, walletState.network, record.copy(levelBits = newLevel.bits))
                    }
                }
                look()
            }
        }
    }

    /**
     * Chooses whether the next empty vault is unlocked by this phone's 12 words
     * or by a USB-C Trezor. Ignored once bitcoin is in the vault.
     */
    fun selectKeySource(source: VaultKeySource) {
        if (mutableState.value.status != null) return
        if (mutableState.value.selectedKeySource == source) return
        mutableState.update { it.copy(selectedKeySource = source) }
        scope.launch {
            mutex.withLock {
                if (mutableState.value.status != null) return@withLock
                val walletState = wallet.state.value
                val isOpen = walletState.isRuntimeReady && walletState.receiveAddress != null
                val mnemonic = if (isOpen && !walletState.needsOnboarding) words() else null
                if (mnemonic != null) {
                    val tag = walletTag(mnemonic)
                    val record = load(tag, walletState.network)
                    if (record.keySource != source) {
                        save(tag, walletState.network, record.copy(keySource = source))
                    }
                }
                look()
            }
        }
    }

    /**
     * Connects to a USB-C Trezor to derive the public watch-only address for
     * the next Trezor-locked vault, then immediately wipes the temporary
     * secrets from RAM and calls [onReady] with the address to fund.
     *
     * The Trezor gives the same vault for the same number every time, on any
     * phone, and only this phone's record says which numbers were used. So
     * before a vault is kept or offered, the server is asked whether anybody
     * has paid it before. One that was paid is passed over, at once and for
     * good, and the Trezor is asked for the next number, which it confirms
     * again. While the server cannot say, nothing is kept and nothing is
     * offered.
     */
    fun prepareTrezorVault(onReady: (String) -> Unit) {
        if (trezorJob?.isActive == true) return
        if (mutableState.value.status != null) return
        val provider = trezorKeyProvider ?: run {
            mutableState.update { it.copy(errorMessage = TREZOR_UNAVAILABLE) }
            return
        }
        lastTrezorRetry = { prepareTrezorVault(onReady) }
        trezorJob = scope.launch {
            val session = wallet.session
            val network = wallet.state.value.network
            val mnemonic = words() ?: return@launch
            val tag = walletTag(mnemonic)
            val chosenLevel = if (level != LEVEL) level else mutableState.value.selectedLevel
            val vaultNetwork = VaultNetwork.of(network.id) ?: return@launch
            // One number gives one set of secrets, and a different vault of
            // them at each level. Whichever level it was used at, the number
            // is used: the chosen level's vault first, then the others'.
            val levels = listOf(chosenLevel) + candidateLevels.filter { it != chosenLevel }

            // The number just found used, while the next one is asked for.
            var skipped: Int? = null
            fun show(step: TrezorPromptStep, isCheckingUse: Boolean = false) = mutableState.update {
                it.copy(
                    trezorSheet = TrezorSheetState(
                        purpose = TrezorSheetState.Purpose.PrepareVault,
                        step = step,
                        skippedUsedVault = skipped,
                        isCheckingUse = isCheckingUse,
                    ),
                )
            }
            mutableState.update { it.copy(errorMessage = null) }
            show(TrezorPromptStep.WaitingForDevice)

            try {
                var index = load(tag, network).trezorIndex
                var usedThisAttempt = 0
                while (true) {
                    val derived = provider.deriveVaultEntropy(network, index) { step -> show(step) }
                    // Only what is public about each vault outlives the 32 bytes.
                    val candidates = try {
                        val destination = wallet.state.value.receiveAddress?.address
                        withContext(workContext) {
                            levels.mapNotNull { candidateLevel ->
                                val ephemeral = try {
                                    Vault(derived.entropy, candidateLevel, vaultNetwork)
                                } catch (error: VaultError) {
                                    // No vault can be made of these bytes at
                                    // another level, so none was ever paid.
                                    if (candidateLevel == chosenLevel) throw error
                                    return@mapNotNull null
                                }
                                TrezorCandidate(
                                    level = candidateLevel,
                                    address = ephemeral.address,
                                    scriptPubKey = ephemeral.scriptPubKey,
                                    spendVirtualSize = destination?.let { to ->
                                        runCatching { ephemeral.spendVirtualSize(VaultDestination.Address(to)) }.getOrNull()
                                    } ?: DEFAULT_SPEND_VSIZE,
                                )
                            }
                        }
                    } finally {
                        derived.wipe()
                    }
                    if (!isStill(session, network)) {
                        mutableState.update { it.copy(trezorSheet = null) }
                        return@launch
                    }

                    show(mutableState.value.trezorSheet?.step ?: TrezorPromptStep.WaitingForDevice, isCheckingUse = true)
                    val use = try {
                        trezorVaultUse(candidates)
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (error: Exception) {
                        if (!isStill(session, network)) {
                            mutableState.update { it.copy(trezorSheet = null) }
                            return@launch
                        }
                        // Only what kind of failure it was: never the address asked about.
                        AppLogger.wallet.error(
                            "Could not check whether a Trezor vault was used (${error::class.java.simpleName})",
                        )
                        throw TrezorPrepareFailure(TREZOR_USE_UNKNOWN)
                    }
                    if (!isStill(session, network)) {
                        mutableState.update { it.copy(trezorSheet = null) }
                        return@launch
                    }

                    when (use) {
                        is TrezorVaultUse.Unused, is TrezorVaultUse.Holding -> {
                            // A vault the wallet's own history shows still
                            // holding its payment is the wallet's vault: it
                            // is shown, and never offered for a second one.
                            val kept = (use as? TrezorVaultUse.Holding)?.candidate ?: candidates.first()
                            mutex.withLock {
                                val latest = load(tag, network)
                                // The record never goes back to an earlier number.
                                if (latest.trezorIndex > index) throw TrezorPrepareFailure(TREZOR_FAILED)
                                save(
                                    tag,
                                    network,
                                    latest.copy(
                                        keySource = VaultKeySource.Trezor,
                                        levelBits = kept.level.bits,
                                        trezorIndex = index,
                                        trezorAddress = kept.address,
                                        trezorScriptPubKeyHex = kept.scriptPubKey.toHex(),
                                        trezorLevelBits = kept.level.bits,
                                        trezorDeviceName = derived.deviceName,
                                        trezorSpendVirtualSize = kept.spendVirtualSize,
                                    ),
                                )
                                look()
                            }
                            lastTrezorRetry = null
                            trezorDone(TrezorSheetState.Purpose.PrepareVault)
                            if (use is TrezorVaultUse.Unused) onReady(kept.address)
                            return@launch
                        }

                        TrezorVaultUse.Used -> {
                            // Kept at once, so that an attempt given up from
                            // here on never comes back to the used number.
                            val next = mutex.withLock {
                                val latest = load(tag, network)
                                val next = maxOf(index + 1, latest.trezorIndex)
                                if (latest.trezorIndex < next) {
                                    save(
                                        tag,
                                        network,
                                        latest.copy(
                                            trezorIndex = next,
                                            trezorAddress = null,
                                            trezorScriptPubKeyHex = null,
                                            trezorLevelBits = null,
                                            trezorSpendVirtualSize = null,
                                        ),
                                    )
                                }
                                // An address made ready for the used number is offered no longer.
                                look()
                                next
                            }
                            usedThisAttempt += 1
                            if (usedThisAttempt >= MAX_USED_TREZOR_VAULTS) {
                                throw TrezorPrepareFailure(TREZOR_TOO_MANY_USED)
                            }
                            skipped = index
                            index = next
                            show(TrezorPromptStep.WaitingForDevice)
                        }
                    }
                }
            } catch (cancellation: CancellationException) {
                mutableState.update { it.copy(trezorSheet = null) }
                throw cancellation
            } catch (cancelled: TrezorError.Cancelled) {
                mutableState.update { it.copy(trezorSheet = null) }
            } catch (error: Exception) {
                AppLogger.wallet.error("Preparing Trezor vault failed", error)
                val message = when (error) {
                    is TrezorError -> error.message
                    is TrezorPrepareFailure -> error.message
                    else -> TREZOR_FAILED
                }
                mutableState.update { current ->
                    val step = current.trezorSheet?.step ?: TrezorPromptStep.WaitingForDevice
                    current.copy(
                        trezorSheet = TrezorSheetState(
                            purpose = TrezorSheetState.Purpose.PrepareVault,
                            step = step,
                            error = message,
                        ),
                    )
                }
            }
        }
    }

    /** What is public about the vault one Trezor number gives at one level. Nothing secret. */
    private class TrezorCandidate(
        val level: VaultLevel,
        val address: String,
        val scriptPubKey: ByteArray,
        val spendVirtualSize: Int,
    )

    /** Whether the vaults one Trezor number gives may still be paid. */
    private sealed interface TrezorVaultUse {
        /** Nobody has paid any of them. */
        data object Unused : TrezorVaultUse

        /** One of them was paid before, by this wallet or by anyone. */
        data object Used : TrezorVaultUse

        /** This wallet paid [candidate], and its bitcoin has not finished moving back. */
        class Holding(val candidate: TrezorCandidate) : TrezorVaultUse
    }

    /**
     * Whether the vaults of one Trezor number were paid before. The wallet's
     * own history is read first: it knows its own vault, which is shown
     * instead of passed over. Then the server is asked about each address,
     * as it knows the payments everybody made. Throws when the server cannot
     * say.
     */
    private suspend fun trezorVaultUse(candidates: List<TrezorCandidate>): TrezorVaultUse {
        var paidBefore = false
        for (candidate in candidates) {
            val coin = wallet.coinPaying(candidate.scriptPubKey) ?: continue
            if (coin.spentBy == null || !coin.isSpendConfirmed) return TrezorVaultUse.Holding(candidate)
            paidBefore = true
        }
        if (paidBefore) return TrezorVaultUse.Used
        for (candidate in candidates) {
            if (wallet.addressIsUsed(candidate.address)) return TrezorVaultUse.Used
        }
        return TrezorVaultUse.Unused
    }

    /**
     * The Trezor has answered. The sheet stays on its finished key for a
     * moment and then closes, so that what the screen does next is seen to
     * follow from the confirmation. Dismissing the sheet meanwhile cancels
     * the job, and nothing after this runs.
     */
    private suspend fun trezorDone(purpose: TrezorSheetState.Purpose) {
        mutableState.update { current ->
            val step = current.trezorSheet?.step ?: TrezorPromptStep.WaitingForDevice
            current.copy(trezorSheet = TrezorSheetState(purpose = purpose, step = step, isDone = true))
        }
        if (trezorDoneBeatMillis > 0) delay(trezorDoneBeatMillis)
        mutableState.update { it.copy(trezorSheet = null) }
    }

    /** A plain reason preparing a Trezor vault stopped, for the sheet. */
    private class TrezorPrepareFailure(override val message: String) : Exception(message)

    /** Dismisses the Trezor USB sheet and cancels any active hardware request. */
    fun dismissTrezorSheet() {
        trezorJob?.cancel()
        trezorJob = null
        lastTrezorRetry = null
        mutableState.update { it.copy(trezorSheet = null) }
    }

    /** Retries the most recent Trezor prepare or unlock flow after an error. */
    fun retryTrezor() {
        val retry = lastTrezorRetry ?: return
        trezorJob?.cancel()
        trezorJob = null
        retry()
    }

    /** Reads the vault's state from the wallet's record of its payments. */
    suspend fun refresh() {
        mutex.withLock { look() }
    }

    private suspend fun look() {
        val walletState = wallet.state.value
        val session = wallet.session
        val network = walletState.network
        // A wallet that is open has an address to show.
        val isOpen = walletState.isRuntimeReady && walletState.receiveAddress != null
        val mnemonic = if (isOpen && !walletState.needsOnboarding) words() else null
        if (mnemonic == null) {
            espresso?.use(owner = null, network = BitcoinNetwork.Bitcoin)
            forget()
            return
        }
        val tag = walletTag(mnemonic)
        val owner = "$tag.${network.id}"
        espresso?.use(owner = owner, network = network)
        var record = load(tag, network)
        val savedLevel = record.levelBits?.let(VaultLevel::of)?.takeIf { it in candidateLevels }
        if (savedLevel != null && mutableState.value.selectedLevel != savedLevel) {
            mutableState.update { it.copy(selectedLevel = savedLevel) }
        }
        if (mutableState.value.status == null && mutableState.value.selectedKeySource != record.keySource) {
            mutableState.update { it.copy(selectedKeySource = record.keySource) }
        }
        registerEarlierVaults(mnemonic, network, below = record.index, owner = owner, session = session)
        if (!isStill(session, network)) return

        // Watch-only check for a funded Trezor-locked vault: no secrets sit on the phone.
        if (record.trezorScriptPubKeyHex != null && record.trezorAddress != null) {
            val trezorScript = hexToBytes(record.trezorScriptPubKeyHex!!)
            if (trezorScript != null) {
                val trezorCoin = try {
                    wallet.coinPaying(trezorScript)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (error: Exception) {
                    return
                }
                if (!isStill(session, network)) return
                if (trezorCoin != null) {
                    val trezorLevel = record.trezorLevelBits?.let(VaultLevel::of)
                        ?: record.levelBits?.let(VaultLevel::of)
                        ?: level
                    val trezorKey = "trezor.$tag.${network.id}.${record.trezorIndex}.${trezorLevel.bits}"
                    if (trezorKey != shownKey) {
                        shownKey = trezorKey
                        holdsResult = false
                        if (passedOver.first != owner) passedOver = owner to emptySet()
                        mutableState.value = VaultState(
                            selectedLevel = mutableState.value.selectedLevel,
                            selectedKeySource = VaultKeySource.Trezor,
                            address = record.trezorAddress,
                            usedAddresses = passedOver.second,
                            trezorSheet = mutableState.value.trezorSheet,
                        )
                    }
                    val spend = trezorCoin.spentBy
                    if (spend != null) {
                        espresso?.watch(
                            funding = trezorCoin.txid,
                            spend = spend,
                            spendConfirmed = trezorCoin.isSpendConfirmed,
                            spendHeight = height(spend),
                        )
                    }
                    if (trezorCoin.spentBy != null && trezorCoin.isSpendConfirmed && !holdsResult) {
                        passedOver = passedOver.first to (passedOver.second + record.trezorAddress!!)
                        val nextLevelBits = mutableState.value.selectedLevel.bits.takeIf { it != level.bits && level == LEVEL }
                        record = record.copy(
                            destination = null,
                            fee = null,
                            spendHex = null,
                            checkpoint = null,
                            elapsedBeforePause = null,
                            levelBits = nextLevelBits,
                            trezorIndex = record.trezorIndex + 1,
                            trezorAddress = null,
                            trezorScriptPubKeyHex = null,
                            trezorLevelBits = null,
                            trezorSpendVirtualSize = null,
                        )
                        save(tag, network, record)
                    } else {
                        if (record.fee == null && mutableState.value.feeEstimate == null && trezorCoin.spentBy == null) {
                            val estimate = estimateFeeBySize(record.trezorSpendVirtualSize ?: DEFAULT_SPEND_VSIZE)
                            if (!isStill(session, network)) return
                            mutableState.update { it.copy(feeEstimate = estimate) }
                        }
                        val stage = when {
                            trezorCoin.spentBy != null ->
                                if (trezorCoin.isSpendConfirmed) VaultStatus.Stage.MovedOut else VaultStatus.Stage.MovingOut
                            isSearching && mutableState.value.status?.stage is VaultStatus.Stage.Opening -> return
                            isSending -> return
                            trezorCoin.isConfirmed -> VaultStatus.Stage.Protected
                            else -> VaultStatus.Stage.MovingIn
                        }
                        var payment: VaultStatus.Payment? = null
                        val waitingOn = when (stage) {
                            VaultStatus.Stage.MovingIn -> trezorCoin.txid
                            VaultStatus.Stage.MovingOut -> trezorCoin.spentBy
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
                        val savedCheckpoint = record.checkpoint?.let(VaultSearchCheckpoint::decode)
                        val pausedTries = savedCheckpoint?.tries?.toLong()
                            ?.takeIf { stage == VaultStatus.Stage.Protected && record.spendHex == null && it > 0L }
                        mutableState.update {
                            it.copy(
                                status = VaultStatus(
                                    stage = stage,
                                    payment = payment,
                                    spendId = trezorCoin.spentBy,
                                    amount = trezorCoin.amountSats,
                                    fee = record.fee ?: it.feeEstimate ?: 0L,
                                    address = record.trezorAddress!!,
                                    level = trezorLevel,
                                    expectedTries = trezorLevel.expectedTries,
                                    forgeryBits = trezorLevel.forgeryBits,
                                    pausedTries = pausedTries,
                                    inHeight = height(trezorCoin.txid),
                                    outHeight = height(trezorCoin.spentBy),
                                    keySource = VaultKeySource.Trezor,
                                    trezorDeviceName = record.trezorDeviceName,
                                ),
                                address = record.trezorAddress,
                                emptyAt = null,
                                isTrezorPrepared = false,
                                errorMessage = it.errorMessage.takeIf { trezorCoin.spentBy == null },
                            )
                        }
                        return
                    }
                }
            }
        }

        // A vault that was used up makes way for the next one. After a
        // restore on a new phone that is every vault the wallet ever used, so
        // they are passed over here one after another, in this one look: a
        // used vault is never offered for a second payment.
        while (true) {
            val defaultForWallet = if (level != LEVEL) level else mutableState.value.selectedLevel
            val preferredLevel = record.levelBits?.let(VaultLevel::of)?.takeIf { it in candidateLevels }
                ?: defaultForWallet.takeIf { it in candidateLevels }
                ?: level
            val levelsToCheck = listOf(preferredLevel) + candidateLevels.filter { it != preferredLevel }

            var matched: Pair<Vault, com.swedishfrenchpress.felt.Core.Bitcoin.ScriptCoin>? = null
            for (candidateLevel in levelsToCheck) {
                val candidateVault = vault(mnemonic, tag, network, record.index, candidateLevel)
                if (candidateVault == null) {
                    forget()
                    return
                }
                val coin = try {
                    wallet.coinPaying(candidateVault.scriptPubKey)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (error: Exception) {
                    // No wallet is open to ask. Nothing is known, so nothing changes.
                    return
                }
                // The wallet may have been deleted or switched while it was asked.
                if (!isStill(session, network)) return
                if (coin != null) {
                    matched = candidateVault to coin
                    break
                }
            }

            val vault = matched?.first ?: vault(mnemonic, tag, network, record.index, preferredLevel)
            if (vault == null) {
                forget()
                return
            }
            val coin = matched?.second
            val keySource = if (coin != null) VaultKeySource.Phone else mutableState.value.selectedKeySource
            val trezorReadyAddress = record.trezorAddress?.takeIf {
                keySource == VaultKeySource.Trezor &&
                    record.trezorScriptPubKeyHex != null &&
                    record.trezorLevelBits == preferredLevel.bits
            }
            val key = vaultKey(tag, network, record.index, vault.level) + ".${keySource.name}.${trezorReadyAddress.orEmpty()}"
            if (key != shownKey) {
                // Another wallet, network, vault or selected level than the one on screen.
                shownKey = key
                holdsResult = false
                if (passedOver.first != owner) passedOver = owner to emptySet()
                mutableState.value = VaultState(
                    selectedLevel = mutableState.value.selectedLevel,
                    selectedKeySource = keySource,
                    address = if (keySource == VaultKeySource.Trezor && coin == null) trezorReadyAddress else vault.address,
                    usedAddresses = passedOver.second,
                    trezorSheet = mutableState.value.trezorSheet,
                    isTrezorPrepared = trezorReadyAddress != null,
                )
            }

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
                val activeAddress = if (keySource == VaultKeySource.Trezor) trezorReadyAddress else vault.address
                if (!isSearching) mutableState.update {
                    it.copy(
                        status = null,
                        selectedKeySource = keySource,
                        address = activeAddress,
                        emptyAt = walletState.transactions,
                        isTrezorPrepared = trezorReadyAddress != null,
                    )
                }
                // Known before the first payment in, for the least it may be.
                if (mutableState.value.feeEstimate == null) {
                    val estimate = estimateFee(vault)
                    if (!isStill(session, network)) return
                    mutableState.update { it.copy(feeEstimate = estimate) }
                }
                return
            }

            if (vault.level != level && record.levelBits != vault.level.bits) {
                record = record.copy(levelBits = vault.level.bits)
                save(tag, network, record)
            }

            if (coin.spentBy != null && coin.isSpendConfirmed && !holdsResult) {
                // Used up. Mark every level's address at this index as used so
                // switching levels never collides with an earlier vault.
                var used = passedOver.second
                for (candidateLevel in candidateLevels) {
                    val v = vault(mnemonic, tag, network, record.index, candidateLevel)
                    if (v != null) used = used + v.address
                }
                passedOver = passedOver.first to used
                val nextLevelBits = mutableState.value.selectedLevel.bits.takeIf { it != level.bits && level == LEVEL }
                record = record.copy(
                    index = record.index + 1,
                    destination = null,
                    fee = null,
                    spendHex = null,
                    levelBits = nextLevelBits,
                    checkpoint = null,
                    elapsedBeforePause = null,
                )
                save(tag, network, record)
                continue
            }
            if (record.fee == null && mutableState.value.feeEstimate == null && coin.spentBy == null) {
                val estimate = estimateFee(vault)
                if (!isStill(session, network)) return
                mutableState.update { it.copy(feeEstimate = estimate) }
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
            return
        }
    }

    /** No wallet is open: there is no vault to show. */
    private fun forget() {
        trezorJob?.cancel()
        trezorJob = null
        lastTrezorRetry = null
        shownKey = null
        passedOver = "" to emptySet()
        holdsResult = false
        mutableState.value = VaultState()
    }

    private fun isStill(session: Int, network: BitcoinNetwork): Boolean =
        wallet.session == session && wallet.state.value.network == network

    /** Wallets whose earlier vaults were handed to [espresso] this run. */
    private val espressoRegistered = mutableSetOf<String>()

    /**
     * The vaults this wallet used before the current one, handed to
     * [espresso] once per wallet each run, so their receipts show Espresso's
     * check too: a vault used up before Espresso's record was kept, or one
     * found again after a restore. Bitcoin's main network only.
     */
    private suspend fun registerEarlierVaults(
        mnemonic: String,
        network: BitcoinNetwork,
        below: Int,
        owner: String,
        session: Int,
    ) {
        val espresso = espresso ?: return
        if (below <= 0 || !espresso.isFollowing || owner in espressoRegistered) return
        val vaultNetwork = VaultNetwork.of(network.id) ?: return
        for (earlier in 0 until below) {
            for (candidateLevel in candidateLevels) {
                // Not kept in [made]: that holds the vault in use.
                val vault = withContext(workContext) {
                    runCatching { Vault(entropy(mnemonic, network, earlier), candidateLevel, vaultNetwork) }.getOrNull()
                } ?: continue
                val coin = try {
                    wallet.coinPaying(vault.scriptPubKey)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (error: Exception) {
                    // Not known now: tried again on the next look.
                    return
                }
                if (!isStill(session, network)) return
                val spend = coin?.spentBy
                if (coin != null && spend != null) {
                    espresso.watch(
                        funding = coin.txid,
                        spend = spend,
                        spendConfirmed = coin.isSpendConfirmed,
                        spendHeight = height(spend),
                    )
                    break
                }
            }
        }
        espressoRegistered += owner
    }

    /** The height of the block a transaction of this wallet is in, for the block card. */
    private fun height(txid: String?): Long? =
        txid?.let { id -> wallet.state.value.transactions.firstOrNull { it.id == id }?.confirmedHeight }

    // endregion

    // region Moving back

    /**
     * Finds the vault's spend on this phone and sends it. The whole amount,
     * less the fee, goes to the wallet's own address.
     *
     * For a Trezor-locked vault whose spend has not been found yet, opens the
     * Trezor USB sheet first to re-derive the vault's 32-byte entropy in RAM.
     */
    fun moveBack() {
        val current = mutableState.value.status ?: return
        if (current.stage != VaultStatus.Stage.Protected) return
        if (moveBackJob?.isActive == true || trezorJob?.isActive == true) return
        mutableState.update { it.copy(errorMessage = null) }
        if (current.keySource == VaultKeySource.Trezor) {
            lastTrezorRetry = { moveBack() }
            trezorJob = scope.launch { runTrezorMoveBack() }
        } else {
            moveBackJob = scope.launch { runMoveBack(preloadedTrezorVault = null) }
        }
    }

    /** Stops or pauses the search. Progress is saved in a checkpoint; nothing has been sent. */
    fun cancelSearch() {
        if (isSearching) search?.cancel()
    }

    /** Pauses the search cleanly (for example on Pause or when backgrounding). */
    fun pauseSearch() {
        cancelSearch()
    }

    /** The result has been seen. */
    fun finish() {
        scope.launch {
            mutex.withLock {
                holdsResult = false
                look()
            }
        }
    }

    private suspend fun runTrezorMoveBack() {
        val session = wallet.session
        val network = wallet.state.value.network
        val mnemonic = words() ?: return
        val tag = walletTag(mnemonic)
        val record = load(tag, network)

        // If the spend was already found earlier and only broadcast failed,
        // re-broadcast those exact bytes without prompting the Trezor again.
        if (record.spendHex != null) {
            runMoveBack(preloadedTrezorVault = null, rebroadcastTrezor = true)
            return
        }

        val provider = trezorKeyProvider ?: run {
            mutableState.update { it.copy(errorMessage = TREZOR_UNAVAILABLE) }
            return
        }
        val expectedScriptHex = record.trezorScriptPubKeyHex ?: run {
            mutableState.update { it.copy(errorMessage = FAILED) }
            return
        }
        val trezorLevel = record.trezorLevelBits?.let(VaultLevel::of)
            ?: record.levelBits?.let(VaultLevel::of)
            ?: level
        val vaultNetwork = VaultNetwork.of(network.id) ?: return

        mutableState.update {
            it.copy(
                trezorSheet = TrezorSheetState(
                    purpose = TrezorSheetState.Purpose.UnlockVault,
                    step = TrezorPromptStep.WaitingForDevice,
                ),
            )
        }

        val derived = try {
            provider.deriveVaultEntropy(network, record.trezorIndex) { step ->
                mutableState.update { current ->
                    current.copy(
                        trezorSheet = TrezorSheetState(
                            purpose = TrezorSheetState.Purpose.UnlockVault,
                            step = step,
                        ),
                    )
                }
            }
        } catch (cancellation: CancellationException) {
            mutableState.update { it.copy(trezorSheet = null) }
            throw cancellation
        } catch (cancelled: TrezorError.Cancelled) {
            mutableState.update { it.copy(trezorSheet = null) }
            return
        } catch (error: Exception) {
            AppLogger.wallet.error("Unlocking Trezor vault failed", error)
            val message = (error as? TrezorError)?.message ?: TREZOR_FAILED
            mutableState.update { current ->
                val step = current.trezorSheet?.step ?: TrezorPromptStep.WaitingForDevice
                current.copy(
                    trezorSheet = TrezorSheetState(
                        purpose = TrezorSheetState.Purpose.UnlockVault,
                        step = step,
                        error = message,
                    ),
                )
            }
            return
        }

        val ephemeral = try {
            withContext(workContext) {
                Vault(derived.entropy, trezorLevel, vaultNetwork)
            }
        } finally {
            derived.wipe()
        }
        if (ephemeral.scriptPubKey.toHex() != expectedScriptHex) {
            mutableState.update {
                it.copy(
                    trezorSheet = TrezorSheetState(
                        purpose = TrezorSheetState.Purpose.UnlockVault,
                        step = TrezorPromptStep.WaitingForDevice,
                        error = TrezorError.WrongDevice.message,
                    ),
                )
            }
            return
        }
        if (!isStill(session, network)) {
            mutableState.update { it.copy(trezorSheet = null) }
            return
        }
        lastTrezorRetry = null
        trezorDone(TrezorSheetState.Purpose.UnlockVault)
        runMoveBack(preloadedTrezorVault = ephemeral, rebroadcastTrezor = false)
    }

    private suspend fun runMoveBack(
        preloadedTrezorVault: Vault? = null,
        rebroadcastTrezor: Boolean = false,
    ) {
        val notice = try {
            attemptMoveBack(preloadedTrezorVault, rebroadcastTrezor)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: FeesUnavailable) {
            FEES_UNAVAILABLE
        } catch (error: Exception) {
            AppLogger.wallet.error("Moving bitcoin back from the vault failed", error)
            holdsResult = false
            (error as? VaultError)?.message ?: FAILED
        } finally {
            isSending = false
        }
        notice?.let { message -> mutableState.update { it.copy(errorMessage = message) } }
        refresh()
    }

    /** Null when the spend went out, or when there was nothing to say: otherwise why it did not. */
    private suspend fun attemptMoveBack(
        preloadedTrezorVault: Vault?,
        rebroadcastTrezor: Boolean,
    ): String? {
        val session = wallet.session
        val network = wallet.state.value.network
        val begun = mutex.withLock {
            beginMoveBack(session, network, preloadedTrezorVault, rebroadcastTrezor)
        } ?: return null

        // Found before but not known to have gone out: the same spend again.
        val raw = begun.record.spendHex?.let(::hexToBytes) ?: run {
            // Null when the user paused or stopped the search. Nothing was sent.
            val found = find(begun, network) ?: return null
            // Kept before it is sent. From here on this is the vault's one spend.
            mutex.withLock {
                save(
                    begun.tag,
                    network,
                    begun.record.copy(
                        spendHex = found.toHex(),
                        checkpoint = null,
                        elapsedBeforePause = null,
                    ),
                )
            }
            found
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
                it.copy(status = begun.status(VaultStatus.Stage.Sending), emptyAt = null)
            }
        }
        return when (wallet.broadcastRaw(raw)) {
            is RawBroadcastOutcome.Sent -> {
                mutex.withLock {
                    holdsResult = true
                    mutableState.update { current ->
                        // A look at the wallet may have shown it out already, with its payment.
                        if (current.status?.stage == VaultStatus.Stage.Sending) {
                            current.copy(status = begun.status(VaultStatus.Stage.MovingOut))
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
                REJECTED
            }
            // It may never have left this phone, so it is not shown as on its
            // way. The same bytes are sent the next time.
            RawBroadcastOutcome.Unknown -> {
                holdsResult = false
                NOT_KNOWN_SENT
            }
        }
    }

    /** The vault's one spend, as it was decided before the search. */
    private class Begun(
        val tag: String,
        val vault: Vault?,
        val address: String,
        val level: VaultLevel,
        val keySource: VaultKeySource,
        val trezorDeviceName: String?,
        val record: VaultRecord,
        val funding: VaultFunding,
        val amount: Long,
        val destination: String,
        val fee: Long,
        /** The block that took the bitcoin in, for the block card. */
        val inHeight: Long?,
    ) {
        fun status(stage: VaultStatus.Stage) = VaultStatus(
            stage = stage,
            amount = amount,
            fee = fee,
            address = address,
            level = level,
            expectedTries = level.expectedTries,
            forgeryBits = level.forgeryBits,
            inHeight = inHeight,
            keySource = keySource,
            trezorDeviceName = trezorDeviceName,
        )
    }

    /** Null when there is nothing to move back: no vault, or no coin in a block. */
    private suspend fun beginMoveBack(
        session: Int,
        network: BitcoinNetwork,
        preloadedTrezorVault: Vault?,
        rebroadcastTrezor: Boolean,
    ): Begun? {
        val mnemonic = words() ?: return null
        val tag = walletTag(mnemonic)
        var record = load(tag, network)

        if (preloadedTrezorVault != null || rebroadcastTrezor) {
            val scriptHex = record.trezorScriptPubKeyHex ?: return null
            val address = record.trezorAddress ?: return null
            val scriptPubKey = hexToBytes(scriptHex) ?: return null
            val trezorLevel = preloadedTrezorVault?.level
                ?: record.trezorLevelBits?.let(VaultLevel::of)
                ?: record.levelBits?.let(VaultLevel::of)
                ?: level
            val coin = try {
                wallet.coinPaying(scriptPubKey)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                null
            } ?: return null
            if (coin.spentBy != null || !coin.isConfirmed || !isStill(session, network)) return null

            var destination = record.destination
            var fee = record.fee
            if (destination == null || fee == null) {
                val vault = preloadedTrezorVault ?: return null
                val rates = wallet.feeRates() ?: throw FeesUnavailable()
                val receiveAddress = wallet.state.value.receiveAddress?.address
                    ?: throw IllegalStateException("The wallet has no address.")
                if (!isStill(session, network)) return null
                val size = vault.spendVirtualSize(VaultDestination.Address(receiveAddress))
                destination = receiveAddress
                fee = fee(rates, size)
            }
            val funding = VaultFunding.of(coin.txid, coin.vout.toUInt(), coin.amountSats.toULong())
            if (record.spendHex == null) {
                val vault = preloadedTrezorVault ?: return null
                vault.requireSpendable(funding, VaultDestination.Address(destination), fee.toULong())
            }
            if (record.destination != destination || record.fee != fee) {
                record = record.copy(destination = destination, fee = fee)
                save(tag, network, record)
            }
            return Begun(
                tag = tag,
                vault = preloadedTrezorVault,
                address = address,
                level = trezorLevel,
                keySource = VaultKeySource.Trezor,
                trezorDeviceName = record.trezorDeviceName,
                record = record,
                funding = funding,
                amount = coin.amountSats,
                destination = destination,
                fee = fee,
                inHeight = height(coin.txid),
            )
        }

        val defaultForWallet = if (level != LEVEL) level else mutableState.value.selectedLevel
        val preferredLevel = record.levelBits?.let(VaultLevel::of)?.takeIf { it in candidateLevels }
            ?: defaultForWallet.takeIf { it in candidateLevels }
            ?: level
        val levelsToCheck = listOf(preferredLevel) + candidateLevels.filter { it != preferredLevel }

        var matched: Pair<Vault, com.swedishfrenchpress.felt.Core.Bitcoin.ScriptCoin>? = null
        for (candidateLevel in levelsToCheck) {
            val candidateVault = vault(mnemonic, tag, network, record.index, candidateLevel) ?: continue
            val coin = try {
                wallet.coinPaying(candidateVault.scriptPubKey)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                null
            }
            if (coin != null) {
                matched = candidateVault to coin
                break
            }
        }
        val (vault, coin) = matched ?: return null
        if (coin.spentBy != null || !coin.isConfirmed || !isStill(session, network)) return null

        // Where it pays and what it pays in fees are decided once and kept.
        // Asking the engine again with the same answers gives the same spend,
        // byte for byte, so a search that was paused can be resumed without
        // ever making a second, different spend.
        var destination = record.destination
        var fee = record.fee
        if (destination == null || fee == null) {
            val rates = wallet.feeRates() ?: throw FeesUnavailable()
            val address = wallet.state.value.receiveAddress?.address ?: throw IllegalStateException("The wallet has no address.")
            if (!isStill(session, network)) return null
            val size = vault.spendVirtualSize(VaultDestination.Address(address))
            destination = address
            fee = fee(rates, size)
        }
        val funding = VaultFunding.of(coin.txid, coin.vout.toUInt(), coin.amountSats.toULong())
        if (record.spendHex == null) {
            // The engine is asked what it makes of the request before the
            // request is kept. One it refuses (a fee as large as the amount,
            // say, after fees rose) was never searched, so no spend exists
            // for it and the next attempt may decide again. Kept unseen, it
            // would hold the vault to a fee it can never pay.
            vault.requireSpendable(funding, VaultDestination.Address(destination), fee.toULong())
        }
        val desiredLevelBits = vault.level.bits.takeIf { it != level.bits } ?: record.levelBits
        if (record.destination != destination || record.fee != fee || record.levelBits != desiredLevelBits) {
            record = record.copy(levelBits = desiredLevelBits, destination = destination, fee = fee)
            save(tag, network, record)
        }
        return Begun(
            tag = tag,
            vault = vault,
            address = vault.address,
            level = vault.level,
            keySource = VaultKeySource.Phone,
            trezorDeviceName = null,
            record = record,
            funding = funding,
            amount = coin.amountSats,
            destination = destination,
            fee = fee,
            inHeight = height(coin.txid),
        )
    }

    /** Runs the search. Null when it was paused or stopped by the user. */
    private suspend fun find(begun: Begun, network: BitcoinNetwork): ByteArray? {
        val vault = begun.vault ?: return null
        isSearching = true
        val resumeCheckpoint = begun.record.checkpoint?.let(VaultSearchCheckpoint::decode)
        val resumedTries = resumeCheckpoint?.tries?.toLong() ?: 0L
        val priorElapsed = begun.record.elapsedBeforePause ?: 0.0
        val board = VaultSearchBoard.starting(
            level = begun.level,
            resumedFrom = resumedTries,
            priorElapsedSeconds = priorElapsed,
        )
        val last = AtomicReference<VaultSearchProgress?>(null)
        lastCheckpointSavedAtMillis = nowMillis()
        try {
            mutex.withLock {
                mutableState.update {
                    it.copy(
                        status = begun.status(VaultStatus.Stage.Opening(tries = resumedTries)),
                        emptyAt = null,
                        search = board,
                    )
                }
            }
            return supervisorScope {
                // A child of this attempt that can be stopped by itself, and
                // whose refusal comes out of `await` without ending anything else.
                val running = async(searchContext) {
                    runInterruptible {
                        vault.spend(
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
                    spend.rawTransaction
                } catch (cancellation: CancellationException) {
                    // Save the latest checkpoint so resuming picks up right where it left off.
                    val report = last.get()
                    if (report != null && report.checkpoint.tries > 0uL) {
                        val latest = load(begun.tag, network)
                        val sameVault = latest.index == begun.record.index && latest.trezorIndex == begun.record.trezorIndex
                        if (sameVault && latest.spendHex == null) {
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
        val now = nowMillis()
        if (progress.checkpoint.tries > 0uL && now - lastCheckpointSavedAtMillis >= CHECKPOINT_SAVE_MS) {
            lastCheckpointSavedAtMillis = now
            val key = storageKey(begun.tag, network)
            val latest = store.load(key)?.let(VaultRecord::decode) ?: return
            val existingTries = latest.checkpoint?.let(VaultSearchCheckpoint::decode)?.tries ?: 0uL
            val sameVault = latest.index == begun.record.index && latest.trezorIndex == begun.record.trezorIndex
            if (sameVault && latest.spendHex == null && progress.checkpoint.tries > existingTries) {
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

    private suspend fun estimateFee(vault: Vault): Long? {
        val rates = wallet.feeRates() ?: return null
        val destination = wallet.state.value.receiveAddress?.address ?: return null
        val size = runCatching { vault.spendVirtualSize(VaultDestination.Address(destination)) }.getOrNull() ?: return null
        return fee(rates, size)
    }

    private suspend fun estimateFeeBySize(virtualSize: Int): Long? {
        val rates = wallet.feeRates() ?: return null
        return fee(rates, virtualSize)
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
        vaultLevel: VaultLevel,
    ): Vault? {
        val key = vaultKey(tag, network, index, vaultLevel)
        made[key]?.let { return it }
        val vaultNetwork = VaultNetwork.of(network.id) ?: return null
        val vault = withContext(workContext) {
            runCatching { Vault(entropy(mnemonic, network, index), vaultLevel, vaultNetwork) }.getOrNull()
        } ?: return null
        if (made.size > 16) made.clear()
        made[key] = vault
        return vault
    }

    private fun vaultKey(tag: String, network: BitcoinNetwork, index: Int, vaultLevel: VaultLevel): String =
        "$tag.${network.id}.$index.${vaultLevel.bits}"

    private fun storageKey(tag: String, network: BitcoinNetwork): String = "vault.v1.${network.id}.$tag"

    private suspend fun load(tag: String, network: BitcoinNetwork): VaultRecord = withContext(workContext) {
        store.load(storageKey(tag, network))?.let(VaultRecord::decode) ?: VaultRecord()
    }

    private suspend fun save(tag: String, network: BitcoinNetwork, record: VaultRecord) = withContext(workContext) {
        store.save(storageKey(tag, network), record.encode())
    }

    // endregion

    companion object {
        /**
         * Default vault strength: at 72 a phone finds the spend in seconds;
         * at 80, Espresso's default, it takes minutes.
         */
        val LEVEL: VaultLevel = VaultLevel.LEVEL_72

        /** Levels a user can choose before funding a vault. */
        val AVAILABLE_LEVELS: List<VaultLevel> = listOf(VaultLevel.LEVEL_72, VaultLevel.LEVEL_80)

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
        const val TREZOR_UNAVAILABLE = "USB Trezor support is not available on this device."
        const val TREZOR_FAILED = "Could not finish talking to your Trezor. Try again."

        /** The server could not say whether a Trezor vault was used: nothing is kept or offered. */
        const val TREZOR_USE_UNKNOWN =
            "Could not check that this vault is unused. Check your connection and try again."

        /** How many used Trezor vaults one attempt passes over before it stops. */
        const val MAX_USED_TREZOR_VAULTS = 20

        /** Long enough to see the key turn, short enough not to be waited on. */
        const val TREZOR_DONE_BEAT_MILLIS = 700L

        /** [MAX_USED_TREZOR_VAULTS] used vaults were passed over in one attempt. Trying again goes on from there. */
        const val TREZOR_TOO_MANY_USED =
            "The last $MAX_USED_TREZOR_VAULTS vaults on this Trezor were all used already. Try again to keep looking."

        /** Standard PQSB SegWit spend size to a native SegWit destination, in vB. */
        private const val DEFAULT_SPEND_VSIZE = 1_060

        private const val KWU_PER_VB = 250.0
        private const val TEN_MINUTES_MS = 10 * 60 * 1000L

        /**
         * What a vault's spend of [virtualSize] virtual bytes pays: the fast
         * rate, and never less than [MINIMUM_FEE_RATE], rounded up to a
         * whole satoshi.
         */
        fun fee(rates: FeeRates, virtualSize: Int): Long {
            val fast = rates.satPerKwu(FeeSpeed.Fast) / KWU_PER_VB
            return ceil(maxOf(fast, MINIMUM_FEE_RATE) * virtualSize).toLong()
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
