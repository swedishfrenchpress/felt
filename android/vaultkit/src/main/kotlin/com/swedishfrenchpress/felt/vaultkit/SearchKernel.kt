package com.swedishfrenchpress.felt.vaultkit

import java.math.BigInteger
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

// The search's inner loop, behind a small interface.
//
// A vault spend is found by trying transactions that differ only in their
// locktime. Each try needs up to ten BIP 143 signature digests of the same
// transaction, one for each place the script reads a digest. A kernel only
// hashes and compares; it knows nothing about transactions or keys.
// `SpendPlan` prepares its job, and `Search` decides every hit again from
// scratch (`SpendPlan.evaluate`) before anything is used.
//
// All 256-bit numbers here are four 64-bit limbs, least significant first.
// The layout is the one of the iPhone engine's C kernel (vaultsolver.h), so
// that the same C code can be put behind this interface through JNI.

/**
 * One signature digest with everything before the locktime already hashed.
 *
 * The preimage is cut at the start of the 64-byte block that holds the first
 * byte of the locktime. `mid` is the SHA-256 state up to that cut. `tail` is
 * the rest, padded as SHA-256 pads, as big-endian words, with the four
 * locktime bytes left zero. `lockOffset` is the byte offset of the locktime
 * inside the tail, 0 to 63.
 */
internal class DigestJob(
    val mid: IntArray,        // 8 words
    val tail: IntArray,       // 32 words
    val tailBlocks: Int,      // 1 or 2
    val lockOffset: Int,
) {
    init {
        require(mid.size == 8 && tail.size == 32 && (tailBlocks == 1 || tailBlocks == 2) && lockOffset in 0..63)
    }

    companion object {
        /**
         * The job of a signature preimage: its last eight bytes are the
         * locktime, which must be zero here, and the hash type.
         */
        fun of(preimage: ByteArray): DigestJob {
            require(preimage.size >= 8)
            val lockAt = preimage.size - 8
            require((0 until 4).all { preimage[lockAt + it].toInt() == 0 }) { "the locktime is filled in by the search" }
            val cut = (lockAt / 64) * 64

            val mid = Sha256Core.initial.copyOf()
            Sha256Core.blocks(mid, preimage, cut / 64)

            // The rest, padded as SHA-256 pads: a one bit, zeros, and the
            // whole length in bits as 64 bits, most significant byte first.
            val rest = preimage.size - cut
            var paddedSize = rest + 1
            while (paddedSize % 64 != 56) paddedSize++
            paddedSize += 8
            check(paddedSize == 64 || paddedSize == 128)
            val tail = ByteArray(paddedSize)
            System.arraycopy(preimage, cut, tail, 0, rest)
            tail[rest] = 0x80.toByte()
            val bits = preimage.size.toLong() * 8
            for (i in 0 until 8) tail[paddedSize - 8 + i] = (bits ushr (56 - 8 * i)).toByte()

            val words = IntArray(32)
            for (i in 0 until paddedSize / 4) {
                words[i] = (tail.u(4 * i) shl 24) or (tail.u(4 * i + 1) shl 16) or (tail.u(4 * i + 2) shl 8) or tail.u(4 * i + 3)
            }
            return DigestJob(mid, words, paddedSize / 64, lockAt - cut)
        }
    }
}

/**
 * What stays the same for one vault: the centres of the windows (each secret
 * scalar s and q - s, in ascending order), the distances each position
 * accepts, and a coarse filter for the first position, indexed by the top
 * `FILTER_BITS` bits of the distance value d: 0 where no window can hold d.
 *
 * It holds every secret scalar. `wipe` it when the search ends.
 */
