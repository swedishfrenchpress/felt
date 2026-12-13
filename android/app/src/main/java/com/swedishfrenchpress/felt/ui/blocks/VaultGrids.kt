package com.swedishfrenchpress.felt.ui.blocks

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.AppTheme
import com.swedishfrenchpress.felt.ui.theme.FeltTheme
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** One cell of the vault's grid: its row and column. */
data class GridCell(val row: Int, val column: Int)

/**
 * The vault's 79 secrets as felt draws them: nine rows of nine rounded
 * squares, the last row of seven centred, with a padlock drawn in its own
 * cells one tone brighter. The twin of iOS `VaultGuardGrid`'s constants.
 */
object VaultGrid {
    const val COUNT = 79

    /** The padlock: the shackle on rows 1 to 3, the body on 4 to 7, the keyhole in its middle. */
    val lockRows = listOf(
        ".........",
        "...###...",
        "..#...#..",
        "..#...#..",
        ".#######.",
        ".###.###.",
        ".###.###.",
        ".#######.",
        ".........",
    )

    /** The padlock open: the shackle's right leg lifted clear of the body. */
    val openRows = listOf(
        "...###...",
        "..#...#..",
        "..#...#..",
        "..#......",
        ".#######.",
        ".###.###.",
        ".###.###.",
        ".#######.",
        ".........",
    )

    /** The grid's ink, and the padlock's, one tone brighter. */
    const val REST = 0.26f
    const val LOCK_REST = 0.5f

    const val BLINK_LENGTH = 0.72
    const val LOCK_IN_LENGTH = 1.1
    const val ROW_STAGGER = 0.04

    /** The cells fade in over this long when the grid first takes the strip's place. */
    const val ENTER_LENGTH = 0.7

    /** Precomputed cell positions (0..78) so 90 Hz Canvas frames allocate nothing. */
    private val cachedPositions: Array<GridCell> = Array(COUNT) { index ->
        val row = index / 9
        GridCell(row, if (row < 8) index % 9 else index - 72 + 1)
    }

    private val cachedLockMask: BooleanArray = BooleanArray(COUNT) { index ->
        val cell = cachedPositions[index]
        lockRows[cell.row][cell.column] == '#'
    }

    private val cachedOpenMask: BooleanArray = BooleanArray(COUNT) { index ->
        val cell = cachedPositions[index]
        openRows[cell.row][cell.column] == '#'
    }

    /** Where a cell sits: nine rows of nine, the 79th ending a short last row of seven, centred under columns 1 to 7. */
    fun position(index: Int): GridCell =
        if (index in cachedPositions.indices) cachedPositions[index]
        else {
            val row = index / 9
            GridCell(row, if (row < 8) index % 9 else index - 72 + 1)
        }

    fun isLock(index: Int, rows: List<String> = lockRows): Boolean = when {
        rows === lockRows && index in cachedLockMask.indices -> cachedLockMask[index]
        rows === openRows && index in cachedOpenMask.indices -> cachedOpenMask[index]
        else -> {
            val cell = position(index)
            rows[cell.row][cell.column] == '#'
        }
    }

    /** How far a cell's own fade-in has come, [seconds] after the grid came in: hashed, so they come in scattered. */
    internal fun seen(index: Int, seconds: Double): Float {
        val since = seconds - ((index * 37) % 23) / 23.0 * 0.5
        return min(1.0, max(0.0, since / 0.26)).toFloat()
    }
}

/** Where a cell of the vault's 79 sits (iOS `VaultGuardGridPosition`). */
object VaultGuardGridPosition {
    fun of(index: Int): GridCell = VaultGrid.position(index)
}

/**
 * The check grid's shape and clock (iOS `CheckGrid`'s constants): a check
 * drawn in the vault's cells, lit in the order a check is drawn.
 */
object CheckGridSpec {
    val checkRows = listOf(
        ".........",
        ".........",
        ".......#.",
        "......##.",
        ".....##..",
        ".##.##...",
        "..###....",
        "...#.....",
        ".........",
    )

