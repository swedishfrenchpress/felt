package com.swedishfrenchpress.felt.ui.send

import androidx.compose.runtime.getValue
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.Bitcoin.FeeSpeed
import com.swedishfrenchpress.felt.Core.WalletHaptic
import com.swedishfrenchpress.felt.Core.rememberWalletHaptics
import com.swedishfrenchpress.felt.Models.Chain.BlockConfirmation
import com.swedishfrenchpress.felt.Models.Chain.ChainBlock
import com.swedishfrenchpress.felt.ui.blocks.CheckGrid
import com.swedishfrenchpress.felt.ui.blocks.CheckGridSpec
import com.swedishfrenchpress.felt.ui.blocks.SecretsGrid
import com.swedishfrenchpress.felt.ui.components.LocalWalletNetwork
import com.swedishfrenchpress.felt.ui.components.bitcoinAmountText
import com.swedishfrenchpress.felt.ui.components.rememberPressScale
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import com.swedishfrenchpress.felt.ui.theme.FeltMotion
import com.swedishfrenchpress.felt.ui.theme.FeltTheme
import com.swedishfrenchpress.felt.ui.theme.quietSpec
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import com.swedishfrenchpress.felt.ui.theme.shrinkingToFit
import com.swedishfrenchpress.felt.ui.theme.withMonoDigits
import kotlinx.coroutines.delay

// region Max

/**
 * Max, as one capsule under the amount (iOS `MaxCapsule`). Off, it names what
 * can be spent ("Max ₿184,250"). On, it fills with ink and names what the fee
 * took ("Max less ₿705 fee"), which is why the amount above it is not the
 * whole balance. It is a switch: a second tap turns it off and clears the
 * amount.
 *
 * The filled state is the one inverted-ink surface on a canvas (DESIGN.md §5,
 * The Max Capsule Exception). Its fill and its words are worked out from one
 * number, so they change in the same frame.
 *
 * @param detail what follows the word: the balance while off, what the fee took while on.
 */
@Composable
internal fun MaxCapsule(
    isOn: Boolean,
    detail: String?,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = rememberReducedMotion()
    val interactionSource = remember { MutableInteractionSource() }
    val pressScale by rememberPressScale(interactionSource)
    val ink by animateFloatAsState(
        targetValue = if (isOn) 1f else 0f,
        animationSpec = if (reduceMotion) FeltMotion.reducedFade() else FeltMotion.inkFlip(),
        label = "max-ink",
    )
    val full = MaterialTheme.colorScheme.onSurface
    val canvas = MaterialTheme.colorScheme.background
    val words = lerp(full, canvas, ink)
    val style = MaterialTheme.typography.bodyMedium.withMonoDigits()
    Box(
        modifier = modifier
            .testTag(UiTestTags.SendMax)
            // A finger-sized target round a small capsule.
            .heightIn(min = MaxTouchTarget)
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .toggleable(
                value = isOn,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Switch,
                onValueChange = { onToggle() },
            )
            .clearAndSetSemantics {
                // The visible word, so Voice Access can be told "Max".
                contentDescription = "Max"
                role = Role.Switch
                toggleableState = ToggleableState(isOn)
                stateDescription = when {
                    isOn -> listOfNotNull("On", detail).joinToString(", ")
                    detail != null -> "$detail available"
                    else -> "Off"
                }
                onClick(
                    label = if (isOn) "turn Max off and clear the amount" else "send everything you can spend",
                ) {
                    onToggle()
                    true
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = MaxCapsuleHeight)
                .drawBehind {
                    drawRoundRect(
                        color = full.copy(alpha = 0.11f + 0.89f * ink),
                        cornerRadius = CornerRadius(size.height / 2),
                    )
                }
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FeltTheme.spacing.tight),
        ) {
            Text(text = "Max", style = style.copy(fontWeight = FontWeight.SemiBold), color = words, maxLines = 1)
            if (detail != null) {
                // The words change once, when the fee is known. Nothing sits
                // beside the capsule, so its new width moves nothing.
                AnimatedContent(
                    targetState = detail,
                    transitionSpec = {
                        (fadeIn(quietSpec()) togetherWith fadeOut(quietSpec()))
                            .using(SizeTransform(clip = false) { _, _ -> if (reduceMotion) snap() else quietSpec() })
                    },
                    contentAlignment = Alignment.CenterStart,
                    label = "max-detail",
                ) { shown ->
                    Text(
                        text = bitcoinAmountText(shown),
                        style = style,
                        color = words.copy(alpha = 0.6f),
                        maxLines = 1,
                        softWrap = false,
                        autoSize = style.shrinkingToFit(0.4f),
                    )
                }
            }
        }
    }
}

