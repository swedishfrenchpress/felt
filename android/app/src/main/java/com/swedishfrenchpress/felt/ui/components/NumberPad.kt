package com.swedishfrenchpress.felt.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.UnitAmountEntry
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion

// Minimal keypad: no background boxes, just numbers that answer the finger.
// Matches iOS NumberPadAmountInput (10pt gaps, up to 64pt keys).
private val KeyGap = 10.dp
// Grow toward iOS on roomy screens while preserving the 48dp touch target.
internal val NumberPadPreferredKeyHeight = 64.dp
internal val NumberPadMinimumKeyHeight = 48.dp

// A key under a finger (iOS `CashuMotion.press`): in at once, out a little slower.
private const val KeyPressInMs = 90
private const val KeyPressOutMs = 180
private const val KeyPressedAlpha = 0.4f
private const val KeyPressedScale = 0.94f

/**
 * Minimal numeric keypad for amount entry — no background boxes, just numbers
 * whose glyph dims and dips under the finger (iOS `KeypadKeyStyle`). Digits type left-to-right, so
 * "21" is twenty-one whole units; see [UnitAmountEntry]. With [decimals] > 0 the
 * bottom-left slot carries a decimal key that arms the fraction ("21." →
 * "21.50"); with decimals == 0 there is no fraction to enter, so the slot stays
 * the blank spacer it has always been. Long-press delete clears all.
 */