    /** The check's cells in the order a check is drawn: down the short leg, then up the long one. Cell index to its place in the stroke. */
    val strokeOrder: Map<Int, Int> = run {
        val cells = (0 until VaultGrid.COUNT).filter { VaultGrid.isLock(it, checkRows) }
        val sorted = cells.sortedWith { a, b ->
            val pa = VaultGrid.position(a)
            val pb = VaultGrid.position(b)
            when {
                pa.column != pb.column -> pa.column.compareTo(pb.column)
                pa.column <= 3 -> pa.row.compareTo(pb.row)
                else -> pb.row.compareTo(pa.row)
            }
        }
        sorted.withIndex().associate { (order, index) -> index to order }
    }

    const val SIZE_DP = 108
    const val ENTER_LENGTH = VaultGrid.ENTER_LENGTH
    const val TOP_UP_LENGTH = 0.3

    /** The check starts halfway through the top-up, as a found block turns (`blockTurn`). */
    const val TURN_DELAY = 0.15
    const val STROKE_STAGGER = VaultGrid.ROW_STAGGER
    const val CELL_TURN = 0.24

    /** From the block being found to the last cell of the check lit, in seconds. */
    val landLength: Double
        get() = TURN_DELAY + (strokeOrder.size - 1) * STROKE_STAGGER + CELL_TURN

    /**
     * A marked check's ink, and when its first cell takes it: while the cells
     * are still coming in, so the check is there as they settle.
     */
    const val MARK_INK = 0.95f
    const val MARK_DELAY = 0.3

    /** From the grid coming in to the last cell of a marked check inked, in seconds. */
    val markLength: Double
        get() = MARK_DELAY + (strokeOrder.size - 1) * STROKE_STAGGER + CELL_TURN

    /** 0 to 1 for one of the check's cells taking its ink, [since] seconds after a marked grid came in. */
    fun markProgress(since: Double, order: Int): Double =
        strongEaseOut(((since - (MARK_DELAY + order * STROKE_STAGGER)) / CELL_TURN).coerceIn(0.0, 1.0))

    /** The app's strong ease-out, near enough for a canvas: a quartic out. */
    fun strongEaseOut(u: Double): Double = 1 - (1 - u).pow(4)
}

// region Drawing

/** The grid's pitch and cell, centred in the canvas. */
private class GridLayout(size: Size, cellShare: Float) {
    val pitch = min(size.width, size.height) / 9f
    val cell = pitch * cellShare
    val origin = Offset((size.width - pitch * 9) / 2, (size.height - pitch * 9) / 2)

    fun center(index: Int): Offset {
        val cell = VaultGrid.position(index)
        return Offset(origin.x + (cell.column + 0.5f) * pitch, origin.y + (cell.row + 0.5f) * pitch)
    }
}

private fun DrawScope.square(center: Offset, side: Float, color: Color) {
    drawRoundRect(
        color = color,
        topLeft = Offset(center.x - side / 2, center.y - side / 2),
        size = Size(side, side),
        cornerRadius = CornerRadius(side * 0.28f),
    )
}

/**
 * A clock that ticks every frame only while something on the grid moves:
 * nothing is redrawn between blocks.
 */
private class GridClock(private val scope: CoroutineScope) {
    var now by mutableLongStateOf(System.nanoTime())
    private var run by mutableIntStateOf(0)
    private var job: Job? = null

    /** Runs the clock for [seconds], cancelling any prior loop, then calls [done] if no later run took over. */
    fun run(seconds: Double, done: () -> Unit = {}) {
        run += 1
        val mine = run
        job?.cancel()
        job = scope.launch {
            val end = System.nanoTime() + (seconds * 1e9).toLong()
            while (System.nanoTime() < end) {
                withFrameNanos { now = System.nanoTime() }
            }
            now = System.nanoTime()
            if (run == mine) done()
        }
    }
}

