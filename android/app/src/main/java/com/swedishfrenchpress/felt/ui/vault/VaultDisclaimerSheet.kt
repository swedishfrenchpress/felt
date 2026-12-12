package com.swedishfrenchpress.felt.ui.vault

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationEndReason
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.clipRect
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
import androidx.compose.ui.unit.LayoutDirection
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
import kotlin.math.hypot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Test tags matching the iOS accessibility identifiers. */
object VaultDisclaimerTags {
    const val SHEET = "vault-disclaimer"
    const val ACCEPT = "vault-disclaimer-accept"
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
 * Full-width capsule that fills linearly from the leading edge into solid
 * inverted ink while held, with crisp inverted label masking. Releasing early
 * snaps the fill back quickly and swaps the label in place to [hintTitle] with
 * zero layout shift.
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

    val progress = remember { Animatable(0f) }
    var isHolding by remember { mutableStateOf(false) }
    var showingHint by remember { mutableStateOf(false) }
    var completed by remember { mutableStateOf(false) }
    var holdJob by remember { mutableStateOf<Job?>(null) }
    var resetJob by remember { mutableStateOf<Job?>(null) }
    var hintJob by remember { mutableStateOf<Job?>(null) }

    val compressSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val releaseSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val pressScale by animateFloatAsState(
        targetValue = if (isHolding && !reduceMotion) 0.97f else 1f,
        animationSpec = if (isHolding) compressSpec else releaseSpec,
        label = "hold-press-scale",
    )

    fun cancelHold(showHint: Boolean) {
        if (!isHolding || completed) return
        isHolding = false
        holdJob?.cancel()
        holdJob = null
        resetJob?.cancel()
        resetJob = scope.launch {
            progress.animateTo(
                targetValue = 0f,
                animationSpec = if (reduceMotion) CashuMotion.reducedFade() else CashuMotion.holdReset(),
            )
        }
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

    fun startHold() {
        if (completed || isHolding) return
        resetJob?.cancel()
        resetJob = null
        hintJob?.cancel()
        hintJob = null
        showingHint = false
        isHolding = true
        haptics.perform(WalletHaptic.LightImpact)

        holdJob?.cancel()
        holdJob = scope.launch {
            try {
                val remaining = ((1f - progress.value) * CashuMotion.HoldDurationMs)
                    .toInt()
                    .coerceAtLeast(1)
                val result = progress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = remaining, easing = LinearEasing),
                )
                if (result.endReason == AnimationEndReason.Finished && isHolding && !completed) {
                    completed = true
                    isHolding = false
                    showingHint = false
                    haptics.perform(WalletHaptic.Success)
                    delay(CashuMotion.HoldCompleteSettleMs)
                    currentOnComplete()
                }
            } catch (_: CancellationException) {
                // Early release or lifecycle pause handles reset.
            }
        }
    }

    fun completeImmediately() {
        if (completed) return
        holdJob?.cancel()
        holdJob = null
        resetJob?.cancel()
        resetJob = null
        hintJob?.cancel()
        hintJob = null
        completed = true
        isHolding = false
        showingHint = false
        haptics.perform(WalletHaptic.Success)
        scope.launch {
            progress.snapTo(1f)
            currentOnComplete()
        }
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
            holdJob?.cancel()
            resetJob?.cancel()
            hintJob?.cancel()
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
                    startHold()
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
        // Resting neutral capsule surface + label.
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(baseFill),
        )
        HoldButtonLabel(
            title = title,
            hintTitle = hintTitle,
            showingHint = showingHint,
            color = baseInk,
            reduceMotion = reduceMotion,
        )

        // Solid inverted-ink fill + inverted label. Sweeps along the reading
        // direction; under Reduce Motion fades in place with no spatial sweep.
        Box(
            modifier = Modifier
                .matchParentSize()
                .graphicsLayer {
                    alpha = if (reduceMotion) progress.value.coerceIn(0f, 1f) else 1f
                }
                .drawWithContent {
                    val fraction = progress.value.coerceIn(0f, 1f)
                    if (fraction <= 0f) return@drawWithContent
                    if (reduceMotion) {
                        drawContent()
                        return@drawWithContent
                    }
                    val fillWidth = size.width * fraction
                    if (layoutDirection == LayoutDirection.Rtl) {
                        clipRect(left = size.width - fillWidth, top = 0f, right = size.width, bottom = size.height) {
                            this@drawWithContent.drawContent()
                        }
                    } else {
                        clipRect(left = 0f, top = 0f, right = fillWidth, bottom = size.height) {
                            this@drawWithContent.drawContent()
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(activeFill),
            )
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
