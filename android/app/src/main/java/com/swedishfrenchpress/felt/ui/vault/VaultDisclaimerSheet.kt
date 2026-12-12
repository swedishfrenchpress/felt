package com.swedishfrenchpress.felt.ui.vault

import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.swedishfrenchpress.felt.Core.WalletHaptic
import com.swedishfrenchpress.felt.Core.rememberWalletHaptics
import com.swedishfrenchpress.felt.ui.components.ButtonMinHeight
import com.swedishfrenchpress.felt.ui.components.CashuModalBottomSheet
import com.swedishfrenchpress.felt.ui.components.CompactSheetContent
import com.swedishfrenchpress.felt.ui.components.rememberSheetDismissAction
import com.swedishfrenchpress.felt.ui.theme.CapsuleShape
import com.swedishfrenchpress.felt.ui.theme.CashuMotion
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.labelIn
import com.swedishfrenchpress.felt.ui.theme.labelOut
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Test tags matching the iOS accessibility identifiers. */
object VaultDisclaimerTags {
    const val SHEET = "vault-disclaimer"
    const val ACCEPT = "vault-disclaimer-accept"
}

/**
 * Shared Spark Field metrics so the solid inverted-ink core and the inverted
 * label clip share the exact same pixel boundary on every frame.
 */
private object SparkFieldMetrics {
    const val COLS = 32
    const val ROWS = 5
    const val BAND_IN_COLS = 3.2f
    const val SOLID_LEAD_FRACTION = 0.35f

    fun solidRadius(width: Float, height: Float, originX: Float, originY: Float, progress: Float): Float {
        val ox = originX * width
        val oy = originY * height
        val maxR = hypot(max(ox, width - ox), max(oy, height - oy)) + 16f
        val p = progress.coerceIn(0f, 1f)
        if (p >= 1f) return maxR
        val band = (width / COLS) * BAND_IN_COLS
        return (p * maxR - band * SOLID_LEAD_FRACTION).coerceAtLeast(0f)
    }
}

/**
 * High-frequency frame state kept in a holder so reads stay confined to the
 * draw phase (`Canvas` / `drawWithContent` / `graphicsLayer`) and never
 * recompose `HoldToAcceptButton` at 120Hz.
 */
private class SparkHoldFrameState {
    var progress by mutableFloatStateOf(0f)
    var nowSec by mutableFloatStateOf(0f)
    var originX = 0.5f
    var originY = 0.5f
    var drainFrom = 0f
    var drainElapsed = 0f
    var lastTickIndex = 0
}

/**
 * Opened by Move bitcoin in before a wallet's first mainnet vault deposit
 * (iOS `VaultDisclaimerSheet`): explains that PQSB vaults are unaudited
 * experimental code and requires a press-and-hold before continuing to Send.
 * No picture: the vault's open padlock grid is already behind the sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultDisclaimerSheet(
    onAccept: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val dismissAction = rememberSheetDismissAction(sheetState)
    CashuModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = CashuTheme.colors.compactSheetContainer,
    ) {
        CompactSheetContent {
            VaultDisclaimerContent(
                onAccept = {
                    dismissAction {
                        onDismiss()
                        onAccept()
                    }
                },
            )
        }
    }
}

/** The sheet's body, apart from the modal wrapper, for previews and tests. */
@Composable
internal fun VaultDisclaimerContent(
    onAccept: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 20.dp)
            .testTag(VaultDisclaimerTags.SHEET),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Experimental Vault",
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = "PQSB vaults are experimental and built on unaudited research code. Any funds you move in on mainnet could be lost. Only use an amount you are willing to lose.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }

        HoldToAcceptButton(
            title = "Hold to accept",
            hintTitle = "Keep holding",
            onComplete = onAccept,
            modifier = Modifier.testTag(VaultDisclaimerTags.ACCEPT),
        )
    }
}

