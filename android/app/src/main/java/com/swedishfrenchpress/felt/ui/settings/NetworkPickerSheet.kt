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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.ui.components.FeltModalBottomSheet
import com.swedishfrenchpress.felt.ui.components.FlowSheetTitle
import com.swedishfrenchpress.felt.ui.components.SelectionRow
import com.swedishfrenchpress.felt.ui.components.rememberSheetDismissAction
import com.swedishfrenchpress.felt.ui.theme.FeltTheme

/**
 * Which chain the wallet runs on: [networks] are the ones this build offers
 * (Bitcoin, Signet and SHRINCSnet in every build, Regtest only in a debug
 * build). The same seed has a separate wallet on each, so switching shows
 * that network's own balance. The choice settles the setting, so the sheet
 * closes on it, on the network already in use as well.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NetworkPickerSheet(
    networks: List<BitcoinNetwork>,
    selected: BitcoinNetwork,
    onSelect: (BitcoinNetwork) -> Unit,
    onDismiss: () -> Unit,
    onBackdropVisibilityChanged: (Boolean) -> Unit = {},
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val dismiss = rememberSheetDismissAction(sheetState)
    FeltModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetGesturesEnabled = !dismiss.isDismissing,
        onBackdropVisibilityChanged = onBackdropVisibilityChanged,
    ) {
        Column(modifier = Modifier.testTag("network-sheet").navigationBarsPadding()) {
            FlowSheetTitle(title = "Network")
            Column(modifier = Modifier.selectableGroup()) {
                networks.forEach { network ->
                    SelectionRow(
                        title = network.displayName,
                        description = network.summary(),
                        selected = network == selected,
                        onClick = {
                            // The first tap is the choice; the sheet is then on its way out.
                            if (!dismiss.isDismissing) {
                                onSelect(network)
                                dismiss(onDismiss)
                            }
                        },
                        titleWeight = FontWeight.SemiBold,
                        reservesCheckSpace = true,
                        modifier = Modifier.testTag("network-${network.id}"),
                    )
                }
            }
            Spacer(Modifier.height(FeltTheme.spacing.section))
        }
    }
}

/** One line under each network's name, as on iOS. */
private fun BitcoinNetwork.summary(): String = when (this) {
    BitcoinNetwork.Bitcoin -> "Real bitcoin."
    BitcoinNetwork.Signet -> "A test network. Its coins are worth nothing."
    BitcoinNetwork.Regtest -> "A private test chain on your own computer."
    BitcoinNetwork.Shrincsnet -> "A test network for post-quantum locks. Its coins are worth nothing, and it may be reset."
}
