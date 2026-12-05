package com.swedishfrenchpress.felt.ui.onboarding

import androidx.compose.ui.graphics.toArgb
import com.swedishfrenchpress.felt.ui.theme.DarkInkColorScheme
import com.swedishfrenchpress.felt.ui.theme.LightInkColorScheme
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The numbers behind the onboarding field. They are the ones iOS draws with
 * (`WrapFieldView.swift`), so the two apps show the same ribbons, and the
 * field has to start from the page colour or it would show as a rectangle.
 */
class WrapFieldLookTest {
    @Test
    fun `the field starts from the page colour in both themes`() {
        assertEquals(DarkInkColorScheme.background.toArgb() and 0xFFFFFF, WrapFieldLook.DarkPalette.first().second)
        assertEquals(LightInkColorScheme.background.toArgb() and 0xFFFFFF, WrapFieldLook.LightPalette.first().second)
        assertEquals(0f, WrapFieldLook.DarkPalette.first().first)
        assertEquals(0f, WrapFieldLook.LightPalette.first().first)
    }

    @Test
    fun `the palettes are the roses' colours at the positions iOS uses`() {
        val positions = listOf(0f, 0.25f, 0.45f, 0.62f, 0.8f, 1f)
        assertEquals(positions, WrapFieldLook.DarkPalette.map { it.first })
        assertEquals(positions, WrapFieldLook.LightPalette.map { it.first })
        assertEquals(
            listOf(0x000000, 0x173326, 0x3B6B52, 0x8C3A5C, 0xD4699A, 0xF7C5DC),
            WrapFieldLook.DarkPalette.map { it.second },
        )
        assertEquals(
            listOf(0xFFFFFF, 0xFBE6EF, 0xF2A9C8, 0xD4699A, 0x5F8F74, 0x234A38),
            WrapFieldLook.LightPalette.map { it.second },
        )
    }

    @Test
    fun `the look is the one iOS draws`() {
        assertEquals(0.2f, WrapFieldLook.BACKGROUND_STRENGTH)
        assertEquals(0.5f, WrapFieldLook.CURTAIN_STRENGTH)
        assertEquals(0.35f, WrapFieldLook.GRAIN)
        assertEquals(28f, WrapFieldLook.TURN_DEGREES)
        assertEquals(1.15f, WrapFieldLook.SCALE)
        assertEquals(2.71f, WrapFieldLook.TIME_OFFSET_SECONDS)
        assertEquals(30, WrapFieldLook.FRAMES_PER_SECOND)
    }

    @Test
    fun `colours go to the shader as OKLab with their positions`() {
        // White and black are the ends of OKLab's lightness, with no colour.
        assertArrayEquals(doubleArrayOf(1.0, 0.0, 0.0), WrapFieldLook.oklab(0xFFFFFF), 1e-4)
        assertArrayEquals(doubleArrayOf(0.0, 0.0, 0.0), WrapFieldLook.oklab(0x000000), 1e-9)
        // The rose in the middle of both palettes, worked out separately
        // from the OKLab matrices.
        assertArrayEquals(doubleArrayOf(0.66068, 0.14377, -0.01760), WrapFieldLook.oklab(0xD4699A), 1e-4)

        val stops = WrapFieldLook.DarkStops
        assertEquals(WrapFieldLook.STOP_COUNT * 4, stops.size)
        assertEquals(listOf(0f, 0.25f, 0.45f, 0.62f, 0.8f, 1f), (0 until 6).map { stops[it * 4 + 3] })
        assertEquals(0.66068f, stops[4 * 4], 1e-4f)
        assertTrue("the shader declares as many stops as a palette has", "float4 stops[6]" in WRAP_FIELD_AGSL)
    }

    @Test
    fun `the mask keeps the field clear of the title`() {
        // Fully clear down to 30% of the height, fully there from 60%.
        assertEquals(0.3f, WrapFieldLook.MASK_CLEAR_END)
        assertEquals(0.6f, WrapFieldLook.MASK_FULL_START)
    }

    @Test
    fun `the shader file keeps the license of the work it comes from`() {
        val source = sequenceOf(
            File("src/main/java/com/swedishfrenchpress/felt/ui/onboarding/WrapFieldShader.kt"),
            File("app/src/main/java/com/swedishfrenchpress/felt/ui/onboarding/WrapFieldShader.kt"),
        ).firstOrNull { it.isFile }?.readText() ?: error("cannot locate WrapFieldShader.kt")
        val notice = source.substringBefore("package com.swedishfrenchpress.felt")

        assertTrue("ittybitty/wrap" in notice)
        assertTrue("MIT License" in notice)
        assertTrue("Copyright (c) 2026 Blake" in notice)
        assertTrue("The above copyright notice and this permission notice shall be included" in notice)
        assertTrue("THE SOFTWARE IS PROVIDED \"AS IS\"" in notice)
    }
}
