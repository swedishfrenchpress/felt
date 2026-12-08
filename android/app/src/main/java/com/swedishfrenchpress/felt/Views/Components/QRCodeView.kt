package com.swedishfrenchpress.felt.Views.Components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import com.swedishfrenchpress.felt.ui.theme.CashuMotion.CopyReading
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * A QR code for [content], drawn in felt's cells ([QrStyle], DESIGN.md §5,
 * "QR cells"): rounded cells, rounded finders, and the app icon's f in the
 * middle where the code has room for it.
 *
 * While a copy reading runs ([readingElapsed] returns seconds into it), each
 * row's cells shrink into the vault grid's cell as the reading passes it and
 * settle back (DESIGN.md §6, "Copy reading"). The finders and the f stay still.
 *
 * @param readingGroups how many groups the copied address has: the code's rows
 *   are read over the same span as the address's groups.
 */
@Composable
fun QRCodeView(
    content: String,
    modifier: Modifier = Modifier,
    readingElapsed: () -> Double? = { null },
    readingGroups: Int = 0,
) {
    val code = remember(content) { runCatching { QrCode(qrBitMatrix(content)) }.getOrNull() }
    if (code != null) {
        val paths = remember(code) { QrPathCache(code) }
        Canvas(modifier.fillMaxWidth().aspectRatio(1f).clearAndSetSemantics { contentDescription = "QR code" }) {
            val pitch = minOf(size.width, size.height) / code.count
            if (pitch <= 0f) return@Canvas
            val elapsed = readingElapsed()
            paths.prepare(pitch)
            val cellsPath = if (elapsed == null) {
                paths.restingCells
            } else {
                paths.animatedCells(pitch) { row ->
                    CopyReading.rowLift(elapsed, row, code.count, readingGroups).toFloat()
                }
            }
            drawPath(cellsPath, Color.Black)
            drawPath(paths.rings, Color.Black)
            drawPath(paths.solids, Color.Black)
        }
    } else {
        Box(modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
            Text("QR unavailable", color = MaterialTheme.colorScheme.secondary)
        }
    }
}

/**
 * Reused GPU paths for a [QrCode], rebuilt only when the canvas pitch changes.
 * At rest (`readingElapsed == null`), drawing does zero allocations; during a
 * copy reading, finder rings and solid bars stay cached while only the data
 * cells' path is refilled in place from the pre-filtered cell coordinates.
 */
internal class QrPathCache(private val code: QrCode) {
    val restingCells = Path()
    val rings = Path()
    val solids = Path()
    private val animated = Path()
    private var cachedPitch = Float.NaN

    // Dark data cells grouped by row so animated frames skip matrix/finder/mark checks.
    private val rowOffsets = IntArray(code.count + 1)
    private val darkColumns: IntArray

    init {
        val columns = ArrayList<Int>(code.count * code.count / 2)
        for (row in 0 until code.count) {
            rowOffsets[row] = columns.size
            for (column in 0 until code.count) {
                if (code.isDark(row, column) && !code.isFinder(row, column) && !code.isUnderMark(row, column)) {
                    columns += column
                }
            }
        }
        rowOffsets[code.count] = columns.size
        darkColumns = IntArray(columns.size) { columns[it] }
    }

    fun prepare(pitch: Float) {
        if (pitch == cachedPitch) return
        cachedPitch = pitch
        fillCells(restingCells, pitch) { 0f }
        rings.rewind()
        rings.fillType = PathFillType.EvenOdd
        for (box in code.finderRings()) rings.add(box, pitch)
        solids.rewind()
        for (box in code.solids()) solids.add(box, pitch)
    }

    fun animatedCells(pitch: Float, lift: (Int) -> Float): Path {
        fillCells(animated, pitch, lift)
        return animated
    }

    internal fun cellCount(): Int = darkColumns.size

    private fun fillCells(target: Path, pitch: Float, lift: (Int) -> Float) {
        target.rewind()
        for (row in 0 until code.count) {
            val start = rowOffsets[row]
            val end = rowOffsets[row + 1]
            if (start == end) continue
            val cellSize = QrStyle.CELL_SIZE + (CopyReading.PEAK_CELL_SIZE.toFloat() - QrStyle.CELL_SIZE) * lift(row)
            val inset = (1f - cellSize) / 2f
            val side = cellSize * pitch
            val corner = (cellSize * QrStyle.CORNER_RATIO) * pitch
            val top = (row + inset) * pitch
            val bottom = top + side
            for (i in start until end) {
                val left = (darkColumns[i] + inset) * pitch
                target.addRoundRect(RoundRect(left, top, left + side, bottom, corner, corner))
            }
        }
    }

    private fun Path.add(box: QrBox, pitch: Float) = addRoundRect(
        RoundRect(
            Rect(Offset(box.left * pitch, box.top * pitch), Size(box.width * pitch, box.height * pitch)),
            CornerRadius(box.corner * pitch),
        ),
    )
}

/**
 * How felt draws a QR code (DESIGN.md §5, "QR cells"), the same values as the
 * iPhone's `QRStyle`. Each was checked against Apple Vision, ZXing and ZBar,
 * shrunk, blurred, washed out and tilted, and reads as well as plain squares;
 * change them only with that check.
 */
