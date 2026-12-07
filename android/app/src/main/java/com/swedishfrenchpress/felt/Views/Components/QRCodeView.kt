package com.swedishfrenchpress.felt.Views.Components

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.ui.theme.CashuMotion.CopyReading
import androidx.compose.ui.graphics.asImageBitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter

/**
 * A QR code for [content], on a hard black and white pixel grid.
 *
 * While a copy reading runs ([readingElapsed] returns seconds into it), the
 * same modules are drawn one by one instead, each row opening into the vault
 * grid's rounded cells as the reading passes it and settling back to a square
 * (DESIGN.md §6, "Copy reading"). The encoding is the same either way: the
 * reading only draws the matrix the image is made from. At rest the code is
 * the plain image.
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
    val bitmap = remember(content) { runCatching { qrBitmap(content).asImageBitmap() }.getOrNull() }
    val reading by remember { derivedStateOf { readingElapsed() != null } }
    val modules = remember(content) { runCatching { qrBitMatrix(content) }.getOrNull() }
    if (bitmap != null && reading && modules != null) {
        Canvas(modifier.fillMaxWidth().aspectRatio(1f).clearAndSetSemantics { contentDescription = "QR code" }) {
            drawReading(modules, readingElapsed() ?: 0.0, readingGroups)
        }
    } else if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = "QR code",
            modifier = modifier.fillMaxWidth().aspectRatio(1f),
            // QR modules must stay on a hard black/white pixel grid.
            // Platform-dependent bitmap filtering introduces gray edge
            // pixels and can make both scanners and screenshot goldens
            // less reliable when the bitmap is scaled.
            filterQuality = FilterQuality.None,
        )
    } else {
        Box(modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
            Text("QR unavailable", color = MaterialTheme.colorScheme.secondary)
        }
    }
}

/**
 * The code's modules drawn for one frame of the copy reading: squares at rest,
 * and in a row being read, cells shrunk toward the vault grid's (58% of the
 * pitch at the peak) with corners rounding to 28% of their side.
 */
private fun DrawScope.drawReading(modules: BitMatrix, elapsed: Double, groups: Int) {
    val count = modules.width
    val side = minOf(size.width, size.height)
    val pitch = side / count
    // Squares at rest overlap by a hair so no seam shows between neighbours.
    val seam = 0.25.dp.toPx()
    val squares = Path()
    val cells = Path()
    for (row in 0 until count) {
        val lift = CopyReading.rowLift(elapsed, row, count, groups).toFloat()
        for (column in 0 until count) {
            if (!modules[column, row]) continue
            val x = column * pitch
            val y = row * pitch
            if (lift < 0.001f) {
                squares.addRect(Rect(x - seam, y - seam, x + pitch + seam, y + pitch + seam))
            } else {
                val cell = pitch * (1f - (1f - CopyReading.PEAK_CELL_SIZE.toFloat()) * lift)
                val inset = (pitch - cell) / 2f
                val corner = cell * CopyReading.PEAK_CORNER_RATIO.toFloat() * lift
                cells.addRoundRect(
                    RoundRect(
                        Rect(Offset(x + inset, y + inset), Size(cell, cell)),
                        CornerRadius(corner),
                    ),
                )
            }
        }
    }
    drawPath(squares, Color.Black)
    drawPath(cells, Color.Black)
}

internal fun qrBitMatrix(content: String): BitMatrix = QRCodeWriter().encode(
    content,
    BarcodeFormat.QR_CODE,
    0,
    0,
    mapOf(EncodeHintType.MARGIN to 1),
)

private fun qrBitmap(content: String): Bitmap {
    val matrix = qrBitMatrix(content)
    val width = matrix.width
    val height = matrix.height
    val pixels = IntArray(width * height)
    for (y in 0 until height) {
        val rowOffset = y * width
        for (x in 0 until width) {
            pixels[rowOffset + x] = if (matrix[x, y]) 0xff000000.toInt() else 0xffffffff.toInt()
        }
    }
    return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
        setPixels(pixels, 0, width, 0, 0, width, height)
    }
}