internal class KernelTable(
    /** h. */
    val positions: Int,
    /** How many centres there are: twice the commitments. */
    val windows: Int,
    /** Four limbs for each centre. */
    val centres: LongArray,
    /** For each position, the smallest distance it accepts: four limbs. */
    val rangeLow: LongArray,
    /** For each position, the largest distance it accepts: four limbs. */
    val rangeHigh: LongArray,
    val filter: ByteArray,
) {
    init {
        require(centres.size == 4 * windows && rangeLow.size == 4 * positions && rangeHigh.size == 4 * positions)
        require(filter.size == FILTER_SIZE)
    }

    /** Overwrites the table with zeros. */
    fun wipe() {
        centres.fill(0)
        rangeLow.fill(0)
        rangeHigh.fill(0)
        filter.fill(0)
    }

    companion object {
        const val FILTER_BITS = 12
        const val FILTER_SIZE = 1 shl FILTER_BITS

        /** The four limbs of a number below 2^256, least significant first, written at `offset`. */
        fun putLimbs(value: BigInteger, into: LongArray, offset: Int) {
            val bytes = value.toBytes32()
            for (limb in 0 until 4) {
                var word = 0L
                for (i in 0 until 8) word = (word shl 8) or (bytes[8 * (3 - limb) + i].toLong() and 0xff)
                into[offset + limb] = word
            }
        }
    }
}

/**
 * A search kernel. `KotlinKernel` is the one that runs on any JVM. A native
 * one (the C files of the iPhone engine through JNI) is another object with
 * this interface; nothing else has to know.
 */
internal interface SearchKernel {
    /** For reports and tests. */
    val name: String

    /**
     * How many locktimes to hand over in one call. The search reports its
     * progress and looks whether it should stop between calls, so a call
     * should take a few hundredths of a second at the most.
     */
    val batch: Int

    /**
     * How many nonces a thread takes at a time: a power of two, a quarter of
     * a second of work or so. When a spend is found, the threads on earlier
     * pieces finish them first, so a piece should not take a slow core long.
     * The search's answer does not depend on it.
     */
    val piece: Int

    /**
     * Takes in what stays the same for one search. The session may keep the
     * table, which holds the vault's secret scalars, until it is closed.
     * Its `firstHit` is called from several threads at once.
     */
    fun open(table: KernelTable): Session

    interface Session {
        /**
         * Tries the locktimes first, first + 1, ... first + count - 1 in
         * that order and stops at the first one where every position has a
         * window. `jobs` holds positions + 1 digests of one transaction.
         * `first` is the locktime as an unsigned 32-bit number.
         *
         * Returns how far in that locktime lies, 0 until count - 1, or -1
         * when there is none. It must not miss one and must not skip ahead:
         * the search's answer is the first hit in order.
         */
        fun firstHit(jobs: Array<DigestJob>, first: Int, count: Int): Int

        /** Forgets the table. */
        fun close()
    }
}

/**
 * The kernel in plain Kotlin: SHA-256 from the cached midstates, one try at
 * a time, on 32-bit and 64-bit integers only. Correct on any JVM and on
 * Android without native code, and several times slower than a kernel that
 * uses the processor's SHA-256 instructions.
 *
 * For one locktime it hashes digest 0 and digest 1, turns the pair into the
 * distance value d = 2 (z1 - z0) mod q, and asks whether d falls in a window
 * of the first position. Almost every try ends there. The few that pass go on
 * to digest 2 and the second position, and so on: a try is dropped at the
 * first position that has no window.
 */
internal object KotlinKernel : SearchKernel {
    override val name: String = "Kotlin"
    override val batch: Int = 4096
    override val piece: Int = 32_768

    override fun open(table: KernelTable): SearchKernel.Session = object : SearchKernel.Session {
        override fun firstHit(jobs: Array<DigestJob>, first: Int, count: Int): Int = Run(table, jobs).firstHit(first, count)
        override fun close() {
            // The table belongs to the search, which wipes it. Nothing is kept here.
        }
    }

    /** SHA-256(SHA-256(preimage)) of every job for one locktime, as numbers: for tests. */
    fun digestsAt(jobs: Array<DigestJob>, locktime: Int): Array<LongArray> {
        val run = Run(null, jobs)
        return Array(jobs.size) { LongArray(4).also { out -> run.digestNumber(jobs[it], locktime, out) } }
    }

    /** d = 2 (zNext - zThis) mod q, the way the search computes it: for tests. */
    fun distanceValue(zNext: LongArray, zThis: LongArray): LongArray {
        val run = Run(null, emptyArray())
        run.distanceValue(zNext, zThis)
        return run.d.copyOf()
    }

    /** The window of the table that d lies in at a position, or -1, the way the search finds it: for tests. */
    fun findWindow(table: KernelTable, position: Int, d: LongArray): Int {
        val run = Run(table, emptyArray())
        System.arraycopy(d, 0, run.d, 0, 4)
        return run.findWindow(table, position)
    }

