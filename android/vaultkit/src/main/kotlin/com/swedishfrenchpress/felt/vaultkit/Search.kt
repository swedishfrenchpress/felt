package com.swedishfrenchpress.felt.vaultkit

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Runs the search for one spend on every core, and stops it cleanly.
 *
 * The nonces are cut into pieces. Threads take pieces in order from a
 * shared counter. When a thread finds a spend, no piece after that one is
 * started, and the pieces before it run to their end, since one of them may
 * hold an earlier spend. The earliest spend wins, so the answer does not
 * depend on how many threads ran, how they were scheduled or how large a
 * piece is, and it is the answer the iPhone engine gives.
 *
 * Every hit the kernel reports is decided again from scratch
 * (`SpendPlan.evaluate`). Nothing the kernel says is used in the transaction.
 */
internal class Search(
    private val plan: SpendPlan,
    threads: Int?,
    private val kernel: SearchKernel = Kernels.best,
    /** Where the search gives up. Tests lower it. */
    nonceLimit: ULong = SpendPlan.NONCE_COUNT,
    /** A checkpoint of this same request; any other is ignored. */
    resumeFrom: VaultSearchCheckpoint? = null,
    /** Only count tries: hits are passed over and the search runs until it is cancelled. */
    private val measuring: Boolean = false,
    private val progress: ((VaultSearchProgress) -> Unit)?,
) {
    private val threadCount = maxOf(1, threads ?: Runtime.getRuntime().availableProcessors())

    /**
     * Nonces in one piece: the step in which a checkpoint moves, and the most
     * a slow core still has to finish after a fast one has found the spend.
     */
    private val pieceSize: ULong = kernel.piece.toULong().also {
        // A piece must never cross into the next sequence number.
        require(it > 0uL && SpendTransaction.LOCKTIME_COUNT.toULong() % it == 0uL) { "a piece divides the locktimes of a sequence number" }
    }
    private val nonceLimit: ULong = minOf(nonceLimit, SpendPlan.NONCE_COUNT)
    private val request = plan.requestFingerprint
    private val firstPiece: ULong =
        if (resumeFrom != null && resumeFrom.request.contentEquals(request) && resumeFrom.tries < this.nonceLimit) {
            resumeFrom.tries / pieceSize
        } else {
            0uL
        }
    private val started = System.nanoTime()
    private val done = CountDownLatch(threadCount)

    private val lock = ReentrantLock()

    // Everything below is read and written under `lock`.
    private var nextPiece: ULong = firstPiece

    /** The pieces threads are working on now. Every piece before the lowest of them is done. */
    private val inFlight = HashSet<ULong>()
    private var ended: Double? = null
    private var bestNonce: ULong? = null
    private var bestSpend: VaultSpend? = null
    private var failure: Throwable? = null
    private var cancelled = false
    private var tries: ULong = 0uL
    private var rejected = 0
    private var lastReport = 0.0
    /** Pieces each thread has gone through in vain, by thread number. */
    private val piecesDone = IntArray(threadCount)
    /** The thread whose spend is kept, once there is one. */
    private var winner: Int? = null
    private var hasRun = false

    private val reportLock = ReentrantLock()

    private fun secondsSinceStart(): Double = (System.nanoTime() - started) / 1e9

    /**
     * Searches until a spend is found, the search is cancelled, or the nonces
     * run out. Returns only after every search thread has finished.
     *
     * Interrupting the calling thread cancels the search; the call then
     * throws InterruptedException, as it does after `cancel`.
     */
    fun run(): VaultSpend {
        lock.withLock {
            check(!hasRun) { "a search runs once" }
            hasRun = true
        }
        val table = plan.kernelTable()
        var session: SearchKernel.Session? = null
        var interrupted = false
        try {
            val opened = kernel.open(table)
            session = opened
            var startedThreads = 0
            try {
                for (number in 0 until threadCount) {
                    val thread = Thread({
                        try {
                            work(opened, number)
                        } catch (error: Throwable) {
                            fail(error)
                        } finally {
                            liveCount.decrementAndGet()
                            done.countDown()
                        }
                    }, "VaultKit search $number")
                    thread.isDaemon = true
                    liveCount.incrementAndGet()
                    try {
                        thread.start()
                    } catch (error: Throwable) {
                        liveCount.decrementAndGet()
                        throw error
                    }
                    startedThreads += 1
                }
            } catch (error: Throwable) {
                // A thread could not be started. Stop the ones that were, and let the error out.
                fail(error)
                repeat(threadCount - startedThreads) { done.countDown() }
            }
            // Wait for every thread, also when this one is interrupted meanwhile.
            while (true) {
                try {
                    done.await()
                    break
                } catch (e: InterruptedException) {
                    interrupted = true
                    cancel()
                }
            }
        } finally {
            session?.close()
            // The table holds every secret scalar.
            table.wipe()
        }

        val (spend, final) = lock.withLock {
            val now = secondsSinceStart()
            ended = now
            if (cancelled || interrupted) throw InterruptedException("the search was cancelled")
            failure?.let { throw it }
            val found = bestSpend ?: throw VaultError.SearchExhausted()
            Pair(found, progressLocked(now))
        }
        if (progress != null) reportLock.withLock { progress.invoke(final) }
        return spend
    }

    fun cancel() {
        lock.withLock { cancelled = true }
    }

    /** The next piece to search, or null when this thread should stop. */
    private fun claim(): ULong? = lock.withLock {
        if (cancelled || failure != null) return null
        val first = nextPiece * pieceSize
        if (first >= nonceLimit) return null
        bestNonce?.let { if (first > it) return null }
        nextPiece += 1uL
        inFlight.add(nextPiece - 1uL)
        nextPiece - 1uL
    }

    /** A thread has gone through a whole piece and found no spend in it. */
    private fun complete(piece: ULong, thread: Int) {
        lock.withLock {
            inFlight.remove(piece)
            piecesDone[thread] += 1
        }
    }

    /**
     * True when the thread working on the piece that starts at `firstNonce`
     * should leave it: the search was cancelled or has failed, or a spend was
     * found in front of this piece, so nothing in it can be the answer.
     */
    private fun shouldLeave(firstNonce: ULong): Boolean = lock.withLock {
        if (cancelled || failure != null) return true
        val best = bestNonce
        best != null && firstNonce > best
    }

    /**
     * Call with `lock` held. Everything before the lowest piece still being
     * worked on has been tried in vain.
     */
    private fun checkpointLocked(): VaultSearchCheckpoint {
        val piece = inFlight.minOrNull() ?: nextPiece
        return VaultSearchCheckpoint(minOf(piece * pieceSize, nonceLimit), request)
    }

    private fun progressLocked(now: Double): VaultSearchProgress =
        VaultSearchProgress(
            tries = tries,
            expectedTries = plan.vault.level.expectedTries,
            elapsed = now,
            resumedFrom = firstPiece * pieceSize,
            checkpoint = checkpointLocked(),
            piecesByThread = piecesDone.toList(),
            foundBy = winner,
            pieceSize = pieceSize,
        )

    private fun work(session: SearchKernel.Session, thread: Int) {
        val perSequence = SpendTransaction.LOCKTIME_COUNT.toULong()
        var jobsFor: ULong? = null
        var jobs: Array<DigestJob> = emptyArray()

        while (true) {
            val piece = claim() ?: return
            val firstNonce = piece * pieceSize
            val sequenceIndex = firstNonce / perSequence
            if (jobsFor != sequenceIndex) {
                jobs = plan.digestJobs(sequenceIndex.toUInt())
                jobsFor = sequenceIndex
            }
            // A piece never crosses into the next sequence number: the locktimes of one are a multiple of the piece.
            var offset = (firstNonce % perSequence).toUInt()
            var remaining = minOf(pieceSize, nonceLimit - firstNonce).toUInt()
            var inVain = true

            while (remaining > 0u) {
                if (shouldLeave(firstNonce)) {
                    inVain = false
                    break
                }
                val count = minOf(remaining, kernel.batch.toUInt())
                val firstLocktime = SpendTransaction.FIRST_LOCKTIME + offset
                val hit = session.firstHit(jobs, firstLocktime.toInt(), count.toInt())
                if (hit < 0) {
                    add(count.toULong())
                    offset += count
                    remaining -= count
                    continue
                }
                check(hit < count.toInt()) { "the search kernel reported a hit outside the stretch it was given" }
                val tried = hit.toUInt() + 1u
                add(tried.toULong())
                if (!measuring) {
                    val outcome = plan.evaluate(sequenceIndex.toUInt(), firstLocktime + hit.toUInt())
                    when (outcome) {
                        is SpendPlan.Outcome.Spend -> {
                            offer(outcome.spend, thread)
                            inVain = false
                            break
                        }
                        is SpendPlan.Outcome.Rejected -> {
                            if (outcome.why is SpendPlan.Rejection.NoOpening) {
                                throw VaultError.CheckFailed("the search kernel reported a transaction that has no opening at some position")
                            }
                            // A real hit that may not be published. Go on behind it.
                            lock.withLock { rejected += 1 }
                        }
                    }
                }
                offset += tried
                remaining -= tried
            }
            if (inVain) complete(piece, thread)
        }
    }

    private fun add(count: ULong) {
        var report: VaultSearchProgress? = null
        lock.withLock {
            tries += count
            val now = secondsSinceStart()
            if (progress != null && now - lastReport >= 0.1) {
                lastReport = now
                report = progressLocked(now)
            }
        }
        // One report at a time and in order; a thread that finds the handler busy skips its report.
        val toSend = report
        if (toSend != null && progress != null && reportLock.tryLock()) {
            try {
                progress.invoke(toSend)
            } finally {
                reportLock.unlock()
            }
        }
    }

    private fun offer(spend: VaultSpend, thread: Int) {
        val nonce = spend.tries - 1uL
        lock.withLock {
            val best = bestNonce
            if (best == null || nonce < best) {
                bestNonce = nonce
                bestSpend = spend
                winner = thread
            }
        }
    }

    private fun fail(error: Throwable) {
        lock.withLock { if (failure == null) failure = error }
    }

    /** Hits that were real but not published, for tests and measurements. */
    val rejectedCount: Int get() = lock.withLock { rejected }

    /** Tries made on all threads, for tests and measurements. */
    val triesMade: ULong get() = lock.withLock { tries }

    /** Seconds from the start to the end of the last thread, or to now while it runs. */
    val secondsRun: Double get() = lock.withLock { ended ?: secondsSinceStart() }

    /** Where this search could be taken up again. */
    val checkpoint: VaultSearchCheckpoint get() = lock.withLock { checkpointLocked() }

    companion object {
        private val liveCount = AtomicInteger(0)

        /**
         * How many search threads are alive in the whole process. Zero whenever
         * no search is running; a test checks that after a cancellation.
         */
        val liveThreads: Int get() = liveCount.get()
    }
}
