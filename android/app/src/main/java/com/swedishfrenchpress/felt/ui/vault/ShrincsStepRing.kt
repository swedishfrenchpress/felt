package com.swedishfrenchpress.felt.ui.vault

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.ui.theme.CashuMotion
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.exp
import kotlin.math.max

/** The ring's size, and how far its estimate may fill before the step is done. */
internal val SHRINCS_RING_SIDE = 22.dp
private const val ESTIMATE_CEILING = 0.9
/** How long a closed ring holds before it lights, unless it answers the key. */
private const val HOLD = 1.1

private val StrongEaseOut = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)
private val Ease = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)

/**
 * One small ring over the vault picture's words while a sent spend waits for
 * its Liquid block (iOS `ShrincsStepRing`). It fills on an estimate of the
 * usual wait and never quite closes on its own. When the spend is confirmed
 * it closes and brightens, answers the key's ripple, then turns the found
 * colour and ripples once. Liquid Testnet has the one step, so there is no
 * hand-over to a next ring here.
 */
@Composable
internal fun ShrincsStepRing(
    /** When the spend was sent, in the picture's clock. */
    sentAt: Double?,
    usualWait: Double,
    finished: Boolean,
    /** When the ring answers the key's ripple, in the picture's clock. */
    answerAt: Double?,
    clock: () -> Double,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val appearedAt = remember { clock() }
    // Arriving on a finished spend: it is already closed and lit.
    var closed by remember { mutableStateOf(finished) }
    var lit by remember { mutableStateOf(finished) }
    var estimate by remember { mutableDoubleStateOf(0.0) }
    val ripple = remember { Animatable(0f) }

    // The estimate moves on once a second, and evenly in between, until the ring closes.
    LaunchedEffect(sentAt, usualWait, closed) {
        while (!closed) {
            val elapsed = max(clock() - (sentAt ?: appearedAt), 0.0)
            estimate = ESTIMATE_CEILING * (1 - exp(-elapsed / (max(usualWait, 1.0) * 0.5)))
            delay(1_000)
        }
    }
    LaunchedEffect(finished, answerAt) {
        if (!finished || lit) return@LaunchedEffect
        closed = true
        val closedAt = clock()
        val at = answerAt?.takeIf { it > closedAt - 0.05 } ?: (closedAt + if (reduceMotion) 0.4 else HOLD)
        val wait = at - clock()
        if (wait > 0) delay((wait * 1000).toLong())
        lit = true
        if (!reduceMotion) launch { ripple.animateTo(1f, tween((ShrincsUnfold.RIPPLE_LENGTH * 1000).toInt(), easing = StrongEaseOut)) }
    }

    val fraction by animateFloatAsState(
        targetValue = if (closed) 1f else estimate.toFloat(),
        animationSpec = when {
            reduceMotion -> CashuMotion.reducedFade()
            closed -> tween(450, easing = StrongEaseOut)
            else -> tween(1_000, easing = LinearEasing)
        },
        label = "shrincs-ring-fraction",
    )
    val ink = MaterialTheme.colorScheme.onSurface
    val found = CashuTheme.colors.received
    val arc by animateColorAsState(
        targetValue = when {
            lit -> found
            closed -> ink.copy(alpha = 0.85f)
            else -> ink.copy(alpha = 0.45f)
        },
        animationSpec = if (reduceMotion) CashuMotion.reducedFade() else tween(200, easing = Ease),
        label = "shrincs-ring-colour",
    )
    val track = ink.copy(alpha = 0.18f)

    Canvas(modifier.size(SHRINCS_RING_SIDE).clearAndSetSemantics { }) {
        val stroke = 1.75.dp.toPx()
        val radius = (size.minDimension - stroke) / 2
        val r = ripple.value
        if (r > 0f && r < 1f) {
            drawCircle(found.copy(alpha = 0.6f * (1 - r)), radius = radius * (1 + 2.4f * r), style = androidx.compose.ui.graphics.drawscope.Stroke(1.2.dp.toPx()))
        }
        drawCircle(track, radius = radius, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
        if (fraction > 0.001f) {
            drawArc(
                color = arc,
                startAngle = -90f,
                sweepAngle = 360f * fraction,
                useCenter = false,
                topLeft = androidx.compose.ui.geometry.Offset(stroke / 2, stroke / 2),
                size = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke),
                style = androidx.compose.ui.graphics.drawscope.Stroke(stroke),
            )
        }
    }
}
