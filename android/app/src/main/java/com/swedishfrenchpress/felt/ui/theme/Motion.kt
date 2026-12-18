package com.swedishfrenchpress.felt.ui.theme

import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.AnimationVector
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.animation.core.VectorizedFiniteAnimationSpec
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
import kotlin.math.PI

/**
 * Choreography constants shared across the app's motion system. Curve *feel*
 * comes from M3 Expressive springs (per DESIGN-ANDROID.md); these values are
 * literal copies of the iOS choreography — stagger cadence and loop periods —
 * which are timing decisions, not curve decisions.
 */
object FeltMotion {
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

    // Hold to confirm (iOS `FeltMotion.holdDuration`, `holdReset`, `holdCompleteSettle`, `holdHintDisplay`).

    /** How long a press-and-hold confirmation takes to fill completely. */
    const val HoldDurationMs = 1200

    /** Fast snap-back when released before completing, on [StrongEaseOut]. */
    const val HoldResetMs = 200
    fun <T> holdReset(): FiniteAnimationSpec<T> = tween(HoldResetMs, easing = StrongEaseOut)

    /** Matches press release so the button finishes settling before the sheet dismisses. */
    const val HoldCompleteSettleMs = 180L

    /** Accelerating progress thresholds where Spark Field fires haptic ticks. */
    val HoldSparkTicks = floatArrayOf(0.10f, 0.24f, 0.38f, 0.50f, 0.61f, 0.71f, 0.79f, 0.86f, 0.92f, 0.96f)

    /** How long the in-place "Keep holding" hint stays after an accidental tap. */
    const val HoldHintDisplayMs = 1200L

    /**
     * One reading through the Receive tab's code and address when the address
     * is copied (DESIGN.md §6, "Copy reading"; iOS `FeltMotion.CopyReading`).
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

        /**
         * The ticks: light, and the last one, the end of the address, firmer.
         * Higher than iOS's 0.4 and 0.65: a composed tick's scale is not Core
         * Haptics' intensity, and at those values a Pixel's ticks are too weak
         * to feel.
         */
        const val TICK_INTENSITY = 0.8f
        const val LAST_TICK_INTENSITY = 1f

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

    /**
     * A section opening or folding in place, its content fading in as it
     * grows (iOS `FeltMotion.disclosure`), on [StrongEaseOut].
     */
    const val DisclosureMs = 260

    // A move's timeline (DESIGN.md, "A move's timeline"), the iOS roles of the same names.

    /** The timeline arriving under the vault's picture: its room opens as it fades up, on [StrongEaseOut]. */
    const val TimelineArrivalMs = 420

    /** The timeline folding to one line once the move is done, or opening again, on [StrongEaseOut]. */
    const val TimelineFoldMs = 380

    /** A finished step's stretch of rail drawing down to the next step, on [StrongEaseOut]. */
    const val RailFillMs = 340

    // Espresso's check (DESIGN.md, "Espresso's check"), the iOS roles of the same names.

    /** The section taking or losing Espresso's cream tint as it opens or folds, on [EaseOut]. */
    const val EspressoTintMs = 300

    /** Espresso's glow brightening or dimming as the section opens, folds, or passes, on [StrongEaseOut]. */
    const val EspressoGlowFadeMs = 250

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

    // Checked by SHRINCSnet (DESIGN.md, "SHRINCS key figure"), the iOS roles of the same names.

    /**
     * The SHRINCS key figure's path drawing from the signature's leaf up to
     * its root, its nodes lighting as it reaches them, after the card has
     * begun to open (iOS `shrincsKeyDraw`): [ShrincsKeyDrawMs] after
     * [ShrincsKeyDrawDelayMs], on [ShrincsKeyDrawEasing]. Ease-in-out, since
     * the path travels: the root lights as the draw arrives rather than at
     * the end of a long tail.
     */
    const val ShrincsKeyDrawMs = 700
    const val ShrincsKeyDrawDelayMs = 200

    /** iOS `timingCurve(0.77, 0, 0.175, 1)`, a strong ease-in-out. */
    val ShrincsKeyDrawEasing = CubicBezierEasing(0.77f, 0f, 0.175f, 1f)

