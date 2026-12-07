package com.swedishfrenchpress.felt.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.produceState
import com.swedishfrenchpress.felt.Core.AmountParts
import com.swedishfrenchpress.felt.Models.Chain.BlockConfirmation
import com.swedishfrenchpress.felt.Models.Chain.ChainBlock
import com.swedishfrenchpress.felt.ui.blocks.CheckGrid
import com.swedishfrenchpress.felt.ui.blocks.CheckGridSpec
import com.swedishfrenchpress.felt.ui.theme.withMonoDigits
import com.swedishfrenchpress.felt.Core.WalletHaptic
import com.swedishfrenchpress.felt.Core.rememberWalletHaptics
import com.swedishfrenchpress.felt.ui.theme.AmountScale
import com.swedishfrenchpress.felt.ui.theme.CashuMotion
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.fadeThrough
import com.swedishfrenchpress.felt.ui.theme.quietSpec
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion

// Exact geometry shared with iOS PaymentStatusView / PayFlowScaffold.
private val StatusIconSlotSize = 72.dp
private val StatusGlyphSize = 64.dp
private val StatusHeroMinHeight = 220.dp
private val StatusDescriptionMinHeight = 44.dp
private val StatusDescriptionHorizontalPadding = 32.dp
private const val StatusTopFraction = 0.16f

// Beat 1 of the staged celebration entrance: how long a mounted-at-success
// terminal waits before the check materializes, so the parent swap's fade has
// mostly cleared and the glyph (plus its haptic) owns the moment.
private const val CelebrationEntranceDelayMs = 100L
private val SpinnerSize = 64.dp

enum class PaymentStatusPhase { Processing, Success, Failure }

/**
 * The shared full-screen terminal for every pay flow (iOS PaymentStatusView):
 * processing → success/failure on the bare canvas. The glyph slot morphs
 * 64dp spinner (custom [SpinnerRing]) → green check / red X with a smooth
 * fade + scale-in from 0.9. The success check carries the one celebration
 * beat — a single bounce and a blur-to-sharp materialize; nothing else
 * springs, and failure stays deliberately still.
 * Success/failure require an explicit Done tap; processing shows no actions.
 * Callers may pass [rows] (InspectorRow metadata — To/Amount/Fee, the iOS
 * payment detail rows). Set [showRowsDuringProcessing] when the row set must
 * stay anchored across processing, success, and failure.
 */