    /** The order of the secp256k1 group, least significant limb first. */
    private val q = longArrayOf(
        0xBFD25E8CD0364141uL.toLong(),
        0xBAAEDCE6AF48A03BuL.toLong(),
        0xFFFFFFFFFFFFFFFEuL.toLong(),
        0xFFFFFFFFFFFFFFFFuL.toLong(),
    )

    /** For a test: the limbs of q as this kernel holds them. */
    internal val orderLimbs: LongArray get() = q.copyOf()

    /** a < b, both taken as unsigned. */
    private fun below(a: Long, b: Long): Boolean = (a xor Long.MIN_VALUE) < (b xor Long.MIN_VALUE)

    /** a >= b for two numbers of four limbs, at offsets. */
    private fun atLeast(a: LongArray, aAt: Int, b: LongArray, bAt: Int): Boolean {
        for (i in 3 downTo 0) {
            val x = a[aAt + i]
            val y = b[bAt + i]
            if (x != y) return below(y, x)
        }
        return true
    }

    /** r = a - b on four limbs; returns true when it borrowed. r may be a or b. */
    private fun subtract(r: LongArray, a: LongArray, aAt: Int, b: LongArray, bAt: Int): Boolean {
        var borrow = false
        for (i in 0 until 4) {
            val x = a[aAt + i]
            val y = b[bAt + i]
            val t = x - y
            val borrowed = below(x, y) || (borrow && t == 0L)
            r[i] = if (borrow) t - 1 else t
            borrow = borrowed
        }
        return borrow
    }

    /** r = r + b on four limbs, dropping the carry out. */
    private fun addInPlace(r: LongArray, b: LongArray) {
        var carry = false
        for (i in 0 until 4) {
            val x = r[i]
            val t = x + b[i]
            val carried = below(t, x) || (carry && t == -1L)
            r[i] = if (carry) t + 1 else t
            carry = carried
        }
    }

    /** The work of one call, with its own scratch memory. Used by one thread. */
    private class Run(private val table: KernelTable?, private val jobs: Array<DigestJob>) {
        private val w = IntArray(64)
        private val state = IntArray(8)
        private val z0 = LongArray(4)
        private val z1 = LongArray(4)
        private val previous = LongArray(4)
        private val next = LongArray(4)
        val d = LongArray(4)
        private val a = LongArray(4)
        private val b = LongArray(4)
        private val distance = LongArray(4)

        /** SHA-256(SHA-256(preimage)) for the preimage with this locktime, as a number. */
        fun digestNumber(job: DigestJob, locktime: Int, out: LongArray) {
            val w = w
            val state = state
            val tail = job.tail

            System.arraycopy(job.mid, 0, state, 0, 8)
            System.arraycopy(tail, 0, w, 0, 16)
            // The locktime is serialized least significant byte first.
            for (k in 0 until 4) {
                val position = job.lockOffset + k
                if (position < 64) {
                    w[position ushr 2] = w[position ushr 2] or (((locktime ushr (8 * k)) and 0xff) shl (24 - 8 * (position and 3)))
                }
            }
            Sha256Core.compress(state, w)
            if (job.tailBlocks == 2) {
                System.arraycopy(tail, 16, w, 0, 16)
                // A locktime that begins in the last bytes of the first block ends in the second.
                for (k in 0 until 4) {
                    val position = job.lockOffset + k
                    if (position >= 64) {
                        val word = (position - 64) ushr 2
                        w[word] = w[word] or (((locktime ushr (8 * k)) and 0xff) shl (24 - 8 * (position and 3)))
                    }
                }
                Sha256Core.compress(state, w)
            }

            // The second hash: one block holding the 32-byte first hash and its padding.
            System.arraycopy(state, 0, w, 0, 8)
            w[8] = 0x80000000.toInt()
            for (k in 9 until 15) w[k] = 0
            w[15] = 256
            System.arraycopy(Sha256Core.initial, 0, state, 0, 8)
            Sha256Core.compress(state, w)

            // A hash of 32 bytes as a number: the first byte is the most significant.
            out[3] = (state[0].toLong() shl 32) or (state[1].toLong() and 0xffffffffL)
            out[2] = (state[2].toLong() shl 32) or (state[3].toLong() and 0xffffffffL)
            out[1] = (state[4].toLong() shl 32) or (state[5].toLong() and 0xffffffffL)
            out[0] = (state[6].toLong() shl 32) or (state[7].toLong() and 0xffffffffL)
        }

