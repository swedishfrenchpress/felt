package com.swedishfrenchpress.felt.ui.history

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction
import com.swedishfrenchpress.felt.ui.components.TransactionRow
import com.swedishfrenchpress.felt.ui.components.TransactionRowModel
import com.swedishfrenchpress.felt.ui.theme.CashuTheme

// History rows with demo data beside the worst realistic case, on a phone, on a
// 320 dp screen and at the largest font. The worst case: a nine-digit amount
// with its fiat line, a time on a 12-hour clock after "Yesterday", a payment
// still waiting for its first block, a payment to yourself and a one-sat
// payment. Neither the amount nor the date is ever cut short; the title yields
// first. Distinct viewport sizes keep Layoutlib from reusing a cached layer
// across previews.

private data class RowFixture(
    val title: String,
    val amount: Long,
    val type: TransactionType,
    val primary: String,
    val secondary: String?,
    val timestamp: String,
    val status: TransactionStatus = TransactionStatus.Completed,
    val selfTransfer: Boolean = false,
)

private val DEMO = listOf(
    RowFixture("Bitcoin received", 2_500, TransactionType.Incoming, "₿2,500", "$1.72", "2:09 PM"),
    RowFixture("Bitcoin sent", 800, TransactionType.Outgoing, "₿800", "$0.55", "Yesterday 10:15 PM"),
    RowFixture("Bitcoin sent", 21_000, TransactionType.Outgoing, "₿21,000", "$14.46", "Oct 21"),
)

private val WORST = listOf(
    RowFixture(
        "Sent to yourself", 123_456_789, TransactionType.Outgoing, "₿123,456,789", "$85,011.39",
        "Yesterday 10:15 PM", selfTransfer = true,
    ),
    RowFixture(
        "Bitcoin received", 123_456_789, TransactionType.Incoming,
        "₿123,456,789", "$85,011.39", "Dec 30, 2025",
    ),
    RowFixture(
        "Receiving Bitcoin", 2_317, TransactionType.Incoming,
        "₿2,317", "$1.60", "Now", status = TransactionStatus.Pending,
    ),
    RowFixture("Bitcoin sent", 1, TransactionType.Outgoing, "₿1", "<$0.01", "1 min ago"),
)

@PreviewTest
@Preview(name = "history-rows-demo", widthDp = 390, heightDp = 300)
@Composable
fun historyRowsDemoScreenshot() {
    Rows(DEMO)
}

@PreviewTest
@Preview(name = "history-rows-worst", widthDp = 390, heightDp = 420)
@Preview(name = "history-rows-worst-compact", widthDp = 320, heightDp = 460)
@Preview(name = "history-rows-worst-large-text", widthDp = 390, heightDp = 900, fontScale = 2f)
@Preview(name = "history-rows-worst-compact-large-text", widthDp = 320, heightDp = 1000, fontScale = 2f)
@Composable
fun historyRowsWorstScreenshot() {
    Rows(WORST)
}

@Composable
private fun Rows(rows: List<RowFixture>) {
    CashuTheme {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column {
                rows.forEachIndexed { index, row ->
                    TransactionRow(
                        model = TransactionRowModel(
                            transaction = WalletTransaction(
                                id = "row-$index",
                                amount = row.amount,
                                type = row.type,
                                dateEpochMillis = 0L,
                                status = row.status,
                                isSelfTransfer = row.selfTransfer,
                            ),
                            title = row.title,
                            timestamp = row.timestamp,
                            primaryAmount = row.primary,
                            secondaryAmount = row.secondary,
                        ),
                        onClick = {},
                    )
                }
            }
        }
    }
}
