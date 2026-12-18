package com.swedishfrenchpress.felt.Core.Bitcoin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    /**
     * SHRINCSnet makes a block every two and a half minutes, so its speeds
     * say so, and a payment's usual wait is counted in its blocks.
     */
    @Test
    fun speedsFollowTheNetworksBlockTime() {
        val interval = BitcoinNetwork.Shrincsnet.blockIntervalMillis
        assertEquals(150_000L, interval)
        assertEquals(
            listOf("About 3 minutes", "About 15 minutes", "About 6 hours"),
            FeeSpeed.entries.map { it.detail(interval) },
        )
        assertEquals(
            FeeSpeed.entries.map { it.detail },
            FeeSpeed.entries.map { it.detail(BitcoinNetwork.Bitcoin.blockIntervalMillis) },
        )
        // 3, 2 and 1 sat/vB.
        val rates = FeeRates(mapOf(FeeSpeed.Fast to 750L, FeeSpeed.Normal to 500L, FeeSpeed.Slow to 250L))
        assertEquals(150_000L, rates.usualWaitMillis(feeSats = 300, virtualBytes = 100, blockIntervalMillis = interval))
        assertEquals(900_000L, rates.usualWaitMillis(feeSats = 200, virtualBytes = 100, blockIntervalMillis = interval))
        assertEquals(21_600_000L, rates.usualWaitMillis(feeSats = 100, virtualBytes = 100, blockIntervalMillis = interval))
        assertEquals(600_000L, rates.usualWaitMillis(feeSats = 300, virtualBytes = 100))
        assertEquals(86_400_000L, rates.usualWaitMillis(feeSats = 100, virtualBytes = 100))
        val histogram = MempoolHistogram(listOf(MempoolHistogram.Band(floor = 5.0, vsize = 1_500_000.0)))
        assertEquals(300_000L, histogram.usualWaitMillis(feeRate = 1.0, blockIntervalMillis = interval))
    }

    /** SHRINCSnet's server has only `/v1/fees/precise`, and its rates are held to Signet's ceiling. */
    @Test
    fun shrincsnetReadsPreciseFeesUnderTheSignetCeiling() {
        val estimates = FeeEstimates.decodeMempoolPrecise(
            "{\"fastestFee\":1,\"halfHourFee\":0.5,\"hourFee\":0.1,\"economyFee\":0.1,\"minimumFee\":0.1}",
        )
        val selected = checkNotNull(rates(estimates, BitcoinNetwork.Shrincsnet))
        FeeSpeed.entries.forEach { assertEquals(250L, selected.satPerKwu(it)) }
        val high = checkNotNull(rates(mapOf(1 to 50.0, 6 to 40.0, 144 to 30.0), BitcoinNetwork.Shrincsnet))
        FeeSpeed.entries.forEach { assertEquals(1_250L, high.satPerKwu(it)) }
    }

    @Test
    fun aRateNeverGoesUnderOneSatPerVbyte() {
        val selected = checkNotNull(rates(mapOf(1 to 0.4, 6 to 0.2, 144 to 0.1)))
        FeeSpeed.entries.forEach { assertEquals(250L, selected.satPerKwu(it)) }
    }

    @Test
    fun signetRatesAreHeldToTheCeiling() {
        // blockstream.info's Signet estimates on 2026-12-08.
        val selected = checkNotNull(
            rates(mapOf(1 to 1999.408, 6 to 1999.408, 25 to 1999.408, 144 to 0.1), BitcoinNetwork.Signet),
        )
        // 5 sat/vB is 1,250 sat per 1000 weight units.
        assertEquals(1_250L, selected.satPerKwu(FeeSpeed.Fast))
        assertEquals(1_250L, selected.satPerKwu(FeeSpeed.Normal))
        assertEquals(250L, selected.satPerKwu(FeeSpeed.Slow))
    }

    @Test
    fun theSignetCeilingLeavesOtherNetworksAlone() {
        val selected = checkNotNull(rates(mapOf(1 to 1999.408, 6 to 1999.408, 144 to 0.1), BitcoinNetwork.Bitcoin))
        assertEquals(499_852L, selected.satPerKwu(FeeSpeed.Fast))
        assertEquals(499_852L, selected.satPerKwu(FeeSpeed.Normal))
        assertEquals(250L, selected.satPerKwu(FeeSpeed.Slow))
    }

    @Test
    fun extremeRatesAreClampedToMainnetCeilingWithoutOverflow() {
        val selected = checkNotNull(
            rates(mapOf(1 to 1e300, 6 to 100_000.0, 144 to 6_000.0), BitcoinNetwork.Bitcoin),
        )
        val expectedCap = FeeEstimates.MAX_SAT_PER_VB.kwu
        assertEquals(expectedCap, selected.satPerKwu(FeeSpeed.Fast))
        assertEquals(expectedCap, selected.satPerKwu(FeeSpeed.Normal))
        assertEquals(expectedCap, selected.satPerKwu(FeeSpeed.Slow))
        assertNull(rates(mapOf(1 to Double.POSITIVE_INFINITY, 6 to Double.NaN)))
    }

    @Test
    fun preparedSendFlagsUnusuallyHighFees() {
        assertFalse(PreparedSend(1L, "bc1qtest", amountSats = 100_000L, feeSats = 5_000L).hasUnusuallyHighFee)
        assertTrue(PreparedSend(2L, "bc1qtest", amountSats = 100_000L, feeSats = 25_000L).hasUnusuallyHighFee)
        assertTrue(PreparedSend(3L, "bc1qtest", amountSats = 10_000_000L, feeSats = 100_000L).hasUnusuallyHighFee)
        assertFalse(PreparedSend(4L, "bc1qtest", amountSats = 1_000L, feeSats = 4_999L).hasUnusuallyHighFee)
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

    @Test
    fun decodesEsploraFeeEstimates() {
        val json = """{"1":1.707,"6":0.413,"144":0.2,"0":5,"bad":2,"10":-1}"""
        assertEquals(mapOf(1 to 1.707, 6 to 0.413, 144 to 0.2), FeeEstimates.decodeEsplora(json))
    }

    @Test
    fun decodesMempoolPreciseFees() {
        val json = """{"fastestFee":12.5,"halfHourFee":8.1,"hourFee":4.25,"economyFee":1.5,"minimumFee":0.5}"""
        val estimates = FeeEstimates.decodeMempoolPrecise(json)
        assertEquals(mapOf(1 to 12.5, 3 to 8.1, 6 to 4.25, 144 to 1.5, 1008 to 0.5), estimates)
        val selected = checkNotNull(rates(estimates))
        assertEquals(3_125L, selected.satPerKwu(FeeSpeed.Fast))
        assertEquals(1_063L, selected.satPerKwu(FeeSpeed.Normal))
        assertEquals(375L, selected.satPerKwu(FeeSpeed.Slow))
    }

    // region The queue ahead, from the mempool

    @Test
    fun decodesEsplorasHistogramHighestFirst() {
        val json = """{"count":3,"vsize":900,"total_fee":1,"fee_histogram":[[1.0,500],[12.5,100],[3.0,300]]}"""
        val histogram = MempoolHistogram.decodeEsplora(json)
        assertEquals(listOf(12.5, 3.0, 1.0), histogram.bands.map { it.floor })
        assertEquals(listOf(100.0, 300.0, 500.0), histogram.bands.map { it.vsize })
    }

    @Test
    fun aQuietMempoolMeansTheNextBlock() {
        val histogram = MempoolHistogram(
            listOf(
                MempoolHistogram.Band(20.0, 100_000.0),
                MempoolHistogram.Band(5.0, 200_000.0),
                MempoolHistogram.Band(1.0, 300_000.0),
            ),
        )
        assertEquals(1, histogram.blocksUntilMined(1.0))
        assertEquals(10 * 60_000L, histogram.usualWaitMillis(1.0))
    }

    @Test
    fun aBusyMempoolPutsALowFeeSeveralBlocksBack() {
        val histogram = MempoolHistogram(
            listOf(
                MempoolHistogram.Band(20.0, 500_000.0),
                MempoolHistogram.Band(5.0, 2_000_000.0),
                MempoolHistogram.Band(1.0, 3_000_000.0),
            ),
        )
        assertEquals(2_500_000.0 + 3_000_000.0 * (5.0 - 2.0) / (5.0 - 1.0), histogram.vsizeAhead(2.0), 1.0)
        assertEquals(5, histogram.blocksUntilMined(2.0))
        assertEquals(1, histogram.blocksUntilMined(25.0))
    }

    @Test
    fun paymentsAtTheSameFloorAsOursAreNotCountedAhead() {
        val histogram = MempoolHistogram(
            listOf(
                MempoolHistogram.Band(10.0, 400_000.0),
                MempoolHistogram.Band(2.0, 1_500_000.0),
                MempoolHistogram.Band(1.0, 9_000_000.0),
            ),
        )
        assertEquals(400_000.0 + 1_500_000.0, histogram.vsizeAhead(2.0), 1.0)
        assertEquals(2, histogram.blocksUntilMined(2.0))
    }

    @Test
    fun theTopBandHasNoCeilingSoNothingInItCountsAhead() {
        val histogram = MempoolHistogram(listOf(MempoolHistogram.Band(50.0, 3_000_000.0)))
        assertEquals(1, histogram.blocksUntilMined(60.0))
        assertEquals(1, histogram.blocksUntilMined(50.0))
    }

    @Test
    fun extremeMempoolHistogramVsizeCapsBlocksUntilMined() {
        val histogram = MempoolHistogram(listOf(MempoolHistogram.Band(10.0, 1e14)))
        assertEquals(MempoolHistogram.MAX_BLOCKS_UNTIL_MINED, histogram.blocksUntilMined(1.0))
    }

    // endregion

    private val Double.kwu: Long get() = (this * 250).toLong()
}
