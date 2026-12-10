package com.swedishfrenchpress.felt.ui.vault

import android.os.Build
import androidx.compose.animation.core.tween
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.style.TextAlign
import com.swedishfrenchpress.felt.ui.theme.labelIn
import com.swedishfrenchpress.felt.ui.theme.labelOut
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.AppTheme
import com.swedishfrenchpress.felt.Core.Vault.VaultSearchBoard
import com.swedishfrenchpress.felt.Models.Chain.BlockConfirmation
import com.swedishfrenchpress.felt.vaultkit.VaultLevel
import com.swedishfrenchpress.felt.ui.blocks.CheckGridSpec
import com.swedishfrenchpress.felt.ui.blocks.SecretsGrid
import com.swedishfrenchpress.felt.ui.blocks.SecretsGridSpec
import com.swedishfrenchpress.felt.ui.blocks.Tulip
import com.swedishfrenchpress.felt.ui.blocks.blockInk
import com.swedishfrenchpress.felt.ui.blocks.drawThemeCell
import com.swedishfrenchpress.felt.ui.blocks.drawThemeOpenCell
import com.swedishfrenchpress.felt.ui.blocks.foundColor
import com.swedishfrenchpress.felt.ui.blocks.rememberBlockTones
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import com.swedishfrenchpress.felt.ui.theme.CashuMotion
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.quietFade
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import com.swedishfrenchpress.felt.ui.theme.withMonoDigits
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The search for the vault's spend, as the vault's own card grown to fill the
 * screen (the Grown card): the vault's secrets flickering, large, then the
 * tries so far, this phone's measured speed and the average for the vault's
 * level. Nothing counts down. When the spend is found the nine light one by
 * one, the words become "Found it", and the card gives the screen back.
 *
 * The cores and the 256-square ledger are for nerds: laid out under the words
 * from the start but hidden until Details for nerds is on, so turning it on
 * mid-search moves nothing but transforms and opacity. The grid and the words
 * rise together and the boards fade up into the room they leave; turned off,
 * the boards fade first and then everything settles back. Everything on it is
 * the search's own count, from VaultKit.
 *
 * The twin of iOS `VaultSearchView`.
 */
