package com.swedishfrenchpress.felt.ui.vault

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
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
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.WalletHaptic
import com.swedishfrenchpress.felt.Core.rememberWalletHaptics
import com.swedishfrenchpress.felt.ui.components.GhostButton
import com.swedishfrenchpress.felt.ui.components.TextButtonContext
import com.swedishfrenchpress.felt.ui.theme.FeltMotion
import com.swedishfrenchpress.felt.ui.theme.FeltTheme
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import com.swedishfrenchpress.felt.ui.theme.withMonoDigits
import kotlinx.coroutines.delay

/** Where a step is, for the rail's cell. */
internal enum class RailMark { Future, Running, Done, Failed }

/** Whose step it is, as a small mark before its line, in the line's grey. */
internal enum class RailCredit { Espresso }

/** A text button under a step's line, such as Look again. */
internal class RailAction(val title: String, val testTag: String, val isBusy: Boolean, val run: () -> Unit)

/** One step on a [RailAccordion] (iOS `RailStep`). */
internal data class RailStep(
    val id: String,
    val title: String,
    val mark: RailMark,
    /** Done, it lights the found colour: the step that confirms the thing. */
    val lights: Boolean = false,
    /** How long it has run, or took. Empty when not known. */
    val time: String = "",
    /**
     * When it happened, by the clock, small under the time: when a done step
     * landed, or "since" when a running one began. Empty when not seen.
     */
    val stamp: String = "",
    val line: String? = null,
    val credit: RailCredit? = null,
    /** Small cells beside the title that light as checks land: how many, and how many are lit. */
    val ticks: Pair<Int, Int>? = null,
    /** Said after the title by TalkBack: where the step is. */
    val spoken: String = "",
    val action: RailAction? = null,
)

/** The card's corners, as both checks draw them. */
internal val RailCardShape = RoundedCornerShape(16.dp)

/**
 * felt's accordion for an explainer that something outside the app checks
 * (iOS `RailAccordion`): a rail of steps, drawn whole from the start, that
 * fills in. While the thing is under way the card is open and its steps fill
 * in; once it is settled the card folds to its title and one line, and a tap
 * on the title opens it again, with whatever else there is to read under the
 * rail ([extras]). The surface (a brand's glow and tint) is the caller's
 * (DESIGN.md, "Rail accordions").
 */
@Composable
internal fun RailAccordion(
    title: String,
    /** Settled: the line under the title, and the card can fold. */
    settled: Boolean,
    folded: Boolean,
    steps: List<RailStep>,
    testTag: String,
    onToggle: () -> Unit,
    containerColor: Color,
    modifier: Modifier = Modifier,
    settledLine: String? = null,
    settledPassed: Boolean = true,
    footnote: String? = null,
    /** Behind the card's content, cut to its shape: a brand's glow. */
    glow: (@Composable BoxScope.() -> Unit)? = null,
    extras: @Composable ColumnScope.() -> Unit = {},
) {
    val reduceMotion = rememberReducedMotion()
    val haptics = rememberWalletHaptics()
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RailCardShape)
            .background(containerColor)
            .testTag(testTag),
    ) {
        if (glow != null) Box(Modifier.matchParentSize()) { glow() }
        Column(Modifier.fillMaxWidth()) {
            RailHeader(
                title = title,
                settled = settled,
                folded = folded,
                settledLine = settledLine,
                settledPassed = settledPassed,
                testTag = "$testTag-header",
                reduceMotion = reduceMotion,
                onToggle = {
                    haptics.perform(WalletHaptic.Selection)
                    onToggle()
                },
            )
            val sizeSpec = tween<androidx.compose.ui.unit.IntSize>(FeltMotion.TimelineFoldMs, easing = FeltMotion.StrongEaseOut)
            val fadeSpec: FiniteAnimationSpec<Float> =
                if (reduceMotion) FeltMotion.reducedFade() else tween(FeltMotion.TimelineFoldMs, easing = FeltMotion.StrongEaseOut)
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
                    Column(Modifier.fillMaxWidth().padding(top = 2.dp)) {
                        steps.forEachIndexed { index, step ->
                            RailRow(step = step, isLast = index == steps.lastIndex, reduceMotion = reduceMotion)
                        }
                    }
                    if (footnote != null) {
                        Text(
                            footnote,
                            style = FeltTheme.type.metadata,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 16.dp),
                        )
                    }
                    if (settled) {
                        Column(Modifier.fillMaxWidth().padding(top = 14.dp), content = extras)
                    }
                }
            }
        }
    }
}

