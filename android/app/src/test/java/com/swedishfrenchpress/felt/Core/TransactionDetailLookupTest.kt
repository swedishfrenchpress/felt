package com.swedishfrenchpress.felt.Core

import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction
import com.swedishfrenchpress.felt.Models.liveDetail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TransactionDetailLookupTest {
    private fun tx(id: String, status: TransactionStatus) = WalletTransaction(
        id = id,
        amount = 21,
        type = TransactionType.Incoming,
        dateEpochMillis = 1_000,
        status = status,
    )

    @Test
    fun anOpenReceiptFollowsItsRowFromPendingToConfirmed() {
        val confirmed = tx("payment", TransactionStatus.Completed)
        val rows = listOf(tx("other", TransactionStatus.Completed), confirmed)
        assertEquals(confirmed, rows.liveDetail("payment"))
    }

    @Test
    fun aRowTheWalletNoLongerListsIsNotFound() {
        assertNull(listOf(tx("other", TransactionStatus.Completed)).liveDetail("payment"))
        assertNull(emptyList<WalletTransaction>().liveDetail("payment"))
    }
}