object QrStyle {
    /** Q recovers about 15% of the code, enough to cover the f. */
    val correctionLevel = ErrorCorrectionLevel.Q
    /** A cell at rest: 85% of the pitch. The vault grid's 62% reads worse. */
    const val CELL_SIZE = 0.85f
    /** Corners at 28% of the side, as the vault grid's cells and the icon's bars. */
    const val CORNER_RATIO = 0.28f
    /** The finder's hole, its corners a little tighter so the ring stays even. */
    const val FINDER_HOLE_CORNER_RATIO = 0.22f
    /** The f's square of cleared modules: the icon's nine-by-nine grid. */
    const val MARK_SIDE = 9
    /**
     * Codes with room for the f: 33 to 41 modules a side (versions 4 to 6).
     * Smaller codes cannot lose nine by nine modules; from version 7 an
     * alignment pattern sits in the middle, where the f would go.
     */
    val markSymbolSizes = 33..41
    /**
     * The f's bars on a seven-by-seven grid, as (row, column) runs, inset one
     * module in the cleared square: the stem, the hook, its tick, the crossbar.
     */
    val markBars = listOf(
        (0 to 2) to (6 to 2),
        (0 to 2) to (0 to 5),
        (0 to 5) to (1 to 5),
        (2 to 1) to (2 to 3),
    )
}

/** A rounded box, in modules. */
data class QrBox(val left: Float, val top: Float, val width: Float, val height: Float, val corner: Float)

/**
 * A code's modules (one-module border included, as [qrBitMatrix] makes it)
 * and its shapes in [QrStyle], in module units.
 */
class QrCode(private val matrix: BitMatrix) {
    /** Modules along a side, border included. */
    val count: Int = matrix.width

    /** Modules along a side of the symbol itself. */
    val symbolSize: Int get() = count - 2 * BORDER

    /** Whether the f is drawn: only on codes with room for it. */
    val hasMark: Boolean get() = symbolSize in QrStyle.markSymbolSizes

    /** The first row and column of the f's cleared square. */
    val markOrigin: Int get() = BORDER + (symbolSize - QrStyle.MARK_SIDE) / 2

    fun isDark(row: Int, column: Int): Boolean = matrix[column, row]

    fun isFinder(row: Int, column: Int): Boolean {
        val r = row - BORDER
        val c = column - BORDER
        val n = symbolSize
        return (r < 7 && c < 7) || (r < 7 && c >= n - 7) || (r >= n - 7 && c < 7)
    }

    fun isUnderMark(row: Int, column: Int): Boolean {
        if (!hasMark) return false
        val range = markOrigin until markOrigin + QrStyle.MARK_SIDE
        return row in range && column in range
    }

    /**
     * The data cells. [lift] is how far each row is into the copy reading, 0
     * at rest and 1 at its peak, where a cell is the vault grid's.
     */
    fun cells(lift: (Int) -> Float = { 0f }): List<QrBox> {
        val boxes = ArrayList<QrBox>()
        for (row in 0 until count) {
            val size = QrStyle.CELL_SIZE + (CopyReading.PEAK_CELL_SIZE.toFloat() - QrStyle.CELL_SIZE) * lift(row)
            val inset = (1f - size) / 2f
            for (column in 0 until count) {
                if (!isDark(row, column) || isFinder(row, column) || isUnderMark(row, column)) continue
                boxes += QrBox(column + inset, row + inset, size, size, size * QrStyle.CORNER_RATIO)
            }
        }
        return boxes
    }

    private fun finderOrigins(): List<Pair<Int, Int>> {
        val n = symbolSize
        return listOf(BORDER to BORDER, BORDER to BORDER + n - 7, BORDER + n - 7 to BORDER)
    }

    /** Each finder's ring as its outer box then its hole, filled even-odd. */
    fun finderRings(): List<QrBox> = finderOrigins().flatMap { (row, column) ->
        val x = column.toFloat()
        val y = row.toFloat()
        listOf(
            QrBox(x, y, 7f, 7f, 7f * QrStyle.CORNER_RATIO),
            QrBox(x + 1, y + 1, 5f, 5f, 5f * QrStyle.FINDER_HOLE_CORNER_RATIO),
        )
    }

    /** The finders' inner blocks, and the f's bars when the code has room. */
    fun solids(): List<QrBox> {
        val blocks = finderOrigins().map { (row, column) ->
            QrBox(column + 2f, row + 2f, 3f, 3f, 3f * QrStyle.CORNER_RATIO)
        }
        if (!hasMark) return blocks
        val origin = (markOrigin + (QrStyle.MARK_SIDE - 7) / 2).toFloat()
        val weight = QrStyle.CELL_SIZE
        val bars = QrStyle.markBars.map { (from, to) ->
            val x0 = origin + from.second + 0.5f - weight / 2
            val y0 = origin + from.first + 0.5f - weight / 2
            val x1 = origin + to.second + 0.5f + weight / 2
            val y1 = origin + to.first + 0.5f + weight / 2
            QrBox(x0, y0, x1 - x0, y1 - y0, weight * QrStyle.CORNER_RATIO)
        }
        return blocks + bars
    }

    companion object {
        /** The border each side, in modules. */
        const val BORDER = 1
    }
}

internal fun qrBitMatrix(content: String): BitMatrix = QRCodeWriter().encode(
    content,
    BarcodeFormat.QR_CODE,
    0,
    0,
    mapOf(
        EncodeHintType.MARGIN to 1,
        EncodeHintType.ERROR_CORRECTION to QrStyle.correctionLevel,
    ),
)
