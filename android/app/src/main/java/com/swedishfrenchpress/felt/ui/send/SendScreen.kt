package com.swedishfrenchpress.felt.ui.send

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.DisposableEffect
import com.swedishfrenchpress.felt.Core.WalletHaptic
import com.swedishfrenchpress.felt.Core.rememberWalletHaptics
import com.swedishfrenchpress.felt.ui.components.PrimaryButton
import com.swedishfrenchpress.felt.ui.home.hasLoadedTransactions
import com.swedishfrenchpress.felt.ui.theme.quietFade
import com.swedishfrenchpress.felt.ui.theme.quietSpec
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import com.swedishfrenchpress.felt.Core.AmountDisplayPrimary
import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.Bitcoin.SendAmount
import com.swedishfrenchpress.felt.Core.PriceService
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.TransactionDisplay
import com.swedishfrenchpress.felt.Core.Vault.VaultManager
import com.swedishfrenchpress.felt.Core.Vault.VaultSendRule
import com.swedishfrenchpress.felt.Core.WalletManager
import com.swedishfrenchpress.felt.ui.components.AmountFlipDisplay
import com.swedishfrenchpress.felt.ui.components.AmountNote
import com.swedishfrenchpress.felt.ui.components.HeroAmountMetrics
import com.swedishfrenchpress.felt.ui.components.NoticeSeverity
import com.swedishfrenchpress.felt.ui.components.NumberPadFooter
import com.swedishfrenchpress.felt.ui.components.TabBarActionInset
import com.swedishfrenchpress.felt.ui.components.TabTopBarHeight
import com.swedishfrenchpress.felt.ui.components.ToolbarIcon
import com.swedishfrenchpress.felt.ui.components.amountHeroHeight
import com.swedishfrenchpress.felt.ui.components.bitcoinAmountText
import com.swedishfrenchpress.felt.ui.components.entryNoteRoom
import com.swedishfrenchpress.felt.ui.components.fittingEntryScale
import com.swedishfrenchpress.felt.ui.components.leavingRoomAbove
import com.swedishfrenchpress.felt.ui.components.rememberCopyAction
import com.swedishfrenchpress.felt.ui.receive.COPIED_ADDRESS_MESSAGE
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import com.swedishfrenchpress.felt.ui.theme.AmountScale
import com.swedishfrenchpress.felt.ui.theme.CashuTheme

private val MinimumTouchTarget = 48.dp

/** Material's icon size, which the recipient row's clear glyph is drawn at. */
private val ClearGlyphSize = 24.dp

/**
 * The Send tab: amount first. The tab is the amount step itself, with the
 * keypad, Max and Continue; the address and the review follow in a sheet.
 * An address that is already known, from a scan or a link, is pinned under
 * the amount.
 */
