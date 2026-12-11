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
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.ui.components.CashuModalBottomSheet
import com.swedishfrenchpress.felt.ui.components.FlowSheetTitle
import com.swedishfrenchpress.felt.ui.components.SelectionRow
import com.swedishfrenchpress.felt.ui.components.rememberSheetDismissAction
import com.swedishfrenchpress.felt.ui.theme.CashuTheme

/**
 * Which chain the wallet runs on: [networks] are the ones this build offers
 * (Regtest only in a debug build). The same seed has a separate wallet on
 * each, so switching shows that network's own balance.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NetworkPickerSheet(
    networks: List<BitcoinNetwork>,
    selected: BitcoinNetwork,
    onSelect: (BitcoinNetwork) -> Unit,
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
            FlowSheetTitle(title = "Network")
            networks.forEach { network ->
                SelectionRow(
                    title = network.displayName,
                    description = network.summary(),
                    selected = network == selected,
                    onClick = { onSelect(network) },
                )
            }
            Spacer(Modifier.height(CashuTheme.spacing.snug))
        }
    }
}

/** One line under each network's name, as on iOS. */
private fun BitcoinNetwork.summary(): String = when (this) {
    BitcoinNetwork.Bitcoin -> "Real bitcoin."
    BitcoinNetwork.Signet -> "A test network. Its coins are worth nothing."
    BitcoinNetwork.Regtest -> "A private test chain on your own computer."
}
