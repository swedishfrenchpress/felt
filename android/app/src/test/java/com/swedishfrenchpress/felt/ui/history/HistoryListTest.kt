package com.swedishfrenchpress.felt.ui.history

import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale
import com.swedishfrenchpress.felt.Core.HistoryFilter
import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryListTest {
    private val received = transaction(
        id = "a1b2".repeat(16),
        status = TransactionStatus.Completed,
        type = TransactionType.Incoming,
        amount = 50_000,
        date = 3_000,
        address = "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu",
    )
    private val receiving = transaction(
        id = "c3d4".repeat(16),
        status = TransactionStatus.Pending,
        type = TransactionType.Incoming,
        amount = 1_234,
        date = 4_000,
    )
    private val sent = transaction(
        id = "e5f6".repeat(16),
        status = TransactionStatus.Completed,
        type = TransactionType.Outgoing,
        amount = 700,
        date = 2_000,
        address = "bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4",
    )
    private val all = listOf(sent, received, receiving)

    @Test
    fun listsEveryTransactionNewestFirst() {
        assertEquals(listOf(receiving, received, sent), filteredHistory(all, HistoryFilter.All, query = ""))
    }

    @Test
    fun filtersPendingAndCompleted() {
        assertEquals(listOf(receiving), filteredHistory(all, HistoryFilter.Pending, query = ""))
        assertEquals(listOf(received, sent), filteredHistory(all, HistoryFilter.Completed, query = ""))
    }

    @Test
    fun searchMatchesTheTitleTheAmountTheAddressAndTheTransactionId() {
        assertEquals(listOf(received), filteredHistory(all, HistoryFilter.All, query = "bitcoin received"))
        assertEquals(listOf(receiving), filteredHistory(all, HistoryFilter.All, query = " receiving "))
        assertEquals(listOf(receiving), filteredHistory(all, HistoryFilter.All, query = "1234"))
        assertEquals(listOf(sent), filteredHistory(all, HistoryFilter.All, query = "BC1QW508"))
        assertEquals(listOf(sent), filteredHistory(all, HistoryFilter.All, query = "e5f6e5f6"))
        assertTrue(filteredHistory(all, HistoryFilter.All, query = "lightning").isEmpty())
    }

    @Test
    fun aRepeatedIdIsListedOnceSoRowKeysStayUnique() {
        assertEquals(listOf(received), filteredHistory(listOf(received, received), HistoryFilter.All, query = ""))
    }

    @Test
    fun groupsTransactionsIntoDateBuckets() {
        val zone = ZoneId.systemDefault()
        fun at(month: Int, day: Int) =
            LocalDateTime.of(2026, month, day, 9, 0).atZone(zone).toInstant().toEpochMilli()
        // Thursday 21 May 2026.
        val now = LocalDateTime.of(2026, 5, 21, 12, 0).atZone(zone).toInstant().toEpochMilli()
        val transactions = listOf(
            received.copy(id = "today", dateEpochMillis = at(5, 21)),
            received.copy(id = "yesterday", dateEpochMillis = at(5, 20)),
            received.copy(id = "week", dateEpochMillis = at(5, 18)),
            received.copy(id = "month", dateEpochMillis = at(5, 2)),
            received.copy(id = "earlier", dateEpochMillis = at(4, 30)),
        )

        val groups = groupHistoryItems(transactions, nowEpochMillis = now)

        assertEquals(listOf("Today", "Yesterday", "This Week", "This Month", "Earlier"), groups.map { it.title })
        assertEquals(
            listOf("today", "yesterday", "week", "month", "earlier"),
            groups.map { it.transactions.single().id },
        )
        assertTrue(groupHistoryItems(emptyList(), now).isEmpty())
    }

    /** "This Week" starts on the locale's own first day, as on the iPhone. */
    @Test
    fun theWeekStartsOnTheLocalesFirstDay() {
        val zone = ZoneId.systemDefault()
        // Tuesday 26 May 2026; the payment was on Sunday the 24th.
        val now = LocalDateTime.of(2026, 5, 26, 12, 0).atZone(zone).toInstant().toEpochMilli()
        val sunday = received.copy(
            id = "sunday",
            dateEpochMillis = LocalDateTime.of(2026, 5, 24, 9, 0).atZone(zone).toInstant().toEpochMilli(),
        )

        assertEquals("This Week", groupHistoryItems(listOf(sunday), now, Locale.US).single().title)
        assertEquals("This Month", groupHistoryItems(listOf(sunday), now, Locale.forLanguageTag("sv-SE")).single().title)
    }

    /** A pasted address is repeated cut in the middle, never wrapped anywhere. */
    @Test
    fun theEmptyStateRepeatsAPastedAddressCutInTheMiddle() {
        assertEquals(
            "bc1p5cyx…kedrcr",
            historySearchEcho("bc1p5cyxnuxmeuwuvkwfem96lqzszd02n6xdcjrs20cac6yqjjwudpxqkedrcr"),
        )
        assertEquals("coffee", historySearchEcho("coffee"))
        assertEquals("coffee with a friend", historySearchEcho("coffee with a friend"))
    }

    private fun transaction(
        id: String,
        status: TransactionStatus,
        type: TransactionType,
        amount: Long,
        date: Long,
        address: String? = null,
    ) = WalletTransaction(
        id = id,
        amount = amount,
        type = type,
        dateEpochMillis = date,
        status = status,
        address = address,
    )
}