/** The title row: the whole row opens and folds a settled card. */
@Composable
private fun RailHeader(
    title: String,
    settled: Boolean,
    folded: Boolean,
    settledLine: String?,
    settledPassed: Boolean,
    testTag: String,
    reduceMotion: Boolean,
    onToggle: () -> Unit,
) {
    val found = FeltTheme.colors.received
    val failed = MaterialTheme.colorScheme.error
    val crossSpec: FiniteAnimationSpec<Float> = if (reduceMotion) FeltMotion.reducedFade() else FeltMotion.crossFade()
    val chevronTurn by animateFloatAsState(
        targetValue = if (folded) 0f else 180f,
        animationSpec = if (reduceMotion) snap() else tween(FeltMotion.TimelineFoldMs, easing = FeltMotion.StrongEaseOut),
        label = "rail-chevron",
    )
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
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AnimatedVisibility(
            visible = settled,
            enter = if (reduceMotion) {
                fadeIn(crossSpec)
            } else {
                fadeIn(crossSpec) + scaleIn(tween(200, easing = FeltMotion.StrongEaseOut), initialScale = 0.9f)
            },
            exit = if (reduceMotion) {
                fadeOut(crossSpec)
            } else {
                fadeOut(crossSpec) + scaleOut(tween(200, easing = FeltMotion.StrongEaseOut), targetScale = 0.9f)
            },
        ) {
            Row {
                Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.size(12.dp)) { railCell(if (settledPassed) found else failed) }
                }
                Spacer(Modifier.width(12.dp))
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
            )
            val sizeSpec = tween<androidx.compose.ui.unit.IntSize>(FeltMotion.TimelineFoldMs, easing = FeltMotion.StrongEaseOut)
            AnimatedVisibility(
                visible = settled && settledLine != null,
                enter = if (reduceMotion) fadeIn(crossSpec) else fadeIn(crossSpec) + expandVertically(sizeSpec, expandFrom = Alignment.Top),
                exit = if (reduceMotion) fadeOut(crossSpec) else fadeOut(crossSpec) + shrinkVertically(sizeSpec, shrinkTowards = Alignment.Top),
            ) {
                Text(
                    settledLine.orEmpty(),
                    style = FeltTheme.type.metadata.withMonoDigits(),
                    color = if (settledPassed) MaterialTheme.colorScheme.onSurfaceVariant else failed,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        AnimatedVisibility(
            visible = settled,
            enter = fadeIn(crossSpec),
            exit = fadeOut(crossSpec),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(12.dp))
                Icon(
                    imageVector = Icons.Outlined.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(20.dp)
                        .graphicsLayer { rotationZ = chevronTurn },
                )
            }
        }
    }
}

