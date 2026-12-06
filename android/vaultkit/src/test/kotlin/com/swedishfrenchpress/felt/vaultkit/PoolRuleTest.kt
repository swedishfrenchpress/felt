package com.swedishfrenchpress.felt.vaultkit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.Random
import kotlin.math.log2

class PoolRuleTest {
    @Test
    fun picksOfAnExampleWorkedByHand() {
        // Eight commitments, three positions, the first pinned.
        val layout = LockLayout(commitments = 8, positions = 3, pins = 1, lengths = listOf(59, 59, 59))
        // Position 1 opens entry 2: place 2. The pool is then 0 1 3 4 5 6 7, and
        // its pin takes what is now at place 2: entry 3. Left: 0 1 4 5 6 7.
        // Position 2 opens entry 5: place 3. Position 3 opens entry 0: place 0.
        assertEquals(PoolRule.Picks(indexes = listOf(2, 3, 0), pinned = listOf(3)), PoolRule.picks(layout, listOf(2, 5, 0)))
        // The pin of position 1 takes entry 3, so no later position can open it.
        assertNull(PoolRule.picks(layout, listOf(2, 3, 0)))
        // The last entry has nothing below it for a pin.
        assertNull(PoolRule.picks(layout, listOf(7, 1, 0)))
        // An entry cannot be opened twice.
        assertNull(PoolRule.picks(layout, listOf(2, 2, 0)))
    }

    @Test
    fun theWaysToFillTheLockAreAsTheDocumentsCount() {
        // W = 78 x 75 x 72 x 69 x 71 x 70 x 69 x 68 x 67, about 2^55.33 (the paper, section 6.4).
        val layout = VaultLevel.LEVEL_80.layout
        var ways = 1.0
        for (position in 1..layout.positions) {
            ways *= (if (position <= layout.pins) layout.commitments - 3 * position + 2 else layout.commitments - layout.pins - position + 1).toDouble()
        }
        assertEquals(78.0 * 75 * 72 * 69 * 71 * 70 * 69 * 68 * 67, ways, 0.0)
        assertEquals(55.33, log2(ways), 0.005)
    }

    @Test
    fun expectedTriesAndBoundsAreTheDocumentsFigures() {
        assertEquals(15.79, log2(VaultLevel.LEVEL_64.expectedTries), 0.01)
        assertEquals(23.79, log2(VaultLevel.LEVEL_72.expectedTries), 0.01)
        assertEquals(31.79, log2(VaultLevel.LEVEL_80.expectedTries), 0.01)
        assertEquals(64.09, VaultLevel.LEVEL_64.forgeryBits, 0.005)
        assertEquals(72.09, VaultLevel.LEVEL_72.forgeryBits, 0.005)
        assertEquals(80.09, VaultLevel.LEVEL_80.forgeryBits, 0.005)
        assertEquals(120, VaultLevel.LEVEL_80.layout.fewestArrangements)
        assertEquals(50, VaultLevel.LEVEL_80.layout.witnessItemsBeforeScript)
        assertEquals(VaultLevel.LEVEL_72, VaultLevel.of(72))
        assertNull(VaultLevel.of(88))
        assertEquals(listOf(57, 59, 59, 59, 59, 59, 59, 59, 59), VaultLevel.LEVEL_72.layout.lengths)
    }

