package com.swedishfrenchpress.felt.vaultkit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.util.Random

/**
 * The search kernel against the plain code: its digests, its arithmetic on
 * limbs, its windows, and what it finds.
 */
class KernelTest {
    /**
     * The system property keeps the search on the Kotlin kernel, whatever
     * else this computer has, and only while it says `kotlin`. With it the
     * same request still gives the same spend.
     */
    @Test
    fun thePropertyKeepsTheSearchOnTheKotlinKernel() {
        val before = System.getProperty(Kernels.PROPERTY)
        try {
            System.setProperty(Kernels.PROPERTY, "kotlin")
            assertTrue(Kernels.best === KotlinKernel)
            assertTrue(!Vault.usesHardwareSha256)
            val fixture = SwiftSpend.all().first { it.level == VaultLevel.LEVEL_64 }
            val spend = fixture.vault.spend(fixture.funding, fixture.destination, fixture.fee, fixture.options)
            assertEquals(fixture.spend.toHex(), spend.rawTransactionHex)

            System.setProperty(Kernels.PROPERTY, "native")
            assertEquals(NativeKernel.isAvailable, Kernels.best === NativeKernel)
            System.clearProperty(Kernels.PROPERTY)
            assertEquals(NativeKernel.isAvailable, Kernels.best === NativeKernel)
            assertEquals(NativeKernel.isAvailable, Vault.usesHardwareSha256)
        } finally {
            if (before == null) System.clearProperty(Kernels.PROPERTY) else System.setProperty(Kernels.PROPERTY, before)
        }
    }

    @Test
    fun theKernelHoldsTheGroupOrder() {
        assertEquals(Scalar.order, fromLimbs(KotlinKernel.orderLimbs))
        val limbs = LongArray(8)
        KernelTable.putLimbs(Scalar.order, limbs, 4)
        assertEquals(Scalar.order, fromLimbs(limbs, 4))
        assertEquals(BigInteger.ZERO, fromLimbs(limbs, 0))
    }

    /** The kernel's digests are the reference's digests, at awkward locktimes too. */
    @Test
    fun kernelDigestsMatchTheReference() {
        var twoBlocks = 0
        for (level in VaultLevel.entries) {
            val test = Case.make(level, seed = 3)
            for (sequenceIndex in listOf(0u, 1u, 77_777u, 2_147_483_647u)) {
                val jobs = test.plan.digestJobs(sequenceIndex)
                assertEquals(10, jobs.size)
                twoBlocks += jobs.count { it.tailBlocks == 2 }
                for (locktime in listOf(500_000_000u, 500_000_001u, 500_000_255u, 500_000_256u, 873_553_473u, 1_036_870_911u)) {
                    val expected = test.plan.digests(sequenceIndex, locktime).map { unsigned(it) }
                    val ours = KotlinKernel.digestsAt(jobs, locktime.toInt()).map { fromLimbs(it) }
                    assertEquals("level ${level.bits}, sequence $sequenceIndex, locktime $locktime", expected, ours)
                }
            }
        }
        // The ten digests lie differently in their blocks, and some have a second block.
        assertTrue(twoBlocks > 0)
    }

    /**
     * The lock's own digests never have their locktime run from one block
     * into the next. Made-up preimages of every length do, at every place a
     * locktime can lie in a block: the kernel's hash is the platform's for all of them.
     */
    @Test
    fun kernelDigestsMatchThePlatformsForEveryLength() {
        val random = Random(64)
        val offsets = HashSet<Int>()
        var crossing = 0
        var twoBlocks = 0
        for (size in 8..400) {
            val preimage = ByteArray(size).also { random.nextBytes(it) }
            for (i in 0 until 4) preimage[size - 8 + i] = 0
            val job = DigestJob.of(preimage)
            offsets.add(job.lockOffset)
            if (job.lockOffset > 60) crossing += 1
            if (job.tailBlocks == 2) twoBlocks += 1
            for (locktime in listOf(0x01020304, 500_000_000, 1_036_870_911, -1, 0)) {
                val whole = preimage.copyOf()
                for (i in 0 until 4) whole[size - 8 + i] = (locktime ushr (8 * i)).toByte()
                val ours = fromLimbs(KotlinKernel.digestsAt(arrayOf(job), locktime)[0])
                assertEquals("a preimage of $size bytes, locktime $locktime", unsigned(Hash.sha256d(whole)), ours)
            }
        }
        assertEquals((0..63).toSet(), offsets)
        assertTrue(crossing > 10)
        assertTrue(twoBlocks > 50)
    }

