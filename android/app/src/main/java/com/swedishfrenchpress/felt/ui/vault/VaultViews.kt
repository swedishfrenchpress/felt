package com.swedishfrenchpress.felt.ui.vault

import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.ui.graphics.TransformOrigin
import com.swedishfrenchpress.felt.ui.theme.delayed
import com.swedishfrenchpress.felt.ui.theme.labelIn
import com.swedishfrenchpress.felt.ui.theme.labelOut
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import com.swedishfrenchpress.felt.ui.components.BarBackButton
import com.swedishfrenchpress.felt.ui.components.TabTopBarHeight
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import com.swedishfrenchpress.felt.Core.Vault.VaultSearchBoard
import com.swedishfrenchpress.felt.Core.WalletHaptic
import com.swedishfrenchpress.felt.Core.rememberWalletHaptics
import com.swedishfrenchpress.felt.Models.Chain.BlockConfirmation
import com.swedishfrenchpress.felt.Models.Chain.ChainBlock
import com.swedishfrenchpress.felt.ui.blocks.BlockConfirmationCard
import com.swedishfrenchpress.felt.ui.blocks.PadlockGrid
import com.swedishfrenchpress.felt.ui.blocks.blockInk
import com.swedishfrenchpress.felt.ui.blocks.drawThemeCell
import com.swedishfrenchpress.felt.vaultkit.VaultLevel
import com.swedishfrenchpress.felt.ui.theme.CashuMotion
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import kotlinx.coroutines.delay
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import kotlinx.coroutines.launch
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.DateDisplay
import com.swedishfrenchpress.felt.Core.TransactionDisplay
import com.swedishfrenchpress.felt.Core.Vault.EspressoChecks
import com.swedishfrenchpress.felt.Core.Vault.VaultStatus
import com.swedishfrenchpress.felt.Core.Vault.VaultShortfall
import com.swedishfrenchpress.felt.Core.Vault.VaultWay
import com.swedishfrenchpress.felt.ui.components.AmountHero
import com.swedishfrenchpress.felt.ui.components.AmountText
import com.swedishfrenchpress.felt.ui.components.ExplorerLinkRow
import com.swedishfrenchpress.felt.ui.components.HeroAmountMetrics
import com.swedishfrenchpress.felt.ui.components.InlineNotice
import com.swedishfrenchpress.felt.ui.components.InspectorRow
import com.swedishfrenchpress.felt.ui.components.InspectorRowStyle
import com.swedishfrenchpress.felt.ui.components.NoticeSeverity
import com.swedishfrenchpress.felt.ui.components.PrimaryButton
import com.swedishfrenchpress.felt.ui.components.SectionHeader
import com.swedishfrenchpress.felt.ui.components.SpinnerRing
import com.swedishfrenchpress.felt.ui.components.ToolbarIcon
import com.swedishfrenchpress.felt.ui.components.rememberPressScale
import com.swedishfrenchpress.felt.ui.components.scrollEndDivider
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import com.swedishfrenchpress.felt.ui.theme.AmountScale
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.quietSpec
import com.swedishfrenchpress.felt.ui.theme.shrinkingToFit
import com.swedishfrenchpress.felt.ui.theme.withMonoDigits

/** The widest the vault's text runs, on a tablet or a phone on its side. */
private val VaultContentMaxWidth = 560.dp

/**
 * How far the line under the amount may shrink to stay on its line. Low
 * enough for the longest line at the largest text size.
 */
private const val LineMinScale = 0.5f

internal const val VAULT_TITLE = "Quantum vault"

/**
 * The vault with nothing in it: the vault's open padlock and its title, the
 * two levels to choose from, what to know behind the nerd switch, and the
 * way in.
 */