    /**
     * How long a reading that landed while watched shows its lit step before
     * the card settles and folds, as Espresso's (iOS `shrincsnetFoldHold`).
     */
    const val ShrincsnetFoldHoldMs = 1_600L

    // Blocks (DESIGN.md §6, animation 9). The iOS roles of the same names in
    // `DesignSystem/FeltMotion.swift`, so the strip moves on both platforms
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

    /** The vault search's grown card giving the screen back, quicker than it grew (iOS `searchGiveBack`), on [StrongEaseOut]. */
    const val SearchGiveBackMs = 280

    /**
     * What's happening on the grown search: the grid and words rise or
     * settle (iOS `nerdRaise`). A spring, so turning it back mid-way keeps its speed.
     */
    fun <T> nerdRaise(): FiniteAnimationSpec<T> = smooth(0.26)

    /**
     * The two-tier search board and explainer fading up once the grid has
     * started rising (iOS `nerdBoardsIn`, 60 ms lead-in + 200 ms strong ease-out).
     * Pass `delayed = false` when reversing a close mid-fade so it retargets
     * without stalling.
     */
    fun <T> nerdBoardsIn(delayed: Boolean = true): FiniteAnimationSpec<T> =
        tween(200, delayMillis = if (delayed) 60 else 0, easing = StrongEaseOut)

    /** The Nerd switch arriving in the vault search bar once the card has grown (iOS `nerdSwitchIn`). */
    fun <T> nerdSwitchIn(): FiniteAnimationSpec<T> = tween(200, delayMillis = 100, easing = StrongEaseOut)

    /** The Nerd boards or switch leaving cleanly on [StrongEaseOut]. */
    fun <T> nerdOut(): FiniteAnimationSpec<T> = tween(150, easing = StrongEaseOut)

    /**
     * The Send tab's block shrinking into the recipient's mark once an
     * address is read, and growing back (DESIGN.md §6, "Mark carry"; iOS
     * `markCarry`): 0.3 s on the strong ease-out. It follows a read, so it
     * starts at once. A spring at rest starts with no speed, and the block
     * hesitated before it moved. Back in the middle of it starts a new run
     * from where the block stands.
     */
    fun <T> markCarry(): FiniteAnimationSpec<T> = tween(MarkCarryMs, easing = StrongEaseOut)
    const val MarkCarryMs = 300

    /**
     * Max filling with ink, or emptying (iOS `inkFlip`): its fill and its
     * words trade light for dark on the strong ease-out, so they pass each
     * other in a frame or two. On a spring's soft start the words sat grey
     * on grey for several frames.
     */
    fun <T> inkFlip(): FiniteAnimationSpec<T> = tween(200, easing = StrongEaseOut)

    /**
     * The Send page's faces trading places (iOS `SharedAxis.stagedOut`,
     * `stagedIn`): the leaving one is gone in 90 ms, the arriving one comes
     * in over the 210 ms after, both on the strong ease-out. Nothing eases in.
     */
    fun <T> stagedOut(): FiniteAnimationSpec<T> = tween(SharedAxisOutMs, easing = StrongEaseOut)
    fun <T> stagedIn(): FiniteAnimationSpec<T> =
        tween(SharedAxisInMs, delayMillis = SharedAxisOutMs, easing = StrongEaseOut)

    /**
     * The page under the mark arriving (iOS `payFaceIn`): it waits 0.14 s,
     * until the block has passed where the amount stands, then fades in over
     * 0.16 s to finish with the carry.
     */
    fun <T> payFaceIn(): FiniteAnimationSpec<T> = tween(160, delayMillis = 140, easing = StrongEaseOut)

    /** A face, row or block arriving, or content reflowing around it (iOS `reflow`). */
    fun <T> reflow(): FiniteAnimationSpec<T> = smooth(0.3)

    /** Two faces of one thing trading places by opacity, on the strong ease-out curve. */
    fun <T> crossFade(): FiniteAnimationSpec<T> = tween(200, easing = StrongEaseOut)

    /** A bottom-bar CTA or toolbar control trading places (iOS `actionSwap`). */
    const val ActionSwapMs = 180
    fun <T> actionSwap(): FiniteAnimationSpec<T> = tween(ActionSwapMs, easing = StrongEaseOut)