@Composable
internal fun SendScreen(
    walletManager: WalletManager,
    vaultManager: VaultManager,
    settingsManager: SettingsManager,
    priceService: PriceService,
    flow: SendFlowState,
    onContinue: () -> Unit,
    onScan: () -> Unit,
    contentPadding: PaddingValues,
) {
    val walletState by walletManager.state.collectAsState()
    val settings by settingsManager.state.collectAsState()
    val priceState by priceService.state.collectAsState()
    val vaultState by vaultManager.state.collectAsState()
    val formatter = remember { AmountFormatter() }
    val scope = rememberCoroutineScope()
    val copy = rememberCopyAction()
    val haptics = rememberWalletHaptics()

    val entryFiatPrice = priceState.btcPrice.takeIf { settings.showFiatBalance && it > 0 }
    val entryContext = SendAmountEntry.context(settings.amountDisplayPrimary, entryFiatPrice ?: 0.0)
    // Flipping between bitcoin and fiat keeps the amount and retypes the pad.
    var previousEntryContext by remember { mutableStateOf(entryContext) }
    LaunchedEffect(entryContext) {
        flow.amountRaw = SendAmountEntry.convert(flow.amountRaw, previousEntryContext, entryContext)
        previousEntryContext = entryContext
    }
    // An amount that came with a scanned or linked request fills the pad.
    LaunchedEffect(flow.requestedAmountSats, entryContext) {
        val requested = flow.requestedAmountSats ?: return@LaunchedEffect
        flow.amountRaw = SendAmountEntry.rawNotExceeding(requested, entryContext)
        flow.requestedAmountSats = null
    }

    val balance = walletState.balance
    val enteredSats = SendAmountEntry.amountSats(flow.amountRaw, entryContext)
    val validation = SendAmountEntry.validation(enteredSats, balance)
    val insufficient = validation == SendAmountValidation.InsufficientBalance && !flow.usesMax
    // What stops a payment into the vault: it takes one payment, and it has
    // to be worth the fee of moving it back.
    val vaultNote = VaultSendRule.note(vaultState, flow.recipient, enteredSats) {
        formatter.formatWalletSats(it, settings.useBitcoinSymbol)
    }

    // Max shows what the recipient gets: everything spendable, less the fee
    // at the normal speed. Asking takes the server's fee estimates, so the
    // whole balance stands in until the answer is back.
    var maxJob by remember { mutableStateOf<Job?>(null) }
    var findingMax by remember { mutableStateOf(false) }
    val cancelMax: () -> Unit = {
        maxJob?.cancel()
        maxJob = null
        findingMax = false
    }
    val useMax: () -> Unit = {
        cancelMax()
        flow.usesMax = true
        flow.amountRaw = SendAmountEntry.rawNotExceeding(balance, entryContext)
        findingMax = true
        maxJob = scope.launch {
            try {
                val sendable = walletManager.maxSendAmount(flow.recipient)
                if (sendable != null && flow.usesMax) {
                    flow.amountRaw = SendAmountEntry.rawNotExceeding(sendable, entryContext)
                }
            } finally {
                findingMax = false
            }
        }
    }

    // Nothing to spend and nothing started: the keypad gives way to the empty
    // state. Only once the wallet's history has been read, so a funded wallet
    // never flashes it on launch.
    val showsEmptyState = walletState.hasLoadedTransactions && balance == 0L &&
        flow.recipient == null && flow.amountRaw.isEmpty() && !flow.usesMax && !flow.entersAmount
    // Leaving the tab with nothing typed puts the empty state back for next time.
    DisposableEffect(flow) {
        onDispose { if (flow.amountRaw.isEmpty()) flow.entersAmount = false }
    }

    SendScreenContent(
        amountRaw = flow.amountRaw,
        enteredSats = enteredSats,
        primary = entryContext.primary,
        onFlip = {
            cancelMax()
            settingsManager.setAmountDisplayPrimary(it.rawValue)
        },
        btcPrice = entryFiatPrice,
        currencyCode = priceState.currencyCode,
        useBitcoinSymbol = settings.useBitcoinSymbol,
        note = (SendAmountEntry.InsufficientBalanceNote.takeIf { insufficient } ?: vaultNote)
            ?.let { AmountNote(it, NoticeSeverity.Caution) },
        recipient = flow.recipient,
        isVaultRecipient = { vaultState.isNamedVault(it) },
        onCopyRecipient = { copy(it, COPIED_ADDRESS_MESSAGE) },
        onClearRecipient = { flow.recipient = null },
        balanceText = formatter.formatWalletSats(balance, settings.useBitcoinSymbol),
        usesMax = flow.usesMax,
        // An empty wallet offered a Max that filled in zero.
        onUseMax = useMax.takeIf { balance > 0L && walletState.isRuntimeReady },
        isFindingMax = findingMax,
        onAmountChange = {
            cancelMax()
            flow.usesMax = false
            flow.amountRaw = it
        },
        onContinue = {
            flow.review = if (flow.usesMax) SendAmount.Max else SendAmount.Exact(enteredSats)
            onContinue()
        },
        continueEnabled = walletState.isRuntimeReady && !findingMax &&
            (validation == SendAmountValidation.Valid || (flow.usesMax && enteredSats > 0L)) &&
            VaultSendRule.allows(vaultState, flow.recipient, enteredSats, walletState.transactions),
        showsEmptyState = showsEmptyState,
        onEnterAmount = {
            haptics.perform(WalletHaptic.Selection)
            flow.entersAmount = true
        },
        onScan = onScan,
        contentPadding = contentPadding,
    )
}

