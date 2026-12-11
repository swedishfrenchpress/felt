package com.swedishfrenchpress.felt.ui.send

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import com.swedishfrenchpress.felt.Core.AppTheme
import com.swedishfrenchpress.felt.Views.Components.QrCode
import com.swedishfrenchpress.felt.Views.Components.qrBitMatrix
import com.swedishfrenchpress.felt.ui.blocks.drawThemeCell
import com.swedishfrenchpress.felt.ui.theme.CashuMotion
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** What the Send tab's block shows. */
internal sealed interface SendWindowFace {
    /** The camera, live, looking for a code. */
    data object Camera : SendWindowFace

    /** A code not yet read, drawn. */
    data object Unread : SendWindowFace

    /** The address just read, as its own code. */
    data class Code(val address: String) : SendWindowFace

    /** The recipient's small mark. */
    data class Mark(val address: String) : SendWindowFace
}

/**
 * The Send tab's picture (iOS `SendWindow`): felt's glass block with the
 * camera live in its face, the mirror of the Receive tab's code. Where
 * Receive shows a code to be read, Send looks for one.
 *
 * It has four faces. Live, the camera. With no camera to show (access off, a
 * UI test), a code not yet read, drawn. Read, the address's own code in the
 * padlock grid's cells, searching for a moment and then settled. And as the
 * recipient's mark, beside the address on the page that follows: nine cells by
 * nine, the address's own. The block is the same one throughout, drawn at one
 * size; the page shrinks it into the mark by scale alone, so it is never laid
 * out again on the way.
 *
 * @param camera the live preview. The caller owns the camera, and gives it
 *   only while the face is [SendWindowFace.Camera].
 * @param frozenAt draws the read code as it stands this many seconds in and
 *   holds it there, for screenshots. Null runs the clock.
 */
@Composable
internal fun SendWindow(
    face: SendWindowFace,
    side: Dp,
    modifier: Modifier = Modifier,
    frozenAt: Double? = null,
    camera: @Composable () -> Unit = {},
) {
    val reduceMotion = rememberReducedMotion()
    val label = when (face) {
        SendWindowFace.Camera -> "Camera, looking for a Bitcoin address"
        SendWindowFace.Unread -> "A code not yet read"
        is SendWindowFace.Code, is SendWindowFace.Mark -> "The recipient's code"
    }
    BlockGlassFrame(
        side = side,
        solid = true,
        modifier = modifier.clearAndSetSemantics { contentDescription = label },
    ) {
        // The camera gives way to the code, and the code to the mark, by
        // opacity where they stand. Nothing moves, so reduced motion keeps it.
        Crossfade(
            targetState = face,
            animationSpec = if (reduceMotion) CashuMotion.reducedFade() else CashuMotion.crossFade(),
            label = "send-window-face",
        ) { shown ->
            when (shown) {
                SendWindowFace.Camera -> camera()
                SendWindowFace.Unread -> UnreadCode()
                is SendWindowFace.Code -> ReadCode(shown.address, frozenAt)
                is SendWindowFace.Mark -> RecipientMark(shown.address)
            }
        }
    }
}

// region A code not yet read

/**
 * Twenty-one cells by twenty-one. The three corners a code always has are
 * there; the rest is unknown and stays dim. It stands still: it is only shown
 * where there is no camera to show, and a picture standing in for one has
 * nothing to wait for.
 */
@Composable
private fun UnreadCode() {
    val theme = CashuTheme.feltTheme
    val ink = MaterialTheme.colorScheme.onSurface
    Canvas(Modifier.fillMaxSize()) {
        val grid = CodeGrid(min(size.width, size.height), UNREAD_COUNT, cellShare = 0.62f, marginShare = 0.06f)
        for (row in 0 until UNREAD_COUNT) {
            for (column in 0 until UNREAD_COUNT) {
                val alpha = when (CodeShape.corner(row, column, UNREAD_COUNT)) {
                    CodeShape.Corner.Ink -> 0.5f
                    CodeShape.Corner.Gap -> 0.05f
                    CodeShape.Corner.None -> 0.12f
                }
                drawCodeCell(theme, grid, row, column, ink.copy(alpha = alpha))
            }
        }
    }
}

