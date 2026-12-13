package com.swedishfrenchpress.felt.ui.blocks

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.swedishfrenchpress.felt.Core.AppTheme

/**
 * The tulip drawings (DESIGN.md, the Tulip look; twin of iOS `Tulip`), on a
 * 64 unit square that each shape scales to fit.
 */
internal object Tulip {
    const val BOX = 64f

    /** The tulip's pink, and the lighter pink at the top of your bloom. */
    fun petal(dark: Boolean): Color = if (dark) {
        Color(0.878f, 0.337f, 0.545f, 1f)
    } else {
        Color(0.851f, 0.275f, 0.490f, 1f)
    }

    fun petalLight(dark: Boolean): Color = if (dark) {
        Color(0.961f, 0.604f, 0.753f, 1f)
    } else {
        Color(0.969f, 0.663f, 0.776f, 1f)
    }

    /** Your bloom's stem and leaf: a plant's green, not the confirmed-state green. */
    fun leaf(dark: Boolean): Color = if (dark) {
        Color(0.298f, 0.702f, 0.427f, 1f)
    } else {
        Color(0.227f, 0.541f, 0.322f, 1f)
    }

    /** A mined bloom's greys: a step lighter in dark, so it holds against black. */
    fun minedSide(tones: BlockTones): Color = if (tones.dark) tones.gray2 else tones.gray3

    fun minedMiddle(tones: BlockTones): Color = if (tones.dark) {
        Color(0.486f, 0.486f, 0.502f, 1f)
    } else {
        tones.gray4
    }

    private inline fun scaledPath(rect: Rect, build: (Path, (Float) -> Float, (Float) -> Float) -> Unit): Path {
        val s = minOf(rect.width, rect.height) / BOX
        val ox = rect.center.x - BOX / 2f * s
        val oy = rect.center.y - BOX / 2f * s
        return Path().also { path ->
            build(path, { x -> ox + x * s }, { y -> oy + y * s })
        }
    }

    private fun Path.addBud(tx: (Float) -> Float, ty: (Float) -> Float) {
        moveTo(tx(18f), ty(14f))
        cubicTo(tx(17f), ty(33f), tx(23f), ty(44f), tx(32f), ty(44f))
        cubicTo(tx(41f), ty(44f), tx(47f), ty(33f), tx(46f), ty(14f))
        lineTo(tx(39.5f), ty(21f))
        lineTo(tx(32f), ty(8f))
        lineTo(tx(24.5f), ty(21f))
        close()
    }

    fun budPath(rect: Rect): Path = scaledPath(rect) { p, tx, ty -> p.addBud(tx, ty) }

    private const val ROW_BUD_BOX = 36f

    /**
     * Stemless tulip bud sized for 36dp ledger and vault row icons (twin of
     * iOS `Tulip.RowBud`): the same three-point crown and rounded base as
     * [budPath], widened slightly so row symbols sit comfortably inside
     * without a stem.
     */
    fun rowBudPath(rect: Rect): Path {
        val s = minOf(rect.width, rect.height) / ROW_BUD_BOX
        val ox = rect.center.x - ROW_BUD_BOX / 2f * s
        val oy = rect.center.y - ROW_BUD_BOX / 2f * s
        val tx: (Float) -> Float = { x -> ox + x * s }
        val ty: (Float) -> Float = { y -> oy + y * s }
        return Path().apply {
            moveTo(tx(5.5f), ty(7.5f))
            cubicTo(tx(4.2f), ty(24.5f), tx(9.8f), ty(33.5f), tx(18f), ty(33.5f))
            cubicTo(tx(26.2f), ty(33.5f), tx(31.8f), ty(24.5f), tx(30.5f), ty(7.5f))
            lineTo(tx(24.5f), ty(13.8f))
            lineTo(tx(18f), ty(3.2f))
            lineTo(tx(11.5f), ty(13.8f))
            close()
        }
    }