private fun secondsBetween(fromNanos: Long, toNanos: Long): Double = (toNanos - fromNanos) / 1e9

// endregion

/**
 * The vault's 79 secrets once its own block has left the strip, with a
 * padlock drawn one tone brighter by the cells it covers. Still between
 * blocks. When a block arrives the cells blink as they did while searching,
 * then the padlock lights once and fades back: the vault holding again. The
 * twin of iOS `VaultGuardGrid`.
 */
@Composable
fun VaultGuardGrid(newestHeight: Long?, modifier: Modifier = Modifier) {
    val reduceMotion = rememberReducedMotion()
    val still = reduceMotion || LocalInspectionMode.current
    val theme = FeltTheme.feltTheme
    val tones = rememberBlockTones()
    val ink = blockInk()
    val scope = rememberCoroutineScope()
    val clock = remember { GridClock(scope) }
    var appeared by remember { mutableStateOf<Long?>(null) }
    var pulsed by remember { mutableStateOf<Long?>(null) }
    var lastHeight by remember { mutableStateOf(newestHeight) }

    LaunchedEffect(Unit) {
        if (still) return@LaunchedEffect
        appeared = System.nanoTime()
        clock.run(VaultGrid.ENTER_LENGTH + 0.12 + VaultGrid.LOCK_IN_LENGTH + 0.4) { appeared = null }
    }
    LaunchedEffect(newestHeight) {
        val old = lastHeight
        lastHeight = newestHeight
        if (still || old == null || newestHeight == old) return@LaunchedEffect
        pulsed = System.nanoTime()
        appeared = null
        clock.run(VaultGrid.BLINK_LENGTH + VaultGrid.LOCK_IN_LENGTH + 0.4) { pulsed = null }
    }

    Canvas(modifier.size(CheckGridSpec.SIZE_DP.dp).clearAndSetSemantics { }) {
        val grid = GridLayout(size, 0.58f)
        val now = clock.now
        val blink = pulsed?.let { secondsBetween(it, now) } ?: Double.POSITIVE_INFINITY
        val lit = if (blink < VaultGrid.BLINK_LENGTH) flicker(now) else emptySet()
        // The padlock lights once after the blink, or after the grid comes in.
        val lockInStart = pulsed?.let { secondsBetween(it, now) - VaultGrid.BLINK_LENGTH }
            ?: appeared?.let { secondsBetween(it, now) - (VaultGrid.ENTER_LENGTH + 0.12) }
        for (index in 0 until VaultGrid.COUNT) {
            val row = VaultGrid.position(index).row
            val isLock = VaultGrid.isLock(index)
            var alpha = if (isLock) VaultGrid.LOCK_REST else VaultGrid.REST
            var rise = 0f
            appeared?.let { alpha *= VaultGrid.seen(index, secondsBetween(it, now)) }
            val blinking = index in lit
            if (blinking) alpha = 1f
            if (isLock && lockInStart != null) {
                val u = (lockInStart - row * VaultGrid.ROW_STAGGER) / VaultGrid.LOCK_IN_LENGTH
                if (u > 0 && u < 1) {
                    rise = (if (u < 0.22) u / 0.22 else 1 - (u - 0.22) / 0.78).toFloat()
                    alpha += (1 - alpha) * rise
                }
            }
            val center = grid.center(index)
            if (theme == AppTheme.Tulip) {
                // A blinking bud flowers pink; the padlock blushes pink as it lights.
                val petal = Tulip.petal(tones.dark)
                drawThemeCell(theme, center, grid.cell, if (blinking) petal else ink.copy(alpha = alpha))
                if (rise > 0f) drawThemeCell(theme, center, grid.cell, petal.copy(alpha = rise))
            } else {
                drawThemeCell(theme, center, grid.cell, ink.copy(alpha = alpha))
            }
        }
    }
}

/**
 * The vault's 79 secrets with its padlock drawn in them, still: the empty
 * vault's mark. Open, the shackle's right leg is lifted clear of the body;
 * once bitcoin is in and protected, the guarding grid shows it closed. The
 * twin of iOS `PadlockGrid`. Sized by [modifier].
 */
