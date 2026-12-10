package com.swedishfrenchpress.felt.ui.vault

import androidx.compose.ui.geometry.Offset
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsPath
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultState
import com.swedishfrenchpress.felt.ui.theme.CashuMotion
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * The SHRINCS vault's picture, worked out apart from its drawing: where each
 * cell sits, which leaves the comb shows, and when each beat of a spend
 * lands. The twin of iOS `ShrincsUnfold`, value for value; DESIGN.md §5
 * "SHRINCS vault picture" and §6 "Leaf unfold" describe it.
 *
 * The picture is the key at the top, the stateful comb of one-time leaves on
 * the left and the stateless fallback on the right. When a spend is signed
 * the leaf opens: its 64 hash chains come out of it while the phone works,
 * then fold back in, and the leaf's hash climbs the spine to the key.
 */
object ShrincsUnfold {
    // region The picture's own space, in dp

    const val WIDTH = 345f
    const val HEIGHT = 200f

    /** The tree alone, without the band the chains come out into. */
    const val TREE_HEIGHT = 152f

    val key = Offset(180f, 14f)
    val statefulRoot = Offset(92f, 44f)
    val fallbackRoot = Offset(256f, 44f)

    /** Where the two branches' connectors meet under the key. */
    val tee = Offset(180f, 29f)

    const val KEY_SIDE = 11f
    const val ROOT_SIDE = 9f
    const val LEAF_SIDE = 9f
    const val LIVE_LEAF_SIDE = 11f

    const val VISIBLE_LEAVES = 6

    fun fork(slot: Float) = Offset(statefulRoot.x + slot * 11f, statefulRoot.y + 11f + slot * 15.5f)

    fun leaf(slot: Float) = Offset(statefulRoot.x - 17f + slot * 11f, statefulRoot.y + 17f + slot * 15.5f)

    val statefulRun = listOf(statefulRoot, Offset(statefulRoot.x, tee.y), tee, key)
    val fallbackRun = listOf(fallbackRoot, Offset(fallbackRoot.x, tee.y), tee, key)

    /** The way a leaf's hash climbs from slot [slot] up the spine to the stateful root. */
    fun climb(slot: Int): List<Offset> = buildList {
        add(leaf(slot.toFloat()))
        for (step in slot downTo 0) add(fork(step.toFloat()))
        add(statefulRoot)
    }

    // endregion

    // region The 64 chains

    const val CHAIN_COUNT = 64
    const val CHAIN_COLUMNS = 16
    const val CHAIN_SIDE = 5.6f
    private const val CHAIN_PITCH = 10f
    private const val CHAIN_FIRST_ROW = 163f

    /** Where chain [index] stands once out of the leaf: 16 by 4 under the comb. */
    fun chain(index: Int) = Offset(
        leaf(0f).x + (index % CHAIN_COLUMNS) * CHAIN_PITCH,
        CHAIN_FIRST_ROW + (index / CHAIN_COLUMNS) * CHAIN_PITCH,
    )

    const val CHAIN_TOP = CHAIN_FIRST_ROW - CHAIN_SIDE / 2

    /** How dark a chain's cell is for each digit of the signature. */
    val digitInk = listOf(0.22f, 0.45f, 0.72f, 1f)

    /** The digits of a real SHRINCS_L signature, for the catalogue, where nothing is signed. */
    val sampleChainSteps = listOf(
        2, 3, 2, 2, 3, 1, 2, 2, 2, 2, 3, 2, 3, 3, 1, 1,
        2, 0, 1, 1, 2, 3, 1, 2, 2, 3, 1, 2, 2, 1, 2, 3,
        3, 2, 2, 3, 3, 3, 1, 2, 2, 3, 3, 3, 3, 3, 2, 3,
        1, 1, 1, 2, 2, 3, 3, 3, 3, 3, 2, 2, 3, 2, 3, 3,
    )

