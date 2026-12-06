package com.swedishfrenchpress.felt.vaultkit

import org.junit.Assume
import org.junit.Test
import java.lang.management.ManagementFactory
import java.util.Locale

/**
 * Measures the search on this machine. Not a test of correctness: it runs
 * only when VAULTKIT_SPEED=1, and prints tries a second.
 *
 *     VAULTKIT_SPEED=1 ./gradlew test --tests '*SpeedTest'
 */
class SpeedTest {
    private fun requireOptIn() {
        Assume.assumeTrue("SKIPPED: speed measurements run only with VAULTKIT_SPEED=1.", System.getenv("VAULTKIT_SPEED") == "1")
    }

    private fun million(rate: Double): String = String.format(Locale.ROOT, "%.3f", rate / 1e6)

    /**
     * Tries a second of one thread running the kernel, by the clock and by
     * the thread's own processor time. The two differ when the machine is
     * busy with other work; the processor time is what a core does.
     */
    @Test
    fun oneThread() {
        requireOptIn()
        val plan = Case.make(VaultLevel.LEVEL_80, seed = 9).plan
        val table = plan.kernelTable()
        val session = KotlinKernel.open(table)
        val jobs = plan.digestJobs(5u)
        val threads = ManagementFactory.getThreadMXBean()

        fun run(tries: Int): Pair<Double, Double> {
            val wallStart = System.nanoTime()
            val cpuStart = threads.currentThreadCpuTime
            var first = SpendTransaction.FIRST_LOCKTIME.toInt()
            var left = tries
            while (left > 0) {
                val count = minOf(left, KotlinKernel.batch)
                session.firstHit(jobs, first, count)
                first += count
                left -= count
            }
            val wall = (System.nanoTime() - wallStart) / 1e9
            val cpu = (threads.currentThreadCpuTime - cpuStart) / 1e9
            return Pair(tries / wall, tries / cpu)
        }

        run(400_000)   // lets the JVM compile the loop
        val runs = (0 until 5).map { run(1_500_000) }
        println("SPEED one thread, Kotlin kernel: ${million(runs.maxOf { it.first })} million tries a second by the clock, ${million(runs.maxOf { it.second })} by the thread's processor time (best of five runs of 1.5 million)")
        session.close()
        table.wipe()
    }

    @Test
    fun everyCore() {
        requireOptIn()
        val plan = Case.make(VaultLevel.LEVEL_80, seed = 9).plan
        val cores = Runtime.getRuntime().availableProcessors()
        Search(plan, threads = cores, nonceLimit = cores.toULong() * 600_000uL, progress = null).let {
            try { it.run() } catch (e: VaultError.SearchExhausted) { }   // lets the JVM compile the loop
        }
        for (threads in listOf(1, 2, 4, 8, cores).distinct().filter { it <= cores }) {
            // A fixed stretch of nonces. If a spend turns up inside it the stretch ends early; the rate still holds.
            val search = Search(plan, threads = threads, nonceLimit = threads.toULong() * 4_000_000uL, progress = null)
            val start = System.nanoTime()
            try {
                search.run()
            } catch (e: VaultError.SearchExhausted) {
                // The stretch held no spend, as expected at level 80.
            }
            val seconds = (System.nanoTime() - start) / 1e9
            println("SPEED $threads threads: ${million(search.triesMade.toDouble() / seconds)} million tries a second (${search.triesMade} tries in ${String.format(Locale.ROOT, "%.2f", seconds)} s)")
        }
    }
}
