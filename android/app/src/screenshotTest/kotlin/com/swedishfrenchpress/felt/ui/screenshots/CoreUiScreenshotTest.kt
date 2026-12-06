package com.swedishfrenchpress.felt.ui.screenshots

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CurrencyBitcoin
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.swedishfrenchpress.felt.Core.AmountDisplayPrimary
import com.swedishfrenchpress.felt.Core.AmountDisplayText
import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction
import com.swedishfrenchpress.felt.ui.components.AmountFlipDisplay
import com.swedishfrenchpress.felt.ui.components.BalanceDisplay
import com.swedishfrenchpress.felt.ui.components.CashuTextField
import com.swedishfrenchpress.felt.ui.components.CompactSheetContent
import com.swedishfrenchpress.felt.ui.components.MethodActionRow
import com.swedishfrenchpress.felt.ui.components.NavRow
import com.swedishfrenchpress.felt.ui.components.NumberPad
import com.swedishfrenchpress.felt.ui.components.PaymentStatusPhase
import com.swedishfrenchpress.felt.ui.components.PaymentStatusScreen
import com.swedishfrenchpress.felt.ui.components.QrCard
import com.swedishfrenchpress.felt.ui.components.ToggleRow
import com.swedishfrenchpress.felt.ui.components.TransactionRow
import com.swedishfrenchpress.felt.ui.components.TransactionRowModel
import com.swedishfrenchpress.felt.ui.theme.AmountScale
import com.swedishfrenchpress.felt.ui.theme.CashuTheme

