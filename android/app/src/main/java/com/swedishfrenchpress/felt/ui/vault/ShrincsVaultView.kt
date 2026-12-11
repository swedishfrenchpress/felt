package com.swedishfrenchpress.felt.ui.vault

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.swedishfrenchpress.felt.ui.theme.quietSpec
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsMoveTimeline
import com.swedishfrenchpress.felt.Core.WalletHaptic
import com.swedishfrenchpress.felt.Core.rememberWalletHaptics
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsPath
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsSigningStep
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultSnapshot
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultState
import com.swedishfrenchpress.felt.Core.Vault.VaultWay
import com.swedishfrenchpress.felt.Core.TransactionDisplay
import com.swedishfrenchpress.felt.ui.components.AmountHero
import com.swedishfrenchpress.felt.ui.components.ExplorerLinkRow
import com.swedishfrenchpress.felt.ui.components.GhostButton
import com.swedishfrenchpress.felt.ui.components.TextButtonContext
import com.swedishfrenchpress.felt.ui.components.rememberCopyAction
import com.swedishfrenchpress.felt.ui.components.HeroAmountMetrics
import com.swedishfrenchpress.felt.ui.components.InlineNotice
import com.swedishfrenchpress.felt.ui.components.InspectorRow
import com.swedishfrenchpress.felt.ui.components.InspectorRowStyle
import com.swedishfrenchpress.felt.ui.components.NoticeSeverity
import com.swedishfrenchpress.felt.ui.components.PrimaryButton
import com.swedishfrenchpress.felt.ui.components.SectionHeader
import com.swedishfrenchpress.felt.ui.theme.AmountScale
import com.swedishfrenchpress.felt.ui.theme.CashuMotion
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.quietFade
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import com.swedishfrenchpress.felt.ui.theme.withMonoDigits

/** Test tags of the Liquid vault's screen, the same ids as the iPhone's accessibility identifiers. */
object ShrincsTags {
    const val SCREEN = "shrincs-vault-screen"
    const val MOVE_IN = "shrincs-move-in"
    const val RECEIVE = "shrincs-receive"
    const val SIDESWAP_ORDER = "shrincs-sideswap-order"
    const val SIGN = "shrincs-sign"
    const val CANCEL = "shrincs-cancel"
    const val DONE = "shrincs-next"
    const val NOTICE = "shrincs-notice"
    const val LINE = "shrincs-line"
    const val TRANSACTION_ID = "shrincs-transaction-id"
}

/**
 * The Liquid SHRINCS vault's screen (iOS `ShrincsVaultView`): the tree and
 * what to know while it is empty; the amount, the picture and its words, and
 * one button while it is in use. A spend is signed in the picture; no screen
 * is pushed, and the title and the line under the amount hold still while it
 * plays.
 */
