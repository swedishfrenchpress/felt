package com.swedishfrenchpress.felt.vaultkit

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume
import org.junit.Test

/**
 * Judged test 2: for the same request the Kotlin engine returns the same
 * transaction bytes as the iPhone engine.
 *
 * fixtures/swift-spends.json holds thirteen requests and the spends the
 * iPhone engine found for them (KotlinFixtureTests.swift in ios/VaultKit
 * writes it): six at level 64, six at level 72 and one at level 80, on all
 * three networks, to every kind of address, with the coin read from a
 * funding transaction or named by its id.
 */
class SwiftSpendTest {
    private val all = SwiftSpend.all()

    private fun assertSameSpend(expected: SwiftSpend, spend: VaultSpend, what: String) {
        assertEquals("$what: the transaction", expected.spend.toHex(), spend.rawTransactionHex)
        assertEquals("$what: the id", expected.json.string("txid"), spend.txid)
        assertEquals("$what: the locktime", expected.locktime, spend.locktime)
        assertEquals("$what: the sequence number", expected.sequence, spend.sequence)
        assertEquals("$what: the try", expected.tries, spend.tries)
        assertEquals("$what: the virtual size", expected.json.int("virtualSize"), spend.virtualSize)
        assertEquals("$what: the weight", expected.json.int("weight"), spend.weight)
        assertEquals("$what: the amount paid", expected.json.long("amountPaid").toULong(), spend.amountPaid)
        assertEquals("$what: the fee", expected.fee, spend.fee)
        assertEquals("$what: the arrangements", 120, spend.arrangements)
    }

    @Test
    fun theFixturesAreTheOnesExpected() {
        assertEquals(13, all.size)
        assertEquals(6, all.count { it.level == VaultLevel.LEVEL_64 })
        assertEquals(6, all.count { it.level == VaultLevel.LEVEL_72 })
        assertEquals(1, all.count { it.level == VaultLevel.LEVEL_80 })
        assertEquals(VaultNetwork.entries.toSet(), all.map { it.network }.toSet())
    }

    /** Everything about a request that can be compared without a search. */
    @Test
    fun theSameVaultRequestAndDigests() {
        for (fixture in all) {
            val name = fixture.name
            val vault = fixture.vault
            assertEquals(name, fixture.json.string("address"), vault.address)
            assertEquals(name, fixture.json.string("scriptSHA256"), Hash.sha256(vault.witnessScript).toHex())
            assertEquals("$name: the lock file", fixture.json.string("lockFileSHA256"), Hash.sha256(vault.exportLockFile()).toHex())

            val plan = fixture.plan
            assertEquals("$name: the checkpoint's fingerprint", fixture.json.string("requestFingerprint"), plan.requestFingerprint.toHex())
            assertEquals(name, fixture.json.int("spendVirtualSize"), vault.spendVirtualSize(fixture.destination))
            assertEquals(name, fixture.json.int("largestVirtualSize"), plan.largestVirtualSize)
            assertEquals(
                "$name: the digests at the first nonce",
                fixture.json.strings("digestsAtFirstNonce"),
                plan.digests(0u, SpendTransaction.FIRST_LOCKTIME).map { it.toHex() },
            )
            assertEquals(
                "$name: the digests at another nonce",
                fixture.json.strings("digestsAtAnotherNonce"),
                plan.digests(77_777u, 873_553_473u).map { it.toHex() },
            )
        }
    }

    /**
     * At the nonce the iPhone engine settled on, the Kotlin engine builds the
     * same bytes from scratch, at every level, without any search.
     */
    @Test
    fun theSameBytesAtTheSameNonce() {
        for (fixture in all) {
            val sequenceIndex = fixture.sequence and SpendTransaction.SEQUENCE_FLAG.inv()
            val outcome = fixture.plan.evaluate(sequenceIndex, fixture.locktime)
            if (outcome !is SpendPlan.Outcome.Spend) {
                fail("${fixture.name}: no spend at the iPhone engine's nonce")
                return
            }
            assertSameSpend(fixture, outcome.spend, fixture.name)
            // And the engine's public check passes those bytes.
            fixture.vault.check(fixture.spend, fixture.funding, fixture.destination, fixture.fee, fixture.options)
        }
    }

    /** Level 64: six requests, searched in full, with one thread, three, and every core. */
    @Test
    fun level64SearchesGiveTheSameSpends() {
        val fixtures = all.filter { it.level == VaultLevel.LEVEL_64 }
        assertTrue(fixtures.size >= 3)
        for (fixture in fixtures) {
            for (threads in listOf(null, 1, 3)) {
                val spend = fixture.vault.spend(fixture.funding, fixture.destination, fixture.fee, fixture.options.copy(threads = threads))
                assertSameSpend(fixture, spend, "${fixture.name}, ${threads ?: "all"} threads")
            }
        }
    }

