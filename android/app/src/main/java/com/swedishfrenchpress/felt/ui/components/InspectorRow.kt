package com.swedishfrenchpress.felt.ui.components

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.shrinkingToFit
import com.swedishfrenchpress.felt.ui.theme.withMonoDigits

// Inspector leading icon stays at 18dp (a touch smaller than the 20dp body icon size)
// so the inspector reads as denser metadata, not list-row chrome.
private val InspectorLeadingIconSize = 18.dp
private val InspectorEditHintSize = 16.dp

/** Payment flows share an inset column; compact History receipts use the full sheet width. */
internal val PaymentDetailMaxWidth = 320.dp

enum class InspectorRowStyle { Payment, History, Standard }

internal fun Modifier.paymentDetailWidth(): Modifier = fillMaxWidth()
    .wrapContentWidth(Alignment.CenterHorizontally)
    .widthIn(max = PaymentDetailMaxWidth)
    .fillMaxWidth()

/**
 * Two-column metadata row used inside Cashu Request / Transaction Detail inspector
 * groups. Optional leading icon, optional pencil affordance for editable rows
 * (which trigger a sub-sheet on tap), optional quiet trailing affordance for
 * other tappable rows (e.g. tap-to-copy: ContentCopy → green Check).
 *
 * @param loading skeleton fill-in (iOS `.redacted(.placeholder)` on confirm fee
 *   rows): while true a quiet placeholder bar holds the value slot, then the
 *   real value crossfades in place when it lands.
 * @param secondaryValue optional caption beneath the value (the speed under
 *   a network fee), always quiet onSurfaceVariant.
 */
@Composable
fun InspectorRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    editable: Boolean = false,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    trailingIcon: ImageVector? = null,
    trailingIconTint: Color? = null,
    valueMonospaced: Boolean = false,
    valueColor: Color? = null,
    secondaryValue: String? = null,
    loading: Boolean = false,
    style: InspectorRowStyle = InspectorRowStyle.Payment,
    /**
     * The value is a number that must not break across lines (an amount, a
     * fee): stacked under its label it keeps to one line and shrinks to half
     * size before it would be cut.
     */
    keepsValueWhole: Boolean = false,
    /** A value that sums the rows above it is set heavier (a receipt's "Back in your wallet"). */
    valueFontWeight: FontWeight? = null,
) {
    // iOS's detail rows are footnote-size, 13.
    val rowStyle = if (style == InspectorRowStyle.Standard) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodySmall
    val columnModifier = when (style) {
        InspectorRowStyle.Payment -> modifier.paymentDetailWidth()
        InspectorRowStyle.History -> modifier.fillMaxWidth().heightIn(min = 44.dp)
        InspectorRowStyle.Standard -> modifier.fillMaxWidth()
    }
    // Standard rows never stack, so bypass BoxWithConstraints subcomposition
    // and TextMeasurer text measurement on this hot path.
    if (style == InspectorRowStyle.Standard) {
        InspectorRowContent(
            label = label,
            value = value,
            rowStyle = rowStyle,
            style = style,
            stacked = false,
            leadingIcon = leadingIcon,
            editable = editable,
            enabled = enabled,
            onClick = onClick,
            trailingIcon = trailingIcon,
            trailingIconTint = trailingIconTint,
            valueMonospaced = valueMonospaced,
            valueColor = valueColor,
            secondaryValue = secondaryValue,
            loading = loading,
            valueFontWeight = valueFontWeight,
            modifier = columnModifier,
        )
        return
    }
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(modifier = columnModifier) {
        val gapCount = 1 + (if (leadingIcon != null) 1 else 0) + (if (editable || trailingIcon != null) 1 else 0)
        val decorationWidth = CashuTheme.spacing.default * gapCount +
            (if (leadingIcon != null) InspectorLeadingIconSize else 0.dp) +
            (if (editable || trailingIcon != null) InspectorEditHintSize else 0.dp)
        val availableWidth = with(density) {
            (maxWidth - CashuTheme.spacing.comfortable * 2 - decorationWidth).roundToPx()
        }
        val labelWidth = textMeasurer.measure(AnnotatedString(label), rowStyle, maxLines = 1, softWrap = false).size.width
        val valueWidth = textMeasurer.measure(
            AnnotatedString(value),
            if (valueMonospaced) rowStyle.withMonoDigits() else rowStyle,
            maxLines = 1,
            softWrap = false,
        ).size.width
        val stacked = density.fontScale > 1.3f || labelWidth + valueWidth > availableWidth
        InspectorRowContent(
            label = label,
            value = value,
            rowStyle = rowStyle,
            style = style,
            stacked = stacked,
            leadingIcon = leadingIcon,
            editable = editable,
            enabled = enabled,
            onClick = onClick,
            trailingIcon = trailingIcon,
            trailingIconTint = trailingIconTint,
            valueMonospaced = valueMonospaced,
            valueColor = valueColor,
            secondaryValue = secondaryValue,
            loading = loading,
            keepsValueWhole = keepsValueWhole,
            valueFontWeight = valueFontWeight,
            modifier = Modifier,
        )
    }
}

