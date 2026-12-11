package com.swedishfrenchpress.felt.ui.vault

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsSendProgress
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsSigningStep
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultState
import com.swedishfrenchpress.felt.ui.theme.CashuMotion
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import com.swedishfrenchpress.felt.ui.theme.withMonoDigits
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Where the spend is, for the picture (iOS `ShrincsVaultPicture.Phase`). */
sealed interface ShrincsPicturePhase {
    data object Resting : ShrincsPicturePhase
    data class Signing(val step: ShrincsSigningStep) : ShrincsPicturePhase
    /** Signed and sent; waiting for its block. */
    data object Sending : ShrincsPicturePhase
    /**
     * In a Liquid block, while SideSwap still sends the bitcoin back
     * (mainnet): the path is lit, the spend is not yet done.
     */
    data object Confirming : ShrincsPicturePhase
    /** Confirmed on Liquid, and on mainnet back in the Bitcoin wallet. */
    data object Confirmed : ShrincsPicturePhase
}

/** What the words under the picture need to know. */
data class ShrincsCaption(
    val network: String,
    val movingIn: Boolean = false,
    val signingMs: Long? = null,
    /** How long a Liquid block usually takes, for the step ring's estimate. */
    val usualWait: Double = 60.0,
    /** Which step a sent spend is on: the ring over the words shows it. Null: Liquid's one block. */
    val progress: ShrincsSendProgress? = null,
    /** Mainnet: a spend goes on through SideSwap back to the Bitcoin wallet. */
    val swapsBack: Boolean = false,
    /**
     * The move's timeline is under the words, telling each step: the words
     * keep only their heading while it is there.
     */
    val timelineBelow: Boolean = false,
)

/** Test tag of the words under the picture: the stage, as a heading and a line. */
const val SHRINCS_STAGE_TAG = "shrincs-stage"
const val SHRINCS_PICTURE_TAG = "shrincs-picture"

private fun clock(): Double = System.nanoTime() / 1e9

/** The largest system text size the picture's two counts follow. */
private const val COUNT_SCALE_CAP = 1.3f

/** When each thing last happened, in [clock] seconds. A mark never set reads as long ago. */
private data class Marks(
    val appeared: Double? = null,
    val switched: Double? = null,
    val blendFrom: Double = 0.0,
    val blendTo: Double = 0.0,
    val signed: Double? = null,
    val found: Double? = null,
    val sending: Double? = null,
    val confirmed: Double? = null,
    val left: Double? = null,
    val leftStateless: Boolean = false,
    val released: Double? = null,
    val releasedLeaf: Int = 0,
    val releasedStateless: Boolean = false,
    val advanced: Double? = null,
    val previousLeaf: Int = 0,
    /** The picture came on screen, under Reduce Motion too. */
    val arrived: Double? = null,
    /** Liquid's confirmation climbs the path in the found colour from here, and ripples from the key when it gets there. */
    val lit: Double? = null,
    val keyRipple: Double? = null,
    /** The spend is done with: the next leaf lights. */
    val finished: Double? = null,
)

private enum class Beat { Folding, Climbing, Matching, Matched }

private data class Snapshot(val phase: ShrincsPicturePhase, val leaf: Int, val stateless: Boolean)

/**
 * The SHRINCS vault's picture, drawn in the vault grid's cells: the key at
 * the top, the stateful comb of one-time leaves on the left and the stateless
 * fallback on the right. Nothing in it is labelled but the two small counts
 * beside the comb: the words under it name what it shows. The twin of iOS
 * `ShrincsVaultPicture`.
 *
 * When a spend is signed the live leaf opens: its 64 chains come out of it
 * and flicker while the signer runs; signed, they show the signature's own
 * digits, fold back into the leaf, and the leaf's hash climbs to the key. One
 * frame clock runs only while something moves. Reduce Motion: fades only.
 */
