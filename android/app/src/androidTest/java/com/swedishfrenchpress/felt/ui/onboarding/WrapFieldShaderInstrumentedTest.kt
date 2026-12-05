package com.swedishfrenchpress.felt.ui.onboarding

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Picture
import android.os.Build
import androidx.test.core.graphics.writeToTestStorage
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The onboarding field's shader is text until a phone compiles it, so only a
 * device can say that it compiles and draws ribbons. This also makes the
 * still pictures the app shows where there are no runtime shaders (before
 * Android 13, and in previews): [writesTheStillPictures] saves them to the
 * test storage, from where they are copied into `res/drawable-nodpi` as
 * `wrap_field_dark` and `wrap_field_light`.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = Build.VERSION_CODES.TIRAMISU)
class WrapFieldShaderInstrumentedTest {
    @Test
    fun theFieldStartsFromThePageColourAndRisesFromTheBottom() {
        for (dark in listOf(true, false)) {
            val page = if (dark) Color.BLACK else Color.WHITE
            // No grain, so the page colour can be compared exactly.
            val field = render(width = 180, height = 400, dark = dark, strength = 1f, grain = 0f)

            // Far from the bottom edge there is nothing but the page.
            for (x in 0 until field.width step 20) {
                assertEquals("top row, x=$x, dark=$dark", page, field.getPixel(x, 0))
            }
            // Near the bottom the ribbons are there.
            val differing = (0 until field.width).count { x ->
                distance(field.getPixel(x, field.height * 4 / 5), page) > 40
            }
            assertTrue("ribbons near the bottom, dark=$dark, found $differing", differing > field.width / 4)
        }
    }

    @Test
    fun aQuietFieldStaysCloseToThePage() {
        val field = render(width = 180, height = 400, dark = true, strength = WrapFieldLook.BACKGROUND_STRENGTH)
        var furthest = 0
        for (y in 0 until field.height step 4) {
            for (x in 0 until field.width step 4) {
                furthest = maxOf(furthest, distance(field.getPixel(x, y), Color.BLACK))
            }
        }
        // A fifth of the way from black to the palette's lightest pink, at most.
        assertTrue("furthest from the page: $furthest", furthest in 10..60)
    }

    @Test
    fun writesTheStillPictures() {
        for (dark in listOf(true, false)) {
            val still = render(
                width = STILL_WIDTH,
                height = STILL_HEIGHT,
                dark = dark,
                strength = WrapFieldLook.BACKGROUND_STRENGTH,
            )
            still.writeToTestStorage(if (dark) "wrap_field_dark" else "wrap_field_light")
        }
    }

    private fun render(
        width: Int,
        height: Int,
        dark: Boolean,
        strength: Float,
        grain: Float = WrapFieldLook.GRAIN,
    ): Bitmap {
        val shader = WrapFieldPainter().configure(
            width = width.toFloat(),
            height = height.toFloat(),
            time = WrapFieldLook.TIME_OFFSET_SECONDS,
            strength = strength,
            dark = dark,
        )
        shader.setFloatUniform("grain", grain)
        // A runtime shader needs the graphics chip: a picture drawn into a
        // hardware bitmap goes through it, then is copied out to be read.
        val picture = Picture()
        picture.beginRecording(width, height).drawPaint(Paint().apply { this.shader = shader })
        picture.endRecording()
        val drawn = Bitmap.createBitmap(picture, width, height, Bitmap.Config.HARDWARE)
        return drawn.copy(Bitmap.Config.ARGB_8888, false)
    }

    /** The largest difference between two colours' channels, 0 to 255. */
    private fun distance(a: Int, b: Int): Int = maxOf(
        kotlin.math.abs(Color.red(a) - Color.red(b)),
        kotlin.math.abs(Color.green(a) - Color.green(b)),
        kotlin.math.abs(Color.blue(a) - Color.blue(b)),
    )

    private companion object {
        /** A phone's shape, 9 by 20, at two thirds of a 1080 by 2400 screen. */
        const val STILL_WIDTH = 720
        const val STILL_HEIGHT = 1600
    }
}
