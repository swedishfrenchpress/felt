package com.swedishfrenchpress.felt.ui.history

import androidx.compose.ui.geometry.Offset
import com.swedishfrenchpress.felt.Core.Bitcoin.ShrincsSigning
import com.swedishfrenchpress.felt.Core.Bitcoin.ShrincsSpend
import com.swedishfrenchpress.felt.Core.Bitcoin.ShrincsTransactionDetails
import com.swedishfrenchpress.felt.Core.Bitcoin.ShrincsnetReading
import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction
import com.swedishfrenchpress.felt.ui.vault.RailMark
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A SHRINCSnet payment's receipt (iOS `ShrincsWalletTests`): one row says
 * what SHRINCS did, the key figure lights the path the signature took, and
 * Checked by SHRINCSnet says what the next signature will be.
 */
class ShrincsReceiptTest {
    private val received = WalletTransaction(
        id = "aa", amount = 50_000, type = TransactionType.Incoming, dateEpochMillis = 0, status = TransactionStatus.Completed,
    )
    private val sent = WalletTransaction(
        id = "bb", amount = 49_757, type = TransactionType.Outgoing, dateEpochMillis = 0, status = TransactionStatus.Completed,
    )

    /** The receipt says what SHRINCS did in one row, and nothing for a payment it had no part in. */
    @Test
    fun theReceiptNamesShrincsOnce() {
        val lockedHere = ShrincsTransactionDetails(vsize = 165, outputs = 2, spends = emptyList(), counters = emptyList(), paysShrincsAddress = true)
        val signedHere = ShrincsTransactionDetails(
            vsize = 243, outputs = 1, spends = listOf(ShrincsSpend(leaf = "pqc", signatureBytes = 549, kind = "stateful")),
            counters = listOf(0), paysShrincsAddress = false,
        )
        assertEquals("SHRINCS", ShrincsReceipt.row(received, lockedHere)?.second)
        assertEquals("Locked by", ShrincsReceipt.row(received, lockedHere)?.first)
        assertEquals("Signed with", ShrincsReceipt.row(sent, signedHere)?.first)
        assertNull(ShrincsReceipt.row(sent, null))
        // One input, one output: 10.5 + 57.5 + 43 = 111 vB as a Taproot payment.
        assertEquals(111, ShrincsReceipt.taprootSize(inputs = 1, outputs = 1))
        assertEquals(String.format(Locale.getDefault(), "%.1f", 2.2) + "×", ShrincsReceipt.times(243, over = 111))
    }

    @Test
    fun aSpendKnowsWhichCompactSignatureItWas() {
        assertEquals(1, ShrincsSpend("pqc", 549, "stateful", leafDepth = 1, leafIndex = 1).compactNumber)
        assertEquals(30, ShrincsSpend("pqc", 1_016, "stateful", leafDepth = 30, leafIndex = 1).compactNumber)
        // The 65th is the left-hand leaf at the bottom; the 64th, its sibling.
        assertEquals(65, ShrincsSpend("pqc", 1_564, "stateful", leafDepth = 64, leafIndex = 0).compactNumber)
        assertEquals(64, ShrincsSpend("pqc", 1_564, "stateful", leafDepth = 64, leafIndex = 1).compactNumber)
        assertNull(ShrincsSpend("pqc", 5_778, "stateless").compactNumber)
        // Older caches have no leaf: the counter this phone kept stands in.
        val old = ShrincsSpend("pqc", 549, "stateful")
        assertEquals(1, ShrincsReceipt.compactNumber(old, counter = 0))
        assertEquals("Compact (stateful)", ShrincsReceipt.signatureKind(old))
        assertEquals("Compact, 1 of 65", ShrincsReceipt.signatureKind(old, counter = 0))
        assertEquals("Stateless", ShrincsReceipt.signatureKind(ShrincsSpend("pqc", 5_778, "stateless")))
    }

