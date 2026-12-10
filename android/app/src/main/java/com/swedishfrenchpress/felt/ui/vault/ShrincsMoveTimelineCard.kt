package com.swedishfrenchpress.felt.ui.vault

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableFloatStateOf
import android.os.Build
import com.swedishfrenchpress.felt.ui.onboarding.LocalAmbientMotion
import kotlinx.coroutines.isActive
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.Shrincs.BlockstreamEsploraCheck
import com.swedishfrenchpress.felt.Core.Shrincs.LiquidNetwork
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsMoveTimeline
import com.swedishfrenchpress.felt.Core.DateDisplay
import com.swedishfrenchpress.felt.Core.RailStamp
import com.swedishfrenchpress.felt.Core.WalletHaptic
import com.swedishfrenchpress.felt.ui.components.GhostButton
import com.swedishfrenchpress.felt.ui.components.TextButtonContext
import androidx.compose.material3.ButtonDefaults
import com.swedishfrenchpress.felt.Core.rememberWalletHaptics
import com.swedishfrenchpress.felt.ui.components.openInBrowser
import com.swedishfrenchpress.felt.ui.components.rememberCopyAction
import com.swedishfrenchpress.felt.ui.theme.CashuMotion
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import com.swedishfrenchpress.felt.ui.theme.withMonoDigits
import kotlinx.coroutines.delay

/** Test tags, the iPhone app's accessibility identifiers. */
object ShrincsTimelineTags {
    const val CARD = "shrincs-move-timeline"
    const val HEADER = "shrincs-move-timeline-header"
    const val EXPLORER = "shrincs-move-timeline-explorer"
    const val LOOK_AGAIN = "blockstream-look-again"
    const val SIDESWAP_CONTACT = "sideswap-contact"
    const val SIDESWAP_NOTE = "shrincs-move-timeline-sideswap-note"
}

/** Where a step is, for the rail's cell. */
internal enum class ShrincsRailMark { Future, Running, Done, Failed }

/** How long a finished timeline stays open before it folds. */
private const val FOLD_HOLD_MS = 1_600L

/** The five checks land this far apart. */
private const val TICK_GAP_MS = 200L

private val CardShape = RoundedCornerShape(16.dp)

/**
 * A move back out of the Liquid vault, followed step by step under the
 * vault's picture: the Rail (iOS `ShrincsMoveTimelineCard`).
 *
 * The whole route is drawn from the start, faint, and fills in. Each step is
 * a cell on a rail: faint while it is still to come, four small cells
 * lighting in turn while it runs, solid once it is done. A finished step
 * draws its stretch of the rail down to the next. Liquid's block and, on
 * mainnet, SideSwap's payout light the found colour. SideSwap's two steps are
 * marked with an asterisk, and a note under the rail says whose they are.
 * Each step keeps how long it took, so the finished timeline reads like a
 * receipt.
 *
 * On the vault screen the card arrives open as felt first asks Blockstream
 * about the spend, and folds to one line once the move is done. A tap on its
 * title opens and folds a finished card.
 */
