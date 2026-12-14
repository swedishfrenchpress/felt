package com.swedishfrenchpress.felt.ui.onboarding

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swedishfrenchpress.felt.Core.WalletHaptic
import com.swedishfrenchpress.felt.Core.WalletHapticPerformer
import com.swedishfrenchpress.felt.Core.rememberWalletHaptics
import com.swedishfrenchpress.felt.ui.blocks.CheckGridSpec
import com.swedishfrenchpress.felt.ui.blocks.VaultGrid
import com.swedishfrenchpress.felt.ui.components.rememberPressScale
import com.swedishfrenchpress.felt.ui.theme.FeltTheme
import com.swedishfrenchpress.felt.ui.theme.atSize
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

// MARK: - Easing curves (matching iOS & $review-animations standards)

internal val SealEaseOut = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)
internal val SealEaseInOut = CubicBezierEasing(0.77f, 0f, 0.175f, 1f)

// MARK: - Cell Patterns

/**
 * The 9x9 cell matrices drawn in Seal onboarding — exact Android twin of iOS
 * `SealCellPattern` (`SealCellGrid.swift`), sharing [VaultGrid] and [CheckGridSpec].
 */
internal object SealCellPattern {
    const val FULL_COUNT = 81
    const val VAULT_COUNT = VaultGrid.COUNT

    val fRows: List<String> = listOf(
        ".........",
        "...####..",
        "...#..#..",
        "..###....",
        "...#.....",
        "...#.....",
        "...#.....",
        "...#.....",
        ".........",
    )

    val openLockRows: List<String> = VaultGrid.openRows
    val closedLockRows: List<String> = VaultGrid.lockRows
    val checkRows: List<String> = CheckGridSpec.checkRows

    /** The `f` in the order it is written: tick, hook, stem, crossbar. */
    val fOrder: List<Int> = listOf(
        2 to 6, 1 to 6, 1 to 5, 1 to 4, 1 to 3,
        2 to 3, 3 to 3, 4 to 3, 5 to 3, 6 to 3, 7 to 3,
        3 to 2, 3 to 4,
    ).map { (r, c) -> r * 9 + c }

    val fOrderIndex: Map<Int, Int> = fOrder.withIndex().associate { (order, idx) -> idx to order }

    val checkOrderIndex: Map<Int, Int> = CheckGridSpec.strokeOrder

    fun rowOf(index: Int): Int = index / 9

    fun columnOf(index: Int, count: Int): Int {
        val row = index / 9
        return if (count == VAULT_COUNT && row == 8) index - 72 + 1 else index % 9
    }

    fun isActive(index: Int, rows: List<String>, count: Int): Boolean {
        val r = rowOf(index)
        val c = columnOf(index, count)
        return rows[r][c] == '#'
    }

    fun enterOffset(index: Int): Double = ((index * 37) % 23) / 23.0 * 0.5

    fun easeOutCubic(u: Double): Double {
        val x = u.coerceIn(0.0, 1.0)
        return 1.0 - (1.0 - x).pow(3)
    }

    fun strongEaseOut(u: Double): Double {
        val x = u.coerceIn(0.0, 1.0)
        return 1.0 - (1.0 - x).pow(4)
    }

    fun randomLitSet(seed: Long, count: Int, litCount: Int = 10): Set<Int> {
        var state = if (seed == 0L) -7046029254386353131L else seed
        val lit = HashSet<Int>(litCount * 2)
        while (lit.size < litCount) {
            state = state xor (state ushr 12)
            state = state xor (state shl 25)
            state = state xor (state ushr 27)
            val value = state * 2685821657736338717L
            val mod = ((value ushr 1) % count.toLong()).toInt()
            lit.add(mod)
        }
        return lit
    }
}

// MARK: - Grid Mode

internal sealed interface SealGridMode {
    data object WelcomeF : SealGridMode
    data class Flicker(val count: Int) : SealGridMode
    data class OpenPadlock(val animatedEntrance: Boolean) : SealGridMode
    data class ClosedPadlock(val pulse: Boolean) : SealGridMode
    data object SealPadlock : SealGridMode
    data class FoundCheck(val animated: Boolean = true) : SealGridMode
}

// MARK: - Hold-to-Seal Controller

enum class SealHoldSource { Canvas, Button }

