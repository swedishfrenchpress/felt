package com.swedishfrenchpress.felt.ui.vault

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.Vault.VaultShortfall
import com.swedishfrenchpress.felt.ui.components.CashuModalBottomSheet
import com.swedishfrenchpress.felt.ui.components.CompactSheetContent
import com.swedishfrenchpress.felt.ui.components.PrimaryButton
import com.swedishfrenchpress.felt.ui.components.rememberSheetDismissAction
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.shrinkingToFit
import com.swedishfrenchpress.felt.ui.theme.withMonoDigits

/** Test tags, the iPhone app's accessibility identifiers. */
object VaultShortfallTags {
    const val SHEET = "vault-shortfall"
    const val RECEIVE = "vault-short-receive"
}

/**
 * Opened by Move bitcoin in when the wallet holds too little (iOS
 * `VaultShortfallSheet`): the least the vault takes and why, then what the
 * wallet holds, the fee to move in and what is still needed, as plain rows,
 * and Receive bitcoin. No picture: the vault's open padlock is already
 * behind the sheet (DESIGN.md, "Too little to move in").
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultShortfallSheet(
    shortfall: VaultShortfall,
    useBitcoinSymbol: Boolean,
    onReceive: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val dismissAction = rememberSheetDismissAction(sheetState)
    CashuModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = CashuTheme.colors.compactSheetContainer,
    ) {
        CompactSheetContent {
            VaultShortfallContent(
                shortfall = shortfall,
                useBitcoinSymbol = useBitcoinSymbol,
                onReceive = {
                    dismissAction {
                        onDismiss()
                        onReceive()
                    }
                },
            )
        }
    }
}

/** The sheet's body, apart from the sheet, for previews. */
@Composable
internal fun VaultShortfallContent(
    shortfall: VaultShortfall,
    useBitcoinSymbol: Boolean,
    onReceive: () -> Unit,
) {
    val formatter = remember { AmountFormatter() }
    fun sats(value: Long) = formatter.formatWalletSats(value, useBitcoinSymbol)
    fun spoken(value: Long) = formatter.satsParts(value, useBitcoinSymbol).spoken
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 24.dp)
            .padding(top = 20.dp, bottom = 20.dp)
            .testTag(VaultShortfallTags.SHEET),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Not Enough to Move In",
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = "${sats(shortfall.least)} is the least you can move in. With less, moving back would eat too much of it.",
                style = MaterialTheme.typography.bodyLarge.withMonoDigits(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        Column(
            modifier = Modifier.padding(horizontal = 4.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ShortfallRow("In your wallet", sats(shortfall.held), spoken(shortfall.held))
            shortfall.moveInFee?.let { fee ->
                ShortfallRow("Fee to move in", "about ${sats(fee)}", "about ${spoken(fee)}")
            }
            ShortfallRow("Still needed", sats(shortfall.needed), spoken(shortfall.needed))
        }
        // In the inverted ink: the one thing to do from here.
        PrimaryButton(
            text = "Receive bitcoin",
            onClick = onReceive,
            colors = ButtonDefaults.buttonColors(),
            modifier = Modifier.testTag(VaultShortfallTags.RECEIVE),
        )
    }
}

/**
 * A plain label and value, the value at the trailing edge. At the largest
 * text sizes the value goes under its label, so neither is cut.
 */
@Composable
private fun ShortfallRow(label: String, value: String, spoken: String) {
    val labelStyle = MaterialTheme.typography.bodyLarge
    val valueStyle = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium).withMonoDigits()
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val valueColor = MaterialTheme.colorScheme.onSurface
    val modifier = Modifier
        .fillMaxWidth()
        .clearAndSetSemantics { contentDescription = "$label, $spoken" }
    if (LocalDensity.current.fontScale >= LARGEST_TEXT_SCALE) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = labelStyle, color = labelColor)
            Text(value, style = valueStyle, color = valueColor)
        }
    } else {
        Row(modifier, verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = labelStyle, color = labelColor)
            Spacer(Modifier.width(12.dp))
            Text(
                value,
                style = valueStyle,
                color = valueColor,
                maxLines = 1,
                autoSize = valueStyle.shrinkingToFit(0.5f),
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f),
            )
        }
    }
}
