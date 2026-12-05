package com.swedishfrenchpress.felt.Views.Components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter

/** A QR code for [content], on a hard black and white pixel grid. */
@Composable
fun QRCodeView(
    content: String,
    modifier: Modifier = Modifier,
) {
    val bitmap = remember(content) { runCatching { qrBitmap(content).asImageBitmap() }.getOrNull() }
    if (bitmap != null) {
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
