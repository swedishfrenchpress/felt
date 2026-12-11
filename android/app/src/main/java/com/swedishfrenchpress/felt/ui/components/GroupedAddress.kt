package com.swedishfrenchpress.felt.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.Bitcoin.AddressGrouping
import com.swedishfrenchpress.felt.ui.theme.CashuMotion.CopyReading
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.atSize

/**
 * A whole Bitcoin address, written to be checked by eye: monospaced, in
 * groups of four that alternate between the primary and the quieter ink, six
 * groups to a line. Its lines start at one edge and the block sits centred,
 * or with [startsAtEdge] begins at the start edge of the width it is given,
 * so it can line up with what is above it. At a large text size or on a
 * narrow screen it takes fewer groups per line rather than shrinking or
 * cutting the address.
 *
 * One tappable element that copies the address; TalkBack reads the address
 * whole, not group by group.
 *
 * While a copy reading runs ([readingElapsed] returns seconds into it), each
 * group lights in turn, a soft fill behind it and its ink at full strength,
 * then settles back (DESIGN.md §6, "Copy reading").
 */
@Composable
fun GroupedAddress(
    address: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    startsAtEdge: Boolean = false,
    readingElapsed: () -> Double? = { null },
) {
    val style = groupedAddressStyle()
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = if (startsAtEdge) Alignment.CenterStart else Alignment.Center,
    ) {
        // At the edge the text has the whole width: the room around it that
        // the press highlight takes hangs outside.
        val available = constraints.maxWidth -
            if (startsAtEdge) 0 else with(density) { (AddressPaddingHorizontal * 2).roundToPx() }
        val groupsPerLine = remember(available, style, density) {
            AddressGrouping.groupsPerLine { count ->
                val line = "0".repeat(AddressGrouping.lineLength(count))
                measurer.measure(line, style, softWrap = false, maxLines = 1).size.width <= available
            }
        }
        Box(
            modifier = Modifier
                // The text, not its press highlight, sits on the edge.
                .then(if (startsAtEdge) Modifier.hangingOutBy(AddressPaddingHorizontal, AddressPaddingVertical) else Modifier)
                .clip(MaterialTheme.shapes.medium)
                .clickable(onClickLabel = "Copy address", role = Role.Button, onClick = onClick)
                .semantics { contentDescription = "Bitcoin address, $address" }
                .padding(horizontal = AddressPaddingHorizontal, vertical = AddressPaddingVertical),
        ) {
            GroupedAddressLines(
                address = address,
                groupsPerLine = groupsPerLine,
                readingElapsed = readingElapsed,
            )
        }
    }
}

/** iOS `GroupedAddressText`: body-size mono, 17, its lines 6 apart. */
@Composable
fun groupedAddressStyle(): TextStyle =
    CashuTheme.type.monoDisplay.let { it.atSize(it.fontSize, leading = 26f / 17f, trackingEm = if (it.letterSpacing.isEm) it.letterSpacing.value else it.letterSpacing.value / it.fontSize.value) }

/** iOS `GroupedAddressText(role: .monoBody)`: subheadline mono, 15, its lines 6 apart (Send). */
@Composable
fun sendGroupedAddressStyle(): TextStyle =
    CashuTheme.type.monoBody.let { it.atSize(it.fontSize, leading = 21f / 15f, trackingEm = if (it.letterSpacing.isEm) it.letterSpacing.value else it.letterSpacing.value / it.fontSize.value) }

/** How a whole address is set in a given width: its groups to a line, and the room that takes. */
data class GroupedAddressMeasure(val groupsPerLine: Int, val lineCount: Int, val width: Dp, val height: Dp)

/**
 * Measures [address] as [GroupedAddressLines] sets it in [availableWidth], for
 * a screen that must place something beside it before it is drawn.
 */
@Composable
fun measureGroupedAddress(
    address: String,
    availableWidth: Dp,
    style: TextStyle = groupedAddressStyle(),
): GroupedAddressMeasure {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(address, availableWidth, style, density) {
        val available = with(density) { availableWidth.roundToPx() }
        fun width(count: Int): Int =
            measurer.measure("0".repeat(AddressGrouping.lineLength(count)), style, softWrap = false, maxLines = 1).size.width
        val groupsPerLine = AddressGrouping.groupsPerLine { count -> width(count) <= available }
        val lines = AddressGrouping.lines(address, groupsPerLine)
        // The lines as they are drawn, measured whole: a line box worked out
        // from the style alone falls short of the text at a large text size,
        // where the system scales the letters and the leading apart.
        val text = lines.joinToString("\n") { line -> line.joinToString(" ") }
        val laid = measurer.measure(text, style, softWrap = false).size
        with(density) {
            GroupedAddressMeasure(
                groupsPerLine = groupsPerLine,
                lineCount = lines.size,
                width = laid.width.toDp(),
                height = laid.height.toDp(),
            )
        }
    }
}

