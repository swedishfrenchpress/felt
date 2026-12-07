package com.swedishfrenchpress.felt.ui.theme

import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearOutSlowInEasing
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

    /**
     * A button's word giving way to another in place ("Copy" to "Copied"), iOS
     * `labelOut` and `labelIn`: the old word blurs out quickly, the new one
     * comes into focus a beat later. See [labelOut] and [labelIn].
     */
    const val LabelOutMs = 160
    const val LabelInMs = 260
    const val LabelInDelayMs = 60

    /**
     * One reading through the Receive tab's code and address when the address
     * is copied (DESIGN.md §6, "Copy reading"; iOS `CashuMotion.CopyReading`).
     * The code's squares open into the rounded cells of the vault's grid, row
     * by row from the top, while the address lights group by group; a faint
     * tick plays for each group. One clock drives the code, the address and
     * the ticks, so they stay in step. Times are in seconds, as on iOS.
     */
    object CopyReading {
        /** How much later each group of the address starts than the one before. */
        const val STRIDE = 0.03

        /** How long one group, or one row of the code, takes to rise and settle. */
        const val CELL_LENGTH = 0.28

        /** The share of [CELL_LENGTH] spent rising; the rest settles back. */
        const val RISE = 0.22

        /** A module at its peak is the vault grid's cell: 58% of its pitch, with corners at 28% of its side. */
        const val PEAK_CELL_SIZE = 0.58
        const val PEAK_CORNER_RATIO = 0.28

        /** The ticks: faint, and the last one, the end of the address, firmer. */
        const val TICK_INTENSITY = 0.28f
        const val LAST_TICK_INTENSITY = 0.5f

        /** Starts fast, so the first cell moves as the first tick lands. */
        private val riseCurve = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)

        /** iOS `UnitCurve.easeInOut`. */
        private val settleCurve = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)

        /** From the first group starting to the last one settling. */
        fun duration(groups: Int): Double = STRIDE * (groups - 1).coerceAtLeast(0) + CELL_LENGTH

        /**
         * How far a cell is lifted, from 0 at rest to 1 at its peak, given how
         * far it is through its own [CELL_LENGTH].
         */
        fun lift(progress: Double): Double {
            if (progress <= 0.0 || progress >= 1.0) return 0.0
            if (progress < RISE) return riseCurve.transform((progress / RISE).toFloat()).toDouble()
            return 1.0 - settleCurve.transform(((progress - RISE) / (1 - RISE)).toFloat()).toDouble()
        }

        /** The lift of one group of the address, [elapsed] seconds into the reading. */
        fun groupLift(elapsed: Double, group: Int): Double =
            lift((elapsed - group * STRIDE) / CELL_LENGTH)

        /**
         * The lift of one row of the code. The rows start over the same span as
         * the groups, top row with the first group and bottom row with the
         * last, so the code and the address are read together.
         */
        fun rowLift(elapsed: Double, row: Int, rows: Int, groups: Int): Double {
            val span = STRIDE * (groups - 1).coerceAtLeast(0)
            val start = if (rows > 1) row.toDouble() / (rows - 1) * span else 0.0
            return lift((elapsed - start) / CELL_LENGTH)
        }

        /** When each tick plays, from the start of the reading: one per group, as that group starts to light. */
        fun tickTimes(groups: Int): List<Double> = (0 until groups.coerceAtLeast(0)).map { it * STRIDE }
    }

    /** iOS `.easeOut`: the curve for a tint or a fade settling. */
    val EaseOut: Easing = CubicBezierEasing(0f, 0f, 0.58f, 1f)

    /** A strong ease-out, fast and then settling (iOS `timingCurve(0.23, 1, 0.32, 1)`). */
    val StrongEaseOut: Easing = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)

    /**
     * A section opening or folding in place, its content fading in as it
     * grows (iOS `CashuMotion.disclosure`), on [StrongEaseOut].
     */
    const val DisclosureMs = 260

    // Espresso's check (DESIGN.md, "Espresso's check"), the iOS roles of the same names.

    /** The section taking or losing Espresso's cream tint as it opens or folds, on [EaseOut]. */
    const val EspressoTintMs = 300

    /** Espresso's glow brightening or dimming as the section opens or folds, on [EaseOut]. */
    const val EspressoGlowFadeMs = 420

    /** The glow growing from 0.9 and turning upright as the section opens, on [StrongEaseOut]. */
    const val EspressoGlowBloomMs = 700

    /** The glow's slow turn while it is on screen: once every 140 seconds. */
    const val EspressoGlowTurnPeriodMs = 140_000L

    /**
     * How often the turning glow is drawn: 20 times a second. At this speed a
     * frame moves its edge about a quarter of a point, too little to see
     * stepping, and the blurred mark is not redrawn at the display's full rate.
     */
    const val EspressoGlowFrameIntervalMs = 50L
}

/** The word leaving a button as another takes its place (iOS `CashuMotion.labelOut`, ease-out 0.16 s). */
fun <T> labelOut(): FiniteAnimationSpec<T> = tween(CashuMotion.LabelOutMs, easing = LinearOutSlowInEasing)

/** The word arriving, a beat after the old one starts to leave (iOS `labelIn`, `.smooth(0.26)` after 0.06 s). */
fun <T> labelIn(): FiniteAnimationSpec<T> =
    tween(CashuMotion.LabelInMs, delayMillis = CashuMotion.LabelInDelayMs, easing = FastOutSlowInEasing)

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