@Composable
private fun InspectorRowContent(
    label: String,
    value: String,
    rowStyle: TextStyle,
    style: InspectorRowStyle,
    stacked: Boolean,
    leadingIcon: ImageVector?,
    editable: Boolean,
    enabled: Boolean,
    onClick: (() -> Unit)?,
    trailingIcon: ImageVector?,
    trailingIconTint: Color?,
    valueMonospaced: Boolean,
    valueColor: Color?,
    secondaryValue: String?,
    loading: Boolean,
    keepsValueWhole: Boolean = false,
    valueFontWeight: FontWeight? = null,
    modifier: Modifier = Modifier,
) {
    val paymentDetails = style == InspectorRowStyle.Payment
    val rowMod = if (onClick != null) {
        modifier
            .heightIn(min = 44.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .alpha(if (enabled) 1f else 0.5f)
    } else {
        modifier
    }
    Column(
        modifier = rowMod.padding(
            horizontal = CashuTheme.spacing.comfortable,
            vertical = if (paymentDetails) CashuTheme.spacing.snug else CashuTheme.spacing.default,
        ),
        verticalArrangement = Arrangement.spacedBy(CashuTheme.spacing.snug, Alignment.CenterVertically),
    ) {
        if (stacked) {
            Text(label, style = rowStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(CashuTheme.spacing.default),
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(InspectorLeadingIconSize),
                )
            }
            if (!stacked) {
                Text(
                    text = label,
                    style = rowStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // Values align to the trailing edge in columns, or to the label
            // above when a row stacks for long values or accessibility text.
            Box(modifier = Modifier.weight(1f), contentAlignment = if (stacked) Alignment.CenterStart else Alignment.CenterEnd) {
                SkeletonValue(loading = loading) {
                    Column(horizontalAlignment = if (stacked) Alignment.Start else Alignment.End) {
                        // Stacked, a long value wraps: a server's host at its dots
                        // and hyphens, not mid-word.
                        val drawnValue = if (stacked && !keepsValueWhole) withHostBreaks(value) else value
                        val valueStyle = (if (valueMonospaced) rowStyle.withMonoDigits() else rowStyle)
                            .let { if (valueFontWeight != null) it.copy(fontWeight = valueFontWeight) else it }
                        val whole = stacked && keepsValueWhole
                        Text(
                            text = drawnValue,
                            modifier = if (stacked) Modifier.fillMaxWidth().plainTextSemantics(value, drawnValue) else Modifier,
                            style = valueStyle,
                            color = valueColor ?: MaterialTheme.colorScheme.onSurface,
                            maxLines = if (whole) 1 else if (stacked) Int.MAX_VALUE else if (style == InspectorRowStyle.Standard) 1 else 2,
                            softWrap = !whole,
                            overflow = if (stacked) TextOverflow.Clip else TextOverflow.MiddleEllipsis,
                            textAlign = if (stacked) TextAlign.Start else TextAlign.End,
                            autoSize = if (whole) valueStyle.shrinkingToFit(0.5f) else null,
                        )
                        if (secondaryValue != null) {
                            Text(
                                text = secondaryValue,
                                modifier = if (stacked) Modifier.fillMaxWidth() else Modifier,
                                style = if (valueMonospaced) {
                                    MaterialTheme.typography.bodyMedium.withMonoDigits()
                                } else MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = if (stacked) Int.MAX_VALUE else 1,
                                overflow = if (stacked) TextOverflow.Clip else TextOverflow.MiddleEllipsis,
                                textAlign = if (stacked) TextAlign.Start else TextAlign.End,
                            )
                        }
                    }
                }
            }
            if (editable) {
                Icon(
                    imageVector = Icons.Outlined.Edit,
                    contentDescription = "Edit $label",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(InspectorEditHintSize),
                )
            } else if (trailingIcon != null) {
                Icon(
                    imageVector = trailingIcon,
                    contentDescription = null,
                    tint = trailingIconTint ?: MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(InspectorEditHintSize),
                )
            }
        }
    }
}

