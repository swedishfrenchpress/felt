package com.swedishfrenchpress.felt.ui.receive

import com.swedishfrenchpress.felt.ui.components.TitleWithSignet
import com.swedishfrenchpress.felt.ui.components.TabTopBarHeight
import com.swedishfrenchpress.felt.ui.components.GroupedAddress
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.Bitcoin.AddressGrouping
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.Bitcoin.ShrincsnetFaucetClient
import com.swedishfrenchpress.felt.Core.Bitcoin.SignetFaucetClient
import com.swedishfrenchpress.felt.Core.Bitcoin.SignetFaucetError
import com.swedishfrenchpress.felt.Core.Bitcoin.SignetFaucetException
import com.swedishfrenchpress.felt.Core.WalletHaptic
import com.swedishfrenchpress.felt.Core.rememberWalletHaptics
import com.swedishfrenchpress.felt.Core.Bitcoin.ReceiveAddress
import com.swedishfrenchpress.felt.Core.OnchainDepositStatus
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.WalletManager
import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction
import com.swedishfrenchpress.felt.ui.components.InlineNoticeHost
import com.swedishfrenchpress.felt.ui.components.NoticeSeverity
import com.swedishfrenchpress.felt.ui.components.PaymentDetailContent
import com.swedishfrenchpress.felt.ui.components.PrimaryButton
import com.swedishfrenchpress.felt.ui.components.QrCard
import com.swedishfrenchpress.felt.ui.components.TabBarActionInset
import com.swedishfrenchpress.felt.ui.components.ToolbarIcon
import com.swedishfrenchpress.felt.ui.components.onchainDepositSpoken
import com.swedishfrenchpress.felt.ui.components.CopyButton
import com.swedishfrenchpress.felt.ui.components.morphBlur
import com.swedishfrenchpress.felt.ui.components.rememberCopyReadingState
import com.swedishfrenchpress.felt.ui.components.shareText
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import com.swedishfrenchpress.felt.ui.theme.FeltMotion
import com.swedishfrenchpress.felt.ui.theme.FeltTheme
import com.swedishfrenchpress.felt.ui.theme.quietSpec
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion

/** How often the tab asks the server about the one address it is showing. */
private const val RECEIVE_POLL_INTERVAL_MS = 10_000L

internal const val COPIED_ADDRESS_MESSAGE = "Copied Bitcoin address"

/** How long Copy reads "Copied" after a tap. */
private const val COPIED_LABEL_MS = 1_500L

/**
 * How long before the tab opened a payment on SHRINCSnet's reused address,
 * one the wallet had not heard of, may be dated and still be new: a sync's
 * clock and the phone's can be a little apart.
 */
private const val REUSED_ADDRESS_SLACK_MS = 30_000L

/**
 * One opening of the tab, for a wallet that keeps one address: when it
 * opened, and the payments the wallet already knew of.
 */
internal data class ReceiveVisit(val openedAtMillis: Long, val knownPayments: Set<String>)

/**
 * The payments that are new to the person looking: ones the wallet did not
 * know of when the tab opened. Their date is looked at as well, so a history
 * that loads late is not taken for new payments.
 */
internal fun List<WalletTransaction>.newSince(visit: ReceiveVisit): List<WalletTransaction> = filter {
    it.id !in visit.knownPayments && it.dateEpochMillis >= visit.openedAtMillis - REUSED_ADDRESS_SLACK_MS
}

/** As long as a native SegWit address, which is what the wallet hands out. */
private val ADDRESS_PLACEHOLDER = "0".repeat(42)

/**
 * The payment that reached [address], as the tab shows it: pending until its
 * first block. A payment the wallet sent itself counts, since it used the
 * address just the same.
 */
internal fun receivedPayment(transactions: List<WalletTransaction>, address: String): OnchainDepositStatus? {
    val payment = receivedTransaction(transactions, address) ?: return null
    return if (payment.status == TransactionStatus.Completed) {
        OnchainDepositStatus.Received(payment.amount)
    } else {
        OnchainDepositStatus.Pending(payment.amount)
    }
}

