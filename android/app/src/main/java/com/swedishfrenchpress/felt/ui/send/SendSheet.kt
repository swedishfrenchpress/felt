package com.swedishfrenchpress.felt.ui.send

import androidx.compose.ui.graphics.Color
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.swedishfrenchpress.felt.Core.AmountFormatter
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
import com.swedishfrenchpress.felt.Core.PriceService
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.TransactionDisplay
import com.swedishfrenchpress.felt.Core.Vault.VaultManager
import com.swedishfrenchpress.felt.Core.Vault.VaultSendRule
import com.swedishfrenchpress.felt.Core.WalletManager
import com.swedishfrenchpress.felt.Models.Chain.ChainBlock
import com.swedishfrenchpress.felt.Core.WalletHaptic
import com.swedishfrenchpress.felt.Core.rememberWalletHaptics
import com.swedishfrenchpress.felt.ui.components.CashuTextField
import com.swedishfrenchpress.felt.ui.components.GhostButton
import com.swedishfrenchpress.felt.ui.components.InlineNoticeHost
import com.swedishfrenchpress.felt.ui.components.InspectorRow
import com.swedishfrenchpress.felt.ui.components.HeroAmountMetrics
import com.swedishfrenchpress.felt.ui.components.NoticeSeverity
import com.swedishfrenchpress.felt.ui.components.PaymentStatusPhase
import com.swedishfrenchpress.felt.ui.components.PaymentStatusScreen
import com.swedishfrenchpress.felt.ui.components.SentPayment
import com.swedishfrenchpress.felt.ui.components.PrimaryButton
import com.swedishfrenchpress.felt.ui.components.SheetHeader
import com.swedishfrenchpress.felt.ui.components.SpinnerRing
import com.swedishfrenchpress.felt.ui.components.TextButtonContext
import com.swedishfrenchpress.felt.ui.components.TwoFaceScreen
import com.swedishfrenchpress.felt.ui.components.rememberCopyAction
import com.swedishfrenchpress.felt.ui.receive.COPIED_ADDRESS_MESSAGE
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.fadeThrough
import com.swedishfrenchpress.felt.ui.theme.quietFade

private const val TYPE_DEBOUNCE_MS = 400L

// The review and the status face share one anchored skeleton, so the amount
// holds its place from the review to the result.
private const val ConfirmTopFraction = 0.16f
private val ConfirmHeroMinHeight = 220.dp
private val ConfirmGlyphSlotSize = 72.dp
private val ConfirmGlyphSize = 72.dp

/** What the review knows about the transaction it is about to send. */
internal sealed interface ReviewState {
    data object Loading : ReviewState

    /** The server's fee estimates could not be loaded. The app never guesses one. */
    data object FeesUnavailable : ReviewState
    data class Ready(val preparations: Map<FeeSpeed, SendPreparation>) : ReviewState
}

internal sealed interface SendStatus {
    val prepared: PreparedSend

    data class Sending(override val prepared: PreparedSend) : SendStatus
    /** Went out at [sentAtMillis] as [txid]. */
    data class Sent(
        override val prepared: PreparedSend,
        val txid: String = "",
        val sentAtMillis: Long? = null,
    ) : SendStatus

    /** Went out, but the server could not be asked whether it arrived. */
    data class Unconfirmed(override val prepared: PreparedSend) : SendStatus
    data class Failed(override val prepared: PreparedSend, val message: String) : SendStatus
}

internal object SendCopy {
    const val FeesUnavailable = "Couldn't load network fees"
    const val SendingTitle = "Sending"
    const val SentTitle = "Bitcoin sent"
    const val FailedTitle = "Payment failed"
    const val UnconfirmedTitle = "Payment not confirmed"
    const val UnconfirmedDetail =
        "Couldn't confirm that this payment was sent. Look for it in History before sending again."

    fun failure(reason: SendFailure): String = when (reason) {
        SendFailure.Expired -> "This review is out of date. Check it and send again."
        SendFailure.Signing -> "The wallet couldn't sign this payment. Try again."
        SendFailure.Rejected -> "The server didn't accept this payment. Nothing was sent."
    }
}

/**
 * The Send sheet: "Send to", then the review, then the sending and result
 * faces. One height for all of them, so the sheet never resizes between
 * steps. The amount came from the Send tab; the sheet's job is the address
 * and the commit.
 */
