package com.swedishfrenchpress.felt.Core.Bitcoin

import com.swedishfrenchpress.felt.Core.TransactionDisplay
import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** From the engine's view of a transaction to the row History shows. */
class TransactionMappingTest {
    private val ours = "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"
    private val ourChange = "bc1q8c6fshw2dlwun7ekn9qwf37cu2rn755upcp6el"
    private val theirs = "bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4"

    private fun incoming(confirmed: Boolean) = ChainTransaction(
        txid = "a".repeat(64),
        sentSats = 0L,
        receivedSats = 50_000L,
        feeSats = null,
        isConfirmed = confirmed,
        confirmationTimeSeconds = 1_700_000_600L.takeIf { confirmed },
        lastSeenSeconds = 1_700_000_000L.takeUnless { confirmed },
        outputs = listOf(
            ChainOutput(120_000L, theirs, OutputOwner.Other),
            ChainOutput(50_000L, ours, OutputOwner.Receive, receiveIndex = 0),
        ),
    )

    private fun outgoing(confirmed: Boolean = false) = ChainTransaction(
        txid = "b".repeat(64),
        sentSats = 100_000L,
        receivedSats = 69_500L,
        feeSats = 500L,
        isConfirmed = confirmed,
        confirmationTimeSeconds = 1_700_000_600L.takeIf { confirmed },
        lastSeenSeconds = 1_700_000_000L.takeUnless { confirmed },
        outputs = listOf(
            ChainOutput(30_000L, theirs, OutputOwner.Other),
            ChainOutput(69_500L, ourChange, OutputOwner.Change),
        ),
    )

    @Test
    fun anIncomingPaymentNotYetInABlockIsPending() {
        val row = TransactionMapping.walletTransaction(incoming(confirmed = false))
        assertEquals(TransactionType.Incoming, row.type)
        assertEquals(TransactionStatus.Pending, row.status)
        assertEquals(50_000L, row.amount)
        assertEquals(0L, row.fee)
        assertEquals(ours, row.address)
        assertTrue(row.isPendingIncoming)
        assertEquals("Receiving Bitcoin", TransactionDisplay.title(row))
        assertEquals("Pending", TransactionDisplay.rowSubtitle(row, "2m ago"))
        assertEquals(1_700_000_000_000L, row.dateEpochMillis)
    }

    @Test
    fun aConfirmedIncomingPaymentIsReceived() {
        val row = TransactionMapping.walletTransaction(incoming(confirmed = true))
        assertEquals(TransactionType.Incoming, row.type)
        assertEquals(TransactionStatus.Completed, row.status)
        assertEquals(50_000L, row.amount)
        assertEquals("Bitcoin received", TransactionDisplay.title(row))
        assertEquals("2m ago", TransactionDisplay.rowSubtitle(row, "2m ago"))
        // Found already in a block: dated by the block.
        assertEquals(1_700_000_600_000L, row.dateEpochMillis)
    }

    @Test
    fun anOutgoingPaymentShowsWhatTheRecipientGotAndTheFeeApart() {
        val pending = TransactionMapping.walletTransaction(outgoing())
        assertEquals(TransactionType.Outgoing, pending.type)
        assertEquals(TransactionStatus.Pending, pending.status)
        assertEquals(30_000L, pending.amount)
        assertEquals(500L, pending.fee)
        assertEquals(theirs, pending.address)
        assertFalse(pending.isSelfTransfer)
        assertEquals("Bitcoin sent", TransactionDisplay.title(pending))
        assertEquals("Pending", TransactionDisplay.statusText(pending))

        val confirmed = TransactionMapping.walletTransaction(outgoing(confirmed = true))
        assertEquals(TransactionStatus.Completed, confirmed.status)
        assertEquals("Bitcoin sent", TransactionDisplay.title(confirmed))
        assertEquals("Confirmed", TransactionDisplay.statusText(confirmed))
    }

    @Test
    fun aPaymentWhoseEveryOutputIsOursIsSentToYourself() {
        val row = TransactionMapping.walletTransaction(
            ChainTransaction(
                txid = "c".repeat(64),
                sentSats = 100_000L,
                receivedSats = 99_600L,
                feeSats = 400L,
                isConfirmed = true,
                confirmationTimeSeconds = 1_700_000_600L,
                lastSeenSeconds = null,
                outputs = listOf(
                    ChainOutput(25_000L, ours, OutputOwner.Receive, receiveIndex = 3),
                    ChainOutput(74_600L, ourChange, OutputOwner.Change),
                ),
            ),
        )
        assertTrue(row.isSelfTransfer)
        assertEquals(TransactionType.Outgoing, row.type)
        // What landed on the receive address; the change is not the payment.
        assertEquals(25_000L, row.amount)
        assertEquals(400L, row.fee)
        assertEquals(ours, row.address)
        assertEquals("Sent to yourself", TransactionDisplay.title(row))
    }

    @Test
    fun maxSentToYourselfHasOneOutputAndItIsTheAmount() {
        val row = TransactionMapping.walletTransaction(
            ChainTransaction(
                txid = "d".repeat(64),
                sentSats = 100_000L,
                receivedSats = 99_700L,
                feeSats = 300L,
                isConfirmed = false,
                confirmationTimeSeconds = null,
                lastSeenSeconds = 1_700_000_000L,
                outputs = listOf(ChainOutput(99_700L, ours, OutputOwner.Receive, receiveIndex = 0)),
            ),
        )
        assertTrue(row.isSelfTransfer)
        assertEquals(99_700L, row.amount)
        assertEquals(TransactionStatus.Pending, row.status)
    }

    @Test
    fun aFeeTheEngineCannotTellIsWorkedOutFromTheOutputs() {
        val row = TransactionMapping.walletTransaction(outgoing().copy(feeSats = null))
        assertEquals(500L, row.fee)
        assertEquals(30_000L, row.amount)
    }

    @Test
    fun aPaymentKeepsTheTimeThisPhoneFirstSawItWhenItConfirms() {
        val firstSeen = 1_699_999_000_000L
        val pending = TransactionMapping.walletTransaction(incoming(confirmed = false), firstSeen)
        val confirmed = TransactionMapping.walletTransaction(incoming(confirmed = true), firstSeen)
        assertEquals(firstSeen, pending.dateEpochMillis)
        assertEquals(firstSeen, confirmed.dateEpochMillis)
    }

    @Test
    fun historyIsNewestFirst() {
        val older = TransactionMapping.walletTransaction(incoming(confirmed = true), 1_000L)
        val newer = TransactionMapping.walletTransaction(outgoing(), 2_000L)
        assertEquals(listOf(newer.id, older.id), TransactionMapping.sorted(listOf(older, newer)).map { it.id })
    }
}
