package com.swedishfrenchpress.felt.ui.vault

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path

/**
 * Blockstream's explorer mark (from Blockstream/esplora's `dark-logo-icon.svg`,
 * a 44 by 45 box), drawn whole or in its three parts. On the move's timeline
 * each row's mark is one colour, the line's own grey; only the glow behind the
 * card's corner wears Blockstream's own colours.
 *
 * The same points as `BlockstreamMark` in the iPhone app.
 */
object BlockstreamMark {
    /** The whole mark in the largest square centred in [size], placed at [topLeft]. */
    fun path(size: Size, topLeft: Offset = Offset.Zero): Path = Path().apply {
        addPath(lowerArc(size, topLeft))
        addPath(upperArc(size, topLeft))
        addPath(pointer(size, topLeft))
    }

    /** The lower-right arc. */
    fun lowerArc(size: Size, topLeft: Offset = Offset.Zero): Path = scaled(size, topLeft) { x, y ->
        moveTo(x(32.5554f), y(33.5868f))
        cubicTo(x(30.0384f), y(36.1238f), x(26.8595f), y(37.5723f), x(23.5761f), y(37.9411f))
        lineTo(x(20.4756f), y(44.8236f))
        cubicTo(x(26.5286f), y(45.2099f), x(32.7209f), y(43.0766f), x(37.3456f), y(38.4151f))
        cubicTo(x(45.4278f), y(30.2684f), x(45.8633f), y(17.346f), x(38.6607f), y(8.6814f))
        lineTo(x(33.8444f), y(13.5361f))
        cubicTo(x(38.4081f), y(19.5056f), x(37.9813f), y(28.1264f), x(32.5554f), y(33.5956f))
        close()
    }

    /** The upper-left arc. */
    fun upperArc(size: Size, topLeft: Offset = Offset.Zero): Path = scaled(size, topLeft) { x, y ->
        moveTo(x(7.11552f), y(19.5319f))
        cubicTo(x(7.71646f), y(16.7842f), x(9.06641f), y(14.1769f), x(11.1741f), y(12.0436f))
        cubicTo(x(16.6609f), y(6.51301f), x(25.3529f), y(6.13552f), x(31.2752f), y(10.9024f))
        lineTo(x(36.0827f), y(6.05651f))
        cubicTo(x(27.4953f), y(-1.37034f), x(14.5359f), y(-0.984068f), x(6.39265f), y(7.22409f))
        cubicTo(x(2.27313f), y(11.3764f), x(0.148059f), y(16.7754f), x(0f), y(22.227f))
        lineTo(x(7.11552f), y(19.5407f))
        close()
    }

    /** The pointer in the middle. */
    fun pointer(size: Size, topLeft: Offset = Offset.Zero): Path = scaled(size, topLeft) { x, y ->
        moveTo(x(1.4458f), y(26.3883f))
        lineTo(x(13.1163f), y(30.2508f))
        lineTo(x(16.2952f), y(42.9274f))
        lineTo(x(27.3996f), y(17.425f))
        close()
    }

    /** The 44 by 45 box scaled to the largest square centred in [size]. */
    private inline fun scaled(size: Size, topLeft: Offset, draw: Path.(x: (Float) -> Float, y: (Float) -> Float) -> Unit): Path {
        val side = minOf(size.width, size.height)
        val scale = side / 45f
        val ox = topLeft.x + size.width / 2f - (44f * scale) / 2f
        val oy = topLeft.y + size.height / 2f - (45f * scale) / 2f
        return Path().apply { draw({ ox + it * scale }, { oy + it * scale }) }
    }
}