@Composable
fun ShrincsVaultView(
    vault: ShrincsVaultSnapshot,
    useBitcoinSymbol: Boolean,
    onClose: () -> Unit,
    onMoveIn: () -> Unit,
    /**
     * What the wallet can do about the empty vault: move in, or on mainnet
     * receive bitcoin first or wait for it (iOS `shrincsWay`).
     */
    way: VaultWay = VaultWay.MoveIn,
    onReceive: () -> Unit = {},
    onSign: (reduceMotion: Boolean) -> Unit,
    onCancel: () -> Unit,
    /**
     * Finishes a confirmed move: the vault goes back to empty. Called when the
     * screen is left on a confirmed move (there is no Done to tap), and by
     * Back to Home where there is nowhere to go back to.
     */
    onDone: () -> Unit,
    onCopyTransactionId: (String) -> Unit,
    onOpenLink: (String) -> Unit,
    /** Copies a value of the move's (SideSwap's order, the Bitcoin payout), with the toast's words. */
    onCopy: (text: String, confirmation: String) -> Unit = { _, _ -> },
    /** Blockstream could not be reached: ask it again now. */
    onLookAgain: () -> Unit = {},
    /** The finish's Back to Home: leaves the screen. Null where there is nowhere to go (the catalogue): the finish ends in place. */
    onBackToHome: (() -> Unit)? = null,
    /** The finish appeared with something still on its way: ask to be allowed to say when it lands. */
    onAskToNotify: () -> Unit = {},
    /** Looks at the vault's address again: while the direct deposit sheet is up, every 8 seconds. */
    onRefresh: suspend () -> Unit = {},
    /**
     * A pull on the screen: the vault and Blockstream's check, asked again
     * (iOS `.refreshable`). Null where there is nothing to ask (the catalogue).
     */
    onPull: (suspend () -> Unit)? = null,
    /** Above the content, under the bar: the choice between the two vaults. */
    topAccessory: (@Composable () -> Unit)? = null,
    contentPadding: androidx.compose.foundation.layout.PaddingValues = androidx.compose.foundation.layout.PaddingValues(),
) {
    val state = vault.state
    val stage = state.stage
    val reduceMotion = rememberReducedMotion()
    val formatter = remember { AmountFormatter() }
    val sats: (Long) -> String = { formatter.formatWalletSats(it, useBitcoinSymbol) }
    val isEmpty = stage == ShrincsVaultState.Stage.Loading || stage == ShrincsVaultState.Stage.Empty
    val isSigning = stage is ShrincsVaultState.Stage.Signing
    val found = vault.signingStep.isFound
    // The picture's words have said Liquid confirmed: the line under the amount and the finish follow them.
    var answered by remember { mutableStateOf(true) }

    // The move's finish (VaultMoveFinish). Bitcoin seen moving in while this
    // screen is open keeps its finish once it locks, until the screen is left.
    var heldMoveIn by remember { mutableStateOf(stage == ShrincsVaultState.Stage.Funding) }
    LaunchedEffect(stage) { if (stage == ShrincsVaultState.Stage.Funding) heldMoveIn = true }
    val finishReached = ShrincsFinish.reached(
        stage,
        answered,
        heldMoveIn,
        inLiquidBlockOnMainnet = state.isMainnet && state.confirmedHeight != null,
    )
    val appearedAt = remember { System.currentTimeMillis() }
    // Opened on a finished move, the finish shows at once.
    var finishShown by remember { mutableStateOf(finishReached) }
    var askedToNotify by remember { mutableStateOf(false) }
    val latestStage by rememberUpdatedState(stage)
    LaunchedEffect(finishReached) {
        if (!finishReached) {
            finishShown = false
            return@LaunchedEffect
        }
        // Reached while watching: a moment later, once the picture has played the moment.
        if (!finishShown && System.currentTimeMillis() - appearedAt > VaultFinishTiming.OPENED_ON_IT_MS) {
            delay(VaultFinishTiming.AFTER_THE_MOMENT_MS)
        }
        finishShown = true
        if (!askedToNotify && ShrincsFinish.stillOnItsWay(latestStage)) {
            askedToNotify = true
            onAskToNotify()
        }
    }
    // A finished move resets once its screen is left: there is no Done to
    // tap, and the vault never sits on an old move.
    val latestOnDone by rememberUpdatedState(onDone)
    DisposableEffect(Unit) {
        onDispose { if (latestStage is ShrincsVaultState.Stage.Confirmed) latestOnDone() }
    }
    val haptics = rememberWalletHaptics()
    val density = LocalDensity.current
    val copy = rememberCopyAction()

    // Deposit L-BTC directly: the vault's staging address, swept into the
    // vault once something lands there; opened only from its button.
    var showsDirectDeposit by remember { mutableStateOf(false) }
    // The bitcoin is in: the sheet has nothing left to say.
    LaunchedEffect(stage) { if (stage == ShrincsVaultState.Stage.Protected) showsDirectDeposit = false }
    val depositAddress = state.stagingAddress.ifEmpty { state.address }
    if (showsDirectDeposit && depositAddress.isNotEmpty()) {
        ShrincsDirectDepositSheet(
            address = depositAddress,
            isMainnet = state.isMainnet,
            onCopy = { copy(depositAddress, "Copied Liquid address") },
            onLook = onRefresh,
            onDismiss = { showsDirectDeposit = false },
        )
    }

    // One button at most, or a word while there is nothing to tap.
    val actionKey = if (finishShown) {
        "back"
    } else {
        when (stage) {
            ShrincsVaultState.Stage.Loading -> "loading"
            ShrincsVaultState.Stage.Empty -> when {
                vault.isPreparingMoveIn -> "preparing"
                way == VaultWay.MoveIn -> "move-in"
                way == VaultWay.Receive -> "receive"
                way is VaultWay.Waiting -> "waiting"
                else -> "none"
            }
            ShrincsVaultState.Stage.Funding, is ShrincsVaultState.Stage.Confirming -> "none"
            ShrincsVaultState.Stage.Protected -> "sign"
            is ShrincsVaultState.Stage.Signing -> if (found) "none" else "cancel"
            // The finish brings Back to Home a moment after the picture has said Liquid confirmed.
            is ShrincsVaultState.Stage.Confirmed -> "none"
        }
    }
    val notice = vault.errorMessage

    VaultScaffold(
        title = VAULT_TITLE,
        testTag = ShrincsTags.SCREEN,
        onClose = onClose,
        contentPadding = contentPadding,
        topAccessory = topAccessory,
        onRefresh = onPull,
        // Kept through a spend, empty while there is nothing to tap, so Back
        // to Home fades in after the words rather than the bar arriving with it.
        bottomBar = if (actionKey == "none" && notice == null &&
            stage !is ShrincsVaultState.Stage.Signing && stage !is ShrincsVaultState.Stage.Confirming && stage !is ShrincsVaultState.Stage.Confirmed
        ) {
            null
        } else {
            {
                if (notice != null) {
                    InlineNotice(text = notice, severity = NoticeSeverity.Error, modifier = Modifier.testTag(ShrincsTags.NOTICE))
                }
                AnimatedContent(
                    targetState = actionKey,
                    // Back to Home comes last, just after the finish.
                    transitionSpec = {
                        if (targetState == "back" && !reduceMotion) {
                            fadeIn(tween(200, delayMillis = 120, easing = CubicBezierEasing(0.23f, 1f, 0.32f, 1f))) togetherWith fadeOut(quietSpec())
                        } else {
                            quietFade()
                        }
                    },
                    label = "shrincs-action",
                ) { key ->
                    when (key) {
                        "loading" -> Text(
                            "Preparing vault",
                            style = CashuTheme.type.metadata,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(vertical = 18.dp),
                        )
                        // Mainnet: SideSwap is asked for a peg-in order before Send opens on its address.
                        "preparing" -> Text(
                            "Preparing swap",
                            style = CashuTheme.type.metadata,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(vertical = 18.dp),
                        )
                        "move-in" -> PrimaryButton("Move bitcoin in", onMoveIn, Modifier.testTag(ShrincsTags.MOVE_IN))
                        "receive" -> PrimaryButton("Receive bitcoin", onReceive, Modifier.testTag(ShrincsTags.RECEIVE))
                        "waiting" -> Text(
                            (way as? VaultWay.Waiting)?.note.orEmpty(),
                            style = CashuTheme.type.metadata,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(vertical = 18.dp),
                        )
                        "sign" -> PrimaryButton("Move back to wallet", { onSign(reduceMotion) }, Modifier.testTag(ShrincsTags.SIGN))
                        "cancel" -> PrimaryButton("Cancel", onCancel, Modifier.testTag(ShrincsTags.CANCEL))
                        "back" -> PrimaryButton(
                            "Back to Home",
                            {
                                haptics.perform(WalletHaptic.Selection)
                                val leave = onBackToHome
                                if (leave != null) {
                                    leave()
                                } else {
                                    // Nowhere to go back to (the catalogue): finish here.
                                    if (stage is ShrincsVaultState.Stage.Confirmed) onDone()
                                    heldMoveIn = false
                                    finishShown = false
                                }
                            },
                            Modifier.testTag(ShrincsTags.DONE),
                        )
                        else -> Spacer(Modifier.fillMaxWidth())
                    }
                }
                // Deposit L-BTC directly, under whatever the empty vault offers
                // (iOS keeps the row there whenever the address is ready, so
                // "Preparing swap" never shortens the bar). While a swap is being
                // prepared it is there but off.
                val offersDeposit = actionKey in setOf("preparing", "move-in", "receive", "waiting") &&
                    depositAddress.isNotEmpty()
                if (offersDeposit) {
                    val preparing = actionKey == "preparing"
                    GhostButton(
                        text = "Deposit L-BTC directly",
                        onClick = {
                            haptics.perform(WalletHaptic.Selection)
                            showsDirectDeposit = true
                        },
                        context = TextButtonContext.Screen,
                        enabled = !preparing,
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .graphicsLayer { alpha = if (preparing) 0.45f else 1f }
                            .testTag(ShrincsDepositTags.OPEN),
                    )
                }
            }
        },
    ) {
        AnimatedContent(
            targetState = finishShown,
            // The finish fades up 6 dp on the timeline's arrival; leaving it, a plain fade.
            transitionSpec = {
                val arrival = tween<Float>(CashuMotion.TimelineArrivalMs, easing = CashuMotion.StrongEaseOut)
                if (targetState && !reduceMotion) {
                    (fadeIn(arrival) + slideInVertically(tween(CashuMotion.TimelineArrivalMs, easing = CashuMotion.StrongEaseOut)) { with(density) { 6.dp.roundToPx() } }) togetherWith
                        fadeOut(arrival)
                } else {
                    fadeIn(CashuMotion.reducedFade()) togetherWith fadeOut(CashuMotion.reducedFade())
                }
            },
            label = "shrincs-finish",
        ) { shown ->
            Column(Modifier.fillMaxWidth()) {
                if (shown) {
                    FinishBody(vault = vault, sats = sats, useBitcoinSymbol = useBitcoinSymbol)
                } else if (isEmpty) {
                    EmptyBody(state)
                } else {
                    ActiveBody(
                vault = vault,
                sats = sats,
                formatter = formatter,
                useBitcoinSymbol = useBitcoinSymbol,
                isSigning = isSigning,
                answered = answered,
                onAnswered = { answered = it },
                onCopyTransactionId = onCopyTransactionId,
                        onOpenLink = onOpenLink,
                        onCopy = onCopy,
                        onLookAgain = onLookAgain,
                    )
                }
            }
        }
    }
}

