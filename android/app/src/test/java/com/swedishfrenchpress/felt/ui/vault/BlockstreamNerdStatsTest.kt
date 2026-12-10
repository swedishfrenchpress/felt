package com.swedishfrenchpress.felt.ui.vault

import com.swedishfrenchpress.felt.Core.DateDisplay
import com.swedishfrenchpress.felt.Core.IcuDatePatternsRule
import com.swedishfrenchpress.felt.Core.Shrincs.BlockstreamEsploraCheck
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Blockstream's Statistics for nerds in the opened timeline card (iOS `BlockstreamNerdStats`). */
class BlockstreamNerdStatsTest {
    @get:Rule
    val icu = IcuDatePatternsRule()

    private val dates = DateDisplay(locale = Locale.US, uses24HourClock = true, zone = ZoneOffset.UTC)
    private val check = BlockstreamEsploraCheck.liveTestnetSample

    private fun groups(costMwu: Long? = 26_388_706L, signingMs: Long? = 38L, leafIndex: Int? = 1) =
        blockstreamNerdGroups(check, sats = { "$it sat" }, dates = dates, costMwu = costMwu, signingMs = signingMs, leafIndex = leafIndex)

    @Test
    fun theThreeGroupsAreTheSpendTheLockAndTheApi() {
        assertEquals(
            listOf("The spend that opened the vault", "The Simplicity SHRINCS lock", "Blockstream Esplora API"),
            groups().map { it.title },
        )
    }

    @Test
    fun theSpendIsDescribedFromBlockstreamsAnswer() {
        val rows = groups()[0].rows.associate { it.label to it.value }
        assertEquals(check.txid, rows["Transaction ID"])
        assertTrue(rows.getValue("Fee").startsWith("5000 sat at "))
        assertTrue(rows.getValue("Fee").endsWith(" sat/vB"))
        assertTrue(rows.containsKey("Block hash"))
        assertTrue(rows.containsKey("Block time"))
        // The witness lengths as a plain list, with no brackets round them.
        val witness = rows.getValue("Witness stack (4)")
        assertFalse(witness, witness.contains('[') || witness.contains(']'))
    }

    @Test
    fun whatThePhoneMeasuredIsShownOnlyWhenKnown() {
        val measured = groups()[1].rows.map { it.label }
        assertTrue(measured.containsAll(listOf("BitMachine cost", "On-device signing", "Stateful leaf")))
        val unknown = groups(costMwu = null, signingMs = null, leafIndex = null)[1].rows.map { it.label }
        assertFalse(unknown.any { it in listOf("BitMachine cost", "On-device signing", "Stateful leaf") })
        assertEquals("q = 1 of 190", groups()[1].rows.first { it.label == "Stateful leaf" }.value)
    }

    @Test
    fun theApiGroupSaysWhereTheAnswerCameFrom() {
        val rows = groups()[2].rows.associate { it.label to it.value }
        assertEquals("Liquid Testnet (Elements)", rows["Network"])
        assertEquals("https://blockstream.info/liquidtestnet/api/tx/${check.txid}", rows["Esplora JSON"])
        assertEquals(check.explorerUrl, rows["Explorer"])
    }

    @Test
    fun theWordsUseNoSeparatorsOrArrows() {
        for (row in groups().flatMap { it.rows }) {
            val text = row.label + " " + row.value
            assertFalse(text, text.any { it in "·•→←↗" })
        }
    }
}
