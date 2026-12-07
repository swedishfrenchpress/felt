package com.swedishfrenchpress.felt.ui.theme

import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.AnimationVector
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.animation.core.VectorizedFiniteAnimationSpec
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp
import kotlin.math.PI

/**
 * Choreography constants shared across the app's motion system. Curve *feel*
 * comes from M3 Expressive springs (per DESIGN-ANDROID.md); these values are
 * literal copies of the iOS choreography — stagger cadence and loop periods —
 * which are timing decisions, not curve decisions.
 */
object CashuMotion {
    /** Per-index delay for staggered entrances (chooser cascade, onboarding rise). */
    const val StaggerStepMs = 70

    /** One full rotation of the processing spinner ring (iOS SpinnerRing). */
    const val SpinnerPeriodMs = 900

    /**
     * Soft fade-through between sibling tabs (Receive / Wallet / Send).
     * Outgoing empties in [TabFadeOutMs]; incoming settles over [TabFadeInMs]
     * after that delay, scaling from [TabFadeInitialScale].
     */
    const val TabFadeOutMs = 40
    const val TabFadeInMs = 250
    const val TabFadeInitialScale = 0.992f

    /**
     * Material Shared Axis X — push/pop between related destinations.
     * Outgoing fades in [SharedAxisOutMs]; incoming fades over
     * [SharedAxisInMs] after that delay. Total travel ≈ [SharedAxisDurationMs].
     */
    const val SharedAxisOutMs = 90
    const val SharedAxisInMs = 210
    const val SharedAxisDurationMs = 300

    /** A sheet body giving way to the payment status screen, and back. */
    const val StatusFadeInMs = 200
    const val StatusFadeOutMs = 150

    // Blocks (DESIGN.md §6, animation 9). The iOS roles of the same names in
    // `DesignSystem/CashuMotion.swift`, so the strip moves on both platforms
    // to one clock. iOS `.smooth(duration:)` is a spring with no bounce; it is
    // written here as [smooth], the same spring.

    /** Blocks moving along the confirmation strip, arriving and leaving. */
    fun <T> blockSlide(): FiniteAnimationSpec<T> = smooth(0.6)

    /** How much later each block along the strip starts than the one before. */
    const val BlockCascadeMs = 45L

    /** A waiting payment's block filling as time passes. Linear: it is a clock. */
    fun <T> blockFill(seconds: Double): FiniteAnimationSpec<T> =
        tween((seconds * 1000).toInt(), easing = LinearEasing)

    /**
     * The last of the fill before the block turns: quick, then the turn. A
     * strong ease-out: the built-in curve is too weak to read as a fill.
     */
    fun <T> blockTopUp(): FiniteAnimationSpec<T> = tween(BlockTopUpMs, easing = StrongEaseOut)
    const val BlockTopUpMs = 300

    /**
     * The next block turning into a mined one once it is found: the mined
     * block comes in over the fill while it tops up.
     */
    fun <T> blockTurn(): FiniteAnimationSpec<T> = tween(BlockTurnMs, easing = StrongEaseOut)
    const val BlockTurnMs = 240

    /** How long the found block takes in its place before the chain moves. */
    const val BlockFoundHoldMs = 300L

    /** The block settling after it turns, from a little larger. */
    fun <T> blockSettle(): FiniteAnimationSpec<T> = smooth(0.55)

    /** The strip giving way to the settled block or the vault's guarding grid. */
    fun <T> blockScene(): FiniteAnimationSpec<T> = smooth(0.5)

    /** A face, row or block arriving, or content reflowing around it (iOS `reflow`). */
    fun <T> reflow(): FiniteAnimationSpec<T> = smooth(0.3)

    /** Two faces of one thing trading places by opacity (iOS `crossFade`). */
    fun <T> crossFade(): FiniteAnimationSpec<T> = tween(200, easing = EaseInOut)

    /** What a moving change collapses to under reduced motion (iOS `reducedFade`). */
    fun <T> reducedFade(): FiniteAnimationSpec<T> = tween(200, easing = EaseOut)

    /** The app's strong ease-out, iOS `timingCurve(0.23, 1, 0.32, 1)`. */
    val StrongEaseOut = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)

    /** iOS `.easeInOut` and `.easeOut`, the curves behind its fades. */
    val EaseInOut = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)
    val EaseOut = CubicBezierEasing(0f, 0f, 0.58f, 1f)

    /**
     * iOS `.smooth(duration:)`: a spring that settles in about [seconds] with
     * no bounce, its stiffness from the response, (2π / response)².
     */
    fun <T> smooth(seconds: Double): FiniteAnimationSpec<T> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = ((2 * PI / seconds) * (2 * PI / seconds)).toFloat(),
    )
}

/**
 * [this] spec started [millis] later: what iOS writes as `.delay(_:)`. Works on
 * springs too, which Compose's own delays do not reach.
 */
fun <T> FiniteAnimationSpec<T>.delayed(millis: Long): FiniteAnimationSpec<T> =
    if (millis <= 0L) this else DelayedSpec(millis, this)

