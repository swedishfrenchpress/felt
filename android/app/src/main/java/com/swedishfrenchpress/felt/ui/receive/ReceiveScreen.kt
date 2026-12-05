package com.swedishfrenchpress.felt.ui.receive

import com.swedishfrenchpress.felt.ui.components.GroupedAddress
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.swedishfrenchpress.felt.Core.AmountDisplayPrimary
import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinRequestParser
import com.swedishfrenchpress.felt.Core.Bitcoin.ReceiveAddress
import com.swedishfrenchpress.felt.Core.OnchainDepositStatus
import com.swedishfrenchpress.felt.Core.PriceService
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.WalletManager
import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction
import com.swedishfrenchpress.felt.ui.components.AmountFlipDisplay
import com.swedishfrenchpress.felt.ui.components.GhostButton
import com.swedishfrenchpress.felt.ui.components.OnchainDepositProgress
import com.swedishfrenchpress.felt.ui.components.PaymentDetailContent
import com.swedishfrenchpress.felt.ui.components.PrimaryButton
import com.swedishfrenchpress.felt.ui.components.QrCard
import com.swedishfrenchpress.felt.ui.components.TextButtonContext
import com.swedishfrenchpress.felt.ui.components.TabBarActionInset
import com.swedishfrenchpress.felt.ui.components.ToolbarIcon
import com.swedishfrenchpress.felt.ui.components.onchainDepositSpoken
import com.swedishfrenchpress.felt.ui.components.rememberCopyAction
import com.swedishfrenchpress.felt.ui.components.shareText
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import com.swedishfrenchpress.felt.ui.theme.AmountScale
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.quietSpec
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion

/** How often the tab asks the server about the one address it is showing. */
private const val RECEIVE_POLL_INTERVAL_MS = 10_000L

internal const val COPIED_ADDRESS_MESSAGE = "Copied Bitcoin address"

/** How long Copy reads "Copied" after a tap. */
private const val COPIED_LABEL_MS = 2_000L

/**
 * The payment that reached [address], as the tab shows it: pending until its
 * first block. A payment the wallet sent itself counts, since it used the
 * address just the same.
 */
internal fun receivedPayment(transactions: List<WalletTransaction>, address: String): OnchainDepositStatus? {
    val payment = transactions.firstOrNull {
        it.address == address && (it.type == TransactionType.Incoming || it.isSelfTransfer)
    } ?: return null
    return if (payment.status == TransactionStatus.Completed) {
        OnchainDepositStatus.Received(payment.amount)
    } else {
        OnchainDepositStatus.Pending(payment.amount)
    }
}

