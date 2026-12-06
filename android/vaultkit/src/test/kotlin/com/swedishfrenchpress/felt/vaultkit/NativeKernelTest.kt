package com.swedishfrenchpress.felt.vaultkit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import java.lang.management.ManagementFactory
import java.util.Locale
import java.util.Random

/**
 * The native kernel, the iPhone engine's C code through JNI, against the
 * Kotlin kernel and against the iPhone engine's spends. Skipped when the
 * library has not been built for this computer (native/build-host.sh).
 */
class NativeKernelTest {
    @Before
    fun requireTheLibrary() {
        Assume.assumeTrue(
            "SKIPPED: the native kernel is not built for this computer (run native/build-host.sh), or VAULTKIT_KERNEL=kotlin is set.",
            NativeKernel.isAvailable,
        )
    }

    private fun hits(kernel: SearchKernel, plan: SpendPlan, nonces: Int): List<Int> {
        val table = plan.kernelTable()
        val session = kernel.open(table)
        val jobs = plan.digestJobs(0u)
        val found = ArrayList<Int>()
        var offset = 0
        while (offset < nonces) {
            val hit = session.firstHit(jobs, SpendTransaction.FIRST_LOCKTIME.toInt() + offset, nonces - offset)
            if (hit < 0) break
            found.add(offset + hit)
            offset += hit + 1
        }
        session.close()
        table.wipe()
        return found
    }

    /** The 303 transactions the iPhone engine listed for forty vaults: the native kernel reports exactly those. */
    @Test
    fun theNativeKernelFindsTheIPhoneEnginesHits() {
        assertTrue(Vault.usesHardwareSha256)
        var found = 0
        for (vault in SwiftHitTest.all()) {
            val ours = hits(NativeKernel, vault.case.plan, vault.nonces)
            assertEquals("seed ${vault.seed}", vault.hits.map { it.int("nonce") }, ours)
            found += ours.size
        }
        assertEquals(303, found)
    }

    /**
     * The two kernels give the same answer for stretches of every length
     * that begin anywhere around a hit: the native one tries four at a time
     * and finishes a stretch one at a time, and a hit may lie in any lane.
     */
    @Test
    fun bothKernelsAgreeOnStretchesAroundEveryHit() {
        var compared = 0
        for (vault in SwiftHitTest.all().take(12)) {
            val plan = vault.case.plan
            val table = plan.kernelTable()
            val native = NativeKernel.open(table)
            val kotlin = KotlinKernel.open(table)
            val jobs = plan.digestJobs(0u)
            for (hit in vault.hits.map { it.int("nonce") }) {
                for (before in 0..9) {
                    if (hit < before) continue
                    for (count in 1..14) {
                        val first = SpendTransaction.FIRST_LOCKTIME.toInt() + hit - before
                        val expected = kotlin.firstHit(jobs, first, count)
                        assertEquals("seed ${vault.seed}, hit $hit, $before before it, $count tries", expected, native.firstHit(jobs, first, count))
                        assertEquals(if (count > before) before else -1, expected)
                        compared += 1
                    }
                }
            }
            native.close()
            kotlin.close()
            table.wipe()
        }
        assertTrue(compared > 5_000)
    }

    /** The same for stretches anywhere, at other sequence numbers, on requests of other shapes. */
    @Test
    fun bothKernelsAgreeOnStretchesAnywhere() {
        val random = Random(18)
        for (fixture in SwiftSpend.all()) {
            val plan = fixture.plan
            val table = plan.kernelTable()
            val native = NativeKernel.open(table)
            val kotlin = KotlinKernel.open(table)
            val spendAt = fixture.sequence and SpendTransaction.SEQUENCE_FLAG.inv()
            for (sequenceIndex in listOf(spendAt, 1u, 2_147_483_647u)) {
                val jobs = plan.digestJobs(sequenceIndex)
                repeat(6) {
                    val count = 1 + random.nextInt(4_000)
                    val first = SpendTransaction.FIRST_LOCKTIME.toInt() + random.nextInt(536_870_912 - count)
                    assertEquals(fixture.name, kotlin.firstHit(jobs, first, count), native.firstHit(jobs, first, count))
                }
            }
            // And at the spend itself.
            val jobs = plan.digestJobs(spendAt)
            assertEquals(fixture.name, 777, native.firstHit(jobs, (fixture.locktime - 777u).toInt(), 2_000))
            native.close()
            kotlin.close()
            table.wipe()
        }
    }