/**
 * Shared hold-to-seal state driven by both the 220dp padlock canvas and the
 * bottom `Hold to Seal` primary CTA. Exact Android twin of iOS `SealHoldController`.
 */
@Stable
class SealHoldState {
    var isHolding by mutableStateOf(false)
        private set
    var progress by mutableDoubleStateOf(0.0)
        private set
    var isSealed by mutableStateOf(false)
        private set
    var sealedAtNanos by mutableLongStateOf(0L)
        private set
    var activeSource by mutableStateOf<SealHoldSource?>(null)
        private set

    internal var drainFrom = 0.0
    internal var drainElapsed = 0.0
    internal var lastTickedRow = -1

    private var onSealedCallback: (() -> Unit)? = null

    fun setOnSealed(callback: () -> Unit) {
        onSealedCallback = callback
    }

    fun reset() {
        isHolding = false
        progress = 0.0
        isSealed = false
        sealedAtNanos = 0L
        activeSource = null
        drainFrom = 0.0
        drainElapsed = 0.0
        lastTickedRow = -1
    }

    fun beginHold(source: SealHoldSource, haptics: WalletHapticPerformer) {
        if (isSealed || isHolding) return
        isHolding = true
        activeSource = source
        lastTickedRow = (progress * 8.0).toInt() - 1
        haptics.perform(WalletHaptic.LightImpact)
    }

    fun endHold() {
        if (!isHolding) return
        isHolding = false
        activeSource = null
        if (!isSealed) {
            drainFrom = progress
            drainElapsed = 0.0
        }
    }

    /** Accessible one-tap completion for TalkBack / Switch Access users. */
    fun completeImmediately(haptics: WalletHapticPerformer) {
        if (isSealed) return
        isHolding = false
        activeSource = null
        progress = 1.0
        finishSeal(haptics)
    }

    fun stop() {
        isHolding = false
        activeSource = null
    }

    internal fun step(dtSeconds: Double, nowNanos: Long, haptics: WalletHapticPerformer) {
        if (isSealed) return
        val dt = dtSeconds.coerceIn(0.0, 0.048)
        if (isHolding) {
            progress = (progress + dt / FILL_DURATION).coerceIn(0.0, 1.0)
            val filledRow = (progress * 8.0).toInt()
            if (filledRow > lastTickedRow && filledRow < 8) {
                lastTickedRow = filledRow
                haptics.perform(WalletHaptic.Selection)
            }
            if (progress >= 1.0) {
                isHolding = false
                activeSource = null
                finishSeal(haptics)
            }
        } else if (progress > 0.0) {
            drainElapsed += dt
            val u = (drainElapsed / DRAIN_DURATION).coerceIn(0.0, 1.0)
            progress = drainFrom * (1.0 - SealCellPattern.easeOutCubic(u))
            if (progress < 0.001) {
                progress = 0.0
            }
        }
    }

    private fun finishSeal(haptics: WalletHapticPerformer) {
        isSealed = true
        sealedAtNanos = System.nanoTime()
        haptics.perform(WalletHaptic.Success)
        onSealedCallback?.invoke()
    }

    companion object {
        const val FILL_DURATION = 1.3
        const val DRAIN_DURATION = 0.22
    }
}

@Composable
internal fun rememberSealHoldState(): SealHoldState {
    val state = remember { SealHoldState() }
    val haptics = rememberWalletHaptics()
    val running by remember(state) {
        derivedStateOf { (state.isHolding || state.progress > 0.0) && !state.isSealed }
    }
    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        var lastNanos = System.nanoTime()
        while ((state.isHolding || state.progress > 0.0) && !state.isSealed) {
            withFrameNanos { frameNanos ->
                val dt = (frameNanos - lastNanos) / 1e9
                lastNanos = frameNanos
                state.step(dt, frameNanos, haptics)
            }
        }
    }
    return state
}

// MARK: - Tactile Ripple

private data class CellRipple(
    val gridX: Double,
    val gridY: Double,
    val startedAtNanos: Long,
) {
    companion object {
        const val DURATION_SEC = 0.28
        const val DURATION_NANOS = 280_000_000L
    }
}

private const val PADLOCK_REST_LEVEL = (0.55 - 0.2) / 0.8

// MARK: - Seal Cell Grid Composable

