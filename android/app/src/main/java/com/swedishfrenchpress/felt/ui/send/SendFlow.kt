package com.swedishfrenchpress.felt.ui.send

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateOf
import com.swedishfrenchpress.felt.Core.AmountDisplayPrimary
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinRequest
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinRequestParse
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinRequestParser
import com.swedishfrenchpress.felt.Core.Bitcoin.FeeRates
import com.swedishfrenchpress.felt.Core.Bitcoin.FeeSpeed
import com.swedishfrenchpress.felt.Core.Bitcoin.PreparedSend
import com.swedishfrenchpress.felt.Core.Bitcoin.SendAmount
import com.swedishfrenchpress.felt.Core.Bitcoin.SendDraft
import com.swedishfrenchpress.felt.Core.Bitcoin.SendFailure
import com.swedishfrenchpress.felt.Core.Bitcoin.SendOutcome
import com.swedishfrenchpress.felt.Core.Bitcoin.SendPreparation
import com.swedishfrenchpress.felt.Core.Bitcoin.SendProblem
import com.swedishfrenchpress.felt.Core.BitcoinAmountEntryContext
import com.swedishfrenchpress.felt.Core.WalletManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What the Send tab asks of the wallet: to judge an address, price a payment and send it. */
internal interface SendWallet {
    val network: BitcoinNetwork

    /** Null when the estimates cannot be loaded: the app never guesses a fee. */
    suspend fun feeRates(): FeeRates?

    suspend fun prepareSend(draft: SendDraft, rates: FeeRates): Map<FeeSpeed, SendPreparation>

    suspend fun send(prepared: PreparedSend): SendOutcome

    suspend fun usualWaitMillis(txid: String, fee: Long, sentAtMillis: Long): Long?
}

internal fun WalletManager.asSendWallet(): SendWallet {
    val manager = this
    return object : SendWallet {
        override val network: BitcoinNetwork get() = manager.state.value.network
        override suspend fun feeRates(): FeeRates? = manager.feeRates()
        override suspend fun prepareSend(draft: SendDraft, rates: FeeRates) = manager.prepareSend(draft, rates)
        override suspend fun send(prepared: PreparedSend): SendOutcome = manager.send(prepared)
        override suspend fun usualWaitMillis(txid: String, fee: Long, sentAtMillis: Long): Long? =
            manager.usualWaitMillis(txid, fee, sentAtMillis)
    }
}

internal object SendCopy {
    const val Hint = "Scan a code or paste an address"
    const val CameraOff = "Camera access is off. Tap the block to turn it on, or paste an address."
    const val CameraOffInSettings =
        "Camera access is off. Tap the block to turn it on in Settings, or paste an address."
    const val NoCamera = "The camera can't be used on this phone. Paste an address instead."
    const val FeesUnavailable = "Couldn't load network fees"
    const val SendingTitle = "Sending"
    const val SentTitle = "Bitcoin sent"
    const val ConfirmedTitle = "Confirmed"
    const val FailedTitle = "Payment failed"
    const val UnconfirmedTitle = "Payment not confirmed"
    const val UnconfirmedDetail =
        "Couldn't confirm that this payment was sent. Look for it in History before sending again."

    fun failure(reason: SendFailure): String = when (reason) {
        SendFailure.Expired -> "This review is out of date. Check it and send again."
        SendFailure.Signing -> "The wallet couldn't sign this payment. Try again."
        SendFailure.Rejected -> "The server didn't accept this payment. Nothing was sent."
    }

    /** The wallet closed while the payment was on its way (iOS `notInitialized`). */
    const val NotReady = "The wallet isn't ready yet. Try again in a moment."
}

/**
 * A payment as the Send tab puts it together (iOS `SendFlow`). The address
 * comes first: it is scanned, pasted or typed, because that is how an
 * on chain payment starts. Then the amount, then the review, then what
 * happened, each a step of the same page with Back between them.
 *
 * The steps and their rules live here, apart from the screen, so they can be
 * walked in a test. The shell holds the flow: a payment being put together
 * outlives a visit to another tab, and an address can be handed in from
 * outside the Send tab (a `bitcoin:` link, the vault's move in).
 */