@Composable
fun VaultSearchView(
    board: VaultSearchBoard,
    /**
     * Whether the found spend is shown yet: held back until the card has
     * finished growing, so the moment it is found is never half seen.
     */
    revealsFound: Boolean = true,
    /** Details for nerds: the cores, and the ledger at Level 80, under the words. */
    nerdOn: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = rememberReducedMotion()
    val isFound = board.isFound && revealsFound
    val isLevel80 = board.level == VaultLevel.LEVEL_80
    val density = LocalDensity.current

    // Growing in: the grid from the card's own grid, the words a beat behind.
    var grown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { grown = true }
    val grow by animateFloatAsState(
        targetValue = if (grown) 1f else 0f,
        animationSpec = if (reduceMotion) snap() else tween(CashuMotion.TimelineArrivalMs, easing = CashuMotion.StrongEaseOut),
        label = "vault-search-grow",
    )
    // The grid is there within the first 160 ms, so it never ghosts over the
    // card's own grid as that one fades.
    val gridAlpha by animateFloatAsState(
        targetValue = if (grown) 1f else 0f,
        animationSpec = if (reduceMotion) CashuMotion.reducedFade() else labelOut(),
        label = "vault-search-grid-in",
    )
    val wordsAlpha by animateFloatAsState(
        targetValue = if (grown) 1f else 0f,
        animationSpec = if (reduceMotion) CashuMotion.reducedFade() else labelIn(),
        label = "vault-search-words-in",
    )

    // Nerd mode's two steps, kept apart so the boards never fade while the
    // grid is still moving the other way.
    var raised by remember { mutableStateOf(nerdOn) }
    var boardsShown by remember { mutableStateOf(nerdOn) }
    LaunchedEffect(nerdOn) {
        if (nerdOn) {
            raised = true
            if (!reduceMotion) delay(120)
            boardsShown = true
        } else {
            boardsShown = false
            if (!reduceMotion) delay(120)
            raised = false
        }
    }
    val raise by animateFloatAsState(
        targetValue = if (raised) 1f else 0f,
        // Reduce Motion: no movement, the grid and words take their place at once.
        animationSpec = if (reduceMotion) snap() else CashuMotion.nerdRaise(),
        label = "vault-search-raise",
    )
    val boardsAlpha by animateFloatAsState(
        targetValue = if (boardsShown) 1f else 0f,
        animationSpec = when {
            reduceMotion -> CashuMotion.reducedFade()
            boardsShown -> labelIn()
            else -> labelOut()
        },
        label = "vault-search-boards",
    )

    val foundProgress by animateFloatAsState(
        targetValue = if (isFound) 1f else 0f,
        animationSpec = if (reduceMotion) CashuMotion.reducedFade() else CashuMotion.crossFade(),
        label = "vault-search-found",
    )
    val maxBlurPx = if (!reduceMotion && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        with(density) { 2.dp.toPx() }
    } else {
        0f
    }

    // The speed as shown: this phone's own, rounded, changed at most once a second.
    var shownRate by remember { mutableDoubleStateOf(0.0) }
    var rateShownAt by remember { mutableLongStateOf(0L) }
    LaunchedEffect(board.triesPerSecond) {
        val now = System.currentTimeMillis()
        if (shownRate == 0.0 || now - rateShownAt >= 1_000L) {
            shownRate = board.triesPerSecond
            rateShownAt = now
        }
    }

    val startOffsetPx = with(density) { GROWN_START_OFFSET.toPx() }
    val liftPx = with(density) { (GROWN_GRID_SIZE * (1f - GROWN_RAISED_SCALE)).toPx() }
    val wordsRisePx = with(density) { 10.dp.toPx() }
    val boardsRisePx = with(density) { 8.dp.toPx() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .testTag(UiTestTags.VaultSearch),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                // It scrolls whenever it is taller than the screen: on a small
                // phone with the boards shown, they run on under the bar.
                .verticalScroll(rememberScrollState())
                .padding(horizontal = CashuTheme.spacing.section)
                .padding(bottom = CashuTheme.spacing.section),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .clearAndSetSemantics { },
                contentAlignment = Alignment.TopCenter,
            ) {
                SecretsGrid(
                    found = isFound,
                    modifier = Modifier
                        .size(GROWN_GRID_SIZE)
                        .graphicsLayer {
                            val start = if (reduceMotion) 1f else GROWN_START_SCALE
                            val scale = (start + (1f - start) * grow) * (1f - (1f - GROWN_RAISED_SCALE) * raise)
                            scaleX = scale
                            scaleY = scale
                            transformOrigin = TransformOrigin(0.5f, 0f)
                            translationY = if (reduceMotion) 0f else startOffsetPx * (1f - grow)
                            alpha = gridAlpha
                        },
                )
            }

            // The rise is drawn, not laid out: report that much less height,
            // so scrolling to the bottom stops at the last line.
            Column(
                Modifier
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints)
                        val height = (placeable.height - (liftPx * raise).roundToInt()).coerceAtLeast(0)
                        layout(placeable.width, height) { placeable.place(0, 0) }
                    }
                    .graphicsLayer { translationY = -liftPx * raise },
            ) {
                GrownWords(
                    board = board,
                    isFound = isFound,
                    isLevel80 = isLevel80,
                    shownRate = shownRate,
                    foundProgress = foundProgress,
                    maxBlurPx = maxBlurPx,
                    reduceMotion = reduceMotion,
                    modifier = Modifier
                        .padding(top = 28.dp)
                        .graphicsLayer {
                            alpha = wordsAlpha
                            translationY = if (reduceMotion) 0f else wordsRisePx * (1f - wordsAlpha)
                        },
                )

                Column(
                    modifier = Modifier
                        .padding(top = CashuTheme.spacing.section)
                        .graphicsLayer {
                            alpha = boardsAlpha
                            translationY = if (reduceMotion) 0f else boardsRisePx * (1f - boardsAlpha)
                        }
                        .clearAndSetSemantics { },
                ) {
                    if (isLevel80) {
                        VaultTwoTierBoard(
                            board = board,
                            revealsFound = revealsFound,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            text = "Each square above is one Level 72 search (14.5 million tries). ${board.lanes.size} ${if (board.lanes.size == 1) "core feeds" else "cores feed"} it below.",
                            style = CashuTheme.type.metadata,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = CashuTheme.spacing.default),
                        )
                    } else {
                        VaultSearchLanes(
                            lanes = board.lanes,
                            foundBy = if (revealsFound) board.foundBy else null,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            text = "One lane for each of your phone's ${board.lanes.size} cores. Each square is ${BlockConfirmation.number(board.pieceSize.toDouble())} tries.",
                            style = CashuTheme.type.metadata,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = CashuTheme.spacing.comfortable),
                        )
                    }
                }
            }
        }
    }
}

