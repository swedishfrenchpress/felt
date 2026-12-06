package com.swedishfrenchpress.felt.vaultkit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Judged test 5, second half: a search can be cut short and taken up again,
 * and still finds the same transaction, the one the iPhone engine finds.
 */
class CheckpointTest {
    @Test
    fun aResumedSearchFindsTheSameSpend() {
        // 12,188,490 tries on the iPhone engine: far enough in to cut the search in two.
        val fixture = SwiftSpend.all().single { it.name == "72 regtest, second" }
        val whole = fixture.tries
        assertTrue(whole >= 4uL * Kernels.best.piece.toULong())

        // The first part of the search, up to a point short of the spend, finds nothing.
        val cut = (whole / 2uL / Kernels.best.piece.toULong()) * Kernels.best.piece.toULong()
        val first = Search(fixture.plan, threads = 4, nonceLimit = cut, progress = null)
        expectError<VaultError.SearchExhausted>("the spend lies behind the cut") { first.run() }
        val checkpoint = first.checkpoint
        assertEquals(cut, checkpoint.tries)
        assertEquals(cut, first.triesMade)

        // The checkpoint survives being stored.
        val restored = VaultSearchCheckpoint.decode(checkpoint.encode())!!
        assertEquals(checkpoint, restored)

        // Taken up from there, the search finds the same transaction with fewer tries.
        val reports = SearchControlTest.Reports()
        val resumed = fixture.vault.spend(fixture.funding, fixture.destination, fixture.fee, fixture.options.copy(resumeFrom = restored)) { reports.add(it) }
        assertEquals("the resumed search returns the bytes of the search in one go, and of the iPhone engine", fixture.spend.toHex(), resumed.rawTransactionHex)
        assertEquals(whole, resumed.tries)

        val all = reports.all
        val last = all.last()
        assertEquals(cut, last.resumedFrom)
        assertTrue(last.resumedFrom + last.tries >= whole)
        assertTrue("the resumed run tried fewer than the whole search", last.tries < whole)
        for (report in all) {
            assertTrue(report.checkpoint.request.contentEquals(checkpoint.request))
            assertEquals(0uL, report.checkpoint.tries % Kernels.best.piece.toULong())
            assertTrue(report.checkpoint.tries >= cut)
            assertTrue("a checkpoint never passes the spend", report.checkpoint.tries < whole)
        }
        assertEquals(all.map { it.checkpoint.tries }.sorted(), all.map { it.checkpoint.tries })

        // Taken up again from every checkpoint the run reported, the answer stays the same.
        for (later in all.map { it.checkpoint }.distinct().takeLast(2)) {
            val again = fixture.vault.spend(fixture.funding, fixture.destination, fixture.fee, fixture.options.copy(resumeFrom = later))
            assertEquals(fixture.spend.toHex(), again.rawTransactionHex)
        }
    }

    @Test
    fun aCheckpointOfAnotherRequestIsIgnored() {
        val fixture = SwiftSpend.all().first { it.level == VaultLevel.LEVEL_64 && it.json.containsKey("fundingTransaction") }
        val vault = fixture.vault

        // The same vault and coin with another fee is another request: its checkpoint must not skip anything here.
        val other = SpendPlan(vault, fixture.funding, fixture.destination, fixture.fee + 100uL, VaultSpendOptions())
        assertFalse(other.requestFingerprint.contentEquals(fixture.plan.requestFingerprint))
        val foreign = VaultSearchCheckpoint(1uL shl 40, other.requestFingerprint)
        val reports = SearchControlTest.Reports()
        val again = vault.spend(fixture.funding, fixture.destination, fixture.fee, fixture.options.copy(resumeFrom = foreign)) { reports.add(it) }
        assertEquals(fixture.spend.toHex(), again.rawTransactionHex)
        assertEquals(0uL, reports.all.last().resumedFrom)

        // A checkpoint that says more than every nonce is ignored too.
        val beyond = VaultSearchCheckpoint(SpendPlan.NONCE_COUNT, fixture.plan.requestFingerprint)
        assertEquals(fixture.spend.toHex(), vault.spend(fixture.funding, fixture.destination, fixture.fee, fixture.options.copy(resumeFrom = beyond)).rawTransactionHex)

        // The fingerprint follows every part of the request.
        val otherDestination = SpendPlan(vault, fixture.funding, VaultDestination.ScriptPubKey(bytesOf(0x00, 0x14, ByteArray(20) { 9 })), fixture.fee, VaultSpendOptions())
        val otherCoin = SpendPlan(vault, VaultFunding.of(fixture.funding.txid, 1u, fixture.amount), fixture.destination, fixture.fee, VaultSpendOptions())
        val otherAmount = SpendPlan(vault, VaultFunding.of(fixture.funding.txid, 0u, fixture.amount + 1uL), fixture.destination, fixture.fee, VaultSpendOptions())
        val otherVault = Case.make(VaultLevel.LEVEL_64, seed = 73).plan
        val fingerprints = listOf(fixture.plan, other, otherDestination, otherCoin, otherAmount, otherVault).map { it.requestFingerprint.toHex() }
        assertEquals(6, fingerprints.toSet().size)
    }

    @Test
    fun aCancelledSearchLeavesACheckpointToGoOnFrom() {
        val test = Case.make(VaultLevel.LEVEL_80, seed = 74)
        var checkpoint: VaultSearchCheckpoint? = null
        for (round in 0 until 2) {
            val before = checkpoint?.tries ?: 0uL
            val running = SearchControlTest.Running(test.vault, test.funding, test.destination, VaultSpendOptions(resumeFrom = checkpoint), SearchControlTest.Reports())
            running.awaitReport("the checkpoint has moved on") { it.isNotEmpty() && it.last().checkpoint.tries > before }
            running.thread.interrupt()
            running.thread.join()
            assertTrue("${running.error}", running.error is InterruptedException)
            val last = running.reports.all.last()
            assertEquals("round $round", before, last.resumedFrom)
            assertTrue("the second run goes on where the first stopped", last.checkpoint.tries > before)
            checkpoint = last.checkpoint
        }
        assertEquals(0, Search.liveThreads)
    }

    @Test
    fun theDeviceCanMeasureItsOwnSpeed() {
        val speed = Vault.measureSearchSpeed(seconds = 1.0)
        println("this machine's JVM searches at %.2f million tries a second right now, on every core".format(java.util.Locale.ROOT, speed / 1e6))
        assertTrue(speed > 20_000)
        assertEquals(0, Search.liveThreads)
    }
}