    /**
     * The Receive tab's QR square giving way to an incoming payment, and back
     * (iOS `takeoverOut`, `takeoverIn`): the leaving face clears quickly while
     * the arriving face settles in a beat later on [StrongEaseOut].
     */
    const val TakeoverOutMs = 150
    const val TakeoverInMs = 220
    const val TakeoverInDelayMs = 50
    fun <T> takeoverOut(): FiniteAnimationSpec<T> = tween(TakeoverOutMs, easing = StrongEaseOut)
    fun <T> takeoverIn(): FiniteAnimationSpec<T> =
        tween(TakeoverInMs, delayMillis = TakeoverInDelayMs, easing = StrongEaseOut)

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

/** The word leaving a button as another takes its place (iOS `FeltMotion.labelOut`, ease-out 0.16 s). */
fun <T> labelOut(): FiniteAnimationSpec<T> = tween(FeltMotion.LabelOutMs, easing = LinearOutSlowInEasing)

/**
 * The word arriving, a beat after the old one starts to leave (iOS `labelIn`,
 * `.smooth(0.26)` after 0.06 s). The same spring as iOS, so the word moves on
 * its first frame instead of easing in, and a second copy mid-swap retargets.
 */
fun <T> labelIn(): FiniteAnimationSpec<T> =
    FeltMotion.smooth<T>(FeltMotion.LabelInMs / 1000.0).delayed(FeltMotion.LabelInDelayMs.toLong())

/**
 * The spring behind every quiet change in place: an amount, a sheet title or a
 * field hint cross-fading, a control dimming. Medium stiffness, no bounce, and
 * a spring rather than a tween so a second change mid-way retargets instead of
 * restarting. Retune the feel here, not at a call site.
 */
fun <T> quietSpec(): FiniteAnimationSpec<T> = spring(stiffness = Spring.StiffnessMedium)

/** [quietSpec] as a ready-made `AnimatedContent` cross-fade (iOS `FeltMotion.crossFade`). */
fun quietFade(): ContentTransform =
    fadeIn(quietSpec()) togetherWith fadeOut(quietSpec())

/**
 * A sheet body giving way to the payment status screen: the arriving face
 * fades in a touch slower than the leaving one fades out, so the two are never
 * equally legible at once.
 */
fun statusSwap(): ContentTransform =
    fadeIn(tween(FeltMotion.StatusFadeInMs)) togetherWith fadeOut(tween(FeltMotion.StatusFadeOutMs))

/**
 * The shared axis's staged fades without the travel (iOS `SharedAxis.fadeThrough`),
 * for faces that replace each other in place: a status face and the form it
 * gives way to, or one status title and the next. Crossed, they shared a slot
 * mid-swap ("Processing…" over the amount, then over "Payment Sent!"). Nothing
 * moves, so it stays under reduced motion.
 */
fun fadeThrough(): ContentTransform =
    fadeIn(tween(FeltMotion.SharedAxisInMs, delayMillis = FeltMotion.SharedAxisOutMs)) togetherWith
        fadeOut(tween(FeltMotion.SharedAxisOutMs))

/**
 * iOS onboarding entrance-stagger twin (`OnboardingView.stagger`): content
 * blocks rise 12dp into place while sharpening from a 3dp blur, 400ms,
 * [FeltMotion.StaggerStepMs] per index. No opacity — the step crossfade owns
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
            delayMillis = index * FeltMotion.StaggerStepMs,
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
 * Ambient reduce-motion flag provided once by [FeltTheme] so the live tree
 * registers a single [ContentObserver] for
 * [Settings.Global.ANIMATOR_DURATION_SCALE]. `null` indicates no provider is in
 * scope (for example standalone previews or tests outside [FeltTheme]), in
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
 * Reactive: reads [LocalReducedMotion] provided once at [FeltTheme] so
 * toggling the developer/accessibility setting mid-session is respected without
 * registering a [ContentObserver] per call site, falling back to a local
 * observer only when called outside [FeltTheme].
 */
@Composable
fun rememberReducedMotion(): Boolean =
    LocalReducedMotion.current ?: observeReducedMotion()