@Composable
fun PaymentStatusScreen(
    phase: PaymentStatusPhase,
    title: String,
    detail: String? = null,
    modifier: Modifier = Modifier,
    doneLabel: String = "Done",
    onDone: (() -> Unit)? = null,
    rows: (@Composable ColumnScope.() -> Unit)? = null,
    showRowsDuringProcessing: Boolean = false,
    // The payment went out but nobody could be asked whether it arrived.
    // The failure face then must not claim failure: its glyph becomes the
    // pending clock.
    awaitingConfirmation: Boolean = false,
    successAmount: String? = null,
    // For a caller that narrates its stages in [detail] while processing: each
    // new line fades in with the amount slot's fade instead of replacing the
    // last in place.
    fadesProcessingDetail: Boolean = false,
    // A failure that spent nothing and only asks the user to look again (a
    // review that went stale): the orange triangle
    // instead of the red X, with the warning haptic rather than Reject (iOS
    // `isCaution`). Failure only.
    caution: Boolean = false,
    // An action above Done once the flow has succeeded (Send's "View in
    // History"). Setting the label reserves its slot in every phase so the
    // hero never shifts when it appears; it shows only at success, and only
    // while [onSuccessAction] is non-null.
    successActionLabel: String? = null,
    onSuccessAction: (() -> Unit)? = null,
    // A sent on-chain payment (Send's "Bitcoin sent"): the check grid over the
    // amount, what happened and when its block is due, with the fee and total
    // by Done. It stays live and lights its check when the block is found.
    sent: SentPayment? = null,
) {
    val sentFace = sent.takeIf { phase == PaymentStatusPhase.Success }
    val haptics = LocalHapticFeedback.current
    val walletHaptics = rememberWalletHaptics()
    val inspectionMode = LocalInspectionMode.current
    val reducedMotion = rememberReducedMotion()
    // Celebration-mount gate (DESIGN.md §6 animation 6): a terminal MOUNTED
    // already at Success — a payment landing while a waiting face was up —
    // stages its entrance: glyph beat at ~100ms, title band, then rows + Done.
    // Failure mounts stay deliberately still, and the
    // morph path (mounted at Processing) keeps its phase-driven choreography.
    val mountedCelebrating = remember { phase == PaymentStatusPhase.Success }
    val staged = mountedCelebrating && !reducedMotion && !inspectionMode
    var entered by remember { mutableStateOf(!staged) }
    LaunchedEffect(Unit) {
        if (!entered) {
            // Beat 1 lands after the parent swap's fade has mostly cleared;
            // the success haptic fires WITH the check, not before it.
            kotlinx.coroutines.delay(CelebrationEntranceDelayMs)
            entered = true
            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        }
    }
    LaunchedEffect(phase) {
        when (phase) {
            // On a staged celebration mount the haptic belongs to beat 1 above.
            PaymentStatusPhase.Success -> if (!staged) {
                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            }
            PaymentStatusPhase.Failure -> if (caution) {
                walletHaptics.perform(WalletHaptic.Warning)
            } else {
                haptics.performHapticFeedback(HapticFeedbackType.Reject)
            }
            PaymentStatusPhase.Processing -> Unit
        }
    }
    // Screen entrance: the terminal fades + settles in over the form instead of
    // hard-cutting (callers mount it as a full replacement of the send body).
    var appeared by remember { mutableStateOf(inspectionMode) }
    LaunchedEffect(Unit) { appeared = true }
    val entranceAlpha by animateFloatAsState(
        targetValue = if (appeared) 1f else 0f,
        animationSpec = quietSpec(),
        label = "status-entrance-alpha",
    )
    val entranceScale by animateFloatAsState(
        targetValue = if (appeared) 1f else 0.96f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "status-entrance-scale",
    )
    // Rows + Done arrive last. On the morph the 120ms delay rides the phase
    // flip (unchanged); on a celebration mount the old phase-keyed value
    // initialized at target so the delay never ran — keying on `entered`
    // makes beat 3 real. Failure mounts still initialize at target
    // (deliberately still).
    val terminalAlpha by animateFloatAsState(
        targetValue = if (phase != PaymentStatusPhase.Processing && entered) 1f else 0f,
        animationSpec = tween(durationMillis = 220, delayMillis = if (staged) 200 else 120),
        label = "status-details-alpha",
    )
    // No background here: the terminal inherits its host surface (sheet
    // container or full-screen Surface), so phases never shift the canvas color.
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .then(
                if (mountedCelebrating) {
                    // Celebration mounts: the parent swap fade owns the
                    // whole-screen alpha — a second root fade + 0.96 scale
                    // here buried the glyph beat under a double exposure.
                    Modifier
                } else {
                    // Rows shown while processing take over the same rows on
                    // the face below at the same place, so the settle would
                    // only slide them; that entrance is a fade alone.
                    val settles = !reducedMotion && !showRowsDuringProcessing
                    Modifier.graphicsLayer {
                        alpha = entranceAlpha
                        scaleX = if (settles) entranceScale else 1f
                        scaleY = if (settles) entranceScale else 1f
                    }
                },
            ),
    ) {
        val scaffoldHeight = maxHeight
        // The theme already carries a light/dark error pair; hand-rolling one off
        // background luminance made this the only screen with its own red.
        val failureTint = MaterialTheme.colorScheme.error
        val hasAction = phase != PaymentStatusPhase.Processing && onDone != null

        Column(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    // Room after the last line, as iOS PayFlowScaffold: scrolled to the end, it stops short of the buttons.
                    .padding(bottom = CashuTheme.spacing.section),
            ) {
                Spacer(Modifier.height(scaffoldHeight * StatusTopFraction))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = StatusHeroMinHeight),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Top,
                ) {
                    AnimatedContent(
                        targetState = phase,
                        transitionSpec = {
                            // Only completed payments get overshoot. Failure and pending
                            // settle without bounce; reduced motion keeps the fade alone.
                            val enter = if (reducedMotion || targetState == PaymentStatusPhase.Processing) {
                                fadeIn(tween(CashuMotion.StatusFadeInMs))
                            } else {
                                fadeIn(tween(CashuMotion.StatusFadeInMs)) + scaleIn(
                                    animationSpec = spring(
                                        dampingRatio = if (targetState == PaymentStatusPhase.Success) {
                                            0.7f
                                        } else {
                                            Spring.DampingRatioNoBouncy
                                        },
                                        stiffness = Spring.StiffnessMediumLow,
                                    ),
                                    initialScale = 0.9f,
                                )
                            }
                            enter togetherWith fadeOut(tween(CashuMotion.StatusFadeOutMs))
                        },
                        label = "payment-status-glyph",
                    ) { current ->
                        Box(
                            modifier = Modifier
                                .size(if (sentFace != null) CheckGridSize else StatusIconSlotSize)
                                .testTag("payment-status-icon"),
                            contentAlignment = Alignment.Center,
                        ) {
                            when {
                                current == PaymentStatusPhase.Success && sentFace != null -> SentGrid(sentFace)
                                else -> when (current) {
                                PaymentStatusPhase.Processing -> SpinnerRing(
                                    size = SpinnerSize,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                PaymentStatusPhase.Success -> {
                                    // Two delivery paths for one §6 recipe:
                                    // the morph bounces off the phase change;
                                    // a celebration MOUNT stages off `entered`
                                    // (AnimatedContent never animates its
                                    // initial content), with alpha/grow twins
                                    // of the morph's enter spec and the blur
                                    // held for beat 1.
                                    val bounce = if (mountedCelebrating) {
                                        rememberBounceScale(trigger = entered, bounceOnEntry = false)
                                    } else {
                                        rememberBounceScale(trigger = current, bounceOnEntry = true)
                                    }
                                    val glyphAlpha by animateFloatAsState(
                                        targetValue = if (entered) 1f else 0f,
                                        animationSpec = tween(220, easing = FastOutSlowInEasing),
                                        label = "status-glyph-alpha",
                                    )
                                    val glyphGrow by animateFloatAsState(
                                        targetValue = if (entered) 1f else 0.92f,
                                        animationSpec = spring(
                                            dampingRatio = 0.7f,
                                            stiffness = Spring.StiffnessMediumLow,
                                        ),
                                        label = "status-glyph-grow",
                                    )
                                    StatusCircleGlyph(
                                        kind = StatusGlyphKind.Success,
                                        contentDescription = "Success",
                                        tint = CashuTheme.colors.received,
                                        modifier = Modifier
                                            .size(StatusGlyphSize)
                                            .graphicsLayer {
                                                val bounceScale = bounce.value
                                                val grow = if (mountedCelebrating) glyphGrow else 1f
                                                scaleX = bounceScale * grow
                                                scaleY = bounceScale * grow
                                                alpha = if (mountedCelebrating) glyphAlpha else 1f
                                            }
                                            .materializeBlur(
                                                delayMillis = if (staged) CelebrationEntranceDelayMs.toInt() else 0,
                                            ),
                                    )
                                }
                                PaymentStatusPhase.Failure -> if (awaitingConfirmation) {
                                    // Unconfirmed, not failed: the pending clock.
                                    StatusCircleGlyph(
                                        kind = StatusGlyphKind.Pending,
                                        contentDescription = "Pending",
                                        tint = CashuTheme.colors.pending,
                                        modifier = Modifier.size(StatusGlyphSize),
                                    )
                                } else if (caution) {
                                    // The review's caution glyph (ConfirmCautionFace),
                                    // entering like the failure X: no bounce.
                                    Icon(
                                        imageVector = Icons.Rounded.Warning,
                                        contentDescription = "Warning",
                                        tint = CashuTheme.colors.onPendingContainer,
                                        modifier = Modifier.size(StatusGlyphSize),
                                    )
                                } else {
                                    StatusCircleGlyph(
                                        kind = StatusGlyphKind.Failure,
                                        contentDescription = "Failed",
                                        tint = failureTint,
                                        modifier = Modifier.size(StatusGlyphSize),
                                    )
                                }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(CashuTheme.spacing.comfortable))
                    // Beat 2: the title band settles in after the check has
                    // landed. The layer is a no-op outside celebration mounts.
                    val titleProgress by animateFloatAsState(
                        targetValue = if (entered) 1f else 0f,
                        animationSpec = tween(240, delayMillis = 120, easing = FastOutSlowInEasing),
                        label = "status-title-band",
                    )
                    if (sentFace != null) {
                        SentWords(
                            sent = sentFace,
                            amount = successAmount,
                            modifier = Modifier.graphicsLayer {
                                if (mountedCelebrating) {
                                    alpha = titleProgress
                                    translationY = 8.dp.toPx() * (1f - titleProgress)
                                }
                            },
                        )
                    } else Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics(mergeDescendants = true) {
                                liveRegion = LiveRegionMode.Polite
                            }
                            .graphicsLayer {
                                if (mountedCelebrating) {
                                    alpha = titleProgress
                                    translationY = 8.dp.toPx() * (1f - titleProgress)
                                }
                            },
                    ) {
                        AnimatedContent(
                            targetState = title,
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.Center,
                            transitionSpec = { fadeThrough() },
                            label = "payment-status-title",
                        ) { currentTitle ->
                            Text(
                                text = currentTitle,
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = CashuTheme.spacing.page),
                            )
                        }
                        AnimatedContent(
                            targetState = StatusSubline(
                                amount = successAmount?.takeIf {
                                    phase == PaymentStatusPhase.Success && it.isNotBlank()
                                },
                                processingDetail = detail.takeIf {
                                    fadesProcessingDetail && phase == PaymentStatusPhase.Processing
                                },
                            ),
                            transitionSpec = { fadeThrough().using(null) },
                            label = "payment-status-amount",
                        ) { subline ->
                            val amount = subline.amount
                            // The outgoing stage line keeps its own words while it fades.
                            val shownDetail = subline.processingDetail ?: detail
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                if (amount != null) {
                                    Spacer(Modifier.height(CashuTheme.spacing.comfortable))
                                    AmountHero(
                                        parts = AmountParts.parse(amount),
                                        scale = AmountScale.Hero,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        animated = false,
                                        accessibilityPrefix = "Amount",
                                        modifier = Modifier.padding(horizontal = CashuTheme.spacing.page),
                                    )
                                } else {
                                    Spacer(Modifier.height(CashuTheme.spacing.snug))
                                    Text(
                                        text = shownDetail ?: " ",
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center,
                                        maxLines = 3,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = StatusDescriptionMinHeight)
                                            .padding(horizontal = StatusDescriptionHorizontalPadding)
                                            .graphicsLayer { alpha = if (shownDetail == null) 0f else 1f },
                                    )
                                }
                            }
                        }
                    }
                }
                if (rows != null && sentFace == null && (phase != PaymentStatusPhase.Processing || showRowsDuringProcessing)) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .padding(horizontal = CashuTheme.spacing.comfortable)
                            .widthIn(max = PaymentDetailMaxWidth)
                            .fillMaxWidth()
                            .padding(top = CashuTheme.spacing.snug)
                            .graphicsLayer {
                                alpha = if (showRowsDuringProcessing) 1f else terminalAlpha
                                // Beat 3's settle-rise — opacity + 6dp only,
                                // never blur: these rows are money values.
                                if (mountedCelebrating && !showRowsDuringProcessing) {
                                    translationY = 6.dp.toPx() * (1f - terminalAlpha)
                                }
                            },
                    ) {
                        rows()
                    }
                }
            }

            if (sentFace != null) {
                // The sent face's fee and total by Done, and Done alone, quiet:
                // the payment already happened, Done just closes the screen.
                SentFacts(
                    facts = sentFace.facts,
                    modifier = Modifier
                        .padding(horizontal = CashuTheme.spacing.comfortable + CashuTheme.spacing.snug)
                        .padding(bottom = CashuTheme.spacing.loose)
                        .graphicsLayer { alpha = terminalAlpha },
                )
                SecondaryButton(
                    text = doneLabel,
                    onClick = onDone ?: {},
                    modifier = Modifier
                        .padding(horizontal = CashuTheme.spacing.comfortable)
                        .navigationBarsPadding()
                        .padding(bottom = CashuTheme.spacing.comfortable)
                        .fillMaxWidth()
                        .testTag("payment-status-done")
                        .graphicsLayer { alpha = terminalAlpha },
                )
                return@Column
            }
            // iOS always reserves the footer footprint, including while processing,
            // so the anchored hero never shifts when the CTA appears.
            if (successActionLabel != null) {
                val showsSuccessAction = phase == PaymentStatusPhase.Success && onSuccessAction != null
                PrimaryButton(
                    text = successActionLabel,
                    onClick = onSuccessAction ?: {},
                    enabled = showsSuccessAction,
                    modifier = Modifier
                        .padding(horizontal = CashuTheme.spacing.comfortable)
                        .padding(bottom = CashuTheme.spacing.snug)
                        .graphicsLayer { alpha = if (showsSuccessAction) terminalAlpha else 0f }
                        .then(if (showsSuccessAction) Modifier else Modifier.clearAndSetSemantics {}),
                )
            }
            PrimaryButton(
                text = if (hasAction) doneLabel else " ",
                onClick = onDone ?: {},
                enabled = hasAction,
                modifier = Modifier
                    .padding(horizontal = CashuTheme.spacing.comfortable)
                    .navigationBarsPadding()
                    .padding(bottom = CashuTheme.spacing.comfortable)
                    .graphicsLayer { alpha = if (hasAction) terminalAlpha else 0f }
                    .then(if (hasAction) Modifier else Modifier.clearAndSetSemantics {}),
            )
        }
    }
}