/**
 * The Receive tab: an address ready to be paid, with no steps before it. Each
 * time the tab opens it shows the address the wallet keeps for it: the one
 * "Use new address" gave while nobody has paid it, otherwise the next unused
 * one, so an address that has been paid is never offered again. Until the
 * wallet has an address, an empty card and the address's two lines hold
 * their places, so nothing moves when it lands.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReceiveScreen(
    walletManager: WalletManager,
    settingsManager: SettingsManager,
    contentPadding: PaddingValues,
    onDone: () -> Unit = {},
) {
    val walletState by walletManager.state.collectAsState()
    val settings by settingsManager.state.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val haptics = rememberWalletHaptics()
    val reading = rememberCopyReadingState()
    val formatter = remember { AmountFormatter() }
    val reduceMotion = rememberReducedMotion()

    // The address this visit is showing. Held here, not read live: once it is
    // paid the wallet's next unused address moves on, and the tab must go on
    // showing the one the payment is arriving at.
    var shown by remember(walletState.network) { mutableStateOf(walletState.receiveAddress) }
    val nextUnused = walletState.receiveAddress
    LaunchedEffect(nextUnused, walletState.network) {
        if (shown == null) shown = nextUnused
    }
    // Counts requests for a new address; each one turns the button's icon once.
    var newAddressCount by remember { mutableIntStateOf(0) }
    var copied by remember(shown) { mutableStateOf(false) }
    // Counts copies: each one holds "Copied" up for another moment.
    var copyCount by remember { mutableIntStateOf(0) }
    LaunchedEffect(copyCount) {
        if (copyCount == 0) return@LaunchedEffect
        delay(COPIED_LABEL_MS)
        copied = false
    }

    val address = shown
    // Every other wallet hands out a fresh address once one is paid, so a
    // payment to the shown address is always new. SHRINCSnet's wallet keeps
    // one address, so there only a payment that arrives while Receive is
    // open takes the screen; earlier ones are in History.
    val visit = remember {
        ReceiveVisit(System.currentTimeMillis(), walletState.transactions.mapTo(HashSet()) { it.id })
    }
    val newPayments: (List<WalletTransaction>) -> List<WalletTransaction> = { transactions ->
        if (walletState.network == BitcoinNetwork.Shrincsnet) {
            transactions.newSince(visit)
        } else {
            transactions
        }
    }
    val payment = address?.let { receivedPayment(newPayments(walletState.transactions), it.address) }
    val takeover = payment != null

    // While the tab is on screen, ask about the shown address every ten
    // seconds, until its payment is in a block.
    val lifecycleOwner = LocalLifecycleOwner.current
    val settled = payment is OnchainDepositStatus.Received
    LaunchedEffect(address?.index, settled, lifecycleOwner) {
        val index = address?.index ?: return@LaunchedEffect
        if (settled) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                walletManager.pollReceiveAddress(index)
                delay(RECEIVE_POLL_INTERVAL_MS)
            }
        }
    }

    // While the tab is on screen it watches the shown address: a payment to
    // it is felt here, once when it is first seen and once when it confirms,
    // and Home does not buzz for it again (iOS `ReceiveView`).
    var watching by remember { mutableStateOf(false) }
    LaunchedEffect(address?.address, lifecycleOwner) {
        val watched = address?.address ?: return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            watching = true
            walletManager.watchedReceiveAddress = watched
            try {
                awaitCancellation()
            } finally {
                watching = false
                if (walletManager.watchedReceiveAddress == watched) walletManager.watchedReceiveAddress = null
            }
        }
    }
    val incoming = address?.let { shownAddress ->
        newPayments(walletState.transactions)
            .firstOrNull { it.type == TransactionType.Incoming && it.address == shownAddress.address }
    }
    var feltPayment by remember(address?.address) { mutableStateOf(incoming?.id) }
    var feltConfirmed by remember(address?.address) { mutableStateOf(incoming?.status == TransactionStatus.Completed) }
    LaunchedEffect(incoming?.id, incoming?.status, watching) {
        val payment = incoming ?: return@LaunchedEffect
        val confirmed = payment.status == TransactionStatus.Completed
        if (watching) {
            // Just seen on its way to the shown address.
            if (feltPayment == null) haptics.perform(WalletHaptic.MediumImpact)
            // The Receive tab confirms a payment it watched land.
            if (confirmed && !feltConfirmed && payment.id == feltPayment) haptics.perform(WalletHaptic.Success)
        }
        feltPayment = payment.id
        feltConfirmed = confirmed
    }

    // A new address is not the one being read or funded.
    var requestingFaucet by remember { mutableStateOf(false) }
    var faucetError by remember { mutableStateOf<String?>(null) }
    var faucetFallbackReason by remember { mutableStateOf<SignetFaucetError?>(null) }
    var faucetJob by remember { mutableStateOf<Job?>(null) }
    val resetFaucet: () -> Unit = {
        faucetJob?.cancel()
        faucetJob = null
        requestingFaucet = false
        faucetError = null
        faucetFallbackReason = null
    }
    LaunchedEffect(address?.address, walletState.network) {
        reading.stop()
        resetFaucet()
    }
    LaunchedEffect(takeover) {
        if (takeover) {
            // Stop polling and dismiss any error immediately while letting
            // the loading button fade out cleanly instead of snapping back
            // to idle text mid-transition.
            faucetJob?.cancel()
            faucetJob = null
            faucetError = null
            faucetFallbackReason = null
        } else {
            requestingFaucet = false
        }
    }

    val requestSignetBitcoin: () -> Unit = request@{
        val target = address ?: return@request
        val network = walletState.network
        if (!network.isSignet || requestingFaucet) return@request
        haptics.perform(WalletHaptic.Selection)
        faucetError = null
        requestingFaucet = true
        faucetJob?.cancel()
        faucetJob = scope.launch {
            try {
                // SHRINCSnet has a faucet of its own, which asks for a small
                // proof of work first.
                if (network == BitcoinNetwork.Shrincsnet) {
                    ShrincsnetFaucetClient.shared.claim(target.address)
                } else {
                    SignetFaucetClient.shared.claim(target.address)
                }
                haptics.perform(WalletHaptic.LightImpact)
                // Poll immediately and a few short beats later so the Receive
                // takeover appears as soon as Esplora indexes the broadcast.
                val delays = longArrayOf(0L, 1_500L, 3_000L, 5_000L)
                for (waitMs in delays) {
                    if (waitMs > 0L) delay(waitMs)
                    if (receivedPayment(newPayments(walletManager.state.value.transactions), target.address) != null) {
                        return@launch
                    }
                    walletManager.pollReceiveAddress(target.index)
                    if (receivedPayment(newPayments(walletManager.state.value.transactions), target.address) != null) {
                        return@launch
                    }
                }
                requestingFaucet = false
            } catch (ex: SignetFaucetException) {
                haptics.perform(WalletHaptic.Error)
                requestingFaucet = false
                when (ex.error) {
                    SignetFaucetError.Unreachable,
                    SignetFaucetError.Empty,
                    SignetFaucetError.Busy,
                    // The other faucets the sheet offers are Signet's;
                    // SHRINCSnet has only its own, so its failures are said
                    // in place.
                    -> if (network == BitcoinNetwork.Signet) faucetFallbackReason = ex.error else faucetError = ex.error.message
                    is SignetFaucetError.RateLimited,
                    is SignetFaucetError.Refused,
                    SignetFaucetError.InvalidAddress,
                    -> faucetError = ex.error.message
                }
            } catch (_: kotlinx.coroutines.CancellationException) {
                // Cancelled because the address, network, or screen changed.
            } catch (_: Throwable) {
                haptics.perform(WalletHaptic.Error)
                requestingFaucet = false
                if (network == BitcoinNetwork.Signet) {
                    faucetFallbackReason = SignetFaucetError.Unreachable
                } else {
                    faucetError = SignetFaucetError.Unreachable.message
                }
            }
        }
    }

    /*
     * Copies the full address. The copy reading confirms it: one pass through
     * the code and the address, with a faint tick for each group
     * (`FeltMotion.CopyReading`), and the Copy button says Copied. A copy
     * while the reading runs copies again and keeps "Copied" up, but neither
     * restarts the reading nor plays its ticks twice. Under reduced motion
     * nothing is read, and one light tick stands for it.
     */
    val copyAddress: () -> Unit = copy@{
        val copiedAddress = address?.address ?: return@copy
        clipboard.setText(AnnotatedString(copiedAddress))
        if (!reading.isReading) {
            val groups = AddressGrouping.groups(copiedAddress).size
            if (reduceMotion) {
                haptics.perform(WalletHaptic.LightImpact)
            } else {
                haptics.copyReading(groups)
                // The clock starts last, so its first frame is the reading's first moment.
                reading.start(groups)
            }
        }
        copied = true
        copyCount += 1
    }
    val readingElapsed: () -> Double? = { reading.elapsed }

    Scaffold(
        modifier = Modifier
            .testTag(UiTestTags.ReceiveScreen)
            .padding(contentPadding)
            // The shell scaffold's padding already carries the status-bar inset;
            // consume it so the nested TopAppBar doesn't apply it a second time.
            .consumeWindowInsets(contentPadding),
        topBar = {
            CenterAlignedTopAppBar(
                expandedHeight = TabTopBarHeight,
                title = { TitleWithSignet {
                    Crossfade(
                        targetState = if (takeover) payment.title else "Receive",
                        animationSpec = if (reduceMotion) FeltMotion.reducedFade() else FeltMotion.actionSwap(),
                        label = "receive-title",
                    ) { title ->
                        Text(title, style = FeltTheme.type.sheetTitle)
                    }
                } },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                actions = {
                    // One action, so one button: a new address takes the
                    // shown one's place. Gone while a payment is showing,
                    // where Done is the only thing left to do.
                    val toolbarFade = if (reduceMotion) FeltMotion.reducedFade<Float>() else FeltMotion.actionSwap()
                    AnimatedVisibility(
                        visible = !takeover,
                        enter = fadeIn(toolbarFade),
                        exit = fadeOut(toolbarFade),
                        modifier = Modifier.padding(end = TabBarActionInset),
                    ) {
                        val turn by animateFloatAsState(
                            targetValue = newAddressCount * 360f,
                            // One unhurried turn that settles without a bounce.
                            animationSpec = if (reduceMotion) {
                                snap()
                            } else {
                                spring(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                    stiffness = Spring.StiffnessLow,
                                )
                            },
                            label = "receive-new-address-turn",
                        )
                        IconButton(
                            onClick = {
                                newAddressCount += 1
                                scope.launch {
                                    walletManager.useNewReceiveAddress()?.let { shown = it }
                                }
                            },
                            // Unavailable while 20 revealed addresses are
                            // unused, so the wallet stays inside the gap a
                            // restore scans.
                            enabled = address != null && walletState.canUseNewAddress,
                            modifier = Modifier.testTag(UiTestTags.ReceiveNewAddress),
                        ) {
                            ToolbarIcon(
                                Icons.Filled.Refresh,
                                contentDescription = "Use new address",
                                // Full ink, as the iPhone's bar buttons are,
                                // and faint while it is off, as theirs are:
                                // on SHRINCSnet, whose wallet has one
                                // address, it always is.
                                tint = MaterialTheme.colorScheme.onSurface.copy(
                                    alpha = if (address != null && walletState.canUseNewAddress) 1f else 0.38f,
                                ),
                                modifier = Modifier.graphicsLayer { rotationZ = turn },
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            PaymentDetailContent(
                modifier = Modifier.weight(1f),
                hero = { qrSize ->
                    // Once a payment is seen its amount stands in the QR
                    // code's square, so nothing under it moves.
                    val activeTakeover = if (takeover) {
                        payment to address?.let { receivedTransaction(walletState.transactions, it.address) }
                            ?.receiveStory()
                    } else {
                        null
                    }
                    AnimatedContent(
                        targetState = activeTakeover,
                        contentKey = { it != null },
                        transitionSpec = {
                            val swap = if (reduceMotion) {
                                fadeIn(FeltMotion.reducedFade()) togetherWith fadeOut(FeltMotion.reducedFade())
                            } else {
                                (fadeIn(FeltMotion.takeoverIn()) +
                                    scaleIn(initialScale = 0.95f, animationSpec = FeltMotion.takeoverIn()))
                                    .togetherWith(
                                        fadeOut(FeltMotion.takeoverOut()) +
                                            scaleOut(targetScale = 0.96f, animationSpec = FeltMotion.takeoverOut()),
                                    )
                            }
                            swap using SizeTransform(clip = false) { _, _ -> snap() }
                        },
                        contentAlignment = Alignment.Center,
                        label = "receive-hero",
                    ) { shownTakeover ->
                        val heroBlur = morphBlur(
                            radius = 2.dp,
                            enterSpec = FeltMotion.takeoverIn(),
                            exitSpec = FeltMotion.takeoverOut(),
                        )
                        if (shownTakeover != null) {
                            val (shownPayment, shownStory) = shownTakeover
                            val spoken = onchainDepositSpoken(shownPayment, settings.useBitcoinSymbol)
                            Box(
                                modifier = Modifier
                                    .size(qrSize + FeltTheme.spacing.comfortable * 2)
                                    .then(heroBlur)
                                    .testTag(UiTestTags.ReceivePayment)
                                    .clearAndSetSemantics {
                                        contentDescription = spoken
                                        liveRegion = LiveRegionMode.Polite
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                ReceivePaymentFace(
                                    status = shownPayment,
                                    amountLabel = formatter.satsParts(shownPayment.amount, settings.useBitcoinSymbol).joined,
                                    amountParts = formatter.satsParts(shownPayment.amount, settings.useBitcoinSymbol),
                                    story = shownStory,
                                    blocks = walletState.recentBlocks,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        } else {
                            // The code carries the address and nothing
                            // else: an address cannot ask for an amount.
                            // Until there is one, the card waits empty.
                            Box(modifier = heroBlur) {
                                QrCard(
                                    content = address?.address.orEmpty(),
                                    size = qrSize,
                                    loading = address == null,
                                    confirmationMessage = COPIED_ADDRESS_MESSAGE,
                                    onCopy = copyAddress,
                                    readingElapsed = readingElapsed,
                                    readingGroups = reading.groups,
                                )
                            }
                        }
                    }
                },
            ) { qrSize ->
                // The whole address, grouped so it can be checked against
                // the sender's screen; tapping copies it. It stays under the
                // amount while a payment is showing. A new address fades
                // into the old one's place; the lines never move.
                Crossfade(
                    targetState = address?.address,
                    animationSpec = if (reduceMotion) FeltMotion.reducedFade() else quietSpec(),
                    label = "receive-address",
                    // As wide as the code's card, so the address starts at
                    // the card's left edge.
                    modifier = Modifier.width(qrSize + FeltTheme.spacing.comfortable * 2),
                ) { shownAddress ->
                    if (shownAddress == null) {
                        // A stand-in of the same shape holds the address's
                        // lines, unseen and unread, until it is known.
                        GroupedAddress(
                            address = ADDRESS_PLACEHOLDER,
                            onClick = {},
                            startsAtEdge = true,
                            modifier = Modifier
                                .alpha(0f)
                                .clearAndSetSemantics {},
                        )
                    } else {
                        GroupedAddress(
                            address = shownAddress,
                            onClick = copyAddress,
                            startsAtEdge = true,
                            // Only the address on show is read, never one fading out.
                            readingElapsed = if (shownAddress == address?.address) readingElapsed else { { null } },
                            modifier = Modifier.testTag(UiTestTags.ReceiveAddress),
                        )
                    }
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = FeltTheme.spacing.comfortable)
                    // The app-wide margin under a bottom button.
                    .padding(bottom = FeltTheme.spacing.comfortable),
                contentAlignment = Alignment.BottomCenter,
            ) {
                if (walletState.network.isSignet) {
                    // Keep the Signet action stack's height reserved across the
                    // takeover so the hero square and address never drop downward
                    // when Copy, Share and Get test bitcoin give way to Done.
                    Column(
                        verticalArrangement = Arrangement.spacedBy(FeltTheme.spacing.default),
                        modifier = Modifier
                            .alpha(0f)
                            .clearAndSetSemantics {},
                    ) {
                        InlineNoticeHost(
                            text = null,
                            severity = NoticeSeverity.Error,
                            reservesLine = true,
                        )
                        PrimaryButton(text = "Share", onClick = {}, enabled = false)
                        PrimaryButton(text = "Get test bitcoin", onClick = {}, enabled = false)
                    }
                }
                // Copy and Share while the code is up, plus the Signet faucet
                // on Signet; a payment swaps them for Done.
                AnimatedContent(
                    targetState = takeover,
                    transitionSpec = {
                        val spec = if (reduceMotion) {
                            FeltMotion.reducedFade<Float>()
                        } else {
                            FeltMotion.actionSwap()
                        }
                        fadeIn(spec) togetherWith fadeOut(spec) using SizeTransform(clip = false) { _, _ -> snap() }
                    },
                    contentAlignment = Alignment.BottomCenter,
                    label = "receive-actions",
                ) { showsTakeover ->
                    if (showsTakeover) {
                        PrimaryButton(
                            text = "Done",
                            onClick = {
                                haptics.perform(WalletHaptic.Selection)
                                onDone()
                            },
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(FeltTheme.spacing.default)) {
                            if (walletState.network.isSignet) {
                                InlineNoticeHost(
                                    text = faucetError,
                                    severity = NoticeSeverity.Error,
                                    reservesLine = true,
                                    contentModifier = Modifier.testTag(UiTestTags.ReceiveFaucetError),
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(FeltTheme.spacing.default)) {
                                CopyButton(
                                    copied = copied,
                                    onClick = copyAddress,
                                    enabled = address != null,
                                    modifier = Modifier.weight(1f),
                                )
                                PrimaryButton(
                                    text = "Share",
                                    onClick = {
                                        address?.let { context.shareText(it.address, subject = "Bitcoin address") }
                                    },
                                    enabled = address != null,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (walletState.network.isSignet) {
                                PrimaryButton(
                                    text = "Get test bitcoin",
                                    onClick = requestSignetBitcoin,
                                    enabled = address != null,
                                    loading = requestingFaucet,
                                    modifier = Modifier.testTag(UiTestTags.ReceiveFaucet),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val fallbackReason = faucetFallbackReason
    val fallbackAddress = address?.address
    if (fallbackReason != null && fallbackAddress != null) {
        SignetFaucetFallbackSheet(
            reason = fallbackReason,
            address = fallbackAddress,
            onRetry = requestSignetBitcoin,
            onDismiss = { faucetFallbackReason = null },
        )
    }
}
