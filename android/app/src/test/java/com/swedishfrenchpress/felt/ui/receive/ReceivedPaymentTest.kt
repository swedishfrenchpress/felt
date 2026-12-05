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
}
