package com.swedishfrenchpress.felt.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.Bitcoin.AddressGrouping
import com.swedishfrenchpress.felt.ui.theme.CashuTheme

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
 */
@Composable
fun GroupedAddress(
    address: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    startsAtEdge: Boolean = false,
) {
    val style = CashuTheme.type.monoBody
    val primary = MaterialTheme.colorScheme.onSurface
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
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
        val text = remember(address, groupsPerLine, primary, secondary) {
            buildAnnotatedString {
                var group = 0
                AddressGrouping.lines(address, groupsPerLine).forEachIndexed { lineIndex, line ->
                    if (lineIndex > 0) append('\n')
                    line.forEachIndexed { position, characters ->
                        if (position > 0) append(' ')
                        // Every other group steps back, so the eye keeps its place.
                        withStyle(SpanStyle(color = if (group % 2 == 0) primary else secondary)) {
                            append(characters)
                        }
                        group += 1
                    }
                }
            }
        }
        Box(
            modifier = Modifier
                // The text, not its press highlight, sits on the edge.
                .then(if (startsAtEdge) Modifier.hangingOutBy(AddressPaddingHorizontal) else Modifier)
                .clip(MaterialTheme.shapes.medium)
                .clickable(onClickLabel = "Copy address", role = Role.Button, onClick = onClick)
                .semantics { contentDescription = "Bitcoin address, $address" }
                .padding(horizontal = AddressPaddingHorizontal, vertical = AddressPaddingVertical),
        ) {
            Text(
                text = text,
                style = style,
                textAlign = TextAlign.Start,
                softWrap = false,
                modifier = Modifier.clearAndSetSemantics {},
            )
        }
    }
}

/**
 * Lets what follows be wider than its room by [padding] on each side, and
 * counts it as that much narrower: its inner edge, not its outer one, lines
 * up with its neighbours, and its padding hangs outside.
 */
private fun Modifier.hangingOutBy(padding: Dp): Modifier = layout { measurable, constraints ->
    val hang = padding.roundToPx()
    val wider = if (constraints.hasBoundedWidth) {
        constraints.copy(maxWidth = constraints.maxWidth + hang * 2)
    } else {
        constraints
    }
    val placeable = measurable.measure(wider)
    layout((placeable.width - hang * 2).coerceAtLeast(0), placeable.height) {
        placeable.place(-hang, 0)
    }
}

private val AddressPaddingHorizontal = 12.dp
private val AddressPaddingVertical = 10.dp
