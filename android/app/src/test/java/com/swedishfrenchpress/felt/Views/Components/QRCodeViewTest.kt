package com.swedishfrenchpress.felt.Views.Components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QRCodeViewTest {
    @Test
    fun qrBitMatrixUsesNativeModuleDimensions() {
        val matrix = qrBitMatrix("bitcoin:bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu?amount=0.001")
        assertEquals(matrix.width, matrix.height)
        assertTrue("Expected native module width, got ${matrix.width}", matrix.width in 23..100)
    }
}
