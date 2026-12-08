package com.swedishfrenchpress.felt.Views.Components

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pins felt's QR cells (DESIGN.md §5, "QR cells") and checks the drawn code still scans. */
class QRCodeViewTest {
    private val segwit = "bc1q3kfdw99pdtrst85qhkcgxnhxzczlvg9quyfflw"
    private val segwitRequest = "bitcoin:bc1q3kfdw99pdtrst85qhkcgxnhxzczlvg9quyfflw?amount=0.00087400"
    private val taprootRequest =
        "bitcoin:bc1p5d7rjq7g6rdk2yhzks9smlaqtedr4dekq08ge8ztwac72sfr9rusxg3297?amount=0.00087400"

    @Test
    fun qrBitMatrixUsesNativeModuleDimensions() {
        val matrix = qrBitMatrix("bitcoin:bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu?amount=0.001")
        assertEquals(matrix.width, matrix.height)
        assertTrue("Expected native module width, got ${matrix.width}", matrix.width in 23..100)
    }

    @Test
    fun valuesStayAtTheCheckedStyle() {
        assertEquals(ErrorCorrectionLevel.Q, QrStyle.correctionLevel)
        assertEquals(0.85f, QrStyle.CELL_SIZE)
        assertEquals(0.28f, QrStyle.CORNER_RATIO)
        assertEquals(9, QrStyle.MARK_SIDE)
        assertEquals(33..41, QrStyle.markSymbolSizes)
    }

    @Test
    fun addressesCarryTheF() {
        val address = QrCode(qrBitMatrix(segwit))
        assertEquals(33, address.symbolSize)
        assertTrue(address.hasMark)
        val request = QrCode(qrBitMatrix(segwitRequest))
        assertEquals(41, request.symbolSize)
        assertTrue(request.hasMark)
    }

    @Test
    fun codesWithACentreAlignmentPatternLeaveTheFOut() {
        val large = QrCode(qrBitMatrix(taprootRequest))
        assertTrue(large.symbolSize >= 45)
        assertFalse(large.hasMark)
    }

    @Test
    fun theFClearsLittleOfTheCodeAndNoFinderOrTimingPattern() {
        for (payload in listOf(segwit, segwitRequest)) {
            val code = QrCode(qrBitMatrix(payload))
            var cleared = 0
            for (row in 0 until code.count) {
                for (column in 0 until code.count) {
                    if (!code.isUnderMark(row, column)) continue
                    cleared++
                    assertFalse(code.isFinder(row, column))
                    // The timing patterns run along symbol row and column 6.
                    assertNotEquals(6, row - QrCode.BORDER)
                    assertNotEquals(6, column - QrCode.BORDER)
                }
            }
            val share = cleared.toDouble() / (code.symbolSize * code.symbolSize)
            assertTrue("The f clears ${share * 100}% of the code", share < 0.08)
        }
    }

    @Test
    fun drawnCodesScan() {
        for (payload in listOf(segwit, segwitRequest, taprootRequest)) {
            for (lift in listOf(0f, 1f)) {
                assertEquals("lift $lift", payload, decode(render(QrCode(qrBitMatrix(payload)), 600, lift)))
            }
        }
    }

    @Test
    fun pathCacheIndexesExactDataCells() {
        for (payload in listOf(segwit, segwitRequest, taprootRequest)) {
            val code = QrCode(qrBitMatrix(payload))
            val cache = QrPathCache(code)
            assertEquals(code.cells().size, cache.cellCount())
        }
    }

    private class Raster(val side: Int, val pixels: BooleanArray)

    /**
     * Draws the code's shapes on a white card, as the Canvas does: each box
     * filled where a pixel's centre falls inside it, the finder rings even-odd.
     */
    private fun render(code: QrCode, px: Int, lift: Float): Raster {
        val pad = 40
        val side = px + 2 * pad
        val dark = BooleanArray(side * side)
        val pitch = px.toDouble() / code.count
        fun inside(box: QrBox, x: Double, y: Double): Boolean {
            val l = pad + box.left * pitch
            val t = pad + box.top * pitch
            val r = l + box.width * pitch
            val b = t + box.height * pitch
            if (x < l || x > r || y < t || y > b) return false
            val radius = box.corner * pitch
            val cx = x.coerceIn(l + radius, r - radius)
            val cy = y.coerceIn(t + radius, b - radius)
            return (x - cx) * (x - cx) + (y - cy) * (y - cy) <= radius * radius
        }
        fun paint(box: QrBox, toggle: Boolean) {
            val x0 = (pad + box.left * pitch).toInt().coerceAtLeast(0)
            val y0 = (pad + box.top * pitch).toInt().coerceAtLeast(0)
            val x1 = (pad + (box.left + box.width) * pitch).toInt().coerceAtMost(side - 1)
            val y1 = (pad + (box.top + box.height) * pitch).toInt().coerceAtMost(side - 1)
            for (y in y0..y1) for (x in x0..x1) {
                if (!inside(box, x + 0.5, y + 0.5)) continue
                val i = y * side + x
                dark[i] = if (toggle) !dark[i] else true
            }
        }
        code.cells { lift }.forEach { paint(it, toggle = false) }
        code.finderRings().forEach { paint(it, toggle = true) }
        code.solids().forEach { paint(it, toggle = false) }
        return Raster(side, dark)
    }

    private fun decode(raster: Raster): String {
        val pixels = IntArray(raster.pixels.size) { if (raster.pixels[it]) 0xff000000.toInt() else 0xffffffff.toInt() }
        val bitmap = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(raster.side, raster.side, pixels)))
        return QRCodeReader().decode(bitmap, mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE))).text
    }
}