/**
 * Full-width capsule with the Spark Field radial quantum-cell animation:
 * pressing wakes sparse rounded felt cells sparking along radial rays from the
 * exact thumb touch point as a solid inverted-ink core expands and locks in,
 * with accelerating haptic ticks. Releasing early snaps back cleanly on strong
 * ease-out and swaps the label in place to [hintTitle] with zero layout shift.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun HoldToAcceptButton(
    title: String,
    hintTitle: String,
    onComplete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val haptics = rememberWalletHaptics()
    val reduceMotion = rememberReducedMotion()
    val density = LocalDensity.current
    val currentOnComplete by rememberUpdatedState(onComplete)

    val frame = remember { SparkHoldFrameState() }
    val clipOvalPath = remember { Path() }
    var isHolding by remember { mutableStateOf(false) }
    var isDraining by remember { mutableStateOf(false) }
    var showingHint by remember { mutableStateOf(false) }
    var completed by remember { mutableStateOf(false) }
    var hintJob by remember { mutableStateOf<Job?>(null) }
    var settleJob by remember { mutableStateOf<Job?>(null) }

    val compressSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val releaseSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val pressScale by animateFloatAsState(
        targetValue = if (isHolding && !reduceMotion) 0.97f else 1f,
        animationSpec = if (isHolding) compressSpec else releaseSpec,
        label = "hold-press-scale",
    )

    val clockActive = isHolding || isDraining

    // One frame-synced clock drives fill progress, quantum spark flicker,
    // accelerating haptic ticks, and strong-ease-out drain — paused at 0Hz at rest.
    LaunchedEffect(clockActive, reduceMotion) {
        if (!clockActive) return@LaunchedEffect
        var lastNanos = 0L
        while (isActive && (isHolding || isDraining)) {
            withFrameNanos { frameNanos ->
                if (lastNanos == 0L) lastNanos = frameNanos
                val dt = ((frameNanos - lastNanos) / 1_000_000_000.0).toFloat().coerceIn(0f, 0.05f)
                lastNanos = frameNanos
                frame.nowSec = (frameNanos / 1_000_000_000.0).toFloat()

                if (isHolding && !completed) {
                    val next = (frame.progress + dt / (CashuMotion.HoldDurationMs / 1000f)).coerceAtMost(1f)
                    frame.progress = next
                    val ticks = CashuMotion.HoldSparkTicks
                    var reached = 0
                    for (mark in ticks) {
                        if (next >= mark) reached++
                    }
                    if (reached > frame.lastTickIndex) {
                        frame.lastTickIndex = reached
                        val intensity = 0.35f + 0.55f * (reached.toFloat() / ticks.size)
                        haptics.sparkTick(intensity)
                    }
                    if (next >= 1f) {
                        completed = true
                        isHolding = false
                        isDraining = false
                        showingHint = false
                        haptics.perform(WalletHaptic.Success)
                        settleJob?.cancel()
                        settleJob = scope.launch {
                            delay(CashuMotion.HoldCompleteSettleMs)
                            currentOnComplete()
                        }
                    }
                } else if (isDraining && !completed) {
                    frame.drainElapsed += dt
                    val u = (frame.drainElapsed / (CashuMotion.HoldResetMs / 1000f)).coerceIn(0f, 1f)
                    val eased = if (reduceMotion) {
                        CashuMotion.EaseOut.transform(u)
                    } else {
                        CashuMotion.StrongEaseOut.transform(u)
                    }
                    val next = (frame.drainFrom * (1f - eased)).coerceAtLeast(0f)
                    if (next < 0.001f || u >= 1f) {
                        frame.progress = 0f
                        isDraining = false
                    } else {
                        frame.progress = next
                    }
                }
            }
        }
    }

    fun cancelHold(showHint: Boolean) {
        if (!isHolding || completed) return
        isHolding = false
        frame.drainFrom = frame.progress
        frame.drainElapsed = 0f
        isDraining = frame.progress > 0.001f
        if (!isDraining) frame.progress = 0f
        if (showHint) {
            showingHint = true
            haptics.perform(WalletHaptic.Selection)
            hintJob?.cancel()
            hintJob = scope.launch {
                delay(CashuMotion.HoldHintDisplayMs)
                showingHint = false
            }
        }
    }

    fun startHold(normX: Float, normY: Float) {
        if (completed || isHolding) return
        hintJob?.cancel()
        hintJob = null
        showingHint = false
        // Keep the live origin when re-pressing mid-drain so the radial core
        // never teleports across the capsule.
        if (frame.progress <= 0.05f) {
            frame.originX = normX.coerceIn(0f, 1f)
            frame.originY = normY.coerceIn(0f, 1f)
        }
        isDraining = false
        isHolding = true
        frame.lastTickIndex = CashuMotion.HoldSparkTicks.count { frame.progress >= it }
        haptics.perform(WalletHaptic.LightImpact)
    }

    fun completeImmediately() {
        if (completed) return
        hintJob?.cancel()
        hintJob = null
        settleJob?.cancel()
        settleJob = null
        completed = true
        isHolding = false
        isDraining = false
        showingHint = false
        frame.progress = 1f
        haptics.perform(WalletHaptic.Success)
        currentOnComplete()
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                cancelHold(showHint = false)
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            hintJob?.cancel()
            settleJob?.cancel()
        }
    }

    val maxMovePx = with(density) { 28.dp.toPx() }
    val boundsSlopPx = with(density) { 24.dp.toPx() }

    val baseFill = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.11f)
    val baseInk = MaterialTheme.colorScheme.onSurface
    val activeFill = MaterialTheme.colorScheme.primary
    val activeInk = MaterialTheme.colorScheme.onPrimary

    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = ButtonMinHeight)
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .clip(CapsuleShape)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = title
                onClick(label = "Accept") {
                    completeImmediately()
                    true
                }
            }
            .pointerInput(completed) {
                if (completed) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    val h = size.height.toFloat().coerceAtLeast(1f)
                    startHold(down.position.x / w, down.position.y / h)
                    var cancelled = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id }
                        if (change == null || !change.pressed) {
                            break
                        }
                        val pos = change.position
                        val moved = hypot(pos.x - down.position.x, pos.y - down.position.y)
                        val outOfBounds = pos.x < -boundsSlopPx ||
                            pos.y < -boundsSlopPx ||
                            pos.x > size.width + boundsSlopPx ||
                            pos.y > size.height + boundsSlopPx
                        if (change.isConsumed || moved > maxMovePx || outOfBounds) {
                            cancelled = true
                            break
                        }
                    }
                    if (!completed) {
                        cancelHold(showHint = !cancelled)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        // Resting neutral capsule surface.
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(baseFill),
        )

        // Spark Field radial canvas: reads frame state strictly in the draw
        // phase so Compose skips recomposition completely during the hold.
        if (isHolding || isDraining || completed) {
            Canvas(modifier = Modifier.matchParentSize()) {
                drawSparkField(
                    progress = frame.progress,
                    originX = frame.originX,
                    originY = frame.originY,
                    nowSec = frame.nowSec,
                    isHolding = isHolding,
                    reduceMotion = reduceMotion,
                    ink = activeFill,
                )
            }
        }

        HoldButtonLabel(
            title = title,
            hintTitle = hintTitle,
            showingHint = showingHint,
            color = baseInk,
            reduceMotion = reduceMotion,
        )

        // Always mounted so rapid tap->hold sequences keep both label pairs in
        // lockstep; clipped in the draw phase to the exact solid core radius
        // with a reused Path (zero per-frame allocations).
        Box(
            modifier = Modifier
                .matchParentSize()
                .graphicsLayer {
                    val p = frame.progress.coerceIn(0f, 1f)
                    alpha = if (reduceMotion) p else if (p > 0.001f) 1f else 0f
                }
                .drawWithContent {
                    val p = frame.progress.coerceIn(0f, 1f)
                    if (p <= 0.001f) return@drawWithContent
                    if (reduceMotion || p >= 1f) {
                        drawContent()
                        return@drawWithContent
                    }
                    val solidR = SparkFieldMetrics.solidRadius(
                        width = size.width,
                        height = size.height,
                        originX = frame.originX,
                        originY = frame.originY,
                        progress = p,
                    )
                    if (solidR <= 0f) return@drawWithContent
                    val ox = frame.originX * size.width
                    val oy = frame.originY * size.height
                    clipOvalPath.reset()
                    clipOvalPath.addOval(Rect(ox - solidR, oy - solidR, ox + solidR, oy + solidR))
                    clipPath(clipOvalPath) {
                        this@drawWithContent.drawContent()
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            HoldButtonLabel(
                title = title,
                hintTitle = hintTitle,
                showingHint = showingHint,
                color = activeInk,
                reduceMotion = reduceMotion,
            )
        }
    }
}

private fun DrawScope.drawSparkField(
    progress: Float,
    originX: Float,
    originY: Float,
    nowSec: Float,
    isHolding: Boolean,
    reduceMotion: Boolean,
    ink: Color,
) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return

    if (reduceMotion) {
        if (progress > 0f) drawRect(color = ink.copy(alpha = progress.coerceIn(0f, 1f)))
        return
    }

    val cols = SparkFieldMetrics.COLS
    val rows = SparkFieldMetrics.ROWS
    val pitchX = w / cols
    val pitchY = h / rows
    val ox = originX * w
    val oy = originY * h
    val maxR = hypot(max(ox, w - ox), max(oy, h - oy)) + 16f
    val radius = progress * maxR
    val band = pitchX * SparkFieldMetrics.BAND_IN_COLS
    val solidR = SparkFieldMetrics.solidRadius(w, h, originX, originY, progress)
    val tick = (max(0f, nowSec) / 0.058f).toLong()
    val slowTick = tick / 2L

    if (solidR > 0f) {
        drawCircle(color = ink, radius = solidR, center = Offset(ox, oy))
    }

    val activeVis = min(1f, progress * 9f + if (isHolding) 0.45f else 0f)
    if (activeVis <= 0.005f) return

    for (r in 0 until rows) {
        val cy = (r + 0.5f) * pitchY
        val dy = cy - oy
        for (c in 0 until cols) {
            val cx = (c + 0.5f) * pitchX
            val dx = cx - ox
            val d = hypot(dx, dy)
            if (d + pitchX * 0.45f < solidR) continue

            val idx = (r * cols + c).toLong()
            val rand = sparkHash01(idx, tick)
            val slowRand = sparkHash01(idx, slowTick)

            if (d < radius) {
                val t = min(1f, (radius - d) / (band * 0.4f))
                val ratio = 0.65f + 0.45f * t
                val cw = pitchX * ratio
                val ch = pitchY * ratio
                val cr = min(cw, ch) * 0.28f
                drawRoundRect(
                    color = ink.copy(alpha = 0.78f + 0.22f * t),
                    topLeft = Offset(cx - cw / 2f, cy - ch / 2f),
                    size = Size(cw, ch),
                    cornerRadius = CornerRadius(cr, cr),
                )
            } else {
                val ahead = (d - radius) / max(1f, maxR - radius)
                val angle = atan2(dy.toDouble(), dx.toDouble())
                val ray = (0.5 + 0.5 * cos(angle * 7.0 + nowSec.toDouble() * 6.0)).toFloat()
                val proximity = max(0f, 1f - ahead).toDouble().pow(1.6).toFloat()
                val threshold = 0.92f - proximity * 0.52f - progress * 0.20f - ray * 0.10f

                if (rand > threshold) {
                    val hot = slowRand > 0.62f || proximity > 0.65f
                    val alpha = min(1f, (if (hot) 0.42f + proximity * 0.58f else 0.16f + proximity * 0.34f) * activeVis)
                    val ratio = if (hot) 0.60f + proximity * 0.26f else 0.54f
                    val cw = pitchX * ratio
                    val ch = pitchY * ratio
                    val cr = min(cw, ch) * 0.28f

                    if (hot) {
                        val haloW = cw * 1.7f
                        val haloH = ch * 1.7f
                        val haloCr = cr * 1.5f
                        drawRoundRect(
                            color = ink.copy(alpha = 0.18f * max(0.35f, proximity) * activeVis),
                            topLeft = Offset(cx - haloW / 2f, cy - haloH / 2f),
                            size = Size(haloW, haloH),
                            cornerRadius = CornerRadius(haloCr, haloCr),
                        )
                    }
                    drawRoundRect(
                        color = ink.copy(alpha = alpha),
                        topLeft = Offset(cx - cw / 2f, cy - ch / 2f),
                        size = Size(cw, ch),
                        cornerRadius = CornerRadius(cr, cr),
                    )
                }
            }
        }
    }
}

private fun sparkHash01(index: Long, tick: Long): Float {
    var x = ((index * 374_761_393L + tick * 668_265_263L) xor 0x5bf0_3635L).toInt()
    x = (x xor (x ushr 13)) * 1_274_126_177
    val v = (x xor (x ushr 16)).toLong() and 0xffff_ffffL
    return (v.toDouble() / 4_294_967_295.0).toFloat()
}

/**
 * Both labels occupy the same Box so swapping between [title] and [hintTitle]
 * never shifts the button's height or width.
 */