/**
 * The Send tab as drawn, from the values [SendScreen] works out: the amount,
 * the recipient under it, and under those either the available line, the
 * keypad and Continue, or, with nothing to spend, the empty state and "Enter
 * an amount". The two faces under the amount trade places by cross-fade; the
 * amount itself never moves.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SendScreenContent(
    amountRaw: String,
    enteredSats: Long,
    primary: AmountDisplayPrimary,
    onFlip: (AmountDisplayPrimary) -> Unit,
    btcPrice: Double?,
    currencyCode: String,
    useBitcoinSymbol: Boolean,
    note: AmountNote?,
    recipient: String?,
    isVaultRecipient: (String) -> Boolean,
    onCopyRecipient: (String) -> Unit,
    onClearRecipient: () -> Unit,
    balanceText: String,
    usesMax: Boolean,
    onUseMax: (() -> Unit)?,
    isFindingMax: Boolean,
    onAmountChange: (String) -> Unit,
    onContinue: () -> Unit,
    continueEnabled: Boolean,
    showsEmptyState: Boolean,
    onEnterAmount: () -> Unit,
    onScan: () -> Unit,
    contentPadding: PaddingValues,
) {
    val reduceMotion = rememberReducedMotion()
    Scaffold(
        modifier = Modifier
            .testTag(UiTestTags.SendScreen)
            .padding(contentPadding)
            // The shell scaffold's padding already carries the status-bar inset;
            // consume it so the nested TopAppBar doesn't apply it a second time.
            .consumeWindowInsets(contentPadding),
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text("Send", style = CashuTheme.type.sheetTitle) },
                expandedHeight = TabTopBarHeight,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                actions = {
                    IconButton(
                        onClick = onScan,
                        modifier = Modifier
                            .padding(end = TabBarActionInset)
                            .testTag(UiTestTags.SendScan),
                    ) {
                        ToolbarIcon(
                            imageVector = Icons.Outlined.QrCodeScanner,
                            contentDescription = "Scan QR Code",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
            )
        },
    ) { padding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            val noteRoom = entryNoteRoom(note, maxWidth - CashuTheme.spacing.comfortable * 2)
            // What the amount's cell holds besides the amount and its line:
            // the inset over it, and the recipient under it while one is set.
            // The recipient's room eases in and out, so on a short screen the
            // keypad glides to make way for it instead of stepping.
            val toRowGap = CashuTheme.spacing.micro
            val toRowRoom by animateDpAsState(
                targetValue = if (recipient != null) MinimumTouchTarget + toRowGap else 0.dp,
                label = "send-recipient-room",
            )
            val aroundAmount = HeroAmountMetrics.TopInset + toRowRoom
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = CashuTheme.spacing.comfortable),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // One flexible cell with the amount at its top, exactly where
                // the Wallet tab's balance is, so switching tabs changes the
                // number without moving it. Everything that comes and goes
                // sits under the amount for the same reason: a note takes the
                // conversion line's place, and the recipient goes under that.
                // The room left over falls between this block and the
                // available row, or holds the empty state. Where the cell is
                // short the amount steps down a rung instead of squeezing
                // that line out.
                BoxWithConstraints(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    val cellHeight = maxHeight
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = HeroAmountMetrics.TopInset),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        AmountFlipDisplay(
                            amountSats = enteredSats,
                            primary = primary,
                            onFlip = onFlip,
                            btcPrice = btcPrice,
                            currencyCode = currencyCode,
                            useBitcoinSymbol = useBitcoinSymbol,
                            entryRaw = amountRaw,
                            entryScale = fittingEntryScale(cellHeight - aroundAmount, noteRoom),
                            primaryAccessibilityPrefix = "Send amount",
                            note = note,
                            holdsNoteLine = true,
                            // Kept off the screen's edges, so a long amount
                            // shrinks to fit instead of running up to them.
                            modifier = Modifier.padding(
                                horizontal = HeroAmountMetrics.SideInset - CashuTheme.spacing.comfortable,
                            ),
                        )
                        // Nothing sits under the row but spare room, so it
                        // only fades: there is no layout to carry along.
                        AnimatedVisibility(
                            visible = recipient != null,
                            enter = fadeIn(),
                            exit = fadeOut(),
                        ) {
                            // Keeps the address on screen while the row fades away.
                            var lastRecipient by remember { mutableStateOf("") }
                            recipient?.let { lastRecipient = it }
                            PinnedToRow(
                                address = lastRecipient,
                                isVault = isVaultRecipient(lastRecipient),
                                onCopy = { onCopyRecipient(lastRecipient) },
                                onClear = onClearRecipient,
                                modifier = Modifier.padding(top = toRowGap),
                            )
                        }
                        // The empty state, centred in the room between the
                        // amount and "Enter an amount", with at least 24 dp
                        // above and below it. Where that room is short (large
                        // text, a small screen) it scrolls instead of being cut.
                        AnimatedVisibility(
                            visible = showsEmptyState,
                            modifier = Modifier.weight(1f, fill = false),
                            enter = fadeIn(quietSpec()),
                            exit = fadeOut(quietSpec()),
                        ) {
                            BoxWithConstraints(Modifier.fillMaxSize()) {
                                val room = maxHeight
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .verticalScroll(rememberScrollState())
                                        .heightIn(min = room)
                                        .padding(vertical = CashuTheme.spacing.section),
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    SendEmptyState()
                                }
                            }
                        }
                    }
                }
                AnimatedContent(
                    targetState = showsEmptyState,
                    transitionSpec = {
                        quietFade().using(
                            // Under reduced motion the faces only fade: the
                            // room they take changes at once.
                            SizeTransform(clip = false) { _, _ ->
                                if (reduceMotion) snap() else spring(stiffness = Spring.StiffnessMedium)
                            },
                        )
                    },
                    contentAlignment = Alignment.BottomCenter,
                    label = "send-empty-or-keypad",
                ) { empty ->
                    if (empty) {
                        Column {
                            Spacer(Modifier.height(CashuTheme.spacing.default))
                            PrimaryButton(
                                text = SendEmptyCopy.EnterAmount,
                                onClick = onEnterAmount,
                                modifier = Modifier.testTag(UiTestTags.SendEnterAmount),
                            )
                            Spacer(Modifier.height(CashuTheme.spacing.comfortable))
                            Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
                        }
                    } else {
                        Column(
                            modifier = Modifier.leavingRoomAbove(
                                amountHeroHeight(AmountScale.Compact) + noteRoom + aroundAmount,
                            ),
                        ) {
                            SpendableBalanceRow(
                                balanceText = balanceText,
                                usesMax = usesMax,
                                onUseMax = onUseMax,
                                isFindingMax = isFindingMax,
                            )
                            Spacer(Modifier.height(CashuTheme.spacing.snug))
                            NumberPadFooter(
                                amount = amountRaw,
                                onAmountChange = onAmountChange,
                                buttonText = "Continue",
                                onButtonClick = onContinue,
                                decimals = if (primary == AmountDisplayPrimary.Fiat) 2 else 0,
                                buttonEnabled = continueEnabled,
                                buttonModifier = Modifier.testTag(UiTestTags.SendContinue),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * The recipient, pinned under the amount once it is known, centered as the
 * amount is. Tapping the address copies it; the trailing button lets go of it.
 */