    /** What a signature's digits add up to (`SWN` in `lib.rs`). */
    const val CHAIN_STEPS_TOTAL = 140

    // endregion

    // region The stateless fallback

    enum class FallbackPart { Trees, Layer1, Layer2 }

    data class FallbackCell(val part: FallbackPart, val order: Int, val center: Offset, val isTreeRoot: Boolean)

    const val FALLBACK_SIDE = 7f

    /** Two rows for the two signing layers, then three rows for the five FORS trees. */
    val fallback: List<FallbackCell> = buildList {
        val columns = 5
        val pitchX = 12.5f
        val pitchY = 11.5f
        val left = fallbackRoot.x - (columns - 1) * pitchX / 2
        val top = fallbackRoot.y + 20f
        listOf(FallbackPart.Layer2, FallbackPart.Layer1).forEachIndexed { row, part ->
            for (column in 0 until columns) {
                add(FallbackCell(part, column, Offset(left + column * pitchX, top + row * pitchY), false))
            }
        }
        val treesTop = top + 2 * pitchY + 5f
        for (row in 0 until 3) {
            for (column in 0 until columns) {
                add(FallbackCell(FallbackPart.Trees, row * columns + column, Offset(left + column * pitchX, treesTop + row * pitchY), row == 0))
            }
        }
    }

    // endregion

    // region The comb's window

    data class Window(val start: Int, val liveSlot: Int?, val hasAbove: Boolean, val hasBelow: Boolean)

    /** The comb slides so the live leaf sits in the fourth slot, except at the two ends. */
    fun window(leaf: Int): Window {
        val last = ShrincsVaultState.MAX_STATEFUL_LEAVES
        val lastStart = last - VISIBLE_LEAVES + 1
        if (leaf > last) return Window(lastStart, null, hasAbove = true, hasBelow = false)
        if (leaf <= 4) return Window(1, max(leaf, 1) - 1, hasAbove = false, hasBelow = true)
        if (leaf >= lastStart + 3) return Window(lastStart, leaf - lastStart, hasAbove = true, hasBelow = false)
        return Window(leaf - 3, 3, hasAbove = true, hasBelow = true)
    }

    fun proofLength(leaf: Int): Int = min(max(leaf, 1), ShrincsVaultState.MAX_STATEFUL_LEAVES - 1)

    // endregion

    // region When each beat lands, in seconds after the spend is signed

    data class Timeline(
        val foldStart: Double,
        val leafTurn: Double,
        val climbStart: Double,
        val climbEnd: Double,
        val rootTurn: Double,
        val pairStart: Double,
        val pairEnd: Double,
        val keyBloom: Double,
        val end: Double,
    ) {
        companion object {
            /** Reduce Motion: no travel, so every cell turns as the spend is signed. */
            val atOnce = Timeline(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.2)
        }
    }

    const val FOLD_LENGTH = 0.3
    const val FOLD_STAGGER = 0.12
    const val UNFOLD_LENGTH = 0.34
    const val UNFOLD_STAGGER = 0.11
    const val TURN_LENGTH = 0.22
    const val FOUND_HOLD = 0.9
    const val REDUCED_FOUND_HOLD = 0.4

    fun timeline(leaf: Int, reduceMotion: Boolean = false): Timeline {
        if (reduceMotion) return Timeline.atOnce
        val slot = window(leaf).liveSlot ?: 0
        val foldStart = 0.5
        val leafTurn = foldStart + 0.26
        val climbStart = leafTurn + 0.12
        val climbEnd = climbStart + (0.3 + length(climb(slot)) / 300.0).coerceIn(0.38, 0.72)
        val pairStart = climbEnd + 0.05
        val pairEnd = pairStart + 0.42
        val keyBloom = pairEnd - 0.05
        return Timeline(foldStart, leafTurn, climbStart, climbEnd, climbEnd - 0.05, pairStart, pairEnd, keyBloom, keyBloom + 0.3)
    }

