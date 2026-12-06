package com.swedishfrenchpress.felt.vaultkit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The lock with pins that was funded and spent on Bitcoin's main network on
 * 3 December 2026 (level 88; block 978,542). Both transactions are public.
 * Nothing secret is used: the script and the witness are read from the spend.
 */
class MainnetSpendTest {
    private val fundingRaw = Fixtures.hexFile("mainnet-pins-88-funding.hex")
    private val spendRaw = Fixtures.hexFile("mainnet-pins-88-spend.hex")
    private val funding = ParsedTransaction.parse(fundingRaw)
    private val spend = ParsedTransaction.parse(spendRaw)

    private val layout = LockLayout(commitments = 79, positions = 9, pins = 4, lengths = listOf(55) + List(8) { 59 })

    /** The script begins with 79 pushes of 20 bytes, the last pushed being the pool's top. */
    private fun pushed(script: ByteArray): List<ByteArray> = (0 until 79).map { script.copyOfRange(21 * it + 1, 21 * it + 21) }

    @Test
    fun transactionsAreTheOnesOnChain() {
        assertEquals("0f48e4ae9a71dc1848fe33c69057a09d33b640bb22e38e91bcf74565cc14266a", funding.txid)
        assertEquals("fa160ab0659890d7d6945f63fd84448b074f1592d476b4fed931254778cd57b4", spend.txid)
        assertEquals(11u, spend.inputs[0].outPoint.index)
        assertEquals(31_614uL, funding.outputs[11].value)
        assertEquals(1_060, spend.virtualSize)
        assertEquals(4_238, spend.weight)
        assertEquals(873_553_473u, spend.locktime)
        assertEquals(SpendTransaction.SEQUENCE_FLAG or 1_118u, spend.inputs[0].sequence)
    }

    @Test
    fun scriptIsRebuiltByteForByteFromItsCommitmentsAndKey() {
        val script = spend.inputs[0].witness.last()
        assertEquals(1_985, script.size)
        val key = script.copyOfRange(script.size - 34, script.size - 1)
        val rebuilt = LockScript.build(layout, pushed(script).reversed(), key)
        assertEquals(script.toHex(), rebuilt.toHex())
        assertEquals(funding.outputs[11].script.toHex(), LockScript.scriptPubKey(rebuilt).toHex())
        // The address that was funded, and back again.
        val address = Address.segwit("bc", 0, Hash.sha256(rebuilt))
        assertEquals("bc1qjs40f8gv37q8g6mypwynyye993csfg5mzry6unvsztevw0vm0efqykyvvr", address)
        assertEquals(funding.outputs[11].script.toHex(), Address.scriptPubKey(address, VaultNetwork.BITCOIN).toHex())
    }

    @Test
    fun modelAcceptsItAndRefusesOneSatoshiLess() {
        val output = funding.outputs[11]
        assertNull(ScriptModel.check(spendRaw, fundingScript = output.script, amount = output.value))

        val refusal = ScriptModel.check(payingLess(spendRaw), fundingScript = output.script, amount = output.value)!!
        assertEquals(1_818, refusal.offset)
    }

    @Test
    fun eachPositionOpensWhatItsIndexPicksAndLeaves120Arrangements() {
        val witness = spend.inputs[0].witness
        val commitments = pushed(witness.last()).reversed()

        val reading = SpendCheck.read(witness, layout, commitments)!!
        assertEquals(layout.lengths, reading.shortSignatureLengths)
        val picks = PoolRule.picks(layout, reading.opened)!!
        assertEquals(reading.indexes, picks.indexes)
        assertEquals(reading.tagged, picks.pinned)
        assertEquals(120, PoolRule.arrangements(layout, opened = reading.opened, tagged = reading.tagged))
    }
}
