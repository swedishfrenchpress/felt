package com.swedishfrenchpress.felt.Core.Bitcoin

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** The three speeds the review offers, each tied to a confirmation target. */
enum class FeeSpeed(
    val title: String,
    val targetBlocks: Int,
) {
    Fast("Fast", targetBlocks = 1),
    Normal("Normal", targetBlocks = 6),
    Slow("Slow", targetBlocks = 144);

    /** How long a payment at this speed usually waits on a network with ten-minute blocks. */
    val detail: String
        get() = detail(TEN_MINUTES_MS)

    /**
     * How long a payment at this speed usually waits: its target in blocks,
     * at the network's block time. "About 10 minutes" on Bitcoin, "About 3
     * minutes" on SHRINCSnet.
     */
    fun detail(blockIntervalMillis: Long): String = "About " + duration(targetBlocks * blockIntervalMillis)

    companion object {
        val Default = Normal
        private const val TEN_MINUTES_MS = 10 * 60_000L

        /** "3 minutes", "1 hour", "6 hours", "1 day": rounded to its largest whole unit. */
        fun duration(millis: Long): String {
            val seconds = millis / 1000.0
            val minutes = Math.round(seconds / 60).toInt()
            if (minutes < 60) return if (minutes == 1) "1 minute" else "$minutes minutes"
            val hours = Math.round(seconds / 3600).toInt()
            if (hours < 24) return if (hours == 1) "1 hour" else "$hours hours"
            val days = Math.round(seconds / 86_400).toInt()
            return if (days == 1) "1 day" else "$days days"
        }
    }
}

/**
 * A fee rate for each speed, in satoshis per 1000 weight units, the unit the
 * wallet engine builds with (1 sat/vB is 250).
 */
data class FeeRates(private val satPerKwu: Map<FeeSpeed, Long>) {
    init {
        require(FeeSpeed.entries.all { it in satPerKwu }) { "A fee rate is needed for every speed." }
    }

    fun satPerKwu(speed: FeeSpeed): Long = satPerKwu.getValue(speed)

    /**
     * How long a payment that paid [feeSats] for [virtualBytes] usually waits
     * for its block, by its speed alone: its speed's target in blocks at
     * [blockIntervalMillis], so about ten minutes at the fast rate, an hour
     * at the normal one, a day below that, with ten-minute blocks.
     */
    fun usualWaitMillis(feeSats: Long, virtualBytes: Long, blockIntervalMillis: Long = TEN_MINUTES_MS): Long {
        // The fee for each 1000 weight units, the unit the rates are kept in.
        val rate = feeSats.toDouble() * 250.0 / virtualBytes.toDouble()
        val speed = when {
            rate >= satPerKwu(FeeSpeed.Fast) -> FeeSpeed.Fast
            rate >= satPerKwu(FeeSpeed.Normal) -> FeeSpeed.Normal
            else -> FeeSpeed.Slow
        }
        return speed.targetBlocks * blockIntervalMillis
    }

    private companion object {
        const val TEN_MINUTES_MS = 10 * 60_000L
    }
}

/**
 * Turns the server's fee estimates (confirmation target in blocks to sat/vB)
 * into a rate per speed. The app never guesses a fee on Bitcoin or Signet:
 * no estimates means no rates. Regtest servers have no estimates to give, so
 * it alone falls back to fixed rates (PRODUCT.md, Fees).
 */
object FeeEstimates {
    const val MIN_SAT_PER_VB = 1.0

    /** Upper sanity bound on sat/vB rates for Bitcoin mainnet and Regtest. */
    const val MAX_SAT_PER_VB = 5_000.0

    /**
     * The most the wallet pays per virtual byte on Signet, whatever a server
     * says (iOS `FeeRates.signetCeilingSatPerVb`). Signet's blocks have room
     * to spare, but a few of its payments pay thousands of sat/vB, and a
     * server's estimator can follow them: in December 2026 blockstream.info
     * answered about 2,000 sat/vB, which priced a vault's move-back at over
     * 2 million sat. 5 sat/vB keeps a move-back of the smallest vault
     * (10,000 sat) worth doing.
     */
    const val SIGNET_CEILING_SAT_PER_VB = 5.0
    private const val KWU_PER_VB = 250.0
    private val regtestSatPerVb = mapOf(FeeSpeed.Fast to 5.0, FeeSpeed.Normal to 2.0, FeeSpeed.Slow to 1.0)
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class MempoolPreciseBody(
        val fastestFee: Double? = null,
        val halfHourFee: Double? = null,
        val hourFee: Double? = null,
        val economyFee: Double? = null,
        val minimumFee: Double? = null,
    )

    /** Reads Esplora's `GET /fee-estimates`: `{"1": 12.5, "6": 4.2, "144": 1.0, ...}`. */
    fun decodeEsplora(text: String): Map<Int, Double> =
        json.decodeFromString<Map<String, Double>>(text)
            .mapNotNull { (key, rate) ->
                val target = key.toIntOrNull()
                if (target != null && target > 0 && rate.isFinite() && rate > 0.0) target to rate else null
            }
            .toMap()

    /**
     * Reads mempool.space's `GET /v1/fees/precise`, mapping its named speeds
     * to the same confirmation targets its Esplora-compatible route uses.
     */
    fun decodeMempoolPrecise(text: String): Map<Int, Double> {
        val body = json.decodeFromString<MempoolPreciseBody>(text)
        return listOfNotNull(
            body.fastestFee?.let { 1 to it },
            body.halfHourFee?.let { 3 to it },
            body.hourFee?.let { 6 to it },
            body.economyFee?.let { 144 to it },
            body.minimumFee?.let { 1008 to it },
        )
            .filter { (_, rate) -> rate.isFinite() && rate > 0.0 }
            .toMap()
    }

