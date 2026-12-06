package com.swedishfrenchpress.felt.vaultkit

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * The rules on what may be published, held against the iPhone engine on many
 * transactions.
 *
 * fixtures/swift-hits.json lists, for forty level 64 vaults, every
 * transaction among the first 150,000 in which each position has an opening
 * (303 of them), and what the iPhone engine decides about it: a spend, with
 * its bytes, or the reason it may not be published. The Kotlin kernel has to
 * report exactly those transactions, and the engine has to decide each one
 * the same way: the nonce order, the pool rule and the 120 arrangements rule.
 */
class SwiftHitTest {
    internal class HitVault(val json: JsonObject) {
        val seed: Int get() = json.int("seed")
        val nonces: Int get() = json.int("nonces")
        val hits: List<JsonObject> get() = json.getValue("hits").jsonArray.map { it.jsonObject }
        val case: Case by lazy { Case.make(VaultLevel.LEVEL_64, seed) }
    }

    internal companion object {
        fun all(): List<HitVault> = Fixtures.json("swift-hits.json").map { HitVault(it.jsonObject) }
    }

    @Test
    fun theSameTransactionsAreFoundAndDecidedTheSameWay() {
        val vaults = all()
        assertEquals(40, vaults.size)
        val decided = ConcurrentHashMap<String, AtomicInteger>()
        val failures = ConcurrentHashMap<Int, Throwable>()

        vaults.parallelStream().forEach { vault ->
            try {
                val plan = vault.case.plan
                val table = plan.kernelTable()
                val session = KotlinKernel.open(table)
                val jobs = plan.digestJobs(0u)
                val found = ArrayList<Int>()
                var offset = 0
                while (offset < vault.nonces) {
                    val hit = session.firstHit(jobs, SpendTransaction.FIRST_LOCKTIME.toInt() + offset, vault.nonces - offset)
                    if (hit < 0) break
                    found.add(offset + hit)
                    offset += hit + 1
                }
                session.close()
                table.wipe()
                assertEquals("seed ${vault.seed}: the transactions in which every position has an opening", vault.hits.map { it.int("nonce") }, found)

                for (expected in vault.hits) {
                    val nonce = expected.int("nonce")
                    val what = "seed ${vault.seed}, nonce $nonce"
                    val outcome = plan.evaluate(0u, SpendTransaction.FIRST_LOCKTIME + nonce.toUInt())
                    val name = when (outcome) {
                        is SpendPlan.Outcome.Spend -> {
                            assertEquals(what, expected.string("txid"), outcome.spend.txid)
                            assertEquals(what, expected.string("sha256"), Hash.sha256(outcome.spend.rawTransaction).toHex())
                            assertEquals(what, (nonce + 1).toULong(), outcome.spend.tries)
                            "spend"
                        }
                        is SpendPlan.Outcome.Rejected -> when (val why = outcome.why) {
                            is SpendPlan.Rejection.NoOpening -> "noOpening"
                            SpendPlan.Rejection.EntryNeededTwice -> "entryNeededTwice"
                            SpendPlan.Rejection.PinsCannotBeMet -> "pinsCannotBeMet"
                            is SpendPlan.Rejection.TooManyArrangements -> {
                                assertEquals(what, expected.int("arrangements"), why.count)
                                "tooManyArrangements"
                            }
                            SpendPlan.Rejection.NoSuchKey -> "noSuchKey"
                        }
                    }
                    assertEquals(what, expected.string("what"), name)
                    decided.computeIfAbsent(name) { AtomicInteger() }.incrementAndGet()
                }
            } catch (error: Throwable) {
                failures[vault.seed] = error
            }
        }
        failures.values.firstOrNull()?.let { throw it }

        val counts = decided.mapValues { it.value.get() }.toSortedMap()
        println("decided as the iPhone engine decides: $counts")
        assertEquals(303, counts.values.sum())
        assertEquals(120, counts["spend"])
        assertEquals(100, counts["entryNeededTwice"])
        assertEquals(78, counts["pinsCannotBeMet"])
        assertEquals(5, counts["tooManyArrangements"])
    }

    /**
     * A search over those vaults returns, for each, the first spend of the
     * iPhone engine's list: the first in nonce order that may be published.
     */
    @Test
    fun theSearchReturnsTheFirstSpendOfEachVault() {
        var searched = 0
        var behindARefusedOne = 0
        for (vault in all()) {
            val first = vault.hits.firstOrNull { it.string("what") == "spend" } ?: continue
            val spend = vault.case.vault.spend(vault.case.funding, vault.case.destination, 2_200uL)
            assertEquals("seed ${vault.seed}", first.string("txid"), spend.txid)
            assertEquals("seed ${vault.seed}", first.string("sha256"), Hash.sha256(spend.rawTransaction).toHex())
            assertEquals("seed ${vault.seed}", (first.int("nonce") + 1).toULong(), spend.tries)
            searched += 1
            if (vault.hits.first() !== first) behindARefusedOne += 1
        }
        println("$searched level 64 searches end on the iPhone engine's spend, $behindARefusedOne of them behind transactions that may not be published")
        assertTrue(searched >= 35)
        assertTrue(behindARefusedOne >= 10)
    }
}
