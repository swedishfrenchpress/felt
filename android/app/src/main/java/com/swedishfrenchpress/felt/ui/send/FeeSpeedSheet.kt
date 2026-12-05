package com.swedishfrenchpress.felt.ui.send

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.swedishfrenchpress.felt.Core.Bitcoin.FeeSpeed
import com.swedishfrenchpress.felt.Core.Bitcoin.SendPreparation
import com.swedishfrenchpress.felt.ui.components.CashuModalBottomSheet
import com.swedishfrenchpress.felt.ui.components.FlowSheetTitle
import com.swedishfrenchpress.felt.ui.components.SelectionRow
import com.swedishfrenchpress.felt.ui.components.rememberSheetDismissAction
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import com.swedishfrenchpress.felt.ui.theme.CashuTheme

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
        Column(
            modifier = Modifier
                .navigationBarsPadding()
                .selectableGroup()
                .testTag(UiTestTags.SendFeeSpeeds),
        ) {
            FlowSheetTitle(title = "Network fee")
            FeeSpeed.entries.forEach { speed ->
                val prepared = (preparations[speed] as? SendPreparation.Ready)?.prepared
                SelectionRow(
                    title = speed.title,
                    description = speed.detail,
                    selected = speed == selected,
                    enabled = prepared != null,
                    trailingValue = prepared?.let { formatFee(it.feeSats) }
                        ?: SendAmountEntry.InsufficientBalanceNote,
                    onClick = { dismiss { onSelect(speed) } },
                )
            }
            Spacer(Modifier.height(CashuTheme.spacing.snug))
        }
    }
}
