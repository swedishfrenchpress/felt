package com.swedishfrenchpress.felt.ui.vault

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path

/**
 * Espresso Systems' sunburst, the mark in their wordmark on espressosys.com,
 * drawn from its own outline (a 323 by 323 box) so it can be filled, blurred
 * and scaled like any shape. Shown only beside what Espresso's own list says.
 *
 * The same points as `EspressoMark` in the iPhone app.
 */
object EspressoMark {
    /** The side of the box the outline is drawn in. */
    const val SIDE = 323f

    /** The outline, in its own 323 by 323 box. */
    private val outline: Path by lazy { Path().apply { drawOutline() } }

    /** The mark filling the largest square centred in [size], placed at [topLeft]. */
    fun path(size: Size, topLeft: Offset = Offset.Zero): Path {
        val side = minOf(size.width, size.height)
        val scale = side / SIDE
        val path = Path()
        path.addPath(outline)
        path.transform(
            Matrix().apply {
                translate(topLeft.x + (size.width - side) / 2f, topLeft.y + (size.height - side) / 2f)
                scale(scale, scale)
            },
        )
        return path
    }
}

private fun Path.drawOutline() {
    moveTo(203.305f, 102.1f)
    cubicTo(207.105f, 102.1f, 210.705f, 102.5f, 214.305f, 103.1f)
    lineTo(214.305f, 10.0996f)
    lineTo(192.305f, 10.0996f)
    lineTo(192.305f, 103.2f)
    cubicTo(195.805f, 102.5f, 199.505f, 102.1f, 203.305f, 102.1f)
    close()

    moveTo(170.303f, 112.1f)
    lineTo(80.6031f, 20f)
    lineTo(62.2031f, 38.4f)
    lineTo(154.303f, 128.2f)
    cubicTo(158.603f, 121.9f, 164.003f, 116.4f, 170.303f, 112.1f)
    close()

    moveTo(154.105f, 128.5f)
    lineTo(25.0047f, 72.0996f)
    lineTo(14.3047f, 97.9996f)
    lineTo(145.405f, 149.4f)
    cubicTo(147.005f, 141.8f, 150.005f, 134.7f, 154.105f, 128.5f)
    close()

    moveTo(260.603f, 147.2f)
    lineTo(312.503f, 124.5f)
    lineTo(306.403f, 109.7f)
    lineTo(253.703f, 130.4f)
    cubicTo(256.803f, 135.5f, 259.103f, 141.2f, 260.603f, 147.2f)
    close()

    moveTo(235.205f, 111.5f)
    lineTo(264.105f, 40.4998f)
    lineTo(245.605f, 32.7998f)
    lineTo(215.805f, 103.4f)
    cubicTo(222.805f, 105f, 229.305f, 107.7f, 235.205f, 111.5f)
    close()

    moveTo(251.302f, 126.9f)
    lineTo(296.102f, 80.9002f)
    lineTo(283.402f, 68.2002f)
    lineTo(237.402f, 113f)
    cubicTo(242.802f, 116.9f, 247.502f, 121.6f, 251.302f, 126.9f)
    close()

    moveTo(191.505f, 103.3f)
    lineTo(149.505f, 0f)
    lineTo(127.305f, 9.2f)
    lineTo(170.605f, 111.9f)
    cubicTo(176.905f, 107.8f, 183.905f, 104.8f, 191.505f, 103.3f)
    close()

    moveTo(203.305f, 220.1f)
    cubicTo(199.505f, 220.1f, 195.905f, 219.7f, 192.305f, 219.1f)
    lineTo(192.305f, 312.4f)
    lineTo(214.305f, 312.4f)
    lineTo(214.305f, 219.1f)
    cubicTo(210.705f, 219.7f, 207.005f, 220.1f, 203.305f, 220.1f)
    close()

    moveTo(215.805f, 218.8f)
    lineTo(245.705f, 289.6f)
    lineTo(264.205f, 281.9f)
    lineTo(235.305f, 210.7f)
    cubicTo(229.305f, 214.5f, 222.805f, 217.3f, 215.805f, 218.8f)
    close()

    moveTo(237.402f, 209.2f)
    lineTo(283.502f, 254.1f)
    lineTo(296.202f, 241.4f)
    lineTo(251.302f, 195.3f)
    cubicTo(247.502f, 200.7f, 242.802f, 205.4f, 237.402f, 209.2f)
    close()

    moveTo(145.403f, 172.8f)
    lineTo(14.2031f, 224.3f)
    lineTo(24.9031f, 250.2f)
    lineTo(154.103f, 193.8f)
    cubicTo(150.003f, 187.5f, 147.003f, 180.4f, 145.403f, 172.8f)
    close()

    moveTo(170.705f, 210.3f)
    lineTo(127.305f, 313.2f)
    lineTo(149.505f, 322.4f)
    lineTo(191.605f, 218.9f)
    cubicTo(183.905f, 217.4f, 176.905f, 214.4f, 170.705f, 210.3f)
    close()

    moveTo(154.304f, 194f)
    lineTo(62.0039f, 284f)
    lineTo(80.4039f, 302.4f)
    lineTo(170.304f, 210.1f)
    cubicTo(164.004f, 205.8f, 158.604f, 200.4f, 154.304f, 194f)
    close()

    moveTo(315.602f, 168.2f)
    lineTo(0.101562f, 176f)
    lineTo(0.101562f, 146f)
    lineTo(315.702f, 154.2f)
    lineTo(315.602f, 168.2f)
    close()
}

