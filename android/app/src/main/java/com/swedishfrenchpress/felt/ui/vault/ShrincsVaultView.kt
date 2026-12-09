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
import com.swedishfrenchpress.felt.Core.TransactionDisplay
import com.swedishfrenchpress.felt.ui.components.AmountHero
import com.swedishfrenchpress.felt.ui.components.ExplorerLinkRow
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
    const val SIGN = "shrincs-sign"
    const val CANCEL = "shrincs-cancel"
    const val DONE = "shrincs-next"
    const val NOTICE = "shrincs-notice"
    const val TOGGLE_PATH = "shrincs-toggle-path"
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
    onSign: (reduceMotion: Boolean) -> Unit,
    onCancel: () -> Unit,
    /**
     * Finishes a confirmed move: the vault goes back to empty. Called when the
     * screen is left on a confirmed move (there is no Done to tap), and by
     * Back to Home where there is nowhere to go back to.
     */
    onDone: () -> Unit,
    onToggleRestore: () -> Unit,
    onCopyTransactionId: (String) -> Unit,
    onOpenLink: (String) -> Unit,
    /** Blockstream could not be reached: ask it again now. */
    onLookAgain: () -> Unit = {},
    /** The finish's Back to Home: leaves the screen. Null where there is nowhere to go (the catalogue): the finish ends in place. */
    onBackToHome: (() -> Unit)? = null,
    /** The finish appeared with something still on its way: ask to be allowed to say when it lands. */
    onAskToNotify: () -> Unit = {},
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
    val finishReached = ShrincsFinish.reached(stage, answered, heldMoveIn)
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
        if (!finishShown && System.currentTimeMillis() - appearedAt > ShrincsFinish.OPENED_ON_IT_MS) {
            delay(ShrincsFinish.AFTER_THE_MOMENT_MS)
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

    // One button at most, or a word while there is nothing to tap.
    val actionKey = if (finishShown) {
        "back"
    } else {
        when (stage) {
            ShrincsVaultState.Stage.Loading -> "loading"
            ShrincsVaultState.Stage.Empty -> "move-in"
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
                        "move-in" -> PrimaryButton("Move bitcoin in", onMoveIn, Modifier.testTag(ShrincsTags.MOVE_IN))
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
                    FinishBody(vault = vault, sats = sats)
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
                onToggleRestore = onToggleRestore,
                onCopyTransactionId = onCopyTransactionId,
                        onOpenLink = onOpenLink,
                        onLookAgain = onLookAgain,
                    )
                }
            }
        }
    }
}

/** The move's finish: the padlock, Move complete, the amount and one line, and for a move out Blockstream's card. */
@Composable
private fun FinishBody(vault: ShrincsVaultSnapshot, sats: (Long) -> String) {
    val state = vault.state
    val stage = state.stage
    val timeline = shownTimeline(vault).takeIf { ShrincsFinish.movingOut(stage) }
    VaultMoveFinish(
        movingOut = ShrincsFinish.movingOut(stage),
        landed = ShrincsFinish.landed(stage),
        words = ShrincsFinish.words(state, sats),
        below = timeline?.let { shown ->
            {
                ShrincsMoveTimelineCard(
                    timeline = shown,
                    check = vault.blockstreamCheck?.takeIf { it.txid == shown.txid },
                    blockstreamUnreachable = vault.blockstreamUnreachable,
                    lastBlockMillis = vault.lastBlockMillis,
                    network = state.network,
                    isLooking = vault.isLookingUpBlockstream,
                )
            }
        },
    )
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
    Spacer(Modifier.height(36.dp))
    SectionHeader(text = "What to know", contentPadding = VaultSectionHeaderPadding(top = 0.dp))
    VaultFactList(facts = shrincsFacts(state), modifier = Modifier.padding(horizontal = CashuTheme.spacing.section))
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
    onToggleRestore: () -> Unit,
    onCopyTransactionId: (String) -> Unit,
    onOpenLink: (String) -> Unit,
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
        is ShrincsVaultState.Stage.Confirming -> "On its way out of the vault"
        is ShrincsVaultState.Stage.Confirmed -> if (answered) "${sats(state.receivedSats)} back on ${state.networkLabel}" else HELD_LINE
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
        is ShrincsVaultState.Stage.Confirming -> ShrincsPicturePhase.Sending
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
                modifier = Modifier.padding(top = 20.dp).padding(horizontal = 20.dp),
            )
        }
    }

    // The row keeps its place while a spend is signed, so nothing under the
    // picture moves while it plays; it only cannot be tapped.
    if (stage == ShrincsVaultState.Stage.Protected || isSigning) {
        SeedRestoreRow(
            state = state,
            // A live spend marks its leaf spent as soon as it signs; until the
            // spend is done with, the row names the leaf the picture is signing with.
            leaf = leaf,
            enabled = !isSigning,
            onToggle = onToggleRestore,
            modifier = Modifier.padding(top = 20.dp).padding(horizontal = 20.dp),
        )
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
            ExplorerLinkRow(
                label = "View transaction in block explorer",
                onClick = { onOpenLink(state.network.explorerTransactionUrl(txid)) },
                style = InspectorRowStyle.History,
            )
        }
    }

    Column(Modifier.padding(top = 28.dp).fillMaxWidth()) {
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

/**
 * Testnet and the catalogue: pretend the words were restored on a new phone,
 * which leaves only the stateless fallback, or switch back.
 */
@Composable
private fun SeedRestoreRow(state: ShrincsVaultState, leaf: Int, enabled: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val reduceMotion = rememberReducedMotion()
    val turn by animateFloatAsState(
        targetValue = if (state.stateLost) 180f else 0f,
        animationSpec = if (reduceMotion) CashuMotion.reducedFade() else CashuMotion.smooth(0.35),
        label = "restore-turn",
    )
    val dim by animateFloatAsState(
        targetValue = if (enabled) 1f else 0.45f,
        animationSpec = if (reduceMotion) CashuMotion.reducedFade() else CashuMotion.crossFade(),
        label = "restore-dim",
    )
    val exhausted = state.statefulExhausted
    Row(
        modifier = modifier
            .fillMaxWidth()
            .alpha(dim)
            .heightIn(min = 48.dp)
            .clickable(enabled = enabled && !exhausted, role = Role.Button, onClick = onToggle)
            .padding(vertical = 12.dp, horizontal = 4.dp)
            .testTag(ShrincsTags.TOGGLE_PATH),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = when {
                    exhausted -> "All 190 leaves spent"
                    state.stateLost -> "Seed restore, a demonstration"
                    else -> "Signing path (leaf $leaf)"
                },
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = when {
                    exhausted -> "The stateless backup is a placeholder, so this vault can't sign again"
                    state.stateLost -> "Tap to switch back to live stateful leaf $leaf"
                    else -> "Tap to simulate restoring 12 words on a new phone"
                },
                style = CashuTheme.type.metadata,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (!exhausted) {
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = Icons.Outlined.Sync,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp).rotate(turn),
            )
        }
    }
}

/**
 * How big each signature is, in the vault's cells: SHRINCS stateful, the
 * Bitcoin vault's whole transaction, and the SHRINCS fallback.
 */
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
    VaultFact(
        VaultFact.Mark.Exclamation,
        "Experimental on ${state.networkLabel}",
        "SHRINCS signatures are verified live by Simplicity on Liquid Testnet, using free testnet coins from Blockstream's faucet.",
    ),
)

/** A line with nothing to say that still holds its place. */
private const val HELD_LINE = " "