    fun select(estimates: Map<Int, Double>?, network: BitcoinNetwork): FeeRates? {
        val usable = estimates.orEmpty().filter { (target, rate) -> target > 0 && rate.isFinite() && rate > 0.0 }
        val satPerVb = if (usable.isEmpty()) {
            if (network != BitcoinNetwork.Regtest) return null
            regtestSatPerVb
        } else {
            FeeSpeed.entries.associateWith { speed -> rate(usable, speed.targetBlocks) }
        }
        // A faster speed never pays less than a slower one, whatever the
        // server's numbers say.
        val ceiling = if (network.isSignet) SIGNET_CEILING_SAT_PER_VB else MAX_SAT_PER_VB
        val slow = satPerVb.getValue(FeeSpeed.Slow).coerceAtMost(ceiling).coerceAtLeast(MIN_SAT_PER_VB)
        val normal = satPerVb.getValue(FeeSpeed.Normal).coerceAtMost(ceiling).coerceAtLeast(slow)
        val fast = satPerVb.getValue(FeeSpeed.Fast).coerceAtMost(ceiling).coerceAtLeast(normal)
        return FeeRates(
            mapOf(
                FeeSpeed.Fast to satPerKwu(fast),
                FeeSpeed.Normal to satPerKwu(normal),
                FeeSpeed.Slow to satPerKwu(slow),
            ),
        )
    }

    /**
     * The estimate for [target], or for the nearest target the server did
     * list: a quicker one first (it pays at least as much), else a slower one.
     */
    private fun rate(estimates: Map<Int, Double>, target: Int): Double {
        estimates[target]?.let { return it }
        val quicker = estimates.keys.filter { it < target }.maxOrNull()
        val slower = estimates.keys.filter { it > target }.minOrNull()
        return estimates.getValue(checkNotNull(quicker ?: slower))
    }

    internal fun satPerKwu(satPerVb: Double): Long {
        if (!satPerVb.isFinite()) return (MIN_SAT_PER_VB * KWU_PER_VB).toLong()
        val clamped = satPerVb.coerceIn(MIN_SAT_PER_VB, MAX_SAT_PER_VB)
        return ceil(clamped * KWU_PER_VB).toLong()
    }
}

/**
 * The payments waiting for a block, by fee rate: what decides which block a
 * payment gets into. Miners fill each block with the best-paying payments
 * first, so the space taken by those paying more than ours is the queue
 * ahead of it.
 */
data class MempoolHistogram(
    /**
     * Fee rate floor in sat/vB, highest first, and the vB of payments paying
     * at least that floor and less than the floor above it (the first band
     * has no ceiling). Esplora's `fee_histogram`.
     */
    val bands: List<Band>,
) {
    data class Band(val floor: Double, val vsize: Double)

    /**
     * The vB paying more than [feeRate] sat/vB. In the band that holds
     * [feeRate], the share above it is taken as spread evenly across the band.
     */
    fun vsizeAhead(feeRate: Double): Double {
        var ahead = 0.0
        var ceiling: Double? = null
        for (band in bands) {
            if (band.floor > feeRate) {
                ahead += band.vsize
            } else {
                val top = ceiling
                if (top != null && top > band.floor) {
                    ahead += band.vsize * min(1.0, max(0.0, (top - feeRate) / (top - band.floor)))
                }
                break
            }
            ceiling = band.floor
        }
        return ahead
    }

    /**
     * Which coming block a payment at [feeRate] sat/vB gets into, if no
     * better-paying payment arrives first: 1 for the next one.
     */
    fun blocksUntilMined(feeRate: Double): Int {
        val ahead = vsizeAhead(feeRate)
        if (!ahead.isFinite() || ahead < 0.0) return MAX_BLOCKS_UNTIL_MINED
        val blocks = ahead / BLOCK_VSIZE
        if (!blocks.isFinite() || blocks >= MAX_BLOCKS_UNTIL_MINED.toDouble()) return MAX_BLOCKS_UNTIL_MINED
        return blocks.toInt() + 1
    }

    /** How long until that block, from now, at [blockIntervalMillis] a block. */
    fun usualWaitMillis(feeRate: Double, blockIntervalMillis: Long = BLOCK_INTERVAL_MILLIS): Long =
        blocksUntilMined(feeRate).toLong() * blockIntervalMillis

    companion object {
        /** A block holds about this much, in vB. */
        const val BLOCK_VSIZE: Double = 1_000_000.0

        /**
         * A block comes about this often on Bitcoin and Signet. A network's
         * own is [BitcoinNetwork.blockIntervalMillis].
         */
        const val BLOCK_INTERVAL_MILLIS: Long = 10 * 60_000L

        /** Cap ETA calculations at 10,000 blocks (~70 days). */
        const val MAX_BLOCKS_UNTIL_MINED: Int = 10_000

        @Serializable
        private data class Body(
            @SerialName("fee_histogram")
            val feeHistogram: List<List<Double>>,
        )

        private val json = Json { ignoreUnknownKeys = true }

        /** Reads Esplora's `GET /mempool`: `{"fee_histogram": [[rate, vsize], ...]}`. */
        fun decodeEsplora(text: String): MempoolHistogram {
            val body = json.decodeFromString<Body>(text)
            val bands = body.feeHistogram
                .filter { it.size == 2 && it[0].isFinite() && it[1].isFinite() && it[1] >= 0.0 && it[1] <= 1e15 }
                .map { Band(floor = it[0], vsize = it[1]) }
                .sortedByDescending { it.floor }
            return MempoolHistogram(bands)
        }
    }
}