@Composable
fun NumberPad(
    amount: String,
    onAmountChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    decimals: Int = 0,
    /** Delete pressed with nothing typed, for a screen whose amount came from elsewhere (Send's Max). */
    onDeleteWhenEmpty: (() -> Unit)? = null,
) {
    val latestAmount = rememberUpdatedState(amount)
    val latestOnAmountChange = rememberUpdatedState(onAmountChange)
    val latestDecimals = rememberUpdatedState(decimals)
    val latestOnDeleteWhenEmpty = rememberUpdatedState(onDeleteWhenEmpty)
    // Labelled with the locale's separator; the raw string stays canonical.
    val separatorKey = remember(decimals) {
        if (decimals > 0) AmountFormatter.decimalSeparator() else ""
    }
    val rows = remember(separatorKey) {
        listOf(
            listOf("1", "2", "3"),
            listOf("4", "5", "6"),
            listOf("7", "8", "9"),
            listOf(separatorKey, "0", "delete"),
        )
    }
    val onSeparatorClick = remember {
        {
            latestOnAmountChange.value(
                UnitAmountEntry.appendSeparator(latestAmount.value, latestDecimals.value),
            )
        }
    }
    val onDeleteClick = remember {
        {
            val current = latestAmount.value
            if (current.isNotEmpty()) {
                latestOnAmountChange.value(UnitAmountEntry.backspace(current))
            } else {
                latestOnDeleteWhenEmpty.value?.invoke()
                Unit
            }
        }
    }
    val onDeleteLongClick = remember {
        {
            if (latestAmount.value.isNotEmpty()) latestOnAmountChange.value("")
        }
    }
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val keyHeight = ((maxHeight - KeyGap * 3) / 4)
            .coerceIn(NumberPadMinimumKeyHeight, NumberPadPreferredKeyHeight)
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(KeyGap),
        ) {
            rows.forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(KeyGap),
                ) {
                    row.forEach { key ->
                        when (key) {
                            "" -> Box(modifier = Modifier.weight(1f).height(keyHeight))
                            separatorKey -> NumberPadKey(
                                modifier = Modifier.weight(1f).height(keyHeight),
                                contentDescription = "Decimal point",
                                onClick = onSeparatorClick,
                            ) {
                                Text(
                                    text = key,
                                    style = CashuTheme.type.numberPadKey,
                                )
                            }
                            "delete" -> NumberPadKey(
                                modifier = Modifier.weight(1f).height(keyHeight),
                                contentDescription = "Delete. Long press to clear.",
                                onClick = onDeleteClick,
                                onLongClick = onDeleteLongClick,
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Outlined.Backspace,
                                    contentDescription = null,
                                )
                            }
                            else -> {
                                val onDigitClick = remember(key) {
                                    {
                                        latestOnAmountChange.value(
                                            UnitAmountEntry.append(
                                                key,
                                                latestAmount.value,
                                                latestDecimals.value,
                                            ),
                                        )
                                    }
                                }
                                NumberPadKey(
                                    modifier = Modifier.weight(1f).height(keyHeight),
                                    contentDescription = key,
                                    onClick = onDigitClick,
                                ) {
                                    Text(
                                        text = key,
                                        style = CashuTheme.type.numberPadKey,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Holds [room] back for the amount cell above an amount-entry footer. A column
 * measures the footer before its weighted amount cell, so on a short screen
 * the keys give up height, down to their 48dp minimum, before the amount's
 * note line is squeezed out.
 */
fun Modifier.leavingRoomAbove(room: Dp): Modifier = layout { measurable, constraints ->
    val maxHeight = if (constraints.hasBoundedHeight) {
        (constraints.maxHeight - room.roundToPx()).coerceAtLeast(constraints.minHeight)
    } else {
        constraints.maxHeight
    }
    val placeable = measurable.measure(constraints.copy(maxHeight = maxHeight))
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

/**
 * Shared tail for every amount-entry screen: [NumberPad] followed by a primary
 * action button, spaced with the 16dp keypad-to-button gap
 * and a bottom spacer sized to the real navigation-bar/gesture-bar inset.
 * Centralizing this stops each screen from hand-deriving its own spacing.
 */
@Composable
fun NumberPadFooter(
    amount: String,
    onAmountChange: (String) -> Unit,
    buttonText: String,
    onButtonClick: () -> Unit,
    modifier: Modifier = Modifier,
    decimals: Int = 0,
    buttonEnabled: Boolean = true,
    buttonLoading: Boolean = false,
    buttonModifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        NumberPad(
            amount = amount,
            onAmountChange = onAmountChange,
            decimals = decimals,
            modifier = Modifier
                .weight(1f, fill = false)
                .padding(horizontal = CashuTheme.spacing.snug),
        )
        Spacer(Modifier.height(CashuTheme.spacing.comfortable))
        PrimaryButton(
            text = buttonText,
            onClick = onButtonClick,
            modifier = buttonModifier,
            enabled = buttonEnabled,
            loading = buttonLoading,
        )
        // Breathing room above the gesture area — the app-wide bottom-CTA
        // margin (see AddMintSheet/PaymentStatusScreen), matching iOS's
        // .padding(.bottom, 16). The raw inset alone left the button flush
        // against the screen edge.
        Spacer(Modifier.height(CashuTheme.spacing.comfortable))
        Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NumberPadKey(
    contentDescription: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val reduceMotion = rememberReducedMotion()
    // A key has no surface of its own, so the glyph answers: it dims and dips
    // the instant it is touched and comes back a little slower. This is the
    // most pressed control in the app, and a dim alone is easy to miss on a
    // bare digit. The spec is chosen on the press edge, as the buttons do.
    val spec = tween<Float>(durationMillis = if (pressed) KeyPressInMs else KeyPressOutMs)
    val alpha by animateFloatAsState(
        targetValue = if (pressed) KeyPressedAlpha else 1f,
        animationSpec = spec,
        label = "key-press-alpha",
    )
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reduceMotion) KeyPressedScale else 1f,
        animationSpec = spec,
        label = "key-press-scale",
    )
    Box(
        modifier = modifier
            .graphicsLayer {
                this.alpha = alpha
                scaleX = scale
                scaleY = scale
            }
            .semantics {
                this.contentDescription = contentDescription
            }
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null, // No ripple: the glyph itself answers
                onClickLabel = contentDescription,
                onLongClickLabel = onLongClick?.let { "Clear" },
                onLongClick = onLongClick?.let {
                    {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        it()
                    }
                },
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                },
            ),
        contentAlignment = Alignment.Center,
        content = { content() },
    )
}
