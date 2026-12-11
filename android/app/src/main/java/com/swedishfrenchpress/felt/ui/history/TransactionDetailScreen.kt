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
import com.swedishfrenchpress.felt.Core.Shrincs.BlockstreamEsploraCheck
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsMoveTimeline
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultController
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultSnapshot
import com.swedishfrenchpress.felt.Core.Vault.VaultManager
import com.swedishfrenchpress.felt.Core.Vault.VaultState
import com.swedishfrenchpress.felt.Core.Vault.move
import com.swedishfrenchpress.felt.ui.components.animatedBlur
import com.swedishfrenchpress.felt.ui.theme.CashuMotion
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import com.swedishfrenchpress.felt.ui.vault.ShrincsMoveTimelineCard
import kotlinx.coroutines.CancellationException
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
 *
 * A move to or from the wallet's vault has a receipt of its own: the vault's
 * padlock in place of the block card, the vault named where an address would
 * be, and a row that opens the trip's other half in place (DESIGN.md, Vault
 * moves). A payment into or out of the Liquid vault shows Liquid's blocks,
 * Liquid's explorer and Blockstream's check of the spend.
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
    /** Names a payment into or out of the wallet's vault as a vault move. */
    vaultManager: VaultManager? = null,
    /** The Liquid vault, whose payments have receipts here too. */
    shrincsVault: ShrincsVaultController? = null,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val dismiss = rememberSheetDismissAction(sheetState)
    val walletState by walletManager.state.collectAsState()
    val settings by settingsManager.state.collectAsState()
    val priceState by priceService.state.collectAsState()
    val vaultState = vaultManager?.state?.collectAsState()?.value ?: VaultState()
    val shrincs = shrincsVault?.snapshot?.collectAsState()?.value
    val liquidTransactions = shrincs?.activity?.transactions.orEmpty()
    val context = LocalContext.current
    val copy = rememberCopyAction()
    val haptics = rememberWalletHaptics()
    val reduceMotion = rememberReducedMotion()
    val formatter = remember { AmountFormatter() }

    // The other half of a vault trip, once its row has opened it in place.
    var shownId by remember(transaction.id) { mutableStateOf(transaction.id) }
    // Follow the row while it lives, so an open receipt turns from Pending to
    // Confirmed in place; keep the last copy if the wallet drops it.
    val lastKnown = remember(transaction.id) { mutableMapOf(transaction.id to transaction) }
    fun live(id: String): WalletTransaction? =
        (walletState.transactions.liveDetail(id) ?: liquidTransactions.liveDetail(id))
            ?.also { lastKnown[id] = it }
            ?: lastKnown[id]
    val current = live(shownId) ?: transaction
    val vaultMove = vaultState.move(current)
    val title = TransactionDisplay.title(current, vaultMove)
    // The date follows the phone's clock setting, so a switch between the
    // 12 and 24-hour clock rewrites an open detail.
    val uses24HourClock = DateDisplay.systemUses24HourClock
    // How long a payment this wallet made usually waits for its block.
    var expectedWait by remember(transaction.id) { mutableStateOf<Long?>(null) }
    val isLiquid = shrincs?.isShrincsTransaction(current.id) == true
    LaunchedEffect(current.id) {
        if (!isLiquid && current.isPending && current.type == TransactionType.Outgoing) {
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

    // The Liquid vault's payments: Blockstream's reading of the vault's
    // spend, while the receipt is open (iOS `lookUpBlockstreamCheck`).
    val liquidCheck = rememberLiquidReceiptCheck(current.id, isLiquid, shrincsVault)

    ActivityDetailSheet(
        title = title,
        fitsContent = true,
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        sheetGesturesEnabled = !dismiss.isDismissing,
        onBackdropVisibilityChanged = onBackdropVisibilityChanged,
        modifier = Modifier.testTag(UiTestTags.TransactionReceiptSheet),
    ) {
        // A trip's two halves cross-fade in place, overlapping so the sheet
        // keeps its height through the fade, with a 2 dp blur while they pass
        // so their numbers do not ghost through each other. Reduced motion
        // keeps the plain fade.
        AnimatedContent(
            targetState = shownId,
            transitionSpec = {
                val spec: FiniteAnimationSpec<Float> = if (reduceMotion) CashuMotion.reducedFade() else CashuMotion.crossFade()
                (fadeIn(spec) togetherWith fadeOut(spec)).using(null)
            },
            label = "receipt-half",
            modifier = Modifier.verticalScroll(rememberScrollState()),
        ) { id ->
            val blur = if (reduceMotion) null else transition.animateDp(label = "receipt-half-blur") { state ->
                if (state == EnterExitState.Visible) 0.dp else 2.dp
            }
            val shown = live(id) ?: transaction
            val move = vaultState.move(shown)
            val liquid = shrincs?.isShrincsTransaction(shown.id) == true
            val amount = transactionReceiptAmountDisplay(
                transaction = shown,
                formatter = formatter,
                preferredPrimary = settings.homeBalancePrimary,
                showFiat = settings.showFiatBalance,
                btcPrice = priceState.btcPrice,
                currencyCode = priceState.currencyCode,
                useBitcoinSymbol = settings.useBitcoinSymbol,
            )
            val explorerUrl = if (liquid) {
                shrincs?.state?.network?.explorerTransactionUrl(shown.id)
            } else {
                walletState.network.transactionUrl(shown.id)
            }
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
            } ?: shrincs?.takeIf { liquid }?.let { snapshot -> liquidTimelineSection(snapshot, shown.id, liquidCheck) }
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
                    // A Liquid vault move out: SideSwap's order, kept with the move.
                    val sideSwapOrderId = if (liquid) shrincsVault?.receiptSideSwapOrderId(shown.id) else null
                    val fields = remember(shown, sideSwapOrderId, settings.useBitcoinSymbol, uses24HourClock) {
                        TransactionDisplay.detailFields(shown, sideSwapOrderId) { fee ->
                            formatter.formatWalletSats(fee, settings.useBitcoinSymbol)
                        }
                    }
                    TransactionReceiptContent(
                        transaction = shown,
                        blocks = if (liquid) shrincs?.recentBlocks.orEmpty() else walletState.recentBlocks,
                        expectedWaitMillis = expectedWait.takeIf { shown.id == current.id },
                        amount = amount,
                        holdsSecondaryLine = settings.showFiatBalance,
                        fields = fields,
                        onCopy = onCopy,
                        onOpenExplorer = explorerUrl?.let { url -> { context.openInBrowser(url) } },
                        espressoCheck = checkSection,
                    )
                }
            }
        }
    }
}

