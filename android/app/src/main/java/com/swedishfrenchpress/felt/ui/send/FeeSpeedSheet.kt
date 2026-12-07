package com.swedishfrenchpress.felt.ui.send

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.Bitcoin.FeeSpeed
import com.swedishfrenchpress.felt.Core.Bitcoin.SendPreparation
import com.swedishfrenchpress.felt.ui.components.CashuModalBottomSheet
import com.swedishfrenchpress.felt.ui.components.FlowSheetTitle
import com.swedishfrenchpress.felt.ui.components.rememberSheetDismissAction
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.shrinkingToFit
import com.swedishfrenchpress.felt.ui.theme.withMonoDigits

/**
 * The three speeds behind the review's Network fee row. Each shows the exact
 * fee of the transaction built for it, as an amount and never as a rate. A
 * speed the balance cannot pay for stays in the list, switched off.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FeeSpeedSheet(
    preparations: Map<FeeSpeed, SendPreparation>,
    selected: FeeSpeed,
    formatFee: (Long) -> String,
    onSelect: (FeeSpeed) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val dismiss = rememberSheetDismissAction(sheetState)
    CashuModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetGesturesEnabled = !dismiss.isDismissing,
    ) {
        Column(Modifier.navigationBarsPadding()) {
            FlowSheetTitle(title = "Network fee")
            FeeSpeedRows(
                fees = FeeSpeed.entries.associateWith { speed ->
                    (preparations[speed] as? SendPreparation.Ready)?.prepared?.feeSats
                },
                selected = selected,
                formatFee = formatFee,
                onSelect = { speed -> dismiss { onSelect(speed) } },
            )
            Spacer(Modifier.height(CashuTheme.spacing.snug))
        }
    }
}

/** The speeds as rows, one choice of three. A speed with no fee could not be built. */
@Composable
internal fun FeeSpeedRows(
    fees: Map<FeeSpeed, Long?>,
    selected: FeeSpeed,
    formatFee: (Long) -> String,
    onSelect: (FeeSpeed) -> Unit,
) {
    Column(
        modifier = Modifier
            .selectableGroup()
            .testTag(UiTestTags.SendFeeSpeeds),
    ) {
        FeeSpeed.entries.forEach { speed ->
            FeeSpeedRow(
                speed = speed,
                fee = fees[speed]?.let(formatFee),
                selected = speed == selected,
                onClick = { onSelect(speed) },
            )
        }
    }
}

/**
 * One speed: its name and wait, its fee and the check. The fee sits beside
 * the words while both fit whole, and under them when they do not, so a fee
 * is never broken across lines.
 */
@Composable
private fun FeeSpeedRow(
    speed: FeeSpeed,
    fee: String?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val enabled = fee != null
    val choose = onClick
    val titleStyle = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium)
    val detailStyle = MaterialTheme.typography.bodyMedium
    val feeStyle = MaterialTheme.typography.bodyLarge.withMonoDigits()
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .clearAndSetSemantics {
                contentDescription = listOfNotNull(
                    speed.title,
                    speed.detail,
                    fee ?: "Not enough bitcoin for this fee",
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
            .padding(horizontal = RowSidePadding, vertical = CashuTheme.spacing.default)
            .alpha(if (enabled) 1f else DisabledAlpha),
    ) {
        fun width(text: String, style: TextStyle) = with(density) {
            measurer.measure(text, style, softWrap = false, maxLines = 1).size.width.toDp()
        }
        val words = maxOf(width(speed.title, titleStyle), width(speed.detail, detailStyle))
        val feeWidth = fee?.let { width(it, feeStyle) } ?: 0.dp
        val inline = words + Gap + MinimumSpace + feeWidth + Gap + CheckSize <= maxWidth
        if (inline) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SpeedWords(speed, titleStyle, detailStyle, Modifier.weight(1f))
                if (fee != null) {
                    Spacer(Modifier.width(Gap))
                    FeeText(fee, feeStyle, autoSize = false)
                }
                Spacer(Modifier.width(Gap))
                Check(selected)
            }
        } else {
            Row(verticalAlignment = Alignment.Top) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    SpeedWords(speed, titleStyle, detailStyle)
                    if (fee != null) FeeText(fee, feeStyle, autoSize = true)
                }
                Spacer(Modifier.width(Gap))
                Check(selected)
            }
        }
    }
}

@Composable
private fun SpeedWords(speed: FeeSpeed, titleStyle: TextStyle, detailStyle: TextStyle, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(text = speed.title, style = titleStyle, color = MaterialTheme.colorScheme.onSurface)
        Text(text = speed.detail, style = detailStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The fee, whole on one line. Under the words it shrinks to half before it would be cut. */
@Composable
private fun FeeText(fee: String, style: TextStyle, autoSize: Boolean) {
    Text(
        text = fee,
        style = style,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        softWrap = false,
        autoSize = if (autoSize) style.shrinkingToFit(0.5f) else null,
    )
}

@Composable
private fun Check(selected: Boolean) {
    Icon(
        imageVector = Icons.Filled.Check,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = if (selected) 1f else 0f),
        modifier = Modifier.size(CheckSize),
    )
}

private val RowSidePadding = 20.dp
private val Gap = 12.dp
private val MinimumSpace = 8.dp
private val CheckSize = 20.dp
private const val DisabledAlpha = 0.38f