/**
 * The address's lines alone, [groupsPerLine] groups to a line: text to be
 * read, with no press of its own and nothing said to TalkBack (its owner
 * says the address whole). While a reading runs ([readingElapsed] returns
 * seconds into it), each group lights in turn.
 */
@Composable
fun GroupedAddressLines(
    address: String,
    groupsPerLine: Int,
    modifier: Modifier = Modifier,
    style: TextStyle = groupedAddressStyle(),
    readingElapsed: () -> Double? = { null },
) {
    val primary = MaterialTheme.colorScheme.onSurface
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    // The clock is read only while the address is being read; at rest
    // every group's lift is 0.
    val elapsed = readingElapsed()
    val lines = remember(address, groupsPerLine) { AddressGrouping.lines(address, groupsPerLine) }
    val lifts = lines.flatten().indices.map { group ->
        elapsed?.let { CopyReading.groupLift(it, group).toFloat() } ?: 0f
    }
    val ranges = remember(lines) { groupRanges(lines) }
    val text = buildAnnotatedString {
        var group = 0
        lines.forEachIndexed { lineIndex, line ->
            if (lineIndex > 0) append('\n')
            line.forEachIndexed { position, characters ->
                if (position > 0) append(' ')
                // Every other group steps back, so the eye keeps its place;
                // a quiet group comes up to full ink while it is read.
                val ink = if (group % 2 == 0) primary else lerp(secondary, primary, lifts[group])
                withStyle(SpanStyle(color = ink)) {
                    append(characters)
                }
                group += 1
            }
        }
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val highlight = readingHighlight()
    val density = LocalDensity.current
    Text(
        text = text,
        style = style,
        textAlign = TextAlign.Start,
        softWrap = false,
        onTextLayout = { layout = it },
        modifier = modifier
            .clearAndSetSemantics {}
            .drawBehind {
                val result = layout ?: return@drawBehind
                if (lifts.none { it > 0f }) return@drawBehind
                val outset = with(density) { HighlightOutset.toPx() }
                val rise = with(density) { 1.dp.toPx() }
                val corner = with(density) { HighlightCorner.toPx() }
                ranges.forEachIndexed { group, range ->
                    val lift = lifts[group]
                    if (lift <= 0f || range.last >= result.layoutInput.text.length) return@forEachIndexed
                    val first = result.getBoundingBox(range.first)
                    val last = result.getBoundingBox(range.last)
                    drawRoundRect(
                        color = highlight.copy(alpha = highlight.alpha * lift),
                        topLeft = Offset(first.left - outset, first.top - rise),
                        size = Size(last.right - first.left + outset * 2, first.height + rise * 2),
                        cornerRadius = CornerRadius(corner),
                    )
                }
            },
    )
}

/**
 * Where each group sits in the address's text, as the lines are written: groups
 * joined by a space, lines by a line break.
 */
private fun groupRanges(lines: List<List<String>>): List<IntRange> {
    val ranges = mutableListOf<IntRange>()
    var offset = 0
    lines.forEachIndexed { lineIndex, line ->
        if (lineIndex > 0) offset += 1
        line.forEachIndexed { position, characters ->
            if (position > 0) offset += 1
            ranges += offset until offset + characters.length
            offset += characters.length
        }
    }
    return ranges
}

/**
 * The soft fill behind a group being read: iOS `tertiarySystemFill` as it
 * shows on the canvas, in the app's neutral ink.
 */
@Composable
private fun readingHighlight(): Color {
    val ink = MaterialTheme.colorScheme.onSurface
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return ink.copy(alpha = if (dark) 0.11f else 0.065f)
}

/**
 * Lets what follows be wider than its room by [padding] on each side, and
 * counts it as that much narrower: its inner edge, not its outer one, lines
 * up with its neighbours, and its padding hangs outside.
 */
private fun Modifier.hangingOutBy(padding: Dp, vertical: Dp = 0.dp): Modifier = layout { measurable, constraints ->
    val hang = padding.roundToPx()
    val hangY = vertical.roundToPx()
    val wider = if (constraints.hasBoundedWidth) {
        constraints.copy(maxWidth = constraints.maxWidth + hang * 2)
    } else {
        constraints
    }
    val placeable = measurable.measure(wider)
    // The press area reaches past the text on every side, as iOS's
    // `padding(12)` then `padding(-12)` does, without moving the text.
    layout((placeable.width - hang * 2).coerceAtLeast(0), (placeable.height - hangY * 2).coerceAtLeast(0)) {
        placeable.place(-hang, -hangY)
    }
}

private val AddressPaddingHorizontal = 12.dp
private val AddressPaddingVertical = 10.dp
private val HighlightOutset = 3.dp
private val HighlightCorner = 6.dp