/**
 * The centred 220dp interactive cell grid at the heart of Seal onboarding.
 * Responds to frame-0 touch-down with additive ripples; in [SealGridMode.SealPadlock],
 * holding fills the open padlock from bottom to top and snaps the shackle shut.
 */
@Composable
internal fun SealCellGrid(
    mode: SealGridMode,
    modifier: Modifier = Modifier,
    size: Dp = 220.dp,
    interactive: Boolean = true,
    holdState: SealHoldState? = null,
) {
    val reduceMotion = rememberReducedMotion()
    val inspection = LocalInspectionMode.current
    val still = reduceMotion || inspection
    val haptics = rememberWalletHaptics()
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val ink = MaterialTheme.colorScheme.onBackground
    val foundGreen = if (dark) Color(0xFF30D158) else Color(0xFF34C759)

    var nowNanos by remember { mutableLongStateOf(System.nanoTime()) }
    var modeStartedNanos by remember { mutableLongStateOf(System.nanoTime()) }
    var prevMode by remember { mutableStateOf<SealGridMode?>(null) }
    var decayFromLit by remember { mutableStateOf<Set<Int>>(emptySet()) }
    val ripples = remember { mutableStateListOf<CellRipple>() }

    // Capture last flicker cells when transitioning Flicker -> FoundCheck
    LaunchedEffect(mode) {
        val now = System.nanoTime()
        val previous = prevMode
        decayFromLit = if (previous is SealGridMode.Flicker && mode is SealGridMode.FoundCheck && mode.animated && !still) {
            val tick = (now / 90_000_000L)
            SealCellPattern.randomLitSet(tick, previous.count)
        } else {
            emptySet()
        }
        prevMode = mode
        modeStartedNanos = now
        nowNanos = now
    }

    // Drive frame clock only when something is actively moving on the grid.
    val isSealedRecoil = mode is SealGridMode.SealPadlock && holdState?.isSealed == true && !still
    val isHoldingOrDraining by remember(mode, holdState) {
        derivedStateOf {
            mode is SealGridMode.SealPadlock && holdState != null &&
                (holdState.isHolding || (holdState.progress > 0.0 && !holdState.isSealed))
        }
    }
    val hasRipples by remember { derivedStateOf { ripples.isNotEmpty() } }

    LaunchedEffect(mode, still, isSealedRecoil, isHoldingOrDraining, hasRipples) {
        val modeDurationNanos = when {
            still -> 0L
            mode is SealGridMode.WelcomeF -> 1_350_000_000L
            mode is SealGridMode.OpenPadlock && mode.animatedEntrance -> 920_000_000L
            mode is SealGridMode.ClosedPadlock && mode.pulse -> 1_450_000_000L
            mode is SealGridMode.FoundCheck && mode.animated ->
                ((0.15 + SealCellPattern.checkOrderIndex.size * 0.04 + 0.32) * 1e9).toLong()
            else -> 0L
        }
        val modeEnd = modeStartedNanos + modeDurationNanos
        val recoilEnd = if (isSealedRecoil) holdState.sealedAtNanos + 360_000_000L else 0L

        while (true) {
            val now = System.nanoTime()
            nowNanos = now
            // Prune finished ripples
            var i = ripples.lastIndex
            while (i >= 0) {
                if (now - ripples[i].startedAtNanos >= CellRipple.DURATION_NANOS) {
                    ripples.removeAt(i)
                }
                i--
            }
            val needsVsync = now < modeEnd ||
                now < recoilEnd ||
                ripples.isNotEmpty() ||
                (mode is SealGridMode.SealPadlock && holdState != null &&
                    (holdState.isHolding || (holdState.progress > 0.0 && !holdState.isSealed)))
            val flickerOnly = !needsVsync && mode is SealGridMode.Flicker && !inspection
            if (!needsVsync && !flickerOnly) break
            if (flickerOnly) {
                delay(if (reduceMotion) 450L else 90L)
                nowNanos = System.nanoTime()
            } else {
                withFrameNanos { nowNanos = System.nanoTime() }
            }
        }
    }

    val isHoldingCanvas = mode is SealGridMode.SealPadlock && holdState?.isHolding == true
    val pressScale by animateFloatAsState(
        targetValue = if (!reduceMotion && isHoldingCanvas) 0.97f else 1f,
        animationSpec = tween(
            durationMillis = if (isHoldingCanvas) 90 else 160,
            easing = SealEaseOut,
        ),
        label = "seal-canvas-press",
    )

    val currentMode by rememberUpdatedState(mode)
    val currentHoldState by rememberUpdatedState(holdState)
    val currentStill by rememberUpdatedState(still)

    val description = when (mode) {
        SealGridMode.WelcomeF -> "felt"
        is SealGridMode.Flicker -> "Working"
        is SealGridMode.OpenPadlock -> "An open padlock"
        is SealGridMode.ClosedPadlock -> "A closed padlock"
        SealGridMode.SealPadlock -> if (holdState?.isSealed == true) {
            "A closed padlock"
        } else {
            "An open padlock. Hold to seal your wallet"
        }
        is SealGridMode.FoundCheck -> "Wallet restored"
    }

    val touchModifier = if (interactive) {
        Modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val m = currentMode
                val hc = currentHoldState
                if (!currentStill) {
                    val pitch = min(this.size.width, this.size.height) / 9.0
                    val gx = down.position.x / pitch - 0.5
                    val gy = down.position.y / pitch - 0.5
                    ripples.add(CellRipple(gx, gy, System.nanoTime()))
                }
                if (m is SealGridMode.SealPadlock && hc != null && !hc.isSealed) {
                    hc.beginHold(SealHoldSource.Canvas, haptics)
                } else {
                    haptics.perform(WalletHaptic.LightImpact)
                }
                waitForUpOrCancellation()
                if (currentMode is SealGridMode.SealPadlock) {
                    currentHoldState?.endHold()
                }
            }
        }
    } else {
        Modifier
    }

    val semanticsModifier = Modifier.clearAndSetSemantics {
        contentDescription = description
        if (mode is SealGridMode.SealPadlock && holdState != null && !holdState.isSealed) {
            role = Role.Button
            onClick(label = "Seal wallet") {
                holdState.completeImmediately(haptics)
                true
            }
        }
    }

    Canvas(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                // Single continuous recoil on seal: 0.97 -> 1.035 -> 1.0 over 280ms.
                // Bypass pressScale once sealed so the two scales never multiply into a 0.94 dip.
                val s = if (!still && mode is SealGridMode.SealPadlock && holdState?.isSealed == true) {
                    val elapsed = (nowNanos - holdState.sealedAtNanos) / 1e9
                    val dur = 0.28
                    if (elapsed >= 0.0 && elapsed < dur) {
                        val u = elapsed / dur
                        val peakAt = 0.36
                        if (u < peakAt) {
                            val t = SealEaseOut.transform((u / peakAt).toFloat())
                            0.97f + (1.035f - 0.97f) * t
                        } else {
                            val t = SealEaseOut.transform(((u - peakAt) / (1.0 - peakAt)).toFloat())
                            1.035f - 0.035f * t
                        }
                    } else {
                        1f
                    }
                } else {
                    pressScale
                }
                scaleX = s
                scaleY = s
            }
            .then(touchModifier)
            .then(semanticsModifier),
    ) {
        val count = when (mode) {
            SealGridMode.WelcomeF -> SealCellPattern.FULL_COUNT
            is SealGridMode.Flicker -> mode.count
            else -> SealCellPattern.VAULT_COUNT
        }
        val restAlpha = when (mode) {
            SealGridMode.WelcomeF -> if (dark) 0.16 else 0.09
            is SealGridMode.Flicker, is SealGridMode.FoundCheck -> 0.26
            else -> 0.20
        }
        val baseCellRatio = when (mode) {
            is SealGridMode.Flicker, is SealGridMode.FoundCheck -> 0.58
            else -> 0.62
        }

        val pitch = min(this.size.width, this.size.height) / 9f
        val originX = (this.size.width - pitch * 9f) / 2f
        val originY = (this.size.height - pitch * 9f) / 2f
        val now = nowNanos
        val elapsed = max(0.0, (now - modeStartedNanos) / 1e9)

        val flickerLit: Set<Int> = if (mode is SealGridMode.Flicker) {
            val rateNs = if (reduceMotion) 450_000_000L else 90_000_000L
            SealCellPattern.randomLitSet(now / rateNs, count)
        } else {
            emptySet()
        }

        for (index in 0 until count) {
            val row = SealCellPattern.rowOf(index)
            val col = SealCellPattern.columnOf(index, count)
            var vis = 1.0
            var lvl = 0.0
            var cellScale = baseCellRatio
            var green = 0.0

            when (mode) {
                SealGridMode.WelcomeF -> {
                    val order = SealCellPattern.fOrderIndex[index]
                    if (still) {
                        vis = 1.0
                        if (order != null) {
                            lvl = 1.0
                            cellScale = 0.92
                        }
                    } else {
                        vis = ((elapsed - SealCellPattern.enterOffset(index) * 0.72) / 0.22).coerceIn(0.0, 1.0)
                        if (order != null) {
                            val strokeAt = 0.38
                            val fuseAt = strokeAt + SealCellPattern.fOrder.size * 0.028 + 0.20
                            lvl = SealCellPattern.easeOutCubic((elapsed - strokeAt - order * 0.028) / 0.20)
                            val fuseU = SealCellPattern.easeOutCubic((elapsed - fuseAt) / 0.24)
                            cellScale = 0.62 + 0.30 * fuseU
                        }
                    }
                }

                is SealGridMode.Flicker -> {
                    lvl = if (index in flickerLit) 1.0 else 0.0
                }

                is SealGridMode.OpenPadlock -> {
                    if (mode.animatedEntrance && !still) {
                        vis = ((elapsed - SealCellPattern.enterOffset(index)) / 0.26).coerceIn(0.0, 1.0)
                    }
                    lvl = if (SealCellPattern.isActive(index, SealCellPattern.openLockRows, count)) {
                        PADLOCK_REST_LEVEL
                    } else {
                        0.0
                    }
                }

                is SealGridMode.ClosedPadlock -> {
                    val isLock = SealCellPattern.isActive(index, SealCellPattern.closedLockRows, count)
                    if (isLock) {
                        if (mode.pulse && !still) {
                            val u = (elapsed - 0.16 - row * 0.035) / 0.85
                            val rise = if (u > 0.0 && u < 1.0) {
                                if (u < 0.22) {
                                    SealCellPattern.easeOutCubic(u / 0.22)
                                } else {
                                    1.0 - SealCellPattern.easeOutCubic((u - 0.22) / 0.78)
                                }
                            } else {
                                0.0
                            }
                            lvl = PADLOCK_REST_LEVEL + (1.0 - PADLOCK_REST_LEVEL) * rise
                        } else {
                            lvl = PADLOCK_REST_LEVEL
                        }
                    }
                }

                SealGridMode.SealPadlock -> {
                    val isOpen = SealCellPattern.isActive(index, SealCellPattern.openLockRows, count)
                    val isShut = SealCellPattern.isActive(index, SealCellPattern.closedLockRows, count)
                    val p = holdState?.progress ?: 0.0
                    val sealed = holdState?.isSealed == true
                    if (sealed) {
                        val sealElapsed = holdState?.let { max(0.0, (now - it.sealedAtNanos) / 1e9) } ?: 1.0
                        val u = if (still) 1.0 else SealCellPattern.easeOutCubic(sealElapsed / 0.22)
                        val from = if (isOpen) 1.0 else 0.0
                        val to = if (isShut) 1.0 else 0.0
                        lvl = from + (to - from) * u
                        cellScale = if (still) 0.62 else 0.70 - 0.08 * u
                    } else if (isOpen) {
                        val fillU = (p * 8.0 - (7 - row)).coerceIn(0.0, 1.0)
                        lvl = PADLOCK_REST_LEVEL + (1.0 - PADLOCK_REST_LEVEL) * fillU
                        cellScale = if (still) 0.62 else 0.62 + 0.08 * fillU
                    }
                }

                is SealGridMode.FoundCheck -> {
                    val order = SealCellPattern.checkOrderIndex[index]
                    if (still || !mode.animated) {
                        if (order != null) {
                            green = 1.0
                            cellScale = baseCellRatio * 1.30
                        }
                    } else {
                        if (index in decayFromLit) {
                            lvl = max(0.0, 1.0 - elapsed / 0.18)
                        }
                        if (order != null) {
                            val u = ((elapsed - 0.15 - order * 0.04) / 0.24).coerceIn(0.0, 1.0)
                            val e = SealCellPattern.easeOutCubic(u)
                            green = e
                            cellScale = baseCellRatio * (1.0 + 0.30 * e)
                        }
                    }
                }
            }

            // Additive touch ripples
            var fx = 0.0
            if (ripples.isNotEmpty()) {
                val dc = col.toDouble()
                val dr = row.toDouble()
                for (rIdx in 0 until ripples.size) {
                    val rp = ripples[rIdx]
                    val dtSec = (now - rp.startedAtNanos) / 1e9
                    if (dtSec >= 0.0 && dtSec < CellRipple.DURATION_SEC) {
                        val u = dtSec / CellRipple.DURATION_SEC
                        val ring = (dtSec * 1000.0) / 42.0
                        val fade = 1.0 - SealCellPattern.easeOutCubic(u)
                        val dist = hypot(dc - rp.gridX, dr - rp.gridY)
                        val band = max(0.0, 1.0 - abs(dist - ring) / 1.2)
                        fx += band * fade
                    }
                }
                fx = min(1.0, fx)
            }

            val side = (pitch * cellScale * (1.0 - 0.14 * fx)).toFloat()
            val cx = originX + (col + 0.5f) * pitch
            val cy = originY + (row + 0.5f) * pitch
            val topLeft = Offset(cx - side / 2f, cy - side / 2f)
            val corner = CornerRadius(side * 0.28f)
            val alpha = (vis * (restAlpha + (1.0 - restAlpha) * min(1.0, lvl + 0.45 * fx))).toFloat()

            if (green < 1.0) {
                drawRoundRect(
                    color = ink.copy(alpha = (alpha * (1.0 - green)).toFloat()),
                    topLeft = topLeft,
                    size = Size(side, side),
                    cornerRadius = corner,
                )
            }
            if (green > 0.0) {
                drawRoundRect(
                    color = foundGreen.copy(alpha = (vis * green).toFloat()),
                    topLeft = topLeft,
                    size = Size(side, side),
                    cornerRadius = corner,
                )
            }
        }
    }
}