@Composable
fun ShrincsVaultPicture(
    leaf: Int,
    stateless: Boolean,
    modifier: Modifier = Modifier,
    phase: ShrincsPicturePhase = ShrincsPicturePhase.Resting,
    /** The stage in a heading and a line under the picture; none where the screen has its own title. */
    caption: ShrincsCaption? = null,
    /** Told when the words are ready to say Liquid has confirmed, so the line under the amount can say it with them. */
    onAnswered: (Boolean) -> Unit = {},
) {
    val reduceMotion = rememberReducedMotion()
    val haptics = LocalHapticFeedback.current
    var marks by remember { mutableStateOf(Marks()) }
    var beat by remember { mutableStateOf(Beat.Folding) }
    var movingUntil by remember { mutableDoubleStateOf(0.0) }
    var now by remember { mutableDoubleStateOf(clock()) }
    var previous by remember { mutableStateOf<Snapshot?>(null) }
    // The words wait for the step ring to answer the key's ripple before they say Liquid has confirmed.
    var answered by remember { mutableStateOf(true) }

    val isSigning = phase is ShrincsPicturePhase.Signing
    val step = (phase as? ShrincsPicturePhase.Signing)?.step
    val isGrinding = step == ShrincsSigningStep.Grinding
    val isFound = step?.isFound == true
    val timeline = if (stateless) ShrincsUnfold.fallbackTimeline(reduceMotion) else ShrincsUnfold.timeline(leaf, reduceMotion)

    fun run(seconds: Double) {
        movingUntil = max(movingUntil, clock() + seconds)
    }

    fun blend(at: Double, m: Marks): Double {
        val switched = m.switched ?: return m.blendTo
        val t = at - switched
        val u = if (reduceMotion) (t / 0.2).coerceIn(0.0, 1.0) else ShrincsUnfold.quickOut(t / 0.28)
        return m.blendFrom + (m.blendTo - m.blendFrom) * u
    }

    // What happened when: set as the phase, the leaf or the branch changes.
    val current = Snapshot(phase, leaf, stateless)
    LaunchedEffect(current) {
        val old = previous
        previous = current
        val t = clock()
        if (old == null) {
            val b = if (stateless) 1.0 else 0.0
            marks = Marks(appeared = if (reduceMotion) null else t, arrived = t, blendFrom = b, blendTo = b)
            beat = if (isFound || phase == ShrincsPicturePhase.Sending || phase == ShrincsPicturePhase.Confirming ||
                phase == ShrincsPicturePhase.Confirmed
            ) {
                Beat.Matched
            } else {
                Beat.Folding
            }
            if (!reduceMotion) run(0.6)
            return@LaunchedEffect
        }
        var m = marks
        if (old.stateless != stateless) {
            m = m.copy(blendFrom = blend(t, m), blendTo = if (stateless) 1.0 else 0.0, switched = t)
            run(0.4)
        }
        val was = old.phase
        when {
            was == ShrincsPicturePhase.Resting && phase is ShrincsPicturePhase.Signing -> {
                m = m.copy(signed = t, left = null, found = if (phase.step.isFound) t else null)
                beat = Beat.Folding
                run(if (phase.step.isFound) timeline.end + 0.5 else 0.7)
            }
            was is ShrincsPicturePhase.Signing && phase is ShrincsPicturePhase.Signing && !was.step.isFound && phase.step.isFound -> {
                m = m.copy(found = t)
                run(timeline.end + 0.5)
            }
            was is ShrincsPicturePhase.Signing && phase == ShrincsPicturePhase.Sending -> {
                m = m.copy(sending = t)
                run(0.5)
            }
            was == ShrincsPicturePhase.Sending && (phase == ShrincsPicturePhase.Confirmed || phase == ShrincsPicturePhase.Confirming) -> {
                // Liquid has it: its light climbs the path, after any climb under way.
                val anchor = m.sending ?: m.arrived ?: t
                val start = if (reduceMotion) t else anchor + ShrincsUnfold.litStart(t - anchor)
                val ripple = if (reduceMotion) start else start + ShrincsUnfold.PULSE_CLIMB
                m = m.copy(
                    confirmed = t,
                    lit = start,
                    keyRipple = ripple,
                    finished = if (phase == ShrincsPicturePhase.Confirmed) ripple + ShrincsUnfold.RING_ANSWER else m.finished,
                )
                beat = Beat.Matched
                answered = false
                run(ripple - t + ShrincsUnfold.RIPPLE_LENGTH + 0.1)
            }
            was == ShrincsPicturePhase.Confirming && phase == ShrincsPicturePhase.Confirmed -> {
                // Back in the Bitcoin wallet: the path is already lit.
                m = m.copy(finished = t)
                run(0.6)
            }
            phase == ShrincsPicturePhase.Confirmed && was != ShrincsPicturePhase.Confirmed -> {
                m = m.copy(confirmed = t, finished = t)
                beat = Beat.Matched
                run(0.6)
            }
            was is ShrincsPicturePhase.Signing && phase == ShrincsPicturePhase.Resting -> {
                m = m.copy(left = t, leftStateless = old.stateless, found = null)
                run(0.4)
            }
            (was == ShrincsPicturePhase.Sending || was == ShrincsPicturePhase.Confirming || was == ShrincsPicturePhase.Confirmed) &&
                phase == ShrincsPicturePhase.Resting -> {
                m = m.copy(released = t, releasedLeaf = old.leaf, releasedStateless = old.stateless)
                run(0.5)
            }
        }
        if (phase == ShrincsPicturePhase.Resting && leaf == old.leaf + 1 && !reduceMotion) {
            m = m.copy(advanced = t, previousLeaf = old.leaf)
            run(0.5)
        }
        marks = m
    }

    // The words follow the drawing's beats, and the one haptic lands as the key turns.
    LaunchedEffect(marks.found) {
        val found = marks.found ?: return@LaunchedEffect
        for ((next, at) in listOf(Beat.Climbing to timeline.climbStart, Beat.Matching to timeline.pairStart, Beat.Matched to timeline.keyBloom)) {
            val wait = at - (clock() - found)
            if (wait > 0) delay((wait * 1000).toLong())
            beat = next
        }
        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
    }

    // While the spend waits, the clock runs for each climb of the light and rests between them.
    val anchor = marks.sending ?: marks.arrived
    // When Liquid's climb began, in the light's clock. A picture arriving on a
    // spend already in a block finds it lit, and the slower climbs start at once.
    val litOffset = anchor?.let { a -> marks.lit?.minus(a) ?: if (phase == ShrincsPicturePhase.Confirming) -ShrincsUnfold.PULSE_EVERY_LATER else null }
    val waiting = phase == ShrincsPicturePhase.Sending || phase == ShrincsPicturePhase.Confirming
    LaunchedEffect(waiting, marks.lit, anchor) {
        if (reduceMotion || !waiting || anchor == null) return@LaunchedEffect
        while (true) {
            val t = clock() - anchor
            ShrincsUnfold.pulse(t, litOffset)?.let { light -> run((1 - light.along) * ShrincsUnfold.PULSE_CLIMB + 0.05) }
            val next = ShrincsUnfold.nextPulse(t + 0.01, litOffset)
            delay(((next - t) * 1000).toLong().coerceAtLeast(50))
            run(ShrincsUnfold.PULSE_CLIMB + 0.05)
        }
    }
    // The words say Liquid has confirmed once the step ring has answered the key.
    LaunchedEffect(marks.keyRipple) {
        val ripple = marks.keyRipple ?: return@LaunchedEffect
        val wait = ripple + ShrincsUnfold.RING_ANSWER - clock()
        if (wait > 0) delay((wait * 1000).toLong())
        answered = true
        run(0.6)
    }
    LaunchedEffect(answered) { onAnswered(answered) }

    // One clock: every frame while something moves, at the flicker's rate while the signer runs.
    // While a sent spend waits only the light moves: 60 a second is plenty for
    // it, for minutes at a time, on a 90 or 120 Hz screen.
    val moving = movingUntil > now
    LaunchedEffect(moving, isGrinding, movingUntil, waiting) {
        while (true) {
            if (movingUntil > clock()) {
                withFrameNanos {
                    val t = clock()
                    if (!waiting || t - now >= 1.0 / 60 - 0.002) now = t
                }
            } else if (isGrinding) {
                now = clock()
                delay((ShrincsUnfold.flickerInterval(reduceMotion) * 1000).toLong())
            } else {
                now = clock()
                break
            }
        }
    }

    val ink = MaterialTheme.colorScheme.onSurface
    val faint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    val found = CashuTheme.colors.received
    val measurer = rememberTextMeasurer()
    // The two counts are part of the drawing, not text to grow: they follow
    // the system text size only up to [COUNT_SCALE_CAP], as on the iPhone.
    // Measured at a capped text scale, which also follows Android's
    // non-linear scaling of large text.
    val density = LocalDensity.current
    val countDensity = remember(density) { Density(density.density, fontScale = min(density.fontScale, COUNT_SCALE_CAP)) }
    val countStyle = MaterialTheme.typography.labelSmall.withMonoDigits().copy(color = faint)
    // Laid out once per leaf, not on every frame the picture draws.
    val countWindow = ShrincsUnfold.window(leaf)
    val aboveText = if (countWindow.start == 2) "1" else "1–${countWindow.start - 1}"
    val belowText = "…${ShrincsVaultState.MAX_STATEFUL_LEAVES}"
    val countLayouts = remember(aboveText, belowText, countStyle, countDensity, measurer) {
        listOf(aboveText, belowText).associateWith { measurer.measure(it, countStyle, density = countDensity) }
    }
    val height = if (caption == null) ShrincsUnfold.TREE_HEIGHT else ShrincsUnfold.HEIGHT
    val summary = summary(leaf, stateless, phase)

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Canvas(
            modifier = Modifier
                .widthIn(max = ShrincsUnfold.WIDTH.dp)
                .fillMaxWidth()
                .aspectRatio(ShrincsUnfold.WIDTH / height)
                .testTag(SHRINCS_PICTURE_TAG)
                .clearAndSetSemantics { contentDescription = summary },
        ) {
            val scale = size.width / ShrincsUnfold.WIDTH
            withTransform({ scale(scale, scale, pivot = Offset.Zero) }) {
                drawPicture(
                    PictureInput(
                        now = now,
                        marks = marks,
                        leaf = leaf,
                        stateless = stateless,
                        phase = phase,
                        timeline = timeline,
                        still = reduceMotion,
                        ink = ink,
                        found = found,
                        blend = blend(now, marks),
                        anchor = anchor,
                        litOffset = litOffset,
                        // Text at its own size, unscaled, anchored where the drawing says.
                        number = { text, at, trailing, alpha ->
                            if (alpha > 0.003f) {
                                val layout = countLayouts[text] ?: measurer.measure(text, countStyle, density = countDensity)
                                withTransform({ scale(1f / scale, 1f / scale, pivot = at) }) {
                                    val x = if (trailing) at.x - layout.size.width else at.x
                                    drawText(layout, topLeft = Offset(x, at.y - layout.size.height / 2f), alpha = alpha)
                                }
                            }
                        },
                    ),
                )
            }
        }
        if (caption != null) {
            Box {
                ShrincsWords(
                    stage = stageOf(phase, beat, answered, caption),
                    caption = caption,
                    leaf = leaf,
                    stateless = stateless,
                    reduceMotion = reduceMotion,
                )
                // The ring stands over the heading, in the band the chains came
                // out into, which is empty once a spend is sent: nothing moves for it.
                val shows = phase == ShrincsPicturePhase.Sending || phase == ShrincsPicturePhase.Confirming ||
                    phase == ShrincsPicturePhase.Confirmed
                androidx.compose.animation.AnimatedVisibility(
                    visible = shows,
                    // In from its leading edge, on the strong ease-out, as on the iPhone.
                    enter = androidx.compose.animation.fadeIn(if (reduceMotion) CashuMotion.reducedFade() else androidx.compose.animation.core.tween(300, easing = androidx.compose.animation.core.CubicBezierEasing(0.23f, 1f, 0.32f, 1f))) +
                        (if (reduceMotion) androidx.compose.animation.EnterTransition.None else androidx.compose.animation.scaleIn(
                            animationSpec = androidx.compose.animation.core.tween(300, easing = androidx.compose.animation.core.CubicBezierEasing(0.23f, 1f, 0.32f, 1f)),
                            initialScale = 0.94f,
                            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f),
                        )),
                    exit = androidx.compose.animation.fadeOut(if (reduceMotion) CashuMotion.reducedFade() else CashuMotion.crossFade()),
                    modifier = Modifier.align(Alignment.TopStart).offset(y = -(SHRINCS_RING_SIDE + 12.dp)),
                ) {
                    ShrincsStepRing(
                        progress = ringProgress(caption, phase, marks),
                        finished = phase == ShrincsPicturePhase.Confirmed,
                        answerAt = marks.keyRipple?.plus(ShrincsUnfold.RING_ANSWER),
                        clock = ::clock,
                        reduceMotion = reduceMotion,
                    )
                }
            }
        }
    }
}