@Composable
fun PadlockGrid(
    modifier: Modifier = Modifier,
    open: Boolean = true,
    rest: Float = 0.2f,
    lock: Float = 0.55f,
) {
    val theme = FeltTheme.feltTheme
    val ink = blockInk()
    Canvas(modifier.clearAndSetSemantics { }) {
        val grid = GridLayout(size, 0.62f)
        val rows = if (open) VaultGrid.openRows else VaultGrid.lockRows
        for (index in 0 until VaultGrid.COUNT) {
            val alpha = if (VaultGrid.isLock(index, rows)) lock else rest
            drawThemeCell(theme, grid.center(index), grid.cell, ink.copy(alpha = alpha))
        }
    }
}

/**
 * The vault's 79 secrets as a payment's mark: the sent screen's, and the
 * vault's once its bitcoin is back in the wallet. Still while it waits: the
 * level rises as rows a tone brighter, and nothing flickers (flicker is the
 * search, the phone at work). It comes in cell by cell. When the block is
 * found it tops up, and 150 ms in a check lights in its own cells in the
 * order it is drawn, 40 ms apart, each turning green (or pink blooms in Tulip)
 * and growing. Mounted already landed, it lights the check once it is in.
 * Reduced motion: no entrance, no climb, and the check fades in. The twin of
 * iOS `CheckGrid`.
 *
 * @param level how far its time has run, 0 to 1: the rows under it are a tone brighter.
 * @param landed its block is found.
 * @param marked a check in ink from the start: what was done is done and now
 *   waits for its block (a payment sent). The ink turns to the found colour
 *   when the block is found, so colour still means confirmed. Without it the
 *   grid stays plain until then.
 */