// MARK: - Cell-Word & 12-Tile Grids

/**
 * A single seed word: 5 rounded vault cells when hidden, monospaced text when
 * revealed. While hidden, the real word string is never composed into the tree.
 */
@Composable
internal fun SealCellWord(
    word: String,
    shown: Boolean,
    delayMs: Int = 0,
    instant: Boolean = false,
) {
    val reduceMotion = rememberReducedMotion()
    val wordAlpha by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = if (instant || !shown) {
            tween(0)
        } else {
            tween(
                durationMillis = 180,
                delayMillis = if (reduceMotion) 0 else delayMs,
                easing = SealEaseOut,
            )
        },
        label = "cell-word-alpha",
    )
    val cellsAlpha by animateFloatAsState(
        targetValue = if (shown) 0f else 1f,
        animationSpec = if (instant) {
            tween(0)
        } else {
            tween(
                durationMillis = if (reduceMotion) 180 else 140,
                delayMillis = if (reduceMotion) 0 else delayMs,
                easing = SealEaseOut,
            )
        },
        label = "cell-dots-alpha",
    )
    val cellsScale by animateFloatAsState(
        targetValue = if (shown && !reduceMotion && !instant) 0.9f else 1f,
        animationSpec = if (instant) {
            tween(0)
        } else {
            tween(
                durationMillis = 140,
                delayMillis = if (reduceMotion) 0 else delayMs,
                easing = SealEaseOut,
            )
        },
        label = "cell-dots-scale",
    )

    val dotColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.20f)

    Box(
        modifier = Modifier.height(22.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.graphicsLayer {
                transformOrigin = TransformOrigin(0f, 0.5f)
                alpha = cellsAlpha
                scaleX = cellsScale
                scaleY = cellsScale
            },
        ) {
            repeat(5) {
                Box(
                    Modifier
                        .size(9.dp)
                        .clip(RoundedCornerShape(2.5.dp))
                        .background(dotColor),
                )
            }
        }
        Text(
            text = if (shown) word else "",
            style = FeltTheme.type.monoBody.atSize(16.sp).copy(fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.graphicsLayer { alpha = wordAlpha },
        )
    }
}