@Composable
internal fun SendSheet(
    walletManager: WalletManager,
    vaultManager: VaultManager,
    settingsManager: SettingsManager,
    priceService: PriceService,
    flow: SendFlowState,
    initialStep: SendSheetStep,
    onClose: () -> Unit,
    onScan: () -> Unit,
    onDismissLockChanged: (Boolean) -> Unit,
    /** Done on a sent payment: close, clear the Send tab, return to the wallet. */
    onFinished: () -> Unit,
    onViewHistory: () -> Unit,
) {
    val walletState by walletManager.state.collectAsState()
    val settings by settingsManager.state.collectAsState()
    val priceState by priceService.state.collectAsState()
    val vaultState by vaultManager.state.collectAsState()
    val formatter = remember { AmountFormatter() }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    var step by remember { mutableStateOf(initialStep) }
    var destination by remember { mutableStateOf(flow.recipient.orEmpty()) }
    var inputHint by remember { mutableStateOf<String?>(null) }
    // Returning from the review leaves its address in the field; it must not
    // send the sheet straight forward again.
    var suppressedValue by remember { mutableStateOf<String?>(null) }

    var review by remember { mutableStateOf<ReviewState>(ReviewState.Loading) }
    var speed by remember { mutableStateOf(FeeSpeed.Default) }
    var feePickerOpen by remember { mutableStateOf(false) }
    var reviewGeneration by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf<SendStatus?>(null) }
    /** How long a payment of the sent one's fee usually waits for its block. */
    var expectedWait by remember { mutableStateOf<Long?>(null) }
    val sentTxid = (status as? SendStatus.Sent)?.txid
    LaunchedEffect(sentTxid) {
        val sent = status as? SendStatus.Sent ?: return@LaunchedEffect
        if (sent.txid.isNotEmpty()) {
            expectedWait = walletManager.usualWaitMillis(
                txid = sent.txid,
                fee = sent.prepared.feeSats,
                sentAtMillis = sent.sentAtMillis ?: System.currentTimeMillis(),
            )
        }
    }

    val amount = flow.review ?: SendAmount.Exact(0L)
    val recipient = flow.recipient

    /** Judges a destination and moves on when it is one the wallet can pay. */
    fun advance(raw: String, complete: Boolean) {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed == suppressedValue) return
        when (val parsed = BitcoinRequestParser.parse(trimmed, walletState.network)) {
            is BitcoinRequestParse.Valid -> {
                inputHint = null
                flow.accept(parsed.request)
                // A request that names its amount is reviewed for that amount.
                parsed.request.amountSats?.let { flow.review = SendAmount.Exact(it) }
                step = SendSheetStep.Review
            }
            // A paused keystroke is not a submit: an unfinished address is
            // only called wrong once it is pasted or entered whole.
            BitcoinRequestParse.NotBitcoin -> if (complete) inputHint = parsed.message
            BitcoinRequestParse.WrongNetwork,
            BitcoinRequestParse.Unsupported -> inputHint = parsed.message
        }
    }

    // Typing debounces; paste and the keyboard's Done act at once.
    LaunchedEffect(destination) {
        if (step != SendSheetStep.SendTo || status != null) return@LaunchedEffect
        val trimmed = destination.trim()
        if (trimmed != suppressedValue) suppressedValue = null
        if (trimmed.isEmpty()) {
            inputHint = null
            return@LaunchedEffect
        }
        delay(TYPE_DEBOUNCE_MS)
        advance(destination, complete = false)
    }

    // The review builds the transaction at each speed, so each fee it shows
    // is the exact fee of a real transaction.
    LaunchedEffect(step, recipient, amount, reviewGeneration) {
        if (step != SendSheetStep.Review || recipient == null) return@LaunchedEffect
        review = ReviewState.Loading
        val rates: FeeRates? = walletManager.feeRates()
        review = if (rates == null) {
            ReviewState.FeesUnavailable
        } else {
            ReviewState.Ready(walletManager.prepareSend(SendDraft(recipient, amount), rates))
        }
    }

    // The keyboard leaves with the address face, alongside the swap.
    LaunchedEffect(step) {
        if (step != SendSheetStep.SendTo) {
            focusManager.clearFocus()
            keyboardController?.hide()
        }
    }

    // Money is moving: a stray swipe or back must not take the sheet away.
    LaunchedEffect(status) { onDismissLockChanged(status is SendStatus.Sending) }
    BackHandler(enabled = status is SendStatus.Sending) {}

    fun send(prepared: PreparedSend) {
        status = SendStatus.Sending(prepared)
        scope.launch {
            status = when (val outcome = walletManager.send(prepared)) {
                is SendOutcome.Sent -> SendStatus.Sent(prepared, outcome.txid, System.currentTimeMillis())
                is SendOutcome.Unconfirmed -> SendStatus.Unconfirmed(prepared)
                is SendOutcome.Failed -> SendStatus.Failed(prepared, SendCopy.failure(outcome.reason))
            }
        }
    }

    val goBack: () -> Unit = {
        suppressedValue = destination.trim()
        step = SendSheetStep.SendTo
    }

    Column(
        modifier = Modifier
            .fillMaxHeight()
            .testTag(UiTestTags.SendSheet),
    ) {
        // The chrome sits above the body swap, so the title holds still while
        // the faces change under it. The status screen covers the whole
        // sheet, header and all, as iOS's overlay does: it carries its own words.
        if (status == null) {
            SheetHeader(
                title = if (step == SendSheetStep.Review) "Review" else "Send to",
                // No back button on Review, as on iOS: the sheet is swiped
                // or backed away, and the Send tab keeps what was entered.
                navigationIcon = null,
                navigationContentDescription = null,
                onNavigationClick = goBack,
            )
        }
        // One content key for every status value keeps a single status
        // screen mounted from Sending to the result, so the spinner turns
        // into the check or the X in place.
        AnimatedContent(
            targetState = status,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            transitionSpec = { fadeThrough() },
            label = "send-status",
            contentKey = { it != null },
        ) { current ->
            if (current != null) {
                // The block the sent payment is in, once the wallet has seen it.
                val landedHeight = (current as? SendStatus.Sent)?.let { sent ->
                    walletState.transactions.firstOrNull { it.id == sent.txid }?.confirmedHeight
                }
                SendStatusTerminal(
                    status = current,
                    expectedWaitMillis = expectedWait,
                    landedHeight = landedHeight,
                    blocks = walletState.recentBlocks,
                    toVault = vaultState.isNamedVault(current.prepared.address),
                    formatter = formatter,
                    useBitcoinSymbol = settings.useBitcoinSymbol,
                    onDone = onFinished,
                    // The prepared transaction is spent or gone either way:
                    // trying again builds a new one.
                    onRetry = {
                        status = null
                        reviewGeneration += 1
                    },
                    onViewHistory = onViewHistory,
                )
            } else {
                TwoFaceScreen(
                    targetState = step,
                    modifier = Modifier.fillMaxSize(),
                    forward = { initial, target -> target.ordinal >= initial.ordinal },
                    label = "send-step",
                ) { face ->
                    when (face) {
                        SendSheetStep.SendTo -> SendToFace(
                            destination = destination,
                            onDestinationChange = {
                                destination = it
                                inputHint = null
                            },
                            onSubmit = { advance(destination, complete = true) },
                            onPaste = {
                                val clip = clipboard.getText()?.text?.trim().orEmpty()
                                if (clip.isNotEmpty()) {
                                    destination = clip
                                    suppressedValue = null
                                    advance(clip, complete = true)
                                }
                            },
                            onClear = {
                                destination = ""
                                inputHint = null
                            },
                            clipboardHasText = clipboard.hasText(),
                            inputHint = inputHint,
                            onScan = onScan,
                        )

                        SendSheetStep.Review -> ReviewFace(
                            recipient = recipient.orEmpty(),
                            toVault = recipient != null && vaultState.isNamedVault(recipient),
                            // A payment that reached the review some other way
                            // than the Send tab's Continue (a link that names
                            // its amount) is held to the vault's rules here.
                            vaultProblem = { amountSats ->
                                VaultSendRule.note(vaultState, recipient, amountSats) {
                                    formatter.formatWalletSats(it, settings.useBitcoinSymbol)
                                } ?: SendProblem.Other.message.takeIf {
                                    // The vault's own records have not been read yet.
                                    !VaultSendRule.allows(vaultState, recipient, amountSats, walletState.transactions)
                                }
                            },
                            state = review,
                            speed = speed,
                            onPickSpeed = { feePickerOpen = true },
                            onRetryFees = { reviewGeneration += 1 },
                            // The amount belongs to the Send tab under the sheet.
                            onChangeAmount = onClose,
                            formatter = formatter,
                            useBitcoinSymbol = settings.useBitcoinSymbol,
                            preferredPrimary = settings.amountDisplayPrimary,
                            showFiat = settings.showFiatBalance && priceState.btcPrice > 0,
                            btcPrice = priceState.btcPrice,
                            currencyCode = priceState.currencyCode,
                            onSend = ::send,
                        )
                    }
                }
            }
        }
    }

    val ready = review as? ReviewState.Ready
    if (feePickerOpen && ready != null) {
        FeeSpeedSheet(
            preparations = ready.preparations,
            selected = speed,
            formatFee = { formatter.formatWalletSats(it, settings.useBitcoinSymbol) },
            onSelect = {
                speed = it
                feePickerOpen = false
            },
            onDismiss = { feePickerOpen = false },
        )
    }
}

