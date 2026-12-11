package com.swedishfrenchpress.felt.ui.history

import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.swedishfrenchpress.felt.Core.AmountDisplayText
import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.DateDisplay
import com.swedishfrenchpress.felt.Core.Shrincs.LiquidNetwork
import com.swedishfrenchpress.felt.Core.Shrincs.BlockstreamEsploraCheck
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsMoveTimeline
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultState
import com.swedishfrenchpress.felt.Core.TransactionDisplay
import com.swedishfrenchpress.felt.Core.Vault.VaultMove
import com.swedishfrenchpress.felt.Core.Vault.VaultTrip
import com.swedishfrenchpress.felt.Models.Chain.ChainBlock
import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction
import com.swedishfrenchpress.felt.ui.blocks.BLOCKS_NOW
import com.swedishfrenchpress.felt.ui.components.TransactionRow
import com.swedishfrenchpress.felt.ui.components.TransactionRowModel
import com.swedishfrenchpress.felt.ui.components.formatRelativeTimestamp
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.vault.ShrincsMoveTimelineCard
import java.time.ZoneOffset
import java.util.Locale

// Moves into and out of the vaults as Home, History and the receipts show
// them (iOS catalogue pages `vault-move-rows`, `vault-move-in`,
// `vault-move-out`, and the Liquid vault's receipt). Fixture data on a fixed
// clock. Distinct viewport sizes keep Layoutlib from reusing a cached layer.

private const val NOW = BLOCKS_NOW
private const val MINUTE = 60_000L
private const val FUNDING = "8f1c2a7d3b9e4f60a1d5c8e2b7f40c9136a2d8e5f1b3c7a9d0e6f4b2c8a1d3e5"
private const val SPEND = "2b7f40c9136a2d8e5f1b3c7a9d0e6f4b2c8a1d3e58f1c2a7d3b9e4f60a1d5c8e"
private const val VAULT = "bc1q7cyrfmck2ffu2ud3rn5l5a8yv6f0chkp0zpemf8m6x4hn6z4g3qsys0rqj"
private const val MINE = "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"
private val dates = DateDisplay(locale = Locale.US, uses24HourClock = false, zone = ZoneOffset.UTC)

private val trip = VaultTrip(fundingId = FUNDING, spendId = SPEND, held = 50_000L, levelBits = 72)

private fun moveIn(status: TransactionStatus = TransactionStatus.Completed) = WalletTransaction(
    id = FUNDING, amount = 50_000L, type = TransactionType.Outgoing, dateEpochMillis = NOW - 3 * 60 * MINUTE,
    status = status, fee = 705L, address = VAULT,
    confirmedHeight = if (status == TransactionStatus.Completed) 978_912L else null,
    confirmedAtMillis = if (status == TransactionStatus.Completed) NOW - 170 * MINUTE else null,
)

private fun moveOut(status: TransactionStatus = TransactionStatus.Completed) = WalletTransaction(
    id = SPEND, amount = 46_180L, type = TransactionType.Incoming, dateEpochMillis = NOW - 20 * MINUTE,
    status = status, address = MINE,
    confirmedHeight = if (status == TransactionStatus.Completed) 978_927L else null,
    confirmedAtMillis = if (status == TransactionStatus.Completed) NOW - 12 * MINUTE else null,
)

private val liquidSpend = WalletTransaction(
    id = ShrincsMoveTimeline.SAMPLE_TXID, amount = 95_000L, type = TransactionType.Outgoing,
    dateEpochMillis = NOW - 6 * MINUTE, status = TransactionStatus.Completed, fee = 5_000L,
    address = ShrincsVaultState.FAUCET_RETURN_ADDRESS, isSelfTransfer = true,
    confirmedHeight = 2_738_389L, confirmedAtMillis = NOW - 5 * MINUTE,
)