    /** Stemless bud container [Shape] for Tulip-theme 36dp row icons. */
    val RowBudShape: Shape = object : Shape {
        override fun createOutline(
            size: Size,
            layoutDirection: LayoutDirection,
            density: Density,
        ): Outline = Outline.Generic(rowBudPath(Rect(Offset.Zero, size)))
    }

    fun stemPath(rect: Rect, top: Float): Path = scaledPath(rect) { p, tx, ty ->
        p.moveTo(tx(32f), ty(top))
        p.lineTo(tx(32f), ty(62f))
    }

    fun leafPath(rect: Rect): Path = scaledPath(rect) { p, tx, ty ->
        p.moveTo(tx(32f), ty(59.5f))
        p.cubicTo(tx(25f), ty(57.5f), tx(20.5f), ty(52f), tx(20.5f), ty(45.5f))
        p.cubicTo(tx(26f), ty(47.5f), tx(31f), ty(52f), tx(32f), ty(59.5f))
        p.close()
    }

    enum class PetalSide { Leading, Center, Trailing }

    private fun Path.addPetal(side: PetalSide, tx: (Float) -> Float, ty: (Float) -> Float) {
        when (side) {
            PetalSide.Leading -> {
                moveTo(tx(32f), ty(46f))
                cubicTo(tx(20f), ty(46f), tx(12f), ty(36f), tx(11f), ty(16f))
                cubicTo(tx(20f), ty(20f), tx(28f), ty(30f), tx(32f), ty(46f))
            }
            PetalSide.Trailing -> {
                // Traced clockwise to match Leading and Center so combining all three
                // petals in bloomCellPath never cancels out under the non-zero winding rule.
                moveTo(tx(32f), ty(46f))
                cubicTo(tx(36f), ty(30f), tx(44f), ty(20f), tx(53f), ty(16f))
                cubicTo(tx(52f), ty(36f), tx(44f), ty(46f), tx(32f), ty(46f))
            }
            PetalSide.Center -> {
                moveTo(tx(24f), ty(44f))
                cubicTo(tx(22f), ty(30f), tx(26f), ty(16f), tx(32f), ty(7f))
                cubicTo(tx(38f), ty(16f), tx(42f), ty(30f), tx(40f), ty(44f))
            }
        }
        close()
    }

    fun petalPath(rect: Rect, side: PetalSide): Path = scaledPath(rect) { p, tx, ty -> p.addPetal(side, tx, ty) }

    fun shacklePath(rect: Rect, open: Boolean = false): Path = scaledPath(rect) { p, tx, ty ->
        if (open) {
            p.moveTo(tx(29f), ty(28.5f))
            p.lineTo(tx(29f), ty(24f))
            p.cubicTo(tx(29f), ty(20f), tx(35f), ty(20f), tx(35f), ty(24f))
        } else {
            p.moveTo(tx(29f), ty(28f))
            p.lineTo(tx(29f), ty(25.5f))
            p.cubicTo(tx(29f), ty(21.5f), tx(35f), ty(21.5f), tx(35f), ty(25.5f))
            p.lineTo(tx(35f), ty(28f))
        }
    }

    fun lockBodyPath(rect: Rect, open: Boolean = false): Path = scaledPath(rect) { p, tx, ty ->
        val s = minOf(rect.width, rect.height) / BOX
        val top = if (open) 28f else 27.5f
        p.addRoundRect(
            RoundRect(
                left = tx(26.75f),
                top = ty(top),
                right = tx(26.75f + 10.5f),
                bottom = ty(top + 8.5f),
                cornerRadius = CornerRadius(2f * s, 2f * s),
            ),
        )
    }

    /** Box-space (64x64) bud path cached so animated bud fills allocate zero Path objects per frame. */
    private val boxBudPath: Path = Path().apply {
        addBud({ it }, { it })
    }
    /** Unit-space bud path centered at origin so 79-cell grids allocate zero Path objects per frame. */
    private val unitCellPath: Path = Path().apply {
        addBud({ x -> x - 32f }, { y -> y - 26f })
    }