@Composable
fun VaultIntroView(
    way: VaultWay,
    /** Espresso's public list of vault spends, where it applies. */
    publicListUrl: String?,
    onClose: () -> Unit,
    onMoveIn: () -> Unit,
    onReceive: () -> Unit,
    onOpenLink: (String) -> Unit,
    selectedLevel: VaultLevel = VaultLevel.LEVEL_72,
    onSelectLevel: (VaultLevel) -> Unit = {},
    useBitcoinSymbol: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(),
    /** Under the bar, above the content: the choice between the two vaults. */
    topAccessory: (@Composable () -> Unit)? = null,
) {
    // The shortfall the sheet shows, as it was when Move bitcoin in was
    // tapped. It opens only on that tap.
    var shortfall by remember { mutableStateOf<VaultShortfall?>(null) }
    // Enough arrived while the sheet was up: it has nothing left to say.
    LaunchedEffect(way) { if (way !is VaultWay.NotEnough) shortfall = null }
    shortfall?.let { shown ->
        VaultShortfallSheet(
            shortfall = shown,
            useBitcoinSymbol = useBitcoinSymbol,
            onReceive = onReceive,
            onDismiss = { shortfall = null },
        )
    }
    VaultScaffold(
        title = null,
        testTag = UiTestTags.VaultIntro,
        onClose = onClose,
        contentPadding = contentPadding,
        topAccessory = topAccessory,
        bottomBar = when (way) {
            VaultWay.Unknown -> null
            else -> {
                {
                    when (way) {
                        VaultWay.MoveIn -> PrimaryButton(
                            text = "Move bitcoin in",
                            onClick = onMoveIn,
                            modifier = Modifier.testTag(UiTestTags.VaultMoveIn),
                        )
                        // Still Move bitcoin in: it says what is short, and why.
                        is VaultWay.NotEnough -> PrimaryButton(
                            text = "Move bitcoin in",
                            onClick = { shortfall = way.shortfall },
                            modifier = Modifier.testTag(UiTestTags.VaultMoveIn),
                        )
                        VaultWay.Receive -> PrimaryButton(
                            text = "Receive bitcoin",
                            onClick = onReceive,
                            modifier = Modifier.testTag(UiTestTags.VaultReceive),
                        )
                        is VaultWay.Waiting -> Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
                            horizontalArrangement = Arrangement.spacedBy(
                                CashuTheme.spacing.snug,
                                Alignment.CenterHorizontally,
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // The app's own spinner, small, as iOS puts a small ProgressView here.
                            SpinnerRing(
                                modifier = Modifier.clearAndSetSemantics {},
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                size = 18.dp,
                                strokeWidth = 2.dp,
                            )
                            // Set from the spinner's side: a note that wraps keeps
                            // its first word beside the spinner, not across the bar.
                            VaultNote(
                                way.note,
                                textAlign = TextAlign.Start,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                        }
                        VaultWay.Unknown -> Unit
                    }
                }
            }
        },
    ) {
        // The same sizes and type as a full-screen empty state, so this and
        // the app's other empty states are one family.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = CashuTheme.spacing.page)
                .padding(top = CashuTheme.spacing.loose),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(CashuTheme.spacing.default),
        ) {
            // The vault's padlock grid, open: the same 79 cells close into
            // the guarding grid once bitcoin is in and protected.
            val reduceMotion = rememberReducedMotion()
            val lockAlpha by animateFloatAsState(
                targetValue = if (selectedLevel == VaultLevel.LEVEL_80) 0.78f else 0.55f,
                animationSpec = if (reduceMotion) CashuMotion.reducedFade() else quietSpec(),
                label = "vault-padlock-level",
            )
            Box(Modifier.size(140.dp), contentAlignment = Alignment.Center) {
                PadlockGrid(
                    Modifier.size(115.dp),
                    open = true,
                    lock = lockAlpha,
                )
            }
            // The title alone: the level tiles and the facts under them say
            // what the vault is.
            Text(
                text = "Nothing in the Vault",
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
        }
        Spacer(Modifier.height(CashuTheme.spacing.section))
        VaultLevelPairPicker(
            selectedLevel = selectedLevel,
            onSelect = onSelectLevel,
            modifier = Modifier.padding(horizontal = CashuTheme.spacing.section),
        )
        Spacer(Modifier.height(CashuTheme.spacing.page))
        NerdDetails {
            Spacer(Modifier.height(32.dp))
            SectionHeader(text = "What to know", contentPadding = VaultSectionHeaderPadding(top = 0.dp))
            VaultIntroFactList(
                selectedLevel = selectedLevel,
                modifier = Modifier.padding(horizontal = CashuTheme.spacing.section),
            )
            if (publicListUrl != null) {
                VaultPublicList(
                    label = VaultExplainer.publicListLabel(hasSpend = false),
                    note = VaultExplainer.publicListNote(stage = null),
                    onClick = { onOpenLink(publicListUrl) },
                    modifier = Modifier.padding(top = CashuTheme.spacing.snug),
                )
            }
        }
    }
}


/** How long the found spend stays on screen before the vault comes back. */
internal const val VAULT_SEARCH_FOUND_HOLD_MS = 1_800L

/**
 * The vault while it is in use, on one screen: the amount, one line about
 * it, the block confirmation card for the stage it is at, and one button.
 * While the phone searches, [VaultSearchView] pushes over the vault and
 * stays a moment once the spend is found.
 */
@Composable
fun VaultView(
    status: VaultStatus,
    /** Why moving back did not go through, if it did not. */
    notice: String?,
    /** Where the payment being waited on can be looked up. */
    explorerUrl: String?,
    /** Espresso's public list of vault spends, where it applies (Bitcoin's main network). */
    publicListUrl: String?,
    useBitcoinSymbol: Boolean,
    onClose: () -> Unit,
    onMoveOut: () -> Unit,
    onCancel: () -> Unit,
    /**
     * The finish's Back to Home: the move is finished with and the screen is
     * left. A finished move also resets once its screen is left, so there is
     * no Done.
     */
    onDone: () -> Unit,
    onCopyTransactionId: (String) -> Unit,
    onOpenLink: (String) -> Unit,
    /** The finish appeared with something still on its way: ask to be allowed to say when it lands. */
    onAskToNotify: () -> Unit = {},
    /** The search for the vault's spend, while it runs and once it has found it. */
    search: VaultSearchBoard? = null,
    /** Move back was tapped and the search is about to start: its button shows it is working. */
    isPreparingMoveBack: Boolean = false,
    /** The newest blocks on the chain, for the card. */
    blocks: List<ChainBlock> = emptyList(),
    /**
     * Espresso's check goes here: what Espresso's list says about the vault's
     * spend, from the moment its bitcoin moves back out (iOS
     * `EspressoCheckSection`). Takes the place of the link to their list.
     */
    espressoCheck: (@Composable () -> Unit)? = null,
    /** The time it is, in milliseconds; a test or a still stands in for the clock. */
    nowMillis: () -> Long = System::currentTimeMillis,
    /** A fixed clock for the card, for previews and screenshots; null follows the phone's. */
    cardNowMillis: Long? = null,
    contentPadding: PaddingValues = PaddingValues(),
    /** Under the bar, above the content: the choice between the two vaults. */
    topAccessory: (@Composable () -> Unit)? = null,
) {
    val formatter = remember { AmountFormatter() }
    val sats: (Long) -> String = { formatter.formatWalletSats(it, useBitcoinSymbol) }
    val stage = status.stage
    val reduceMotion = rememberReducedMotion()
    val haptics = rememberWalletHaptics()

    val isOpening = stage is VaultStatus.Stage.Opening
    var showsSearch by remember { mutableStateOf(isOpening && search != null) }
    var shownAtMillis by remember { mutableStateOf<Long?>(if (showsSearch) 0L else null) }
    var revealsFound by remember { mutableStateOf(true) }
    // About how long the card takes to grow.
    val pushLengthMs = if (reduceMotion) 200L else CashuMotion.TimelineArrivalMs.toLong()
    val (nerdOn, setNerdOn) = rememberNerdMode()

    // A search starting brings its screen; one stopped or failed before it
    // found anything takes it straight away. Keyed on the search itself, so
    // a search over before the screen ever drew it still shows.
    val searchId = search?.id
    var seenSearchId by remember { mutableStateOf(if (showsSearch) searchId else null) }
    LaunchedEffect(searchId) {
        if (searchId == seenSearchId) return@LaunchedEffect
        seenSearchId = searchId
        if (searchId != null) {
            shownAtMillis = System.currentTimeMillis()
            revealsFound = false
            showsSearch = true
        } else {
            showsSearch = false
        }
    }

    val searchFound = search?.isFound == true
    LaunchedEffect(searchFound, showsSearch) {
        if (!searchFound || !showsSearch) return@LaunchedEffect
        // The moment it is found waits for the screen to have landed.
        val waited = shownAtMillis?.let { System.currentTimeMillis() - it } ?: Long.MAX_VALUE
        if (waited < pushLengthMs) delay(pushLengthMs - waited)
        revealsFound = true
        haptics.perform(WalletHaptic.Success)
        delay(VAULT_SEARCH_FOUND_HOLD_MS)
        showsSearch = false
    }

    // The move's finish (VaultMoveFinish), once nothing is left to do.
    // Bitcoin seen moving in while this screen is open keeps its finish once
    // it locks, until the screen is left.
    var heldMoveIn by remember { mutableStateOf(stage == VaultStatus.Stage.MovingIn) }
    LaunchedEffect(stage) { if (stage == VaultStatus.Stage.MovingIn) heldMoveIn = true }
    val finishReached = VaultFinish.reached(stage, showsSearch, heldMoveIn)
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
        // Reached while watching: a moment later, once the found spend has been seen.
        if (!finishShown && System.currentTimeMillis() - appearedAt > VaultFinishTiming.OPENED_ON_IT_MS) {
            delay(VaultFinishTiming.AFTER_THE_MOMENT_MS)
        }
        finishShown = true
        if (!askedToNotify && VaultFinish.stillOnItsWay(latestStage)) {
            askedToNotify = true
            onAskToNotify()
        }
    }

    // Every button here is the app's quiet filled one, as Send's "Continue"
    // and "Done" are: none of them shouts. While the payment in waits for its
    // block, or the spend is handed to the network, nothing can be done, so
    // no button is shown switched off. The finish brings Back to Home.
    val bottomAction = if (finishShown) {
        VaultBottomAction.BackToHome
    } else {
        when (stage) {
            VaultStatus.Stage.MovingIn, VaultStatus.Stage.Sending,
            VaultStatus.Stage.MovingOut, VaultStatus.Stage.MovedOut -> VaultBottomAction.None
            VaultStatus.Stage.Protected -> VaultBottomAction.MoveBack
            is VaultStatus.Stage.Opening -> VaultBottomAction.Cancel
        }
    }
    // Kept from the search to the finish, empty while there is nothing to
    // tap, so Back to Home fades in rather than the bar arriving with it.
    val keepsBar = stage is VaultStatus.Stage.Opening || stage == VaultStatus.Stage.Sending ||
        stage == VaultStatus.Stage.MovingOut || stage == VaultStatus.Stage.MovedOut

    // Retain the last active search board while the overlay slides out on Cancel
    // so the exit transition animates the search view instead of an empty box.
    var lastSearch by remember { mutableStateOf(search) }
    if (search != null) lastSearch = search

    VaultScaffold(
        // The search stays on the vault screen, so the title stays too.
        title = VAULT_TITLE,
        testTag = UiTestTags.VaultScreen,
        onClose = onClose,
        actions = {
            if (status.level == VaultLevel.LEVEL_80) {
                Text(
                    text = "Level 80",
                    style = MaterialTheme.typography.labelMedium.withMonoDigits(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .padding(end = CashuTheme.spacing.comfortable)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape)
                        .padding(horizontal = CashuTheme.spacing.snug, vertical = CashuTheme.spacing.micro),
                )
            }
        },
        contentPadding = contentPadding,
        topAccessory = topAccessory,
        bottomBar = if (bottomAction == VaultBottomAction.None && notice == null && !keepsBar) {
            null
        } else {
            {
                if (notice != null) {
                    InlineNotice(
                        text = notice,
                        severity = NoticeSeverity.Error,
                        modifier = Modifier.testTag(UiTestTags.VaultNotice),
                    )
                }
                // Details for nerds, on the search itself: it stays put above
                // the button, so the boards can be turned on mid-search. In
                // once the card has mostly grown, out at once.
                AnimatedVisibility(
                    visible = showsSearch,
                    enter = fadeIn(if (reduceMotion) CashuMotion.reducedFade() else labelIn<Float>().delayed(200)),
                    exit = fadeOut(if (reduceMotion) CashuMotion.reducedFade() else labelOut()),
                ) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        NerdSwitch(isOn = nerdOn, onChange = setNerdOn)
                    }
                }
                // One button gives way to the next cleanly, never a cut:
                // Cancel leaving as the spend is found most of all.
                AnimatedContent(
                    targetState = bottomAction,
                    transitionSpec = {
                        if (reduceMotion) {
                            val spec = CashuMotion.reducedFade<Float>()
                            fadeIn(spec) togetherWith fadeOut(spec) using SizeTransform(clip = false) { _, _ -> snap() }
                        } else {
                            val enterSpec = tween<Float>(180, easing = CashuMotion.StrongEaseOut)
                            val exitSpec = tween<Float>(150, easing = CashuMotion.StrongEaseOut)
                            (fadeIn(enterSpec) + scaleIn(initialScale = 0.96f, animationSpec = enterSpec)) togetherWith
                                (fadeOut(exitSpec) + scaleOut(targetScale = 0.96f, animationSpec = exitSpec)) using
                                SizeTransform(clip = false) { _, _ -> snap() }
                        }
                    },
                    label = "vault-action",
                ) { shownAction ->
                    when (shownAction) {
                        VaultBottomAction.MoveBack -> PrimaryButton(
                            if ((status.pausedTries ?: 0L) > 0L) "Resume opening" else "Move back to wallet",
                            onMoveOut,
                            Modifier.testTag(UiTestTags.VaultMoveOut),
                            loading = isPreparingMoveBack,
                        )
                        VaultBottomAction.Cancel -> PrimaryButton(
                            if (status.level == VaultLevel.LEVEL_80) "Pause" else "Cancel",
                            onCancel,
                            Modifier.testTag(UiTestTags.VaultCancel),
                        )
                        VaultBottomAction.BackToHome -> PrimaryButton(
                            "Back to Home",
                            {
                                haptics.perform(WalletHaptic.Selection)
                                onDone()
                            },
                            Modifier.testTag(UiTestTags.VaultDone),
                        )
                        VaultBottomAction.None -> Spacer(Modifier.fillMaxWidth())
                    }
                }
            }
        },
        overlay = {
            AnimatedVisibility(
                visible = showsSearch && search != null,
                // It grows in by itself; it leaves shrinking a little as it
                // fades, quicker than it grew.
                enter = if (reduceMotion) fadeIn(CashuMotion.reducedFade()) else EnterTransition.None,
                exit = if (reduceMotion) {
                    fadeOut(CashuMotion.reducedFade())
                } else {
                    val spec = tween<Float>(CashuMotion.SearchGiveBackMs, easing = CashuMotion.StrongEaseOut)
                    fadeOut(spec) + scaleOut(targetScale = 0.96f, transformOrigin = TransformOrigin(0.5f, 0f), animationSpec = spec)
                },
                modifier = Modifier.fillMaxSize(),
            ) {
                lastSearch?.let { activeSearch ->
                    VaultSearchView(
                        board = activeSearch,
                        revealsFound = revealsFound,
                        nerdOn = nerdOn,
                    )
                }
            }
        },
        vaultSteppedBack = showsSearch,
    ) {
        val density = LocalDensity.current
        AnimatedContent(
            targetState = finishShown,
            // The finish fades up 6 dp on the timeline's arrival; leaving it, a
            // plain fade. The page's height does not animate: it holds the
            // taller face through the fade, so neither is clipped.
            transitionSpec = {
                val arrival = tween<Float>(CashuMotion.TimelineArrivalMs, easing = CashuMotion.StrongEaseOut)
                val swap = if (targetState && !reduceMotion) {
                    (
                        fadeIn(arrival) +
                            slideInVertically(tween(CashuMotion.TimelineArrivalMs, easing = CashuMotion.StrongEaseOut)) {
                                with(density) { 6.dp.roundToPx() }
                            }
                        ) togetherWith fadeOut(arrival)
                } else {
                    fadeIn(CashuMotion.reducedFade()) togetherWith fadeOut(CashuMotion.reducedFade())
                }
                swap using null
            },
            label = "vault-finish",
        ) { shown ->
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                if (shown) {
                    VaultMoveFinish(
                        movingOut = VaultFinish.movingOut(stage),
                        landed = VaultFinish.landed(stage),
                        words = VaultFinish.words(status, sats),
                        // Whatever is still being checked: Espresso's card, for a move out.
                        below = espressoCheck?.takeIf { VaultFinish.movingOut(stage) },
                    )
                } else {
                    VaultBody(
                        status = status,
                        explorerUrl = explorerUrl,
                        publicListUrl = publicListUrl,
                        sats = sats,
                        formatter = formatter,
                        useBitcoinSymbol = useBitcoinSymbol,
                        blocks = blocks,
                        espressoCheck = espressoCheck,
                        nowMillis = nowMillis,
                        cardNowMillis = cardNowMillis,
                        reduceMotion = reduceMotion,
                        onCopyTransactionId = onCopyTransactionId,
                        onOpenLink = onOpenLink,
                    )
                }
            }
        }
    }
}