private val liquidDeposit = WalletTransaction(
    id = "d4e5f6a7b8c9d0e1f2a3b4c5d6e7f8a9b0c1d2e3f4a5b6c7d8e9f0a1b2c3d4e5", amount = 100_000L,
    type = TransactionType.Incoming, dateEpochMillis = NOW - 40 * MINUTE, status = TransactionStatus.Completed,
    address = "tex1pyphlnkuzm23uf6aam2fl3qu0hwqf4a7nrnpd9ma78qp8ntc2rzxsy5s0a3",
    confirmedHeight = 2_738_352L, confirmedAtMillis = NOW - 39 * MINUTE,
)

/** A mainnet move out of the Liquid vault, paid out by SideSwap. */
private val liquidMoveOut = WalletTransaction(
    id = ShrincsMoveTimeline.SAMPLE_TXID, amount = 47_000L, type = TransactionType.Outgoing,
    dateEpochMillis = NOW - 3 * MINUTE, status = TransactionStatus.Completed, fee = ShrincsVaultState.MAINNET_FEE_SATS,
    address = "lq1qqsideswappegout2k4m6p8r0t2v4x6z8b1d3f5h7j9l1n3q5s7u9w", isSelfTransfer = true,
    confirmedHeight = 3_412_880L, confirmedAtMillis = NOW - 2 * MINUTE,
)

/** Liquid's newest blocks, a minute apart. */
private val liquidBlocks = (0 until 6).map { ChainBlock(2_738_394L - it, NOW - (it + 1) * MINUTE) }

private val formatter = AmountFormatter()

private fun amount(transaction: WalletTransaction, showFiat: Boolean = false): AmountDisplayText =
    transactionReceiptAmountDisplay(transaction, formatter, "sats", showFiat, null, "USD", false)

// region Rows

@PreviewTest
@Preview(name = "vault-move-rows", widthDp = 390, heightDp = 470, showBackground = true)
@Preview(name = "vault-move-rows-dark", widthDp = 390, heightDp = 471, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "vault-move-rows-large-text", widthDp = 390, heightDp = 900, fontScale = 2f, showBackground = true)
@Composable
fun vaultMoveRowsScreenshot() {
    val rows = listOf(
        moveOut(TransactionStatus.Pending) to VaultMove.OutOf(trip),
        moveIn(TransactionStatus.Pending) to VaultMove.Into(trip),
        moveOut() to VaultMove.OutOf(trip),
        moveIn() to VaultMove.Into(trip),
        // The Liquid vault's payments, merged in as on the iPhone.
        liquidSpend to null,
        liquidDeposit to null,
    )
    Frame(padded = false) {
        Column {
            rows.forEach { (tx, move) ->
                val shown = formatter.formatWalletSats(tx.amount, false)
                TransactionRow(
                    model = TransactionRowModel(
                        transaction = tx,
                        title = TransactionDisplay.title(tx, move),
                        timestamp = formatRelativeTimestamp(tx.dateEpochMillis, NOW, dates),
                        primaryAmount = shown,
                        secondaryAmount = null,
                        vaultMove = move,
                    ),
                    onClick = {},
                )
            }
        }
    }
}

// endregion

// region Receipts

@Composable
private fun MoveReceipt(transaction: WalletTransaction, move: VaultMove, other: WalletTransaction?) {
    VaultMoveReceiptContent(
        transaction = transaction,
        move = move,
        other = other,
        amount = amount(transaction),
        formatSats = { formatter.formatWalletSats(it, false) },
        onCopy = { _, _ -> },
        onOpenOther = {},
        onOpenExplorer = {},
        nowMillis = NOW,
        dates = dates,
    )
}

