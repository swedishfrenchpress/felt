package com.swedishfrenchpress.felt.ui.history

import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Models.CashuRequest
import com.swedishfrenchpress.felt.Models.CashuRequestPayment
import com.swedishfrenchpress.felt.Models.TransactionKind
import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction
import com.swedishfrenchpress.felt.ui.components.requestRowAmount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NfcRequestHistoryTest {
    @Test
    fun `nfc settlement appears once and request row shows net received`() {
        val transaction = WalletTransaction(
            id = "cdk-transaction",
            amount = 96,
            type = TransactionType.Incoming,
            kind = TransactionKind.Lightning,
            dateEpochMillis = 2,
            status = TransactionStatus.Completed,
            mintUrl = "https://active.example",
        )
        val request = CashuRequest(
            id = "request",
            encoded = "creqA",
            amount = 100,
            receivedPayments = listOf(
                CashuRequestPayment("cdk-transaction", amount = 96, receivedAtEpochMillis = 2),
            ),
        )

        val items = unifiedFiltered(
            transactions = listOf(transaction),
            requests = listOf(request),
            filter = com.swedishfrenchpress.felt.Core.HistoryFilter.All,
            query = "",
        )

        assertEquals(1, items.size)
        assertTrue(items.single() is HistoryItem.Req)
        assertEquals("96 sat", requestRowAmount(request, AmountFormatter(), useBitcoinSymbol = false))
    }
}