/**
 * "Send to": the address field with the Scan block beside it, and the line a
 * refusal is said on under them. Nothing else: the sheet under the field
 * stays empty.
 *
 * @param scanFrozenAt holds the Scan block's mark at this moment, for screenshots.
 */
@Composable
internal fun SendToFace(
    destination: String,
    onDestinationChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onPaste: () -> Unit,
    onClear: () -> Unit,
    clipboardHasText: Boolean,
    inputHint: String?,
    onScan: () -> Unit,
    scanFrozenAt: Double? = null,
) {
    val haptics = rememberWalletHaptics()
    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }
    // The field is the face's one job, so it takes the keyboard on arrival.
    LaunchedEffect(Unit) {
        delay(250)
        runCatching { focusRequester.requestFocus() }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = CashuTheme.spacing.comfortable)
            .navigationBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Scan sits beside the field, the field's height: no row of its own,
        // so the sheet under the field stays empty.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = CashuTheme.spacing.default),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(CashuTheme.spacing.snug),
        ) {
            CashuTextField(
                value = destination,
                onValueChange = onDestinationChange,
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester)
                    .testTag(UiTestTags.SendDestination),
                placeholder = "Bitcoin address",
                singleLine = false,
                maxLines = 4,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Ascii,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { onSubmit() }),
                // Android surfaces the clipboard as a trailing Paste action; it
                // cross-fades with Clear as the field fills.
                trailingIcon = if (destination.isNotBlank() || clipboardHasText) {
                    {
                        AnimatedContent(
                            targetState = destination.isNotBlank(),
                            transitionSpec = { quietFade() },
                            label = "send-to-trailing",
                        ) { hasInput ->
                            if (hasInput) {
                                IconButton(onClick = onClear) {
                                    Icon(Icons.Outlined.Cancel, contentDescription = "Clear")
                                }
                            } else {
                                GhostButton(context = TextButtonContext.Compact, text = "Paste", onClick = onPaste)
                            }
                        }
                    }
                } else null,
            )
            ScanBlockButton(
                onClick = {
                    haptics.perform(WalletHaptic.Selection)
                    focusManager.clearFocus()
                    onScan()
                },
                frozenAt = scanFrozenAt,
                modifier = Modifier.testTag(UiTestTags.SendToScan),
            )
        }
        // The line a refusal is said on is always there, at the height of
        // one line of it, so saying it never moves the sheet's layout. A
        // refusal that needs two lines grows it.
        InlineNoticeHost(
            text = inputHint,
            severity = NoticeSeverity.Caution,
            contentModifier = Modifier.padding(top = CashuTheme.spacing.default),
            reservesLine = true,
        )
    }
}