/**
 * What sits under the title: the settled amount, or a detail line. A
 * processing detail is carried only when the caller opts into fading it, so it
 * keys the transition; otherwise the line reads the current detail as before.
 */
private data class StatusSubline(val amount: String?, val processingDetail: String?)

private enum class StatusGlyphKind { Success, Failure, Pending }

/**
 * SF Symbols-style filled status glyph. Compose's Material check/cancel/clock
 * vectors use square stroke ends, while iOS `checkmark.circle.fill`,
 * `xmark.circle.fill` and `clock.fill` use rounded caps. Drawing the strokes
 * explicitly keeps Android's silhouette, line weight, and negative space
 * aligned with iOS.
 */
@Composable
private fun StatusCircleGlyph(
    kind: StatusGlyphKind,
    contentDescription: String,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier = modifier.semantics {
            this.contentDescription = contentDescription
        },
    ) {
        drawCircle(color = tint)
        val strokeWidth = 6.dp.toPx()
        when (kind) {
            StatusGlyphKind.Success -> {
                drawLine(
                    color = Color.White,
                    start = Offset(size.width * 0.29f, size.height * 0.52f),
                    end = Offset(size.width * 0.44f, size.height * 0.67f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = Color.White,
                    start = Offset(size.width * 0.44f, size.height * 0.67f),
                    end = Offset(size.width * 0.72f, size.height * 0.34f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
            }
            StatusGlyphKind.Failure -> {
                drawLine(
                    color = Color.White,
                    start = Offset(size.width * 0.34f, size.height * 0.34f),
                    end = Offset(size.width * 0.66f, size.height * 0.66f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = Color.White,
                    start = Offset(size.width * 0.66f, size.height * 0.34f),
                    end = Offset(size.width * 0.34f, size.height * 0.66f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
            }
            StatusGlyphKind.Pending -> {
                // Clock hands at 12 and 3 (iOS `clock.fill` parity).
                drawLine(
                    color = Color.White,
                    start = Offset(size.width * 0.5f, size.height * 0.5f),
                    end = Offset(size.width * 0.5f, size.height * 0.28f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = Color.White,
                    start = Offset(size.width * 0.5f, size.height * 0.5f),
                    end = Offset(size.width * 0.68f, size.height * 0.5f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}

// region The sent face

/**
 * A sent on-chain payment as the "Bitcoin sent" face tells it (iOS
 * `PaymentStatusView`'s sent face, DESIGN.md "The check grid").
 *
 * @param sentAtMillis when it went out; null shows the grid at its first fifth and no time.
 * @param expectedWaitMillis how long a payment of its fee usually waits.
 * @param landedHeight the block it is in, once the wallet has seen it: the grid lights its check.
 * @param recipient who it went to, said under the title.
 * @param facts the fee and total, label then value, by Done.
 * @param nowMillis a fixed clock, for previews and screenshots.
 */
data class SentPayment(
    val sentAtMillis: Long?,
    val expectedWaitMillis: Long?,
    val landedHeight: Long?,
    val recipient: String,
    val facts: List<Pair<String, String>>,
    val nowMillis: Long? = null,
    /** The newest blocks: a payment is late only once the block it was due in has come without it. */
    val blocks: List<ChainBlock> = emptyList(),
) {
    val landed: Boolean get() = landedHeight != null

    /** How far its wait has run, from the first fifth to full when due. */
    fun level(now: Long): Double {
        val sentAt = sentAtMillis ?: return SENT_FILL
        return SENT_FILL + (1 - SENT_FILL) * BlockConfirmation.fill(sentAt, expectedWaitMillis, now)
    }

    /** "Waiting for a block, in 6 min", or "16 min late" in the caution colour, as the block card says it. */
    fun dueLine(now: Long): Pair<String, Boolean> {
        val stage = "Waiting for a block"
        val sentAt = sentAtMillis ?: return stage to false
        BlockConfirmation.minutesLate(sentAt, expectedWaitMillis, now, blocks)?.let {
            return "$stage, ${BlockConfirmation.lateText(it)}" to true
        }
        val due = BlockConfirmation.dueText(sentAt, expectedWaitMillis, now)
        return (if (due.isEmpty()) stage else "$stage, $due") to false
    }

    /** Under the title: who it went to, then its block once it is in one. */
    val sentLine: String
        get() = landedHeight?.let { "In block ${BlockConfirmation.height(it)}" } ?: "to $recipient"

    companion object {
        /**
         * How full the grid shows at first: a fifth of its rows a tone
         * brighter, enough to read as begun rather than an empty grid.
         */
        const val SENT_FILL = 0.2

        /** How often the face looks at the clock: the level and "in 6 min" move on by themselves. */
        const val TICK_MILLIS = 15_000L
    }
}

private val CheckGridSize = CheckGridSpec.SIZE_DP.dp

@Composable
private fun sentClock(sent: SentPayment): Long {
    val fixed = sent.nowMillis
    val ticking by produceState(System.currentTimeMillis(), fixed) {
        if (fixed != null) return@produceState
        while (true) {
            kotlinx.coroutines.delay(SentPayment.TICK_MILLIS)
            value = System.currentTimeMillis()
        }
    }
    return fixed ?: ticking
}

/**
 * The check grid: still while the payment waits, its level climbing with its
 * time; the check lights green when its block is found.
 */
@Composable
private fun SentGrid(sent: SentPayment) {
    val now = sentClock(sent)
    CheckGrid(
        level = sent.level(now),
        landed = sent.landed,
        modifier = Modifier.semantics {
            contentDescription = if (sent.landed) "Confirmed" else "Sent, waiting for a block"
        },
    )
}

/**
 * The amount, then what happened and to whom, and while it waits, when its
 * block is due. Found, the title and the line under it fade through to
 * "Confirmed" and its block, the due line goes, with a success haptic and an
 * announcement.
 */
@Composable
private fun SentWords(sent: SentPayment, amount: String?, modifier: Modifier = Modifier) {
    val now = sentClock(sent)
    val (due, late) = sent.dueLine(now)
    val reducedMotion = rememberReducedMotion()
    val walletHaptics = rememberWalletHaptics()
    val view = androidx.compose.ui.platform.LocalView.current
    val wasLanded = remember { booleanArrayOf(sent.landed) }
    LaunchedEffect(sent.landed) {
        // The block came while the face is up: said and felt, once.
        if (sent.landed && !wasLanded[0]) {
            walletHaptics.perform(WalletHaptic.Success)
            @Suppress("DEPRECATION")
            view.announceForAccessibility("Confirmed")
        }
        wasLanded[0] = sent.landed
    }
    val fade = if (reducedMotion) CashuMotion.reducedFade<Float>() else CashuMotion.crossFade()
    val dueAlpha by animateFloatAsState(if (sent.landed) 0f else 1f, fade, label = "sent-due")
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = CashuTheme.spacing.comfortable),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (amount != null && amount.isNotBlank()) {
            AmountHero(
                parts = AmountParts.parse(amount),
                scale = AmountScale.Hero,
                color = MaterialTheme.colorScheme.onSurface,
                animated = false,
                accessibilityPrefix = "Amount",
                modifier = Modifier.padding(horizontal = CashuTheme.spacing.section),
            )
        }
        AnimatedContent(
            targetState = sent.landed,
            transitionSpec = { if (reducedMotion) fadeIn(fade) togetherWith fadeOut(fade) else fadeThrough() },
            label = "sent-title",
            modifier = Modifier.padding(top = 14.dp).fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) { landed ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = if (landed) "Confirmed" else SENT_TITLE,
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = if (landed) CashuTheme.colors.received else MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = sent.sentLine,
                    style = MaterialTheme.typography.bodyLarge.withMonoDigits(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    modifier = Modifier
                        .padding(top = CashuTheme.spacing.micro)
                        .padding(horizontal = StatusDescriptionHorizontalPadding)
                        .fillMaxWidth(),
                )
            }
        }
        Text(
            text = due,
            style = MaterialTheme.typography.bodyMedium.withMonoDigits(),
            color = if (late) CashuTheme.colors.cautionText else MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .padding(top = CashuTheme.spacing.default)
                .padding(horizontal = StatusDescriptionHorizontalPadding)
                .fillMaxWidth()
                .graphicsLayer { alpha = dueAlpha }
                .then(if (sent.landed) Modifier.clearAndSetSemantics { } else Modifier),
        )
    }
}

private const val SENT_TITLE = "Bitcoin sent"

/** The fee and total on one line by Done, stacked when they do not fit. One TalkBack stop. */
@Composable
private fun SentFacts(facts: List<Pair<String, String>>, modifier: Modifier = Modifier) {
    if (facts.isEmpty()) return
    val style = MaterialTheme.typography.bodyMedium.withMonoDigits()
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    val ink = MaterialTheme.colorScheme.onSurface
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    BoxWithConstraints(modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        val pair: @Composable (Pair<String, String>) -> Unit = { (label, value) ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(label, style = style, color = secondary)
                Text(value, style = style, color = ink)
            }
        }
        val density = androidx.compose.ui.platform.LocalDensity.current
        val oneLine = facts.sumOf { (label, value) ->
            measurer.measure("$label $value", style).size.width + with(density) { 6.dp.roundToPx() }
        } + with(density) { (28.dp * (facts.size - 1)).roundToPx() }
        if (oneLine <= constraints.maxWidth) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(28.dp, Alignment.CenterHorizontally)) {
                facts.forEach { pair(it) }
            }
        } else {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                facts.forEach { pair(it) }
            }
        }
    }
}

// endregion
