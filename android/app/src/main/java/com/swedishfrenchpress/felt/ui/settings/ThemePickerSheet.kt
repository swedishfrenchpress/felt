package com.swedishfrenchpress.felt.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.swedishfrenchpress.felt.Core.AppAppearance
import com.swedishfrenchpress.felt.ui.components.CashuModalBottomSheet
import com.swedishfrenchpress.felt.ui.components.FlowSheetTitle
import com.swedishfrenchpress.felt.ui.components.SelectionRow
import com.swedishfrenchpress.felt.ui.components.rememberSheetDismissAction
import com.swedishfrenchpress.felt.ui.theme.CashuTheme

/** The Theme setting: light, dark, or whatever the phone is set to. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ThemePickerSheet(
    selected: AppAppearance,
    onSelect: (AppAppearance) -> Unit,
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
                .selectableGroup(),
        ) {
            FlowSheetTitle(title = "Theme")
            AppAppearance.entries.forEach { appearance ->
                SelectionRow(
                    title = appearance.title,
                    selected = appearance == selected,
                    onClick = { dismiss { onSelect(appearance) } },
                )
            }
            Spacer(Modifier.height(CashuTheme.spacing.snug))
        }
    }
}