/** The vault in use: the amount, its line, the block card, Espresso's check, the payment's rows and what is happening. */
@Composable
private fun ColumnScope.VaultBody(
    status: VaultStatus,
    explorerUrl: String?,
    publicListUrl: String?,
    sats: (Long) -> String,
    formatter: AmountFormatter,
    useBitcoinSymbol: Boolean,
    blocks: List<ChainBlock>,
    espressoCheck: (@Composable () -> Unit)?,
    nowMillis: () -> Long,
    cardNowMillis: Long?,
    reduceMotion: Boolean,
    onCopyTransactionId: (String) -> Unit,
    onOpenLink: (String) -> Unit,
) {
    val stage = status.stage
    AmountHero(
        parts = formatter.satsParts(status.amount, useBitcoinSymbol),
        scale = AmountScale.Hero,
        animated = false,
        modifier = Modifier
            .padding(top = HeroAmountMetrics.TopInset)
            .padding(horizontal = HeroAmountMetrics.SideInset),
    )
    // What matters about the vault right now, in one line, so the card
    // under it holds its place from stage to stage; a long amount
    // shrinks rather than being cut. The largest text sizes wrap instead.
    val lineStyle = MaterialTheme.typography.bodyLarge.withMonoDigits()
    val wraps = LocalDensity.current.fontScale >= LARGEST_TEXT_SCALE
    AmountText(
        text = vaultLine(status, sats, formatter),
        style = lineStyle.copy(textAlign = TextAlign.Center),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        animated = false,
        maxLines = if (wraps) Int.MAX_VALUE else 1,
        autoSize = if (wraps) null else lineStyle.shrinkingToFit(LineMinScale),
        modifier = Modifier
            .padding(top = CashuTheme.spacing.tight)
            .padding(horizontal = CashuTheme.spacing.section)
            .testTag(UiTestTags.VaultLine),
    )
    // Each stage says itself here: the payment waiting beside the newest
    // blocks, the vault's block locked in the chain, the search, and the
    // spend landing. One height for all of them.
    BlockConfirmationCard(
        story = status.confirmationStory,
        blocks = blocks,
        nowMillis = cardNowMillis,
        modifier = Modifier
            .padding(top = 28.dp)
            .padding(horizontal = CashuTheme.spacing.loose),
    )

    // Espresso's second opinion, right under the card, from the moment
    // the bitcoin moves back out: the next thing to read after the
    // spend's own block, not something to scroll for. Its room opens as
    // it fades up.
    var shownEspresso by remember { mutableStateOf(espressoCheck) }
    if (espressoCheck != null) shownEspresso = espressoCheck
    val density = LocalDensity.current
    val arrivalMs = CashuMotion.TimelineArrivalMs
    AnimatedVisibility(
        visible = espressoCheck != null,
        enter = if (reduceMotion) {
            fadeIn(CashuMotion.reducedFade())
        } else {
            fadeIn(tween(arrivalMs, easing = CashuMotion.StrongEaseOut)) +
                expandVertically(tween(arrivalMs, easing = CashuMotion.StrongEaseOut), expandFrom = Alignment.Top) +
                slideInVertically(tween(arrivalMs, easing = CashuMotion.StrongEaseOut)) { with(density) { 8.dp.roundToPx() } }
        },
        exit = fadeOut(if (reduceMotion) CashuMotion.reducedFade() else CashuMotion.crossFade()) +
            shrinkVertically(tween(arrivalMs, easing = CashuMotion.StrongEaseOut), shrinkTowards = Alignment.Top),
    ) {
        Box(Modifier.padding(top = 20.dp).padding(horizontal = CashuTheme.spacing.loose)) { shownEspresso?.invoke() }
    }

    // Under everything else, so nothing above moves when these come and
    // go: the payment while a block is waited for.
    val payment = status.payment
    if (payment != null) {
        PaymentRows(
            payment = payment,
            explorerUrl = explorerUrl,
            sats = sats,
            nowMillis = nowMillis,
            onCopyTransactionId = onCopyTransactionId,
            onOpenLink = onOpenLink,
            modifier = Modifier.padding(top = CashuTheme.spacing.loose),
        )
    }

    // What is going on, in plain words, behind the Nerd switch.
    NerdDetails(Modifier.padding(top = 28.dp)) {
        Column(
            modifier = Modifier
                .padding(top = 16.dp)
                .testTag(UiTestTags.VaultExplainer),
        ) {
            SectionHeader(text = "What is happening", contentPadding = VaultSectionHeaderPadding(top = CashuTheme.spacing.comfortable))
            VaultFactList(
                facts = VaultExplainer.facts(status, sats),
                modifier = Modifier.padding(horizontal = CashuTheme.spacing.section),
            )
        }
        if (espressoCheck == null && publicListUrl != null) {
            VaultPublicList(
                label = VaultExplainer.publicListLabel(hasSpend = status.spendId != null),
                note = VaultExplainer.publicListNote(stage),
                onClick = { onOpenLink(publicListUrl) },
                modifier = Modifier.padding(top = CashuTheme.spacing.snug),
            )
        }
    }
}