private val MaxTouchTarget = 48.dp
private val MaxCapsuleHeight = 32.dp

// endregion

// region Speeds

/**
 * The three fee speeds, laid out where the keypad stood (iOS `FeeSpeedTiles`;
 * DESIGN.md, The Tiles-For-Choices Rule): each says how long it takes and
 * what it costs, and a tap moves the choice. Nothing opens. Each speed shows
 * its fee as an amount, never as a rate; a speed the balance cannot cover is
 * dimmed and cannot be chosen.
 *
 * At a large text size three columns no longer hold their words, so the
 * speeds stack as rows.
 *
 * @param fees the fee, as it is written, for each speed that could be built.
 * @param isLoading the fees are still being worked out: every speed waits.
 */
@Composable
internal fun FeeSpeedTiles(
    selected: FeeSpeed,
    fees: Map<FeeSpeed, String>,
    isLoading: Boolean,
    onSelect: (FeeSpeed) -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = rememberReducedMotion()
    val fill = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.11f)
    val stacked = LocalDensity.current.fontScale >= StackedFontScale
    // The choice is a quiet fill that slides to the speed chosen. Only its
    // place changes, on a spring with no bounce: a choice that overshot the
    // tile it chose read as unsure of it. Read only where the fill is drawn.
    val place = animateFloatAsState(
        targetValue = FeeSpeed.entries.indexOf(selected).toFloat(),
        animationSpec = if (reduceMotion) snap() else FeltMotion.smooth(0.25),
        label = "fee-speed-choice",
    )
    val group = modifier
        .fillMaxWidth()
        .testTag(UiTestTags.SendFeeSpeeds)
        .selectableGroup()
        .drawBehind {
            val count = FeeSpeed.entries.size
            val corner = CornerRadius(SpeedTileCorner.toPx())
            if (stacked) {
                val height = size.height / count
                drawRoundRect(fill, Offset(0f, height * place.value), Size(size.width, height), corner)
            } else {
                val width = size.width / count
                drawRoundRect(fill, Offset(width * place.value, 0f), Size(width, size.height), corner)
            }
        }
    if (stacked) {
        Column(group) {
            FeeSpeed.entries.forEach { speed ->
                FeeSpeedTile(speed, fees[speed], speed == selected, isLoading, stacked = true, onSelect, Modifier.fillMaxWidth())
            }
        }
    } else {
        Row(group) {
            FeeSpeed.entries.forEach { speed ->
                FeeSpeedTile(speed, fees[speed], speed == selected, isLoading, stacked = false, onSelect, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun FeeSpeedTile(
    speed: FeeSpeed,
    fee: String?,
    selected: Boolean,
    isLoading: Boolean,
    stacked: Boolean,
    onSelect: (FeeSpeed) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberWalletHaptics()
    val unavailable = !isLoading && fee == null
    val enabled = !unavailable && !isLoading
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    // A speed under a finger dims at once and comes back a little slower, as
    // the keypad's keys do. It has no surface of its own to press.
    val dim by animateFloatAsState(
        targetValue = when {
            unavailable -> UnavailableAlpha
            pressed -> 0.5f
            else -> 1f
        },
        animationSpec = if (pressed) {
            MaterialTheme.motionScheme.fastEffectsSpec()
        } else {
            MaterialTheme.motionScheme.defaultEffectsSpec()
        },
        label = "fee-speed-press",
    )
    val choose = {
        if (!selected) {
            haptics.perform(WalletHaptic.Selection)
            onSelect(speed)
        }
    }
    val titleStyle = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold)
    val detailStyle = MaterialTheme.typography.bodySmall
    val feeStyle = MaterialTheme.typography.bodyMedium.withMonoDigits()
    val ink = MaterialTheme.colorScheme.onSurface
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    // How long it usually waits, at the network's block time: "About 3
    // minutes" for Fast on SHRINCSnet.
    val detail = speed.detail(LocalWalletNetwork.current.blockIntervalMillis)
    val shell = modifier
        .testTag(UiTestTags.sendFeeSpeed(speed.name))
        .selectable(
            selected = selected,
            enabled = enabled,
            role = Role.RadioButton,
            interactionSource = interactionSource,
            indication = null,
            onClick = choose,
        )
        .clearAndSetSemantics {
            contentDescription = listOfNotNull(
                speed.title,
                detail,
                fee ?: "Not enough bitcoin for this fee".takeIf { unavailable },
            ).joinToString(". ")
            role = Role.RadioButton
            this.selected = selected
            if (enabled) {
                onClick(label = null) {
                    choose()
                    true
                }
            } else {
                disabled()
            }
        }
        .graphicsLayer { alpha = dim }
        .padding(vertical = 14.dp)
    // The fee, or its room while it is worked out, so a fee arriving moves nothing.
    val feeText: @Composable (Modifier) -> Unit = { feeModifier ->
        Crossfade(targetState = fee, animationSpec = quietSpec(), label = "fee-speed-fee", modifier = feeModifier) { shown ->
            Text(
                text = bitcoinAmountText(shown ?: " "),
                style = feeStyle,
                color = ink,
                maxLines = 1,
                softWrap = false,
                autoSize = feeStyle.shrinkingToFit(0.5f),
            )
        }
    }
    if (stacked) {
        Row(
            modifier = shell.padding(horizontal = FeltTheme.spacing.comfortable),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FeltTheme.spacing.default),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(speed.title, style = titleStyle, color = ink)
                Text(detail, style = detailStyle, color = quiet)
            }
            feeText(Modifier.weight(1f, fill = false))
        }
    } else {
        Column(
            modifier = shell.padding(horizontal = FeltTheme.spacing.micro),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = speed.title,
                style = titleStyle,
                color = ink,
                maxLines = 1,
                softWrap = false,
                autoSize = titleStyle.shrinkingToFit(0.7f),
            )
            // Words, not an amount: where a third of the page is too narrow
            // for them they wrap whole, and are never cut.
            Text(
                text = detail,
                style = detailStyle,
                color = quiet,
                textAlign = TextAlign.Center,
                maxLines = 2,
                modifier = Modifier.padding(top = 1.dp),
            )
            feeText(Modifier.padding(top = 7.dp))
        }
    }
}