@Composable
fun CheckGrid(level: Double, landed: Boolean, modifier: Modifier = Modifier, marked: Boolean = false) {
    val reduceMotion = rememberReducedMotion()
    val inspection = LocalInspectionMode.current
    val theme = FeltTheme.feltTheme
    val tones = rememberBlockTones()
    val ink = blockInk()
    val foundColor = theme.foundColor(tones)
    val scope = rememberCoroutineScope()
    val clock = remember { GridClock(scope) }
    var appeared by remember { mutableStateOf<Long?>(null) }
    // Still (reduced motion, or a preview's one frame): mounted landed, the
    // check is lit from the first frame, as no clock will run to light it.
    val still = reduceMotion || inspection
    var landedAt by remember { mutableStateOf<Long?>(if (landed && still) LONG_AGO else null) }
    var landedFrom by remember { mutableStateOf(if (landed) 1.0 else 0.0) }
    var mounted by remember { mutableStateOf(false) }
    // A marked check is simply there once the entrance is over, or where
    // there is none to follow (reduced motion, a preview's one frame).
    var entered by remember { mutableStateOf(still) }

    LaunchedEffect(landed) {
        if (!mounted) {
            mounted = true
            if (landed) {
                landedFrom = 1.0
                // Mounted landed: the check lights once the cells are in.
                landedAt = if (still) {
                    LONG_AGO
                } else {
                    System.nanoTime() + (CheckGridSpec.ENTER_LENGTH * 1e9).toLong()
                }
            }
            if (reduceMotion || inspection) return@LaunchedEffect
            appeared = System.nanoTime()
            val entrance = maxOf(CheckGridSpec.ENTER_LENGTH, if (marked) CheckGridSpec.markLength else 0.0)
            clock.run(entrance + (if (landed) CheckGridSpec.landLength else 0.0) + 0.1) {
                entered = true
                appeared = null
            }
            return@LaunchedEffect
        }
        if (!landed) {
            landedAt = null
            return@LaunchedEffect
        }
        landedFrom = level.coerceIn(0.0, 1.0)
        landedAt = System.nanoTime()
        clock.run(if (reduceMotion) 0.25 else CheckGridSpec.landLength + 0.1)
    }

    Canvas(modifier.size(CheckGridSpec.SIZE_DP.dp).clearAndSetSemantics { }) {
        val grid = GridLayout(size, 0.58f)
        val now = clock.now
        val since = landedAt?.let { secondsBetween(it, now) }
        val waiting = level.coerceIn(0.0, 1.0)
        val shownLevel = when {
            !landed || since == null -> waiting
            reduceMotion -> 1.0
            else -> {
                val u = (since / CheckGridSpec.TOP_UP_LENGTH).coerceIn(0.0, 1.0)
                landedFrom + (1 - landedFrom) * CheckGridSpec.strongEaseOut(u)
            }
        } * 9
        for (index in 0 until VaultGrid.COUNT) {
            val row = VaultGrid.position(index).row
            val under = (shownLevel - (8 - row)).coerceIn(0.0, 1.0)
            var alpha = (VaultGrid.REST + (VaultGrid.LOCK_REST - VaultGrid.REST) * under).toFloat()
            val seen = appeared?.let { VaultGrid.seen(index, secondsBetween(it, now)) } ?: 1f
            val center = grid.center(index)
            val order = CheckGridSpec.strokeOrder[index]
            // A marked grid's check takes its ink cell by cell, in the order
            // a check is drawn, as the cells come in.
            val inked = if (marked && order != null) {
                val progress = when {
                    entered -> 1.0
                    else -> appeared?.let { CheckGridSpec.markProgress(secondsBetween(it, now), order) } ?: 0.0
                }
                alpha + (CheckGridSpec.MARK_INK - alpha) * progress.toFloat()
            } else {
                alpha
            }
            if (!landed) {
                drawThemeCell(theme, center, grid.cell, ink.copy(alpha = inked * seen))
                continue
            }
            val turn = turnProgress(since, order, reduceMotion).toFloat()
            if (order != null) {
                // The ink goes as the green comes in over it, a little larger;
                // in the Tulip theme, a pink bloom over the bud.
                val grown = grid.cell * (1 + 0.3f * (if (reduceMotion) 1f else turn))
                drawThemeCell(theme, center, grid.cell, ink.copy(alpha = inked * (1 - turn) * seen))
                drawThemeOpenCell(theme, center, grown, foundColor.copy(alpha = turn * seen))
            } else {
                alpha += (VaultGrid.REST - alpha) * turn
                drawThemeCell(theme, center, grid.cell, ink.copy(alpha = alpha * seen))
            }
        }
    }
}

/** A landing long past: its check fully lit. */
private const val LONG_AGO = Long.MIN_VALUE / 4

/**
 * 0 to 1 for one cell's turn: by stroke order for the check, all at once for
 * the rest. Reduced motion: one 200 ms fade for every cell.
 */
private fun turnProgress(since: Double?, order: Int?, reduceMotion: Boolean): Double {
    since ?: return 0.0
    if (reduceMotion) return (since / 0.2).coerceIn(0.0, 1.0)
    val start = CheckGridSpec.TURN_DELAY + (order ?: 0) * CheckGridSpec.STROKE_STAGGER
    return CheckGridSpec.strongEaseOut(((since - start) / CheckGridSpec.CELL_TURN).coerceIn(0.0, 1.0))
}

/** Ten of the 79 lit at random, the same ten for about 90 ms: the search's flicker. */
internal fun flicker(nowNanos: Long): Set<Int> {
    val rng = SeededRandom((nowNanos / 1e9 * 11).toLong().toULong())
    val lit = HashSet<Int>()
    while (lit.size < 10) lit.add((rng.next() % VaultGrid.COUNT.toULong()).toInt())
    return lit
}

/**
 * The vault's 79 secrets while the phone searches (iOS `SecretsGrid`): the
 * same cells as the guarding grid, the short last row centred. A few flicker;
 * once the spend is found the nine it shows stay lit, green (pink blooms in
 * the Tulip theme), one after another 45 ms apart.
 */