        /**
         * d = 2 (zNext - zThis) mod q for two digests taken as numbers below 2^256.
         * This is (z0 - z1) / kappa of the paper with kappa = 1/2, z1 the digest in
         * front of the position's OP_CODESEPARATOR and z0 the one behind it.
         */
        fun distanceValue(zNext: LongArray, zThis: LongArray) {
            val a = a
            val b = b
            val d = d
            // A digest is below 2^256 < 2q, so one subtraction reduces it.
            if (atLeast(zNext, 0, q, 0)) subtract(a, zNext, 0, q, 0) else System.arraycopy(zNext, 0, a, 0, 4)
            if (atLeast(zThis, 0, q, 0)) subtract(b, zThis, 0, q, 0) else System.arraycopy(zThis, 0, b, 0, 4)

            if (subtract(d, a, 0, b, 0)) addInPlace(d, q)

            val top = d[3] ushr 63
            d[3] = (d[3] shl 1) or (d[2] ushr 63)
            d[2] = (d[2] shl 1) or (d[1] ushr 63)
            d[1] = (d[1] shl 1) or (d[0] ushr 63)
            d[0] = d[0] shl 1
            if (top != 0L || atLeast(d, 0, q, 0)) subtract(d, d, 0, q, 0)
        }

        /**
         * The index of the window d lies in at a position's range of distances, or -1.
         * The centres are sorted, so d can only be in the window of the nearest centre
         * above it or the nearest below it.
         */
        fun findWindow(table: KernelTable, position: Int): Int {
            val centres = table.centres
            val d = d
            var lo = 0
            var hi = table.windows
            while (lo < hi) {
                val mid = lo + (hi - lo) / 2
                if (atLeast(centres, 4 * mid, d, 0)) hi = mid else lo = mid + 1
            }
            // centres[lo] is the first centre >= d.
            val distance = distance
            if (lo < table.windows) {
                subtract(distance, centres, 4 * lo, d, 0)
                if (atLeast(distance, 0, table.rangeLow, 4 * position) && atLeast(table.rangeHigh, 4 * position, distance, 0)) return lo
            }
            if (lo > 0) {
                subtract(distance, d, 0, centres, 4 * (lo - 1))
                if (atLeast(distance, 0, table.rangeLow, 4 * position) && atLeast(table.rangeHigh, 4 * position, distance, 0)) return lo - 1
            }
            return -1
        }

        /**
         * The positions after the first, for a locktime whose first position
         * has a window. z1 is its digest 1. True when every position has a window.
         */
        private fun finishTry(table: KernelTable, locktime: Int): Boolean {
            System.arraycopy(z1, 0, previous, 0, 4)
            for (p in 1 until table.positions) {
                digestNumber(jobs[p + 1], locktime, next)
                distanceValue(next, previous)
                if (findWindow(table, p) < 0) return false
                System.arraycopy(next, 0, previous, 0, 4)
            }
            return true
        }

        fun firstHit(first: Int, count: Int): Int {
            val table = table ?: throw IllegalStateException("no table")
            require(jobs.size == table.positions + 1)
            val filter = table.filter
            val shift = 64 - KernelTable.FILTER_BITS
            val job0 = jobs[0]
            val job1 = jobs[1]
            for (n in 0 until count) {
                val locktime = first + n
                digestNumber(job0, locktime, z0)
                digestNumber(job1, locktime, z1)
                // The first position's test.
                distanceValue(z1, z0)
                if (filter[(d[3] ushr shift).toInt()].toInt() == 0) continue
                if (findWindow(table, 0) < 0) continue
                if (finishTry(table, locktime)) return n
            }
            return -1
        }
    }
}