private val SpeedTileCorner = 24.dp
private const val UnavailableAlpha = 0.38f

/** From this text size up, the speeds stand one over the other. */
private const val StackedFontScale = 1.5f

// endregion

// region What happened

/** Where a payment that has left the review stands. */
internal sealed interface SendStatusPhase {
    data object Sending : SendStatusPhase
    data object Sent : SendStatusPhase
    data class Failed(val message: String) : SendStatusPhase

    /** It left the wallet, but the server could not be asked whether it arrived. */
    data object Unconfirmed : SendStatusPhase
}

/**
 * What became of the payment, said where it was put together (iOS
 * `SendStatusBlock`): under the recipient and the amount, which keep their
 * places. While it goes out, the vault's cells search. Sent, the check grid
 * stands with the words, its check drawn in ink at once (PRODUCT.md,
 * principle 4); it stays live, and the check takes its colour when the
 * payment's block is found. A payment that failed, or could not be confirmed,
 * is said here too.
 *
 * @param sentAtMillis when the payment went out.
 * @param expectedWaitMillis how long one of its fee usually waits.
 * @param blocks the newest blocks: a payment is late only once the block it was due in has come without it.
 * @param landedHeight the block it is in, once found.
 * @param nowMillis a fixed clock, for previews and screenshots.
 */