    /** The same for requests of other shapes: every kind of destination moves the digests' last blocks. */
    @Test
    fun kernelDigestsMatchTheReferenceForEveryFixture() {
        for (fixture in SwiftSpend.all()) {
            val sequenceIndex = fixture.sequence and SpendTransaction.SEQUENCE_FLAG.inv()
            val jobs = fixture.plan.digestJobs(sequenceIndex)
            for (locktime in listOf(fixture.locktime, fixture.locktime + 1u, SpendTransaction.FIRST_LOCKTIME)) {
                val expected = fixture.plan.digests(sequenceIndex, locktime).map { unsigned(it) }
                assertEquals(fixture.name, expected, KotlinKernel.digestsAt(jobs, locktime.toInt()).map { fromLimbs(it) })
            }
            // And at the spend's own locktime the kernel reports a hit, there and not before.
            val table = fixture.plan.kernelTable()
            val session = KotlinKernel.open(table)
            assertEquals(fixture.name, 100, session.firstHit(jobs, (fixture.locktime - 100u).toInt(), 300))
            session.close()
            table.wipe()
        }
    }

    private fun limbsOf(value: BigInteger): LongArray = LongArray(4).also { KernelTable.putLimbs(value, it, 0) }

    /** d = 2 (zNext - zThis) mod q on limbs is the same number as with plain arithmetic. */
    @Test
    fun distanceValueMatchesThePlainArithmetic() {
        val q = Scalar.order
        val all = powerOfTwo(255) * BigInteger.TWO - BigInteger.ONE     // 2^256 - 1
        val special = listOf(
            BigInteger.ZERO, BigInteger.ONE, BigInteger.TWO, q - BigInteger.ONE, q, q + BigInteger.ONE, all, all - BigInteger.ONE,
            Scalar.half, Scalar.half + BigInteger.ONE, Scalar.half - BigInteger.ONE, powerOfTwo(64), powerOfTwo(64) - BigInteger.ONE,
            powerOfTwo(128), powerOfTwo(128) - BigInteger.ONE, powerOfTwo(192), powerOfTwo(192) - BigInteger.ONE, powerOfTwo(255),
        )
        val random = Random(72)
        val values = special + List(400) { BigInteger(256, random) } +
            // Numbers whose limbs are all zeros or all ones in places: where a carry or a borrow runs far.
            List(200) {
                var value = BigInteger.ZERO
                for (limb in 0 until 4) {
                    val part = when (random.nextInt(4)) {
                        0 -> BigInteger.ZERO
                        1 -> powerOfTwo(64) - BigInteger.ONE
                        2 -> BigInteger.ONE
                        else -> BigInteger(64, random)
                    }
                    value = value.shiftLeft(64).or(part)
                }
                value
            }
        var checked = 0
        for (a in values) {
            for (b in special + values.shuffled(random).take(12)) {
                val difference = Scalar.subtract(Scalar.reduce(a), Scalar.reduce(b))
                val expected = Scalar.add(difference, difference)
                assertEquals("zNext ${a.toHex64()}, zThis ${b.toHex64()}", expected, fromLimbs(KotlinKernel.distanceValue(limbsOf(a), limbsOf(b))))
                checked += 1
            }
        }
        assertTrue(checked > 15_000)
    }