@Stable
internal class SendFlow(
    private val scope: CoroutineScope,
    private val wallet: SendWallet? = null,
    private val now: () -> Long = System::currentTimeMillis,
    private val readHoldMillis: Long = READ_HOLD_MILLIS,
    private val commitGuardMillis: Long = COMMIT_GUARD_MILLIS,
) {
    enum class Step {
        /** The window, waiting for an address. */
        Landing,

        /** An address was just read: its code and its groups show for a beat. */
        Reading,
        Amount,
        Review,
        Sending,
        Sent,

        /** It left the wallet, but the server could not be asked whether it arrived. */
        Unconfirmed,
        Failed,
    }

    var step by mutableStateOf(Step.Landing)
        private set

    /** Where the payment goes, once known. */
    var destination by mutableStateOf<BitcoinRequest?>(null)
        private set

    /** Whether Back from the keypad returns to the vault instead of the scanner window. */
    var returnsToVault by mutableStateOf(false)
        private set

    /** The keypad's raw entry, in bitcoin or fiat as [entryContext] has it. */
    var amountRaw by mutableStateOf("")
        private set

    /** The amount is everything spendable, set by Max. The fee comes out of it. */
    var isUsingMax by mutableStateOf(false)
        private set

    /**
     * The exact amount a scanned or pasted link asked for. Fiat entry rounds
     * to cents, so the satoshis are kept as given until a key is pressed.
     */
    var requestedSats by mutableStateOf<Long?>(null)
        private set

    var speed by mutableStateOf(FeeSpeed.Default)
        private set

    /** The payment built once per fee speed, for the amount they were built for. */
    var prepared by mutableStateOf<Map<FeeSpeed, SendPreparation>>(emptyMap())
        private set

    var isLoadingFees by mutableStateOf(false)
        private set

    var feesUnavailable by mutableStateOf(false)
        private set

    /** The payment that was sent, or tried. */
    var sent by mutableStateOf<PreparedSend?>(null)
        private set

    var sentTxid by mutableStateOf<String?>(null)
        private set

    var sentAtMillis by mutableStateOf<Long?>(null)
        private set

    /** How long a payment of this fee usually waits for its block. */
    var expectedWaitMillis by mutableStateOf<Long?>(null)
        private set

    var failureMessage by mutableStateOf<String?>(null)
        private set

    /** Why what was scanned or pasted was not taken, said under the window. */
    var refusal by mutableStateOf<String?>(null)
        private set

    /** What the keypad is entering in. Kept by the screen, which knows the setting and the price. */
    var entryContext by mutableStateOf(BitcoinAmountEntryContext(AmountDisplayPrimary.Sats, 0.0))
        private set

    /**
     * Send listens. It takes Continue's place on the page, so it waits a
     * moment first: a double tap on Continue must not pay.
     */
    var canCommit by mutableStateOf(false)
        private set

    private var preparedAmount: SendAmount? = null

    /** The amount the fees were last asked for, so a failed load can be tried again for it. */
    private var wantedAmount: SendAmount? = null
    private var lastMaxBalance: Long? = null
    private var keepingAmountForRecipientChange = false
    private var sendGeneration = 0L
    private var feeJob: Job? = null
    private var turnJob: Job? = null
    private var refusalJob: Job? = null
    private var commitJob: Job? = null

    // region Where it stands

    /** The page after the address: the recipient's mark is up and the amount under it. */
    val isPaying: Boolean get() = step != Step.Landing && step != Step.Reading

    /** The payment has gone, or tried to: there is no going back from here. */
    val hasCommitted: Boolean
        get() = when (step) {
            Step.Sending, Step.Sent, Step.Unconfirmed, Step.Failed -> true
            else -> false
        }

    val canGoBack: Boolean get() = step == Step.Amount || step == Step.Review

    val selected: SendPreparation? get() = prepared[speed]

    val selectedSend: PreparedSend? get() = (selected as? SendPreparation.Ready)?.prepared

    /** The fee of each speed that could be built. */
    val fees: Map<FeeSpeed, Long>
        get() = prepared.mapNotNull { (speed, preparation) ->
            (preparation as? SendPreparation.Ready)?.let { speed to it.prepared.feeSats }
        }.toMap()

    /** The amount on the keypad, in satoshis. */
    fun enteredSats(balance: Long): Long = if (isUsingMax) balance else typedSats()

    fun sendAmount(balance: Long): SendAmount =
        if (isUsingMax) SendAmount.Max else SendAmount.Exact(enteredSats(balance))

    /** What Max leaves after the fee at the chosen speed, once that is known. */
    val maxAfterFee: Long?
        get() = selectedSend?.amountSats?.takeIf { isUsingMax && preparedAmount == SendAmount.Max }

    private fun typedSats(): Long = requestedSats ?: SendAmountEntry.amountSats(amountRaw, entryContext)

    private fun currentAmount(): SendAmount = if (isUsingMax) SendAmount.Max else SendAmount.Exact(typedSats())

    // endregion

    // region The address

    /**
     * Reads what a scan, a paste or the field gave. A refusal is said under
     * the window, and comes back so the caller can answer it too.
     */
    fun read(text: String, holding: Boolean = true): BitcoinRequestParse {
        val wallet = wallet ?: return BitcoinRequestParse.NotBitcoin
        val parsed = BitcoinRequestParser.parse(text, wallet.network)
        if (parsed is BitcoinRequestParse.Valid) {
            take(parsed.request, holding)
        } else {
            parsed.message?.let(::refuse)
        }
        return parsed
    }

    /**
     * Takes a destination. Read on the tab, it is held under its code for a
     * beat first; handed in from outside (a link, the vault), the page turns
     * at once.
     */
    fun take(request: BitcoinRequest, holding: Boolean, returningToVault: Boolean = false) {
        if (hasCommitted) return
        refusalJob?.cancel()
        refusal = null
        turnJob?.cancel()
        destination = request
        this.returnsToVault = returningToVault
        dropPrepared()
        val keepExistingAmount = keepingAmountForRecipientChange
        keepingAmountForRecipientChange = false
        val sats = request.amountSats
        if (sats != null) {
            // A link that names its amount is paid for that amount.
            isUsingMax = false
            lastMaxBalance = null
            requestedSats = sats
            amountRaw = SendAmountEntry.rawNotExceeding(sats, entryContext)
        } else if (!keepExistingAmount) {
            // A fresh handoff (deep link, vault move-in) clears any stale amount from an abandoned draft.
            isUsingMax = false
            lastMaxBalance = null
            requestedSats = null
            amountRaw = ""
        }
        if (!holding) {
            turnPage()
            return
        }
        step = Step.Reading
        turnJob = scope.launch {
            delay(readHoldMillis)
            turnPage()
        }
    }

    /**
     * Ends the hold early. A tap on the page while the address is held turns
     * it at once: the hold is there to be seen, never to be waited out.
     */
    fun finishReading() {
        if (step != Step.Reading) return
        turnJob?.cancel()
        turnPage()
    }

    /** One screen is next: the amount to enter or, when the link named it, the review. */
    private fun turnPage() {
        if (destination?.amountSats != null) {
            enterReview()
        } else {
            step = Step.Amount
            // Max kept from an earlier address is built again for this one.
            if (isUsingMax) loadFees(SendAmount.Max)
        }
    }

    fun refuse(message: String) {
        refusal = message
        refusalJob?.cancel()
        refusalJob = scope.launch {
            delay(refusalHoldMillis(message))
            refusal = null
        }
    }

    // endregion

    // region The amount

    /** A key was pressed. Typing takes over from Max, and from an amount a link asked for. */
    fun type(value: String) {
        if (step != Step.Amount) return
        isUsingMax = false
        lastMaxBalance = null
        requestedSats = null
        amountRaw = value
        dropPrepared()
    }

    /** Max is a switch: on, the amount is everything; off again, it is cleared. */
    fun toggleMax(balance: Long) {
        if (step != Step.Amount) return
        requestedSats = null
        dropPrepared()
        if (isUsingMax) {
            isUsingMax = false
            lastMaxBalance = null
            amountRaw = ""
        } else {
            isUsingMax = true
            lastMaxBalance = balance
            amountRaw = SendAmountEntry.rawNotExceeding(balance, entryContext)
            // The fee comes out of Max, so it is asked for now: the amount
            // and the capsule say what is left as soon as it is known.
            loadFees(SendAmount.Max)
        }
    }

    /** The keypad's unit changed: the same amount, in the other unit. */
    fun setEntryContext(context: BitcoinAmountEntryContext, balance: Long) {
        val old = entryContext
        if (old == context) return
        entryContext = context
        val requested = requestedSats
        amountRaw = when {
            isUsingMax -> SendAmountEntry.rawNotExceeding(balance, context)
            requested != null -> SendAmountEntry.rawNotExceeding(requested, context)
            else -> SendAmountEntry.convert(amountRaw, old, context)
        }
    }

    /** Clears an active link-requested amount (for example when Backspace is pressed on a sub-cent link). */
    fun clearRequestedAmount() {
        if (step != Step.Amount) return
        isUsingMax = false
        lastMaxBalance = null
        requestedSats = null
        amountRaw = ""
        dropPrepared()
    }

    /** Max means the whole balance, whatever it becomes. */
    fun balanceChanged(balance: Long) {
        if (!isUsingMax || hasCommitted) return
        if (lastMaxBalance == balance) return
        lastMaxBalance = balance
        amountRaw = SendAmountEntry.rawNotExceeding(balance, entryContext)
        dropPrepared()
        if (balance == 0L) {
            isUsingMax = false
            lastMaxBalance = null
        } else if (step == Step.Amount || step == Step.Review) {
            loadFees(SendAmount.Max)
        }
    }

    // endregion

    // region The review

    fun continueToReview() {
        if (step != Step.Amount) return
        enterReview()
    }

    private fun enterReview() {
        step = Step.Review
        armCommit()
        val amount = currentAmount()
        // What Max already built is this review's payment too.
        if (preparedAmount != amount || prepared.isEmpty()) loadFees(amount)
    }

    /** Send listens once the guard has passed. */
    private fun armCommit() {
        canCommit = false
        commitJob?.cancel()
        commitJob = scope.launch {
            delay(commitGuardMillis)
            canCommit = true
        }
    }

    /** The wallet is not ready to build or send: the review gives way to the keypad. */
    fun leaveReview() {
        if (step != Step.Review) return
        step = Step.Amount
        dropPrepared()
    }

    fun choose(speed: FeeSpeed) {
        if (step != Step.Review && step != Step.Amount) return
        this.speed = speed
    }

    /** Loads the fee rates and builds the payment once per speed. */
    fun loadFees(amount: SendAmount? = null) {
        val wallet = wallet ?: return
        val destination = destination ?: return
        val target = amount ?: wantedAmount ?: currentAmount()
        wantedAmount = target
        feeJob?.cancel()
        isLoadingFees = true
        feesUnavailable = false
        feeJob = scope.launch {
            val rates = wallet.feeRates()
            if (rates == null) {
                isLoadingFees = false
                feesUnavailable = true
                return@launch
            }
            // A wallet deleted or switched to another network in the
            // meantime has nothing to build from: every speed says so.
            val results = try {
                wallet.prepareSend(SendDraft(destination.address, target), rates)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (closed: IllegalStateException) {
                FeeSpeed.entries.associateWith { SendPreparation.Failed(SendProblem.NotReady) }
            }
            if (hasCommitted) return@launch
            // On SHRINCSnet a payment is built from a look at the chain, so
            // building one can fail for want of the server. That is the fees
            // not being there: nothing is kept, and Try Again is offered.
            if (results.isNotEmpty() && results.values.all { (it as? SendPreparation.Failed)?.reason == SendProblem.ServerUnreachable }) {
                isLoadingFees = false
                feesUnavailable = true
                return@launch
            }
            prepared = results
            preparedAmount = target
            isLoadingFees = false
        }
    }

    /** The payments built for an amount that has since changed are no use. */
    private fun dropPrepared() {
        feeJob?.cancel()
        isLoadingFees = false
        feesUnavailable = false
        preparedAmount = null
        wantedAmount = null
        if (prepared.isNotEmpty()) prepared = emptyMap()
    }

    // endregion

    // region Back

    /**
     * One screen back: from the review to the keypad, from the keypad to the
     * window — or back to the vault when the payment started from there.
     * Returns `true` when the caller should return to the vault screen.
     */
    fun back(): Boolean = when (step) {
        Step.Review -> {
            step = Step.Amount
            false
        }
        Step.Amount -> {
            if (returnsToVault) {
                reset()
                true
            } else {
                changeRecipient()
                false
            }
        }
        else -> false
    }

    /** Back to the window for another address. The amount is kept for it. */
    fun changeRecipient() {
        if (!canGoBack) return
        turnJob?.cancel()
        dropPrepared()
        keepingAmountForRecipientChange = true
        destination = null
        returnsToVault = false
        step = Step.Landing
    }

    /** Clears the tab for the next payment. */
    fun reset() {
        sendGeneration += 1
        lastMaxBalance = null
        keepingAmountForRecipientChange = false
        turnJob?.cancel()
        refusalJob?.cancel()
        feeJob?.cancel()
        commitJob?.cancel()
        canCommit = false
        step = Step.Landing
        destination = null
        returnsToVault = false
        amountRaw = ""
        isUsingMax = false
        requestedSats = null
        speed = FeeSpeed.Default
        prepared = emptyMap()
        preparedAmount = null
        wantedAmount = null
        isLoadingFees = false
        feesUnavailable = false
        sent = null
        sentTxid = null
        sentAtMillis = null
        expectedWaitMillis = null
        failureMessage = null
        refusal = null
    }

    // endregion

    // region Sending

    /**
     * Sends the payment built for the chosen speed. A tap that lands before
     * the button has taken Continue's place is not a tap on Send. When
     * [expectedId] is provided, refuses to broadcast if the prepared payment
     * changed in the meantime.
     */
    fun send(expectedId: Long? = null) {
        val wallet = wallet ?: return
        val payment = selectedSend ?: return
        if (step != Step.Review || isLoadingFees || !canCommit) return
        if (expectedId != null && payment.id != expectedId) return
        val generation = sendGeneration
        sent = payment
        step = Step.Sending
        scope.launch {
            // The wallet can close under a payment (deleted, or switched to
            // another network): it ends as a failure that says so.
            val outcome = try {
                wallet.send(payment)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (closed: IllegalStateException) {
                if (sendGeneration != generation) return@launch
                failureMessage = SendCopy.NotReady
                step = Step.Failed
                return@launch
            }
            if (sendGeneration != generation) return@launch
            when (outcome) {
                is SendOutcome.Sent -> {
                    val sentAt = now()
                    sentTxid = outcome.txid
                    sentAtMillis = sentAt
                    step = Step.Sent
                    val wait = try {
                        wallet.usualWaitMillis(outcome.txid, payment.feeSats, sentAt)
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (closed: IllegalStateException) {
                        null
                    }
                    if (sendGeneration != generation) return@launch
                    expectedWaitMillis = wait
                }
                is SendOutcome.Unconfirmed -> {
                    sentTxid = outcome.txid
                    step = Step.Unconfirmed
                }
                is SendOutcome.Failed -> {
                    failureMessage = SendCopy.failure(outcome.reason)
                    step = Step.Failed
                }
            }
        }
    }

    /**
     * Try Again after a failure: the payment built for the failed try is
     * gone, so the review builds it again.
     */
    fun retry() {
        if (step != Step.Failed) return
        val amount = preparedAmount ?: wantedAmount
        sent = null
        failureMessage = null
        prepared = emptyMap()
        preparedAmount = null
        step = Step.Review
        armCommit()
        loadFees(amount)
    }

    // endregion

    companion object {
        /** A read address is held this long before the page turns. */
        const val READ_HOLD_MILLIS = 500L

        /**
         * Send takes Continue's place on the page, so it waits this long
         * before it listens: a double tap on Continue must not pay.
         */
        const val COMMIT_GUARD_MILLIS = 350L

        /**
         * How long a refusal stays under the window: two seconds for a few
         * words, longer for one that says more, never more than five.
         */
        fun refusalHoldMillis(message: String): Long =
            (message.length / 18.0).coerceIn(2.0, 5.0).times(1000).toLong()
    }
}
