package com.swedishfrenchpress.felt.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.ui.components.SelectionRow

/**
 * Which chain the wallet runs on: [networks] are the ones this build offers
 * (Bitcoin, Signet and SHRINCSnet in every build, Regtest only in a debug
 * build). The same seed has a separate wallet on each, so switching shows
 * that network's own balance.
 */
@Composable
internal fun NetworkPickerSheet(
    networks: List<BitcoinNetwork>,
    selected: BitcoinNetwork,
    onSelect: (BitcoinNetwork) -> Unit,
    onDismiss: () -> Unit,
    onBackdropVisibilityChanged: (Boolean) -> Unit = {},
) {
    SettingsSheet(
        title = "Network",
        tag = "network-sheet",
        onDismiss = onDismiss,
        onBackdropVisibilityChanged = onBackdropVisibilityChanged,
    ) {
        Column(modifier = Modifier.selectableGroup()) {
            networks.forEach { network ->
                SelectionRow(
                    title = network.displayName,
                    description = network.summary(),
                    selected = network == selected,
                    onClick = { onSelect(network) },
                    titleWeight = FontWeight.SemiBold,
                    reservesCheckSpace = true,
                    modifier = Modifier.testTag("network-${network.id}"),
                )
            }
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