private data class PictureInput(
    val now: Double,
    val marks: Marks,
    val leaf: Int,
    val stateless: Boolean,
    val phase: ShrincsPicturePhase,
    val timeline: ShrincsUnfold.Timeline,
    val still: Boolean,
    val ink: Color,
    val found: Color,
    val blend: Double,
    /** When the waiting light's clock started: the spend was sent, or the picture arrived on one already sent. */
    val anchor: Double?,
    /** When Liquid's climb began, in the light's clock; null until Liquid has the spend. */
    val litOffset: Double?,
    /** Draws one of the two small counts beside the comb: text, where, trailing-anchored, alpha. */
    val number: DrawScope.(String, Offset, Boolean, Float) -> Unit,
)

private fun clamp(x: Double) = x.coerceIn(0.0, 1.0)
private fun mix(a: Double, b: Double, u: Double) = a + (b - a) * u
private fun between(a: Offset, b: Offset, u: Double) = Offset(a.x + (b.x - a.x) * u.toFloat(), a.y + (b.y - a.y) * u.toFloat())

/** The drawing, in the picture's own 345 by 200 space. */
private fun DrawScope.drawPicture(p: PictureInput) {
    val g = ShrincsUnfold
    val still = p.still
    val m = p.marks
    fun since(mark: Double?) = if (mark == null) Double.POSITIVE_INFINITY else p.now - mark
    fun fade(t: Double, length: Double, curve: (Double) -> Double = g::quickOut) = if (still) clamp(t / 0.2) else curve(t / length)
    fun travel(t: Double, length: Double) = if (still) (if (t >= 0) 1.0 else 0.0) else g.quickOut(t / length)

    fun cell(center: Offset, side: Float, color: Color) {
        if (side <= 0.2f || color.alpha <= 0.003f) return
        drawRoundRect(
            color = color,
            topLeft = Offset(center.x - side / 2, center.y - side / 2),
            size = Size(side, side),
            cornerRadius = CornerRadius(side * 0.28f),
        )
    }
    fun fill(center: Offset, side: Float, alpha: Double) {
        if (alpha > 0.003) cell(center, side, p.ink.copy(alpha = min(alpha, 1.0).toFloat()))
    }
    fun outline(center: Offset, side: Float, alpha: Double) {
        if (alpha <= 0.003) return
        val s = side - 1.1f
        drawRoundRect(
            color = p.ink.copy(alpha = min(alpha, 1.0).toFloat()),
            topLeft = Offset(center.x - s / 2, center.y - s / 2),
            size = Size(s, s),
            cornerRadius = CornerRadius(s * 0.28f),
            style = Stroke(width = 1.1f),
        )
    }
    /** A cell turning from the ink to the found colour, a little larger. */
    fun turn(center: Offset, side: Float, alpha: Double, u: Double, grow: Double = 0.22) {
        if (u < 1) fill(center, side, alpha * (1 - u))
        if (u <= 0.003) return
        val grown = side * (1 + grow * (if (still) 1.0 else u)).toFloat()
        cell(center, grown, p.found.copy(alpha = min(u, 1.0).toFloat()))
    }
    /** A connector: faint when its branch is not in use, the found colour taking it over by [green]. */
    fun wire(points: List<Offset>, weight: Double, green: Double = 0.0, alpha: Double = 1.0, upTo: Double = 1.0) {
        val strength = (0.13 + 0.42 * weight) * alpha
        if (strength <= 0.004 || upTo <= 0.001 || points.isEmpty()) return
        var path = Path().apply {
            moveTo(points[0].x, points[0].y)
            points.drop(1).forEach { lineTo(it.x, it.y) }
        }
        if (upTo < 1) {
            val measure = PathMeasure().apply { setPath(path, false) }
            path = Path().also { measure.getSegment(0f, measure.length * upTo.toFloat(), it, true) }
        }
        val stroke = Stroke(width = (0.75 + 0.45 * weight).toFloat(), join = StrokeJoin.Round)
        if (green < 1) drawPath(path, p.ink.copy(alpha = (strength * (1 - green)).toFloat()), style = stroke)
        if (green > 0.003) drawPath(path, p.found.copy(alpha = (strength * green).toFloat()), style = stroke)
    }

    val signing = p.phase is ShrincsPicturePhase.Signing
    val stepValue = (p.phase as? ShrincsPicturePhase.Signing)?.step
    val isFound = stepValue?.isFound == true
    val isGrinding = stepValue == ShrincsSigningStep.Grinding
    // In a Liquid block: the path is lit from here on.
    val confirmed = p.phase == ShrincsPicturePhase.Confirmed || p.phase == ShrincsPicturePhase.Confirming
    val sending = p.phase == ShrincsPicturePhase.Sending
    val revealed = isFound || sending
    val s = since(m.found)
    val timeline = p.timeline
    val digits = (stepValue as? ShrincsSigningStep.Found)?.chainSteps?.takeIf { it.size == g.CHAIN_COUNT }
    val leaf = p.leaf
    val stateless = p.stateless
    val exhausted = leaf > ShrincsVaultState.MAX_STATEFUL_LEAVES

    val enter = fade(since(m.appeared), 0.28)
    val fallbackShare = p.blend
    val statefulShare = 1 - fallbackShare

    // The iPhone's own check lights the path while it signs and lets go as it
    // is sent; Liquid's confirmation lights it to stay.
    // Liquid's light climbs the path in the found colour, and the cells turn as
    // it reaches them; the wires take it over once it is up.
    val litU = if (confirmed) (if (still) clamp(since(m.lit) / 0.2) else g.climbCurve(since(m.lit) / g.PULSE_CLIMB)) else 0.0
    val confirm = if (confirmed && litU >= 1) 1.0 else 0.0
    val relax = if (sending) fade(since(m.sending), 0.3, g::glide) else if (confirmed) 1.0 else 0.0
    val release = if (p.phase == ShrincsPicturePhase.Resting) 1 - fade(since(m.released), 0.3, g::glide) else 0.0
    val pathGreen = max(confirm, release)
    val greenFallback = if (confirmed) stateless else m.releasedStateless
    val greenLeaf = if (confirmed) leaf else m.releasedLeaf
    val statefulGreen = if (greenFallback) 0.0 else pathGreen
    val fallbackGreen = if (greenFallback) pathGreen else 0.0
    val local = if (revealed) 1 - relax else 0.0
    val leafLocal = if (revealed && !stateless) local * fade(s - timeline.leafTurn, g.TURN_LENGTH) else 0.0
    val statefulLocal = if (revealed && !stateless) local * fade(s - timeline.rootTurn, g.TURN_LENGTH) else 0.0
    val fallbackLocal = if (revealed && stateless) local * fade(s - timeline.rootTurn, g.TURN_LENGTH) else 0.0
    val keyLocal = if (revealed) local * fade(s - timeline.keyBloom, 0.26) else 0.0
    val pairSpan = max(timeline.pairEnd - timeline.pairStart, 0.01)
    val pairBump = if (isFound && !still) g.lift((s - timeline.pairStart) / pairSpan) else 0.0

    // The comb's window, sliding one leaf when a spend moves it on.
    val window = g.window(leaf)
    val advance = since(m.advanced)
    val advancing = !still && p.phase == ShrincsPicturePhase.Resting && advance >= 0 && advance < 0.42
    val leafU = if (advancing) 1 - (1 - clamp(advance / 0.36)).pow(3) else 1.0
    val previous = m.previousLeaf
    val start = if (advancing) mix(g.window(previous).start.toDouble(), window.start.toDouble(), leafU) else window.start.toDouble()
    val reach = if (exhausted) 0.0 else if (advancing) previous + leafU else leaf.toDouble()
    fun live(n: Int) = if (advancing) (if (n == leaf) leafU else if (n == previous) 1 - leafU else 0.0) else (if (n == leaf) 1.0 else 0.0)
    fun spent(n: Int) = if (n < leaf) (if (advancing && n == previous) leafU else 1.0) else 0.0
    fun edge(slot: Double) = clamp(slot + 1) * clamp(g.VISIBLE_LEAVES - slot)
    val liveSlot = window.liveSlot ?: 0
    val liveLeaf = g.leaf(liveSlot.toFloat())

    // The signed path, the light that climbs it while the spend waits, and
    // the glint it gives each cell it passes.
    val signedPath = g.signedPath(liveSlot, stateless)
    val rootShare = g.rootShare(liveSlot, stateless)
    // A climb under way when Liquid confirms finishes before Liquid's own
    // starts; on mainnet the slower climbs go on while SideSwap works.
    val finishingClimb = p.phase == ShrincsPicturePhase.Confirmed && m.lit != null && p.now < m.lit
    val lightOn = sending || p.phase == ShrincsPicturePhase.Confirming || finishingClimb
    val light = if (!still && lightOn && p.anchor != null) g.pulse(p.now - p.anchor, p.litOffset) else null
    val climbing = confirmed && !still && litU > 0 && litU < 1
    fun reached(share: Double) = if (confirmed) clamp((litU - share) / 0.06) else 0.0
    fun glint(share: Double): Double {
        var gl = 0.0
        if (light != null) gl = max(0.0, 1 - abs(light.head - share) / 0.1) * sin(PI * light.along)
        if (climbing) gl = max(gl, max(0.0, 1 - abs(litU - share) / 0.1))
        return gl
    }
    val leafGlint = glint(0.0)
    val rootGlint = glint(rootShare)
    val keyGlint = glint(1.0)
    fun along(from: Double, to: Double): Path {
        val whole = Path().apply {
            moveTo(signedPath[0].x, signedPath[0].y)
            signedPath.drop(1).forEach { lineTo(it.x, it.y) }
        }
        if (from <= 0 && to >= 1) return whole
        val measure = PathMeasure().apply { setPath(whole, false) }
        return Path().also { measure.getSegment(measure.length * from.toFloat(), measure.length * to.toFloat(), it, true) }
    }

    // Connectors, under everything.
    wire(listOf(Offset(g.key.x, g.key.y + 6.5f), g.tee), 1.0, pathGreen, enter)
    wire(listOf(g.tee, Offset(g.statefulRoot.x, g.tee.y), Offset(g.statefulRoot.x, g.statefulRoot.y - 6.5f)), statefulShare, statefulGreen, enter)
    wire(listOf(g.tee, Offset(g.fallbackRoot.x, g.tee.y), Offset(g.fallbackRoot.x, g.fallbackRoot.y - 6.5f)), fallbackShare, fallbackGreen, enter)
    wire(listOf(Offset(g.statefulRoot.x, g.statefulRoot.y + 6f), g.fork(0f)), if (exhausted) 0.0 else statefulShare, statefulGreen, enter)
    wire(listOf(Offset(g.fallbackRoot.x, g.fallbackRoot.y + 6f), Offset(g.fallbackRoot.x, g.fallbackRoot.y + 15f)), fallbackShare, fallbackGreen, enter)

    data class Shown(val n: Int, val slot: Double, val alpha: Double)
    val leaves = mutableListOf<Shown>()
    val first = kotlin.math.floor(start).toInt()
    for (n in first..(first + g.VISIBLE_LEAVES)) {
        if (n < 1 || n > ShrincsVaultState.MAX_STATEFUL_LEAVES) continue
        val slot = n - start
        val alpha = edge(slot) * fade(since(m.appeared) - clamp(slot / 5) * 0.11, 0.2)
        if (alpha <= 0.003) continue
        leaves += Shown(n, slot, alpha)
        if (n < ShrincsVaultState.MAX_STATEFUL_LEAVES && slot + 1 < g.VISIBLE_LEAVES) {
            wire(
                listOf(g.fork(slot.toFloat()), g.fork((slot + 1).toFloat())),
                clamp(reach - n) * statefulShare,
                if (n < greenLeaf) statefulGreen else 0.0,
                min(alpha, edge(slot + 1)),
            )
        }
        val at = g.leaf(slot.toFloat())
        wire(listOf(g.fork(slot.toFloat()), Offset(at.x, at.y - 4.5f)), live(n) * statefulShare, if (n == greenLeaf) statefulGreen else 0.0, alpha)
    }

    // While it signs, the leaf's chains hang from it.
    val out = since(m.signed)
    val back = since(m.left)
    val leaving = p.phase == ShrincsPicturePhase.Resting && back >= 0 && back < 0.24 && !m.leftStateless
    if (!stateless && (signing || leaving)) {
        val gone = if (leaving) fade(back, 0.18) else if (revealed) fade(s - timeline.foldStart, g.FOLD_LENGTH) else 0.0
        val drawn = if (leaving) 1.0 else travel(out - 0.04, 0.26)
        if (gone < 1 && drawn > 0.001) {
            val top = Offset(liveLeaf.x, liveLeaf.y + 6.5f)
            val bottom = Offset(liveLeaf.x, g.CHAIN_TOP - 4f)
            drawLine(p.ink.copy(alpha = (0.55 * (1 - gone)).toFloat()), top, between(top, bottom, drawn), strokeWidth = 1.2f)
        }
    }

    // The key and the two branch roots, each glinting as a light passes.
    turn(g.key, g.KEY_SIDE * (1 + 0.18 * keyGlint).toFloat(), enter, maxOf(keyLocal, pathGreen, reached(1.0)), grow = 0.28)
    val statefulBump = if (stateless) pairBump else 0.0
    val fallbackBump = if (stateless) 0.0 else pairBump
    val statefulGlint = if (stateless) 0.0 else rootGlint
    val fallbackGlint = if (stateless) rootGlint else 0.0
    turn(
        g.statefulRoot, (g.ROOT_SIDE + (1.6 * statefulBump).toFloat()) * (1 + 0.18 * statefulGlint).toFloat(),
        clamp(0.2 + 0.65 * statefulShare + 0.5 * statefulBump + 0.5 * statefulGlint) * enter,
        maxOf(statefulLocal, statefulGreen, if (stateless) 0.0 else reached(rootShare)),
    )
    turn(
        g.fallbackRoot, (g.ROOT_SIDE + (1.6 * fallbackBump).toFloat()) * (1 + 0.18 * fallbackGlint).toFloat(),
        clamp(0.2 + 0.65 * fallbackShare + 0.5 * fallbackBump + 0.5 * fallbackGlint) * enter,
        maxOf(fallbackLocal, fallbackGreen, if (stateless) reached(0.0) else 0.0),
    )

    // Liquid's light, part way up; and the key's ripple as it arrives.
    if (confirmed && litU > 0.001 && litU < 1) {
        val run = if (still) along(0.0, 1.0) else along(0.0, litU)
        drawPath(run, p.found.copy(alpha = (0.55 * enter * (if (still) litU else 1.0)).toFloat()), style = Stroke(width = 1.2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
    val rippled = since(m.keyRipple)
    if (!still && rippled >= 0 && rippled < g.RIPPLE_LENGTH) {
        val u = g.quickOut(rippled / g.RIPPLE_LENGTH)
        val side = g.KEY_SIDE * (1 + 2.4 * u).toFloat()
        drawRoundRect(
            color = p.found.copy(alpha = (0.6 * (1 - u) * enter).toFloat()),
            topLeft = Offset(g.key.x - side / 2, g.key.y - side / 2),
            size = Size(side, side),
            cornerRadius = CornerRadius(side * 0.28f),
            style = Stroke(width = 1.2f),
        )
    }

    // The waiting light: a head and a tail, each piece longer and fainter.
    // Once Liquid has the spend it climbs paler, over the lit path.
    if (light != null) {
        val rise = sin(PI * light.along) * enter * (if (light.later) 0.75 else 1.0)
        for ((length, alpha) in g.pulseTail) {
            val from = max(light.head - length, 0.0)
            if (light.head - from <= 0.002) continue
            drawPath(along(from, light.head), p.ink.copy(alpha = (alpha * rise).toFloat()), style = Stroke(width = 1.6f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }

    // The comb, and the two counts that say what is out of view.
    if (window.hasAbove) {
        val fresh = if (advancing && !g.window(previous).hasAbove) leafU else 1.0
        val text = if (window.start == 2) "1" else "1–${window.start - 1}"
        p.number(this, text, Offset(g.statefulRoot.x - 7f, g.statefulRoot.y + 9f), true, (enter * fresh).toFloat())
    }
    if (window.hasBelow) {
        val last = g.fork((g.VISIBLE_LEAVES - 1).toFloat())
        p.number(this, "…${ShrincsVaultState.MAX_STATEFUL_LEAVES}", Offset(last.x + 8f, last.y + 10f), false, enter.toFloat())
    }
    for ((n, slot, alpha) in leaves) {
        val at = g.leaf(slot.toFloat())
        val current = live(n)
        val used = spent(n)
        val ahead = max(0.0, 1 - current - used)
        val green = maxOf(if (n == leaf) leafLocal else 0.0, if (n == greenLeaf) statefulGreen else 0.0, if (n == leaf && !stateless) reached(0.0) else 0.0)
        val side = mix(g.LEAF_SIDE.toDouble(), g.LIVE_LEAF_SIDE.toDouble(), statefulShare).toFloat() *
            (if (n == leaf && !stateless) 1 + 0.18 * leafGlint else 1.0).toFloat()
        // Done with: the leaf that signs next lights, as the words name it.
        val next = if (p.phase == ShrincsPicturePhase.Confirmed && n == leaf + 1 && !stateless) fade(since(m.finished) - 0.2, 0.3) else 0.0
        if (ahead > 0.003) fill(at, g.LEAF_SIDE, mix(0.13 + 0.1 * statefulShare, 0.9, next) * ahead * alpha * (1 - green))
        if (used > 0.003) outline(at, g.LEAF_SIDE, 0.28 * used * alpha * (1 - green))
        if (current > 0.003) fill(at, side, mix(0.13, 1.0, statefulShare) * current * alpha * (1 - green))
        if (green > 0.003) {
            val grown = side * (1 + 0.24 * (if (still) 1.0 else green)).toFloat()
            cell(at, grown, p.found.copy(alpha = (green * alpha).toFloat()))
        }
    }

    // The fallback's block: two signing layers over five FORS trees.
    val blockLit = if (isGrinding && stateless) g.flicker(p.now, g.fallback.size, 6, still) else emptySet()
    g.fallback.forEachIndexed { index, c ->
        val arrive = fade(since(m.appeared) - index * 0.008, 0.2)
        val isLayer = c.part != ShrincsUnfold.FallbackPart.Trees
        var alpha = mix(
            if (isLayer) 0.18 else if (c.isTreeRoot) 0.24 else 0.13,
            if (isLayer) 0.56 else if (c.isTreeRoot) 0.92 else 0.34,
            fallbackShare,
        )
        var side = g.FALLBACK_SIDE
        if (stateless && revealed) {
            val t = s - g.fallbackSettle(c.part) - c.order * 0.016
            alpha = mix(alpha, min(1.0, alpha + 0.34), fade(t, 0.24) * (1 - relax))
            if (!still) side += (1.3 * g.lift(t / 0.42)).toFloat()
        }
        if (index in blockLit) alpha = 1.0
        if (c.isTreeRoot && fallbackGreen > 0.003) turn(c.center, side, alpha * arrive, fallbackGreen, grow = 0.25)
        else fill(c.center, side, alpha * arrive)
    }

    // The 64 chains.
    var presence = 0.0
    if (!stateless && signing) presence = 1.0
    else if (!stateless && sending) presence = 1 - fade(since(m.sending), 0.3, g::glide)
    else if (leaving) presence = 1 - fade(back, 0.18)
    if (presence > 0.003) {
        val waiting = (signing && !isFound) || leaving
        val lit = if (isGrinding) g.flicker(p.now, g.CHAIN_COUNT, 12, still) else emptySet()
        val far = (0 until g.CHAIN_COUNT).maxOf {
            hypot((g.chain(it).x - liveLeaf.x).toDouble(), (g.chain(it).y - liveLeaf.y).toDouble())
        }
        for (index in 0 until g.CHAIN_COUNT) {
            val home = g.chain(index)
            if (waiting) {
                // Out of the leaf, nearest first; back into it when the spend is stopped.
                val lag = hypot((home.x - liveLeaf.x).toDouble(), (home.y - liveLeaf.y).toDouble()) / far * g.UNFOLD_STAGGER
                val u = if (leaving) 1 - travel(back, 0.2) else travel(out - lag, g.UNFOLD_LENGTH)
                val at = if (still) home else between(liveLeaf, home, u)
                val side = if (still) g.CHAIN_SIDE else g.CHAIN_SIDE * (0.2 + 0.8 * u).toFloat()
                var alpha = 0.28 * (if (still) (if (leaving) 1.0 else fade(out, 0.24)) else clamp(u * 4))
                if (index in lit && u > 0.92) alpha = 1.0
                fill(at, side, alpha * presence)
                continue
            }
            // Signed: each chain shows its digit, then folds into the leaf, leaving a faint print.
            val column = (index % g.CHAIN_COLUMNS).toDouble() / (g.CHAIN_COLUMNS - 1)
            val fold = fade(s - timeline.foldStart - column * g.FOLD_STAGGER, g.FOLD_LENGTH)
            if (fold > 0.003) fill(home, g.CHAIN_SIDE, 0.14 * clamp(fold * 3) * presence)
            if (fold >= 0.995 || digits == null) continue
            val digit = digits[index].coerceIn(0, g.digitInk.size - 1)
            val alpha = mix(0.28, g.digitInk[digit].toDouble(), fade(s - index * 0.004, 0.2))
            if (still) fill(home, g.CHAIN_SIDE, alpha * (1 - fold))
            else fill(between(home, liveLeaf, fold), g.CHAIN_SIDE * (1 - 0.95 * fold).toFloat(), alpha)
        }
    }

    // What travels: the leaf's hash, and the hash that joins it.
    if (isFound && !still) {
        fun hash(at: Offset) = cell(at, 8f, p.found)
        val progress = (s - timeline.pairStart) / pairSpan
        val eased = g.glide(progress)
        fun joiner(at: Offset) = fill(at, (5.5 * (if (progress > 0.8) mix(1.0, 0.4, (progress - 0.8) / 0.2) else 1.0)).toFloat(), 0.62 * clamp(progress * 5))
        if (!stateless && s >= timeline.climbStart && s < timeline.pairStart) {
            val climbed = (s - timeline.climbStart) / max(timeline.climbEnd - timeline.climbStart, 0.01)
            hash(g.point(g.climb(liveSlot), g.glide(climbed)))
        } else if (progress >= 0 && progress < 1) {
            joiner(g.point(if (stateless) g.statefulRun else g.fallbackRun, eased))
            hash(g.point(if (stateless) g.fallbackRun else g.statefulRun, eased))
        }
    }
}

// region The words under the picture

private enum class Stage {
    Resting, Signing, Found, Matched, Sending,
    /** Mainnet: in a Liquid block, SideSwap waits for the rest. */
    Confirming,
    /** Mainnet: SideSwap is sending the bitcoin. */
    PayingOut,
    Confirmed,
}

/** The stage the words say: a sent spend on mainnet goes on through SideSwap's steps. */
private fun stageOf(phase: ShrincsPicturePhase, beat: Beat, answered: Boolean, caption: ShrincsCaption): Stage {
    val stage = when (phase) {
        ShrincsPicturePhase.Resting -> Stage.Resting
        is ShrincsPicturePhase.Signing -> if (phase.step.isFound) (if (beat == Beat.Matched) Stage.Matched else Stage.Found) else Stage.Signing
        ShrincsPicturePhase.Sending -> Stage.Sending
        // Liquid's confirmation is said once the ring has answered the key.
        ShrincsPicturePhase.Confirming -> if (answered) Stage.Confirming else Stage.Sending
        ShrincsPicturePhase.Confirmed -> if (answered) Stage.Confirmed else Stage.Sending
    }
    val progress = caption.progress
    if (stage != Stage.Sending && stage != Stage.Confirming || !caption.swapsBack || progress == null) return stage
    if (!answered && (phase == ShrincsPicturePhase.Confirming || phase == ShrincsPicturePhase.Confirmed)) return Stage.Sending
    if (progress.isPayingOut) return Stage.PayingOut
    return if (stage == Stage.Confirming || progress.step > 0) Stage.Confirming else Stage.Sending
}

/**
 * The step ring's steps. On mainnet the first is done the moment Liquid
 * confirms, whether or not SideSwap has said so yet.
 */
private fun ringProgress(caption: ShrincsCaption, phase: ShrincsPicturePhase, marks: Marks): ShrincsSendProgress {
    val progress = caption.progress ?: ShrincsSendProgress(usualWait = caption.usualWait)
    if (caption.swapsBack && (phase == ShrincsPicturePhase.Confirming || phase == ShrincsPicturePhase.Confirmed) && progress.step == 0) {
        // The key's ripple, from the picture's clock to the wall's.
        val ripple = marks.keyRipple?.let { System.currentTimeMillis() - ((clock() - it) * 1000).toLong() }
        return progress.copy(
            swap = true,
            count = maxOf(progress.count, 3),
            step = 1,
            stepStartedAt = ripple,
            usualWait = ShrincsSendProgress.USUAL_BLOCK_WAIT,
        )
    }
    return progress
}

private fun heading(stage: Stage, caption: ShrincsCaption): String = when (stage) {
    Stage.Resting -> if (caption.movingIn) "Moving in" else "Protected"
    Stage.Signing -> "Signing"
    Stage.Found -> "Found it"
    Stage.Matched -> "Matched key"
    Stage.Sending -> "Sending"
    Stage.Confirming -> "Confirming on ${caption.network}"
    Stage.PayingOut -> "Moving to Bitcoin"
    Stage.Confirmed -> if (caption.swapsBack) "Back in your wallet" else "Confirmed"
}

private fun line(stage: Stage, caption: ShrincsCaption, leaf: Int, stateless: Boolean): String {
    val leaves = ShrincsVaultState.MAX_STATEFUL_LEAVES
    val exhausted = leaf > leaves
    return when (stage) {
        // The picture carries no labels, so these name what is in it.
        Stage.Resting -> when {
            exhausted -> "All $leaves leaves are spent. The backup on the right is only a placeholder, so this vault can't sign again."
            stateless -> "A demonstration of the backup path. In felt the right branch of your key is a placeholder that can't sign yet."
            caption.movingIn -> "Leaf $leaf of $leaves signs the first spend once your bitcoin is in."
            else -> "Leaf $leaf of $leaves signs your next spend. The backup on the right is a placeholder for now."
        }
        Stage.Signing -> if (stateless) {
            "Your phone readies the spend, then signs with the backup trees and each signing layer."
        } else {
            "Your phone readies the spend, then grinds a counter until the 64 chains add up to 140."
        }
        Stage.Found, Stage.Matched -> if (stateless) {
            "The backup branch pairs with the stateful root and matches your key."
        } else {
            "64 chains fold into leaf $leaf, climb the spine, pair with the backup hash and match your key."
        }
        Stage.Sending -> "Checked on your phone first.\nWaiting for a ${caption.network} block."
        Stage.Confirming -> {
            val left = maxOf(caption.progress?.blocksLeft ?: 1, 1)
            "${checked(caption, leaf, stateless)}\nSideSwap waits for ${if (left == 1) "one more block" else "$left more blocks"}."
        }
        Stage.PayingOut -> "SideSwap is sending the bitcoin to your wallet."
        // What happened, and what is next.
        Stage.Confirmed -> {
            val next = if (stateless) "The backup branch signs the next spend" else "Leaf ${leaf + 1} signs the next spend"
            when {
                // The last leaf has signed: felt has no stateless signer yet, so say so.
                !stateless && leaf >= leaves && caption.swapsBack -> "That was the vault's last leaf.\nDon't move bitcoin into it again."
                !stateless && leaf >= leaves -> "${checked(caption, leaf, stateless)}\nThat was the last leaf. Don't send to this vault again."
                caption.swapsBack -> "$next,\nwhenever you move bitcoin in again."
                else -> "${checked(caption, leaf, stateless)}\n$next."
            }
        }
    }
}

/** "Liquid checked leaf 2 against your key." */
private fun checked(caption: ShrincsCaption, leaf: Int, stateless: Boolean): String =
    if (stateless) "${caption.network} checked the backup branch against your key." else "${caption.network} checked leaf $leaf against your key."

/** "38 ms" beside the heading: the signer's own time. */
internal fun shrincsDuration(ms: Long): String = when {
    ms == 0L -> "under 1 ms"
    ms >= 10_000 -> String.format(java.util.Locale.getDefault(), "%.2f s", ms / 1000.0)
    else -> "%,d ms".format(java.util.Locale.getDefault(), ms)
}

/**
 * Every stage's words take their place at once, so the block is as tall as
 * the longest and nothing under it moves when one gives way to the next.
 */
@Composable
private fun ShrincsWords(stage: Stage, caption: ShrincsCaption, leaf: Int, stateless: Boolean, reduceMotion: Boolean) {
    // SideSwap's steps take their place only where there is a swap.
    val swap = caption.swapsBack
    val lines = listOf(Stage.Resting, Stage.Signing, Stage.Found, Stage.Sending) +
        (if (swap) listOf(Stage.Confirming, Stage.PayingOut) else emptyList()) + Stage.Confirmed
    val headings = Stage.entries.filter { swap || (it != Stage.Confirming && it != Stage.PayingOut) }
    val lineShown = if (stage == Stage.Matched) Stage.Found else stage
    // Once the spend is sent the timeline under the words says each step, so
    // the heading stands alone and the timeline takes the lines' room.
    val linesShown = !(caption.timelineBelow && stage in TIMELINE_STAGES)
    val shownText = heading(stage, caption) + if (linesShown) ". " + line(lineShown, caption, leaf, stateless) else ""
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(SHRINCS_STAGE_TAG)
            .clearAndSetSemantics { contentDescription = shownText },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Box(Modifier.weight(1f)) {
                headings.forEach { face ->
                    Passing(shown = face == stage, reduceMotion = reduceMotion) {
                        Text(heading(face, caption), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
            val ms = caption.signingMs
            if (ms != null) {
                Spacer(Modifier.widthIn(min = 12.dp))
                Passing(shown = stage == Stage.Found || stage == Stage.Matched, reduceMotion = reduceMotion) {
                    Text(
                        shrincsDuration(ms),
                        style = MaterialTheme.typography.bodyLarge.withMonoDigits(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
        val sizeSpec = tween<androidx.compose.ui.unit.IntSize>(CashuMotion.TimelineArrivalMs, easing = CashuMotion.StrongEaseOut)
        AnimatedVisibility(
            visible = linesShown,
            enter = if (reduceMotion) fadeIn(CashuMotion.reducedFade()) else fadeIn(CashuMotion.crossFade()) + expandVertically(sizeSpec, expandFrom = Alignment.Top),
            exit = if (reduceMotion) fadeOut(CashuMotion.reducedFade()) else fadeOut(CashuMotion.crossFade()) + shrinkVertically(sizeSpec, shrinkTowards = Alignment.Top),
        ) {
            Box(Modifier.fillMaxWidth()) {
                lines.forEach { face ->
                    Passing(shown = face == lineShown, reduceMotion = reduceMotion) {
                        Text(
                            line(face, caption, leaf, stateless),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

/** The stages the move's timeline tells, while it is on screen. */
private val TIMELINE_STAGES = setOf(Stage.Sending, Stage.Confirming, Stage.PayingOut, Stage.Confirmed)

/** One of several faces laid over each other: the one shown is sharp, the others clear and a little blurred while they pass. */
@Composable
private fun Passing(shown: Boolean, reduceMotion: Boolean, content: @Composable () -> Unit) {
    val alpha by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = if (reduceMotion) CashuMotion.reducedFade() else CashuMotion.crossFade(),
        label = "passing",
    )
    Box(
        Modifier
            .alpha(alpha)
            .then(if (!shown && !reduceMotion && alpha > 0.01f) Modifier.blur(2.dp) else Modifier),
    ) { content() }
}

// endregion

private fun summary(leaf: Int, stateless: Boolean, phase: ShrincsPicturePhase): String {
    val leaves = ShrincsVaultState.MAX_STATEFUL_LEAVES
    val path = when {
        leaf > leaves -> "All $leaves stateful leaves are spent. The stateless backup is a placeholder, so this vault can't sign again."
        stateless -> "A demonstration of the stateless backup, which felt can't sign with yet."
        else -> "Stateful leaf $leaf of $leaves signs next."
    }
    val now = when (phase) {
        ShrincsPicturePhase.Resting -> ""
        is ShrincsPicturePhase.Signing -> if (phase.step.isFound) " The spend is signed and matches the key." else " Signing a spend."
        ShrincsPicturePhase.Sending -> " The spend is sent."
        ShrincsPicturePhase.Confirming -> " The spend is confirmed on Liquid, and on its way back."
        ShrincsPicturePhase.Confirmed -> " The spend is confirmed."
    }
    return "SHRINCS key tree. $path$now"
}