/** The move's finish: the padlock, Move complete, the amount and one line, and for a move out Blockstream's card. */
@Composable
private fun FinishBody(vault: ShrincsVaultSnapshot, sats: (Long) -> String, useBitcoinSymbol: Boolean) {
    val state = vault.state
    val stage = state.stage
    val timeline = shownTimeline(vault).takeIf { ShrincsFinish.movingOut(stage) }
    VaultMoveFinish(
        movingOut = ShrincsFinish.movingOut(stage),
        landed = ShrincsFinish.landed(stage),
        words = ShrincsFinish.words(vault, sats),
        below = timeline?.let { shown ->
            {
                ShrincsMoveTimelineCard(
                    timeline = shown,
                    check = vault.blockstreamCheck?.takeIf { it.txid == shown.txid },
                    blockstreamUnreachable = vault.blockstreamUnreachable,
                    lastBlockMillis = vault.lastBlockMillis,
                    network = state.network,
                    isLooking = vault.isLookingUpBlockstream,
                    useBitcoinSymbol = useBitcoinSymbol,
                    costMwu = state.lastCostMwu,
                    signingMs = state.lastSigningMs,
                    leafIndex = spentLeaf(state),
                )
            }
        },
    )
}

/** The stateful leaf that signed the spend on show, for Statistics for nerds. */
private fun spentLeaf(state: ShrincsVaultState): Int? {
    val path = when (val stage = state.stage) {
        is ShrincsVaultState.Stage.Confirming -> stage.path
        is ShrincsVaultState.Stage.Confirmed -> stage.path
        else -> null
    }
    return (path as? ShrincsPath.Stateful)?.leaf
}