    /** Whole searches on the native kernel end on the iPhone engine's bytes: every level 64 and level 72 request. */
    @Test
    fun searchesOnTheNativeKernelGiveTheIPhoneEnginesSpends() {
        for (fixture in SwiftSpend.all().filter { it.level != VaultLevel.LEVEL_80 }) {
            for (threads in listOf(null, 3)) {
                val search = Search(fixture.plan, threads, kernel = NativeKernel, progress = null)
                val spend = search.run()
                assertEquals("${fixture.name}, ${threads ?: "all"} threads", fixture.spend.toHex(), spend.rawTransactionHex)
                assertEquals(fixture.tries, spend.tries)
            }
        }
    }

    /** And the same searches on the Kotlin kernel, named outright, whatever the default is. */
    @Test
    fun searchesOnTheKotlinKernelGiveTheSameSpends() {
        for (fixture in SwiftSpend.all().filter { it.tries <= 4_000_000uL }) {
            val spend = Search(fixture.plan, null, kernel = KotlinKernel, progress = null).run()
            assertEquals(fixture.name, fixture.spend.toHex(), spend.rawTransactionHex)
        }
    }

    /**
     * Level 80 in full, from the first nonce: 4.65 billion tries across nine
     * sequence numbers, ending on the iPhone engine's bytes. A few minutes
     * on every core; runs with VAULTKIT_SLOW=1.
     */
    @Test
    fun level80InFullGivesTheIPhoneEnginesSpend() {
        Assume.assumeTrue("SKIPPED: the level 80 search in full (4.65 billion tries, minutes on every core) runs only with VAULTKIT_SLOW=1.", System.getenv("VAULTKIT_SLOW") == "1")
        val fixture = SwiftSpend.all().single { it.level == VaultLevel.LEVEL_80 }
        val reports = SearchControlTest.Reports()
        val search = Search(fixture.plan, null, kernel = NativeKernel) { reports.add(it) }
        val spend = search.run()
        assertEquals(fixture.spend.toHex(), spend.rawTransactionHex)
        assertEquals(fixture.tries, spend.tries)
        assertEquals(fixture.sequence, spend.sequence)
        val last = reports.all.last()
        assertTrue(last.tries >= fixture.tries)
        println("level 80 in full on the native kernel: the iPhone engine's spend at try ${spend.tries}, in %.0f s at %.1f million tries a second, passing over ${search.rejectedCount} transactions that may not be published"
            .format(Locale.ROOT, last.elapsed, last.triesPerSecond / 1e6))
    }

    @Test
    fun speedOfTheNativeKernel() {
        Assume.assumeTrue("SKIPPED: speed measurements run only with VAULTKIT_SPEED=1.", System.getenv("VAULTKIT_SPEED") == "1")
        val plan = Case.make(VaultLevel.LEVEL_80, seed = 9).plan
        val table = plan.kernelTable()
        val session = NativeKernel.open(table)
        val jobs = plan.digestJobs(5u)
        val threads = ManagementFactory.getThreadMXBean()
        var best = 0.0
        repeat(5) {
            val start = threads.currentThreadCpuTime
            var first = SpendTransaction.FIRST_LOCKTIME.toInt()
            var left = 30_000_000
            while (left > 0) {
                val count = minOf(left, NativeKernel.batch)
                session.firstHit(jobs, first, count)
                first += count
                left -= count
            }
            best = maxOf(best, 30_000_000 / ((threads.currentThreadCpuTime - start) / 1e9))
        }
        session.close()
        table.wipe()
        println("SPEED one thread, native kernel: %.2f million tries a second by the thread's processor time".format(Locale.ROOT, best / 1e6))

        val cores = Runtime.getRuntime().availableProcessors()
        val search = Search(plan, threads = cores, kernel = NativeKernel, nonceLimit = cores.toULong() * 60_000_000uL, progress = null)
        val start = System.nanoTime()
        try {
            search.run()
        } catch (e: VaultError.SearchExhausted) {
            // The stretch held no spend.
        }
        val seconds = (System.nanoTime() - start) / 1e9
        println("SPEED $cores threads, native kernel: %.1f million tries a second (${search.triesMade} tries in %.2f s)".format(Locale.ROOT, search.triesMade.toDouble() / seconds / 1e6, seconds))
    }
}