/**
 * The iPhone engine's C kernel (ios/VaultKit/Sources/CVaultSolver) through
 * JNI: SHA-256 with the processor's own instructions, four tries side by
 * side. About fourteen times faster than `KotlinKernel` on the same core.
 *
 * It is there when `libvaultkit` has been built and packed with the app
 * (native/CMakeLists.txt) and the processor has the SHA-256 instructions.
 * When either is missing the search uses `KotlinKernel`, and nothing else
 * changes: both report the same hits, and every hit is decided in Kotlin.
 */
internal object NativeKernel : SearchKernel {
    override val name: String = "native"

    /** A few thousandths of a second on a fast core, a few hundredths on a slow one. */
    override val batch: Int = 32_768

    /** The iPhone engine's piece: 2^18. */
    override val piece: Int = 262_144

    private val loaded: Boolean by lazy {
        try {
            // The tests name the library they built for the computer; an app packs it and loads it by name.
            val path = System.getProperty("vaultkit.native.library")
            if (path.isNullOrEmpty()) System.loadLibrary("vaultkit") else System.load(path)
            true
        } catch (e: UnsatisfiedLinkError) {
            false
        } catch (e: SecurityException) {
            false
        }
    }

    /** True when the library is loaded and the processor has the SHA-256 instructions. */
    val isAvailable: Boolean by lazy {
        try {
            loaded && nativeHardware() == 1
        } catch (e: UnsatisfiedLinkError) {
            false
        }
    }

    override fun open(table: KernelTable): SearchKernel.Session {
        check(isAvailable) { "the native kernel is not there" }
        val handle = nativeOpen(table.positions, table.windows, table.centres, table.rangeLow, table.rangeHigh, table.filter)
        check(handle != 0L) { "the native kernel did not take the table" }
        return NativeSession(handle)
    }

    /** The C kernel's copy of the table, which is given back, overwritten, when the session is closed. */
    private class NativeSession(private var handle: Long) : SearchKernel.Session {
        // Searching threads share the lock; closing waits for them, so the table is never used after it is given back.
        private val lock = ReentrantReadWriteLock()

        override fun firstHit(jobs: Array<DigestJob>, first: Int, count: Int): Int {
            val mids = IntArray(8 * jobs.size)
            val tails = IntArray(32 * jobs.size)
            val tailBlocks = IntArray(jobs.size)
            val lockOffsets = IntArray(jobs.size)
            for ((i, job) in jobs.withIndex()) {
                System.arraycopy(job.mid, 0, mids, 8 * i, 8)
                System.arraycopy(job.tail, 0, tails, 32 * i, 32)
                tailBlocks[i] = job.tailBlocks
                lockOffsets[i] = job.lockOffset
            }
            val hit = lock.read {
                check(handle != 0L) { "the session is closed" }
                nativeFirstHit(handle, mids, tails, tailBlocks, lockOffsets, first, count)
            }
            check(hit >= -1) { "the native kernel did not take the digests" }
            return hit
        }

        override fun close() {
            lock.write {
                if (handle != 0L) nativeClose(handle)
                handle = 0L
            }
        }
    }

    @JvmStatic private external fun nativeHardware(): Int

    @JvmStatic private external fun nativeOpen(
        positions: Int, windows: Int, centres: LongArray, rangeLow: LongArray, rangeHigh: LongArray, filter: ByteArray,
    ): Long

    @JvmStatic private external fun nativeFirstHit(
        handle: Long, mids: IntArray, tails: IntArray, tailBlocks: IntArray, lockOffsets: IntArray, first: Int, count: Int,
    ): Int

    @JvmStatic private external fun nativeClose(handle: Long)
}

/** The kernels this build has. */
internal object Kernels {
    /**
     * The system property that keeps the search on the Kotlin kernel when it
     * is set to `kotlin`, native kernel or not: for measuring the two against
     * each other on a device, and for testing the Kotlin kernel there. Both
     * kernels find the same spend, so it changes the speed and nothing else.
     */
    const val PROPERTY = "vaultkit.kernel"

    private val kotlinAsked: Boolean
        get() = try {
            System.getProperty(PROPERTY) == "kotlin"
        } catch (e: SecurityException) {
            false
        }

    /** The fastest kernel there is here: the native one when it is packed and the processor can run it. */
    val best: SearchKernel get() = if (!kotlinAsked && NativeKernel.isAvailable) NativeKernel else KotlinKernel
}