    @Test
    fun theKeyFigureLightsThePathTheSignatureTook() {
        // Compact 1: its leaf and the root.
        val first = ShrincsKeyDrawing(ShrincsKeyDrawing.Signed.Compact(1))
        assertEquals(2, first.lit.size)
        assertEquals(1, first.path.size)
        assertNull(first.gapLabel)
        // Compact 30: leaf, the node above it, the skipped stretch, two levels, the root.
        val thirtieth = ShrincsKeyDrawing(ShrincsKeyDrawing.Signed.Compact(30))
        assertEquals("26 more levels", thirtieth.gapLabel?.first)
        assertEquals(5, thirtieth.lit.size)
        assertEquals(
            "the leaves above it that are drawn were used",
            2,
            thirtieth.nodes.count { it.fill == ShrincsKeyDrawing.Fill.Used },
        )
        // Compact 65: the bottom-left leaf.
        val last = ShrincsKeyDrawing(ShrincsKeyDrawing.Signed.Compact(65))
        assertEquals("60 more levels", last.gapLabel?.first)
        val bottom = last.lit.first().first
        assertClose(Offset(126f - 18f * 0.9f * 5, 14f + 18f * 5), bottom)
        // Stateless: the 10 FORS trees, then a leaf and the root of each of 5 layers.
        val stateless = ShrincsKeyDrawing(ShrincsKeyDrawing.Signed.Stateless)
        assertEquals(10 + 10, stateless.lit.size)
        assertEquals(10, stateless.path.size)
        assertTrue(
            "restored words: no stateful leaf is known used",
            stateless.nodes.none { it.fill == ShrincsKeyDrawing.Fill.Used },
        )
    }

    @Test
    fun aPaymentInSaysWhatTheNextSignatureWillBe() {
        assertEquals("Compact, 2 of 65", ShrincsnetCheck.next(ShrincsSigning(ShrincsSigning.Kind.Stateful, used = 1, statefulLeft = 64, nextSignatureBytes = 565)))
        assertEquals("Stateless", ShrincsnetCheck.next(ShrincsSigning(ShrincsSigning.Kind.Stateless, used = null, statefulLeft = 0, nextSignatureBytes = 5_778)))
        assertEquals("Stateless", ShrincsnetCheck.next(ShrincsSigning(ShrincsSigning.Kind.Exhausted, used = 65, statefulLeft = 0, nextSignatureBytes = 5_778)))
    }

    /**
     * A payment out is checked once SHRINCSnet's explorer has read its spend
     * with a SHRINCS key and it is in a block. Read before its block,
     * it has not been through the check the card is named for.
     */
    @Test
    fun theCheckSettlesOnceReadAndInABlock() {
        val details = ShrincsTransactionDetails(
            vsize = 243, outputs = 2, spends = listOf(ShrincsSpend("pqc", 549, "stateful", leafDepth = 1, leafIndex = 1)),
            counters = listOf(0), paysShrincsAddress = false,
        )
        val waiting = sent.copy(status = TransactionStatus.Pending)
        fun check(transaction: WalletTransaction, reading: ShrincsnetReading?) = ShrincsnetCheck(
            transaction = transaction, details = details, wallet = null, reading = reading, readAtMillis = 0L,
            isLooking = false, unreachable = false,
        )
        val readBeforeItsBlock = check(waiting, ShrincsnetReading(height = null, spends = listOf("p2mr_c2"), keyTypes = listOf("shrincs"), p2mrOutputs = 1))
        assertEquals(RailMark.Done, readBeforeItsBlock.readingStep(null).mark)
        assertEquals(RailMark.Running, readBeforeItsBlock.blockStep.mark)
        assertFalse(readBeforeItsBlock.settled)

        val inABlock = check(waiting, ShrincsnetReading(height = 4_048, spends = listOf("p2mr_c2"), keyTypes = listOf("shrincs"), p2mrOutputs = 1))
        assertTrue(inABlock.settled)
        assertTrue(inABlock.isChecked)
        assertTrue(inABlock.summary!!.startsWith("Spent with a SHRINCS key, block "))
        assertNotNull(inABlock.figure)
        assertEquals(ShrincsKeyDrawing.Signed.Compact(1), inABlock.figure?.first)

        // Spent with a P-521 key: read, and it does not pass.
        val otherKey = check(waiting, ShrincsnetReading(height = null, spends = listOf("p2mr_c2"), keyTypes = listOf("p521"), p2mrOutputs = 1))
        assertEquals(RailMark.Failed, otherKey.readingStep(null).mark)
        assertTrue(otherKey.settled)
        assertFalse(otherKey.isChecked)
        assertEquals("Read as p2mr_c2, p521", otherKey.summary)
    }

    private fun assertClose(expected: Offset, actual: Offset) {
        assertEquals(expected.x, actual.x, 0.001f)
        assertEquals(expected.y, actual.y, 0.001f)
    }
}