@Composable
private fun HoldButtonLabel(
    title: String,
    hintTitle: String,
    showingHint: Boolean,
    color: Color,
    reduceMotion: Boolean,
) {
    val density = LocalDensity.current
    val maxBlurPx = if (!reduceMotion && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        with(density) { 2.dp.toPx() }
    } else {
        0f
    }

    val titleAlpha by animateFloatAsState(
        targetValue = if (showingHint) 0f else 1f,
        animationSpec = if (reduceMotion) CashuMotion.reducedFade() else if (showingHint) labelOut() else labelIn(),
        label = "hold-title-alpha",
    )
    val hintAlpha by animateFloatAsState(
        targetValue = if (showingHint) 1f else 0f,
        animationSpec = if (reduceMotion) CashuMotion.reducedFade() else if (showingHint) labelIn() else labelOut(),
        label = "hold-hint-alpha",
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = CashuTheme.spacing.section, vertical = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = title,
            style = CashuTheme.type.buttonLabel,
            color = color,
            textAlign = TextAlign.Center,
            modifier = Modifier.graphicsLayer {
                alpha = titleAlpha
                val radius = maxBlurPx * (1f - titleAlpha)
                renderEffect = if (titleAlpha > 0.01f && radius > 0.05f) {
                    BlurEffect(radius, radius, TileMode.Decal)
                } else {
                    null
                }
            },
        )
        Text(
            text = hintTitle,
            style = CashuTheme.type.buttonLabel,
            color = color,
            textAlign = TextAlign.Center,
            modifier = Modifier.graphicsLayer {
                alpha = hintAlpha
                val radius = maxBlurPx * (1f - hintAlpha)
                renderEffect = if (hintAlpha > 0.01f && radius > 0.05f) {
                    BlurEffect(radius, radius, TileMode.Decal)
                } else {
                    null
                }
            },
        )
    }
}
