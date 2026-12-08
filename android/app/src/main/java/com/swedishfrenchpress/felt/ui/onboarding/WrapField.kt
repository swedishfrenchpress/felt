package com.swedishfrenchpress.felt.ui.onboarding

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.RuntimeShader
import android.os.Build
import android.os.PowerManager
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.Constraints
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.swedishfrenchpress.felt.R
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import kotlin.math.floor
import kotlinx.coroutines.delay

/**
 * False where nothing may move by itself: UI tests, which wait for the app to
 * go idle before every tap. The field then draws one still frame.
 */
val LocalAmbientMotion = staticCompositionLocalOf { true }

/**
 * The quiet field behind onboarding: soft ribbons in the colours of the roses
 * in felt's icon, drifting up from the bottom of the screen under a little
 * film grain. Drawn by [WRAP_FIELD_AGSL] on Android 13 and later; before
 * that, where there are no runtime shaders, by a still picture of the same
 * field.
 *
 * It is a background, never a subject: [strength] keeps it close to the page
 * colour, and the owner fades it out towards the title with a mask. It draws
 * the whole of its area opaque, starting from the page colour.
 *
 * @param staticTime Freezes the field at a chosen moment, in seconds.
 * @param active False while the owner is not showing the field; the clock stops.
 * @param strength How far the field stands out from the page, 0 to 1.
 * @param clearAbove The fraction of the height, from the top, that the
 *   owner's mask hides completely. The shader is not run for it.
 */
@Composable
internal fun WrapField(
    modifier: Modifier = Modifier,
    staticTime: Float? = null,
    active: Boolean = true,
    strength: Float = WrapFieldLook.BACKGROUND_STRENGTH,
    clearAbove: Float = 0f,
) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    // Decoration only: it never reaches TalkBack. The test tag is the one
    // property left behind, for the test that measures the field's frame.
    val field = modifier.clearAndSetSemantics { testTag = UiTestTags.OnboardingField }
    // Previews and screenshot references use the picture as well: a shader's
    // last bit differs between the machines that render and check them.
    val painter = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !LocalInspectionMode.current) {
        remember { runCatching { WrapFieldPainter() }.getOrNull() }
    } else {
        null
    }
    if (painter != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val clockRuns = rememberFieldClockRuns(active) && staticTime == null
        val time = rememberFieldTime(clockRuns)
        Box(field) {
            Spacer(
                Modifier
                    .matchParentSize()
                    .drawnAtQuarterResolution()
                    .drawBehind {
                        with(painter) { draw(staticTime ?: time.floatValue, strength, dark, clearAbove) }
                    },
            )
        }
    } else {
        Image(
            painter = painterResource(if (dark) R.drawable.wrap_field_dark else R.drawable.wrap_field_light),
            contentDescription = null,
            // Scaled to fill and held to the bottom edge, where the ribbons
            // rise from.
            contentScale = ContentScale.Crop,
            alignment = Alignment.BottomCenter,
            colorFilter = stillStrengthFilter(strength, dark),
            modifier = field,
        )
    }
}

/**
 * The picture is the field at [WrapFieldLook.BACKGROUND_STRENGTH]. Strength
 * is a straight mix between the page colour and the ribbons, so another
 * strength is the picture's distance from the page, scaled.
 */
private fun stillStrengthFilter(strength: Float, dark: Boolean): ColorFilter? {
    val gain = strength / WrapFieldLook.BACKGROUND_STRENGTH
    if (gain == 1f) return null
    val offset = if (dark) 0f else 255f * (1f - gain)
    return ColorFilter.colorMatrix(
        ColorMatrix(
            floatArrayOf(
                gain, 0f, 0f, 0f, offset,
                0f, gain, 0f, 0f, offset,
                0f, 0f, gain, 0f, offset,
                0f, 0f, 0f, 1f, 0f,
            ),
        ),
    )
}

/**
 * The ribbons are soft enough to be drawn at a quarter of the screen's
 * resolution and stretched: a sixteenth of the pixels for the shader to work
 * out, thirty times a second, so the cheapest phone's graphics chip keeps up.
 * Measured against the full-size picture, the stretched one is never more
 * than one step of 255 away at the background's strength. The grain becomes
 * four pixels across, still far below what can be seen at its strength.
 */
