package com.swedishfrenchpress.felt.ui.send

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.AppTheme
import com.swedishfrenchpress.felt.ui.blocks.Tulip
import com.swedishfrenchpress.felt.ui.blocks.rememberBlockTones
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import com.swedishfrenchpress.felt.ui.theme.CashuTheme

internal object SendEmptyCopy {
    const val Title = "No Bitcoin to Send"
    const val Detail = "Bitcoin you receive will be ready to send from here."
}

/**
 * The Send tab when there is nothing to spend (iOS `SendEmptyState`): an
 * empty glass block with the Send arrow on its face, a title and one line. It
 * stands where the keypad and Continue would, under the amount. The sizes and type are the full-screen empty
 * state's, so the empty screens read as one family. Nothing moves, on arrival
 * or after: the Send tab opens as often as Home.
 */
@Composable
internal fun SendEmptyState(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp)
            .testTag(UiTestTags.SendEmptyState)
            // One TalkBack stop, read as a heading: the block is decoration.
            .clearAndSetSemantics {
                contentDescription = "${SendEmptyCopy.Title}. ${SendEmptyCopy.Detail}"
                heading()
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(140.dp), contentAlignment = Alignment.Center) {
            when (CashuTheme.feltTheme) {
                AppTheme.Blocks -> SendArrowBlock()
                // The whole 140 dp frame: a tulip is narrower than a block.
                AppTheme.Tulip -> SendArrowBud(Modifier.fillMaxSize())
            }
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = SendEmptyCopy.Title,
                // iOS title2 semibold, as the full-screen empty state sets it.
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Text(
                text = SendEmptyCopy.Detail,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * The block, drawn as the Scan block is: the block card's glass with the Send
 * arrow in the padlock grid's cells on its face, the arrow at 55% ink and the
 * rest at 10%. It holds no liquid: there is nothing in it.
 */
@Composable
private fun SendArrowBlock() {
    val ink = MaterialTheme.colorScheme.onSurface
    BlockGlass(side = 116.dp) {
        val grid = FaceGrid(minOf(size.width, size.height), SendArrowRows.size)
        SendArrowRows.forEachIndexed { row, marks ->
            marks.forEachIndexed { column, mark ->
                drawGridCell(grid, column, row, ink.copy(alpha = if (mark == '#') 0.55f else 0.1f))
            }
        }
    }
}

@Composable
private fun SendArrowBud(modifier: Modifier = Modifier) {
    val tones = rememberBlockTones()
    Canvas(modifier.clearAndSetSemantics { }) {
        Tulip.run { drawSendArrowBud(Rect(Offset.Zero, size), tones) }
    }
}

private val SendArrowRows = listOf(
    "....#....",
    "...###...",
    "..#.#.#..",
    ".#..#..#.",
    "....#....",
    "....#....",
    "....#....",
    "....#....",
    "....#....",
)