/** The grid at full size, how small it gets for the boards, and where it starts. */
private val GROWN_GRID_SIZE = 264.dp
private const val GROWN_RAISED_SCALE = 0.6f
/** The size and place of the vault card's own grid, so the grid grows out of it. */
private const val GROWN_START_SCALE = 116f / 264f
private val GROWN_START_OFFSET = 140.dp

/**
 * The count, the speed and the average; "Found it" and what it took once
 * found. Each pair is laid out together from the start, so nothing under them
 * moves when one gives way to the other, crossing with a 2 dp blur.
 */
@Composable
private fun GrownWords(
    board: VaultSearchBoard,
    isFound: Boolean,
    isLevel80: Boolean,
    shownRate: Double,
    foundProgress: Float,
    maxBlurPx: Float,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val primary = MaterialTheme.colorScheme.onSurface
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    val big = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center).withMonoDigits()
    val line = MaterialTheme.typography.bodyLarge.copy(textAlign = TextAlign.Center).withMonoDigits()
    val leaving = Modifier.fillMaxWidth().graphicsLayer {
        alpha = 1f - foundProgress
        val blur = maxBlurPx * foundProgress
        renderEffect = if (blur > 0.05f) BlurEffect(blur, blur, TileMode.Decal) else null
    }
    val arriving = Modifier.fillMaxWidth().graphicsLayer {
        alpha = foundProgress
        val blur = maxBlurPx * (1f - foundProgress)
        renderEffect = if (blur > 0.05f) BlurEffect(blur, blur, TileMode.Decal) else null
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth()) {
            Text(VaultSearchCopy.tries(board), style = big, color = primary,
                modifier = leaving.then(if (isFound) Modifier.clearAndSetSemantics { } else Modifier))
            Text("Found it", style = big, color = primary,
                modifier = arriving.then(if (!isFound) Modifier.clearAndSetSemantics { } else Modifier))
        }
        Box(Modifier.fillMaxWidth()) {
            Text(VaultSearchCopy.rate(shownRate), style = line, color = secondary,
                modifier = leaving.then(if (isFound) Modifier.clearAndSetSemantics { } else Modifier))
            Text(
                "${BlockConfirmation.millionsText(board.totalTries)} tries in ${VaultSearchCopy.elapsed(board.totalElapsedSeconds, long = true)}",
                style = line, color = secondary,
                modifier = arriving.then(if (!isFound) Modifier.clearAndSetSemantics { } else Modifier),
            )
        }
        // Reserve the longest line this level can say, so crossing the
        // average or resuming never moves what is under it.
        Box(Modifier.fillMaxWidth()) {
            Text(
                text = VaultSearchCopy.longestStatus(board),
                style = line,
                modifier = Modifier.fillMaxWidth().graphicsLayer { alpha = 0f }.clearAndSetSemantics { },
            )
            AnimatedContent(
                targetState = VaultSearchCopy.statusLine(board),
                transitionSpec = {
                    val transform = if (reduceMotion) {
                        val spec = CashuMotion.reducedFade<Float>()
                        fadeIn(spec) togetherWith fadeOut(spec)
                    } else {
                        quietFade()
                    }
                    transform using SizeTransform(clip = false) { _, _ -> snap() }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer { alpha = 1f - foundProgress }
                    .then(if (isFound) Modifier.clearAndSetSemantics { } else Modifier),
                label = "vault-search-status",
            ) { shown ->
                Text(text = shown, style = line, color = secondary, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

/** Formatting helpers shared with tests. */
object VaultSearchCopy {
    /** "0.41 s" under 10 s, "24 s" under a minute, "1:42" under an hour, "1:05:12" from an hour up. */
    fun elapsed(value: Double, long: Boolean = false): String {
        if (!value.isFinite() || value <= 0.0) return seconds(0.0, long = long)
        val rounded = value.roundToInt()
        if (rounded >= 3_600) {
            val hours = rounded / 3_600
            val minutes = (rounded % 3_600) / 60
            val rem = rounded % 60
            if (long) {
                return if (minutes == 0) {
                    "$hours ${if (hours == 1) "hour" else "hours"}"
                } else {
                    "${hours}h ${minutes}m"
                }
            }
            return "$hours:${String.format(Locale.US, "%02d:%02d", minutes, rem)}"
        }
        if (rounded >= 60) {
            val minutes = rounded / 60
            val rem = rounded % 60
            if (long) {
                return if (rem == 0) {
                    "$minutes ${if (minutes == 1) "minute" else "minutes"}"
                } else {
                    "${minutes}m ${rem}s"
                }
            }
            return "$minutes:${String.format(Locale.US, "%02d", rem)}"
        }
        return seconds(value, long = long)
    }

    /** "0.41 s" beside the tries; "0.41 seconds" in a sentence. */
    fun seconds(value: Double, long: Boolean = false): String {
        val clamped = if (value.isFinite() && value > 0.0) value else 0.0
        val number = if (clamped < 10.0) {
            String.format(Locale.US, "%.2f", clamped)
        } else {
            clamped.roundToInt().toString()
        }
        return if (long) "$number seconds" else "$number s"
    }

    const val LONGEST_LEVEL80_STATUS_LINE =
        "Taking longer than usual, every try has the same odds. Safe to pause."

    /** The tries so far: "0 tries" until the first thousand. */
    fun tries(board: VaultSearchBoard): String =
        if (board.totalTries < 1_000L) "0 tries" else "${BlockConfirmation.millionsText(board.totalTries)} tries"

    /** This phone's own speed, as the search measures it, rounded to the million. */
    fun rate(triesPerSecond: Double): String =
        if (triesPerSecond < 1_000_000.0) {
            "Measuring the speed"
        } else {
            "About ${(triesPerSecond / 1_000_000.0).roundToInt()} million tries a second"
        }

    /** The level's average, from VaultKit: never written into the words. */
    fun average(board: VaultSearchBoard): String = BlockConfirmation.millionsText(board.expectedTries.toLong())

    fun statusLine(board: VaultSearchBoard): String = when {
        board.level != VaultLevel.LEVEL_80 -> "About ${average(board)} on average. Keep felt open."
        board.totalTries.toDouble() > board.expectedTries -> LONGEST_LEVEL80_STATUS_LINE
        board.resumedFrom > 0L ->
            "Resumed from ${BlockConfirmation.millionsText(board.resumedFrom)} tries. Keep felt open, or pause anytime."
        else ->
            "About ${average(board)} on average. Keep felt open, or pause anytime."
    }

    fun longestStatus(board: VaultSearchBoard): String =
        if (board.level == VaultLevel.LEVEL_80) LONGEST_LEVEL80_STATUS_LINE else statusLine(board)
}

/**
 * Level 80 Two-Tier search board (twin of iOS `VaultTwoTierBoard`):
 * - Top tier: 32×8 = 256 rounded-cell macro ledger (each square = one Level 72 search).
 * - Bottom tier: compact per-core micro strip showing live 2^18-try pieces.
 */
@Composable
private fun VaultTwoTierBoard(
    board: VaultSearchBoard,
    revealsFound: Boolean,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = rememberReducedMotion()
    val inspection = LocalInspectionMode.current
    val theme = CashuTheme.feltTheme
    val tones = rememberBlockTones()
    val ink = blockInk()
    val foundColor = theme.foundColor(tones)

    val isFound = board.isFound && revealsFound
    val dimProgress by animateFloatAsState(
        targetValue = if (isFound) 1f else 0f,
        animationSpec = if (reduceMotion) CashuMotion.reducedFade() else CashuMotion.crossFade(),
        label = "vault-twotier-dim",
    )
    var winProgress by remember { mutableFloatStateOf(if (isFound) 1f else 0f) }
    var mounted by remember { mutableStateOf(false) }
    val delaySeconds = SecretsGridSpec.BLOOM_LENGTH - 0.1

    LaunchedEffect(isFound, reduceMotion, inspection) {
        val wasMounted = mounted
        mounted = true
        if (!isFound) {
            winProgress = 0f
            return@LaunchedEffect
        }
        if (!wasMounted || reduceMotion || inspection) {
            winProgress = 1f
            return@LaunchedEffect
        }
        // Sleep through the pre-bloom window instead of spinning frames at 60–120 Hz.
        winProgress = 0f
        delay((delaySeconds * 1_000.0).toLong())
        val start = withFrameNanos { it }
        while (true) {
            val elapsed = (withFrameNanos { it } - start) / 1e9
            val t = (elapsed / SecretsGridSpec.BLOOM).coerceIn(0.0, 1.0)
            winProgress = CheckGridSpec.strongEaseOut(t).toFloat()
            if (elapsed >= SecretsGridSpec.BLOOM) break
        }
        winProgress = 1f
    }

    val squareTries = VaultLevel.LEVEL_72.expectedTries
    val exactSquares = board.totalTries.toDouble() / squareTries
    val passIndex = floor(exactSquares / 256.0).toInt()
    val completedSquares = floor(exactSquares).toInt()
    val largeText = LocalDensity.current.fontScale >= 1.5f
    val cardShape = RoundedCornerShape(16.dp)
    val cardBg = MaterialTheme.colorScheme.surfaceContainerLow

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(cardShape)
                .background(cardBg)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TwoTierHeaderRow(
                title = "256-SQUARE LEDGER",
                detail = if (passIndex == 0) {
                    "${BlockConfirmation.number(completedSquares.toDouble())} of 256"
                } else {
                    "Pass ${BlockConfirmation.number((passIndex + 1).toDouble())} (${BlockConfirmation.number(completedSquares.toDouble())})"
                },
                stacked = largeText,
            )
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(82.dp),
            ) {
                val cols = 32
                val rows = 8
                val pitch = min(size.width / cols, size.height / rows)
                val cell = pitch * 0.65f
                val originX = (size.width - pitch * cols) / 2f
                val originY = (size.height - pitch * rows) / 2f
                val corner = CornerRadius(cell * 0.28f)
                val unitTulip = if (theme == AppTheme.Tulip) Tulip.cellPath(Offset.Zero, cell) else null

                val inPass = exactSquares - passIndex * 256.0
                val whole = floor(inPass).toInt()
                val frac = (inPass - whole).toFloat()
                val winIndex = whole.coerceIn(0, 255)
                val dim = dimProgress
                val win = if (reduceMotion) dim else winProgress

                for (index in 0 until 256) {
                    val r = index / cols
                    val c = index % cols
                    val center = Offset(originX + (c + 0.5f) * pitch, originY + (r + 0.5f) * pitch)

                    val liveAlpha: Float
                    val foundAlpha: Float
                    if (passIndex == 0) {
                        when {
                            index < whole -> {
                                liveAlpha = 0.62f
                                foundAlpha = 0.34f
                            }
                            index == whole -> {
                                liveAlpha = 0.25f + 0.65f * frac
                                foundAlpha = 0.4f
                            }
                            else -> {
                                liveAlpha = 0.11f
                                foundAlpha = 0.11f
                            }
                        }
                    } else {
                        when {
                            index < whole -> {
                                liveAlpha = 0.88f
                                foundAlpha = 0.44f
                            }
                            index == whole -> {
                                liveAlpha = 0.45f + 0.45f * frac
                                foundAlpha = 0.4f
                            }
                            else -> {
                                liveAlpha = 0.34f
                                foundAlpha = 0.34f
                            }
                        }
                    }
                    val alpha = liveAlpha + (foundAlpha - liveAlpha) * dim

                    if (isFound && index == winIndex) {
                        if (win < 1f) {
                            drawCachedCell(unitTulip, corner, center, cell, ink.copy(alpha = alpha))
                        }
                        if (win > 0f) {
                            val grow = if (reduceMotion) 0f else (1.5f * win).dp.toPx()
                            drawThemeOpenCell(theme, center, cell + grow * 2f, foundColor.copy(alpha = win))
                        }
                        continue
                    }
                    drawCachedCell(unitTulip, corner, center, cell, ink.copy(alpha = alpha))
                }
            }
        }

        val rate = board.triesPerSecond
        val rateText = when {
            !rate.isFinite() || rate < 1_000.0 -> "Starting…"
            rate >= 999_500.0 -> {
                val millions = rate / 1_000_000.0
                val fmt = if (millions < 10.0) "%.1f" else "%.0f"
                "${String.format(Locale.US, fmt, millions)}M tries/s"
            }
            else -> "${(rate / 1_000.0).roundToInt()}k tries/s"
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(cardShape)
                .background(cardBg)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TwoTierHeaderRow(
                title = "${board.lanes.size} ${if (board.lanes.size == 1) "CORE" else "CORES"} LIVE",
                detail = rateText,
                stacked = largeText,
                animateOnFound = isFound,
                reduceMotion = reduceMotion,
            )
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height((max(1, board.lanes.size) * 8.5f).dp),
            ) {
                val lanes = board.lanes
                if (lanes.isEmpty()) return@Canvas
                val cols = 42
                val trail = 8
                val pitch = size.width / cols
                val rowH = size.height / lanes.size
                val cell = min(pitch * 0.62f, rowH * 0.64f)
                val corner = CornerRadius(cell * 0.28f)
                val unitTulip = if (theme == AppTheme.Tulip) Tulip.cellPath(Offset.Zero, cell) else null
                val dim = dimProgress

                lanes.forEachIndexed { laneIndex, done ->
                    val pos = done % cols
                    val cy = laneIndex * rowH + rowH / 2f
                    for (col in 0 until cols) {
                        val cx = col * pitch + pitch / 2f
                        val liveAlpha = when {
                            done == 0 -> 0.1f
                            reduceMotion -> 0.34f
                            else -> {
                                val dist = (pos - col + cols) % cols
                                when {
                                    dist == 0 -> 0.9f
                                    dist <= done && dist < trail -> {
                                        val fade = 1f - dist.toFloat() / trail
                                        0.14f + 0.44f * fade * fade
                                    }
                                    else -> 0.1f
                                }
                            }
                        }
                        val foundAlpha = if (board.foundBy == laneIndex && col == pos) 0.85f else 0.18f
                        val alpha = liveAlpha + (foundAlpha - liveAlpha) * dim
                        drawCachedCell(unitTulip, corner, Offset(cx, cy), cell, ink.copy(alpha = alpha))
                    }
                }
            }
        }
    }
}