    /** Unit-space bloom path centered at origin so 79-cell grids allocate zero Path objects per frame. */
    private val unitBloomCellPath: Path = Path().apply {
        val tx: (Float) -> Float = { x -> x - 32f }
        val ty: (Float) -> Float = { y -> y - 26.5f }
        addPetal(PetalSide.Leading, tx, ty)
        addPetal(PetalSide.Center, tx, ty)
        addPetal(PetalSide.Trailing, tx, ty)
    }

    fun DrawScope.drawCell(center: Offset, side: Float, color: Color) {
        val s = side * 1.3f / 36f
        withTransform({
            translate(center.x, center.y)
            scale(s, s, Offset.Zero)
        }) {
            drawPath(unitCellPath, color)
        }
    }

    fun DrawScope.drawBloomCell(center: Offset, side: Float, color: Color) {
        val s = side * 1.05f / 36f
        withTransform({
            translate(center.x, center.y)
            scale(s, s, Offset.Zero)
        }) {
            drawPath(unitBloomCellPath, color)
        }
    }

    /**
     * One of the vault's 79 secrets: a tulip head, a little wider than the
     * cell, so the grid reads as a field of buds in rows.
     */
    fun cellPath(center: Offset, side: Float): Path {
        val s = side * 1.3f / 36f
        val ox = center.x - 32f * s
        val oy = center.y - 26f * s
        return Path().also { p ->
            p.addBud({ x -> ox + x * s }, { y -> oy + y * s })
        }
    }

    /**
     * The same cell opened: a bloom's three petals, so it reads wider and
     * open where the bud was closed, by shape as well as colour.
     */
    fun bloomCellPath(center: Offset, side: Float): Path {
        // A little smaller than the bud's scale: open, it is wider, and its
        // neighbours in the check must stay apart.
        val s = side * 1.05f / 36f
        val ox = center.x - 32f * s
        val oy = center.y - 26.5f * s
        return Path().also { p ->
            val tx: (Float) -> Float = { x -> ox + x * s }
            val ty: (Float) -> Float = { y -> oy + y * s }
            p.addPetal(PetalSide.Leading, tx, ty)
            p.addPetal(PetalSide.Center, tx, ty)
            p.addPetal(PetalSide.Trailing, tx, ty)
        }
    }

    /** Draws the stem and leaf at the tulip's stroke scale. */
    fun DrawScope.drawStem(rect: Rect, color: Color, top: Float) {
        val side = minOf(rect.width, rect.height)
        val strokeWidth = 2.6f * side / BOX
        drawPath(
            path = stemPath(rect, top),
            color = color,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
        )
        drawPath(path = leafPath(rect), color = color)
    }

    /**
     * A payment not yet in a block: a bud, filling with colour from the
     * bottom as its time passes.
     */
    fun DrawScope.drawBudBase(rect: Rect, tones: BlockTones) {
        val bud = budPath(rect)
        clipPath(bud, clipOp = ClipOp.Difference) {
            drawStem(rect, tones.gray3, top = 44f)
        }
        drawPath(bud, tones.glass)
    }

    fun DrawScope.drawBudLiquidAndRim(rect: Rect, level: Float, tones: BlockTones) {
        val clamped = level.coerceIn(0f, 1f)
        val s = minOf(rect.width, rect.height) / BOX
        if (s <= 0f) return
        val ox = rect.center.x - BOX / 2f * s
        val oy = rect.center.y - BOX / 2f * s
        val opacity = ((clamped - 0.005f) / 0.28f).coerceIn(0f, 1f)

        withTransform({
            translate(ox, oy)
            scale(s, s, Offset.Zero)
        }) {
            if (opacity > 0f) {
                val center = Offset(32f, 44f)
                val radius = 4f + 42f * clamped
                val innerStop = (clamped * 0.78f).coerceIn(0.12f, 0.78f)
                val petalColor = petal(tones.dark)
                val petalLightColor = petalLight(tones.dark)
                val brush = Brush.radialGradient(
                    0f to petalColor.copy(alpha = 0.90f * opacity),
                    innerStop to petalColor.copy(alpha = 0.74f * opacity),
                    0.86f to petalLightColor.copy(alpha = 0.32f * opacity),
                    1f to petalLightColor.copy(alpha = 0f),
                    center = center,
                    radius = radius,
                )
                clipPath(boxBudPath) {
                    // Stretch slightly vertically around the base so the centre petal leads.
                    withTransform({
                        scale(scaleX = 0.92f, scaleY = 1.12f, pivot = center)
                    }) {
                        drawCircle(
                            brush = brush,
                            radius = radius,
                            center = center,
                        )
                    }
                }
            }
            drawPath(
                boxBudPath,
                tones.ink.copy(alpha = 0.12f),
                style = Stroke(width = (1f * density) / s, join = StrokeJoin.Round),
            )
        }
    }

