package com.swedishfrenchpress.felt.Core

import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeActivityTest {
    @Test
    fun showsTheLatestTransactionsPendingOnesIncluded() {
        val transactions = listOf(
            transaction("received", TransactionStatus.Completed, 20, TransactionType.Incoming),
            transaction("receiving", TransactionStatus.Pending, 70, TransactionType.Incoming),
            transaction("sent", TransactionStatus.Completed, 30),
            transaction("sending", TransactionStatus.Pending, 60),
        )

        assertEquals(
            listOf("receiving", "sending", "sent", "received"),
            recentPaymentTransactions(transactions, limit = 5).map { it.id },
        )
    }

    @Test
    fun appliesTheRecentLimitAfterSorting() {
        val transactions = listOf(
            transaction("old", TransactionStatus.Completed, 10),
            transaction("new", TransactionStatus.Completed, 30),
            transaction("middle", TransactionStatus.Completed, 20),
        )

        assertEquals(
            listOf("new", "middle"),
            recentPaymentTransactions(transactions, limit = 2).map { it.id },
        )
        assertEquals(emptyList<WalletTransaction>(), recentPaymentTransactions(transactions, limit = 0))
    }

    @Test
    fun dropsRepeatedTransactionIdsSoRecentKeysStayUnique() {
        val sent = transaction("sent", TransactionStatus.Completed, 30)

        assertEquals(
            listOf("sent", "other"),
            recentPaymentTransactions(
                listOf(sent, transaction("other", TransactionStatus.Completed, 20), sent),
                limit = 5,
            ).map { it.id },
        )
    }

    @Test
    fun pendingSpendSortsAboveConfirmedDepositWithFutureBlockTimestamp() {
        val deposit = transaction(
            id = "deposit",
            status = TransactionStatus.Completed,
            dateEpochMillis = 1_700_000_060_000L,
            type = TransactionType.Incoming,
            confirmedHeight = 978_930L,
        )
        val vaultMove = transaction(
            id = "vault-move",
            status = TransactionStatus.Pending,
            dateEpochMillis = 1_700_000_000_000L,
        )

        assertEquals(
            listOf("vault-move", "deposit"),
            recentPaymentTransactions(listOf(deposit, vaultMove), limit = 5).map { it.id },
        )
    }

    @Test
    fun laterBlockSortsAboveEarlierBlockEvenWithEarlierDate() {
        val deposit = transaction(
            id = "deposit",
            status = TransactionStatus.Completed,
            dateEpochMillis = 1_700_000_060_000L,
            type = TransactionType.Incoming,
            confirmedHeight = 978_930L,
        )
        val vaultMove = transaction(
            id = "vault-move",
            status = TransactionStatus.Completed,
            dateEpochMillis = 1_700_000_000_000L,
            confirmedHeight = 978_931L,
        )

        assertEquals(
            listOf("vault-move", "deposit"),
            recentPaymentTransactions(listOf(deposit, vaultMove), limit = 5).map { it.id },
        )
    }

    @Test
    fun sameBlockOrdersByDateDescending() {
        val earlier = transaction(
            id = "deposit",
            status = TransactionStatus.Completed,
            dateEpochMillis = 1_700_000_000_000L,
            type = TransactionType.Incoming,
            confirmedHeight = 978_930L,
        )
        val later = transaction(
            id = "spend",
            status = TransactionStatus.Completed,
            dateEpochMillis = 1_700_000_030_000L,
            confirmedHeight = 978_930L,
        )

        assertEquals(
            listOf("spend", "deposit"),
            recentPaymentTransactions(listOf(earlier, later), limit = 5).map { it.id },
        )
    }

    private fun transaction(
        id: String,
        status: TransactionStatus,
        dateEpochMillis: Long,
        type: TransactionType = TransactionType.Outgoing,
        confirmedHeight: Long? = null,
    ) = WalletTransaction(
        id = id,
        amount = 1,
        type = type,
        dateEpochMillis = dateEpochMillis,
        status = status,
        confirmedHeight = confirmedHeight,
    )
}
