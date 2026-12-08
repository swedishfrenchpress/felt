package com.swedishfrenchpress.felt.ui.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.LaunchedEffect
import com.swedishfrenchpress.felt.Core.TransactionDetailField
import com.swedishfrenchpress.felt.Models.Chain.BlockConfirmation
import com.swedishfrenchpress.felt.Models.Chain.ChainBlock
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.ui.blocks.BlockConfirmationCard
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swedishfrenchpress.felt.Core.AmountDisplayText
import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.DateDisplay
import com.swedishfrenchpress.felt.Core.PriceService
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.TransactionDisplay
import com.swedishfrenchpress.felt.Core.WalletManager
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.Vault.EspressoChecks
import com.swedishfrenchpress.felt.ui.vault.EspressoCheckSection
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.swedishfrenchpress.felt.Core.displayTransactionAmount
import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.WalletTransaction
import com.swedishfrenchpress.felt.Models.liveDetail
import com.swedishfrenchpress.felt.ui.components.ActivityDetailSheet
import com.swedishfrenchpress.felt.ui.components.AmountHero
import com.swedishfrenchpress.felt.ui.components.AmountText
import com.swedishfrenchpress.felt.ui.components.ExplorerLinkRow
import com.swedishfrenchpress.felt.ui.components.InspectorRow
import com.swedishfrenchpress.felt.ui.components.InspectorRowStyle
import com.swedishfrenchpress.felt.ui.components.openInBrowser
import com.swedishfrenchpress.felt.ui.components.rememberCopyAction
import com.swedishfrenchpress.felt.ui.components.rememberSheetDismissAction
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import com.swedishfrenchpress.felt.ui.theme.AmountScale
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.LeadingLabel
import com.swedishfrenchpress.felt.ui.theme.atSize
import com.swedishfrenchpress.felt.ui.theme.withMonoDigits

/**
 * Content-fitting bottom sheet for a transaction. Every detail opens over the
 * originating list instead of replacing it with a pushed full-screen
 * destination (iOS `TransactionDetailView` parity): the amount, the block
 * confirmation card saying where the payment stands, and the rows.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionReceiptSheet(
    transaction: WalletTransaction,
    walletManager: WalletManager,
    settingsManager: SettingsManager,
    priceService: PriceService,
    onDismissRequest: () -> Unit,
    onBackdropVisibilityChanged: (Boolean) -> Unit = {},
    /** Espresso's list of vault spends, for the receipts of a vault's two payments. */
    espressoChecks: EspressoChecks? = null,
    // Espresso's check goes here: what Espresso's own list says about a
    // vault, on a vault payment's receipt. Built by its own slice.
    espressoCheck: (@Composable () -> Unit)? = null,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val dismiss = rememberSheetDismissAction(sheetState)
    val walletState by walletManager.state.collectAsState()
    val settings by settingsManager.state.collectAsState()
    val priceState by priceService.state.collectAsState()
    val context = LocalContext.current
    val copy = rememberCopyAction()
    val formatter = remember { AmountFormatter() }

    // Follow the row while it lives, so an open receipt turns from Pending to
    // Confirmed in place; keep the last copy if the wallet drops it.
    var lastKnown by remember(transaction.id) { mutableStateOf(transaction) }
    walletState.transactions.liveDetail(transaction.id)?.let { lastKnown = it }
    val current = lastKnown

    val title = TransactionDisplay.title(current)
    // The date follows the phone's clock setting, so a switch between the
    // 12 and 24-hour clock rewrites an open detail.
    val uses24HourClock = DateDisplay.systemUses24HourClock
    val fields = remember(current, settings.useBitcoinSymbol, uses24HourClock) {
        TransactionDisplay.detailFields(current) { fee ->
            formatter.formatWalletSats(fee, settings.useBitcoinSymbol)
        }
    }
    val explorerUrl = walletState.network.transactionUrl(current.id)
    // How long a payment this wallet made usually waits for its block.
    var expectedWait by remember(transaction.id) { mutableStateOf<Long?>(null) }
    LaunchedEffect(transaction.id) {
        if (current.isPending && current.type == TransactionType.Outgoing) {
            expectedWait = walletManager.usualWaitMillis(current.id, current.fee, current.dateEpochMillis)
        }
    }

    // A vault's payments: what Espresso's own list says about the vault,
    // once its bitcoin is moving back out. Bitcoin's main network only.
    val espresso = espressoChecks?.snapshot?.collectAsState()?.value
    val espressoState = espresso?.state(current.id)?.takeIf { walletState.network == BitcoinNetwork.Bitcoin }
    val espressoScope = rememberCoroutineScope()
    // Only for a vault's spend that is in a block and not yet found, and only
    // while its receipt is open: at most once a minute.
    val espressoNeedsLookUp = espressoState is EspressoChecks.State.Looking ||
        espressoState is EspressoChecks.State.NotListed
    LaunchedEffect(current.id, espressoNeedsLookUp) {
        while (espressoNeedsLookUp) {
            espressoChecks?.lookUp()
            delay(EspressoChecks.INTERVAL_MS)
        }
    }

    ActivityDetailSheet(
        title = title,
        fitsContent = true,
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        sheetGesturesEnabled = !dismiss.isDismissing,
        onBackdropVisibilityChanged = onBackdropVisibilityChanged,
        modifier = Modifier.testTag(UiTestTags.TransactionReceiptSheet),
    ) {
        TransactionReceiptContent(
            transaction = current,
            blocks = walletState.recentBlocks,
            expectedWaitMillis = expectedWait,
            amount = transactionReceiptAmountDisplay(
                transaction = current,
                formatter = formatter,
                preferredPrimary = settings.homeBalancePrimary,
                showFiat = settings.showFiatBalance,
                btcPrice = priceState.btcPrice,
                currencyCode = priceState.currencyCode,
                useBitcoinSymbol = settings.useBitcoinSymbol,
            ),
            fields = fields,
            onCopy = { value, label -> copy(value, copyConfirmationMessage(label)) },
            onOpenExplorer = explorerUrl?.let { url -> { context.openInBrowser(url) } },
            espressoCheck = espressoCheck ?: espressoState?.let { state ->
                {
                    EspressoCheckSection(
                        state = state,
                        useBitcoinSymbol = settings.useBitcoinSymbol,
                        isLooking = espresso?.isLooking == true,
                        onLookAgain = { espressoScope.launch { espressoChecks?.lookUp(force = true) } },
                    )
                }
            },
            modifier = Modifier.verticalScroll(rememberScrollState()),
        )
    }
}