@Composable
fun ShrincsMoveTimelineCard(
    timeline: ShrincsMoveTimeline,
    modifier: Modifier = Modifier,
    /** Blockstream's answer: the check names as they land. */
    check: BlockstreamEsploraCheck? = null,
    blockstreamUnreachable: Boolean = false,
    /** The newest Liquid block felt knows of, in milliseconds, for when the next is due. */
    lastBlockMillis: Long? = null,
    /** On the vault screen, while the move is watched: the checks tick in and the card folds by itself. */
    isLive: Boolean = true,
    network: LiquidNetwork = LiquidNetwork.Testnet,
    /** Blockstream is being asked again, from Look again. */
    isLooking: Boolean = false,
    /** Asks Blockstream again, offered while it could not be reached. Null: not offered. */
    onLookAgain: (() -> Unit)? = null,
) {
    val reduceMotion = rememberReducedMotion()
    val haptics = rememberWalletHaptics()
    val witnessCount = timeline.witnessChecks?.size ?: ShrincsMoveTimeline.WITNESS_CHECK_COUNT

    val opened = remember(timeline.txid) { System.currentTimeMillis() }
    val startsDone = remember(timeline.txid) {
        timeline.isFinished && (!isLive || (timeline.finishedAt?.let { opened - it > 2_000 } ?: false))
    }
    var folded by remember(timeline.txid) { mutableStateOf(startsDone) }
    // The finished words are in the title: from the moment it folds.
    var settled by remember(timeline.txid) { mutableStateOf(startsDone) }
    // How many of the five witness checks are shown as passed so far.
    var ticked by remember(timeline.txid) {
        val freshlySeen = isLive && (timeline.seenAt?.let { opened - it < 3_000 } ?: false)
        mutableIntStateOf(if (timeline.seenAt != null && !freshlySeen) witnessCount else 0)
    }

    // The clocks move on once a second while anything runs.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(timeline.hasEnded) {
        now = System.currentTimeMillis()
        while (!timeline.hasEnded) {
            delay(1_000 - System.currentTimeMillis() % 1_000)
            now = System.currentTimeMillis()
        }
    }

    // The five checks come from one answer of Blockstream's, so they land
    // together; on the vault screen they light one after another, a fifth of
    // a second apart, so each can be read. Reduced motion lights them at once.
    LaunchedEffect(timeline.seenAt) {
        if (timeline.seenAt == null || ticked >= witnessCount) return@LaunchedEffect
        if (reduceMotion || !isLive) {
            ticked = witnessCount
            return@LaunchedEffect
        }
        while (ticked < witnessCount) {
            delay(TICK_GAP_MS)
            ticked += 1
        }
    }

    LaunchedEffect(timeline.isFinished) {
        if (!timeline.isFinished || settled) return@LaunchedEffect
        if (isLive) delay(FOLD_HOLD_MS)
        settled = true
        folded = true
    }

    // Blockstream has the spend and nothing it checked failed: its own
    // colours, brightest once the block makes all six. Grey before that, and
    // no glow at all for a check that did not pass.
    val accepted = timeline.seenAt != null && timeline.witnessFailures == 0
    val verified = timeline.isFinished && timeline.checksPassed == ShrincsMoveTimeline.CHECK_COUNT
    val failed = timeline.witnessFailures > 0
    val tint by animateColorAsState(
        targetValue = if (!folded && accepted) BlockstreamPalette.ice() else MaterialTheme.colorScheme.surfaceContainer,
        animationSpec = tween(CashuMotion.EspressoTintMs, easing = CashuMotion.EaseOut),
        label = "timeline-tint",
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(tint)
            .testTag(ShrincsTimelineTags.CARD),
    ) {
        // The glow is larger than the card and hangs off its corner, so it
        // rides on the card's own shape and is cut to it.
        if (!failed) {
            Box(Modifier.matchParentSize()) {
                BlockstreamGlow(
                    isOpen = !folded,
                    isVerified = verified,
                    isPendingBrand = accepted && !verified,
                    modifier = Modifier.hangingOffTopEnd(),
                )
            }
        }
        Column(Modifier.fillMaxWidth()) {
        Header(
            timeline = timeline,
            settled = settled,
            folded = folded,
            now = now,
            reduceMotion = reduceMotion,
            onToggle = {
                haptics.perform(WalletHaptic.Selection)
                folded = !folded
            },
        )
        val sizeSpec = tween<androidx.compose.ui.unit.IntSize>(CashuMotion.TimelineFoldMs, easing = CashuMotion.StrongEaseOut)
        val fadeSpec: FiniteAnimationSpec<Float> = if (reduceMotion) CashuMotion.reducedFade() else tween(CashuMotion.TimelineFoldMs, easing = CashuMotion.StrongEaseOut)
        AnimatedVisibility(
            visible = !folded,
            enter = if (reduceMotion) fadeIn(fadeSpec) else expandVertically(sizeSpec, expandFrom = Alignment.Top) + fadeIn(fadeSpec),
            exit = if (reduceMotion) fadeOut(fadeSpec) else shrinkVertically(sizeSpec, shrinkTowards = Alignment.Top) + fadeOut(fadeSpec),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 18.dp),
            ) {
                Rail(
                    timeline = timeline,
                    check = check,
                    ticked = ticked,
                    witnessCount = witnessCount,
                    blockstreamUnreachable = blockstreamUnreachable,
                    lastBlockMillis = lastBlockMillis,
                    now = now,
                    reduceMotion = reduceMotion,
                    isLooking = isLooking,
                    onLookAgain = onLookAgain,
                )
                if (timeline.swap) {
                    // Whose the asterisked steps are: SideSwap's, not Blockstream's.
                    Text(
                        "*" + ShrincsMoveTimeline.SIDESWAP_NOTE,
                        style = CashuTheme.type.metadata,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .padding(top = 14.dp)
                            .semantics { contentDescription = ShrincsMoveTimeline.SIDESWAP_NOTE }
                            .testTag(ShrincsTimelineTags.SIDESWAP_NOTE),
                    )
                }
                if (settled) {
                    ExplorerLink(
                        url = check?.explorerUrl ?: network.explorerTransactionUrl(timeline.txid),
                        modifier = Modifier.padding(top = 14.dp),
                    )
                }
            }
        }
        }
    }
}

// region The header