    /**
     * The count of arrangements is checked against the script itself on
     * small pools: for a spend, every order of its openings is tried with
     * every tag a forger could show (the spend's tags and the tags of the
     * openings it holds), and the orders the script's selections accept are
     * counted. Signature checks are switched off: this is about the picks.
     */
    @Test
    fun theScriptAcceptsExactlyTheOrdersThePoolRuleCounts() {
        val random = Random(2026)
        var spends = 0
        var withMoreThanTheFewest = 0
        for ((commitments, positions, pins) in listOf(Triple(14, 4, 2), Triple(12, 3, 1), Triple(13, 4, 3), Triple(16, 4, 2))) {
            val layout = LockLayout(commitments, positions, pins, List(positions) { 59 })
            val openings = (0 until commitments).map { entry -> ByteArray(12) { (entry + 1).toByte() } }
            val commitmentsList = openings.map { Hash.hash160(it) }
            val key = Curve.publicKey(ByteArray(32) { 5 })!!
            val script = LockScript.build(layout, commitmentsList, key)
            val fundingScript = LockScript.scriptPubKey(script)

            /** Whether the script takes the witness that places `order` at the positions and shows `tags` at the pins. */
            fun accepted(order: List<Int>, tags: List<ByteArray>): Boolean {
                val pool = (0 until commitments).toMutableList()
                val groups = ArrayList<List<ByteArray>>()
                for ((position, entry) in order.withIndex()) {
                    val place = pool.indexOf(entry)
                    if (place < 0) return false
                    pool.removeAt(place)
                    val group = ArrayList<ByteArray>()
                    if (position < pins) {
                        group.add(tags[position])
                        if (place + position < pool.size) pool.removeAt(place + position)
                    }
                    group.addAll(listOf(ByteArray(59) { 0x30 }, byteArrayOf(0x02), openings[entry], byteArrayOf(0x03), Script.number(place)))
                    groups.add(group)
                }
                val witness = ArrayList<ByteArray>()
                witness.add(byteArrayOf(0x01))
                for (group in groups.reversed()) witness.addAll(group)
                witness.add(script)
                val transaction = SpendTransaction(
                    OutPoint(ByteArray(32) { 9 }, 0u), SpendTransaction.SEQUENCE_FLAG, 1_000uL,
                    bytesOf(0x00, 0x14, ByteArray(20) { 1 }), SpendTransaction.FIRST_LOCKTIME,
                )
                return ScriptModel.check(transaction.serialized(witness), fundingScript = fundingScript, amount = 2_000uL, signaturesAlwaysPass = true) == null
            }

            fun permutations(items: List<Int>): List<List<Int>> {
                if (items.size <= 1) return listOf(items)
                return items.indices.flatMap { i ->
                    val rest = items.toMutableList()
                    val first = rest.removeAt(i)
                    permutations(rest).map { listOf(first) + it }
                }
            }

            fun choices(options: List<ByteArray>, count: Int): List<List<ByteArray>> {
                if (count == 0) return listOf(emptyList())
                return options.flatMap { option -> choices(options, count - 1).map { listOf(option) + it } }
            }

            var done = 0
            while (done < 40) {
                val entries = (0 until commitments).shuffled(random).take(positions)
                val picks = PoolRule.picks(layout, entries) ?: continue
                done += 1
                spends += 1

                val honestTags = picks.pinned.map { Hash.sha256(openings[it]) }
                assertTrue("the spend's own order must pass", accepted(entries, honestTags))

                val knownTags = honestTags + entries.map { Hash.sha256(openings[it]) }
                val tagChoices = choices(knownTags, pins)
                var acceptedOrders = 0
                for (order in permutations(entries)) {
                    if (tagChoices.any { accepted(order, it) }) acceptedOrders += 1
                }
                val counted = PoolRule.arrangements(layout, opened = entries, tagged = picks.pinned)
                assertEquals("pool of $commitments, entries $entries", counted, acceptedOrders)
                assertTrue(counted >= layout.fewestArrangements)
                if (counted > layout.fewestArrangements) withMoreThanTheFewest += 1
            }
        }
        assertEquals(160, spends)
        println("the script and the pool rule agree on $spends spends of small pools, $withMoreThanTheFewest of them with more than the fewest arrangements")
        // Small pools often leave more than the fewest; the test would say little if none did.
        assertTrue(withMoreThanTheFewest > 5)
    }

    /**
     * The fraction of the lock's solutions that leave exactly 120
     * arrangements. Espresso's documents give 0.952 from their own sampling.
     */
    @Test
    fun aboutNineteenInTwentySolutionsLeave120Arrangements() {
        val layout = VaultLevel.LEVEL_80.layout
        val random = Random(79)
        var feasible = 0
        var kept = 0
        var drawn = 0
        val counts = sortedMapOf<Int, Int>()
        while (feasible < 30_000) {
            drawn += 1
            val entries = (0 until layout.commitments).shuffled(random).take(layout.positions)
            val picks = PoolRule.picks(layout, entries) ?: continue
            feasible += 1
            val arrangements = PoolRule.arrangements(layout, opened = entries, tagged = picks.pinned)
            counts[arrangements] = (counts[arrangements] ?: 0) + 1
            if (arrangements == 120) kept += 1
        }
        val fraction = kept.toDouble() / feasible
        assertEquals("kept $kept of $feasible", VaultLevel.KEPT_FRACTION, fraction, 0.006)
        assertTrue(counts.keys.all { it % 120 == 0 && it >= 120 })
        // The share of orders that meet the pool rule at all is W over 79 x 78 x ... x 71.
        val expected = (78.0 * 75 * 72 * 69 * 71 * 70 * 69 * 68 * 67) / (79.0 * 78 * 77 * 76 * 75 * 74 * 73 * 72 * 71)
        assertEquals(expected, feasible.toDouble() / drawn, 0.01)
        println("arrangements over $feasible solutions: " + counts.entries.joinToString(", ") { "${it.key}: ${it.value}" } + String.format(Locale.ROOT, "; kept %.4f", fraction))
    }
}
