package com.swedishfrenchpress.felt.Core.Bitcoin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Fee speeds from the server's estimates, as PRODUCT.md's wallet rules state them. */
class FeeEstimatesTest {
    private fun rates(estimates: Map<Int, Double>?, network: BitcoinNetwork = BitcoinNetwork.Bitcoin) =
        FeeEstimates.select(estimates, network)

    @Test
    fun eachSpeedTakesTheEstimateForItsTarget() {
        val selected = checkNotNull(rates(mapOf(1 to 20.0, 6 to 8.0, 144 to 2.0)))
        // 1 sat/vB is 250 sat per 1000 weight units.
        assertEquals(5_000L, selected.satPerKwu(FeeSpeed.Fast))
        assertEquals(2_000L, selected.satPerKwu(FeeSpeed.Normal))
        assertEquals(500L, selected.satPerKwu(FeeSpeed.Slow))
    }

    @Test
    fun theSpeedsAreFastNormalAndSlowAtOneSixAndOneHundredFortyFourBlocks() {
        assertEquals(listOf(1, 6, 144), FeeSpeed.entries.map { it.targetBlocks })
        assertEquals(
            listOf("About 10 minutes", "About 1 hour", "About 1 day"),
            FeeSpeed.entries.map { it.detail },
        )
        assertEquals(FeeSpeed.Normal, FeeSpeed.Default)
    }

    @Test
    fun aRateNeverGoesUnderOneSatPerVbyte() {
        val selected = checkNotNull(rates(mapOf(1 to 0.4, 6 to 0.2, 144 to 0.1)))
        FeeSpeed.entries.forEach { assertEquals(250L, selected.satPerKwu(it)) }
    }

    @Test
    fun aFractionalRateRoundsUp() {
        val selected = checkNotNull(rates(mapOf(1 to 3.001, 6 to 2.5, 144 to 1.0)))
        assertEquals(751L, selected.satPerKwu(FeeSpeed.Fast))
        assertEquals(625L, selected.satPerKwu(FeeSpeed.Normal))
        assertEquals(250L, selected.satPerKwu(FeeSpeed.Slow))
    }

    @Test
    fun aMissingTargetTakesTheNearestQuickerOneAndElseTheNearestSlower() {
        // No estimate for 6 or 144: 5 and 25 are the nearest quicker targets.
        val quicker = checkNotNull(rates(mapOf(1 to 30.0, 5 to 12.0, 25 to 4.0)))
        assertEquals(12.0.kwu, quicker.satPerKwu(FeeSpeed.Normal))
        assertEquals(4.0.kwu, quicker.satPerKwu(FeeSpeed.Slow))

        // No estimate for 1: nothing is quicker, so 2 stands in.
        val slower = checkNotNull(rates(mapOf(2 to 18.0, 6 to 9.0, 144 to 3.0)))
        assertEquals(18.0.kwu, slower.satPerKwu(FeeSpeed.Fast))
    }

    @Test
    fun aQuickerSpeedNeverPaysLessThanASlowerOne() {
        val selected = checkNotNull(rates(mapOf(1 to 2.0, 6 to 5.0, 144 to 3.0)))
        assertEquals(5.0.kwu, selected.satPerKwu(FeeSpeed.Fast))
        assertEquals(5.0.kwu, selected.satPerKwu(FeeSpeed.Normal))
        assertEquals(3.0.kwu, selected.satPerKwu(FeeSpeed.Slow))
    }

    @Test
    fun withNoEstimatesTheAppNeverGuessesAFeeOnBitcoinOrSignet() {
        assertNull(rates(emptyMap()))
        assertNull(rates(null))
        assertNull(rates(emptyMap(), BitcoinNetwork.Signet))
        // Estimates that are not rates are no estimates.
        assertNull(rates(mapOf(1 to Double.NaN, 6 to -1.0, 0 to 4.0)))
    }

    @Test
    fun regtestAloneFallsBackToFixedRates() {
        val fallback = checkNotNull(rates(emptyMap(), BitcoinNetwork.Regtest))
        assertEquals(5.0.kwu, fallback.satPerKwu(FeeSpeed.Fast))
        assertEquals(2.0.kwu, fallback.satPerKwu(FeeSpeed.Normal))
        assertEquals(1.0.kwu, fallback.satPerKwu(FeeSpeed.Slow))
        assertEquals(fallback, rates(null, BitcoinNetwork.Regtest))

        // A regtest server that does have estimates is believed.
        val estimated = checkNotNull(rates(mapOf(1 to 9.0, 6 to 9.0, 144 to 9.0), BitcoinNetwork.Regtest))
        assertEquals(9.0.kwu, estimated.satPerKwu(FeeSpeed.Slow))
    }

    private val Double.kwu: Long get() = (this * 250).toLong()
}