@Composable
private fun Header(
    timeline: ShrincsMoveTimeline,
    settled: Boolean,
    folded: Boolean,
    now: Long,
    reduceMotion: Boolean,
    onToggle: () -> Unit,
) {
    val passedAll = timeline.checksPassed == ShrincsMoveTimeline.CHECK_COUNT
    val found = CashuTheme.colors.received
    val failed = MaterialTheme.colorScheme.error
    val crossSpec: FiniteAnimationSpec<Float> = if (reduceMotion) CashuMotion.reducedFade() else CashuMotion.crossFade()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(
                enabled = settled,
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(),
                onClickLabel = if (folded) "show each step" else "hide the steps",
                onClick = onToggle,
            )
            .semantics(mergeDescendants = true) {
                if (settled) {
                    role = Role.Button
                    stateDescription = if (folded) "Collapsed" else "Expanded"
                }
            }
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .testTag(ShrincsTimelineTags.HEADER),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AnimatedVisibility(
            visible = settled,
            enter = fadeIn(crossSpec) + (if (reduceMotion) fadeIn(crossSpec) else scaleIn(tween(200, easing = CashuMotion.StrongEaseOut), initialScale = 0.9f)),
            exit = fadeOut(crossSpec) + (if (reduceMotion) fadeOut(crossSpec) else scaleOut(tween(200, easing = CashuMotion.StrongEaseOut), targetScale = 0.9f)),
        ) {
            Row {
                Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.size(12.dp)) { cell(if (passedAll) found else failed) }
                }
                Spacer(Modifier.width(12.dp))
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                timeline.title,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
            )
            val sizeSpec = tween<androidx.compose.ui.unit.IntSize>(CashuMotion.TimelineFoldMs, easing = CashuMotion.StrongEaseOut)
            AnimatedVisibility(
                visible = settled,
                enter = if (reduceMotion) fadeIn(crossSpec) else fadeIn(crossSpec) + expandVertically(sizeSpec, expandFrom = Alignment.Top),
                exit = if (reduceMotion) fadeOut(crossSpec) else fadeOut(crossSpec) + shrinkVertically(sizeSpec, shrinkTowards = Alignment.Top),
            ) {
                Text(
                    timeline.finishedLine,
                    style = CashuTheme.type.metadata.withMonoDigits(),
                    color = if (passedAll) MaterialTheme.colorScheme.onSurfaceVariant else failed,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        // The running total, unless the move was picked up partway and its start was not seen.
        AnimatedVisibility(visible = !settled && timeline.showsTotal, enter = fadeIn(crossSpec), exit = fadeOut(crossSpec)) {
            Row {
                Spacer(Modifier.width(12.dp))
                Text(
                    ShrincsMoveTimeline.runningDuration(timeline.total(now)),
                    style = MaterialTheme.typography.bodyMedium.withMonoDigits(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier.clearAndSetSemantics { },
                )
            }
        }
    }
}

// endregion

// region The rail

private data class RailRow(val step: ShrincsMoveTimeline.Step, val mark: ShrincsRailMark)

/**
 * When a step happened by the clock: when it landed, or since when it has
 * run. None for a step still to come or one not seen happening.
 */
internal fun railMoment(timeline: ShrincsMoveTimeline, step: ShrincsMoveTimeline.Step, mark: ShrincsRailMark): RailStamp.Moment? {
    if (!timeline.showsTime(step)) return null
    return when (mark) {
        ShrincsRailMark.Done, ShrincsRailMark.Failed -> step.end?.let { RailStamp.Moment(it, since = false) }
        ShrincsRailMark.Running ->
            if (step.kind == ShrincsMoveTimeline.Kind.Checks) null else step.start?.let { RailStamp.Moment(it, since = true) }
        ShrincsRailMark.Future -> null
    }
}

/**
 * Each step's mark. The checks run while they tick in, and nothing after
 * them starts until the last one has landed.
 */
internal fun railMarks(timeline: ShrincsMoveTimeline, ticked: Int, witnessCount: Int): List<ShrincsRailMark> {
    var checksShownDone = false
    return timeline.steps.map { step ->
        when (step.kind) {
            ShrincsMoveTimeline.Kind.Checks -> when {
                timeline.seenAt == null -> ShrincsRailMark.Future
                ticked < witnessCount -> ShrincsRailMark.Running
                else -> {
                    checksShownDone = true
                    if (timeline.witnessFailures > 0) ShrincsRailMark.Failed else ShrincsRailMark.Done
                }
            }
            ShrincsMoveTimeline.Kind.Sent, ShrincsMoveTimeline.Kind.Seen -> when {
                step.isDone -> ShrincsRailMark.Done
                step.isRunning -> ShrincsRailMark.Running
                else -> ShrincsRailMark.Future
            }
            else -> when {
                // SideSwap said it will not pay out: a failed step, with the
                // same way to SideSwap's support as a late one.
                step.kind == ShrincsMoveTimeline.Kind.Payout && timeline.sideSwapFailed -> ShrincsRailMark.Failed
                !checksShownDone -> if (step.isDone && timeline.seenAt == null) ShrincsRailMark.Done else ShrincsRailMark.Future
                step.isDone -> ShrincsRailMark.Done
                step.isRunning -> ShrincsRailMark.Running
                else -> ShrincsRailMark.Future
            }
        }
    }
}

/** The steps that light the found colour: Liquid's block, which confirms the move, and SideSwap's payout. */
private fun lights(kind: ShrincsMoveTimeline.Kind) = kind == ShrincsMoveTimeline.Kind.Block || kind == ShrincsMoveTimeline.Kind.Payout

/** A text action under a step: Look again, or Contact SideSwap. */
private data class RailAction(val title: String, val tag: String, val isBusy: Boolean = false, val run: () -> Unit)

/** The step's title, SideSwap's marked with an asterisk. */
internal fun railTitle(timeline: ShrincsMoveTimeline, kind: ShrincsMoveTimeline.Kind): String =
    timeline.stepTitle(kind) + if (kind.isSideSwap) "*" else ""

@Composable
private fun Rail(
    timeline: ShrincsMoveTimeline,
    check: BlockstreamEsploraCheck?,
    ticked: Int,
    witnessCount: Int,
    blockstreamUnreachable: Boolean,
    lastBlockMillis: Long?,
    now: Long,
    reduceMotion: Boolean,
    isLooking: Boolean,
    onLookAgain: (() -> Unit)?,
) {
    val rows = timeline.steps.zip(railMarks(timeline, ticked, witnessCount)) { step, mark -> RailRow(step, mark) }
    val contactSideSwap = rememberContactSideSwap(timeline.sideSwapOrderId)
    // Written in the phone's region and on its clock; redrawn when the clock setting changes.
    val clock = DateDisplay.systemUses24HourClock
    val dates = remember(clock) { DateDisplay() }
    val stamps = RailStamp.stamps(rows.map { railMoment(timeline, it.step, it.mark) }, now, dates)
    Column(Modifier.fillMaxWidth().padding(top = 2.dp)) {
        rows.forEachIndexed { index, row ->
            val line = stepLine(timeline, row, check, ticked, blockstreamUnreachable, lastBlockMillis, now)
            val offersLookAgain = row.step.kind == ShrincsMoveTimeline.Kind.Seen &&
                row.mark == ShrincsRailMark.Running && blockstreamUnreachable
            val offersContact = (row.mark == ShrincsRailMark.Running || row.mark == ShrincsRailMark.Failed) &&
                timeline.offersSideSwapContact(row.step.kind, now)
            RailRowView(
                timeline = timeline,
                row = row,
                line = line,
                time = stepTime(timeline, row, now),
                stamp = stamps[index],
                ticked = ticked,
                witnessCount = witnessCount,
                isLast = index == rows.lastIndex,
                now = now,
                reduceMotion = reduceMotion,
                action = when {
                    offersContact -> RailAction(ShrincsMoveTimeline.CONTACT_SIDESWAP, ShrincsTimelineTags.SIDESWAP_CONTACT, run = contactSideSwap)
                    offersLookAgain && onLookAgain != null -> RailAction("Look again", ShrincsTimelineTags.LOOK_AGAIN, isLooking, onLookAgain)
                    else -> null
                },
            )
        }
    }
}

@Composable
private fun RailRowView(
    timeline: ShrincsMoveTimeline,
    row: RailRow,
    line: String?,
    time: String,
    stamp: String,
    ticked: Int,
    witnessCount: Int,
    isLast: Boolean,
    now: Long,
    reduceMotion: Boolean,
    action: RailAction?,
) {
    val kind = row.step.kind
    val found = lights(kind)
    val spoken = spoken(timeline, row, line, now).let { if (stamp.isEmpty()) it else "$it. $stamp" }
    val titleColor by animateColorAsState(
        targetValue = if (row.mark == ShrincsRailMark.Future) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
        animationSpec = if (reduceMotion) CashuMotion.reducedFade() else CashuMotion.crossFade(),
        label = "rail-title",
    )
    Row(
        Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .then(
                // With an action under it, the row keeps its button reachable.
                if (action == null) {
                    Modifier.clearAndSetSemantics {
                        contentDescription = timeline.stepTitle(kind)
                        stateDescription = spoken
                    }
                } else {
                    Modifier.semantics {
                        contentDescription = timeline.stepTitle(kind)
                        stateDescription = spoken
                    }
                },
            ),
    ) {
        Column(Modifier.width(16.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.height(20.dp), contentAlignment = Alignment.Center) {
                RailNode(mark = row.mark, found = found, reduceMotion = reduceMotion)
            }
            if (!isLast) {
                RailSegment(
                    filled = row.mark == ShrincsRailMark.Done || row.mark == ShrincsRailMark.Failed,
                    found = found && row.mark == ShrincsRailMark.Done,
                    reduceMotion = reduceMotion,
                    modifier = Modifier.padding(top = 3.dp).weight(1f),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(
            Modifier
                .weight(1f)
                .padding(bottom = if (isLast) 0.dp else 14.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(Modifier.fillMaxWidth().heightIn(min = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        railTitle(timeline, kind),
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = titleColor,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    AnimatedVisibility(
                        visible = kind == ShrincsMoveTimeline.Kind.Checks && row.mark == ShrincsRailMark.Running,
                        enter = fadeIn(if (reduceMotion) CashuMotion.reducedFade() else CashuMotion.crossFade()),
                        exit = fadeOut(if (reduceMotion) CashuMotion.reducedFade() else CashuMotion.crossFade()),
                    ) {
                        Row {
                            Spacer(Modifier.width(8.dp))
                            CheckTicks(count = witnessCount, ticked = ticked)
                        }
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    time,
                    style = MaterialTheme.typography.bodyMedium.withMonoDigits(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            // The line, and under the step's time, when it happened by the clock.
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    Detail(kind = kind, line = line, failed = row.mark == ShrincsRailMark.Failed, reduceMotion = reduceMotion)
                }
                AnimatedVisibility(
                    visible = stamp.isNotEmpty(),
                    enter = fadeIn(if (reduceMotion) CashuMotion.reducedFade() else CashuMotion.crossFade()),
                    exit = fadeOut(if (reduceMotion) CashuMotion.reducedFade() else CashuMotion.crossFade()),
                ) {
                    Row {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            stamp,
                            style = MaterialTheme.typography.bodySmall.withMonoDigits(),
                            color = MaterialTheme.colorScheme.outline,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
            if (action != null) {
                Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    GhostButton(
                        text = action.title,
                        onClick = action.run,
                        context = TextButtonContext.Compact,
                        enabled = !action.isBusy,
                        modifier = Modifier.alignedToText().testTag(action.tag),
                    )
                    if (action.isBusy) {
                        Spacer(Modifier.width(10.dp))
                        Box(Modifier.clearAndSetSemantics { }) { RunningCells(reduceMotion = reduceMotion) }
                    }
                }
            }
        }
    }
}

/**
 * A text button's words lined up with the text above it: its own inset is
 * kept for the press ripple but drawn out past the column's edge.
 */
private fun Modifier.alignedToText(): Modifier = layout { measurable, constraints ->
    val inset = ButtonDefaults.TextButtonContentPadding.calculateLeftPadding(layoutDirection).roundToPx()
    val placeable = measurable.measure(constraints)
    layout((placeable.width - inset).coerceAtLeast(0), placeable.height) { placeable.place(-inset, 0) }
}

private fun stepTime(timeline: ShrincsMoveTimeline, row: RailRow, now: Long): String {
    if (row.step.kind == ShrincsMoveTimeline.Kind.Checks || !timeline.showsTime(row.step)) return ""
    return when (row.mark) {
        ShrincsRailMark.Running -> row.step.start?.let { ShrincsMoveTimeline.runningDuration((now - it) / 1000.0) } ?: ""
        ShrincsRailMark.Done, ShrincsRailMark.Failed -> row.step.duration?.let(ShrincsMoveTimeline::duration) ?: ""
        ShrincsRailMark.Future -> ""
    }
}

private fun stepLine(
    timeline: ShrincsMoveTimeline,
    row: RailRow,
    check: BlockstreamEsploraCheck?,
    ticked: Int,
    blockstreamUnreachable: Boolean,
    lastBlockMillis: Long?,
    now: Long,
): String? {
    val kind = row.step.kind
    return when (row.mark) {
        ShrincsRailMark.Future -> null
        ShrincsRailMark.Done, ShrincsRailMark.Failed -> timeline.doneLine(kind)
        ShrincsRailMark.Running -> {
            if (kind == ShrincsMoveTimeline.Kind.Checks && ticked > 0) {
                check?.shortLine(ticked - 1) ?: timeline.runningLine(kind, now, lastBlockMillis)
            } else {
                timeline.runningLine(kind, now, lastBlockMillis, blockstreamUnreachable)
            }
        }
    }
}

private fun spoken(timeline: ShrincsMoveTimeline, row: RailRow, line: String?, now: Long): String {
    val seen = timeline.showsTime(row.step)
    val where = when (row.mark) {
        ShrincsRailMark.Future -> return "To come"
        ShrincsRailMark.Running ->
            row.step.start?.takeIf { seen }?.let { "Under way, ${ShrincsMoveTimeline.spokenDuration((now - it) / 1000.0)}" } ?: "Under way"
        ShrincsRailMark.Done -> row.step.duration?.takeIf { seen }?.let { "Done, ${ShrincsMoveTimeline.spokenDuration(it)}" } ?: "Done"
        ShrincsRailMark.Failed -> if (row.step.kind.isSideSwap) "Not paid out" else "Did not pass"
    }
    val credit = when {
        row.step.kind.isBlockstream -> "Blockstream. "
        row.step.kind.isSideSwap -> "SideSwap. "
        else -> ""
    }
    return listOf(where, credit + (line ?: "")).filter { it.isNotEmpty() }.joinToString(". ")
}

/**
 * The step's line, credited: Blockstream's steps carry its mark, drawn in the
 * line's own grey. A step still to come keeps the line's height empty, so the
 * rail's pitch never changes.
 */
@Composable
private fun Detail(kind: ShrincsMoveTimeline.Kind, line: String?, failed: Boolean, reduceMotion: Boolean) {
    val color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    val spec: FiniteAnimationSpec<Float> = if (reduceMotion) CashuMotion.reducedFade() else CashuMotion.crossFade()
    AnimatedContent(
        targetState = line,
        transitionSpec = { fadeIn(spec) togetherWith fadeOut(spec) },
        label = "rail-line",
    ) { text ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (text != null && kind.isBlockstream) {
                Canvas(Modifier.size(11.dp)) { drawPath(BlockstreamMark.path(size), color) }
                Spacer(Modifier.width(5.dp))
            }
            Text(
                text ?: " ",
                style = CashuTheme.type.metadata.withMonoDigits(),
                color = color,
            )
        }
    }
}

// endregion

// region The rail's parts

/** A rounded cell, felt's cell, filling the draw area. */
private fun DrawScope.cell(color: Color, side: Float = size.minDimension, topLeft: Offset = Offset.Zero) {
    drawRoundRect(color = color, topLeft = topLeft, size = Size(side, side), cornerRadius = CornerRadius(side * 0.28f))
}

/** A step's cell on the rail. */
@Composable
private fun RailNode(mark: ShrincsRailMark, found: Boolean, reduceMotion: Boolean) {
    val ink = MaterialTheme.colorScheme.onSurface
    val foundColor = CashuTheme.colors.received
    val failedColor = MaterialTheme.colorScheme.error
    val fill by animateColorAsState(
        targetValue = when (mark) {
            ShrincsRailMark.Future, ShrincsRailMark.Running -> ink.copy(alpha = 0.12f)
            ShrincsRailMark.Done -> if (found) foundColor else ink.copy(alpha = 0.82f)
            ShrincsRailMark.Failed -> failedColor
        },
        animationSpec = CashuMotion.crossFade(),
        label = "rail-node",
    )
    val solid by animateFloatAsState(
        targetValue = if (mark == ShrincsRailMark.Running) 0f else 1f,
        animationSpec = CashuMotion.crossFade(),
        label = "rail-node-solid",
    )
    Box(Modifier.size(10.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(10.dp).alpha(solid)) { cell(fill) }
        AnimatedVisibility(
            visible = mark == ShrincsRailMark.Running,
            enter = fadeIn(CashuMotion.crossFade()),
            exit = fadeOut(CashuMotion.crossFade()),
        ) {
            RunningCells(reduceMotion = reduceMotion)
        }
    }
}

/**
 * Four small cells lighting in turn, round the square: the rail's mark for
 * the step under way, in the vault's own cell language, not a spinner. Drawn
 * only when a cell changes, a quarter of a second apart; five times slower
 * with reduced motion.
 */
@Composable
private fun RunningCells(reduceMotion: Boolean) {
    val beat = if (reduceMotion) 1_200L else 240L
    val ink = MaterialTheme.colorScheme.onSurface
    var lit by remember { mutableIntStateOf(0) }
    LaunchedEffect(beat) {
        while (true) {
            val t = System.currentTimeMillis()
            lit = ORDER[((t / beat) % 4).toInt()]
            delay(beat - t % beat)
        }
    }
    Canvas(Modifier.size(10.dp)) {
        val side = 4.dp.toPx()
        val gap = 2.dp.toPx()
        val shown = lit
        for (row in 0..1) for (column in 0..1) {
            val color = ink.copy(alpha = if (row * 2 + column == shown) 0.78f else 0.16f)
            cell(color, side, Offset(column * (side + gap), row * (side + gap)))
        }
    }
}

/** Top left, top right, bottom right, bottom left. */
private val ORDER = intArrayOf(0, 1, 3, 2)

/** The stretch of rail under a step, filled from the top once the step is done. */
@Composable
private fun RailSegment(filled: Boolean, found: Boolean, reduceMotion: Boolean, modifier: Modifier = Modifier) {
    val ink = MaterialTheme.colorScheme.onSurface
    val foundColor = CashuTheme.colors.received
    val spec: FiniteAnimationSpec<Float> =
        if (reduceMotion) CashuMotion.reducedFade() else tween(CashuMotion.RailFillMs, easing = CashuMotion.StrongEaseOut)
    val reach by animateFloatAsState(if (filled || reduceMotion) 1f else 0f, spec, label = "rail-fill")
    val shown by animateFloatAsState(if (filled) 1f else 0f, spec, label = "rail-fill-alpha")
    Canvas(modifier.width(2.dp).fillMaxHeight()) {
        val radius = CornerRadius(1.dp.toPx())
        drawRoundRect(ink.copy(alpha = 0.1f), cornerRadius = radius)
        if (shown > 0.003f && reach > 0.003f) {
            drawRoundRect(
                color = if (found) foundColor.copy(alpha = 0.7f) else ink.copy(alpha = 0.5f),
                size = Size(size.width, size.height * reach),
                cornerRadius = radius,
                alpha = shown,
            )
        }
    }
}

/** Five small cells beside "Signature checked", lighting as the checks land. */
@Composable
private fun CheckTicks(count: Int, ticked: Int) {
    val ink = MaterialTheme.colorScheme.onSurface
    Canvas(Modifier.width((6 * count + 3 * (count - 1)).dp).height(6.dp)) {
        val side = 6.dp.toPx()
        val pitch = 9.dp.toPx()
        for (index in 0 until count) {
            cell(ink.copy(alpha = if (index < ticked) 0.82f else 0.12f), side, Offset(index * pitch, 0f))
        }
    }
}

// endregion

// region SideSwap's support

/**
 * SideSwap's support asks for the order: it goes on the clipboard, then
 * SideSwap's support page opens.
 */
@Composable
private fun rememberContactSideSwap(orderId: String?): () -> Unit {
    val copy = rememberCopyAction()
    val context = LocalContext.current
    return {
        if (orderId != null) copy(orderId, "Copied SideSwap order ID")
        runCatching { context.openInBrowser(ShrincsMoveTimeline.SIDESWAP_SUPPORT_URL) }
    }
}

// endregion

// region Once it is done

/** Blockstream's explorer, in plain text: no underline, a full-width target. */
@Composable
private fun ExplorerLink(url: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(),
                role = Role.Button,
                // It tells Blockstream which transaction was looked up.
                onClickLabel = "open Blockstream's explorer in your browser",
            ) { runCatching { context.openInBrowser(url) } }
            .testTag(ShrincsTimelineTags.EXPLORER),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            "Open it in Blockstream's explorer",
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

// endregion

// region Blockstream's glow

/** The glow's side, and where it hangs off the card's top right corner (iOS 240 pt at 72, -48). */
private val GlowSide = 240.dp
private val GlowOffsetX = 72.dp
private val GlowOffsetY = (-48).dp

/**
 * How soft the glow's blurred copy is: iOS blurs it with a 20 pt radius, a
 * Gaussian of that deviation. Android's blur radius r is a deviation of
 * about 0.577 r + 0.5, so 34 dp here.
 */
private val GlowBlurRadius = 34.dp

/** Room around the glow for its blur to spread into before it is cut. */
private val GlowBleed = 64.dp

/** Places the glow at the card's top right, off its corner, taking no room. */
private fun Modifier.hangingOffTopEnd(): Modifier = layout { measurable, constraints ->
    val bleed = GlowBleed.roundToPx()
    val side = GlowSide.roundToPx() + 2 * bleed
    val placeable = measurable.measure(Constraints.fixed(side, side))
    val width = constraints.maxWidth
    val height = constraints.maxHeight
    layout(width, height) {
        placeable.place(
            x = width - GlowSide.roundToPx() + GlowOffsetX.roundToPx() - bleed,
            y = GlowOffsetY.roundToPx() - bleed,
        )
    }
}

/**
 * Blockstream's colours (Blueprint cyan, deep blue, Liquid teal), the iPhone's
 * `BlockstreamPalette`. Only behind Blockstream's own mark, in the glow, and
 * the card's ice tint while it is open.
 */
internal object BlockstreamPalette {
    @Composable
    private fun isDark(): Boolean = MaterialTheme.colorScheme.background.luminance() < 0.5f

    @Composable
    fun blue(): Color = if (isDark()) Color(0, 195, 255) else Color(0, 152, 209)

    @Composable
    fun cyan(): Color = if (isDark()) Color(126, 224, 255) else Color(62, 205, 255)

    @Composable
    fun teal(): Color = if (isDark()) Color(34, 225, 201) else Color(20, 168, 150)

    @Composable
    fun deep(): Color = if (isDark()) Color(64, 184, 238) else Color(17, 135, 193)

    /** The card's tint while it is open on a spend Blockstream has passed. */
    @Composable
    fun ice(): Color = if (isDark()) Color(0, 195, 255).copy(alpha = 0.08f) else Color(239, 251, 255)
}

/**
 * Blockstream's mark, large and blurred, behind the card's top right corner
 * (iOS `BlockstreamGlow`): a blurred copy under a crisp one at 16%. Grey
 * while waiting, in Blockstream's colours once it has accepted the spend,
 * brightest once verified. It turns once every 140 seconds while on screen,
 * holds still with reduced motion, and brightens while the card is open.
 */
@Composable
private fun BlockstreamGlow(isOpen: Boolean, isVerified: Boolean, isPendingBrand: Boolean, modifier: Modifier = Modifier) {
    val brand = isVerified || isPendingBrand
    val reduceMotion = rememberReducedMotion()
    val inspection = LocalInspectionMode.current
    val turns = !reduceMotion && !inspection && LocalAmbientMotion.current

    val opacity by animateFloatAsState(
        targetValue = when {
            isOpen -> if (isVerified) 1f else if (isPendingBrand) 0.68f else 0.45f
            else -> if (isVerified) 0.52f else if (isPendingBrand) 0.34f else 0f
        },
        animationSpec = tween(CashuMotion.EspressoGlowFadeMs, easing = CashuMotion.EaseOut),
        label = "blockstream-glow-fade",
    )
    val bloomSpec = tween<Float>(CashuMotion.EspressoGlowBloomMs, easing = CashuMotion.StrongEaseOut)
    val bloomScale by animateFloatAsState(if (isOpen || reduceMotion) 1f else 0.9f, bloomSpec, label = "blockstream-glow-scale")
    val bloomTurn by animateFloatAsState(if (isOpen || reduceMotion) 0f else -10f, bloomSpec, label = "blockstream-glow-bloom")

    // The turn moves the glow a fraction of a point a frame, so it is drawn
    // at a low rate; the angle is read off the clock.
    var turn by remember { mutableFloatStateOf(0f) }
    if (turns) {
        LaunchedEffect(Unit) {
            val start = System.nanoTime()
            while (isActive) {
                val elapsedMs = (System.nanoTime() - start) / 1_000_000L
                turn = (elapsedMs % CashuMotion.EspressoGlowTurnPeriodMs).toFloat() /
                    CashuMotion.EspressoGlowTurnPeriodMs * 360f
                delay(CashuMotion.EspressoGlowFrameIntervalMs)
            }
        }
    }

    val grey = MaterialTheme.colorScheme.onSurfaceVariant
    // The light: teal, cyan and blue. The crisp mark: teal, blue and deep.
    val lightUpper = if (brand) BlockstreamPalette.teal() else grey
    val lightLower = if (brand) BlockstreamPalette.cyan() else grey
    val lightPointer = if (brand) BlockstreamPalette.blue() else grey
    val markUpper = if (brand) BlockstreamPalette.teal() else grey
    val markLower = if (brand) BlockstreamPalette.blue() else grey
    val markPointer = if (brand) BlockstreamPalette.deep() else grey
    val blurs = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !inspection
    val density = LocalDensity.current
    val blurPx = with(density) { GlowBlurRadius.toPx() }
    // How far the blur spreads: about twice its deviation of 20 dp.
    val featherPx = with(density) { 40.dp.toPx() }

    Box(
        modifier = modifier
            .clearAndSetSemantics {}
            .graphicsLayer {
                alpha = opacity
                scaleX = bloomScale
                scaleY = bloomScale
                rotationZ = turn + bloomTurn
            },
    ) {
        // The light: a blurred copy at 72% once verified, 50% once accepted, grey at 24% before.
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = if (isVerified) 0.72f else if (isPendingBrand) 0.5f else 0.24f
                    if (blurs) renderEffect = BlurEffect(blurPx, blurPx, TileMode.Decal)
                },
        ) {
            val bleed = GlowBleed.toPx()
            val box = Size(size.width - 2 * bleed, size.height - 2 * bleed)
            val at = Offset(bleed, bleed)
            val parts = listOf(
                BlockstreamMark.upperArc(box, at) to lightUpper,
                BlockstreamMark.lowerArc(box, at) to lightLower,
                BlockstreamMark.pointer(box, at) to lightPointer,
            )
            for ((path, color) in parts) {
                if (blurs) {
                    drawPath(path, color)
                } else {
                    // Feathered: the mark at the heart, then many wide, very
                    // faint strokes, so the edge falls away without steps.
                    drawPath(path, color, alpha = 0.3f)
                    val steps = 12
                    for (step in 1..steps) {
                        drawPath(path, color, alpha = 0.035f, style = Stroke(width = featherPx * 2f * step / steps, join = StrokeJoin.Round))
                    }
                }
            }
        }
        // The mark itself, faint and sharp.
        Canvas(modifier = Modifier.fillMaxSize().graphicsLayer { alpha = 0.16f }) {
            val bleed = GlowBleed.toPx()
            val box = Size(size.width - 2 * bleed, size.height - 2 * bleed)
            val at = Offset(bleed, bleed)
            drawPath(BlockstreamMark.upperArc(box, at), markUpper)
            drawPath(BlockstreamMark.lowerArc(box, at), markLower)
            drawPath(BlockstreamMark.pointer(box, at), markPointer)
        }
    }
}

// endregion
