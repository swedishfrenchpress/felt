package com.swedishfrenchpress.felt.ui.send

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * The block card's waiting glass, as the Send tab draws it twice: the window
 * an address is read through and the empty block of Send's empty state (iOS
 * `SendWindow` and `SendEmptyState`). Kept here, in the Send tab's own files,
 * so the two read as one drawing without leaning on the block card's port.
 */

/** iOS `secondarySystemFill` without its blue tint: grey 120 at 16% (light) or 32% (dark). */
@Composable
internal fun blockGlassFill(): Color =
    BlockGlassGrey.copy(alpha = if (isDarkCanvas()) 0.32f else 0.16f)

/** The canvas is the dark theme's black. */
@Composable
internal fun isDarkCanvas(): Boolean = MaterialTheme.colorScheme.background.luminance() < 0.5f

private val BlockGlassGrey = Color(0xFF787878)

/** The frame's corners, as a share of its side. */
private const val FrameCornerShare = 0.22f

/** The face sits this share of the side in from each edge. */
private const val FaceInsetShare = 0.125f

/** The face's corners, as a share of the frame's. */
private const val FaceCornerShare = 0.6f

/**
 * A glass block [side] square: a translucent frame with a 1 dp edge at 8% ink
 * and, inset an eighth of the side, a face of the same glass laid over it, so
 * the face reads a shade deeper. [drawFace] draws on the face, clipped to it.
 */
@Composable
internal fun BlockGlass(
    side: Dp,
    modifier: Modifier = Modifier,
    drawFace: DrawScope.() -> Unit,
) {
    BlockGlassFrame(side = side, modifier = modifier) {
        Canvas(Modifier.fillMaxSize()) { drawFace() }
    }
}

/**
 * The same block with anything on its face: [face] fills the face and is
 * clipped to it. With [solid] the page's own colour lies under the glass, so
 * a block that moves over other content never shows it through itself.
 */
@Composable
internal fun BlockGlassFrame(
    side: Dp,
    modifier: Modifier = Modifier,
    solid: Boolean = false,
    face: @Composable BoxScope.() -> Unit,
) {
    val fill = blockGlassFill()
    val frame = RoundedCornerShape(side * FrameCornerShare)
    val faceShape = RoundedCornerShape(side * FrameCornerShare * FaceCornerShare)
    Box(
        modifier = modifier
            .size(side)
            .clip(frame)
            .then(if (solid) Modifier.background(MaterialTheme.colorScheme.background, frame) else Modifier)
            .background(fill, frame)
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f), frame),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .padding(side * FaceInsetShare)
                .fillMaxSize()
                .clip(faceShape)
                .background(fill),
            content = face,
        )
    }
}

/**
 * The geometry of a [count] by [count] grid of the padlock grid's cells on a
 * square face [face] wide: a margin of 12.3% each side, cells at two thirds of
 * their pitch.
 */
internal class FaceGrid(face: Float, val count: Int) {
    val margin = face * 0.123f
    val pitch = (face - 2 * margin) / count
    val cell = pitch * 0.66f

    /** The vertical centre of [row]. */
    fun rowCentre(row: Int): Float = margin + (row + 0.5f) * pitch
}

/** One rounded cell of [grid] at [column], [row]: corners at 28% of its side. */
internal fun DrawScope.drawGridCell(grid: FaceGrid, column: Int, row: Int, color: Color) {
    val inset = (grid.pitch - grid.cell) / 2
    drawRoundRect(
        color = color,
        topLeft = Offset(grid.margin + column * grid.pitch + inset, grid.margin + row * grid.pitch + inset),
        size = Size(grid.cell, grid.cell),
        cornerRadius = CornerRadius(grid.cell * 0.28f),
    )
}
