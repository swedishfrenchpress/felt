package com.swedishfrenchpress.felt.Core.Bitcoin

import kotlin.math.ceil

/** The three speeds the review offers, each tied to a confirmation target. */
enum class FeeSpeed(
    val title: String,
    val detail: String,
    val targetBlocks: Int,
) {
    Fast("Fast", "About 10 minutes", targetBlocks = 1),
    Normal("Normal", "About 1 hour", targetBlocks = 6),
    Slow("Slow", "About 1 day", targetBlocks = 144);

    companion object {
        val Default = Normal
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
     * for its block: about ten minutes at the fast rate, an hour at the
     * normal one, a day below that.
     */
    fun usualWaitMillis(feeSats: Long, virtualBytes: Long): Long {
        // The fee for each 1000 weight units, the unit the rates are kept in.
        val rate = feeSats.toDouble() * 250.0 / virtualBytes.toDouble()
        return when {
            rate >= satPerKwu(FeeSpeed.Fast) -> TEN_MINUTES_MS
            rate >= satPerKwu(FeeSpeed.Normal) -> 6 * TEN_MINUTES_MS
            else -> 144 * TEN_MINUTES_MS
        }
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
    private const val KWU_PER_VB = 250.0
    private val regtestSatPerVb = mapOf(FeeSpeed.Fast to 5.0, FeeSpeed.Normal to 2.0, FeeSpeed.Slow to 1.0)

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
        val slow = satPerVb.getValue(FeeSpeed.Slow).coerceAtLeast(MIN_SAT_PER_VB)
        val normal = satPerVb.getValue(FeeSpeed.Normal).coerceAtLeast(slow)
        val fast = satPerVb.getValue(FeeSpeed.Fast).coerceAtLeast(normal)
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

    private fun satPerKwu(satPerVb: Double): Long = ceil(satPerVb * KWU_PER_VB).toLong()
}