@Composable
private fun TwoTierHeaderRow(
    title: String,
    detail: String,
    stacked: Boolean,
    animateOnFound: Boolean? = null,
    reduceMotion: Boolean = false,
) {
    val detailContent: @Composable (Modifier) -> Unit = { mod ->
        if (animateOnFound != null) {
            AnimatedContent(
                targetState = animateOnFound,
                transitionSpec = {
                    val spec = if (reduceMotion) CashuMotion.reducedFade<Float>() else CashuMotion.crossFade()
                    (fadeIn(spec) togetherWith fadeOut(spec)) using SizeTransform(clip = false) { _, _ -> snap() }
                },
                modifier = mod,
                label = "vault-speed-found",
            ) { found ->
                Text(
                    text = if (found) "Found" else detail,
                    style = MaterialTheme.typography.labelMedium.withMonoDigits(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (stacked) Int.MAX_VALUE else 1,
                    softWrap = stacked,
                )
            }
        } else {
            Text(
                text = detail,
                style = MaterialTheme.typography.labelMedium.withMonoDigits(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (stacked) Int.MAX_VALUE else 1,
                softWrap = stacked,
                modifier = mod,
            )
        }
    }

    if (stacked) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = CashuTheme.type.overline,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            detailContent(Modifier)
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = CashuTheme.type.overline,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                modifier = Modifier.weight(1f, fill = false),
            )
            detailContent(Modifier.padding(start = 8.dp))
        }
    }
}