    /**
     * Level 64 again, with the kernel alone: in front of the spend it reports
     * exactly the hits the iPhone engine found there one nonce after another,
     * and each is refused for the same reason.
     */
    @Test
    fun theSameHitsArePassedOverForTheSameReasons() {
        val fixtures = all.filter { it.json.containsKey("rejectedBefore") }
        assertEquals(3, fixtures.size)
        var passedOver = 0
        for (fixture in fixtures) {
            val plan = fixture.plan
            val expected = fixture.json.getValue("rejectedBefore").jsonArray.map { it.jsonObject }
            val table = plan.kernelTable()
            val session = KotlinKernel.open(table)
            val jobs = plan.digestJobs(0u)

            val hits = ArrayList<Int>()
            var offset = 0
            val end = fixture.tries.toInt()            // the spend is nonce tries - 1
            while (offset < end) {
                val hit = session.firstHit(jobs, SpendTransaction.FIRST_LOCKTIME.toInt() + offset, end - offset)
                if (hit < 0) break
                hits.add(offset + hit)
                offset += hit + 1
            }
            session.close()
            table.wipe()

            assertEquals("${fixture.name}: the hits up to the spend", expected.map { it.int("nonce") } + listOf(end - 1), hits)
            for (rejected in expected) {
                val outcome = plan.evaluate(0u, SpendTransaction.FIRST_LOCKTIME + rejected.int("nonce").toUInt())
                val why = (outcome as SpendPlan.Outcome.Rejected).why
                val name = when (why) {
                    is SpendPlan.Rejection.NoOpening -> "noOpening"
                    SpendPlan.Rejection.EntryNeededTwice -> "entryNeededTwice"
                    SpendPlan.Rejection.PinsCannotBeMet -> "pinsCannotBeMet"
                    is SpendPlan.Rejection.TooManyArrangements -> "tooManyArrangements"
                    SpendPlan.Rejection.NoSuchKey -> "noSuchKey"
                }
                assertEquals("${fixture.name}, nonce ${rejected.int("nonce")}", rejected.string("why"), name)
                if (why is SpendPlan.Rejection.TooManyArrangements) assertEquals(rejected.int("arrangements"), why.count)
                passedOver += 1
            }
        }
        // The test would say little if the iPhone engine had passed over nothing.
        assertTrue(passedOver >= 5)
    }

    /**
     * Level 72: searched in full on every core. The four requests whose spend
     * lies within the first 15 million tries run always; the other two, at 18
     * and 69 million tries, with VAULTKIT_SLOW=1.
     */
    @Test
    fun level72SearchesGiveTheSameSpends() {
        val fixtures = all.filter { it.level == VaultLevel.LEVEL_72 && it.tries <= 15_000_000uL }
        assertTrue(fixtures.size >= 2)
        for (fixture in fixtures) {
            val started = System.nanoTime()
            val spend = fixture.vault.spend(fixture.funding, fixture.destination, fixture.fee, fixture.options)
            assertSameSpend(fixture, spend, fixture.name)
            println("level 72, ${fixture.name}: the iPhone engine's spend, found at try ${spend.tries} in %.1f s".format(java.util.Locale.ROOT, (System.nanoTime() - started) / 1e9))
        }
    }

    @Test
    fun theLongerLevel72SearchesGiveTheSameSpends() {
        Assume.assumeTrue("SKIPPED: the two longer level 72 searches (87 million tries together) run only with VAULTKIT_SLOW=1.", System.getenv("VAULTKIT_SLOW") == "1")
        val fixtures = all.filter { it.level == VaultLevel.LEVEL_72 && it.tries > 15_000_000uL }
        assertEquals(2, fixtures.size)
        for (fixture in fixtures) {
            val started = System.nanoTime()
            val spend = fixture.vault.spend(fixture.funding, fixture.destination, fixture.fee, fixture.options)
            assertSameSpend(fixture, spend, fixture.name)
            println("level 72, ${fixture.name}: the iPhone engine's spend, found at try ${spend.tries} in %.1f s".format(java.util.Locale.ROOT, (System.nanoTime() - started) / 1e9))
        }
    }

    /**
     * Level 80: the iPhone engine's spend lies 4.65 billion tries in, at the
     * ninth sequence number, too far for a test to search in Kotlin. The
     * search is taken up from a checkpoint a little in front of it instead,
     * and has to end on the same bytes.
     */
    @Test
    fun level80SearchTakenUpNearTheSpendGivesTheSameSpend() {
        val fixture = all.single { it.level == VaultLevel.LEVEL_80 }
        assertTrue(fixture.sequence and SpendTransaction.SEQUENCE_FLAG.inv() > 0u)
        val before = (fixture.tries / Search.PIECE_SIZE - 3uL) * Search.PIECE_SIZE
        val checkpoint = VaultSearchCheckpoint(before, fixture.plan.requestFingerprint)
        val spend = fixture.vault.spend(fixture.funding, fixture.destination, fixture.fee, fixture.options.copy(resumeFrom = checkpoint))
        assertSameSpend(fixture, spend, fixture.name)
    }
}
