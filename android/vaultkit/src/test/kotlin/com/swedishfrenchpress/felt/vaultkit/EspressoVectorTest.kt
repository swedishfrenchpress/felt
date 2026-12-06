package com.swedishfrenchpress.felt.vaultkit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * Judged test 1, from files in the repository: for locks made by Espresso's
 * tool at levels 64, 72 and 80 (the iPhone engine's fixtures), the Kotlin
 * engine given the same secrets builds the identical script and address.
 * Their spends of those locks then serve as vectors for the model and for
 * the way the engine builds a witness.
 */
class EspressoVectorTest {
    private val vectors = EspressoVector.all()

    @Test
    fun sameScriptAndAddressAsTheirTool() {
        assertEquals(listOf(64, 72, 80), vectors.map { it.level })
        for (vector in vectors) {
            val vault = vector.vault()
            assertEquals("level ${vector.level}: script", vector.lock.string("script"), vault.script.toHex())
            assertEquals("level ${vector.level}: address", vector.address, vault.address)
            assertEquals(1_985, vault.script.size)
            assertEquals(vector.lock.ints("limits"), vault.level.layout.lengths)
        }
    }

    @Test
    fun theirLockFilesRoundTrip() {
        for (vector in vectors) {
            val vault = vector.vault()
            val again = vaultFromLockFile(String(vault.exportLockFile(), Charsets.UTF_8))
            assertEquals(vault.script.toHex(), again.script.toHex())
            assertEquals(vault.scalars, again.scalars)
            assertEquals(vault.ordinarySecretKey.toHex(), again.ordinarySecretKey.toHex())
            assertEquals(vault.level, again.level)
            assertEquals(VaultNetwork.REGTEST, again.network)
        }
    }

    @Test
    fun modelAcceptsTheirSpendsAndRefusesOneSatoshiLess() {
        for (vector in vectors) {
            val vault = vector.vault()
            val spend = vector.spend
            val script = vault.scriptPubKey

            assertNull("level ${vector.level}", ScriptModel.check(spend, fundingScript = script, amount = vector.amount))

            val refusal = ScriptModel.check(payingLess(spend), fundingScript = script, amount = vector.amount)!!
            // The first signature check of the first position: byte 1818, as their documents say.
            assertEquals(1_818, refusal.offset)
            assertTrue(refusal.reason, refusal.reason.contains("OP_CHECKSIGVERIFY"))

            // The amount is part of what SegWit signatures sign.
            assertNotNull(ScriptModel.check(spend, fundingScript = script, amount = vector.amount + 1uL))
        }
    }

    @Test
    fun theirSpendsPassTheReleaseCheck() {
        for (vector in vectors) {
            val vault = vector.vault()
            val funding = VaultFunding.fromTransaction(vector.funding, vault)
            assertEquals(vector.fundingTxid, funding.txid)
            assertEquals(vector.amount, funding.amount)
            val plan = SpendPlan(vault, funding, VaultDestination.Address(vector.to), vector.fee, VaultSpendOptions())
            val passed = SpendCheck.check(vector.spend, plan)
            assertEquals(120, passed.arrangements)
            // 1,060 virtual bytes, as their documents say; level 64's longer first signature tips it to 1,061.
            assertEquals(if (vector.level == 64) 1_061 else 1_060, passed.virtualSize)
            assertTrue(passed.virtualSize <= plan.largestVirtualSize)
            assertTrue(passed.virtualSize >= plan.largestVirtualSize - 1)
        }
    }

    /**
     * At the nonce their solver found, the engine builds the same witness from
     * scratch: the same openings, keys, short signatures, indexes and tags.
     */
    @Test
    fun sameWitnessAsTheirToolAtTheirNonce() {
        for (vector in vectors) {
            val vault = vector.vault()
            val theirs = ParsedTransaction.parse(vector.spend)
            val funding = VaultFunding.fromTransaction(vector.funding, vault)
            val plan = SpendPlan(vault, funding, VaultDestination.Address(vector.to), vector.fee, VaultSpendOptions())

            val sequenceIndex = theirs.inputs[0].sequence and SpendTransaction.SEQUENCE_FLAG.inv()
            val outcome = plan.evaluate(sequenceIndex, theirs.locktime)
            if (outcome !is SpendPlan.Outcome.Spend) {
                fail("level ${vector.level}: the engine does not find a spend at their nonce")
                return
            }
            val mine = ParsedTransaction.parse(outcome.spend.rawTransaction)
            assertEquals("the transaction without its witness", theirs.base.toHex(), mine.base.toHex())
            assertEquals(theirs.txid, mine.txid)
            // Everything but the ordinary signature, which each side is free to make its own way.
            assertEquals(
                "level ${vector.level}",
                theirs.inputs[0].witness.drop(1).map { it.toHex() },
                mine.inputs[0].witness.drop(1).map { it.toHex() },
            )
        }
    }

    /** The copies of the iPhone engine's fixtures in this folder are still the iPhone engine's. */
    @Test
    fun theFixturesAreTheIPhoneEnginesOwn() {
        val repository = System.getProperty("vaultkit.repository") ?: ""
        val theirs = File(repository, "ios/VaultKit/Tests/VaultKitTests/Fixtures")
        org.junit.Assume.assumeTrue("SKIPPED: the iPhone engine's fixtures are not next to this library, so the copies here were not compared with them.", theirs.isDirectory)
        for (name in listOf("espresso-vectors.json", "mainnet-pins-88-funding.hex", "mainnet-pins-88-spend.hex", "derivation-reference.py")) {
            assertEquals(name, File(theirs, name).readText(), Fixtures.text(name))
        }
    }
}
