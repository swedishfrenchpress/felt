package com.swedishfrenchpress.felt.ui.receive

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.swedishfrenchpress.felt.Core.AmountDisplayPrimary
import com.swedishfrenchpress.felt.Core.BitcoinAmountEntry
import com.swedishfrenchpress.felt.Core.PriceService
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.ui.components.AmountFlipDisplay
import com.swedishfrenchpress.felt.ui.components.CashuModalBottomSheet
import com.swedishfrenchpress.felt.ui.components.NumberPadFooter
import com.swedishfrenchpress.felt.ui.components.SheetHeader
import com.swedishfrenchpress.felt.ui.components.rememberSheetDismissAction
import com.swedishfrenchpress.felt.ui.theme.CashuTheme

/**
 * The keypad behind "Request amount". Done with an amount puts it into the
 * QR code's request; Done with the pad empty returns to the plain address.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RequestAmountSheet(
    initialAmount: Long?,
    settingsManager: SettingsManager,
    priceService: PriceService,
    onDone: (Long?) -> Unit,
    onDismiss: () -> Unit,
) {
    val settings by settingsManager.state.collectAsState()
    val priceState by priceService.state.collectAsState()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val dismiss = rememberSheetDismissAction(sheetState)
    val btcPrice = priceState.btcPrice.takeIf { settings.showFiatBalance && it > 0 }
    val entryContext = BitcoinAmountEntry.context(settings.amountDisplayPrimary, btcPrice ?: 0.0)
    var amount by remember { mutableStateOf(BitcoinAmountEntry.rawForSats(initialAmount ?: 0L, entryContext)) }
    // Flipping between bitcoin and fiat keeps the amount and retypes the pad.
    var previousEntryContext by remember { mutableStateOf(entryContext) }
    LaunchedEffect(entryContext) {
        amount = BitcoinAmountEntry.convert(amount, previousEntryContext, entryContext)
        previousEntryContext = entryContext
    }
    CashuModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetGesturesEnabled = !dismiss.isDismissing,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = CashuTheme.spacing.comfortable),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SheetHeader(title = "Request amount")
            Spacer(Modifier.weight(1f))
            AmountFlipDisplay(
                amountSats = BitcoinAmountEntry.amountSats(amount, entryContext),
                primary = entryContext.primary,
                onFlip = { settingsManager.setAmountDisplayPrimary(it.rawValue) },
                btcPrice = btcPrice,
                currencyCode = priceState.currencyCode,
                useBitcoinSymbol = settings.useBitcoinSymbol,
                entryRaw = amount,
                primaryAccessibilityPrefix = "Requested amount",
            )
            Spacer(Modifier.weight(1f))
            NumberPadFooter(
                amount = amount,
                onAmountChange = { amount = it },
                decimals = if (entryContext.primary == AmountDisplayPrimary.Fiat) 2 else 0,
                buttonText = "Done",
                onButtonClick = {
                    val sats = BitcoinAmountEntry.amountSats(amount, entryContext).takeIf { it > 0L }
                    dismiss { onDone(sats) }
                },
            )
        }
    }
}