/**
 * The Receive tab: an address ready to be paid, with no steps before it. Each
 * time the tab opens it shows the wallet's next unused address, so an address
 * that has been paid is never offered again.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReceiveScreen(
    walletManager: WalletManager,
    settingsManager: SettingsManager,
    priceService: PriceService,
    contentPadding: PaddingValues,
) {
    val walletState by walletManager.state.collectAsState()
    val settings by settingsManager.state.collectAsState()
    val priceState by priceService.state.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val copy = rememberCopyAction()
    val formatter = remember { AmountFormatter() }
    val reduceMotion = rememberReducedMotion()

    // The address this visit is showing. Held here, not read live: once it is
    // paid the wallet's next unused address moves on, and the tab must go on
    // showing the one the payment is arriving at.
    var shown by remember(walletState.network) { mutableStateOf<ReceiveAddress?>(null) }
    val nextUnused = walletState.receiveAddress
    LaunchedEffect(nextUnused, walletState.network) {
        if (shown == null) shown = nextUnused
    }
    var amountSats by remember(walletState.network) { mutableStateOf<Long?>(null) }
    var amountSheetOpen by remember { mutableStateOf(false) }
    // Counts requests for a new address; each one turns the button's icon once.
    var newAddressCount by remember { mutableIntStateOf(0) }
    var copied by remember(shown) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(COPIED_LABEL_MS)
            copied = false
        }
    }

    val address = shown
    val payment = address?.let { receivedPayment(walletState.transactions, it.address) }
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

    val startOver: () -> Unit = {
        amountSats = null
        shown = walletManager.state.value.receiveAddress
    }

    Scaffold(
        modifier = Modifier
            .testTag(UiTestTags.ReceiveScreen)
            .padding(contentPadding)
            // The shell scaffold's padding already carries the status-bar inset;
            // consume it so the nested TopAppBar doesn't apply it a second time.
            .consumeWindowInsets(contentPadding),
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Crossfade(
                        targetState = if (takeover) payment.title else "Receive",
                        animationSpec = if (reduceMotion) snap() else tween(200),
                        label = "receive-title",
                    ) { title ->
                        Text(title, style = CashuTheme.type.sheetTitle)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                actions = {
                    // One action, so one button: a new address takes the
                    // shown one's place. Gone while a payment is showing,
                    // where Done is the only thing left to do.
                    AnimatedVisibility(
                        visible = !takeover,
                        enter = if (reduceMotion) fadeIn(snap()) else fadeIn(tween(200)),
                        exit = if (reduceMotion) fadeOut(snap()) else fadeOut(tween(200)),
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
                                    walletManager.useNewReceiveAddress()?.let { fresh ->
                                        amountSats = null
                                        shown = fresh
                                    }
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
                                modifier = Modifier.graphicsLayer { rotationZ = turn },
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        if (address == null) return@Scaffold
        val request = BitcoinRequestParser.uri(address.address, amountSats)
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
                    Crossfade(
                        targetState = takeover,
                        animationSpec = if (reduceMotion) snap() else tween(200),
                        label = "receive-hero",
                    ) { showsTakeover ->
                        if (showsTakeover && payment != null) {
                            val spoken = onchainDepositSpoken(payment, settings.useBitcoinSymbol)
                            Box(
                                modifier = Modifier
                                    .size(qrSize + CashuTheme.spacing.comfortable * 2)
                                    .testTag(UiTestTags.ReceivePayment)
                                    .clearAndSetSemantics {
                                        contentDescription = spoken
                                        liveRegion = LiveRegionMode.Polite
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                OnchainDepositProgress(
                                    status = payment,
                                    amountLabel = formatter.satsParts(payment.amount, settings.useBitcoinSymbol).joined,
                                )
                            }
                        } else {
                            QrCard(
                                content = request,
                                copyText = address.address,
                                size = qrSize,
                                confirmationMessage = COPIED_ADDRESS_MESSAGE,
                            )
                        }
                    }
                },
            ) {
                val requested = amountSats
                if (requested != null && !takeover) {
                    AmountFlipDisplay(
                        amountSats = requested,
                        primary = AmountDisplayPrimary.fromRaw(settings.amountDisplayPrimary),
                        onFlip = { settingsManager.setAmountDisplayPrimary(it.rawValue) },
                        btcPrice = priceState.btcPrice.takeIf { settings.showFiatBalance && it > 0 },
                        currencyCode = priceState.currencyCode,
                        useBitcoinSymbol = settings.useBitcoinSymbol,
                        primaryScale = AmountScale.Compact,
                        primaryAccessibilityPrefix = "Requested amount",
                    )
                }
                // The whole address, grouped so it can be checked against
                // the sender's screen; tapping copies it. It stays under the
                // amount while a payment is showing. A new address fades
                // into the old one's place; the lines never move.
                Crossfade(
                    targetState = address.address,
                    animationSpec = if (reduceMotion) snap() else quietSpec(),
                    label = "receive-address",
                ) { shownAddress ->
                    GroupedAddress(
                        address = shownAddress,
                        onClick = { copy(shownAddress, COPIED_ADDRESS_MESSAGE) },
                        modifier = Modifier.testTag(UiTestTags.ReceiveAddress),
                    )
                }
            }
            Column(
                modifier = Modifier
                    .padding(horizontal = CashuTheme.spacing.comfortable)
                    .padding(bottom = CashuTheme.spacing.snug),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(CashuTheme.spacing.micro),
            ) {
                // The same three actions through a payment and after it; a
                // payment only swaps the first pair for the one way on.
                Crossfade(
                    targetState = takeover,
                    animationSpec = if (reduceMotion) snap() else tween(200),
                    label = "receive-actions",
                ) { showsTakeover ->
                    if (showsTakeover) {
                        PrimaryButton(text = "Done", onClick = startOver)
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(CashuTheme.spacing.default)) {
                            PrimaryButton(
                                // The button says the copy happened, in place.
                                text = if (copied) "Copied" else "Copy",
                                onClick = {
                                    copy(address.address, COPIED_ADDRESS_MESSAGE)
                                    copied = true
                                },
                                modifier = Modifier.weight(1f),
                            )
                            PrimaryButton(
                                text = "Share",
                                onClick = { context.shareText(request, subject = "Bitcoin address") },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
                GhostButton(
                    context = TextButtonContext.Screen,
                    text = "Request amount",
                    onClick = { amountSheetOpen = true },
                    // Kept in place through a payment, so the buttons above
                    // it never move; it has nothing to request then.
                    enabled = !takeover,
                )
            }
        }
    }

    if (amountSheetOpen) {
        RequestAmountSheet(
            initialAmount = amountSats,
            settingsManager = settingsManager,
            priceService = priceService,
            onDone = {
                amountSats = it
                amountSheetOpen = false
            },
            onDismiss = { amountSheetOpen = false },
        )
    }
}