/** The move's timeline, once the spend is sent and felt has asked Blockstream about it, until the move is finished with. */
private fun shownTimeline(vault: ShrincsVaultSnapshot): ShrincsMoveTimeline? {
    val state = vault.state
    val sent = state.stage is ShrincsVaultState.Stage.Confirming || state.stage is ShrincsVaultState.Stage.Confirmed
    return vault.moveTimeline?.takeIf { sent && it.txid == state.spendTxid && it.lookupStartedAt != null }
}

@Composable
private fun EmptyBody(state: ShrincsVaultState) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = CashuTheme.spacing.page)
            .padding(top = CashuTheme.spacing.default),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ShrincsVaultPicture(leaf = maxOf(state.nextLeaf, 1), stateless = state.activePath.isStateless)
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(CashuTheme.spacing.micro),
        ) {
            Text(
                text = "Nothing in the Vault",
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = "Bitcoin here is locked by SHRINCS hash chains and verified by Simplicity on ${state.networkLabel}.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
    Spacer(Modifier.height(32.dp))
    NerdDetails {
        Spacer(Modifier.height(32.dp))
        SectionHeader(text = "What to know", contentPadding = VaultSectionHeaderPadding(top = 0.dp))
        VaultFactList(facts = shrincsFacts(state), modifier = Modifier.padding(horizontal = CashuTheme.spacing.section))
    }
}

@Composable
private fun ActiveBody(
    vault: ShrincsVaultSnapshot,
    sats: (Long) -> String,
    formatter: AmountFormatter,
    useBitcoinSymbol: Boolean,
    isSigning: Boolean,
    answered: Boolean,
    onAnswered: (Boolean) -> Unit,
    onCopyTransactionId: (String) -> Unit,
    onOpenLink: (String) -> Unit,
    onCopy: (String, String) -> Unit,
    onLookAgain: () -> Unit,
) {
    val state = vault.state
    val stage = state.stage
    val displayedPath = when (stage) {
        is ShrincsVaultState.Stage.Signing -> stage.path
        is ShrincsVaultState.Stage.Confirming -> stage.path
        is ShrincsVaultState.Stage.Confirmed -> stage.path
        else -> state.activePath
    }
    val isConfirmed = stage is ShrincsVaultState.Stage.Confirmed
    val isBroadcastOrConfirmed = stage is ShrincsVaultState.Stage.Confirming || isConfirmed

    if (state.amountSats > 0 || stage != ShrincsVaultState.Stage.Funding) {
        // While bitcoin moves back out, what is moving, not the empty vault it left.
        AmountHero(
            parts = formatter.satsParts(vault.shownSats, useBitcoinSymbol),
            scale = AmountScale.Hero,
            animated = false,
            modifier = Modifier
                .padding(top = HeroAmountMetrics.TopInset)
                .padding(horizontal = HeroAmountMetrics.SideInset),
        )
    } else {
        Text(
            "Moving bitcoin in",
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = HeroAmountMetrics.TopInset).padding(horizontal = HeroAmountMetrics.SideInset),
        )
    }

    val line = when (stage) {
        ShrincsVaultState.Stage.Loading, ShrincsVaultState.Stage.Empty -> state.networkLabel
        ShrincsVaultState.Stage.Funding -> vault.fundingStatusText
        // Said once, and the same while it signs: the picture and its words say the rest.
        ShrincsVaultState.Stage.Protected, is ShrincsVaultState.Stage.Signing -> "${sats(state.feeSats)} to move back"
        // Where the amount above is: on its way. The timeline under the
        // picture says which step it is at.
        is ShrincsVaultState.Stage.Confirming -> if (state.isMainnet) "On its way to your Bitcoin wallet" else "On its way out of the vault"
        // Said with the picture's words, once its ring has answered the key.
        is ShrincsVaultState.Stage.Confirmed -> when {
            !answered -> HELD_LINE
            !state.isMainnet -> "${sats(state.receivedSats)} back on ${state.networkLabel}"
            (state.btcPayoutSats ?: 0) > 0 -> "${sats(state.btcPayoutSats ?: 0)} back in your Bitcoin wallet"
            else -> "${sats(state.receivedSats)} sent from Liquid vault"
        }
    }
    val reduceMotion = rememberReducedMotion()
    val density = LocalDensity.current
    AnimatedContent(
        targetState = line,
        // Just after the picture's words, when they change together.
        transitionSpec = {
            if (reduceMotion) quietFade()
            else fadeIn(tween(200, delayMillis = 60, easing = CubicBezierEasing(0.23f, 1f, 0.32f, 1f))) togetherWith fadeOut(quietSpec())
        },
        label = "shrincs-line",
        modifier = Modifier.fillMaxWidth(),
    ) { shown ->
        Text(
            text = shown,
            style = MaterialTheme.typography.bodyLarge.withMonoDigits(),
            color = if (isConfirmed) CashuTheme.colors.received else MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp)
                .padding(horizontal = CashuTheme.spacing.section)
                .testTag(ShrincsTags.LINE)
                .then(if (shown == HELD_LINE) Modifier.clearAndSetSemantics { } else Modifier),
        )
    }

    // The picture says each stage itself, and a spend is signed in it.
    val leaf = (displayedPath as? ShrincsPath.Stateful)?.leaf ?: maxOf(state.nextLeaf, 1)
    val phase = when (stage) {
        is ShrincsVaultState.Stage.Signing -> ShrincsPicturePhase.Signing(vault.signingStep)
        // On mainnet a spend in a Liquid block is confirmed there, while
        // SideSwap still sends the bitcoin back: the picture lights then.
        is ShrincsVaultState.Stage.Confirming ->
            if (state.isMainnet && state.confirmedHeight != null) ShrincsPicturePhase.Confirming else ShrincsPicturePhase.Sending
        is ShrincsVaultState.Stage.Confirmed -> ShrincsPicturePhase.Confirmed
        else -> ShrincsPicturePhase.Resting
    }
    // The move's timeline, once the spend is sent and felt has asked
    // Blockstream about it, until Done.
    val timeline = vault.moveTimeline?.takeIf {
        isBroadcastOrConfirmed && it.txid == state.spendTxid && it.lookupStartedAt != null
    }
    ShrincsVaultPicture(
        leaf = leaf,
        stateless = displayedPath.isStateless,
        phase = phase,
        caption = ShrincsCaption(
            network = state.networkLabel,
            movingIn = stage == ShrincsVaultState.Stage.Funding,
            signingMs = state.lastSigningMs,
            usualWait = vault.sendWait,
            progress = vault.sendProgress,
            swapsBack = state.isMainnet,
            timelineBelow = timeline != null,
        ),
        onAnswered = onAnswered,
        modifier = Modifier.padding(top = 40.dp).padding(horizontal = CashuTheme.spacing.section),
    )

    // The move, step by step, right under the picture's heading: it arrives
    // open as felt first asks Blockstream about the spend, its room opening as
    // it fades up, and folds to one line once the move is done.
    var shownTimeline by remember { mutableStateOf(timeline) }
    if (timeline != null) shownTimeline = timeline
    val arrival = tween<Float>(CashuMotion.TimelineArrivalMs, easing = CashuMotion.StrongEaseOut)
    AnimatedVisibility(
        visible = timeline != null,
        enter = if (reduceMotion) {
            fadeIn(CashuMotion.reducedFade())
        } else {
            fadeIn(arrival) +
                expandVertically(tween(CashuMotion.TimelineArrivalMs, easing = CashuMotion.StrongEaseOut), expandFrom = Alignment.Top) +
                slideInVertically(tween(CashuMotion.TimelineArrivalMs, easing = CashuMotion.StrongEaseOut)) { with(density) { 8.dp.roundToPx() } }
        },
        exit = fadeOut(if (reduceMotion) CashuMotion.reducedFade() else CashuMotion.crossFade()) +
            shrinkVertically(tween(CashuMotion.TimelineArrivalMs, easing = CashuMotion.StrongEaseOut), shrinkTowards = Alignment.Top),
    ) {
        shownTimeline?.let { shown ->
            ShrincsMoveTimelineCard(
                timeline = shown,
                check = vault.blockstreamCheck?.takeIf { it.txid == shown.txid },
                blockstreamUnreachable = vault.blockstreamUnreachable,
                lastBlockMillis = vault.lastBlockMillis,
                network = state.network,
                isLooking = vault.isLookingUpBlockstream,
                onLookAgain = onLookAgain,
                useBitcoinSymbol = useBitcoinSymbol,
                costMwu = state.lastCostMwu,
                signingMs = state.lastSigningMs,
                leafIndex = spentLeaf(state),
                modifier = Modifier.padding(top = 20.dp).padding(horizontal = 20.dp),
            )
        }
    }

    val txid = state.spendTxid
    if (txid != null && isBroadcastOrConfirmed) {
        Column(Modifier.padding(top = 20.dp).fillMaxWidth()) {
            InspectorRow(style = InspectorRowStyle.History, label = "Path", value = displayedPath.shortLabel)
            InspectorRow(
                style = InspectorRowStyle.History,
                label = "${state.networkLabel} block",
                value = state.confirmedHeight?.let { "%,d".format(it) } ?: "Pending",
                valueMonospaced = true,
            )
            InspectorRow(style = InspectorRowStyle.History, label = "Network fee", value = sats(state.feeSats), valueMonospaced = true)
            InspectorRow(
                style = InspectorRowStyle.History,
                label = "Transaction ID",
                value = TransactionDisplay.middleTruncated(txid),
                valueMonospaced = true,
                onClick = { onCopyTransactionId(txid) },
                trailingIcon = Icons.Outlined.ContentCopy,
                modifier = Modifier.testTag(ShrincsTags.TRANSACTION_ID),
            )
            // SideSwap's order, kept with the move: its support asks for it.
            vault.sideSwapOrderId(txid)?.let { orderId ->
                InspectorRow(
                    style = InspectorRowStyle.History,
                    label = "SideSwap order",
                    value = TransactionDisplay.middleTruncated(orderId),
                    valueMonospaced = true,
                    onClick = { onCopy(orderId, "Copied SideSwap order ID") },
                    trailingIcon = Icons.Outlined.ContentCopy,
                    modifier = Modifier.testTag(ShrincsTags.SIDESWAP_ORDER),
                )
            }
            state.btcPayoutTxid?.let { payout ->
                InspectorRow(
                    style = InspectorRowStyle.History,
                    label = "Bitcoin payout",
                    value = TransactionDisplay.middleTruncated(payout),
                    valueMonospaced = true,
                    onClick = { onCopy(payout, "Copied Bitcoin transaction ID") },
                    trailingIcon = Icons.Outlined.ContentCopy,
                )
            }
            ExplorerLinkRow(
                label = "View transaction in block explorer",
                onClick = { onOpenLink(state.network.explorerTransactionUrl(txid)) },
                style = InspectorRowStyle.History,
            )
        }
    }

    // The footprint and the plain-words explainer, behind the Nerd switch.
    NerdDetails(Modifier.padding(top = 28.dp)) {
        Column(Modifier.padding(top = 32.dp).fillMaxWidth()) {
            SectionHeader(
                text = "Signature footprint",
                contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 24.dp, end = 24.dp, bottom = 16.dp),
            )
            ShrincsFootprintStrip(
                activePath = displayedPath,
                confirmed = isConfirmed,
                modifier = Modifier.padding(horizontal = CashuTheme.spacing.section),
            )
        }

        Column(Modifier.padding(top = 28.dp).fillMaxWidth()) {
            SectionHeader(text = "What is happening", contentPadding = VaultSectionHeaderPadding(top = 0.dp))
            VaultFactList(facts = shrincsFacts(state), modifier = Modifier.padding(horizontal = CashuTheme.spacing.section))
        }
    }
}