private const val UNREAD_COUNT = 21

/**
 * The corner squares every code has: a ring of seven cells round a block of
 * three, with a clear cell between and around them.
 */
internal object CodeShape {
    enum class Corner { Ink, Gap, None }

    fun corner(row: Int, column: Int, count: Int): Corner {
        for ((top, left) in listOf(0 to 0, 0 to count - 7, count - 7 to 0)) {
            val r = row - top
            val c = column - left
            if (r < -1 || r > 7 || c < -1 || c > 7) continue
            val ring = max(abs(r - 3), abs(c - 3))
            return if (ring == 3 || ring <= 1) Corner.Ink else Corner.Gap
        }
        return Corner.None
    }
}

// endregion

// region The address just read

/**
 * The address's own code, in cells. Its cells search for a moment, as the
 * vault's secrets do while the phone works, and settle one by one into the
 * code; the corners come in together. The clock runs only until the last
 * cell has settled. Reduced motion: the code is simply there.
 */
@Composable
private fun ReadCode(address: String, frozenAt: Double?) {
    val reduceMotion = rememberReducedMotion()
    // Previews and screenshots draw one frame: the settled code.
    val still = reduceMotion || LocalInspectionMode.current
    val theme = CashuTheme.feltTheme
    val ink = MaterialTheme.colorScheme.onSurface
    val code = remember(address) { RecipientCode.code(address) }
    var elapsed by remember { mutableDoubleStateOf(frozenAt ?: if (still) Double.POSITIVE_INFINITY else 0.0) }
    LaunchedEffect(still, frozenAt) {
        if (frozenAt != null) {
            elapsed = frozenAt
            return@LaunchedEffect
        }
        if (still) {
            elapsed = Double.POSITIVE_INFINITY
            return@LaunchedEffect
        }
        val start = withFrameNanos { it }
        while (elapsed < ReadCodeClock.LENGTH) {
            elapsed = withFrameNanos { (it - start) / 1_000_000_000.0 }
        }
        elapsed = Double.POSITIVE_INFINITY
    }
    Canvas(Modifier.fillMaxSize()) {
        code ?: return@Canvas
        val count = code.symbolSize
        val grid = CodeGrid(min(size.width, size.height), count, cellShare = 0.62f, marginShare = 0.06f)
        val t = elapsed
        val frame = if (t.isFinite()) (max(0.0, t) / ReadCodeClock.SEARCH_FRAME).toInt() else 0
        for (row in 0 until count) {
            for (column in 0 until count) {
                val dark = code.isDark(row + QrCode.BORDER, column + QrCode.BORDER)
                val finder = code.isFinder(row + QrCode.BORDER, column + QrCode.BORDER)
                val settled = if (dark) (if (finder) 0.92 else 0.62) else 0.1
                val alpha = if (finder) {
                    settled * min(1.0, max(0.25, t / 0.2))
                } else {
                    val wait = ReadCodeClock.wait(row, column)
                    if (t < wait) {
                        if (ReadCodeClock.searching(column, row, frame)) 0.5 else 0.08
                    } else {
                        settled * min(1.0, 0.4 + (t - wait) / ReadCodeClock.SETTLE_CELL * 0.6)
                    }
                }
                drawCodeCell(theme, grid, row, column, ink.copy(alpha = alpha.toFloat().coerceIn(0f, 1f)))
            }
        }
    }
}

/** When each cell of a read code stops searching (iOS `ReadCode`, to the same hashes). */
internal object ReadCodeClock {
    /** The cells settle over this long, each at its own moment. */
    const val SETTLE_SPREAD = 0.26

    /** One cell's settling. */
    const val SETTLE_CELL = 0.14

    /** How long a searching cell holds before another few light. */
    const val SEARCH_FRAME = 0.072

    /** From the read to the last cell settled. */
    const val LENGTH = SETTLE_SPREAD + SETTLE_CELL + 0.1

