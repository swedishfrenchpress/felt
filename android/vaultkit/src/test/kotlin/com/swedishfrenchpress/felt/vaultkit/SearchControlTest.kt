package com.swedishfrenchpress.felt.vaultkit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Collections

/**
 * Judged test 5, first half: progress is reported, a search can be
 * cancelled, and a cancelled search leaves nothing behind.
 */
class SearchControlTest {
    /** Collects progress reports from the search threads. */
    internal class Reports {
        private val items = Collections.synchronizedList(ArrayList<VaultSearchProgress>())
        fun add(item: VaultSearchProgress) { items.add(item) }
        val all: List<VaultSearchProgress> get() = synchronized(items) { items.toList() }
    }

    /** A search on a thread of its own, as an app runs one, with what came of it. */
    internal class Running(vault: Vault, funding: VaultFunding, destination: VaultDestination, options: VaultSpendOptions, val reports: Reports) {
        @Volatile var spend: VaultSpend? = null
        @Volatile var error: Throwable? = null
        val thread = Thread {
            try {
                spend = vault.spend(funding, destination, 2_200uL, options) { reports.add(it) }
            } catch (caught: Throwable) {
                error = caught
            }
        }

        init {
            thread.start()
        }

        /** Waits until a report meets the condition. Fails after two minutes. */
        fun awaitReport(what: String, condition: (List<VaultSearchProgress>) -> Boolean) {
            val deadline = System.nanoTime() + 120_000_000_000L
            while (!condition(reports.all)) {
                if (!thread.isAlive) fail("the search ended before $what: ${error ?: spend}")
                if (System.nanoTime() > deadline) fail("no report in two minutes in which $what")
                Thread.sleep(20)
            }
        }
    }

    @Test
    fun progressIsReportedUntilTheSpendIsFound() {
        val fixture = SwiftSpend.all().first { it.level == VaultLevel.LEVEL_72 }
        val reports = Reports()
        val spend = fixture.vault.spend(fixture.funding, fixture.destination, fixture.fee, fixture.options) { reports.add(it) }
        assertEquals(fixture.spend.toHex(), spend.rawTransactionHex)

        val all = reports.all
        assertFalse("at least the last report is always made", all.isEmpty())
        assertEquals("the count of tries never goes back", all.map { it.tries }.sorted(), all.map { it.tries })
        assertEquals(all.map { it.elapsed }.sorted(), all.map { it.elapsed })
        val last = all.last()
        // Every nonce before the spend was tried, and the threads tried some behind it too.
        assertTrue(last.tries >= spend.tries)
        assertEquals(VaultLevel.LEVEL_72.expectedTries, last.expectedTries, 0.0)
        assertTrue(last.triesPerSecond > 0)
        assertEquals(0uL, last.resumedFrom)
        assertTrue("pieceSize is positive", last.pieceSize > 0uL)
        assertTrue("piecesByThread has one entry per worker", last.piecesByThread.isNotEmpty())
        val winner = checkNotNull(last.foundBy) { "final progress report names the winning thread" }
        assertTrue("winner $winner in 0 until ${last.piecesByThread.size}", winner in last.piecesByThread.indices)
        all.zipWithNext().forEach { (prev, next) ->
            assertEquals(prev.piecesByThread.size, next.piecesByThread.size)
            prev.piecesByThread.indices.forEach { idx ->
                assertTrue("thread $idx pieces never go back", next.piecesByThread[idx] >= prev.piecesByThread[idx])
            }
        }
        // About ten reports a second: never more, and not many fewer while the search runs.
        assertTrue("${all.size} reports in ${last.elapsed} s", all.size <= (last.elapsed * 10).toInt() + 2)
        if (last.elapsed > 1) assertTrue("${all.size} reports in ${last.elapsed} s", all.size >= (last.elapsed * 4).toInt())
        println("progress: ${all.size} reports in %.1f s, %.2f million tries a second on every core".format(java.util.Locale.ROOT, last.elapsed, last.triesPerSecond / 1e6))
    }