@Composable
internal fun SendStatusBlock(
    phase: SendStatusPhase,
    modifier: Modifier = Modifier,
    sentAtMillis: Long? = null,
    expectedWaitMillis: Long? = null,
    blocks: List<ChainBlock> = emptyList(),
    landedHeight: Long? = null,
    nowMillis: Long? = null,
) {
    val reduceMotion = rememberReducedMotion()
    val haptics = rememberWalletHaptics()
    val landed = phase == SendStatusPhase.Sent && landedHeight != null
    val now by produceState(nowMillis ?: System.currentTimeMillis(), nowMillis) {
        if (nowMillis != null) return@produceState
        while (true) {
            delay(SentTickMillis)
            value = System.currentTimeMillis()
        }
    }

    // What happened is felt once, as it happens; a face that comes back on
    // screen does not say it again.
    val first = remember { phase }
    val firstLanded = remember { landed }
    LaunchedEffect(phase) {
        if (phase == first) return@LaunchedEffect
        when (phase) {
            SendStatusPhase.Sending -> Unit
            SendStatusPhase.Sent -> haptics.perform(WalletHaptic.Success)
            is SendStatusPhase.Failed -> haptics.perform(WalletHaptic.Error)
            SendStatusPhase.Unconfirmed -> haptics.perform(WalletHaptic.Warning)
        }
    }
    LaunchedEffect(landed) {
        // The block came while the face is up.
        if (landed && !firstLanded) haptics.perform(WalletHaptic.Success)
    }

    // The network's usual block time: a SHRINCSnet payment is due sooner.
    val blockInterval = LocalWalletNetwork.current.blockIntervalMillis
    val title = when (phase) {
        SendStatusPhase.Sending -> SendCopy.SendingTitle
        SendStatusPhase.Sent -> if (landed) SendCopy.ConfirmedTitle else SendCopy.SentTitle
        is SendStatusPhase.Failed -> SendCopy.FailedTitle
        SendStatusPhase.Unconfirmed -> SendCopy.UnconfirmedTitle
    }
    val (line, late) = when (phase) {
        SendStatusPhase.Sending -> "" to false
        is SendStatusPhase.Failed -> phase.message to false
        SendStatusPhase.Unconfirmed -> SendCopy.UnconfirmedDetail to false
        SendStatusPhase.Sent -> sentLine(sentAtMillis, expectedWaitMillis, blocks, landedHeight, now, blockInterval)
    }
    // What the line is about, so it fades through only when that changes, and
    // not as "in 6 min" counts down.
    val lineKey = when (phase) {
        SendStatusPhase.Sending -> "sending"
        SendStatusPhase.Sent -> if (landed) "landed" else "waiting"
        is SendStatusPhase.Failed -> "failed"
        SendStatusPhase.Unconfirmed -> "unconfirmed"
    }
    val pictureKey = when (phase) {
        SendStatusPhase.Sending -> 0
        SendStatusPhase.Sent -> 1
        is SendStatusPhase.Failed -> 2
        SendStatusPhase.Unconfirmed -> 3
    }
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(FeltTheme.spacing.comfortable),
    ) {
        Crossfade(
            targetState = pictureKey,
            animationSpec = if (reduceMotion) FeltMotion.reducedFade() else FeltMotion.reflow(),
            label = "send-status-picture",
        ) { picture ->
            Box(Modifier.size(StatusPictureSize), contentAlignment = Alignment.Center) {
                when (picture) {
                    // The phone at work: the vault's cells, searching.
                    0 -> SecretsGrid(found = false, modifier = Modifier.size(StatusPictureSize))
                    // The check is drawn in ink at once: the payment has gone.
                    // Then still while it waits, the level climbing with its
                    // time; the check takes its colour when its block is found.
                    1 -> CheckGrid(
                        level = sentLevel(sentAtMillis, expectedWaitMillis, now, blockInterval),
                        landed = landed,
                        marked = true,
                    )
                    2 -> StatusGlyph(failed = true, tint = MaterialTheme.colorScheme.error)
                    // It has not failed, so it wears the pending clock.
                    else -> StatusGlyph(failed = false, tint = FeltTheme.colors.pending)
                }
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(FeltTheme.spacing.tight),
        ) {
            // Faded through, not crossed: "Sending" is gone before "Bitcoin
            // sent" comes in.
            AnimatedContent(
                targetState = title,
                transitionSpec = { stagedFade() },
                contentAlignment = Alignment.Center,
                label = "send-status-title",
            ) { shown ->
                Text(
                    text = shown,
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = if (landed && shown == SendCopy.ConfirmedTitle) {
                        FeltTheme.colors.received
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = FeltTheme.spacing.page),
                )
            }
            AnimatedContent(
                targetState = StatusLine(lineKey, line, late),
                contentKey = { it.key },
                transitionSpec = { stagedFade() },
                contentAlignment = Alignment.TopCenter,
                label = "send-status-line",
            ) { shown ->
                Text(
                    text = shown.text.ifEmpty { " " },
                    style = MaterialTheme.typography.bodyMedium.withMonoDigits(),
                    color = if (shown.late) FeltTheme.colors.cautionText else MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp),
                )
            }
        }
    }
}

/** The line under the title: what it is about, its words, and whether they are a caution. */
private data class StatusLine(val key: String, val text: String, val late: Boolean)

private val StatusPictureSize = CheckGridSpec.SIZE_DP.dp

/** How often the sent face looks at the clock: the level and "in 6 min" move on by themselves. */
private const val SentTickMillis = 15_000L