private fun Modifier.drawnAtQuarterResolution(): Modifier = layout { measurable, constraints ->
    if (!constraints.hasBoundedWidth || !constraints.hasBoundedHeight) {
        val placeable = measurable.measure(constraints)
        return@layout layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }
    val width = constraints.maxWidth
    val height = constraints.maxHeight
    val smallWidth = ((width + FIELD_DOWNSCALE - 1) / FIELD_DOWNSCALE).coerceAtLeast(1)
    val smallHeight = ((height + FIELD_DOWNSCALE - 1) / FIELD_DOWNSCALE).coerceAtLeast(1)
    val placeable = measurable.measure(Constraints.fixed(smallWidth, smallHeight))
    layout(width, height) {
        placeable.placeWithLayer(0, 0) {
            transformOrigin = TransformOrigin(0f, 0f)
            scaleX = width.toFloat() / smallWidth
            scaleY = height.toFloat() / smallHeight
            // Its own buffer, so it is the buffer that is stretched.
            compositingStrategy = CompositingStrategy.Offscreen
        }
    }
}

private const val FIELD_DOWNSCALE = 4

/** The shader and its brush, kept so a frame allocates nothing. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class WrapFieldPainter {
    private val shader = RuntimeShader(WRAP_FIELD_AGSL).apply {
        setFloatUniform("grain", WrapFieldLook.GRAIN)
        setFloatUniform("pixelScale", 1f)
        setFloatUniform("turn", WrapFieldLook.TURN_DEGREES)
        setFloatUniform("scale", WrapFieldLook.SCALE)
    }
    private val brush = ShaderBrush(shader)

    fun DrawScope.draw(time: Float, strength: Float, dark: Boolean, clearAbove: Float = 0f) {
        configure(size.width, size.height, time, strength, dark)
        // What the owner's mask hides is left undrawn: the same picture for
        // less work.
        val top = floor(size.height * clearAbove.coerceIn(0f, 1f))
        drawRect(brush, topLeft = Offset(0f, top), size = Size(size.width, size.height - top))
    }

    /** The shader set for one frame; for drawing it without Compose. */
    fun configure(width: Float, height: Float, time: Float, strength: Float, dark: Boolean): RuntimeShader {
        shader.setFloatUniform("size", width, height)
        shader.setFloatUniform("time", time)
        shader.setFloatUniform("strength", strength)
        shader.setFloatUniform("stops", WrapFieldLook.stops(dark))
        return shader
    }
}

/**
 * Whether the field's clock runs. It stops, leaving one still frame, when the
 * phone has animations turned off, in power saving mode, while the app is not
 * in the foreground, while the owner is not showing the field, and in UI
 * tests.
 */
@Composable
private fun rememberFieldClockRuns(active: Boolean): Boolean {
    val context = LocalContext.current
    val reducedMotion = rememberReducedMotion()
    val ambientMotion = LocalAmbientMotion.current

    // Power saving, observed live: switching it on freezes the frame in place.
    var powerSave by remember {
        val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        mutableStateOf(power?.isPowerSaveMode == true)
    }
    DisposableEffect(context) {
        val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                powerSave = power?.isPowerSaveMode == true
            }
        }
        context.registerReceiver(receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        onDispose { context.unregisterReceiver(receiver) }
    }

    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val inForeground = lifecycleState.isAtLeast(Lifecycle.State.RESUMED)

    return active && ambientMotion && !reducedMotion && !powerSave && inForeground
}

/**
 * Seconds of the field's own clock, starting at
 * [WrapFieldLook.TIME_OFFSET_SECONDS]. Time only passes while [runs]: a stop
 * holds the moment it stopped at, so repaints while stopped (a theme change,
 * a resize) reuse it, and the field picks up from there, never from where a
 * wall clock went meanwhile.
 */
