package com.swedishfrenchpress.felt.ui.receive

import com.swedishfrenchpress.felt.Core.OnchainDepositStatus
import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The payment takeover on the Receive tab. */
class ReceivedPaymentTest {
    private val shown = "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"
    private val other = "bc1qnjg0jd8228aq7egyzacy8cys3knf9xvrerkf9g"

    private fun transaction(
        address: String?,
        status: TransactionStatus,
        type: TransactionType = TransactionType.Incoming,
        selfTransfer: Boolean = false,
    ) = WalletTransaction(
        id = "tx-$address-$status",
        amount = 10_000,
        type = type,
        dateEpochMillis = 1_000,
        status = status,
        address = address,
        isSelfTransfer = selfTransfer,
    )

    @Test
    fun nothingShowsUntilAPaymentReachesTheShownAddress() {
        assertNull(receivedPayment(emptyList(), shown))
        assertNull(receivedPayment(listOf(transaction(other, TransactionStatus.Pending)), shown))
        // A payment we sent to somebody else's address is not a payment to us.
        assertNull(
            receivedPayment(listOf(transaction(shown, TransactionStatus.Pending, TransactionType.Outgoing)), shown),
        )
    }

    @Test
    fun aPaymentSeenOnTheNetworkIsPendingUntilItsFirstBlock() {
        val pending = receivedPayment(listOf(transaction(shown, TransactionStatus.Pending)), shown)
        assertEquals(OnchainDepositStatus.Pending(10_000), pending)
        assertEquals("Receiving Bitcoin", pending?.title)
        assertEquals("Pending", pending?.progressLine)
        assertTrue(checkNotNull(pending).showsProgress)

        val received = receivedPayment(listOf(transaction(shown, TransactionStatus.Completed)), shown)
        assertEquals(OnchainDepositStatus.Received(10_000), received)
        assertEquals("Bitcoin received", received?.title)
        assertEquals("Received", received?.progressLine)
        assertFalse(checkNotNull(received).showsProgress)
    }

    @Test
    fun aPaymentTheWalletSentItselfUsesTheAddressJustTheSame() {
        val own = transaction(shown, TransactionStatus.Pending, TransactionType.Outgoing, selfTransfer = true)
        assertEquals(OnchainDepositStatus.Pending(10_000), receivedPayment(listOf(own), shown))
    }

    /**
     * SHRINCSnet's wallet keeps one address. A payment the wallet knew of when
     * the tab opened never takes the code's place, however lately it came: not
     * after Done, and not again when its block lands.
     */
    @Test
    fun onAReusedAddressOnlyAPaymentThatArrivesDuringTheVisitIsNew() {
        val opened = 1_000_000L
        val pending = transaction(shown, TransactionStatus.Pending).copy(id = "faucet", dateEpochMillis = opened - 5_000)

        val whileOpen = ReceiveVisit(opened, emptySet())
        assertEquals(listOf(pending), listOf(pending).newSince(whileOpen))

        val reopened = ReceiveVisit(opened, setOf("faucet"))
        assertEquals(emptyList<WalletTransaction>(), listOf(pending).newSince(reopened))
        val landed = pending.copy(status = TransactionStatus.Completed, dateEpochMillis = opened + 60_000)
        assertEquals(emptyList<WalletTransaction>(), listOf(landed).newSince(reopened))

        // A second payment is still new, and a history that loads late is not.
        val second = pending.copy(id = "second", dateEpochMillis = opened + 10_000)
        val old = pending.copy(id = "old", dateEpochMillis = opened - 3_600_000)
        assertEquals(listOf(second), listOf(second, landed, old).newSince(reopened))
    }
}