object SecretsGridSpec {
    const val COUNT = VaultGrid.COUNT
    val shown: List<Int> = listOf(3, 14, 22, 31, 40, 47, 58, 66, 75)
    val shownOrder: Map<Int, Int> = shown.withIndex().associate { (order, index) -> index to order }

    /** One cell's turn, in seconds. */
    const val BLOOM = 0.25

    /** Whole run of nine, in seconds. */
    val BLOOM_LENGTH: Double = BLOOM + (45.0 / 1000.0) * (shown.size - 1)

    /** How far one of the nine has lit, 0 to 1, on a strong ease-out. Lit at once when not seen found. */
    fun progress(turn: Int, foundAtNanos: Long?, nowNanos: Long): Double {
        foundAtNanos ?: return 1.0
        val elapsed = (nowNanos - foundAtNanos) / 1e9
        val t = (elapsed - 0.045 * turn) / BLOOM
        return CheckGridSpec.strongEaseOut(t.coerceIn(0.0, 1.0))
    }
}

/**
 * The vault's 79 secrets flickering during the search, then lighting the
 * nine found secrets one after another. Mounted already found, they are
 * simply lit. Under Reduce Motion, they light together with no growth.
 */
@Composable
fun SecretsGrid(
    found: Boolean,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = rememberReducedMotion()
    val inspection = LocalInspectionMode.current
    val theme = FeltTheme.feltTheme
    val tones = rememberBlockTones()
    val ink = blockInk()
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    val foundColor = theme.foundColor(tones)
    val scope = rememberCoroutineScope()
    val clock = remember { GridClock(scope) }
    var foundAt by remember { mutableStateOf<Long?>(null) }
    var wasFound by remember { mutableStateOf(found) }

    // Continuous flicker while searching; stops as soon as the spend is found.
    // Under Reduce Motion, hold a calm resting pattern instead of random spatial jumping.
    LaunchedEffect(found, reduceMotion, inspection) {
        if (inspection || reduceMotion) return@LaunchedEffect
        if (!found) {
            while (true) {
                clock.now = System.nanoTime()
                kotlinx.coroutines.delay(90L)
            }
        }
    }

    LaunchedEffect(found) {
        if (found && !wasFound) {
            wasFound = true
            if (!reduceMotion && !inspection) {
                foundAt = System.nanoTime()
                clock.run(SecretsGridSpec.BLOOM_LENGTH + 0.05) { foundAt = null }
            } else {
                foundAt = null
            }
        } else if (!found) {
            wasFound = false
            foundAt = null
        }
    }

    Canvas(modifier.clearAndSetSemantics { }) {
        val grid = GridLayout(size, 0.58f)
        val now = clock.now
        val lit = if (!found && !reduceMotion) flicker(now) else emptySet()
        for (index in 0 until SecretsGridSpec.COUNT) {
            val center = grid.center(index)
            val turn = if (found) SecretsGridSpec.shownOrder[index] else null
            if (turn == null) {
                val color = when {
                    found -> secondary.copy(alpha = 0.5f)
                    reduceMotion && index in SecretsGridSpec.shownOrder -> ink.copy(alpha = 0.7f)
                    index in lit -> ink
                    else -> secondary.copy(alpha = 0.6f)
                }
                drawThemeCell(theme, center, grid.cell, color)
                continue
            }
            val progress = SecretsGridSpec.progress(turn, foundAt, now).toFloat()
            if (progress < 1f) {
                drawThemeCell(theme, center, grid.cell, secondary.copy(alpha = 0.5f))
            }
            if (progress > 0f) {
                val grown = grid.cell * (1f + 0.30f * (if (reduceMotion) 0f else progress))
                drawThemeOpenCell(theme, center, grown, foundColor.copy(alpha = progress))
            }
        }
    }
}