/**
 * The payment a block is waited for, as its receipt would show it: when it
 * went out, when to expect it, what it paid, and where to look it up.
 */
@Composable
private fun PaymentRows(
    payment: VaultStatus.Payment,
    explorerUrl: String?,
    sats: (Long) -> String,
    nowMillis: () -> Long,
    onCopyTransactionId: (String) -> Unit,
    onOpenLink: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    // The clock follows the phone's setting, as every time the app writes does.
    val uses24HourClock = DateDisplay.systemUses24HourClock
    val dates = remember(uses24HourClock) { DateDisplay() }
    Column(modifier = modifier.fillMaxWidth()) {
        InspectorRow(
            style = InspectorRowStyle.History,
            label = "Sent",
            value = vaultSentText(payment.sentAtMillis, nowMillis(), dates),
        )
        // When it is due is the card's, above: its number and its line.
        if (payment.fee > 0) {
            InspectorRow(
                style = InspectorRowStyle.History,
                label = "Network fee",
                value = sats(payment.fee),
                valueMonospaced = true,
            )
        }
        InspectorRow(
            style = InspectorRowStyle.History,
            label = "Transaction ID",
            value = TransactionDisplay.middleTruncated(payment.id),
            valueMonospaced = true,
            onClick = { onCopyTransactionId(payment.id) },
            trailingIcon = Icons.Outlined.ContentCopy,
            modifier = Modifier.testTag(UiTestTags.VaultTransactionId),
        )
        if (explorerUrl != null) {
            ExplorerLinkRow(
                label = "View transaction in block explorer",
                onClick = { onOpenLink(explorerUrl) },
                style = InspectorRowStyle.History,
                modifier = Modifier.testTag(UiTestTags.VaultExplorer),
            )
        }
    }
}