/** Twelve tap-to-reveal tiles for Seal's seed backup step (3×4 grid). */
@Composable
internal fun SealSeedTilesGrid(
    words: List<String>,
    openIndex: Int?,
    allShown: Boolean,
    seenIndices: Set<Int>,
    onTap: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tileSurface = MaterialTheme.colorScheme.surfaceContainerHigh
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (row in 0 until 4) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (col in 0 until 3) {
                    val index = row * 3 + col
                    val shown = allShown || openIndex == index
                    val word = words.getOrElse(index) { "" }
                    val seen = index in seenIndices
                    val interaction = remember { MutableInteractionSource() }
                    val scale by rememberPressScale(interaction)
                    val numberColor by animateColorAsState(
                        targetValue = if (seen) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        animationSpec = tween(180, easing = SealEaseOut),
                        label = "seed-tile-num",
                    )

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .height(54.dp)
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                            }
                            .clip(RoundedCornerShape(12.dp))
                            .background(tileSurface)
                            .clickable(
                                interactionSource = interaction,
                                indication = null,
                                role = Role.Button,
                                onClick = { onTap(index) },
                            )
                            .clearAndSetSemantics {
                                contentDescription = if (shown) {
                                    "Word ${index + 1}, $word"
                                } else {
                                    "Word ${index + 1}, hidden"
                                }
                                role = Role.Button
                                onClick(label = if (shown) "Hide" else "Reveal") {
                                    onTap(index)
                                    true
                                }
                            }
                            .testTag("onboarding-seed-tile-${index + 1}")
                            .padding(horizontal = 12.dp),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = "${index + 1}",
                            style = FeltTheme.type.monoCaption,
                            color = numberColor,
                        )
                        Spacer(Modifier.height(1.dp))
                        SealCellWord(
                            word = word,
                            shown = shown,
                            delayMs = if (allShown) index * 15 else 0,
                        )
                    }
                }
            }
        }
    }
}

