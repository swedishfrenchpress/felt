package com.swedishfrenchpress.felt.ui.history

import com.swedishfrenchpress.felt.Core.AmountDisplayPrimary
import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction
import org.junit.Assert.assertEquals
import org.junit.Test

class TransactionReceiptAmountTest {
    @Test
    fun receiptUsesHomeFiatPreference() {
        val transaction = WalletTransaction(
            id = "receive",
            amount = 1,
            type = TransactionType.Incoming,
            dateEpochMillis = 0,
            status = TransactionStatus.Completed,
        )

        val display = transactionReceiptAmountDisplay(
            transaction = transaction,
            formatter = AmountFormatter(),
            preferredPrimary = "fiat",
            showFiat = true,
            btcPrice = 20_000.0,
            currencyCode = "USD",
            useBitcoinSymbol = false,
        )

        assertEquals("<$0.01", display.primary)
        assertEquals("1 sat", display.secondary)
        assertEquals(AmountDisplayPrimary.Fiat, display.effectivePrimary)
    }
}
