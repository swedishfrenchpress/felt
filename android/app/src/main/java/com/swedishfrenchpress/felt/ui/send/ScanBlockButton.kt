package com.swedishfrenchpress.felt.ui.send

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.AppTheme
import com.swedishfrenchpress.felt.ui.blocks.Tulip
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import kotlinx.coroutines.delay
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** What TalkBack calls the Scan block. The block carries no words of its own. */
internal const val SCAN_BLOCK_LABEL = "Scan QR code"

/**
 * Scan on the Send to sheet (iOS `ScanBlockButton`): a glass block the
 * address field's height, set beside it, with a small QR of the padlock
 * grid's cells on its face. Now and then the waiting block's liquid line
 * passes up through it, lighting the cells it crosses.
 *
 * Pressed, it shrinks to 97% as the app's buttons do; with animations off it
 * dims to 85% instead, so the press is still answered without movement.
 *
 * @param frozenAt draws the mark as it stands this many seconds in and holds
 *   it there, for screenshots. Null runs the clock.
 */
@Composable
internal fun ScanBlockButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    side: Dp = scanBlockSide(),
    frozenAt: Double? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val reduceMotion = rememberReducedMotion()
    val compress = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val release = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reduceMotion) PressedScale else 1f,
        animationSpec = if (pressed) compress else release,
        label = "scan-block-press",
    )
    val alpha by animateFloatAsState(
        targetValue = if (pressed && reduceMotion) ReducedPressedAlpha else 1f,
        animationSpec = if (pressed) compress else release,
        label = "scan-block-press-dim",
    )
    ScanBlockFace(
        side = side,
        frozenAt = frozenAt,
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                this.alpha = alpha
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .clearAndSetSemantics {
                contentDescription = SCAN_BLOCK_LABEL
                role = Role.Button
                onClick(label = "open the QR scanner") {
                    onClick()
                    true
                }
            },
    )
}

/**
 * The Send to field's height at one line of text: Material's 56 dp, or the
 * line and the field's 16 dp padding above and below when large text makes
 * that taller.
 */
@Composable
internal fun scanBlockSide(textStyle: TextStyle = MaterialTheme.typography.bodyLarge): Dp {
    val line = with(LocalDensity.current) { textStyle.lineHeight.toDp() }
    return max(TextFieldDefaults.MinHeight.value, (line + FieldVerticalPadding * 2).value).dp
}

private val FieldVerticalPadding = 16.dp
private const val PressedScale = 0.97f
private const val ReducedPressedAlpha = 0.85f

/** The block and the mark on its face. */
@Composable
private fun ScanBlockFace(side: Dp, frozenAt: Double?, modifier: Modifier = Modifier) {
    val reduceMotion = rememberReducedMotion()
    // Previews and screenshots draw one frame: the settled mark.
    val still = reduceMotion || LocalInspectionMode.current
    val theme = CashuTheme.feltTheme
    val dark = isDarkCanvas()
    val ink = MaterialTheme.colorScheme.onSurface
    val liquid = if (theme == AppTheme.Tulip) Tulip.petal(dark) else ink
    val strength = if (theme == AppTheme.Tulip) 0.5f else 0.34f
    val line = Color.White.copy(alpha = if (dark) 0.5f else 0.7f)
    var elapsed by remember { mutableDoubleStateOf(frozenAt ?: if (still) Double.POSITIVE_INFINITY else 0.0) }
    LaunchedEffect(still, frozenAt) {
        if (frozenAt != null) {
            elapsed = frozenAt
            return@LaunchedEffect
        }
        if (still) {
            elapsed = Double.POSITIVE_INFINITY
            return@LaunchedEffect
        }
        runScanClock { elapsed = it }
    }
    BlockGlass(side = side, modifier = modifier) {
        drawScanMark(elapsed, ink, liquid, strength, line)
    }
}

/**
 * Runs the mark's clock from the first frame to the end of the first rise,
 * then only for each rise after it: between rises the mark stands still and
 * is not redrawn. Times are read from the first frame, so a late wake never
 * drifts the rises.
 */