/** A small, fast, repeatable random source for the flicker (iOS `SeededRandom`, SplitMix64). */
internal class SeededRandom(seed: ULong) {
    private var state: ULong = seed + 0x9E3779B97F4A7C15uL

    fun next(): ULong {
        state += 0x9E3779B97F4A7C15uL
        var z = state
        z = (z xor (z shr 30)) * 0xBF58476D1CE4E5B9uL
        z = (z xor (z shr 27)) * 0x94D049BB133111EBuL
        return z xor (z shr 31)
    }
}

/**
 * The vault's 79 secrets with its padlock drawn in them, for the end of a
 * vault move (iOS `VaultReceiptGrid`): shut for a move in, open for a move out
 * with nine secrets lit the found colour for the nine that opened it.
 *
 * It comes in once: the padlock lights row by row, 40 ms apart, each cell
 * fading in and growing from 90% over 220 ms on the strong ease-out; on a move
 * out the nine then turn the found colour, 45 ms apart, growing to 115%. Until
 * the bitcoin has fully landed the padlock is a tone dimmer, and it brightens
 * over 300 ms when it lands. Reduced motion: the grid fades in whole over
 * 200 ms, and the padlock brightens with a plain fade.
 *
 * @param open a move out: the padlock open and the nine lit.
 * @param settled the bitcoin has fully landed.
 */
@Composable
fun VaultReceiptGrid(
    open: Boolean,
    settled: Boolean,
    modifier: Modifier = Modifier,
    animateEntrance: Boolean = true,
) {
    val reduceMotion = rememberReducedMotion()
    val inspection = LocalInspectionMode.current
    // Latched at mount so a pending receipt settling on screen never flips
    // `still` mid-entrance and snaps the remaining padlock/found cells to 1.
    val playsEntrance = remember { animateEntrance }
    val still = reduceMotion || inspection || !playsEntrance
    val theme = FeltTheme.feltTheme
    val tones = rememberBlockTones()
    val ink = blockInk()
    val foundColor = theme.foundColor(tones)
    val scope = rememberCoroutineScope()
    val clock = remember { GridClock(scope) }
    var appearedAt by remember { mutableStateOf<Long?>(null) }
    var settledAt by remember { mutableStateOf<Long?>(null) }
    var mounted by remember { mutableStateOf(false) }
    var faded by remember { mutableStateOf(!reduceMotion || !playsEntrance) }

    LaunchedEffect(settled) {
        if (!mounted) {
            mounted = true
            if (still) {
                faded = true
                return@LaunchedEffect
            }
            // Mounted already settled: no dim-to-bright step, and the full
            // padlock + found-secrets entrance runs without being cut short.
            appearedAt = System.nanoTime()
            clock.run(VaultReceiptGridSpec.entranceLength(open) + 0.1)
            return@LaunchedEffect
        }
        if (!settled) {
            settledAt = null
            return@LaunchedEffect
        }
        // Under Reduce Motion or non-animated receipts, settledInk eases smoothly via Compose state.
        if (still) return@LaunchedEffect
        val now = System.nanoTime()
        settledAt = now
        val elapsedEntrance = appearedAt?.let { secondsBetween(it, now) } ?: Double.POSITIVE_INFINITY
        val remainingEntrance = (VaultReceiptGridSpec.entranceLength(open) - elapsedEntrance).coerceAtLeast(0.0)
        clock.run(max(remainingEntrance, CheckGridSpec.TOP_UP_LENGTH) + 0.1)
    }
    val fade by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (faded) 1f else 0f,
        animationSpec = com.swedishfrenchpress.felt.ui.theme.FeltMotion.reducedFade(),
        label = "receipt-grid-fade",
    )
    val stillLockInk by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (settled) 1f else VaultReceiptGridSpec.DIM.toFloat(),
        animationSpec = androidx.compose.animation.core.tween(
            durationMillis = 200,
            easing = com.swedishfrenchpress.felt.ui.theme.FeltMotion.StrongEaseOut,
        ),
        label = "receipt-grid-settled-ink",
    )

    Canvas(
        modifier
            .size(VaultReceiptGridSpec.SIZE_DP.dp)
            .clearAndSetSemantics { }
            .then(if (reduceMotion && playsEntrance) Modifier.graphicsLayer { alpha = fade } else Modifier),
    ) {
        val now = clock.now
        val grid = GridLayout(size, 0.62f)
        val rows = if (open) VaultGrid.openRows else VaultGrid.lockRows
        val lockInk = if (still) {
            stillLockInk.toDouble()
        } else {
            VaultReceiptGridSpec.lockInk(settled, settledAt?.let { secondsBetween(it, now) }, still = false)
        }
        val since = appearedAt?.let { secondsBetween(it, now) }
        for (index in 0 until VaultGrid.COUNT) {
            val center = grid.center(index)
            drawThemeCell(theme, center, grid.cell, ink.copy(alpha = VaultReceiptGridSpec.REST))
            if (!VaultGrid.isLock(index, rows)) continue
            val row = VaultGrid.position(index).row
            val u = VaultReceiptGridSpec.progress(VaultReceiptGridSpec.LEAD + row * VaultReceiptGridSpec.ROW_STAGGER, since, still).toFloat()
            if (u <= 0f) continue
            drawThemeCell(theme, center, grid.cell * (0.9f + 0.1f * u), ink.copy(alpha = (lockInk * u).toFloat()))
        }
        if (!open) return@Canvas
        VaultReceiptGridSpec.FOUND.forEachIndexed { turn, index ->
            val start = VaultReceiptGridSpec.FOUND_START + turn * VaultReceiptGridSpec.FOUND_STAGGER
            val u = VaultReceiptGridSpec.progress(start, since, still).toFloat()
            if (u <= 0f) return@forEachIndexed
            drawThemeOpenCell(theme, grid.center(index), grid.cell * (1f + 0.15f * u), foundColor.copy(alpha = u))
        }
    }
}