    fun fallbackTimeline(reduceMotion: Boolean = false): Timeline =
        if (reduceMotion) Timeline.atOnce else Timeline(0.0, 0.0, 0.12, 0.4, 0.44, 0.5, 0.92, 0.87, 1.17)

    fun fallbackSettle(part: FallbackPart): Double = when (part) {
        FallbackPart.Trees -> 0.0
        FallbackPart.Layer1 -> 0.12
        FallbackPart.Layer2 -> 0.24
    }

    /** From signed to the vault saying Sending: the picture plays to the key, then holds. */
    fun holdAfterFound(path: ShrincsPath, reduceMotion: Boolean): Double {
        val timeline = when (path) {
            is ShrincsPath.Stateful -> timeline(path.leaf, reduceMotion)
            ShrincsPath.StatelessFallback -> fallbackTimeline(reduceMotion)
        }
        return timeline.end + if (reduceMotion) REDUCED_FOUND_HOLD else FOUND_HOLD
    }

    // endregion

    // region Curves

    /** The strong ease-out the vault's found cells light on. */
    fun quickOut(t: Double): Double = 1 - (1 - t.coerceIn(0.0, 1.0)).pow(4)

    /** An ease-in-out, for something travelling from one place to another. */
    fun glide(t: Double): Double {
        val u = t.coerceIn(0.0, 1.0)
        return if (u < 0.5) 2 * u * u else 1 - (-2 * u + 2).pow(2) / 2
    }

    /** A rise and a settle, 0 outside its span: the copy reading's lift. */
    fun lift(t: Double): Double = CashuMotion.CopyReading.lift(t)

    // endregion

    // region Runs