private suspend fun runScanClock(onTick: (Double) -> Unit) {
    val start = withFrameNanos { it }
    fun seconds(frame: Long) = (frame - start) / 1_000_000_000.0
    var rise = ScanMark.FirstRise
    while (true) {
        // A little past the rise, so the last frame drawn is the still mark.
        val end = rise + ScanMark.RiseDuration + 0.05
        while (true) {
            val t = withFrameNanos { seconds(it) }
            onTick(min(t, end))
            if (t >= end) break
        }
        rise += ScanMark.Period
        val now = withFrameNanos { seconds(it) }
        val wait = rise - 0.02 - now
        if (wait > 0) delay((wait * 1000).toLong())
    }
}

/** A nine by nine QR: three finders and a little data. */
private object ScanMark {
    val rows = listOf(
        "FFF.#.FFF",
        "FFF.#.FFF",
        "FFF.#.FFF",
        "....#....",
        "..##.####",
        "....###..",
        "FFF....#.",
        "FFF...#.#",
        "FFF.##.#.",
    )
    const val Count = 9

    /** When the first rise starts, how often it comes back, and how long it takes. */
    const val FirstRise = 0.9
    const val Period = 5.2
    const val RiseDuration = 1.1

    /**
     * Each cell's moment to stop searching and settle, from a fixed seed so
     * the mark comes in the same way every time (iOS's generator, bit for bit).
     */
    val settle: DoubleArray = run {
        var seed = 23L
        DoubleArray(Count * Count) {
            seed = seed * 6364136223846793005L + 1442695040888963407L
            0.08 + (seed ushr 40).toDouble() / (1 shl 24).toDouble() * 0.42
        }
    }

    /** About one cell in eleven lit at a time, changing every 120 ms. */
    fun searching(column: Int, row: Int, t: Double): Boolean {
        val frame = (t / 0.12).toInt()
        val hash = (column * 73_856_093) xor (row * 19_349_663) xor (frame * 83_492_791)
        return hash.toUInt() % 100u < 9u
    }

    fun easeInOut(x: Double): Double =
        if (x < 0.5) 4 * x * x * x else 1 - (-2 * x + 2).pow(3) / 2
}

/**
 * The mark at [t] seconds: the cells search in as the vault's secrets do,
 * finders at 90% ink, data at 55%, the rest at 10%. During a rise the
 * liquid's surface climbs the face, lighting the cells near it, with ink at
 * 34% fading out below a lit line.
 */
private fun DrawScope.drawScanMark(t: Double, ink: Color, liquid: Color, strength: Float, line: Color) {
    val face = min(size.width, size.height)
    val grid = FaceGrid(face, ScanMark.Count)

    // The liquid's surface: below the face at rest, rising during a pass.
    var surface = Float.POSITIVE_INFINITY
    if (t.isFinite() && t > ScanMark.FirstRise) {
        val progress = ((t - ScanMark.FirstRise) % ScanMark.Period) / ScanMark.RiseDuration
        if (progress <= 1) {
            surface = face + 2.dp.toPx() - ScanMark.easeInOut(progress).toFloat() * (face + 14.dp.toPx())
        }
    }
    val depth = face * 0.35f

    ScanMark.rows.forEachIndexed { row, marks ->
        marks.forEachIndexed { column, mark ->
            val on = mark != '.'
            var alpha = when {
                mark == 'F' -> 0.9
                on -> 0.55
                else -> 0.1
            }
            if (t < ScanMark.settle[row * ScanMark.Count + column]) {
                alpha = if (ScanMark.searching(column, row, t)) 0.5 else 0.08
            }
            val distance = grid.rowCentre(row) - surface
            if (distance > -grid.pitch && distance < depth) {
                val lit = exp(-(distance / (grid.pitch * 1.6f)).toDouble().pow(2))
                alpha = if (on) alpha + (1 - alpha) * lit else alpha + lit * 0.2
            }
            drawGridCell(grid, column, row, ink.copy(alpha = alpha.toFloat().coerceIn(0f, 1f)))
        }
    }

    if (surface >= face) return
    val top = max(surface, 0f)
    val bottom = min(face, surface + depth)
    drawRect(
        brush = Brush.verticalGradient(
            colors = listOf(liquid.copy(alpha = strength), liquid.copy(alpha = 0f)),
            startY = surface,
            endY = surface + depth,
        ),
        topLeft = Offset(0f, top),
        size = Size(face, bottom - top),
    )
    if (surface > 0) {
        drawRect(
            color = line,
            topLeft = Offset(0f, surface),
            size = Size(face, 1.5.dp.toPx()),
        )
    }
}
