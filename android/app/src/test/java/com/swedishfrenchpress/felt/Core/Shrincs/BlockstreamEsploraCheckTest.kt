package com.swedishfrenchpress.felt.Core.Shrincs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** Blockstream's five witness checks, read from Esplora's `/tx/<txid>` JSON. */
class BlockstreamEsploraCheckTest {
    private val cmr = ShrincsVaultState.testnetSample.cmr

    private fun json(witness: List<String>, confirmed: Boolean = false, height: Int? = null): String {
        val items = witness.joinToString(",") { "\"$it\"" }
        val status = if (confirmed) "{\"confirmed\":true,\"block_height\":$height,\"block_time\":1796666101}" else "{\"confirmed\":false}"
        return """
            {"txid":"${ShrincsMoveTimeline.SAMPLE_TXID}","version":2,"locktime":0,"size":26943,"weight":27429,
             "fee":5000,"status":$status,
             "vin":[{"txid":"ab","vout":0,"witness":[$items],"is_pegin":false}],
             "vout":[]}
        """.trimIndent()
    }

    private val goodWitness = listOf("aa".repeat(23_498), "bb".repeat(3_202), cmr, "bf" + "00".repeat(32))

    @Test
    fun aGoodSpendPassesAllFiveWitnessChecks() {
        val check = BlockstreamEsploraCheck.decode(json(goodWitness), expectedCmr = cmr)
        assertEquals(listOf(23_498, 3_202, 32, 33), check.witnessLengths)
        assertEquals("0xbe", check.leafVersionHex)
        assertEquals(List(5) { true }, check.witnessChecks)
        assertFalse(check.confirmed)
        assertNull(check.blockHeight)
        assertEquals("https://blockstream.info/liquidtestnet/tx/${ShrincsMoveTimeline.SAMPLE_TXID}", check.explorerUrl)
    }

    @Test
    fun theLinesNameEachCheckAsItLands() {
        val check = BlockstreamEsploraCheck.decode(json(goodWitness, confirmed = true, height = 2_738_390), expectedCmr = cmr)
        assertTrue(check.confirmed)
        assertEquals(2_738_390, check.blockHeight)
        assertEquals("Simplicity Taproot leaf, 0xbe", check.shortLine(0))
        assertEquals("Program commitment matches this vault", check.shortLine(1))
        assertEquals("No Taproot annex, 4 witness items", check.shortLine(2))
        assertEquals("Pruned program, ${"%,d".format(Locale.getDefault(), 3_202)} bytes", check.shortLine(3))
        assertEquals("SHRINCS signature, ${"%,d".format(Locale.getDefault(), 23_498)} bytes", check.shortLine(4))
        assertNull(check.shortLine(6))
    }

    @Test
    fun aWrongCommitmentAndAnAnnexDoNotPass() {
        val witness = listOf("aa".repeat(10), "bb".repeat(5), "00".repeat(32), "c4" + "00".repeat(32), "50")
        val check = BlockstreamEsploraCheck.decode(json(witness), expectedCmr = cmr)
        assertEquals("0xc4", check.leafVersionHex)
        assertEquals(listOf(false, false, false, true, true), check.witnessChecks)
        assertEquals("Simplicity Taproot leaf did not pass", check.shortLine(0))
    }

    @Test
    fun aSpendWithNoWitnessPassesNothing() {
        val check = BlockstreamEsploraCheck.decode(json(emptyList()), expectedCmr = cmr)
        assertNull(check.leafVersionHex)
        assertEquals(List(5) { false }, check.witnessChecks)
    }

    @Test
    fun theStatisticsComeFromTheSameAnswer() {
        val check = BlockstreamEsploraCheck.decode(json(goodWitness, confirmed = true, height = 2_738_388), expectedCmr = cmr)
        assertEquals(2, check.version)
        assertEquals(26_943, check.size)
        assertEquals(27_429, check.weight)
        // A quarter of the weight, rounded up.
        assertEquals(6_858, check.vsize)
        assertEquals(5_000L, check.fee)
        assertEquals(5_000.0 / 6_858, check.feeRate, 1e-9)
        assertEquals(1_796_666_101L, check.blockTimeSeconds)
        assertEquals("https://blockstream.info/liquidtestnet/api/tx/${ShrincsMoveTimeline.SAMPLE_TXID}", check.apiUrl)
    }

    @Test
    fun theJsonToCopyIsBlockstreamsWholeAnswerWithItsKeysSorted() {
        val check = BlockstreamEsploraCheck.decode(json(goodWitness), expectedCmr = cmr)
        val keys = Regex("^  \"([a-z_]+)\"", RegexOption.MULTILINE).findAll(check.rawJson).map { it.groupValues[1] }.toList()
        assertEquals(listOf("fee", "locktime", "size", "status", "txid", "version", "vin", "vout", "weight"), keys)
        // Nothing is cut: the witness is all there.
        assertTrue(check.rawJson.contains("aa".repeat(23_498)))
    }
}