    /**
     * The kernel's windows are the reference's openings: for values of d at
     * and around the edges of every window of every position, and for
     * values anywhere, the kernel finds a window exactly when an entry
     * fits, and it is that entry's.
     */
    @Test
    fun windowsMatchTheReference() {
        val random = Random(79)
        for (level in VaultLevel.entries) {
            val plan = Case.make(level, seed = 6).plan
            val vault = plan.vault
            val table = plan.kernelTable()
            val centres = plan.centres
            assertEquals(158, centres.size)
            assertEquals(centres, (0 until 158).map { fromLimbs(table.centres, 4 * it) })

            /** The entry that fits d at a position by the plain rule, as `SpendPlan.fit` decides it. */
            fun reference(position: Int, d: BigInteger): SpendPlan.Fit? {
                val range = plan.ranges[position]
                for ((entry, s) in vault.scalars.withIndex()) {
                    val near = Scalar.magnitude(Scalar.subtract(d, s))
                    if (near in range) return SpendPlan.Fit(entry, -1, near)
                    val far = Scalar.magnitude(Scalar.add(d, s))
                    if (far in range) return SpendPlan.Fit(entry, 1, far)
                }
                return null
            }

            var inside = 0
            var outside = 0
            for (position in listOf(0, 1, 8)) {
                val range = plan.ranges[position]
                val candidates = ArrayList<BigInteger>()
                for (centre in centres.shuffled(random).take(40)) {
                    for (distance in listOf(
                        range.start, range.start - BigInteger.ONE, range.start + BigInteger.ONE,
                        range.endInclusive, range.endInclusive - BigInteger.ONE, range.endInclusive + BigInteger.ONE,
                        BigInteger.ZERO, BigInteger.ONE, BigInteger(range.endInclusive.bitLength() - 1, random),
                    )) {
                        candidates.add(centre + distance)
                        candidates.add(centre - distance)
                    }
                }
                repeat(300) { candidates.add(BigInteger(256, random).mod(Scalar.order)) }
                candidates.addAll(listOf(BigInteger.ZERO, BigInteger.ONE, Scalar.order - BigInteger.ONE, Scalar.half, Scalar.half + BigInteger.ONE))

                for (d in candidates.filter { it.signum() >= 0 && it < Scalar.order }) {
                    val expected = reference(position, d)
                    val window = KotlinKernel.findWindow(table, position, limbsOf(d))
                    if (expected == null) {
                        assertEquals("level ${level.bits}, position $position, d ${d.toHex64()}", -1, window)
                        outside += 1
                    } else {
                        assertTrue("level ${level.bits}, position $position, d ${d.toHex64()}", window >= 0)
                        val s = vault.scalars[expected.entry]
                        assertEquals(if (expected.sign == -1) s else Scalar.negate(s), centres[window])
                        // The first position's filter never hides a window.
                        if (position == 0) assertEquals(1, table.filter[d.shiftRight(244).intValueExact()].toInt())
                        inside += 1
                    }
                }
            }
            assertTrue(inside > 200)
            assertTrue(outside > 500)
            table.wipe()
            assertTrue(table.centres.all { it == 0L })
        }
    }

    /**
     * The search finds exactly what a search written plainly finds, one
     * nonce after another with no kernel: the first transaction that is a
     * spend and may be published.
     */
    @Test
    fun theSearchAgreesWithThePlainSearch() {
        val test = Case.make(VaultLevel.LEVEL_64, seed = 2)

        var reference: VaultSpend? = null
        var realHitsNotPublished = 0
        var nonce = 0u
        while (reference == null) {
            when (val outcome = test.plan.evaluate(0u, SpendTransaction.FIRST_LOCKTIME + nonce)) {
                is SpendPlan.Outcome.Spend -> reference = outcome.spend
                is SpendPlan.Outcome.Rejected -> if (outcome.why !is SpendPlan.Rejection.NoOpening) realHitsNotPublished += 1
            }
            nonce += 1u
            assertTrue("level 64 expects about 57,000 tries", nonce < 3_000_000u)
        }
        assertEquals(nonce.toULong(), reference.tries)

        for (threads in listOf(1, 4)) {
            val search = Search(test.plan, threads, progress = null)
            val found = search.run()
            assertEquals("$threads threads", reference, found)
            assertTrue(search.rejectedCount >= realHitsNotPublished)
        }
        println("level 64: the plain search and the kernel agree on try ${reference.tries}, with $realHitsNotPublished hits passed over on the way")
    }
}