@Composable
private fun ShrincsFootprintStrip(activePath: ShrincsPath, confirmed: Boolean, modifier: Modifier = Modifier) {
    val stateful = if (activePath.isStateless) ShrincsPath.Stateful(1) else activePath
    data class Entry(val label: String, val detail: String, val cells: Int, val active: Boolean)
    val entries = listOf(
        Entry("SHRINCS stateful", "%,d B".format(stateful.signatureBytes), 4, !activePath.isStateless),
        Entry("Bitcoin L1 PQSB", "%,d vB".format(1_060), 4, false),
        Entry("SHRINCS stateless", "%,d B".format(5_777), 20, activePath.isStateless),
    )
    val ink = MaterialTheme.colorScheme.onSurface
    val found = CashuTheme.colors.received
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        entries.forEach { entry ->
            Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                    Text(
                        entry.label,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = if (entry.active) FontWeight.SemiBold else FontWeight.Normal),
                        color = if (entry.active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        entry.detail,
                        style = MaterialTheme.typography.bodyMedium.withMonoDigits(),
                        color = if (entry.active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Canvas(Modifier.fillMaxWidth().height(10.dp)) {
                    val pitch = minOf(10.dp.toPx(), (size.width - 7.dp.toPx()) / maxOf(entry.cells - 1, 1))
                    val side = minOf(7.dp.toPx(), pitch * 0.72f)
                    for (i in 0 until entry.cells) {
                        val color = when {
                            !entry.active -> ink.copy(alpha = 0.18f)
                            confirmed -> found
                            else -> ink.copy(alpha = 0.85f)
                        }
                        drawRoundRect(
                            color = color,
                            topLeft = Offset(i * pitch, 1.5.dp.toPx()),
                            size = Size(side, side),
                            cornerRadius = CornerRadius(side * 0.28f),
                        )
                    }
                }
            }
        }
        Text(
            "Raw SHRINCS signature bytes against a whole PQSB transaction in vB. On Liquid, Simplicity also adds the pruned program and execution-budget padding.",
            style = CashuTheme.type.metadata,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

internal fun shrincsFacts(state: ShrincsVaultState): List<VaultFact> = listOf(
    VaultFact(
        VaultFact.Mark.Text("190×"),
        "Reusable vault address",
        "Unlike a single-use PQSB vault, one SHRINCS address supports up to 190 compact stateful spends along the shallow spine.",
    ),
    VaultFact(
        VaultFact.Mark.Branch,
        "Two paths, one public key",
        "Normal spends use the shallow stateful spine. The same 32-byte key commits to a stateless branch too, but in felt it is a placeholder that can't sign yet.",
    ),
    if (state.isMainnet) {
        VaultFact(
            VaultFact.Mark.Swap,
            "Automatic swap on Liquid Mainnet",
            "Moving in and out swaps BTC and L-BTC through SideSwap (30,000 sat minimum). Your spending key is post-quantum SHRINCS; the Liquid peg remains federated.",
        )
    } else {
        VaultFact(
            VaultFact.Mark.Exclamation,
            "Experimental on ${state.networkLabel}",
            "SHRINCS signatures are verified live by Simplicity on Liquid Testnet, using free testnet coins from Blockstream's faucet.",
        )
    },
) + if (state.isMainnet) listOf(followedOnThisPhone) else emptyList()

/**
 * A move out is followed on this phone alone: its SideSwap order is saved
 * here, so deleting or replacing the wallet mid-move loses it.
 */
private val followedOnThisPhone = VaultFact(
    VaultFact.Mark.Phone,
    "Each move is followed on this phone",
    "felt saves a move's SideSwap order here and keeps checking it until the bitcoin is back. Deleting or replacing the wallet before then loses track of it. The order ID is on the move's receipt.",
)

/** A line with nothing to say that still holds its place. */
private const val HELD_LINE = " "
