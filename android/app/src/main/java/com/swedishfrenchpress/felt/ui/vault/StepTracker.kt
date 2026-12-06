package com.swedishfrenchpress.felt.ui.vault

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.quietSpec
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import com.swedishfrenchpress.felt.ui.theme.scaledBy

private val LineHeight = 6.dp
private val StopStroke = 2.dp

/** A hair under an exact fit, so rounding never pushes a word's last letter down a line. */
private const val LabelFit = 0.97f

/**
 * Where something is in a short journey: a few stops on one line, a check on
 * each one passed and a dot on the one in progress.
 *
 * The vault's is moved in, protected, moved out.
 *
 * @param current the stop in progress: `-1` before the journey starts,
 *   `labels.size` when every stop is done.
 */
@Composable
fun StepTracker(labels: List<String>, current: Int, modifier: Modifier = Modifier) {
    // The stops grow with the text they stand over.
    val stopSize = with(LocalDensity.current) { 28.sp.toDp() }
    val ink = MaterialTheme.colorScheme.onSurface
    val waiting = MaterialTheme.colorScheme.surfaceContainerHighest
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clearAndSetSemantics { contentDescription = spokenProgress(labels, current) },
        verticalArrangement = Arrangement.spacedBy(CashuTheme.spacing.snug),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            labels.indices.forEach { index ->
                val reached by settled(if (index <= current) ink else waiting, "step-stop")
                Box(
                    modifier = Modifier
                        .size(stopSize)
                        .border(StopStroke, reached, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (index < current) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            tint = ink,
                            modifier = Modifier.size(stopSize * 0.6f),
                        )
                    } else if (index == current) {
                        Box(Modifier.size(stopSize * 0.36f).background(ink, CircleShape))
                    }
                }
                if (index < labels.lastIndex) {
                    val passed by settled(if (index < current) ink else waiting, "step-line")
                    Box(Modifier.weight(1f).height(LineHeight).background(passed))
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val gap = CashuTheme.spacing.snug
            val role = CashuTheme.type.metadata
            val measurer = rememberTextMeasurer()
            // A label wraps between its words and never inside one. Where a
            // word is wider than a stop's share of the line (large text, a
            // narrow phone), every label is set smaller by the same amount,
            // so each word is whole and the three still read as one row.
            val slot = with(LocalDensity.current) {
                ((maxWidth - gap * (labels.size - 1)) / labels.size).toPx()
            }
            val style = remember(labels, role, slot, measurer) {
                val widestWord = labels.flatMap { it.split(' ') }.maxOfOrNull { word ->
                    measurer.measure(word, role, softWrap = false, maxLines = 1).size.width
                } ?: 0
                if (widestWord <= slot) role else role.scaledBy(LabelFit * slot / widestWord)
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(gap),
                verticalAlignment = Alignment.Top,
            ) {
                labels.forEachIndexed { index, label ->
                    Text(
                        text = label,
                        modifier = Modifier.weight(1f),
                        style = style,
                        color = if (index <= current) ink else MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = when (index) {
                            0 -> TextAlign.Start
                            labels.lastIndex -> TextAlign.End
                            else -> TextAlign.Center
                        },
                    )
                }
            }
        }
    }
}

/** A colour that eases to its new value, or takes it at once under reduced motion. */
@Composable
private fun settled(target: Color, label: String) =
    animateColorAsState(
        targetValue = target,
        animationSpec = if (rememberReducedMotion()) androidx.compose.animation.core.snap() else quietSpec(),
        label = label,
    )

internal fun spokenProgress(labels: List<String>, current: Int): String = when {
    current < 0 -> "${labels.size} steps: ${labels.joinToString(", ")}"
    current >= labels.size -> "All ${labels.size} steps done"
    else -> "Step ${current + 1} of ${labels.size}, ${labels[current]}"
}