/** The receipt grid's shape and clock (iOS `VaultReceiptGrid`'s constants). */
internal object VaultReceiptGridSpec {
    const val SIZE_DP = 176
    const val REST = 0.14f

    /** The padlock's ink while the bitcoin is still on its way: a tone dimmer. */
    val DIM: Double = VaultGrid.LOCK_REST.toDouble()

    /** Nine secrets clear of the open padlock, spread over the grid. */
    val FOUND = listOf(0, 7, 17, 18, 30, 35, 72, 75, 78)

    const val LEAD = 0.3
    const val ROW_STAGGER = VaultGrid.ROW_STAGGER
    const val CELL_LENGTH = 0.22
    const val FOUND_STAGGER = 0.045
    const val FOUND_START = LEAD + 8 * ROW_STAGGER
    val LENGTH: Double = FOUND_START + (FOUND.size - 1) * FOUND_STAGGER + CELL_LENGTH

    /** Exact entrance duration: closed padlocks stop after row 7 instead of ticking through the 9-cell found cascade. */
    fun entranceLength(open: Boolean): Double =
        if (open) LENGTH else LEAD + 7 * ROW_STAGGER + CELL_LENGTH

    /** 0 to 1 for a cell that starts lighting [start] seconds after the grid came in. */
    fun progress(start: Double, since: Double?, still: Boolean): Double {
        if (still) return 1.0
        since ?: return 0.0
        return CheckGridSpec.strongEaseOut(min(1.0, max(0.0, (since - start) / CELL_LENGTH)))
    }

    /** The padlock's ink: dim while on its way, brightening when it lands while on screen. */
    fun lockInk(settled: Boolean, sinceSettled: Double?, still: Boolean): Double {
        if (!settled) return DIM
        sinceSettled ?: return 1.0
        val duration = if (still) 0.2 else CheckGridSpec.TOP_UP_LENGTH
        val u = CheckGridSpec.strongEaseOut(min(1.0, max(0.0, sinceSettled / duration)))
        return DIM + (1 - DIM) * u
    }
}