    fun length(run: List<Offset>): Double =
        run.zipWithNext().sumOf { (a, b) -> hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble()) }

    fun point(run: List<Offset>, progress: Double): Offset {
        if (run.isEmpty()) return Offset.Zero
        var left = progress.coerceIn(0.0, 1.0) * length(run)
        for ((from, to) in run.zipWithNext()) {
            val span = hypot((to.x - from.x).toDouble(), (to.y - from.y).toDouble())
            if (left <= span) {
                val share = if (span > 0) (left / span).toFloat() else 0f
                return Offset(from.x + (to.x - from.x) * share, from.y + (to.y - from.y) * share)
            }
            left -= span
        }
        return run.last()
    }

    // endregion

    // region Waiting for the network (iOS `ShrincsUnfold.pulse`)

    /**
     * While a sent spend waits, a light climbs the path it signed, from the
     * leaf to the key: every [PULSE_EVERY] until Liquid confirms it, then
     * every [PULSE_EVERY_LATER], paler, while SideSwap does its part on
     * mainnet. Liquid's confirmation is the same light in the found colour,
     * climbing once to stay; it never starts halfway through a climb.
     */
    const val PULSE_CLIMB = 1.8
    const val PULSE_FIRST = 0.5
    const val PULSE_EVERY = 3.2
    const val PULSE_EVERY_LATER = 6.8
    /** The key's ripple, when the found colour reaches it. */
    const val RIPPLE_LENGTH = 0.9
    /** The step ring answers the key's ripple this long after it. */
    const val RING_ANSWER = 0.3

    /** The light's tail: five pieces, each longer and fainter, as shares of the path. */
    val pulseTail: List<Pair<Double, Double>> = listOf(0.04 to 0.85, 0.07 to 0.69, 0.10 to 0.53, 0.13 to 0.37, 0.16 to 0.21)

    /** The path a spend signed, from its leaf to the key. */
    fun signedPath(slot: Int, stateless: Boolean): List<Offset> =
        if (stateless) fallbackRun else climb(slot) + statefulRun.drop(1)

    /** How far along [signedPath] its branch root sits: the light glints it there. */
    fun rootShare(slot: Int, stateless: Boolean): Double {
        if (stateless) return 0.0
        val whole = length(signedPath(slot, false))
        return if (whole > 0) length(climb(slot)) / whole else 0.0
    }

    /** Where the waiting light is: its head along the path, 0 to 1, and how far through its climb. */
    data class Light(val head: Double, val along: Double, val later: Boolean)

    /**
     * Where the light is, [t] seconds after the spend was sent, or null
     * between climbs. [lit] is when Liquid's own climb began, if it has;
     * after it the climbs are slower and [Light.later]. The confirmation's
     * climb itself is not one of these.
     */
    fun pulse(t: Double, lit: Double?): Light? {
        if (lit != null && t >= lit) {
            val since = t - lit
            val k = floor(since / PULSE_EVERY_LATER)
            if (k < 1) return null
            val along = (since - k * PULSE_EVERY_LATER) / PULSE_CLIMB
            return if (along < 1) Light(climbCurve(along), along, later = true) else null
        }
        if (t < PULSE_FIRST) return null
        val start = PULSE_FIRST + floor((t - PULSE_FIRST) / PULSE_EVERY) * PULSE_EVERY
        val along = (t - start) / PULSE_CLIMB
        return if (along < 1) Light(climbCurve(along), along, later = false) else null
    }

    /** When Liquid's climb starts, for a confirmation [t] seconds after sending: then, or as the climb under way ends. */
    fun litStart(t: Double): Double {
        if (t < PULSE_FIRST) return t
        val start = PULSE_FIRST + floor((t - PULSE_FIRST) / PULSE_EVERY) * PULSE_EVERY
        return if (t < start + PULSE_CLIMB) start + PULSE_CLIMB else t
    }

    /** When the next climb starts after [t], so the picture's clock can rest between them. */
    fun nextPulse(t: Double, lit: Double? = null): Double {
        if (lit != null && t >= lit) {
            val k = maxOf(ceil((t - lit) / PULSE_EVERY_LATER), 1.0)
            return lit + k * PULSE_EVERY_LATER
        }
        return if (t < PULSE_FIRST) PULSE_FIRST else PULSE_FIRST + ceil((t - PULSE_FIRST) / PULSE_EVERY) * PULSE_EVERY
    }

    /** The light's curve: a strong ease-in-out, cubic-bezier(0.77, 0, 0.175, 1). */
    fun climbCurve(t: Double): Double = bezier(t, 0.77, 0.0, 0.175, 1.0)

    /** A CSS cubic-bezier from (0, 0) to (1, 1), solved for x by halving. */
    fun bezier(x: Double, x1: Double, y1: Double, x2: Double, y2: Double): Double {
        if (x <= 0) return 0.0
        if (x >= 1) return 1.0
        fun at(t: Double, a: Double, b: Double): Double {
            val u = 1 - t
            return 3 * u * u * t * a + 3 * u * t * t * b + t * t * t
        }
        var low = 0.0
        var high = 1.0
        var t = x
        repeat(30) {
            if (at(t, x1, x2) < x) low = t else high = t
            t = (low + high) / 2
        }
        return at(t, y1, y2)
    }

    // endregion

    // region The flicker

    fun flickerInterval(reduceMotion: Boolean): Double = if (reduceMotion) 0.45 else 0.09

    /** Which [count] of [among] cells are lit at [seconds]: the same ones for a whole interval. */
    fun flicker(seconds: Double, among: Int, count: Int, reduceMotion: Boolean): Set<Int> {
        if (among <= 0) return emptySet()
        val tick = max(seconds / flickerInterval(reduceMotion), 0.0).toLong()
        var state = tick * -0x61c8864680b583ebL
        val lit = HashSet<Int>()
        while (lit.size < min(count, among)) {
            state += -0x61c8864680b583ebL
            var z = state
            z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
            z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
            lit.add(java.lang.Long.remainderUnsigned(z xor (z ushr 31), among.toLong()).toInt())
        }
        return lit
    }

    // endregion
}