    /** A cell's own moment within the spread, the same every time. */
    fun wait(row: Int, column: Int): Double {
        val hash = ((column.toLong() * 2_654_435_761L) xor (row.toLong() * 40_503L)).toInt().toUInt()
        return 0.06 + (hash % 1000u).toDouble() / 1000 * SETTLE_SPREAD
    }

    /** About one cell in eleven lit at a time, a different few each frame. */
    fun searching(column: Int, row: Int, frame: Int): Boolean {
        val hash = (column * 73_856_093) xor (row * 19_349_663) xor (frame * 83_492_791)
        return hash.toUInt() % 100u < 9u
    }
}

// endregion

// region The recipient's mark

/**
 * The block at the size of a line of text: nine cells by nine, three corners
 * and a little data, drawn from the address so the same address always wears
 * the same mark. It is a mark, not a code: it cannot be scanned.
 */
@Composable
private fun RecipientMark(address: String) {
    val theme = CashuTheme.feltTheme
    val ink = MaterialTheme.colorScheme.onSurface
    val cells = remember(address) { RecipientCode.mark(address) }
    Canvas(Modifier.fillMaxSize()) {
        val side = RecipientCode.MARK_SIDE
        val grid = CodeGrid(min(size.width, size.height), side, cellShare = 0.66f, marginShare = 0.09f)
        for (row in 0 until side) {
            for (column in 0 until side) {
                val alpha = when (cells[row * side + column]) {
                    RecipientCode.MarkCell.Corner -> 0.9f
                    RecipientCode.MarkCell.On -> 0.55f
                    RecipientCode.MarkCell.Off -> 0.1f
                }
                drawCodeCell(theme, grid, row, column, ink.copy(alpha = alpha))
            }
        }
    }
}

/** What the block draws for an address: its code, and the small mark. */
internal object RecipientCode {
    enum class MarkCell { Corner, On, Off }

    const val MARK_SIDE = 9

    /** The address's code, as the Receive tab draws it for the same address. */
    fun code(address: String): QrCode? = runCatching { QrCode(qrBitMatrix(address)) }.getOrNull()

    /**
     * The mark's cells, row by row: three 3 by 3 corners with a clear cell
     * beside them, and the rest set by the address. The same address gives
     * the same cells on every launch and on both platforms (iOS
     * `RecipientCode.mark`): FNV-1a over its bytes, then a xorshift.
     */
    fun mark(address: String): List<MarkCell> {
        var state = 0xcbf29ce484222325uL
        for (byte in address.encodeToByteArray()) {
            state = (state xor (byte.toULong() and 0xffuL)) * 0x00000100000001b3uL
        }
        if (state == 0uL) state = 0x9e3779b97f4a7c15uL
        fun next(): Boolean {
            state = state xor (state shl 13)
            state = state xor (state shr 7)
            state = state xor (state shl 17)
            return state and 1uL == 1uL
        }
        val n = MARK_SIDE
        return List(n * n) { index ->
            val row = index / n
            val column = index % n
            val corner = (row < 3 && column < 3) || (row < 3 && column > n - 4) || (row > n - 4 && column < 3)
            val beside = (row < 4 && column < 4) || (row < 4 && column > n - 5) || (row > n - 5 && column < 4)
            when {
                corner -> MarkCell.Corner
                beside -> MarkCell.Off
                next() -> MarkCell.On
                else -> MarkCell.Off
            }
        }
    }
}

// endregion

/** A square grid of [count] cells a side on a face [face] wide. */
private class CodeGrid(face: Float, count: Int, cellShare: Float, marginShare: Float) {
    val margin = face * marginShare
    val pitch = (face - 2 * margin) / count
    val cell = pitch * cellShare

    fun centre(row: Int, column: Int): Offset =
        Offset(margin + (column + 0.5f) * pitch, margin + (row + 0.5f) * pitch)
}

/** One cell of [grid] in the app's theme: a rounded square, or a tulip's bud. */
private fun DrawScope.drawCodeCell(theme: AppTheme, grid: CodeGrid, row: Int, column: Int, color: Color) {
    drawThemeCell(theme, grid.centre(row, column), grid.cell, color)
}
