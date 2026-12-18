package com.swedishfrenchpress.felt.ui.history

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.swedishfrenchpress.felt.Core.WalletHaptic
import com.swedishfrenchpress.felt.Core.rememberWalletHaptics
import com.swedishfrenchpress.felt.Core.Vault.VaultManager
import com.swedishfrenchpress.felt.Core.Vault.VaultState
import com.swedishfrenchpress.felt.Core.Vault.move
import com.swedishfrenchpress.felt.ui.components.animatedBlur
import com.swedishfrenchpress.felt.ui.theme.FeltMotion
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swedishfrenchpress.felt.Core.AmountDisplayText
import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.DateDisplay
import com.swedishfrenchpress.felt.Core.PriceService
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.TransactionDetailField
import com.swedishfrenchpress.felt.Core.TransactionDisplay
import com.swedishfrenchpress.felt.Core.Vault.EspressoChecks
import com.swedishfrenchpress.felt.Core.WalletManager
import com.swedishfrenchpress.felt.Core.displayTransactionAmount
import com.swedishfrenchpress.felt.Models.Chain.BlockConfirmation
import com.swedishfrenchpress.felt.Models.Chain.ChainBlock
import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction
import com.swedishfrenchpress.felt.Models.liveDetail
import com.swedishfrenchpress.felt.ui.blocks.BlockConfirmationCard
import com.swedishfrenchpress.felt.ui.components.AmountHero
import com.swedishfrenchpress.felt.ui.components.AmountText
import com.swedishfrenchpress.felt.ui.components.BarBackButton
import com.swedishfrenchpress.felt.ui.components.ExplorerLinkRow
import com.swedishfrenchpress.felt.ui.components.InspectorRow
import com.swedishfrenchpress.felt.ui.components.InspectorRowStyle
import com.swedishfrenchpress.felt.ui.components.TitleWithSignet
import com.swedishfrenchpress.felt.ui.components.compactTopBarHeight
import com.swedishfrenchpress.felt.ui.components.openInBrowser
import com.swedishfrenchpress.felt.ui.components.rememberCopyAction
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import com.swedishfrenchpress.felt.ui.theme.AmountScale
import com.swedishfrenchpress.felt.ui.theme.FeltTheme
import com.swedishfrenchpress.felt.ui.theme.LeadingLabel
import com.swedishfrenchpress.felt.ui.theme.atSize
import com.swedishfrenchpress.felt.ui.theme.withMonoDigits
import com.swedishfrenchpress.felt.ui.vault.EspressoCheckSection
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Full-screen pushed receipt for a transaction (iOS `TransactionDetailView`
 * parity): the amount, the block confirmation card saying where the payment
 * stands, and the detail rows on the app canvas.
 *
 * A move to or from the wallet's vault has a receipt of its own: the vault's
 * padlock in place of the block card, the vault named where an address would
 * be, and a row that opens the trip's other half in place (DESIGN.md, Vault
 * moves).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionDetailScreen(
    txId: String,
    walletManager: WalletManager,
    settingsManager: SettingsManager,
    priceService: PriceService,
    onClose: () -> Unit,
    contentPadding: PaddingValues = PaddingValues(),
    /** Espresso's list of vault spends, for the receipts of a vault's two payments. */
    espressoChecks: EspressoChecks? = null,
    // Espresso's check goes here: what Espresso's own list says about a
    // vault, on a vault payment's receipt. Built by its own slice.
    espressoCheck: (@Composable () -> Unit)? = null,
    /** Names a payment into or out of the wallet's vault as a vault move. */
    vaultManager: VaultManager? = null,
) {
    val walletState by walletManager.state.collectAsState()
    val settings by settingsManager.state.collectAsState()
    val priceState by priceService.state.collectAsState()
    val vaultState = vaultManager?.state?.collectAsState()?.value ?: VaultState()
    val context = LocalContext.current
    val copy = rememberCopyAction()
    val haptics = rememberWalletHaptics()
    val reduceMotion = rememberReducedMotion()
    val formatter = remember { AmountFormatter() }

    // The other half of a vault trip, once its row has opened it in place.
    var shownId by remember(txId) { mutableStateOf(txId) }
    // Follow the row while it lives, so an open receipt turns from Pending to
    // Confirmed in place; keep the last copy if the wallet drops it.
    val lastKnown = remember(txId) { mutableMapOf<String, WalletTransaction>() }
    fun live(id: String): WalletTransaction? =
        walletState.transactions.liveDetail(id)
            ?.also { lastKnown[id] = it }
            ?: lastKnown[id]
    val current = live(shownId) ?: live(txId)
    val vaultMove = current?.let { vaultState.move(it) }
    val title = current?.let { TransactionDisplay.title(it, vaultMove) } ?: ""
    // The date follows the phone's clock setting, so a switch between the
    // 12 and 24-hour clock rewrites an open detail.
    val uses24HourClock = DateDisplay.systemUses24HourClock
    // How long a payment this wallet made usually waits for its block.
    var expectedWait by remember(txId) { mutableStateOf<Long?>(null) }
    LaunchedEffect(current?.id) {
        val tx = current ?: return@LaunchedEffect
        if (tx.isPending && tx.type == TransactionType.Outgoing) {
            expectedWait = walletManager.usualWaitMillis(tx.id, tx.fee, tx.dateEpochMillis)
        }
    }

    // A vault's payments: what Espresso's own list says about the vault,
    // once its bitcoin is moving back out. Bitcoin's main network only.
    val espresso = espressoChecks?.snapshot?.collectAsState()?.value
    val espressoState = current?.let { tx ->
        espresso?.state(tx.id)?.takeIf { walletState.network == BitcoinNetwork.Bitcoin }
    }
    val espressoScope = rememberCoroutineScope()
    // Only for a vault's spend that is in a block and not yet found, and only
    // while its receipt is open: at most once a minute.
    val espressoNeedsLookUp = espressoState is EspressoChecks.State.Looking ||
        espressoState is EspressoChecks.State.NotListed
    LaunchedEffect(current?.id, espressoNeedsLookUp) {
        while (espressoNeedsLookUp) {
            espressoChecks?.lookUp()
            delay(EspressoChecks.INTERVAL_MS)
        }
    }

    Scaffold(
        modifier = Modifier
            .testTag(UiTestTags.TransactionReceiptSheet)
            .padding(contentPadding)
            .consumeWindowInsets(contentPadding),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            CenterAlignedTopAppBar(
                expandedHeight = compactTopBarHeight(),
                title = {
                    TitleWithSignet {
                        AnimatedContent(
                            targetState = title,
                            transitionSpec = {
                                val spec: FiniteAnimationSpec<Float> =
                                    if (reduceMotion) FeltMotion.reducedFade() else FeltMotion.crossFade()
                                fadeIn(spec) togetherWith fadeOut(spec)
                            },
                            label = "receipt-title",
                        ) { shownTitle ->
                            Text(shownTitle, style = FeltTheme.type.sheetTitle)
                        }
                    }
                },
                navigationIcon = {
                    BarBackButton(onClick = onClose)
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { innerPadding ->
        if (current != null) {
            // A trip's two halves cross-fade in place, overlapping with a 2 dp
            // blur while they pass so their numbers do not ghost through each
            // other. Reduced motion keeps the plain fade.
            AnimatedContent(
                targetState = shownId,
                transitionSpec = {
                    val spec: FiniteAnimationSpec<Float> = if (reduceMotion) FeltMotion.reducedFade() else FeltMotion.crossFade()
                    (fadeIn(spec) togetherWith fadeOut(spec)).using(null)
                },
                label = "receipt-half",
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState()),
            ) { id ->
                val blur = if (reduceMotion) null else transition.animateDp(label = "receipt-half-blur") { state ->
                    if (state == EnterExitState.Visible) 0.dp else 2.dp
                }
                val shown = live(id) ?: current
                val move = vaultState.move(shown)
                val amount = transactionReceiptAmountDisplay(
                    transaction = shown,
                    formatter = formatter,
                    preferredPrimary = settings.homeBalancePrimary,
                    showFiat = settings.showFiatBalance,
                    btcPrice = priceState.btcPrice,
                    currencyCode = priceState.currencyCode,
                    useBitcoinSymbol = settings.useBitcoinSymbol,
                )
                val explorerUrl = walletState.network.transactionUrl(shown.id)
                val onCopy: (String, String) -> Unit = { value, label -> copy(value, TransactionDisplay.copyConfirmation(label)) }
                val shownEspresso = espresso?.state(shown.id)?.takeIf { walletState.network == BitcoinNetwork.Bitcoin }
                val checkSection: (@Composable () -> Unit)? = espressoCheck ?: shownEspresso?.let { state ->
                    {
                        EspressoCheckSection(
                            state = state,
                            useBitcoinSymbol = settings.useBitcoinSymbol,
                            isLooking = espresso?.isLooking == true,
                            onLookAgain = { espressoScope.launch { espressoChecks?.lookUp(force = true) } },
                        )
                    }
                }
                Box(if (blur != null) Modifier.animatedBlur(blur) else Modifier) {
                    if (move != null) {
                        val other = move.otherId?.let { other -> walletState.transactions.firstOrNull { it.id == other } }
                        VaultMoveReceiptContent(
                            transaction = shown,
                            move = move,
                            other = other,
                            amount = amount,
                            holdsSecondaryLine = settings.showFiatBalance,
                            formatSats = { formatter.formatWalletSats(it, settings.useBitcoinSymbol) },
                            onCopy = onCopy,
                            onOpenOther = {
                                if (other != null) {
                                    haptics.perform(WalletHaptic.Selection)
                                    shownId = other.id
                                }
                            },
                            onOpenExplorer = explorerUrl?.let { url -> { context.openInBrowser(url) } },
                            espressoCheck = checkSection,
                        )
                    } else {
                        val fields = remember(shown, settings.useBitcoinSymbol, uses24HourClock) {
                            TransactionDisplay.detailFields(shown) { fee ->
                                formatter.formatWalletSats(fee, settings.useBitcoinSymbol)
                            }
                        }
                        // What SHRINCS put into this payment, on SHRINCSnet.
                        val shrincsDetails = walletState.shrincs?.transactions?.get(shown.id)
                        val shrincsCheck: (@Composable () -> Unit)? = shrincsDetails
                            ?.takeIf {
                                walletState.network == BitcoinNetwork.Shrincsnet &&
                                    (it.spends.isNotEmpty() || it.paysShrincsAddress)
                            }
                            ?.let { details ->
                                {
                                    ShrincsnetCheckSection(
                                        transaction = shown,
                                        details = details,
                                        wallet = walletState.shrincs,
                                        readings = walletManager.shrincsnetReadings,
                                        useBitcoinSymbol = settings.useBitcoinSymbol,
                                    )
                                }
                            }
                        TransactionReceiptContent(
                            transaction = shown,
                            blocks = walletState.recentBlocks,
                            expectedWaitMillis = expectedWait.takeIf { shown.id == current.id },
                            amount = amount,
                            holdsSecondaryLine = settings.showFiatBalance,
                            fields = fields,
                            onCopy = onCopy,
                            onOpenExplorer = explorerUrl?.let { url -> { context.openInBrowser(url) } },
                            espressoCheck = checkSection,
                            shrincsRow = ShrincsReceipt.row(shown, shrincsDetails),
                            shrincsCheck = shrincsCheck,
                        )
                    }
                }
            }
        }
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
    /** Fiat is on: its line is held before the price arrives, so nothing under it moves when it does. */
    holdsSecondaryLine: Boolean = false,
    /** On SHRINCSnet, the one thing that sets a payment apart, as label and value ([ShrincsReceipt.row]). */
    shrincsRow: Pair<String, String>? = null,
    /** On SHRINCSnet, SHRINCSnet's own second opinion ([ShrincsnetCheckSection]), with its statistics inside. */
    shrincsCheck: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = FeltTheme.spacing.loose)
            .padding(bottom = FeltTheme.spacing.section),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(FeltTheme.spacing.section),
    ) {
        // Nothing sits above the amount, so it takes the room from the title.
        Box(Modifier.padding(top = FeltTheme.spacing.comfortable)) {
            ReceiptHeroAmount(display = amount, holdsSecondaryLine = holdsSecondaryLine)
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
            // On SHRINCSnet, the one thing that sets a payment apart.
            if (shrincsRow != null) {
                InspectorRow(
                    style = InspectorRowStyle.History,
                    label = shrincsRow.first,
                    value = shrincsRow.second,
                    modifier = Modifier.testTag(ShrincsnetTags.ReceiptRow),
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
        // SHRINCSnet's own second opinion, as Espresso's check is on a
        // vault's receipts, with its Statistics for nerds inside.
        shrincsCheck?.invoke()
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

// The receipt's amount pair. Direction already lives in the sheet title, so
// the amount stays quiet and unsigned. Fiat is a subordinate live reference,
// never an interactive display-mode control. With fiat on, its line is held
// before the price arrives, so the block card and the rows under it stay put
// when it does.
@Composable
internal fun ReceiptHeroAmount(display: AmountDisplayText, holdsSecondaryLine: Boolean = false) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        AmountHero(
            parts = display.primaryParts,
            scale = AmountScale.Confirm,
            accessibilityPrefix = "Amount",
        )
        val secondary = display.secondary
        if (secondary != null || holdsSecondaryLine) {
            AmountText(
                // A no-break space keeps the line's height while the price is on its way.
                text = secondary ?: "\u00A0",
                style = MaterialTheme.typography.bodyLarge
                    .atSize(18.sp, leading = LeadingLabel)
                    .copy(fontWeight = FontWeight.Medium)
                    .withMonoDigits(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                animated = false,
                modifier = if (secondary == null) Modifier.clearAndSetSemantics {} else Modifier,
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
