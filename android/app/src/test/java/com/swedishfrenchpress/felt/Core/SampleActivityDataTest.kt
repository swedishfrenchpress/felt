package com.swedishfrenchpress.felt.Core

import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The made-up wallets a debug build can be launched with. The worst one is a
 * list of exact values chosen to break the screens, the same on iOS, so it is
 * pinned here value by value.
 */
class SampleActivityDataTest {
    private val now = 1_800_000_000_000L

    @Test
    fun `the launch value names the dataset`() {
        assertEquals(SampleActivity.Demo, SampleActivity.fromId("demo"))
        assertEquals(SampleActivity.Demo, SampleActivity.fromId("1"))
        assertEquals(SampleActivity.Worst, SampleActivity.fromId(" Worst "))
        assertEquals(SampleActivity.Empty, SampleActivity.fromId("empty"))
        assertEquals(SampleActivity.One, SampleActivity.fromId("one"))
        assertEquals(SampleActivity.Huge, SampleActivity.fromId("huge"))
        assertNull(SampleActivity.fromId(null))
        assertNull(SampleActivity.fromId("anything else"))
    }

    @Test
    fun `worst holds every bitcoin there will ever be and the awkward payments`() {
        val everything = 2_099_999_997_690_000L
        val worst = SampleActivityData.wallet(SampleActivity.Worst, now)
        assertEquals(everything, worst.balanceSats)
        val rows = worst.transactions
        assertEquals(6, rows.size)

        // A pending incoming payment of that same amount.
        rows[0].let {
            assertEquals(everything, it.amount)
            assertEquals(TransactionType.Incoming, it.type)
            assertEquals(TransactionStatus.Pending, it.status)
        }
        // Dust on its way out at a fee hundreds of times its size, to the
        // longest kind of address.
        rows[1].let {
            assertEquals(546L, it.amount)
            assertEquals(250_000L, it.fee)
            assertEquals(TransactionType.Outgoing, it.type)
            assertEquals(TransactionStatus.Pending, it.status)
            assertEquals(62, it.address?.length)
            assertTrue(it.address!!.startsWith("bc1p"))
        }
        // One satoshi, in a block dated 90 minutes ahead of the clock.
        rows[2].let {
            assertEquals(1L, it.amount)
            assertEquals(TransactionType.Incoming, it.type)
            assertEquals(TransactionStatus.Completed, it.status)
            assertEquals(now + 90 * 60_000L, it.dateEpochMillis)
        }
        // A large payment to a legacy address with no fee recorded.
        rows[3].let {
            assertEquals(1_234_567_890_123_456L, it.amount)
            assertEquals(TransactionType.Outgoing, it.type)
            assertEquals(TransactionStatus.Completed, it.status)
            assertEquals(0L, it.fee)
            assertTrue(it.address!!.startsWith("1"))
        }
        // A payment to itself with no address and a large fee.
        rows[4].let {
            assertTrue(it.isSelfTransfer)
            assertNull(it.address)
            assertEquals(99_999_999L, it.fee)
        }
        // Fifty bitcoin from the first week there was any.
        rows[5].let {
            assertEquals(5_000_000_000L, it.amount)
            assertEquals(TransactionType.Incoming, it.type)
            assertEquals(TransactionStatus.Completed, it.status)
            // 9 January 2009, 02:54:25 UTC.
            assertEquals(1_231_469_665_000L, it.dateEpochMillis)
        }
    }

    @Test
    fun `one is a single satoshi and a single payment`() {
        val one = SampleActivityData.wallet(SampleActivity.One, now)
        assertEquals(1L, one.balanceSats)
        assertEquals(1L, one.transactions.single().amount)
        assertEquals(TransactionStatus.Completed, one.transactions.single().status)
    }

    @Test
    fun `empty has nothing and huge has fifteen hundred payments`() {
        val empty = SampleActivityData.wallet(SampleActivity.Empty, now)
        assertEquals(0L, empty.balanceSats)
        assertTrue(empty.transactions.isEmpty())

        val huge = SampleActivityData.wallet(SampleActivity.Huge, now)
        assertEquals(1_500, huge.transactions.size)
        assertEquals("every row has its own ID", 1_500, huge.transactions.map { it.id }.toSet().size)
        assertTrue(huge.transactions.all { it.id.length == 64 })
        assertEquals(2, huge.transactions.count { it.isPending })
        assertFalse(huge.transactions.any { it.amount <= 0L })
    }

    @Test
    fun `demo shows one of each row`() {
        val demo = SampleActivityData.wallet(SampleActivity.Demo, now)
        assertEquals(125_000L, demo.balanceSats)
        assertEquals(5, demo.transactions.size)
        assertEquals(1, demo.transactions.count { it.isPendingIncoming })
        assertEquals(1, demo.transactions.count { it.isSelfTransfer })
        assertEquals(5, demo.transactions.map { it.id }.toSet().size)
    }
}