@Composable
internal fun ReviewFace(
    recipient: String,
    /** The recipient is the wallet's own vault: it is named, and it is not for copying. */
    toVault: Boolean,
    /** What stops this amount from going into the vault, if anything does. */
    vaultProblem: (amountSats: Long) -> String?,
    state: ReviewState,
    speed: FeeSpeed,
    onPickSpeed: () -> Unit,
    onRetryFees: () -> Unit,
    onChangeAmount: () -> Unit,
    formatter: AmountFormatter,
    useBitcoinSymbol: Boolean,
    preferredPrimary: String,
    showFiat: Boolean,
    btcPrice: Double?,
    currencyCode: String,
    onSend: (PreparedSend) -> Unit,
) {
    val copy = rememberCopyAction()
    val selected = (state as? ReviewState.Ready)?.preparations?.get(speed)
    val built = (selected as? SendPreparation.Ready)?.prepared
    val vaultRefusal = built?.let { vaultProblem(it.amountSats) }
    val prepared = built.takeIf { vaultRefusal == null }
    val problem = vaultRefusal ?: (selected as? SendPreparation.Failed)?.reason?.message
    // Status-face skeleton: a fixed top fraction, a hero band that swaps the
    // amount, the spinner or a caution in place, the rows beneath, and the
    // action pinned at the bottom.
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val scaffoldHeight = maxHeight
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = CashuTheme.spacing.comfortable),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    // Room after the last line: scrolled to the end, it stops
                    // short of the button.
                    .padding(bottom = CashuTheme.spacing.section),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height(scaffoldHeight * ConfirmTopFraction))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = ConfirmHeroMinHeight),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    when {
                        state == ReviewState.Loading -> SpinnerRing(
                            size = ConfirmGlyphSize,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        state == ReviewState.FeesUnavailable -> ConfirmCautionFace(SendCopy.FeesUnavailable)
                        problem != null -> ConfirmCautionFace(problem)
                        prepared != null -> PaymentConfirmationAmount(
                            amount = prepared.amountSats,
                            preferredPrimary = preferredPrimary,
                            showFiat = showFiat,
                            btcPrice = btcPrice,
                            currencyCode = currencyCode,
                            useBitcoinSymbol = useBitcoinSymbol,
                            formatter = formatter,
                            // Kept off the sheet's edges, as on the Send tab,
                            // so a long amount shrinks to fit instead of
                            // running up to them.
                            modifier = Modifier.padding(
                                horizontal = HeroAmountMetrics.SideInset - CashuTheme.spacing.comfortable,
                            ),
                        )
                    }
                }
                if (prepared != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = CashuTheme.spacing.snug),
                    ) {
                        if (toVault) {
                            InspectorRow(label = "To", value = VaultSendRule.RECIPIENT)
                        } else {
                            InspectorRow(
                                label = "To",
                                value = TransactionDisplay.middleTruncated(recipient),
                                valueMonospaced = true,
                                onClick = { copy(recipient, COPIED_ADDRESS_MESSAGE) },
                                trailingIcon = Icons.Outlined.ContentCopy,
                            )
                        }
                        InspectorRow(
                            label = "Amount",
                            value = formatter.formatWalletSats(prepared.amountSats, useBitcoinSymbol),
                            valueMonospaced = true,
                            keepsValueWhole = true,
                        )
                        // The fee as an amount, never as a rate; the row opens
                        // the three speeds.
                        InspectorRow(
                            label = "Network fee",
                            value = formatter.formatWalletSats(prepared.feeSats, useBitcoinSymbol),
                            valueMonospaced = true,
                            onClick = onPickSpeed,
                            trailingIcon = Icons.Outlined.UnfoldMore,
                            keepsValueWhole = true,
                            modifier = Modifier.testTag(UiTestTags.SendNetworkFee),
                        )
                        InspectorRow(
                            label = "Total",
                            value = formatter.formatWalletSats(prepared.totalSats, useBitcoinSymbol),
                            valueMonospaced = true,
                            keepsValueWhole = true,
                        )
                    }
                }
            }
            when {
                // The spinner owns the wait; the button's room is held
                // unseen so the amount lands where the spinner was.
                state == ReviewState.Loading -> PrimaryButton(
                    text = " ",
                    onClick = {},
                    enabled = false,
                    modifier = Modifier
                        .graphicsLayer { alpha = 0f }
                        .clearAndSetSemantics {},
                )
                state == ReviewState.FeesUnavailable -> PrimaryButton(
                    text = "Try Again",
                    onClick = onRetryFees,
                )
                // As on iOS: the button stays, and cannot send. The amount is
                // changed on the tab under this sheet.
                problem != null -> PrimaryButton(
                    text = "Send",
                    onClick = {},
                    enabled = false,
                )
                prepared != null -> PrimaryButton(
                    text = sendCommitLabel(formatter.formatWalletSats(prepared.amountSats, useBitcoinSymbol)),
                    onClick = { onSend(prepared) },
                    modifier = Modifier.testTag(UiTestTags.SendPaymentSubmit),
                    // Two lines at most: the amount may go under "Send", but
                    // shrinks rather than breaking in the middle of its digits.
                    fitsLabel = true,
                )
            }
            Spacer(
                Modifier
                    .navigationBarsPadding()
                    .height(CashuTheme.spacing.comfortable),
            )
        }
    }
}

