package com.swedishfrenchpress.felt.Core

import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** History's words, as PRODUCT.md's table states them. */
class TransactionDisplayTest {
    // Detail rows carry a date, which needs ICU.
    @get:Rule
    val icu = IcuDatePatternsRule()

    private val address = "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"
    private val txid = "4a5e1e4baab89f3a32518a88c31bc87f618f76673e2cc77ab2127b7afdeda33b"

    private fun transaction(
        type: TransactionType,
        status: TransactionStatus,
        fee: Long = 0,
        selfTransfer: Boolean = false,
    ) = WalletTransaction(
        id = txid,
        amount = 21_000,
        type = type,
        dateEpochMillis = 1_800_000_000_000,
        status = status,
        fee = fee,
        address = address,
        isSelfTransfer = selfTransfer,
    )

    @Test
    fun anIncomingPaymentIsReceivingUntilItIsInABlock() {
        val pending = transaction(TransactionType.Incoming, TransactionStatus.Pending)
        assertEquals("Receiving Bitcoin", TransactionDisplay.title(pending))
        assertEquals("Pending", TransactionDisplay.rowSubtitle(pending, "5m ago"))
        assertEquals("Pending", TransactionDisplay.statusText(pending))

        val confirmed = transaction(TransactionType.Incoming, TransactionStatus.Completed)
        assertEquals("Bitcoin received", TransactionDisplay.title(confirmed))
        // No status on a confirmed row: its time is back.
        assertEquals("5m ago", TransactionDisplay.rowSubtitle(confirmed, "5m ago"))
        assertEquals("Confirmed", TransactionDisplay.statusText(confirmed))
    }

    @Test
    fun anOutgoingPaymentIsSentWhetherOrNotItIsInABlock() {
        val pending = transaction(TransactionType.Outgoing, TransactionStatus.Pending, fee = 300)
        assertEquals("Bitcoin sent", TransactionDisplay.title(pending))
        assertEquals("Pending", TransactionDisplay.rowSubtitle(pending, "now"))

        val confirmed = pending.copy(status = TransactionStatus.Completed)
        assertEquals("Bitcoin sent", TransactionDisplay.title(confirmed))
        assertEquals("now", TransactionDisplay.rowSubtitle(confirmed, "now"))
    }

    @Test
    fun aPaymentWhoseEveryOutputIsOursIsSentToYourself() {
        val pending = transaction(TransactionType.Outgoing, TransactionStatus.Pending, fee = 300, selfTransfer = true)
        assertEquals("Sent to yourself", TransactionDisplay.title(pending))
        assertEquals("Pending", TransactionDisplay.rowSubtitle(pending, "now"))
        assertEquals("Sent to yourself", TransactionDisplay.title(pending.copy(status = TransactionStatus.Completed)))
    }

    @Test
    fun theReceiptListsFeeAddressAndTransactionId() {
        // Status and Date are the block card's, above the rows: its stage,
        // and when it is due or when it settled.
        val sent = transaction(TransactionType.Outgoing, TransactionStatus.Completed, fee = 300)
        val fields = TransactionDisplay.detailFields(sent) { "$it sat" }

        assertEquals(listOf("Network fee", "Address", "Transaction ID"), fields.map { it.label })
        assertEquals("300 sat", fields[0].value)
        // The fixed first 8, ellipsis, last 6 cut; the copy carries it whole.
        assertEquals("bc1qcr8t…306fyu", fields[1].value)
        assertEquals(address, fields[1].copyValue)
        assertEquals("4a5e1e4b…eda33b", fields[2].value)
        assertEquals(txid, fields[2].copyValue)
        assertNull("only the opaque strings copy", fields[0].copyValue)
    }

    @Test
    fun aPaymentReceivedShowsNoNetworkFee() {
        val received = transaction(TransactionType.Incoming, TransactionStatus.Completed)
        val labels = TransactionDisplay.detailFields(received) { "$it sat" }.map { it.label }
        assertEquals(listOf("Address", "Transaction ID"), labels)
    }

    @Test
    fun aLiquidVaultMoveOutKeepsItsSideSwapOrderLastOnTheReceipt() {
        val moveOut = transaction(TransactionType.Outgoing, TransactionStatus.Pending, fee = 1_500, selfTransfer = true)
        val order = "6f0c3b2a9e8d7c6b5a4f3e2d1c0b9a8f"
        val fields = TransactionDisplay.detailFields(moveOut, sideSwapOrderId = order) { "$it sat" }
        assertEquals(listOf("Network fee", "Address", "Transaction ID", "SideSwap order"), fields.map { it.label })
        // The same cut as every opaque string; the copy carries it whole.
        assertEquals("6f0c3b2a…0b9a8f", fields.last().value)
        assertEquals(order, fields.last().copyValue)
        assertEquals("Copied SideSwap order ID", TransactionDisplay.copyConfirmation(fields.last().label))
        // No order, no row: a move in, a testnet spend, any other payment.
        assertTrue(TransactionDisplay.detailFields(moveOut) { "$it sat" }.none { it.label == "SideSwap order" })
    }

    @Test
    fun copyingARowSaysWhatWasCopied() {
        assertEquals("Copied Bitcoin address", TransactionDisplay.copyConfirmation("Address"))
        assertEquals("Copied Bitcoin address", TransactionDisplay.copyConfirmation("Vault address"))
        assertEquals("Copied transaction ID", TransactionDisplay.copyConfirmation("Transaction ID"))
        assertEquals("Copied SideSwap order ID", TransactionDisplay.copyConfirmation("SideSwap order"))
        assertEquals("Copied network fee", TransactionDisplay.copyConfirmation("Network fee"))
    }

    @Test
    fun opaqueStringsAlwaysGetTheSameCut() {
        assertEquals("bc1qcr8t…306fyu", TransactionDisplay.middleTruncated(address))
        assertEquals("4a5e1e4b…eda33b", TransactionDisplay.middleTruncated(txid))
        // Nothing to cut from a string that already fits.
        assertEquals("short", TransactionDisplay.middleTruncated("short"))
        assertTrue(TransactionDisplay.middleTruncated(address).length == 15)
    }
}