private fun DrawScope.drawCachedCell(
    unitTulip: Path?,
    corner: CornerRadius,
    center: Offset,
    side: Float,
    color: Color,
) {
    if (unitTulip != null) {
        withTransform({ translate(center.x, center.y) }) {
            drawPath(unitTulip, color)
        }
    } else {
        drawRoundRect(
            color = color,
            topLeft = Offset(center.x - side / 2f, center.y - side / 2f),
            size = Size(side, side),
            cornerRadius = corner,
        )
    }
}

/**
 * One lane for each search thread, a square for each piece it has gone
 * through. Every lane is two rows tall from the start and keeps its newest
 * two rows in view, so nothing under the lanes ever moves, however long the
 * search runs.
 *
 * The square that held the spend lights once the grid's nine have: green,
 * growing over a quarter of a second. Reduce Motion: it is lit at once.
 */
@Composable
fun VaultSearchLanes(
    lanes: List<Int>,
    /** The lane whose piece held the spend, once it is shown. */
    foundBy: Int?,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = rememberReducedMotion()
    val inspection = LocalInspectionMode.current
    val theme = CashuTheme.feltTheme
    val tones = rememberBlockTones()
    val ink = blockInk()
    val foundColor = theme.foundColor(tones)

    var foundAt by remember { mutableStateOf<Long?>(null) }
    var nowNanos by remember { mutableLongStateOf(0L) }
    val isFound = foundBy != null
    val dimProgress by animateFloatAsState(
        targetValue = if (isFound) 1f else 0f,
        animationSpec = if (reduceMotion) CashuMotion.reducedFade() else CashuMotion.crossFade(),
        label = "vault-lanes-dim",
    )

    val delaySeconds = SecretsGridSpec.BLOOM_LENGTH - 0.1
    val totalSeconds = delaySeconds + SecretsGridSpec.BLOOM

    LaunchedEffect(isFound, reduceMotion, inspection) {
        if (!isFound) {
            foundAt = null
            return@LaunchedEffect
        }
        if (reduceMotion || inspection) {
            foundAt = null
            return@LaunchedEffect
        }
        val start = withFrameNanos { it }
        foundAt = start
        nowNanos = start
        val end = start + (totalSeconds * 1e9).toLong()
        while (nowNanos < end) {
            nowNanos = withFrameNanos { it }
        }
        foundAt = null
    }

    val pitchDp = 9.dp
    val squareDp = 7.dp
    val laneGapDp = 8.dp
    val rowsPerLane = 2
    val totalHeight = pitchDp * (lanes.size * rowsPerLane) + laneGapDp * max(0, lanes.size - 1)

    BoxWithConstraints(modifier.fillMaxWidth().height(totalHeight)) {
        val density = LocalDensity.current
        val pitchPx = with(density) { pitchDp.toPx() }
        val squarePx = with(density) { squareDp.toPx() }
        val laneGapPx = with(density) { laneGapDp.toPx() }
        val columns = max(1, floor((constraints.maxWidth.toFloat() + pitchPx - squarePx) / pitchPx).toInt())

        Canvas(Modifier.fillMaxSize()) {
            val progress = foundAt?.let { start ->
                val elapsed = (nowNanos - start) / 1e9
                CheckGridSpec.strongEaseOut(((elapsed - delaySeconds) / SecretsGridSpec.BLOOM).coerceIn(0.0, 1.0)).toFloat()
            } ?: 1f

            var top = 0f
            lanes.forEachIndexed { lane, done ->
                val won = foundBy == lane
                val count = done + if (won) 1 else 0
                val rows = min(rowsPerLane, max(rowsPerLane, ceil(count.toDouble() / columns).toInt()))
                // Only the newest rows of a long lane: drop whole rows from the start.
                val skipped = max(0, ceil(count.toDouble() / columns).toInt() - rows) * columns
                val squareInk = ink.copy(alpha = 0.55f - 0.25f * dimProgress)
                for (index in skipped until count) {
                    val slot = index - skipped
                    val left = (slot % columns) * pitchPx
                    val y = top + (slot / columns) * pitchPx
                    val center = Offset(left + squarePx / 2f, y + squarePx / 2f)
                    if (won && index == count - 1) {
                        if (progress < 1f) {
                            drawThemeCell(theme, center, squarePx, squareInk)
                        }
                        if (progress > 0f) {
                            val grow = with(density) { (1.5f * progress).dp.toPx() }
                            val side = squarePx + grow * 2f
                            drawThemeOpenCell(theme, center, side, foundColor.copy(alpha = progress))
                        }
                    } else {
                        drawThemeCell(theme, center, squarePx, squareInk)
                    }
                }
                top += rows * pitchPx + laneGapPx
            }
        }
    }
}