@Composable
private fun rememberFieldTime(runs: Boolean): FloatState {
    val time = remember { mutableFloatStateOf(WrapFieldLook.TIME_OFFSET_SECONDS) }
    LaunchedEffect(runs) {
        if (!runs) return@LaunchedEffect
        val resumedAt = time.floatValue
        var startNanos = -1L
        var lastFrameNanos = 0L
        while (true) {
            // Marked as an animation without an end, so a Compose test's
            // clock can stop it while it waits for the app to go idle.
            withInfiniteAnimationFrameNanos { nanos ->
                if (startNanos < 0) startNanos = nanos
                // Capped by elapsed time, so a 90 or 120 Hz screen draws the
                // field no more often than a 60 Hz one.
                if (nanos - lastFrameNanos >= FRAME_NANOS) {
                    lastFrameNanos = nanos
                    time.floatValue = resumedAt + ((nanos - startNanos) / 1e9).toFloat()
                }
            }
        }
    }
    return time
}

/** A little under a thirtieth of a second, so every second 60 Hz frame passes. */
private const val FRAME_NANOS = 1_000_000_000L / WrapFieldLook.FRAMES_PER_SECOND - 333_333L

/**
 * The field as the onboarding root mounts it: over the whole window, kept
 * clear of the title by a mask and running on, faint, behind the buttons.
 *
 * Mounted once at the root rather than inside the stages. Welcome and Restore
 * Wallet are adjacent steps; mounted per stage the field would unmount and
 * fade back in on that swap, and the two screens would read as two wallpapers
 * that happen to match. Hoisted, it keeps its clock and only the text above
 * it changes. Visibility is opacity only: leaving the pair fades the field
 * out on the stage swap's own specs and stops its clock; returning fades it
 * back in.
 *
 * The layer covers the whole window and knows nothing of the keyboard, so a
 * keyboard coming or going never moves or resizes it.
 */
@Composable
internal fun OnboardingFieldBackdrop(
    visible: Boolean,
    modifier: Modifier = Modifier,
    staticTime: Float? = null,
) {
    val reducedMotion = rememberReducedMotion()
    // Previews and frozen frames show the field at once; a still picture has
    // no first frame to wait for either.
    val frozen = staticTime != null || LocalInspectionMode.current

    // First launch: the title's rise settles (about 400 ms), then a 450 ms
    // wait and a 900 ms ease-out fade, so the field comes up like light in a
    // room. A slow plain fade: it is a background, not an object. Later
    // shows and hides ride the stage swap's own specs, exits quicker than
    // entrances.
    val opacity = remember { Animatable(if (frozen && visible) 1f else 0f) }
    var enteredOnce by remember { mutableStateOf(frozen) }
    val showSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val hideSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    LaunchedEffect(visible, reducedMotion, frozen) {
        when {
            frozen -> opacity.snapTo(if (visible) 1f else 0f)
            !visible -> if (reducedMotion) opacity.snapTo(0f) else opacity.animateTo(0f, hideSpec)
            reducedMotion -> opacity.snapTo(1f).also { enteredOnce = true }
            !enteredOnce -> {
                enteredOnce = true
                delay(FIELD_ENTRANCE_DELAY_MS)
                opacity.animateTo(1f, tween(durationMillis = FIELD_ENTRANCE_MS, easing = EaseOut))
            }
            else -> opacity.animateTo(1f, showSpec)
        }
    }

    WrapField(
        staticTime = staticTime,
        active = visible,
        clearAbove = WrapFieldLook.MASK_CLEAR_END,
        modifier = modifier
            .graphicsLayer {
                val a = opacity.value
                alpha = a
                // Skip offscreen buffer allocation while completely hidden.
                compositingStrategy = if (a > 0.001f) {
                    CompositingStrategy.Offscreen
                } else {
                    CompositingStrategy.Auto
                }
            }
            // Clear behind the title, then rising to the whole field: a
            // continuous gradient, never stepped, so the fade cannot band.
            .drawWithContent {
                if (opacity.value <= 0.001f) return@drawWithContent
                drawContent()
                drawRect(brush = FieldMask, blendMode = BlendMode.DstIn)
            },
    )
}

private const val FIELD_ENTRANCE_DELAY_MS = 450L
private const val FIELD_ENTRANCE_MS = 900

private val FieldMask = Brush.verticalGradient(
    0f to Color.Transparent,
    WrapFieldLook.MASK_CLEAR_END to Color.Transparent,
    WrapFieldLook.MASK_FULL_START to Color.Black,
    1f to Color.Black,
)
