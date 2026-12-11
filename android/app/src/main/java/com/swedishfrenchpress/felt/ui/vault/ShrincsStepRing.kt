package com.swedishfrenchpress.felt.ui.vault

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsSendProgress
import com.swedishfrenchpress.felt.ui.theme.CashuMotion
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import kotlinx.coroutines.delay
import kotlin.math.exp
import kotlin.math.max

/** The ring's size, and how far its estimate may fill before the step is done. */
internal val SHRINCS_RING_SIDE = 22.dp
private const val ESTIMATE_CEILING = 0.9
/** How long a closed ring holds before it hands over or lights, unless it answers the key. */
private const val HOLD = 1.1

private val StrongEaseOut = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)
private val Ease = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)

/**
 * One small ring over the vault picture's words while a sent spend goes
 * through its steps (iOS `ShrincsStepRing`): Liquid's blocks and, on
 * mainnet, SideSwap's payout.
 *
 * The ring fills on an estimate of the step's usual wait and never quite
 * closes on its own. When the step is done it closes and brightens. When
 * another step follows, it widens and fades the way the key's ripple does,
 * and a fresh ring comes in where it was. The last one turns the found
 * colour and ripples once. It carries no count: the words under it say where
 * the spend has got.
 */
@Composable
internal fun ShrincsStepRing(
    progress: ShrincsSendProgress,
    /** Through every step: the ring closes, turns the found colour and stays. */
    finished: Boolean,
    /**
     * When the ring answers the key's ripple, in the picture's clock, for the
     * step Liquid's confirmation closes. Other steps hand over a moment after
     * they close.
     */
    answerAt: Double?,
    clock: () -> Double,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    // The step on screen, and when it came.
    var shown by remember { mutableIntStateOf(progress.step) }
    var shownAt by remember { mutableLongStateOf(System.currentTimeMillis()) }
    // When the ring on screen closed, in the picture's clock.
    var closedAt by remember { mutableStateOf<Double?>(null) }
    // Arriving on a finished spend: it is already closed and lit.
    var final by remember { mutableStateOf(finished) }
    // The last ring's ripple, once it lights here (not when it arrives lit).
    var rippling by remember { mutableStateOf(false) }
    val ripple = remember { Animatable(0f) }
    LaunchedEffect(rippling) {
        if (rippling) ripple.animateTo(1f, tween((ShrincsUnfold.RIPPLE_LENGTH * 1000).toInt(), easing = StrongEaseOut))
    }

    // The step on screen is done: the arc meets itself and brightens.
    LaunchedEffect(progress.step) {
        if (progress.step > shown && closedAt == null) closedAt = clock()
    }
    LaunchedEffect(finished) {
        if (finished && !final && closedAt == null) closedAt = clock()
    }
    // Once a closed ring has held, or has answered the key's ripple, the
    // next step's ring takes its place; or the last one lights.
    LaunchedEffect(progress.step, finished, answerAt, closedAt) {
        val closed = closedAt ?: return@LaunchedEffect
        // An answer from before this ring closed belongs to an earlier step.
        val at = answerAt?.takeIf { it > closed - 0.05 } ?: (closed + if (reduceMotion) 0.4 else HOLD)
        val wait = at - clock()
        if (wait > 0) delay((wait * 1000).toLong())
        if (progress.step > shown) {
            shown = progress.step
            shownAt = System.currentTimeMillis()
            closedAt = null
        } else if (finished && !final) {
            final = true
            rippling = !reduceMotion
        }
    }

    AnimatedContent(
        targetState = shown,
        transitionSpec = {
            val handOver = if (reduceMotion) {
                fadeIn(CashuMotion.reducedFade()) togetherWith fadeOut(CashuMotion.reducedFade())
            } else {
                // The widening ring and the fresh one each carry their own timing.
                (fadeIn(tween(300, delayMillis = 120, easing = StrongEaseOut)) + scaleIn(tween(300, delayMillis = 120, easing = StrongEaseOut), initialScale = 0.9f)) togetherWith
                    (fadeOut(tween(400, easing = StrongEaseOut)) + scaleOut(tween(400, easing = StrongEaseOut), targetScale = 1.45f))
            }
            // The ring's box never changes size. With a size animation the
            // box would also clip, and cut the widening ring off square.
            handOver using null
        },
        modifier = modifier.size(SHRINCS_RING_SIDE).clearAndSetSemantics { },
        label = "shrincs-step-ring",
    ) { step ->
        // The ring leaving had closed.
        val leaving = step != shown
        RingFace(
            closed = leaving || closedAt != null || final,
            final = !leaving && final,
            startedAt = progress.stepStartedAt ?: shownAt,
            usualWait = progress.usualWait,
            // Read as it is drawn, so the ripple redraws the ring without rebuilding it.
            ripple = if (leaving) ({ 0f }) else ({ ripple.value }),
            reduceMotion = reduceMotion,
        )
    }
}

@Composable
private fun RingFace(
    closed: Boolean,
    final: Boolean,
    /** When the step began, in milliseconds since the epoch. */
    startedAt: Long,
    usualWait: Double,
    ripple: () -> Float,
    reduceMotion: Boolean,
) {
    var estimate by remember { mutableDoubleStateOf(0.0) }
    // Creeps towards the ceiling over the step's usual wait, quickly at
    // first: on once a second, and evenly in between, until the ring closes.
    LaunchedEffect(startedAt, usualWait, closed) {
        while (!closed) {
            val elapsed = max((System.currentTimeMillis() - startedAt) / 1000.0, 0.0)
            estimate = ESTIMATE_CEILING * (1 - exp(-elapsed / (max(usualWait, 1.0) * 0.5)))
            delay(1_000)
        }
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
            final -> found
            closed -> ink.copy(alpha = 0.85f)
            else -> ink.copy(alpha = 0.45f)
        },
        animationSpec = if (reduceMotion) CashuMotion.reducedFade() else tween(200, easing = Ease),
        label = "shrincs-ring-colour",
    )
    val track = ink.copy(alpha = 0.18f)

    Box(Modifier.size(SHRINCS_RING_SIDE)) {
        Canvas(Modifier.size(SHRINCS_RING_SIDE)) {
            val stroke = 1.75.dp.toPx()
            val radius = (size.minDimension - stroke) / 2
            val ripple = ripple()
            if (ripple > 0f && ripple < 1f) {
                drawCircle(found.copy(alpha = 0.6f * (1 - ripple)), radius = radius * (1 + 2.4f * ripple), style = Stroke(1.2.dp.toPx()))
            }
            drawCircle(track, radius = radius, style = Stroke(stroke))
            if (fraction > 0.001f) {
                drawArc(
                    color = arc,
                    startAngle = -90f,
                    sweepAngle = 360f * fraction,
                    useCenter = false,
                    topLeft = Offset(stroke / 2, stroke / 2),
                    size = Size(size.width - stroke, size.height - stroke),
                    style = Stroke(stroke),
                )
            }
        }
    }
}
