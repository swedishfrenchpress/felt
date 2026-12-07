package com.swedishfrenchpress.felt.ui.send

import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.swedishfrenchpress.felt.Core.AmountDisplayPrimary
import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinRequestCopy
import com.swedishfrenchpress.felt.Core.Bitcoin.FeeSpeed
import com.swedishfrenchpress.felt.Core.Bitcoin.PreparedSend
import com.swedishfrenchpress.felt.Core.Bitcoin.SendPreparation
import com.swedishfrenchpress.felt.ui.theme.CashuTheme

// The Send tab and its sheet as iOS's catalog pages show them (send-to,
// send-review, the empty Send tab), with fixture data. Distinct viewport
// sizes keep Layoutlib from reusing a cached layer.

private const val Address = "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"

/** Nothing to spend: the empty block, its words and "Enter an amount" under the zero. */
@PreviewTest
@Preview(name = "send-empty", widthDp = 402, heightDp = 874, showBackground = true)
@Preview(name = "send-empty-dark", widthDp = 402, heightDp = 875, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "send-empty-large-text", widthDp = 402, heightDp = 876, fontScale = 2f)
@Composable
fun sendEmptyScreenshot() {
    SendFrame { SendTab(amount = "", balance = 0L, empty = true) }
}

/** An amount typed on the keypad, with the available line and Max. */
@PreviewTest
@Preview(name = "send-amount", widthDp = 402, heightDp = 877, showBackground = true)
@Preview(name = "send-amount-dark", widthDp = 402, heightDp = 878, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun sendAmountScreenshot() {
    SendFrame { SendTab(amount = "25000", balance = 182_340L, empty = false) }
}

/** Send to: the field with the Scan block beside it, empty, typed and refused. */
@PreviewTest
@Preview(name = "send-to", widthDp = 402, heightDp = 520, showBackground = true)
@Preview(name = "send-to-dark", widthDp = 402, heightDp = 521, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "send-to-large-text", widthDp = 402, heightDp = 900, fontScale = 2f)
@Composable
fun sendToScreenshot() {
    SendFrame {
        Box(Modifier.weight(1f)) { SendTo(destination = "", hint = null) }
        Box(Modifier.weight(1f)) { SendTo(destination = Address, hint = null) }
        Box(Modifier.weight(1f)) { SendTo(destination = "bc1qcr8te4kr609", hint = BitcoinRequestCopy.NotBitcoin) }
    }
}

/** The Scan block's mark: settling in, at rest, and mid-rise with its lit line. */
@PreviewTest
@Preview(name = "scan-block-frames", widthDp = 300, heightDp = 120, showBackground = true)
@Preview(name = "scan-block-frames-dark", widthDp = 300, heightDp = 121, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun scanBlockFramesScreenshot() {
    SendFrame {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            ScanBlockButton(onClick = {}, frozenAt = 0.2)
            ScanBlockButton(onClick = {}, frozenAt = 3.0)
            ScanBlockButton(onClick = {}, frozenAt = 1.35)
            ScanBlockButton(onClick = {}, frozenAt = 1.6)
        }
    }
}

/** The review, as iOS's send-review page. */
@PreviewTest
@Preview(name = "send-review", widthDp = 402, heightDp = 800, showBackground = true)
@Preview(name = "send-review-dark", widthDp = 402, heightDp = 801, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun sendReviewScreenshot() {
    SendFrame { Review(amount = 25_000L, fee = 705L) }
}

/**
 * The worst case: the largest amount there can be, at the largest text size.
 * The amount shrinks to fit inside the sheet's edges and the commit takes two
 * lines, the amount whole on the second.
 */
@PreviewTest
@Preview(name = "send-review-worst-case", widthDp = 402, heightDp = 802, fontScale = 2f, showBackground = true)
@Preview(name = "send-review-worst-case-narrow", widthDp = 320, heightDp = 803, fontScale = 2f, showBackground = true)
@Composable
fun sendReviewWorstCaseScreenshot() {
    SendFrame { Review(amount = 2_099_999_997_690_000L, fee = 1_234_567L) }
}

/** The three speeds: fees beside the words, and under them when they cannot fit whole. */
@PreviewTest
@Preview(name = "fee-speeds", widthDp = 402, heightDp = 300, showBackground = true)
@Preview(name = "fee-speeds-large-text", widthDp = 402, heightDp = 700, fontScale = 2f, showBackground = true)
@Composable
fun feeSpeedsScreenshot() {
    val formatter = AmountFormatter()
    SendFrame {
        FeeSpeedRows(
            fees = mapOf(FeeSpeed.Fast to 1_234_567L, FeeSpeed.Normal to 705L, FeeSpeed.Slow to null),
            selected = FeeSpeed.Normal,
            formatFee = { formatter.formatWalletSats(it, useBitcoinSymbol = true) },
            onSelect = {},
        )
    }
}

@Composable
private fun SendTab(amount: String, balance: Long, empty: Boolean) {
    val formatter = AmountFormatter()
    SendScreenContent(
        amountRaw = amount,
        enteredSats = amount.toLongOrNull() ?: 0L,
        primary = AmountDisplayPrimary.Sats,
        onFlip = {},
        btcPrice = 64_000.0,
        currencyCode = "USD",
        useBitcoinSymbol = false,
        note = null,
        recipient = null,
        isVaultRecipient = { false },
        onCopyRecipient = {},
        onClearRecipient = {},
        balanceText = formatter.formatWalletSats(balance, useBitcoinSymbol = false),
        usesMax = false,
        onUseMax = {}.takeIf { balance > 0L },
        isFindingMax = false,
        onAmountChange = {},
        onContinue = {},
        continueEnabled = amount.isNotEmpty(),
        showsEmptyState = empty,
        onEnterAmount = {},
        onScan = {},
        contentPadding = PaddingValues(0.dp),
    )
}

@Composable
private fun SendTo(destination: String, hint: String?) {
    SendToFace(
        destination = destination,
        onDestinationChange = {},
        onSubmit = {},
        onPaste = {},
        onClear = {},
        clipboardHasText = true,
        inputHint = hint,
        onScan = {},
        scanFrozenAt = 3.0,
    )
}

@Composable
private fun Review(amount: Long, fee: Long) {
    val formatter = AmountFormatter()
    ReviewFace(
        recipient = Address,
        toVault = false,
        vaultProblem = { null },
        state = ReviewState.Ready(
            mapOf(FeeSpeed.Normal to SendPreparation.Ready(PreparedSend(1L, Address, amount, fee))),
        ),
        speed = FeeSpeed.Normal,
        onPickSpeed = {},
        onRetryFees = {},
        onChangeAmount = {},
        formatter = formatter,
        useBitcoinSymbol = false,
        preferredPrimary = AmountDisplayPrimary.Sats.rawValue,
        showFiat = true,
        btcPrice = 64_000.0,
        currencyCode = "USD",
        onSend = {},
    )
}

@Composable
private fun SendFrame(content: @Composable ColumnScope.() -> Unit) {
    CashuTheme(darkTheme = isSystemInDarkTheme()) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize()) { content() }
        }
    }
}