@PreviewTest
@Preview(name = "receipt-vault-move-in", widthDp = 390, heightDp = 900, showBackground = true)
@Preview(name = "receipt-vault-move-in-dark", widthDp = 390, heightDp = 901, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun receiptVaultMoveInScreenshot() {
    Frame { MoveReceipt(moveIn(), VaultMove.Into(trip), other = moveOut()) }
}

@PreviewTest
@Preview(name = "receipt-vault-moving-in", widthDp = 390, heightDp = 902, showBackground = true)
@Composable
fun receiptVaultMovingInScreenshot() {
    Frame { MoveReceipt(moveIn(TransactionStatus.Pending), VaultMove.Into(trip.copy(spendId = null)), other = null) }
}

@PreviewTest
@Preview(name = "receipt-vault-move-out", widthDp = 390, heightDp = 1000, showBackground = true)
@Preview(name = "receipt-vault-move-out-dark", widthDp = 390, heightDp = 1001, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun receiptVaultMoveOutScreenshot() {
    Frame { MoveReceipt(moveOut(), VaultMove.OutOf(trip), other = moveIn()) }
}

@PreviewTest
@Preview(name = "receipt-liquid-vault-spend", widthDp = 390, heightDp = 820, showBackground = true)
@Preview(name = "receipt-liquid-vault-spend-dark", widthDp = 390, heightDp = 821, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun receiptLiquidVaultSpendScreenshot() {
    val check = BlockstreamEsploraCheck.liveTestnetSample
    Frame {
        TransactionReceiptContent(
            transaction = liquidSpend,
            blocks = liquidBlocks,
            expectedWaitMillis = null,
            amount = amount(liquidSpend),
            fields = TransactionDisplay.detailFields(liquidSpend) { formatter.formatWalletSats(it, false) },
            onCopy = { _, _ -> },
            onOpenExplorer = {},
            // A move felt did not watch: the rail from Blockstream's record, folded.
            espressoCheck = {
                ShrincsMoveTimelineCard(
                    timeline = ShrincsMoveTimeline.record(check.txid, check),
                    check = check,
                    isLive = false,
                )
            },
            nowMillis = NOW,
        )
    }
}

@PreviewTest
@Preview(name = "receipt-liquid-vault-move-out", widthDp = 390, heightDp = 880, showBackground = true)
@Preview(name = "receipt-liquid-vault-move-out-dark", widthDp = 390, heightDp = 881, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun receiptLiquidVaultMoveOutScreenshot() {
    // A move out through SideSwap keeps its order on the receipt, last of
    // the rows, as on the iPhone; the move felt watched, folded, under them.
    val timeline = ShrincsMoveTimeline.sample(finished = true, swap = true, now = NOW)
    Frame {
        TransactionReceiptContent(
            transaction = liquidMoveOut,
            blocks = (0 until 6).map { ChainBlock(3_412_884L - it, NOW - it * MINUTE) },
            expectedWaitMillis = null,
            amount = amount(liquidMoveOut),
            fields = TransactionDisplay.detailFields(liquidMoveOut, timeline.sideSwapOrderId) { formatter.formatWalletSats(it, false) },
            onCopy = { _, _ -> },
            onOpenExplorer = {},
            espressoCheck = {
                ShrincsMoveTimelineCard(timeline = timeline, isLive = false, network = LiquidNetwork.Mainnet)
            },
            nowMillis = NOW,
        )
    }
}

@PreviewTest
@Preview(name = "receipt-fiat-line-held", widthDp = 390, heightDp = 722, showBackground = true)
@Composable
fun receiptFiatLineHeldScreenshot() {
    // Fiat is on and the price has not come: its line is held, so nothing
    // under it moves when it lands.
    Frame {
        TransactionReceiptContent(
            transaction = moveOut(),
            blocks = emptyList(),
            expectedWaitMillis = null,
            amount = amount(moveOut(), showFiat = true),
            fields = TransactionDisplay.detailFields(moveOut()) { formatter.formatWalletSats(it, false) },
            onCopy = { _, _ -> },
            onOpenExplorer = {},
            nowMillis = NOW,
            holdsSecondaryLine = true,
        )
    }
}

// endregion

@Composable
private fun Frame(padded: Boolean = true, content: @Composable () -> Unit) {
    CashuTheme(darkTheme = isSystemInDarkTheme()) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(
                modifier = Modifier.fillMaxSize().padding(if (padded) 16.dp else 0.dp),
                contentAlignment = Alignment.TopCenter,
            ) { content() }
        }
    }
}
