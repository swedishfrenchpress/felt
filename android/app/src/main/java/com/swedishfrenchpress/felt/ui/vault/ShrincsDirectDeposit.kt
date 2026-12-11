package com.swedishfrenchpress.felt.ui.vault

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.ui.components.ActivityDetailSheet
import com.swedishfrenchpress.felt.ui.components.GroupedAddressLines
import com.swedishfrenchpress.felt.ui.components.PrimaryButton
import com.swedishfrenchpress.felt.ui.components.QrCard
import com.swedishfrenchpress.felt.ui.components.measureGroupedAddress
import kotlinx.coroutines.delay

/** Test tags, the iPhone app's accessibility identifiers. */
object ShrincsDepositTags {
    const val OPEN = "shrincs-direct-deposit"
    const val ADDRESS = "shrincs-direct-address"
    const val COPY = "shrincs-copy-direct-address"
}

/** While the sheet is up, the vault looks for the deposit this often. */
private const val DEPOSIT_LOOK_MS = 8_000L

/**
 * Deposit L-BTC directly (iOS `ShrincsVaultView`'s direct deposit sheet):
 * the vault's confidential staging address as a code to scan, the address
 * in groups of four, one line saying what to send, and Copy address. What
 * lands there is swept into the vault, as SideSwap's peg-in is. Opened only
 * from its button on the empty vault. While it is up the vault looks for
 * the deposit every 8 seconds, and it closes once the bitcoin is in.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShrincsDirectDepositSheet(
    address: String,
    isMainnet: Boolean,
    onCopy: () -> Unit,
    onLook: suspend () -> Unit,
    onDismiss: () -> Unit,
) {
    val look by rememberUpdatedState(onLook)
    LaunchedEffect(Unit) {
        while (true) {
            delay(DEPOSIT_LOOK_MS)
            look()
        }
    }
    ActivityDetailSheet(title = "Liquid vault address", onDismissRequest = onDismiss, fitsContent = true) {
        ShrincsDirectDepositContent(address = address, isMainnet = isMainnet, onCopy = onCopy)
    }
}

/** The sheet's body, apart from the sheet, for previews. */
@Composable
internal fun ShrincsDirectDepositContent(address: String, isMainnet: Boolean, onCopy: () -> Unit) {
    val large = LocalDensity.current.fontScale >= LARGEST_TEXT_SCALE
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        QrCard(
            content = address,
            size = if (large) 168.dp else 208.dp,
            onCopy = onCopy,
            shareSubject = "Liquid vault address",
            modifier = Modifier.padding(top = 8.dp),
        )
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // In groups of four, as the Receive tab shows an address: one
            // unbroken run would wrap at whatever letter the line ran out on.
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = "Liquid vault address, $address" }
                    .testTag(ShrincsDepositTags.ADDRESS),
                contentAlignment = Alignment.Center,
            ) {
                val measure = measureGroupedAddress(address, maxWidth)
                GroupedAddressLines(address = address, groupsPerLine = measure.groupsPerLine)
            }
            Text(
                // The staging address: what arrives there is swept into the
                // vault by itself (iOS's words).
                if (isMainnet) {
                    "Send L-BTC to this confidential Liquid address (27,000 sat or more). felt automatically locks it into your SHRINCS Simplicity vault."
                } else {
                    "Send Liquid Testnet L-BTC to this confidential address. felt automatically locks it into your SHRINCS vault."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        PrimaryButton("Copy address", onCopy, Modifier.testTag(ShrincsDepositTags.COPY))
    }
}