/** A step: its cell and stretch of rail, its title, time, line and stamp, and any action. */
@Composable
private fun RailRow(step: RailStep, isLast: Boolean, reduceMotion: Boolean) {
    val crossSpec: FiniteAnimationSpec<Float> = if (reduceMotion) FeltMotion.reducedFade() else FeltMotion.crossFade()
    val spoken = if (step.stamp.isEmpty()) step.spoken else "${step.spoken}. ${step.stamp}"
    val titleColor by animateColorAsState(
        targetValue = if (step.mark == RailMark.Future) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
        animationSpec = if (reduceMotion) FeltMotion.reducedFade() else FeltMotion.crossFade(),
        label = "rail-title",
    )
    Row(
        Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .then(
                // With an action under it, the row keeps its button reachable.
                if (step.action == null) {
                    Modifier.clearAndSetSemantics {
                        contentDescription = step.title
                        stateDescription = spoken
                    }
                } else {
                    Modifier.semantics {
                        contentDescription = step.title
                        stateDescription = spoken
                    }
                },
            ),
    ) {
        Column(Modifier.width(16.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.height(20.dp), contentAlignment = Alignment.Center) {
                RailNode(mark = step.mark, found = step.lights, reduceMotion = reduceMotion)
            }
            if (!isLast) {
                RailSegment(
                    filled = step.mark == RailMark.Done || step.mark == RailMark.Failed,
                    found = step.lights && step.mark == RailMark.Done,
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
                        step.title,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = titleColor,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    val ticks = step.ticks
                    AnimatedVisibility(visible = ticks != null, enter = fadeIn(crossSpec), exit = fadeOut(crossSpec)) {
                        var shown by remember { mutableIntStateOf(0) }
                        var lit by remember { mutableIntStateOf(0) }
                        if (ticks != null) {
                            shown = ticks.first
                            lit = ticks.second
                        }
                        Row {
                            Spacer(Modifier.width(8.dp))
                            RailTicks(count = shown, lit = lit)
                        }
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    step.time,
                    style = MaterialTheme.typography.bodyMedium.withMonoDigits(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            // The line, and under the step's time, when it happened by the clock.
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    RailLine(line = step.line, credit = step.credit, failed = step.mark == RailMark.Failed, reduceMotion = reduceMotion)
                }
                AnimatedVisibility(visible = step.stamp.isNotEmpty(), enter = fadeIn(crossSpec), exit = fadeOut(crossSpec)) {
                    Row {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            step.stamp,
                            style = MaterialTheme.typography.bodySmall.withMonoDigits(),
                            color = MaterialTheme.colorScheme.outline,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
            val action = step.action
            if (action != null) {
                Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    GhostButton(
                        text = action.title,
                        onClick = action.run,
                        context = TextButtonContext.Compact,
                        enabled = !action.isBusy,
                        modifier = Modifier.alignedToText().testTag(action.testTag),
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
 * The step's line, credited: a maker's mark before it, drawn in the line's
 * own grey. A step still to come keeps the line's height empty, so the
 * rail's pitch never changes.
 */
@Composable
private fun RailLine(line: String?, credit: RailCredit?, failed: Boolean, reduceMotion: Boolean) {
    val color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    val spec: FiniteAnimationSpec<Float> = if (reduceMotion) FeltMotion.reducedFade() else FeltMotion.crossFade()
    AnimatedContent(
        targetState = line,
        // The line is never clipped as it changes, and its room settles with
        // the fade instead of on a spring that outlasts it.
        transitionSpec = {
            fadeIn(spec) togetherWith fadeOut(spec) using SizeTransform(clip = false) { _, _ ->
                if (reduceMotion) snap() else FeltMotion.crossFade()
            }
        },
        label = "rail-line",
    ) { text ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (text != null && credit != null) {
                Canvas(Modifier.size(11.dp)) {
                    when (credit) {
                        RailCredit.Espresso -> drawPath(EspressoMark.path(size), color)
                    }
                }
                Spacer(Modifier.width(5.dp))
            }
            Text(text ?: " ", style = FeltTheme.type.metadata.withMonoDigits(), color = color)
        }
    }
}

/**
 * A list of checks under a settled rail, each a small cell and its words:
 * lit for passed, red for not, faint for not yet checked. Not an icon in a
 * circle (iOS `RailCheckList`).
 */
@Composable
internal fun RailCheckList(items: List<RailCheckItem>, modifier: Modifier = Modifier) {
    val ink = MaterialTheme.colorScheme.onSurface
    val failed = MaterialTheme.colorScheme.error
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        items.forEach { item ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics(mergeDescendants = true) {
                        stateDescription = when (item.passed) {
                            true -> "Passed"
                            false -> "Did not pass"
                            null -> "Not checked yet"
                        }
                    },
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // The cell sits on the title's first line.
                Box(Modifier.width(16.dp).height(20.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.size(8.dp)) {
                        railCell(
                            when (item.passed) {
                                true -> ink.copy(alpha = 0.82f)
                                false -> failed
                                null -> ink.copy(alpha = 0.12f)
                            },
                        )
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        item.title,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = if (item.passed == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    )
                    if (item.detail != null) {
                        Text(item.detail, style = FeltTheme.type.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/** One check in a [RailCheckList]. Null [passed]: not checked yet. */
internal data class RailCheckItem(val title: String, val detail: String?, val passed: Boolean?)

/** A plain-text link under a settled rail (iOS `RailLink`): the ink, no underline, a full row to tap. */
@Composable
internal fun RailLink(title: String, clickLabel: String, testTag: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(),
                role = Role.Button,
                onClickLabel = clickLabel,
                onClick = onClick,
            )
            .testTag(testTag),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

// region The rail's parts

/** A rounded cell, felt's cell, filling the draw area. */
internal fun DrawScope.railCell(color: Color, side: Float = size.minDimension, topLeft: Offset = Offset.Zero) {
    drawRoundRect(color = color, topLeft = topLeft, size = Size(side, side), cornerRadius = CornerRadius(side * 0.28f))
}

/** A step's cell on the rail. */
@Composable
internal fun RailNode(mark: RailMark, found: Boolean, reduceMotion: Boolean) {
    val ink = MaterialTheme.colorScheme.onSurface
    val foundColor = FeltTheme.colors.received
    val failedColor = MaterialTheme.colorScheme.error
    val fill by animateColorAsState(
        targetValue = when (mark) {
            RailMark.Future, RailMark.Running -> ink.copy(alpha = 0.12f)
            RailMark.Done -> if (found) foundColor else ink.copy(alpha = 0.82f)
            RailMark.Failed -> failedColor
        },
        animationSpec = FeltMotion.crossFade(),
        label = "rail-node",
    )
    val solid by animateFloatAsState(
        targetValue = if (mark == RailMark.Running) 0f else 1f,
        animationSpec = FeltMotion.crossFade(),
        label = "rail-node-solid",
    )
    Box(Modifier.size(10.dp), contentAlignment = Alignment.Center) {
        // Faded as it is drawn, so the fade never rebuilds the cell.
        Canvas(Modifier.size(10.dp).graphicsLayer { alpha = solid }) { railCell(fill) }
        AnimatedVisibility(
            visible = mark == RailMark.Running,
            enter = fadeIn(FeltMotion.crossFade()),
            exit = fadeOut(FeltMotion.crossFade()),
        ) {
            RunningCells(reduceMotion = reduceMotion)
        }
    }
}

/**
 * Four small cells lighting in turn, round the square: the rail's mark for
 * something under way, in the vault's own cell language, not a spinner.
 * Drawn only when a cell changes, a quarter of a second apart; five times
 * slower with reduced motion.
 */
@Composable
internal fun RunningCells(reduceMotion: Boolean) {
    val beat = if (reduceMotion) 1_200L else 240L
    val ink = MaterialTheme.colorScheme.onSurface
    var lit by remember { mutableIntStateOf(0) }
    LaunchedEffect(beat) {
        while (true) {
            val t = System.currentTimeMillis()
            lit = RUNNING_ORDER[((t / beat) % 4).toInt()]
            delay(beat - t % beat)
        }
    }
    Canvas(Modifier.size(10.dp)) {
        val side = 4.dp.toPx()
        val gap = 2.dp.toPx()
        val shown = lit
        for (row in 0..1) for (column in 0..1) {
            val color = ink.copy(alpha = if (row * 2 + column == shown) 0.78f else 0.16f)
            railCell(color, side, Offset(column * (side + gap), row * (side + gap)))
        }
    }
}

/** Top left, top right, bottom right, bottom left. */
private val RUNNING_ORDER = intArrayOf(0, 1, 3, 2)

/** The stretch of rail under a step, filled from the top once the step is done. */
@Composable
internal fun RailSegment(filled: Boolean, found: Boolean, reduceMotion: Boolean, modifier: Modifier = Modifier) {
    val ink = MaterialTheme.colorScheme.onSurface
    val foundColor = FeltTheme.colors.received
    val spec: FiniteAnimationSpec<Float> =
        if (reduceMotion) FeltMotion.reducedFade() else tween(FeltMotion.RailFillMs, easing = FeltMotion.StrongEaseOut)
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

/** Small cells beside a step's title, lighting as its checks land. */
@Composable
internal fun RailTicks(count: Int, lit: Int) {
    val ink = MaterialTheme.colorScheme.onSurface
    Canvas(Modifier.width((6 * count + 3 * (count - 1).coerceAtLeast(0)).dp).height(6.dp)) {
        val side = 6.dp.toPx()
        val pitch = 9.dp.toPx()
        for (index in 0 until count) {
            railCell(ink.copy(alpha = if (index < lit) 0.82f else 0.12f), side, Offset(index * pitch, 0f))
        }
    }
}

/**
 * A text button's words lined up with the text above it: its own inset is
 * kept for the press ripple but drawn out past the column's edge.
 */
internal fun Modifier.alignedToText(): Modifier = layout { measurable, constraints ->
    val inset = ButtonDefaults.TextButtonContentPadding.calculateLeftPadding(layoutDirection).roundToPx()
    val placeable = measurable.measure(constraints)
    layout((placeable.width - inset).coerceAtLeast(0), placeable.height) { placeable.place(-inset, 0) }
}

// endregion