/** Twelve cell progress dots tracking how many seed words the user has viewed. */
@Composable
internal fun SealSeenCounter(
    seenCount: Int,
    total: Int = 12,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.clearAndSetSemantics {
            contentDescription = "$seenCount of $total words viewed"
        },
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (index in 0 until total) {
            val dotColor by animateColorAsState(
                targetValue = if (index < seenCount) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)
                },
                animationSpec = tween(180, easing = SealEaseOut),
                label = "seen-dot-$index",
            )
            Box(
                Modifier
                    .size(8.dp)
                    .clip(RoundedCornerShape(2.2.dp))
                    .background(dotColor),
            )
        }
    }
}

/** Twelve live-filled tiles for Seal's 12-word restore step. */
@Composable
internal fun SealRestoreTilesGrid(
    words: List<String>,
    activeIndex: Int,
    isComplete: Boolean,
    isBatchFill: Boolean,
    onSelectSlot: (Int) -> Unit,
    modifier: Modifier = Modifier,
    isReviewing: Boolean = false,
) {
    val restingSurface = MaterialTheme.colorScheme.surfaceContainerHigh
    val activeSurface = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.13f)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (row in 0 until 4) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (col in 0 until 3) {
                    val index = row * 3 + col
                    val word = words.getOrElse(index) { "" }
                    val isActive = !isComplete && !isReviewing && index == activeIndex
                    val isFilled = word.isNotEmpty() && (index != activeIndex || isComplete || isReviewing)
                    val bg by animateColorAsState(
                        targetValue = if (isActive) activeSurface else restingSurface,
                        animationSpec = tween(180, easing = SealEaseOut),
                        label = "restore-tile-bg",
                    )

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .height(54.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(bg)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Button,
                                onClick = { onSelectSlot(index) },
                            )
                            .clearAndSetSemantics {
                                contentDescription = if (isFilled) {
                                    "Word ${index + 1}, $word"
                                } else {
                                    "Word ${index + 1}, empty"
                                }
                                role = Role.Button
                                onClick(label = "Edit") {
                                    onSelectSlot(index)
                                    true
                                }
                            }
                            .padding(horizontal = 12.dp),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = "${index + 1}",
                            style = FeltTheme.type.monoCaption,
                            color = if (isActive || isFilled) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                        Spacer(Modifier.height(1.dp))
                        SealCellWord(
                            word = word,
                            shown = isFilled,
                            delayMs = if (isBatchFill) index * 12 else 0,
                            instant = !isBatchFill,
                        )
                    }
                }
            }
        }
    }
}