    @Test
    fun aCancelledSearchStopsAndLeavesNothingBehind() {
        // Level 80 searches for many minutes in Kotlin: long enough to cancel.
        val test = Case.make(VaultLevel.LEVEL_80, seed = 52)
        assertEquals(0, Search.liveThreads)

        val running = Running(test.vault, test.funding, test.destination, VaultSpendOptions(), Reports())
        running.awaitReport("the search has made three reports and 200,000 tries") { it.size >= 3 && it.last().tries > 200_000uL }
        assertTrue("the search is running", Search.liveThreads > 0)
        assertEquals(Runtime.getRuntime().availableProcessors(), Search.liveThreads)

        val cancelledAt = System.nanoTime()
        running.thread.interrupt()
        running.thread.join()
        val seconds = (System.nanoTime() - cancelledAt) / 1e9
        assertNull("a cancelled search returned a spend", running.spend)
        assertTrue("what a cancelled search throws: ${running.error}", running.error is InterruptedException)
        assertTrue("the search stops within a moment of the cancellation: $seconds s", seconds < 1.0)
        assertEquals("every search thread has ended before the call returns", 0, Search.liveThreads)

        // Nothing goes on afterwards: no report arrives late.
        val count = running.reports.all.size
        Thread.sleep(300)
        assertEquals(count, running.reports.all.size)
        assertEquals(0, Search.liveThreads)

        // And the vault can be searched again: a cancelled search has used up nothing.
        val easy = Case.make(VaultLevel.LEVEL_64, seed = 53)
        val spend = easy.vault.spend(easy.funding, easy.destination, 2_200uL)
        assertEquals(120, spend.arrangements)
        assertEquals(0, Search.liveThreads)
        println("cancellation: every search thread had ended %.0f ms after the interrupt".format(java.util.Locale.ROOT, seconds * 1000))
    }

    @Test
    fun aSearchCancelledBeforeItStartsNeverStarts() {
        val test = Case.make(VaultLevel.LEVEL_80, seed = 54)
        var error: Throwable? = null
        var spend: VaultSpend? = null
        val thread = Thread {
            Thread.currentThread().interrupt()
            try {
                spend = test.vault.spend(test.funding, test.destination, 2_200uL)
            } catch (caught: Throwable) {
                error = caught
            }
        }
        thread.start()
        thread.join(60_000)
        assertFalse(thread.isAlive)
        assertNull(spend)
        assertTrue("$error", error is InterruptedException)
        assertEquals(0, Search.liveThreads)
    }

    @Test
    fun aSearchThatRunsOutOfNoncesSaysSo() {
        val test = Case.make(VaultLevel.LEVEL_80, seed = 55)
        val search = Search(test.plan, threads = 2, nonceLimit = 300_000uL, progress = null)
        expectError<VaultError.SearchExhausted>("300,000 tries do not find a level 80 spend") { search.run() }
        assertEquals(300_000uL, search.triesMade)
        assertEquals(300_000uL, search.checkpoint.tries)
        assertEquals(0, Search.liveThreads)
        // A search runs once.
        try {
            search.run()
            fail("a search ran twice")
        } catch (expected: IllegalStateException) {
        }
    }

    /** A handler that throws does not leave the search running: the search ends and the error comes out. */
    @Test
    fun aProgressHandlerThatThrowsEndsTheSearch() {
        val test = Case.make(VaultLevel.LEVEL_80, seed = 56)
        try {
            test.vault.spend(test.funding, test.destination, 2_200uL) { throw IllegalStateException("the app's handler broke") }
            fail("the search went on")
        } catch (expected: IllegalStateException) {
            assertEquals("the app's handler broke", expected.message)
        }
        assertEquals(0, Search.liveThreads)
    }

    /** The answer does not depend on the number of threads, from one to more than the cores there are. */
    @Test
    fun anyNumberOfThreadsGivesTheSameSpend() {
        val fixture = SwiftSpend.all().first { it.level == VaultLevel.LEVEL_64 }
        for (threads in listOf(1, 2, 5, 16, 64)) {
            val spend = fixture.vault.spend(fixture.funding, fixture.destination, fixture.fee, fixture.options.copy(threads = threads))
            assertEquals("$threads threads", fixture.spend.toHex(), spend.rawTransactionHex)
        }
        assertEquals(0, Search.liveThreads)
    }
}
