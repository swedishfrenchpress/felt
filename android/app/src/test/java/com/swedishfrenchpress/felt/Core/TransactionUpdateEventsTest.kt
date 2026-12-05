package com.swedishfrenchpress.felt.Core

import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

class TransactionUpdateEventsTest {
    @Test
    fun incrementsTransactionUpdateVersion() {
        assertEquals(1, nextTransactionUpdateVersion(0))
        assertEquals(42, nextTransactionUpdateVersion(41))
    }

    @Test
    fun wrapsMaxValueToNonZeroVersion() {
        assertEquals(1, nextTransactionUpdateVersion(Long.MAX_VALUE))
    }

    @Test
    fun initialEmptyLoadIncrementsVersionToMarkHistoryReady() {
        val initial = WalletState(isRuntimeReady = true, transactionUpdateVersion = 0)

        val afterFirstLoad = initial.withLoadedTransactions(emptyList())

        assertEquals(1L, afterFirstLoad.transactionUpdateVersion)
    }

    @Test
    fun identicalReloadLeavesVersionAndStateReferenceUnchanged() {
        val tx = sampleTransaction(id = "tx-1", status = TransactionStatus.Completed)
        val afterFirstLoad = WalletState(isRuntimeReady = true).withLoadedTransactions(listOf(tx))
        assertEquals(1L, afterFirstLoad.transactionUpdateVersion)

        val afterIdenticalReload = afterFirstLoad.withLoadedTransactions(listOf(tx.copy()))

        assertEquals(1L, afterIdenticalReload.transactionUpdateVersion)
        assertSame(afterFirstLoad, afterIdenticalReload)
    }

    @Test
    fun aTransactionChangeIncrementsVersion() {
        val pendingTx = sampleTransaction(id = "tx-1", status = TransactionStatus.Pending)
        val completedTx = pendingTx.copy(status = TransactionStatus.Completed)
        val loaded = WalletState(isRuntimeReady = true).withLoadedTransactions(listOf(pendingTx))
        assertEquals(1L, loaded.transactionUpdateVersion)

        val afterTxChange = loaded.withLoadedTransactions(listOf(completedTx))

        assertEquals(2L, afterTxChange.transactionUpdateVersion)
        assertNotSame(loaded, afterTxChange)
        assertEquals(listOf(completedTx), afterTxChange.transactions)
    }

    @Test
    fun maxVersionStaysUnchangedOnIdenticalReloadAndWrapsOnChange() {
        val tx = sampleTransaction(id = "tx-1", status = TransactionStatus.Completed)
        val atMax = WalletState(
            isRuntimeReady = true,
            transactions = listOf(tx),
            transactionUpdateVersion = Long.MAX_VALUE,
        )

        val unchanged = atMax.withLoadedTransactions(listOf(tx))
        assertEquals(Long.MAX_VALUE, unchanged.transactionUpdateVersion)
        assertSame(atMax, unchanged)

        val changed = atMax.withLoadedTransactions(emptyList())
        assertEquals(1L, changed.transactionUpdateVersion)
    }

    private fun sampleTransaction(id: String, status: TransactionStatus) = WalletTransaction(
        id = id,
        amount = 21,
        type = TransactionType.Incoming,
        dateEpochMillis = 1_000,
        status = status,
    )
}