@Composable
private fun PinnedToRow(
    address: String,
    /** The address is the wallet's own vault: it is named, and it is not for copying. */
    isVault: Boolean,
    onCopy: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shown = if (isVault) VaultSendRule.RECIPIENT else TransactionDisplay.middleTruncated(address)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            // The button's glyph sits this far inside its touch target. The
            // same room in front centers what is seen, not the touch targets.
            .padding(start = (MinimumTouchTarget - ClearGlyphSize) / 2)
            .heightIn(min = MinimumTouchTarget)
            .testTag(UiTestTags.SendRecipient),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .heightIn(min = MinimumTouchTarget)
                .then(
                    if (isVault) {
                        // A vault takes one payment, from this wallet: its
                        // address is not handed out.
                        Modifier.clearAndSetSemantics { contentDescription = "Recipient ${VaultSendRule.RECIPIENT}" }
                    } else {
                        Modifier
                            .clickable(role = Role.Button, onClickLabel = "Copy address", onClick = onCopy)
                            // One "Recipient …" announcement, not "To" then the value.
                            .clearAndSetSemantics {
                                contentDescription = "Recipient $address"
                                role = Role.Button
                                onClick(label = "Copy address") {
                                    onCopy()
                                    true
                                }
                            }
                    },
                ),
        ) {
            Text(
                text = "To",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(CashuTheme.spacing.snug))
            Text(
                text = shown,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
        }
        IconButton(onClick = onClear) {
            Icon(
                imageVector = Icons.Outlined.Cancel,
                contentDescription = "Remove address",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * What can be spent, with Max beside it. Once used, Max reads "Using Max"
 * until the amount changes: that is the whole explanation of an amount that
 * came out under the balance.
 *
 * The row is centred around "Max", the label it nearly always shows. "Using
 * Max" starts where "Max" does and runs on to the right, so becoming it does
 * not push the balance beside it sideways. When the two cannot share a line
 * (a long balance, or large text) Max goes under the balance, centred the
 * same way; whether it does never depends on which label is showing.
 */
@Composable
private fun SpendableBalanceRow(
    balanceText: String,
    usesMax: Boolean,
    onUseMax: (() -> Unit)?,
    isFindingMax: Boolean,
) {
    val gap = CashuTheme.spacing.default
    val labelStyle = MaxLabelStyle
    val measurer = rememberTextMeasurer()
    val maxLabelWidth = remember(labelStyle) { measurer.measure(MAX_LABEL, labelStyle).size.width }
    val usingMaxLabelWidth = remember(labelStyle) { measurer.measure(MAX_USED_LABEL, labelStyle).size.width }
    Layout(
        modifier = Modifier.fillMaxWidth(),
        content = {
            Box(Modifier.heightIn(min = MinimumTouchTarget), contentAlignment = Alignment.Center) {
                Text(
                    text = bitcoinAmountText("$balanceText available"),
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            if (onUseMax != null) {
                val label = if (usesMax) MAX_USED_LABEL else MAX_LABEL
                MaxButton(
                    label = label,
                    onClick = onUseMax,
                    enabled = !isFindingMax,
                    isFindingMax = isFindingMax,
                    modifier = Modifier
                        .testTag(UiTestTags.SendMax)
                        .semantics {
                            contentDescription = label
                            if (isFindingMax) stateDescription = "Checking the network fee"
                        },
                )
            }
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val loose = Constraints(maxWidth = width)
        val balance = measurables[0].measure(loose)
        val button = measurables.getOrNull(1)?.measure(loose)
        if (button == null) {
            return@Layout layout(width, balance.height) { balance.placeRelative((width - balance.width) / 2, 0) }
        }
        // The button is as wide as its label, and never narrower than a
        // touch target.
        val touchTarget = MinimumTouchTarget.roundToPx()
        val maxWidth = maxOf(touchTarget, maxLabelWidth)
        val usingMaxWidth = maxOf(touchTarget, usingMaxLabelWidth)
        val gapPx = gap.roundToPx()
        // A short label sits centred in its touch target, so the two labels
        // begin at different distances inside their buttons. The longer one
        // is moved back by the difference: its first letter stands where
        // "Max" has its own.
        val maxInset = (maxWidth - maxLabelWidth).coerceAtLeast(0) / 2
        val usingMaxInset = (usingMaxWidth - usingMaxLabelWidth).coerceAtLeast(0) / 2
        val runOn = if (usesMax) maxInset - usingMaxInset else 0
        // Centred as if the button always read "Max".
        val start = (width - (balance.width + gapPx + maxWidth)) / 2
        val buttonStart = start + balance.width + gapPx
        // One line only if the longer label would still end on screen.
        if (start >= 0 && buttonStart + maxInset - usingMaxInset + usingMaxWidth <= width) {
            val height = maxOf(balance.height, button.height)
            layout(width, height) {
                balance.placeRelative(start, (height - balance.height) / 2)
                button.placeRelative(buttonStart + runOn, (height - button.height) / 2)
            }
        } else {
            layout(width, balance.height + button.height) {
                balance.placeRelative((width - balance.width) / 2, 0)
                val centred = (width - maxWidth) / 2
                button.placeRelative(
                    (centred + runOn).coerceAtMost(width - button.width).coerceAtLeast(0),
                    balance.height,
                )
            }
        }
    }
}

private const val MAX_LABEL = "Max"
private const val MAX_USED_LABEL = "Using Max"

private val MaxLabelStyle: TextStyle
    @Composable get() = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium)

/** The Max control under one of its two labels. */
@Composable
private fun MaxButton(
    label: String,
    onClick: () -> Unit,
    enabled: Boolean,
    isFindingMax: Boolean,
    modifier: Modifier = Modifier,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .defaultMinSize(minWidth = MinimumTouchTarget, minHeight = MinimumTouchTarget),
        contentPadding = PaddingValues(horizontal = 0.dp),
    ) {
        // The label keeps the button's width while the spinner stands in.
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaxLabelStyle,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.alpha(if (isFindingMax) 0f else 1f),
            )
            if (isFindingMax) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}