/** What Blockstream has said, on a Liquid vault payment's receipt, about the vault's spend. */
internal data class LiquidReceiptCheck(
    /** felt has asked: there is a spend to check. */
    val asked: Boolean = false,
    val check: BlockstreamEsploraCheck? = null,
    val unreachable: Boolean = false,
    /** Asked again, from Look again. */
    val isLooking: Boolean = false,
    val lookAgain: () -> Unit = {},
)

/**
 * Asks Blockstream about the Liquid vault's spend for [txid] once its receipt
 * opens, reading Liquid's newest blocks for the block card first.
 */
@Composable
private fun rememberLiquidReceiptCheck(
    txid: String,
    isLiquid: Boolean,
    shrincsVault: ShrincsVaultController?,
): LiquidReceiptCheck {
    var result by remember(txid) { mutableStateOf(LiquidReceiptCheck()) }
    val scope = rememberCoroutineScope()
    suspend fun ask() {
        val vault = shrincsVault ?: return
        result = try {
            val check = vault.receiptCheck(txid)
            LiquidReceiptCheck(asked = check != null, check = check)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            LiquidReceiptCheck(asked = true, unreachable = true)
        }
    }
    LaunchedEffect(txid, isLiquid) {
        val vault = shrincsVault ?: return@LaunchedEffect
        if (!isLiquid) return@LaunchedEffect
        vault.refreshBlocks()
        if (vault.snapshot.value.blockstreamSpendTxid(txid) == null) return@LaunchedEffect
        result = LiquidReceiptCheck(asked = true)
        ask()
    }
    return result.copy(
        lookAgain = {
            if (!result.isLooking) {
                scope.launch {
                    result = result.copy(isLooking = true)
                    ask()
                }
            }
        },
    )
}

/**
 * Blockstream's check on a Liquid vault payment's receipt (iOS
 * `espressoSection`'s Liquid half): the timeline of the move felt watched,
 * folded, or the same rail built from Blockstream's record, with no times,
 * for a move felt did not watch and for the payment into the vault. Null
 * while there is no spend to check.
 */
private fun liquidTimelineSection(
    snapshot: ShrincsVaultSnapshot,
    txid: String,
    receipt: LiquidReceiptCheck,
): (@Composable () -> Unit)? {
    val watched = snapshot.moveTimeline?.takeIf { it.txid == txid }
    if (watched != null) {
        return {
            ShrincsMoveTimelineCard(
                timeline = watched,
                check = snapshot.blockstreamCheck?.takeIf { it.txid == txid },
                blockstreamUnreachable = snapshot.blockstreamUnreachable,
                lastBlockMillis = snapshot.lastBlockMillis,
                isLive = false,
                network = snapshot.state.network,
            )
        }
    }
    if (!receipt.asked) return null
    val spend = receipt.check?.txid ?: snapshot.blockstreamSpendTxid(txid) ?: txid
    return {
        ShrincsMoveTimelineCard(
            timeline = ShrincsMoveTimeline.record(spend, receipt.check),
            check = receipt.check,
            blockstreamUnreachable = receipt.unreachable,
            lastBlockMillis = snapshot.lastBlockMillis,
            isLive = false,
            network = snapshot.state.network,
            isLooking = receipt.isLooking,
            onLookAgain = receipt.lookAgain,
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
    /** Fiat is on: its line is held before the price arrives, so nothing under it moves when it does. */
    holdsSecondaryLine: Boolean = false,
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


private val MonospacedLabels = setOf("Address", "Transaction ID", "Network fee", TransactionDisplay.SideSwapOrderLabel)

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