/**
 * The way out of the app to a record of vault spends that is not ours:
 * Espresso's public explorer, with a line saying what it is.
 */
@Composable
internal fun VaultPublicList(
    label: String,
    note: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        SectionHeader(text = "See for yourself")
        ExplorerLinkRow(
            label = label,
            onClick = onClick,
            style = InspectorRowStyle.History,
            modifier = Modifier.testTag(UiTestTags.VaultPublicList),
        )
        Text(
            text = note,
            style = CashuTheme.type.metadata,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(horizontal = CashuTheme.spacing.comfortable)
                .padding(top = CashuTheme.spacing.micro),
        )
    }
}

/** A quiet line over a button, or beside the wait: what the wallet has to do first. */
@Composable
private fun VaultNote(text: String, modifier: Modifier = Modifier, textAlign: TextAlign = TextAlign.Center) {
    Text(
        text = text,
        style = CashuTheme.type.metadata,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = textAlign,
        modifier = modifier.testTag(UiTestTags.VaultNote),
    )
}

/** The primary action pinned at the bottom of the vault page, keyed for cross-fade transitions. */
private enum class VaultBottomAction { None, MoveBack, Cancel, BackToHome }

/**
 * The vault's page: a compact top bar with the way back, the content
 * scrolling under it, and what can be done fixed at the bottom. The content
 * runs on behind the button, and a hairline says so while there is more
 * below, as Material does it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VaultScaffold(
    title: String?,
    testTag: String,
    onClose: () -> Unit,
    contentPadding: PaddingValues = PaddingValues(),
    titleContent: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    overlay: (@Composable () -> Unit)? = null,
    /** While the vault's search card grows, the rest of the vault steps back. */
    vaultSteppedBack: Boolean = false,
    /** Held still under the bar, above the scrolling content. */
    topAccessory: (@Composable () -> Unit)? = null,
    /**
     * Pull to refresh on the scrolling content, Material's own, as on Home
     * and History; the pull ends when this returns. Null: no pull.
     */
    onRefresh: (suspend () -> Unit)? = null,
    bottomBar: (@Composable ColumnScope.() -> Unit)?,
    content: @Composable ColumnScope.() -> Unit,
) {
    val reduceMotion = rememberReducedMotion()
    // Out quickly as the card grows; back a beat after the card starts giving
    // the screen back, so the two never ghost.
    val asideFraction by animateFloatAsState(
        targetValue = if (vaultSteppedBack) 1f else 0f,
        animationSpec = when {
            reduceMotion -> CashuMotion.reducedFade()
            vaultSteppedBack -> labelOut()
            else -> labelIn()
        },
        label = "vault-stepped-back",
    )
    val liftPx = with(LocalDensity.current) { 18.dp.toPx() }
    Scaffold(
        modifier = Modifier
            .testTag(testTag)
            .padding(contentPadding)
            // The shell scaffold's padding already carries the status-bar inset;
            // consume it so the nested TopAppBar doesn't apply it a second time.
            .consumeWindowInsets(contentPadding),
        topBar = {
            CenterAlignedTopAppBar(
                expandedHeight = TabTopBarHeight,
                title = {
                    if (titleContent != null) {
                        titleContent()
                    } else if (title != null) {
                        Text(title, style = CashuTheme.type.sheetTitle)
                    }
                },
                navigationIcon = {
                    BarBackButton(onClick = onClose)
                },
                actions = actions,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (topAccessory != null) topAccessory()
            val scroll = rememberScrollState()
            val scrolling: @Composable (Modifier) -> Unit = { modifier ->
                Box(
                    modifier = modifier
                        .then(
                            if (bottomBar != null) {
                                Modifier.scrollEndDivider(scroll, MaterialTheme.colorScheme.outlineVariant)
                            } else {
                                Modifier
                            },
                        ),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Column(
                        modifier = Modifier
                            .widthIn(max = VaultContentMaxWidth)
                            .fillMaxWidth()
                            .graphicsLayer {
                                // A quick fade with a small lift, as the amount
                                // gives the growing card its room.
                                alpha = 1f - asideFraction
                                translationY = if (reduceMotion) 0f else -liftPx * asideFraction
                            }
                            .verticalScroll(scroll)
                            // Room after the last line: scrolled to the end, it
                            // stops short of the button.
                            .padding(bottom = CashuTheme.spacing.section),
                        content = content,
                    )
                    overlay?.invoke()
                }
            }
            if (onRefresh != null) {
                var refreshing by remember { mutableStateOf(false) }
                val refreshScope = rememberCoroutineScope()
                val latestRefresh by rememberUpdatedState(onRefresh)
                PullToRefreshBox(
                    isRefreshing = refreshing,
                    onRefresh = {
                        if (!refreshing) {
                            refreshing = true
                            refreshScope.launch {
                                try {
                                    latestRefresh()
                                } finally {
                                    refreshing = false
                                }
                            }
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    scrolling(Modifier.fillMaxSize())
                }
            } else {
                scrolling(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                )
            }
            var lastBottomBar by remember { mutableStateOf(bottomBar) }
            if (bottomBar != null) lastBottomBar = bottomBar
            AnimatedVisibility(
                visible = bottomBar != null,
                enter = if (reduceMotion) {
                    fadeIn(CashuMotion.reducedFade())
                } else {
                    fadeIn(tween(180, easing = CashuMotion.StrongEaseOut)) + expandVertically(CashuMotion.reflow())
                },
                exit = if (reduceMotion) {
                    fadeOut(CashuMotion.reducedFade())
                } else {
                    fadeOut(tween(150, easing = CashuMotion.StrongEaseOut)) + shrinkVertically(CashuMotion.reflow())
                },
            ) {
                lastBottomBar?.let { bar ->
                    Column(
                        modifier = Modifier
                            .widthIn(max = VaultContentMaxWidth)
                            .fillMaxWidth()
                            .padding(horizontal = CashuTheme.spacing.comfortable)
                            .padding(top = CashuTheme.spacing.snug, bottom = CashuTheme.spacing.comfortable),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(CashuTheme.spacing.default),
                        content = bar,
                    )
                }
            }
        }
    }
}

/** What matters about the vault right now, in one line. */
internal fun vaultLine(status: VaultStatus, sats: (Long) -> String, formatter: AmountFormatter): String =
    when (val stage = status.stage) {
        VaultStatus.Stage.MovingIn -> "On its way into the vault"
        VaultStatus.Stage.Protected -> {
            val paused = status.pausedTries
            if (paused != null && paused > 0L) {
                "Paused at ${BlockConfirmation.millionsText(paused)} tries"
            } else if (status.fee > 0) {
                "${sats(status.fee)} to move back"
            } else {
                "Protected"
            }
        }
        // The tries are counted in the card.
        is VaultStatus.Stage.Opening ->
            if (status.fee > 0) "${sats(status.fee)} to move back" else "Protected"
        VaultStatus.Stage.Sending -> VaultExplainer.SENDING_LINE
        VaultStatus.Stage.MovingOut ->
            if (status.fee > 0) "${sats(status.received)} on its way to your wallet" else "On its way to your wallet"
        VaultStatus.Stage.MovedOut ->
            if (status.fee > 0) "${sats(status.received)} back in your wallet" else "Back in your wallet"
    }

/**
 * Pair strength selector (twin of iOS `VaultLevelPairPicker`): two borderless
 * quiet tiles showing the 1-vs-256 work scale in felt's rounded-cell grammar,
 * with inverted-ink level pills.
 */
@Composable
private fun VaultLevelPairPicker(
    selectedLevel: VaultLevel,
    onSelect: (VaultLevel) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberWalletHaptics()
    val stacked = LocalDensity.current.fontScale >= 1.3f

    fun pick(level: VaultLevel) {
        if (level == selectedLevel) return
        haptics.perform(WalletHaptic.Selection)
        onSelect(level)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag(UiTestTags.VaultLevelPicker),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (stacked) {
            Column(
                modifier = Modifier.selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                VaultLevelTile(
                    level = VaultLevel.LEVEL_72,
                    time = "Seconds",
                    subtitle = "Lighter, 1 in 2⁷²",
                    litSquares = 1,
                    isSelected = selectedLevel == VaultLevel.LEVEL_72,
                    tag = UiTestTags.VaultLevel72,
                    onClick = { pick(VaultLevel.LEVEL_72) },
                    modifier = Modifier.fillMaxWidth(),
                )
                VaultLevelTile(
                    level = VaultLevel.LEVEL_80,
                    time = "Minutes",
                    subtitle = "Espresso's, 1 in 2⁸⁰",
                    litSquares = 256,
                    isSelected = selectedLevel == VaultLevel.LEVEL_80,
                    tag = UiTestTags.VaultLevel80,
                    onClick = { pick(VaultLevel.LEVEL_80) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max)
                    .selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                VaultLevelTile(
                    level = VaultLevel.LEVEL_72,
                    time = "Seconds",
                    subtitle = "Lighter, 1 in 2⁷²",
                    litSquares = 1,
                    isSelected = selectedLevel == VaultLevel.LEVEL_72,
                    tag = UiTestTags.VaultLevel72,
                    onClick = { pick(VaultLevel.LEVEL_72) },
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
                VaultLevelTile(
                    level = VaultLevel.LEVEL_80,
                    time = "Minutes",
                    subtitle = "Espresso's, 1 in 2⁸⁰",
                    litSquares = 256,
                    isSelected = selectedLevel == VaultLevel.LEVEL_80,
                    tag = UiTestTags.VaultLevel80,
                    onClick = { pick(VaultLevel.LEVEL_80) },
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
        }
        Text(
            text = "Same network fee either way. The level is locked once funded.",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
    }
}

@Composable
private fun VaultLevelTile(
    level: VaultLevel,
    time: String,
    subtitle: String,
    litSquares: Int,
    isSelected: Boolean,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(16.dp)
    val reduceMotion = rememberReducedMotion()
    val interactionSource = remember { MutableInteractionSource() }
    val pressScale by rememberPressScale(interactionSource)
    val floatSpec = if (reduceMotion) CashuMotion.reducedFade<Float>() else quietSpec()
    val colorSpec = if (reduceMotion) CashuMotion.reducedFade<androidx.compose.ui.graphics.Color>() else quietSpec()

    val tileAlpha by animateFloatAsState(
        targetValue = if (isSelected) 1f else 0.72f,
        animationSpec = floatSpec,
        label = "vault-tile-alpha",
    )
    val bg by animateColorAsState(
        targetValue = if (isSelected) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerLow,
        animationSpec = colorSpec,
        label = "vault-tile-bg",
    )
    val borderColor by animateColorAsState(
        targetValue = MaterialTheme.colorScheme.onSurface.copy(alpha = if (isSelected) 0.14f else 0f),
        animationSpec = colorSpec,
        label = "vault-tile-border",
    )
    val pillBg by animateColorAsState(
        targetValue = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surfaceContainerHighest,
        animationSpec = colorSpec,
        label = "vault-pill-bg",
    )
    val pillFg by animateColorAsState(
        targetValue = if (isSelected) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = colorSpec,
        label = "vault-pill-fg",
    )

    Column(
        modifier = modifier
            .graphicsLayer {
                alpha = tileAlpha
                scaleX = pressScale
                scaleY = pressScale
            }
            .clip(shape)
            .background(bg)
            .border(BorderStroke(1.dp, borderColor), shape)
            .selectable(
                selected = isSelected,
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .semantics(mergeDescendants = true) {
                contentDescription = "Level ${level.bits}, $time to open, $subtitle"
            }
            .testTag(tag)
            .padding(14.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 13.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
        ) {
            VaultWorkBlockGrid(
                litSquares = litSquares,
                modifier = Modifier.size(64.dp),
            )
            Text(
                text = level.bits.toString(),
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold).withMonoDigits(),
                color = pillFg,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .background(pillBg, CircleShape)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
        Text(
            text = time,
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.labelMedium.withMonoDigits(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

/** 16×16 grid of felt's rounded cells: 1 cell lit for level 72, all 256 lit for level 80. */
@Composable
private fun VaultWorkBlockGrid(
    litSquares: Int,
    modifier: Modifier = Modifier,
) {
    val theme = CashuTheme.feltTheme
    val ink = blockInk()
    Canvas(modifier.clearAndSetSemantics { }) {
        val cols = 16
        val pitch = minOf(size.width, size.height) / cols
        val cell = pitch * 0.64f
        val originX = (size.width - pitch * cols) / 2f
        val originY = (size.height - pitch * cols) / 2f
        for (index in 0 until 256) {
            val row = index / cols
            val col = index % cols
            val isLit = index < litSquares
            val center = Offset(
                originX + (col + 0.5f) * pitch,
                originY + (row + 0.5f) * pitch,
            )
            val heroGrow = 1.2.dp.toPx()
            val side = if (litSquares == 1 && index == 0) cell + heroGrow else cell
            val alpha = if (isLit) (if (litSquares == 1) 0.96f else 0.84f) else 0.14f
            drawThemeCell(theme, center, side, ink.copy(alpha = alpha))
        }
    }
}

/**
 * The time alone today; with its day once it is not today, so a payment
 * waiting since the day before never reads as sent this morning.
 */
internal fun vaultSentText(sentAtMillis: Long, nowMillis: Long, dates: DateDisplay = DateDisplay()): String {
    val zone = dates.zone
    val sameDay = java.time.Instant.ofEpochMilli(sentAtMillis).atZone(zone).toLocalDate() ==
        java.time.Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
    return if (sameDay) dates.time(sentAtMillis) else BlockConfirmation.settledDate(sentAtMillis, nowMillis, dates)
}

/** Where the largest text sizes start: the line under the amount wraps there. */
internal const val LARGEST_TEXT_SCALE = 1.5f

/** A vault section's header in the vault screens' 24 margin, 18 above its rows (iOS). */
internal fun VaultSectionHeaderPadding(top: androidx.compose.ui.unit.Dp) =
    androidx.compose.foundation.layout.PaddingValues(start = 24.dp, end = 24.dp, top = top, bottom = 18.dp)