    /** A block in the chain: an open bloom, grey for somebody else's, pink for yours. */
    fun DrawScope.drawBloom(rect: Rect, yours: Boolean, openProgress: Float, tones: BlockTones) {
        val s = minOf(rect.width, rect.height) / BOX
        val ox = rect.center.x - BOX / 2f * s
        val oy = rect.center.y - BOX / 2f * s
        val pivot = Offset(ox + 32f * s, oy + 46f * s)
        val angle = 16f * (1f - openProgress.coerceIn(0f, 1f))
        val sideColor = if (yours) petal(tones.dark) else minedSide(tones)

        drawStem(rect, if (yours) leaf(tones.dark) else minedSide(tones), top = 46f)
        rotate(degrees = angle, pivot = pivot) {
            drawPath(petalPath(rect, PetalSide.Leading), sideColor)
        }
        rotate(degrees = -angle, pivot = pivot) {
            drawPath(petalPath(rect, PetalSide.Trailing), sideColor)
        }
        if (yours) {
            drawPath(
                path = petalPath(rect, PetalSide.Center),
                brush = Brush.verticalGradient(
                    colors = listOf(petalLight(tones.dark), petal(tones.dark)),
                    startY = oy + 7f * s,
                    endY = oy + 44f * s,
                ),
            )
        } else {
            drawPath(petalPath(rect, PetalSide.Center), minedMiddle(tones))
        }
    }

    /** The vault holding bitcoin: a closed bud in the inverted ink, padlocked. */
    fun DrawScope.drawLockedBud(rect: Rect, tones: BlockTones) {
        val side = minOf(rect.width, rect.height)
        drawStem(rect, tones.gray2, top = 44f)
        drawPath(budPath(rect), tones.ink)
        drawPath(
            path = shacklePath(rect),
            color = tones.background,
            style = Stroke(width = 1.9f * side / BOX),
        )
        drawPath(lockBodyPath(rect), tones.background)
    }
}

/** One of the vault's 79 secrets (or a lane square) drawn in the active [AppTheme]. */
internal fun DrawScope.drawThemeCell(theme: AppTheme, center: Offset, side: Float, color: Color) {
    when (theme) {
        AppTheme.Blocks -> drawRoundRect(
            color = color,
            topLeft = Offset(center.x - side / 2f, center.y - side / 2f),
            size = Size(side, side),
            cornerRadius = CornerRadius(side * 0.28f),
        )
        AppTheme.Tulip -> with(Tulip) { drawCell(center, side, color) }
    }
}

/** The same cell once lit as found: the square as it is, the bud opened into a bloom. */
internal fun DrawScope.drawThemeOpenCell(theme: AppTheme, center: Offset, side: Float, color: Color) {
    when (theme) {
        AppTheme.Blocks -> drawRoundRect(
            color = color,
            topLeft = Offset(center.x - side / 2f, center.y - side / 2f),
            size = Size(side, side),
            cornerRadius = CornerRadius(side * 0.28f),
        )
        AppTheme.Tulip -> with(Tulip) { drawBloomCell(center, side, color) }
    }
}

/** The colour a found cell lights: the confirmed green, or the tulip's pink. */
internal fun AppTheme.foundColor(tones: BlockTones): Color = when (this) {
    AppTheme.Blocks -> tones.green
    AppTheme.Tulip -> Tulip.petal(tones.dark)
}