/**
 * How full the sent payment's grid shows at first: a fifth of its rows a tone
 * brighter, enough to read as begun. It climbs from there to full when the
 * payment is due.
 */
internal const val SENT_FILL = 0.2

/** How far the payment's wait has run, from the first fifth to full when due. */
internal fun sentLevel(
    sentAtMillis: Long?,
    expectedWaitMillis: Long?,
    nowMillis: Long,
    blockIntervalMillis: Long = BlockConfirmation.ASSUMED_WAIT_MILLIS,
): Double {
    sentAtMillis ?: return SENT_FILL
    return SENT_FILL + (1 - SENT_FILL) * BlockConfirmation.fill(sentAtMillis, expectedWaitMillis, nowMillis, blockIntervalMillis)
}

/**
 * "Waiting for a block, in 6 min", or "16 min late" in the caution colour, as
 * the block card says it; then its block. The second value is whether it is late.
 */
internal fun sentLine(
    sentAtMillis: Long?,
    expectedWaitMillis: Long?,
    blocks: List<ChainBlock>,
    landedHeight: Long?,
    nowMillis: Long,
    blockIntervalMillis: Long = BlockConfirmation.ASSUMED_WAIT_MILLIS,
): Pair<String, Boolean> {
    if (landedHeight != null) return "In block ${BlockConfirmation.height(landedHeight)}" to false
    val stage = "Waiting for a block"
    sentAtMillis ?: return stage to false
    BlockConfirmation.minutesLate(sentAtMillis, expectedWaitMillis, nowMillis, blocks, blockIntervalMillis)?.let {
        return "$stage, ${BlockConfirmation.lateText(it)}" to true
    }
    val due = BlockConfirmation.dueText(sentAtMillis, expectedWaitMillis, nowMillis)
    return (if (due.isEmpty()) stage else "$stage, $due") to false
}

/**
 * A failed payment's cross, or the pending clock of one that could not be
 * confirmed: a filled circle with rounded strokes, drawn rather than taken
 * from Material's glyphs, whose strokes end square.
 */
@Composable
private fun StatusGlyph(failed: Boolean, tint: Color) {
    Canvas(Modifier.size(64.dp).clearAndSetSemantics { }) {
        drawCircle(color = tint)
        val stroke = 6.dp.toPx()
        fun line(fromX: Float, fromY: Float, toX: Float, toY: Float) = drawLine(
            color = Color.White,
            start = Offset(size.width * fromX, size.height * fromY),
            end = Offset(size.width * toX, size.height * toY),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        if (failed) {
            line(0.34f, 0.34f, 0.66f, 0.66f)
            line(0.66f, 0.34f, 0.34f, 0.66f)
        } else {
            // The clock's hands at 12 and 3.
            line(0.5f, 0.5f, 0.5f, 0.28f)
            line(0.5f, 0.5f, 0.68f, 0.5f)
        }
    }
}

/**
 * The fee and the total on one line by Done, stacked when they do not fit:
 * what the payment cost, said once it has gone. One TalkBack stop.
 */
@Composable
internal fun SendFactsLine(fee: String, total: String, modifier: Modifier = Modifier) {
    val facts = listOf("Network fee" to fee, "Total" to total)
    val style = MaterialTheme.typography.bodyMedium.withMonoDigits()
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    val ink = MaterialTheme.colorScheme.onSurface
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        val fact: @Composable (Pair<String, String>) -> Unit = { (label, value) ->
            Row(horizontalArrangement = Arrangement.spacedBy(FactGap)) {
                Text(label, style = style, color = secondary, maxLines = 1, softWrap = false)
                Text(
                    bitcoinAmountText(value),
                    style = style,
                    color = ink,
                    maxLines = 1,
                    softWrap = false,
                    autoSize = style.shrinkingToFit(0.5f),
                )
            }
        }
        val oneLine = facts.sumOf { (label, value) ->
            measurer.measure("$label $value", style).size.width + with(density) { FactGap.roundToPx() }
        } + with(density) { (FactsGap * (facts.size - 1)).roundToPx() }
        if (oneLine <= constraints.maxWidth) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(FactsGap, Alignment.CenterHorizontally),
            ) {
                facts.forEach { fact(it) }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(FeltTheme.spacing.micro),
            ) {
                facts.forEach { fact(it) }
            }
        }
    }
}

private val FactGap = 6.dp
private val FactsGap = 28.dp

// endregion
