package com.swedishfrenchpress.felt.ui.send

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import com.swedishfrenchpress.felt.Core.AmountDisplayPrimary
import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.Bitcoin.SendAmount
import com.swedishfrenchpress.felt.Core.PriceService
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.TransactionDisplay
import com.swedishfrenchpress.felt.Core.WalletManager
import com.swedishfrenchpress.felt.ui.components.AmountFlipDisplay
import com.swedishfrenchpress.felt.ui.components.AmountNote
import com.swedishfrenchpress.felt.ui.components.NoticeSeverity
import com.swedishfrenchpress.felt.ui.components.NumberPadFooter
import com.swedishfrenchpress.felt.ui.components.TabBarActionInset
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

/**
 * The Send tab: amount first. The tab is the amount step itself, with the
 * keypad, Max and Continue; the address and the review follow in a sheet.
 * An address that is already known, from a scan or a link, is pinned above
 * the amount.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SendScreen(
    walletManager: WalletManager,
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
    val formatter = remember { AmountFormatter() }
    val scope = rememberCoroutineScope()
    val copy = rememberCopyAction()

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
                            contentDescription = "Scan QR",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
            )
        },
    ) { padding ->
        val note = SendAmountEntry.InsufficientBalanceNote.takeIf { insufficient }
            ?.let { AmountNote(it, NoticeSeverity.Caution) }
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            val noteRoom = entryNoteRoom(note, maxWidth - CashuTheme.spacing.comfortable * 2)
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = CashuTheme.spacing.comfortable),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // The row and its gap animate together, so the amount under
                // it glides instead of dropping a line in one frame.
                AnimatedVisibility(
                    visible = flow.recipient != null,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    // Keeps the address on screen while the row fades away.
                    var lastRecipient by remember { mutableStateOf("") }
                    flow.recipient?.let { lastRecipient = it }
                    PinnedToRow(
                        address = lastRecipient,
                        onCopy = { copy(lastRecipient, COPIED_ADDRESS_MESSAGE) },
                        onClear = { flow.recipient = null },
                    )
                }
                // One flexible cell, the amount centered in it. A note takes
                // the conversion line under the amount, so it never pushes
                // the amount up. Where the cell is short the amount steps
                // down a rung instead of squeezing that line out.
                BoxWithConstraints(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    AmountFlipDisplay(
                        amountSats = enteredSats,
                        primary = entryContext.primary,
                        onFlip = {
                            cancelMax()
                            settingsManager.setAmountDisplayPrimary(it.rawValue)
                        },
                        btcPrice = entryFiatPrice,
                        currencyCode = priceState.currencyCode,
                        useBitcoinSymbol = settings.useBitcoinSymbol,
                        entryRaw = flow.amountRaw,
                        entryScale = fittingEntryScale(maxHeight, noteRoom),
                        primaryAccessibilityPrefix = "Send amount",
                        note = note,
                        holdsNoteLine = true,
                    )
                }
                SpendableBalanceRow(
                    balanceText = formatter.formatWalletSats(balance, settings.useBitcoinSymbol),
                    usesMax = flow.usesMax,
                    // An empty wallet offered a Max that filled in zero.
                    onUseMax = useMax.takeIf { balance > 0L && walletState.isRuntimeReady },
                    isFindingMax = findingMax,
                )
                Spacer(Modifier.height(CashuTheme.spacing.snug))
                NumberPadFooter(
                    amount = flow.amountRaw,
                    onAmountChange = {
                        cancelMax()
                        flow.usesMax = false
                        flow.amountRaw = it
                    },
                    buttonText = "Continue",
                    onButtonClick = {
                        flow.review = if (flow.usesMax) SendAmount.Max else SendAmount.Exact(enteredSats)
                        onContinue()
                    },
                    modifier = Modifier.leavingRoomAbove(amountHeroHeight(AmountScale.Compact) + noteRoom),
                    decimals = if (entryContext.primary == AmountDisplayPrimary.Fiat) 2 else 0,
                    buttonEnabled = walletState.isRuntimeReady && !findingMax &&
                        (validation == SendAmountValidation.Valid || (flow.usesMax && enteredSats > 0L)),
                    buttonModifier = Modifier.testTag(UiTestTags.SendContinue),
                )
            }
        }
    }
}

/**
 * The recipient, pinned above the amount once it is known. Tapping the
 * address copies it; the trailing button lets go of it.
 */
@Composable
private fun PinnedToRow(
    address: String,
    onCopy: () -> Unit,
    onClear: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = MinimumTouchTarget)
            .testTag(UiTestTags.SendRecipient),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .weight(1f)
                .heightIn(min = MinimumTouchTarget)
                .clickable(role = Role.Button, onClickLabel = "Copy address", onClick = onCopy)
                // One "Recipient …" announcement, not "To" then the value.
                .clearAndSetSemantics {
                    contentDescription = "Recipient $address"
                    role = Role.Button
                    onClick(label = "Copy address") {
                        onCopy()
                        true
                    }
                },
        ) {
            Text(
                text = "To",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(CashuTheme.spacing.snug))
            Text(
                text = TransactionDisplay.middleTruncated(address),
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
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpendableBalanceRow(
    balanceText: String,
    usesMax: Boolean,
    onUseMax: (() -> Unit)?,
    isFindingMax: Boolean,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(CashuTheme.spacing.default, Alignment.CenterHorizontally),
    ) {
        Box(Modifier.heightIn(min = MinimumTouchTarget), contentAlignment = Alignment.Center) {
            Text(
                text = bitcoinAmountText("$balanceText available"),
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        if (onUseMax != null) {
            val label = if (usesMax) "Using Max" else "Max"
            TextButton(
                onClick = onUseMax,
                enabled = !isFindingMax,
                modifier = Modifier
                    .defaultMinSize(minWidth = MinimumTouchTarget, minHeight = MinimumTouchTarget)
                    .testTag(UiTestTags.SendMax)
                    .semantics {
                        contentDescription = label
                        if (isFindingMax) stateDescription = "Checking the network fee"
                    },
                contentPadding = PaddingValues(horizontal = 0.dp),
            ) {
                // The label keeps the button's width while the spinner stands in.
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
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
    }
}