private class DelayedSpec<T>(
    private val millis: Long,
    private val spec: FiniteAnimationSpec<T>,
) : FiniteAnimationSpec<T> {
    override fun <V : AnimationVector> vectorize(
        converter: TwoWayConverter<T, V>,
    ): VectorizedFiniteAnimationSpec<V> {
        val inner = spec.vectorize(converter)
        val delayNanos = millis * 1_000_000L
        return object : VectorizedFiniteAnimationSpec<V> {
            override fun getValueFromNanos(playTimeNanos: Long, initialValue: V, targetValue: V, initialVelocity: V): V =
                if (playTimeNanos < delayNanos) {
                    initialValue
                } else {
                    inner.getValueFromNanos(playTimeNanos - delayNanos, initialValue, targetValue, initialVelocity)
                }

            override fun getVelocityFromNanos(playTimeNanos: Long, initialValue: V, targetValue: V, initialVelocity: V): V =
                if (playTimeNanos < delayNanos) {
                    initialVelocity
                } else {
                    inner.getVelocityFromNanos(playTimeNanos - delayNanos, initialValue, targetValue, initialVelocity)
                }

            override fun getDurationNanos(initialValue: V, targetValue: V, initialVelocity: V): Long =
                delayNanos + inner.getDurationNanos(initialValue, targetValue, initialVelocity)
        }
    }
}

/**
 * The spring behind every quiet change in place: an amount, a sheet title or a
 * field hint cross-fading, a control dimming. Medium stiffness, no bounce, and
 * a spring rather than a tween so a second change mid-way retargets instead of
 * restarting. Retune the feel here, not at a call site.
 */
fun <T> quietSpec(): FiniteAnimationSpec<T> = spring(stiffness = Spring.StiffnessMedium)

/** [quietSpec] as a ready-made `AnimatedContent` cross-fade (iOS `CashuMotion.crossFade`). */
fun quietFade(): ContentTransform =
    fadeIn(quietSpec()) togetherWith fadeOut(quietSpec())

/**
 * A sheet body giving way to the payment status screen: the arriving face
 * fades in a touch slower than the leaving one fades out, so the two are never
 * equally legible at once.
 */
fun statusSwap(): ContentTransform =
    fadeIn(tween(CashuMotion.StatusFadeInMs)) togetherWith fadeOut(tween(CashuMotion.StatusFadeOutMs))

/**
 * The shared axis's staged fades without the travel (iOS `SharedAxis.fadeThrough`),
 * for faces that replace each other in place: a status face and the form it
 * gives way to, or one status title and the next. Crossed, they shared a slot
 * mid-swap ("Processing…" over the amount, then over "Payment Sent!"). Nothing
 * moves, so it stays under reduced motion.
 */
fun fadeThrough(): ContentTransform =
    fadeIn(tween(CashuMotion.SharedAxisInMs, delayMillis = CashuMotion.SharedAxisOutMs)) togetherWith
        fadeOut(tween(CashuMotion.SharedAxisOutMs))

/**
 * iOS onboarding entrance-stagger twin (`OnboardingView.stagger`): content
 * blocks rise 12dp into place while sharpening from a 3dp blur, 400ms,
 * [CashuMotion.StaggerStepMs] per index. No opacity — the step crossfade owns
 * the fade, and doubling it flickers (binding onboarding decision). The blur
 * needs API 31; below that the rise carries the effect alone — the same
 * degradation `materializeBlur` accepts. Reduce-motion renders the resting
 * state, and inspection mode (Studio previews, screenshot baselines) freezes
 * at the resting state so goldens stay deterministic — the same freeze the
 * hidden-seed grid applies to its blur.
 *
 * Promoted from OnboardingScreen.kt so every onboarding stage (including the
 * restore branch) can share one cascade primitive.
 */
@Composable
fun Modifier.riseIn(appeared: Boolean, index: Int): Modifier {
    if (rememberReducedMotion() || LocalInspectionMode.current) return this
    val progress by animateFloatAsState(
        targetValue = if (appeared) 1f else 0f,
        animationSpec = tween(
            durationMillis = 400,
            delayMillis = index * CashuMotion.StaggerStepMs,
            easing = FastOutSlowInEasing,
        ),
        label = "rise-in-$index",
    )
    val density = LocalDensity.current
    val risePx = with(density) { 12.dp.toPx() }
    val blurPx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        with(density) { 3.dp.toPx() }
    } else {
        0f
    }
    return this.graphicsLayer {
        val remaining = 1f - progress
        translationY = risePx * remaining
        val radius = blurPx * remaining
        renderEffect = if (radius > 0.05f) BlurEffect(radius, radius, TileMode.Decal) else null
    }
}

/** One-shot entrance trigger for [riseIn] call sites. */
@Composable
fun rememberAppeared(): Boolean {
    var appeared by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { appeared = true }
    return appeared
}

/**
 * Ambient reduce-motion flag provided once by [CashuTheme] so the live tree
 * registers a single [ContentObserver] for
 * [Settings.Global.ANIMATOR_DURATION_SCALE]. `null` indicates no provider is in
 * scope (for example standalone previews or tests outside [CashuTheme]), in
 * which case [rememberReducedMotion] falls back to a local observer.
 */
val LocalReducedMotion = compositionLocalOf<Boolean?> { null }

@Composable
internal fun observeReducedMotion(): Boolean {
    val context = LocalContext.current
    val resolver = context.contentResolver

    fun read(): Boolean = Settings.Global.getFloat(
        resolver,
        Settings.Global.ANIMATOR_DURATION_SCALE,
        1f,
    ) == 0f

    var reduced by remember(resolver) { mutableStateOf(read()) }
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                reduced = read()
            }
        }
        resolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
            false,
            observer,
        )
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return reduced
}

/**
 * True when the user has disabled system animations (animator duration scale 0)
 * — the Android convention for reduce-motion. Decorative loops (waiting pulses,
 * cascades) should render their resting state instead.
 *
 * Reactive: reads [LocalReducedMotion] provided once at [CashuTheme] so
 * toggling the developer/accessibility setting mid-session is respected without
 * registering a [ContentObserver] per call site, falling back to a local
 * observer only when called outside [CashuTheme].
 */
@Composable
fun rememberReducedMotion(): Boolean =
    LocalReducedMotion.current ?: observeReducedMotion()