@PreviewTest
@Preview(name = "balance-light", widthDp = 390, heightDp = 180, showBackground = true)
@Composable
fun balanceHeaderLightScreenshot() {
    PreviewFrame {
        BalanceDisplay(
            amount = AmountDisplayText(
                primary = "12,345 sat",
                secondary = "€7.89",
                effectivePrimary = AmountDisplayPrimary.Sats,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@PreviewTest
@Preview(
    name = "balance-dark",
    widthDp = 390,
    heightDp = 180,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
fun balanceHeaderDarkScreenshot() {
    PreviewFrame(darkTheme = true) {
        BalanceDisplay(
            amount = AmountDisplayText(
                primary = "2,100 sat",
                secondary = "\$1.34",
                effectivePrimary = AmountDisplayPrimary.Sats,
            ),
            receivedDelta = "+500",
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * A nine-digit balance as Home shows it: in Home's 16 dp side padding, never
 * wider than 80% of a 390 dp window (312 dp), so it shrinks to fit that rather
 * than running to the edges (DESIGN.md, the Balance Column Rule).
 */
@PreviewTest
@Preview(name = "balance-long", widthDp = 390, heightDp = 180, showBackground = true)
@Composable
fun balanceHeaderLongScreenshot() {
    PreviewFrame(contentPadding = 16.dp) {
        BalanceDisplay(
            amount = AmountDisplayText(
                primary = "₿123,456,789",
                secondary = "\$63,638.47",
                effectivePrimary = AmountDisplayPrimary.Sats,
            ),
            primaryMaxWidth = 312.dp,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * The largest balance there can be, every bitcoin there will ever be, at the
 * largest text size on a small phone: still whole, with its unit, its line
 * under it and nothing cut off. An amount is never shortened with an ellipsis.
 */
@PreviewTest
@Preview(name = "balance-every-bitcoin", widthDp = 390, heightDp = 180, showBackground = true)
@Preview(
    name = "balance-every-bitcoin-large-text",
    widthDp = 320,
    heightDp = 260,
    fontScale = 2f,
    showBackground = true,
)
@Composable
fun balanceHeaderEveryBitcoinScreenshot() {
    PreviewFrame(contentPadding = 16.dp) {
        BalanceDisplay(
            amount = AmountDisplayText(
                primary = "2,099,999,997,690,000 sat",
                secondary = null,
                effectivePrimary = AmountDisplayPrimary.Sats,
            ),
            statusMessage = "Couldn't reach the server",
            primaryMaxWidth = 256.dp,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@PreviewTest
@Preview(name = "amount-entry", widthDp = 390, heightDp = 180, showBackground = true)
@Composable
fun amountEntryScreenshot() {
    PreviewFrame {
        AmountFlipDisplay(
            amountSats = 12_500,
            primary = AmountDisplayPrimary.Sats,
            onFlip = {},
            btcPrice = null,
            currencyCode = "USD",
            useBitcoinSymbol = false,
            entryRaw = "12500",
        )
    }
}

/** Guards Android's explicit Bitcoin glyph fallback against system-font drift. */
@PreviewTest
@Preview(name = "amount-entry-bitcoin", widthDp = 390, heightDp = 180, showBackground = true)
@Composable
fun amountEntryBitcoinScreenshot() {
    PreviewFrame {
        AmountFlipDisplay(
            amountSats = 12_500,
            primary = AmountDisplayPrimary.Sats,
            onFlip = {},
            btcPrice = null,
            currencyCode = "USD",
            useBitcoinSymbol = true,
            entryRaw = "12500",
        )
    }
}

/**
 * The whole-number-first hero, keystroke by keystroke. "21" must read as
 * twenty-one dollars: the empty pad shows no fraction at all, and the
 * fraction only appears once the decimal key is pressed.
 */
@PreviewTest
@Preview(name = "amount-entry-fiat", widthDp = 390, heightDp = 640, showBackground = true)
@Composable
fun amountEntryFiatScreenshot() {
    PreviewFrame {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("", "21", "21.", "21.5", "21.50").forEach { raw ->
                AmountFlipDisplay(
                    // A dollar is 1,000 sats at the preview's price.
                    amountSats = ((raw.toDoubleOrNull() ?: 0.0) * 1_000).toLong(),
                    primary = AmountDisplayPrimary.Fiat,
                    onFlip = {},
                    btcPrice = 100_000.0,
                    currencyCode = "USD",
                    useBitcoinSymbol = true,
                    entryRaw = raw,
                    entryScale = AmountScale.Compact,
                )
            }
        }
    }
}

/** The decimal key exists only where the unit actually has a fraction. */
@PreviewTest
@Preview(name = "number-pad-decimals", widthDp = 390, heightDp = 260, showBackground = true)
@Composable
fun numberPadDecimalsScreenshot() {
    PreviewFrame {
        NumberPad(amount = "21.50", onAmountChange = {}, decimals = 2)
    }
}

@PreviewTest
@Preview(name = "number-pad-integer", widthDp = 390, heightDp = 260, showBackground = true)
@Composable
fun numberPadIntegerScreenshot() {
    PreviewFrame {
        NumberPad(amount = "12500", onAmountChange = {}, decimals = 0)
    }
}

@PreviewTest
@Preview(name = "mixed-history", widthDp = 390, heightDp = 280, showBackground = true)
@Preview(name = "mixed-history-dark", widthDp = 390, heightDp = 280, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun mixedTransactionStatesScreenshot() {
    PreviewFrame(darkTheme = androidx.compose.foundation.isSystemInDarkTheme(), contentPadding = 0.dp) {
        Column {
            TransactionRow(
                model = transactionModel(
                    id = "incoming",
                    title = "Bitcoin received",
                    amount = 2_500,
                    type = TransactionType.Incoming,
                    status = TransactionStatus.Completed,
                    amountLabel = "2,500 sat",
                    timestamp = "Today, 12:15",
                ),
                onClick = {},
            )
            TransactionRow(
                model = transactionModel(
                    id = "pending",
                    title = "Bitcoin sent",
                    amount = 800,
                    type = TransactionType.Outgoing,
                    status = TransactionStatus.Pending,
                    amountLabel = "800 sat",
                    timestamp = "Today, 11:40",
                ),
                onClick = {},
            )
        }
    }
}

@PreviewTest
@Preview(name = "qr-request", widthDp = 390, heightDp = 360, showBackground = true)
@Composable
fun paymentRequestQrScreenshot() {
    PreviewFrame {
        QrCard(
            content = "bitcoin:bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu?amount=0.000025",
            size = 220.dp,
        )
    }
}

@PreviewTest
@Preview(name = "payment-success", widthDp = 390, heightDp = 640, showBackground = true)
@Composable
fun paymentSuccessScreenshot() {
    PreviewFrame(contentPadding = 0.dp) {
        PaymentStatusScreen(
            phase = PaymentStatusPhase.Success,
            title = "Bitcoin sent",
            successAmount = "2,500 sat",
            onDone = {},
        )
    }
}

@PreviewTest
@Preview(name = "payment-failure", widthDp = 390, heightDp = 640, showBackground = true)
@Composable
fun paymentFailureScreenshot() {
    PreviewFrame(contentPadding = 0.dp) {
        PaymentStatusScreen(
            phase = PaymentStatusPhase.Failure,
            title = "Payment failed",
            detail = "The server didn't accept this payment. Nothing was sent.",
            doneLabel = "Try Again",
            onDone = {},
        )
    }
}

@PreviewTest
@Preview(name = "payment-not-confirmed", widthDp = 390, heightDp = 640, showBackground = true)
@Composable
fun paymentNotConfirmedScreenshot() {
    PreviewFrame(contentPadding = 0.dp) {
        PaymentStatusScreen(
            phase = PaymentStatusPhase.Failure,
            title = "Payment not confirmed",
            detail = "Couldn't confirm that this payment was sent. Look for it in History before sending again.",
            awaitingConfirmation = true,
            doneLabel = "View in History",
            onDone = {},
        )
    }
}

@PreviewTest
@Preview(name = "settings-controls", widthDp = 390, heightDp = 260, showBackground = true)
@Composable
fun settingsControlsScreenshot() {
    PreviewFrame(contentPadding = 0.dp) {
        Column {
            ToggleRow(
                title = "Use ₿ symbol",
                subtitle = "Use ₿ symbol instead of sats.",
                leadingIcon = Icons.Outlined.CurrencyBitcoin,
                checked = true,
                onCheckedChange = {},
            )
            NavRow(
                title = "App Lock",
                leadingIcon = Icons.Outlined.Lock,
                onClick = {},
            )
        }
    }
}

@PreviewTest
@Preview(name = "compact-method-sheet", widthDp = 390, heightDp = 300, showBackground = true)
@Composable
fun compactMethodSheetLightScreenshot() {
    PreviewFrame {
        CompactMethodSheetPreview()
    }
}

@PreviewTest
@Preview(
    name = "compact-method-sheet-dark",
    widthDp = 390,
    heightDp = 300,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
fun compactMethodSheetDarkScreenshot() {
    PreviewFrame(darkTheme = true) {
        CompactMethodSheetPreview()
    }
}

@Composable
private fun CompactMethodSheetPreview() {
    CompactSheetContent {
        Surface(
            color = CashuTheme.colors.compactSheetContainer,
            shape = MaterialTheme.shapes.extraLarge,
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CashuTextField(
                    value = "",
                    onValueChange = {},
                    placeholder = "Bitcoin address",
                    modifier = Modifier.fillMaxWidth(),
                )
                MethodActionRow(
                    icon = Icons.Outlined.QrCodeScanner,
                    title = "Scan QR code",
                    subtitle = "Scan a Bitcoin address",
                    accessibilityLabel = "Scan QR code",
                    onClick = {},
                )
            }
        }
    }
}

@Composable
private fun PreviewFrame(
    darkTheme: Boolean = false,
    contentPadding: androidx.compose.ui.unit.Dp = 24.dp,
    content: @Composable () -> Unit,
) {
    CashuTheme(darkTheme = darkTheme) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(contentPadding),
                verticalArrangement = Arrangement.Center,
            ) {
                content()
            }
        }
    }
}

private fun transactionModel(
    id: String,
    title: String,
    amount: Long,
    type: TransactionType,
    status: TransactionStatus,
    amountLabel: String,
    timestamp: String,
): TransactionRowModel = TransactionRowModel(
    transaction = WalletTransaction(
        id = id,
        amount = amount,
        type = type,
        dateEpochMillis = 1_750_000_000_000,
        status = status,
    ),
    title = title,
    timestamp = timestamp,
    primaryAmount = amountLabel,
    secondaryAmount = null,
)