/**
 * The receipt's body (iOS `TransactionDetailView`): the amount, then where
 * the payment stands in the block confirmation card, in place of Status and
 * Date rows and the green check that stood above the amount, then the rows.
 *
 * @param espressoCheck what Espresso's own list says about a vault, on a vault payment's receipt.
 * @param nowMillis a fixed clock for the card, for previews and screenshots.
 */
@Composable
internal fun TransactionReceiptContent(
    transaction: WalletTransaction,
    blocks: List<ChainBlock>,
    expectedWaitMillis: Long?,
    amount: AmountDisplayText,
    fields: List<TransactionDetailField>,
    onCopy: (value: String, label: String) -> Unit,
    onOpenExplorer: (() -> Unit)?,
    modifier: Modifier = Modifier,
    espressoCheck: (@Composable () -> Unit)? = null,
    nowMillis: Long? = null,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = CashuTheme.spacing.comfortable)
            .padding(bottom = CashuTheme.spacing.comfortable),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(CashuTheme.spacing.section),
    ) {
        // Nothing sits above the amount, so it takes the room from the title.
        Box(Modifier.padding(top = CashuTheme.spacing.comfortable)) {
            HeroAmount(display = amount)
        }
        // Where the payment stands: waiting beside the newest blocks, landing
        // in place when its block comes, and settled, its green block alone,
        // once its block has left the strip.
        BlockConfirmationCard(
            story = transaction.blockStory(expectedWaitMillis),
            blocks = blocks,
            nowMillis = nowMillis,
        )
        // No inset of its own: the rows' column already lines their labels
        // up with the card's words above.
        Column(modifier = Modifier.fillMaxWidth()) {
            fields.forEach { field ->
                InspectorRow(
                    style = InspectorRowStyle.History,
                    label = field.label,
                    value = field.value,
                    valueMonospaced = field.label in MonospacedLabels,
                    keepsValueWhole = field.label == "Network fee",
                    onClick = field.copyValue?.let { full -> { onCopy(full, field.label) } },
                    trailingIcon = field.copyValue?.let { Icons.Outlined.ContentCopy },
                )
            }
            // The explorer link joins the detail rows: it is reference
            // material, not an action.
            if (onOpenExplorer != null) {
                ExplorerLinkRow(
                    label = "View transaction in block explorer",
                    onClick = onOpenExplorer,
                    style = InspectorRowStyle.History,
                )
            }
        }
        // Espresso's check goes here: on a vault payment's receipt, what
        // Espresso's own list says about the vault (iOS `EspressoCheckSection`).
        espressoCheck?.invoke()
    }
}

/**
 * The payment as the block card tells it. A confirmed row from an older
 * version may carry no block: its own date stands in, so it still reads as
 * settled.
 */
internal fun WalletTransaction.blockStory(expectedWaitMillis: Long?): BlockConfirmation.Story =
    BlockConfirmation.Story.Payment(
        isIncoming = type == TransactionType.Incoming,
        sentAtMillis = dateEpochMillis,
        expectedWaitMillis = if (type == TransactionType.Outgoing) expectedWaitMillis else null,
        confirmedHeight = confirmedHeight,
        confirmedAtMillis = confirmedAtMillis ?: (if (status == TransactionStatus.Completed) dateEpochMillis else null),
        amount = if (type == TransactionType.Incoming) amount else null,
    )


private val MonospacedLabels = setOf("Address", "Transaction ID", "Network fee")

private fun copyConfirmationMessage(label: String): String = when (label) {
    "Address" -> "Copied Bitcoin address"
    "Transaction ID" -> "Copied transaction ID"
    else -> "Copied ${label.lowercase()}"
}

// The receipt's amount pair. Direction already lives in the sheet title, so
// the amount stays quiet and unsigned. Fiat is a subordinate live reference,
// never an interactive display-mode control.
@Composable
private fun HeroAmount(display: AmountDisplayText) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        AmountHero(
            parts = display.primaryParts,
            scale = AmountScale.Confirm,
            accessibilityPrefix = "Amount",
        )
        display.secondary?.let { secondary ->
            AmountText(
                text = secondary,
                style = MaterialTheme.typography.bodyLarge
                    .atSize(18.sp, leading = LeadingLabel)
                    .copy(fontWeight = FontWeight.Medium)
                    .withMonoDigits(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                animated = false,
            )
        }
    }
}

internal fun transactionReceiptAmountDisplay(
    transaction: WalletTransaction,
    formatter: AmountFormatter,
    preferredPrimary: String,
    showFiat: Boolean,
    btcPrice: Double?,
    currencyCode: String,
    useBitcoinSymbol: Boolean,
): AmountDisplayText = formatter.displayTransactionAmount(
    amount = transaction.amount,
    preferredPrimary = preferredPrimary,
    showFiat = showFiat,
    btcPrice = btcPrice,
    currencyCode = currencyCode,
    useBitcoinSymbol = useBitcoinSymbol,
)