/**
 * "Send" and the amount, the amount held together: a space inside it
 * ("25,000 sat") becomes a no-break space, so the label can only wrap
 * between the verb and the amount.
 */
internal fun sendCommitLabel(amount: String): String = "Send ${amount.replace(' ', '\u00A0')}"

/**
 * A caution in the amount's place: the glyph and one centered line, never a
 * corner notice. The recovery lives in the pinned bottom button.
 */
@Composable
internal fun ConfirmCautionFace(message: String) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(CashuTheme.spacing.comfortable),
    ) {
        Box(
            modifier = Modifier.size(ConfirmGlyphSlotSize),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Warning,
                contentDescription = null,
                // iOS's system orange: a caution spends nothing, so never the failures' red.
                tint = if (isDarkCanvas()) Color(0xFFFF9F0A) else Color(0xFFFF9500),
                modifier = Modifier.size(ConfirmGlyphSize),
            )
        }
        Text(
            text = message,
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = CashuTheme.spacing.page),
        )
    }
}

/**
 * One status screen for the whole of a send: it stays mounted from Sending
 * to the result, so the spinner turns into the check or the X in place.
 */
@Composable
private fun SendStatusTerminal(
    status: SendStatus,
    expectedWaitMillis: Long?,
    landedHeight: Long?,
    blocks: List<ChainBlock>,
    toVault: Boolean,
    formatter: AmountFormatter,
    useBitcoinSymbol: Boolean,
    onDone: () -> Unit,
    onRetry: () -> Unit,
    onViewHistory: () -> Unit,
) {
    val prepared = status.prepared
    PaymentStatusScreen(
        phase = when (status) {
            is SendStatus.Sending -> PaymentStatusPhase.Processing
            is SendStatus.Sent -> PaymentStatusPhase.Success
            is SendStatus.Unconfirmed,
            is SendStatus.Failed -> PaymentStatusPhase.Failure
        },
        title = when (status) {
            is SendStatus.Sending -> SendCopy.SendingTitle
            is SendStatus.Sent -> SendCopy.SentTitle
            is SendStatus.Unconfirmed -> SendCopy.UnconfirmedTitle
            is SendStatus.Failed -> SendCopy.FailedTitle
        },
        detail = when (status) {
            is SendStatus.Unconfirmed -> SendCopy.UnconfirmedDetail
            is SendStatus.Failed -> status.message
            else -> null
        },
        awaitingConfirmation = status is SendStatus.Unconfirmed,
        successAmount = formatter.formatWalletSats(prepared.amountSats, useBitcoinSymbol)
            .takeIf { status is SendStatus.Sent },
        doneLabel = when (status) {
            is SendStatus.Unconfirmed -> "View in History"
            is SendStatus.Failed -> "Try Again"
            else -> "Done"
        },
        onDone = when (status) {
            is SendStatus.Sending -> null
            is SendStatus.Sent -> onDone
            // Nothing to try again: History is where this one resolves.
            is SendStatus.Unconfirmed -> onViewHistory
            is SendStatus.Failed -> onRetry
        },
        // Sent, the face offers only Done; History only when unconfirmed.
        sent = (status as? SendStatus.Sent)?.let { sent ->
            SentPayment(
                sentAtMillis = sent.sentAtMillis,
                expectedWaitMillis = expectedWaitMillis,
                landedHeight = landedHeight,
                recipient = if (toVault) VaultSendRule.RECIPIENT else TransactionDisplay.middleTruncated(prepared.address),
                facts = listOf(
                    "Network fee" to formatter.formatWalletSats(prepared.feeSats, useBitcoinSymbol),
                    "Total" to formatter.formatWalletSats(prepared.totalSats, useBitcoinSymbol),
                ),
                blocks = blocks,
            )
        },
        rows = {
            InspectorRow(
                label = "To",
                value = if (toVault) VaultSendRule.RECIPIENT else TransactionDisplay.middleTruncated(prepared.address),
                valueMonospaced = !toVault,
            )
            if (status !is SendStatus.Sent) {
                InspectorRow(
                    label = "Amount",
                    value = formatter.formatWalletSats(prepared.amountSats, useBitcoinSymbol),
                    valueMonospaced = true,
                )
            }
            InspectorRow(
                label = "Network fee",
                value = formatter.formatWalletSats(prepared.feeSats, useBitcoinSymbol),
                valueMonospaced = true,
            )
            InspectorRow(
                label = "Total",
                value = formatter.formatWalletSats(prepared.totalSats, useBitcoinSymbol),
                valueMonospaced = true,
            )
        },
    )
}
