package com.swedishfrenchpress.felt.ui.onboarding

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// MARK: Onboarding handoff (Seal)
//
// Seal's closing beat: the 220dp cell grid (closed padlock or green check)
// flies from its measured stage frame down into the centre Wallet tab over
// 360ms (`SealEaseInOut`), scaling to 0.22 (~48dp) while the background scrim
// dissolves to reveal the live wallet beneath. No ribbons, no curtain.

internal enum class OnboardingHandoffGrid {
    ClosedPadlock,
    FoundCheck,
}

internal class OnboardingHandoffSession(
    val grid: OnboardingHandoffGrid,
    val sourceRect: Rect?,
    private val complete: suspend () -> Unit,
) {
    private var didComplete = false

    suspend fun runComplete() {
        if (didComplete) return
        didComplete = true
        withContext(NonCancellable) { complete() }
    }
}

internal class OnboardingHandoffController {
    var session by mutableStateOf<OnboardingHandoffSession?>(null)
        private set

    fun begin(
        grid: OnboardingHandoffGrid = OnboardingHandoffGrid.ClosedPadlock,
        sourceRect: Rect? = null,
        complete: suspend () -> Unit,
    ) {
        if (session != null) return
        session = OnboardingHandoffSession(grid = grid, sourceRect = sourceRect, complete = complete)
    }

    fun end() {
        session = null
    }
}

@Composable
internal fun OnboardingHandoffHost(controller: OnboardingHandoffController) {
    val session = controller.session ?: return
    val reducedMotion = rememberReducedMotion()
    val skipOverlay = remember(session) { reducedMotion }

    if (skipOverlay) {
        LaunchedEffect(session) {
            session.runComplete()
            controller.end()
        }
        return
    }

    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val density = LocalDensity.current

    val flight = remember(session) { Animatable(0f) }
    val backdropAlpha = remember(session) { Animatable(1f) }
    val gridAlpha = remember(session) { Animatable(1f) }

    DisposableEffect(session, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                scope.launch(NonCancellable) { session.runComplete() }
                controller.end()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val gridMode = when (session.grid) {
        OnboardingHandoffGrid.ClosedPadlock -> SealGridMode.ClosedPadlock(pulse = false)
        OnboardingHandoffGrid.FoundCheck -> SealGridMode.FoundCheck(animated = false)
    }

    val navBottomPx = WindowInsets.navigationBars.getBottom(density).toFloat()

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent().changes.forEach { it.consume() }
                    }
                }
            },
    ) {
        val screenW = constraints.maxWidth.toFloat()
        val screenH = constraints.maxHeight.toFloat()
        val gridPx = with(density) { 220.dp.toPx() }
        val gridDp = with(density) { (session.sourceRect?.width ?: gridPx).toDp() }
        val startCx = session.sourceRect?.center?.x ?: (screenW / 2f)
        val startCy = session.sourceRect?.center?.y ?: (screenH * 0.36f)
        val targetCx = screenW / 2f
        val targetCy = screenH - navBottomPx - with(density) { 36.dp.toPx() }
        val half = (session.sourceRect?.width ?: gridPx) / 2f

        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = backdropAlpha.value }
                .background(MaterialTheme.colorScheme.background),
        )

        SealCellGrid(
            mode = gridMode,
            size = gridDp,
            interactive = false,
            modifier = Modifier.graphicsLayer {
                val u = flight.value
                val cx = startCx + (targetCx - startCx) * u
                val cy = startCy + (targetCy - startCy) * u
                val s = 1f + (0.22f - 1f) * u
                translationX = cx - half
                translationY = cy - half
                scaleX = s
                scaleY = s
                alpha = gridAlpha.value
            },
        )

        LaunchedEffect(session) {
            // Flip the root gate immediately behind the opaque backdrop so the
            // wallet is live as the backdrop clears and the padlock lands.
            session.runComplete()

            launch {
                flight.animateTo(1f, tween(durationMillis = 360, easing = SealEaseInOut))
            }
            launch {
                backdropAlpha.animateTo(0f, tween(durationMillis = 260, delayMillis = 80, easing = SealEaseOut))
            }
            launch {
                gridAlpha.animateTo(0f, tween(durationMillis = 110, delayMillis = 260, easing = SealEaseOut))
            }

            delay(400)
            controller.end()
        }
    }
}
