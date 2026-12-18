package com.swedishfrenchpress.felt.ui.history

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swedishfrenchpress.felt.ui.components.ShrincsnetColor
import com.swedishfrenchpress.felt.ui.theme.FeltMotion
import com.swedishfrenchpress.felt.ui.theme.FeltTheme
import com.swedishfrenchpress.felt.ui.theme.atSize
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import com.swedishfrenchpress.felt.ui.vault.grouped
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * A SHRINCS key as its two trees, with the path a payment's signature took
 * in SHRINCSnet's cyan (iOS `ShrincsKeyFigure`). Shown under Checked by
 * SHRINCSnet on a payment out (DESIGN.md, "SHRINCS key figure").
 *
 * On the left, the stateful tree: unbalanced and left-leaning, 64 levels
 * deep, so compact signature n is the right-hand leaf n levels down and the
 * 65th is the left-hand leaf at the bottom. On the right, the stateless
 * hypertree: 5 layers (each a tree of 512 leaves, drawn as a root and two
 * leaves) over the 10 FORS trees, whose roots form one value (a capsule). A
 * leaf of each layer signs the root of the layer below.
 *
 * One grid, one node (felt's rounded square), one line weight, lines that
 * stop short of the nodes they join. The path lights from the leaf up to the
 * root, as a verifier walks it, each time the figure appears; with reduced
 * motion it is drawn at rest.
 */
@Composable
internal fun ShrincsKeyFigure(signed: ShrincsKeyDrawing.Signed, signatureBytes: Int, modifier: Modifier = Modifier) {
    val reduceMotion = rememberReducedMotion()
    val drawing = remember(signed) { ShrincsKeyDrawing(signed) }
    val progress = remember(signed) { Animatable(if (reduceMotion) 1f else 0f) }
    LaunchedEffect(signed) {
        if (progress.value != 0f) return@LaunchedEffect
        if (reduceMotion) {
            progress.snapTo(1f)
        } else {
            progress.animateTo(
                1f,
                tween(FeltMotion.ShrincsKeyDrawMs, delayMillis = FeltMotion.ShrincsKeyDrawDelayMs, easing = FeltMotion.ShrincsKeyDrawEasing),
            )
        }
    }
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val ink = MaterialTheme.colorScheme.onSurface
    val line = ink.copy(alpha = if (dark) 0.2f else 0.24f)
    val used = ink.copy(alpha = if (dark) 0.34f else 0.3f)
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    val caption = shrincsKeyCaption(signed, signatureBytes)
    val measurer = rememberTextMeasurer()
    // The gap's label is measured at one pixel a point, then scaled with the
    // drawing, so it stays 10 points of the drawing's 300 at any width.
    val gapText = remember(drawing, measurer, secondary) {
        drawing.gapLabel?.let { (text, _) ->
            measurer.measure(text, TextStyle(color = secondary).atSize(10.sp), density = Density(1f))
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("shrincs-key-figure")
            .clearAndSetSemantics { contentDescription = caption },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Canvas(
                Modifier
                    .widthIn(max = 340.dp)
                    .fillMaxWidth()
                    .aspectRatio(ShrincsKeyDrawing.WIDTH / ShrincsKeyDrawing.HEIGHT),
            ) {
                val factor = size.width / ShrincsKeyDrawing.WIDTH
                withTransform({ scale(factor, factor, pivot = Offset.Zero) }) {
                    val width = ShrincsKeyDrawing.LINE_WIDTH
                    val node = ShrincsKeyDrawing.NODE

                    for (l in drawing.lines) {
                        val (a, b) = ShrincsKeyDrawing.trimmed(l)
                        drawLine(line, a, b, strokeWidth = width, cap = StrokeCap.Round)
                    }

                    for (c in drawing.capsules) {
                        val topLeft = Offset(c.from.x - node / 2 - 5, c.from.y - node / 2 - 5)
                        val rect = Size(c.to.x - c.from.x + node + 10, node + 10)
                        drawRoundRect(
                            line,
                            topLeft = topLeft,
                            size = rect,
                            cornerRadius = CornerRadius(rect.height / 2),
                            style = Stroke(width),
                        )
                    }

                    for (n in drawing.nodes) {
                        val topLeft = Offset(n.point.x - node / 2, n.point.y - node / 2)
                        when (n.fill) {
                            ShrincsKeyDrawing.Fill.Solid ->
                                drawRoundRect(line, topLeft, Size(node, node), CornerRadius(2.3f))
                            ShrincsKeyDrawing.Fill.Used ->
                                drawRoundRect(used, topLeft, Size(node, node), CornerRadius(2.3f))
                            ShrincsKeyDrawing.Fill.Hollow ->
                                drawRoundRect(
                                    line,
                                    topLeft = Offset(topLeft.x + 0.6f, topLeft.y + 0.6f),
                                    size = Size(node - 1.2f, node - 1.2f),
                                    cornerRadius = CornerRadius(2f),
                                    style = Stroke(width),
                                )
                        }
                    }

                    val label = drawing.gapLabel
                    if (label != null && gapText != null) {
                        val at = label.second
                        drawText(
                            gapText,
                            topLeft = Offset(at.x - gapText.size.width, at.y - gapText.size.height / 2f),
                        )
                    }

                    // The path, drawn from the leaf up to the root.
                    val shown = progress.value
                    val segments = drawing.path.map { ShrincsKeyDrawing.trimmed(it) }
                    val total = segments.sumOf { (a, b) -> (b - a).getDistance().toDouble() }.toFloat()
                    var left = total * shown
                    for ((a, b) in segments) {
                        if (left <= 0f) break
                        val length = (b - a).getDistance()
                        val end = if (left >= length || length <= 0f) b else a + (b - a) * (left / length)
                        drawLine(ShrincsnetColor, a, end, strokeWidth = 1.75f, cap = StrokeCap.Round)
                        left -= length
                    }

                    // Its nodes light as the path reaches them, each from 0.9 scale.
                    for ((point, at) in drawing.lit) {
                        val lit = min(max((shown - at * 0.92f) / 0.08f, 0f), 1f)
                        if (lit <= 0f) continue
                        val side = node * (0.9f + 0.1f * lit)
                        drawRoundRect(
                            ShrincsnetColor,
                            topLeft = Offset(point.x - side / 2, point.y - side / 2),
                            size = Size(side, side),
                            cornerRadius = CornerRadius(2.3f),
                            alpha = lit,
                        )
                    }
                }
            }
        }

        Row(Modifier.fillMaxWidth()) {
            Text("Stateful tree", style = MaterialTheme.typography.bodySmall, color = secondary)
            Spacer(Modifier.weight(1f))
            Text("Stateless hypertree", style = MaterialTheme.typography.bodySmall, color = secondary)
        }

        Text(
            caption,
            style = FeltTheme.type.metadata,
            color = secondary,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

/** The sentence under the figure, and what TalkBack says for it. */
internal fun shrincsKeyCaption(signed: ShrincsKeyDrawing.Signed, signatureBytes: Int): String {
    val bytes = grouped(signatureBytes.toLong())
    return when (signed) {
        is ShrincsKeyDrawing.Signed.Compact -> {
            val depth = min(signed.number, 64)
            "Compact signature ${signed.number} of 65: its leaf is $depth ${if (depth == 1) "level" else "levels"} down, so $bytes bytes."
        }
        ShrincsKeyDrawing.Signed.Stateless ->
            "Stateless: through the 10 FORS trees and one leaf of each of the hypertree's 5 layers, $bytes bytes."
    }
}

// region The geometry

/** Where everything goes, in a 300 by 206 point drawing (iOS `ShrincsKeyDrawing`). */
internal class ShrincsKeyDrawing(signed: Signed) {
    /** Which signature a payment out made with its SHRINCS key. */
    sealed interface Signed {
        /** Compact signature [number] of 65. */
        data class Compact(val number: Int) : Signed

        data object Stateless : Signed
    }

    enum class Fill {
        /** A node inside a tree. */
        Solid,

        /** A leaf an earlier signature used. */
        Used,

        /** A leaf not used, or not known to be. */
        Hollow,
    }

    data class Node(val point: Offset, val fill: Fill)

    data class Line(val from: Offset, val to: Offset, val trimFrom: Boolean = true, val trimTo: Boolean = true)

    data class Capsule(val from: Offset, val to: Offset)

    val nodes = mutableListOf<Node>()
    val lines = mutableListOf<Line>()
    val capsules = mutableListOf<Capsule>()

    /** "26 more levels", where the spine skips its middle, and where its right edge sits. */
    var gapLabel: Pair<String, Offset>? = null
        private set

    /** The path the signature took, leaf first. */
    val path = mutableListOf<Line>()

    /** Lit nodes, each with when it lights along the path, 0 to 1. */
    val lit = mutableListOf<Pair<Offset, Float>>()

    private class SpineNode(val depth: Int, val point: Offset)

    private class Leaf(val depth: Int, val point: Offset, val parent: Offset)

    private class Layer(val root: Offset, val kids: List<Offset>)

    init {
        val u = UNIT
        val sf = Offset(126f, 14f)
        val sl = Offset(234f, 14f)

        // The stateful tree. Close up for the first five compact signatures;
        // from the sixth, the spine's middle is skipped and labelled, so
        // every row keeps the grid.
        val number = (signed as? ShrincsKeyDrawing.Signed.Compact)?.number ?: 0
        val known = number > 0
        val deep = number >= 6
        val depths: List<Int?> = if (deep) {
            listOf(0, 1, 2, null, min(number, 64) - 1, min(number, 64))
        } else {
            (0..6).toList()
        }
        val spine: List<SpineNode?> = depths.mapIndexed { row, d ->
            d?.let { SpineNode(it, Offset(sf.x - u * 0.9f * row, sf.y + u * row)) }
        }
        for (i in 1 until spine.size) {
            val b = spine[i] ?: continue
            val a = spine[i - 1]
            if (a != null) {
                lines += Line(a.point, b.point)
            } else {
                val top = spine.getOrNull(i - 2) ?: continue
                lines += Line(top.point, b.point)
                gapLabel = "${b.depth - top.depth - 1} more levels" to
                    Offset((top.point.x + b.point.x) / 2 - 10, (top.point.y + b.point.y) / 2)
            }
        }
        // Each spine node's right-hand child is a leaf; at the bottom of the
        // tree (depth 64) the spine node is itself the 65th leaf.
        val leaves = mutableListOf<Leaf>()
        for ((i, entry) in spine.withIndex()) {
            val s = entry ?: continue
            if (s.depth >= 64) continue
            if (s.depth > 0 && i + 1 < spine.size && spine[i + 1] == null) continue
            leaves += Leaf(s.depth + 1, Offset(s.point.x + u * 0.9f, s.point.y + u), s.point)
        }
        for (leaf in leaves) lines += Line(leaf.parent, leaf.point)
        val bottom = checkNotNull(spine.last())
        val bottomIsLeaf = bottom.depth == 64
        nodes += Node(sf, Fill.Solid)
        for (entry in spine.drop(1)) {
            val s = entry ?: continue
            val isLeaf = bottomIsLeaf && s.depth == bottom.depth
            nodes += Node(s.point, if (isLeaf) Fill.Hollow else Fill.Solid)
        }
        // The leaves above this one were used by earlier compact signatures:
        // the counter only goes up.
        for (leaf in leaves) {
            nodes += Node(leaf.point, if (known && leaf.depth < number) Fill.Used else Fill.Hollow)
        }

        // The stateless hypertree.
        val layers = mutableListOf<Layer>()
        for (k in 0 until 5) {
            val root = Offset(sl.x, sl.y + u * 2 * k)
            val kids = listOf(Offset(root.x - u * 0.9f, root.y + u), Offset(root.x + u * 0.9f, root.y + u))
            for (kid in kids) lines += Line(root, kid)
            if (k > 0) lines += Line(layers[k - 1].kids[0], root)
            nodes += Node(root, Fill.Solid)
            for (kid in kids) nodes += Node(kid, Fill.Hollow)
            layers += Layer(root, kids)
        }
        val forsY = sl.y + u * 10
        val fors = (0 until 10).map { Offset(sl.x - 4.5f * 11 + it * 11f, forsY) }
        capsules += Capsule(fors[0], fors[9])
        for (f in fors) nodes += Node(f, Fill.Hollow)
        val forsTop = Offset(sl.x, forsY - NODE / 2 - 5)
        lines += Line(layers[4].kids[0], forsTop, trimTo = false)

        // What this signature walked, leaf to root.
        val chain = mutableListOf<Offset>()
        when (signed) {
            is ShrincsKeyDrawing.Signed.Compact -> {
                val n = signed.number
                val leaf = if (n == 65) bottom.point else leaves.firstOrNull { it.depth == n }?.point
                if (leaf != null) {
                    chain += leaf
                    val drawn = spine.filterNotNull()
                    for (d in (if (n == 65) 63 else n - 1) downTo 0) {
                        drawn.firstOrNull { it.depth == d }?.let { chain += it.point }
                    }
                    val last = (chain.size - 1).coerceAtLeast(1)
                    chain.forEachIndexed { index, point -> lit += point to index.toFloat() / last }
                }
            }
            ShrincsKeyDrawing.Signed.Stateless -> {
                chain += forsTop
                for (layer in layers.reversed()) {
                    chain += layer.kids[0]
                    chain += layer.root
                }
                val last = chain.size - 1
                fors.forEach { lit += it to 0f }
                chain.drop(1).forEachIndexed { index, point -> lit += point to (index + 1).toFloat() / last }
            }
        }
        for (i in 1 until chain.size) {
            path += Line(chain[i - 1], chain[i], trimFrom = !(signed == ShrincsKeyDrawing.Signed.Stateless && i == 1))
        }
    }

    companion object {
        const val WIDTH = 300f
        const val HEIGHT = 206f

        /** One level. */
        const val UNIT = 18f
        const val NODE = 8f
        const val LINE_WIDTH = 1.25f

        /** How far a line stops short of a node's centre. */
        const val INSET = NODE / 2 + 2.5f

        /** A line, stopped short of the nodes it joins. */
        fun trimmed(line: Line): Pair<Offset, Offset> {
            val dx = line.to.x - line.from.x
            val dy = line.to.y - line.from.y
            val length = max(hypot(dx, dy), 0.001f)
            val k = INSET / length
            val a = if (line.trimFrom) Offset(line.from.x + dx * k, line.from.y + dy * k) else line.from
            val b = if (line.trimTo) Offset(line.to.x - dx * k, line.to.y - dy * k) else line.to
            return a to b
        }
    }
}

// endregion
