package com.swedishfrenchpress.felt.ui.vault

import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.Vault.VaultSearchBoard
import com.swedishfrenchpress.felt.Models.Chain.BlockConfirmation
import com.swedishfrenchpress.felt.ui.blocks.CheckGridSpec
import com.swedishfrenchpress.felt.ui.blocks.SecretsGrid
import com.swedishfrenchpress.felt.ui.blocks.SecretsGridSpec
import com.swedishfrenchpress.felt.ui.blocks.blockInk
import com.swedishfrenchpress.felt.ui.blocks.drawThemeCell
import com.swedishfrenchpress.felt.ui.blocks.drawThemeOpenCell
import com.swedishfrenchpress.felt.ui.blocks.foundColor
import com.swedishfrenchpress.felt.ui.blocks.rememberBlockTones
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import com.swedishfrenchpress.felt.ui.theme.CashuMotion
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import com.swedishfrenchpress.felt.ui.theme.withMonoDigits
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The search for the vault's spend, on a screen of its own pushed over the
 * vault: the vault's secrets flickering, one lane for each of the phone's
 * cores, a square in it for each piece of tries that core has gone through,
 * and the tries and time so far. When the spend is found, the nine light one
 * by one, then the square that held it lights in its lane, and the vault
 * screen comes back. Everything on it is the search's own count, from VaultKit.
 *
 * The twin of iOS `VaultSearchView`.
 */
@Composable
fun VaultSearchView(
    board: VaultSearchBoard,
    /**
     * Whether the found spend is shown yet: held back until the screen has
     * finished coming in, so the moment it is found is never half seen.
     */
    revealsFound: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = rememberReducedMotion()
    val isFound = board.isFound && revealsFound
    val fadeSpec = if (reduceMotion) CashuMotion.reducedFade<Float>() else CashuMotion.crossFade()
    val foundProgress by animateFloatAsState(
        targetValue = if (isFound) 1f else 0f,
        animationSpec = fadeSpec,
        label = "vault-search-found",
    )
    val density = LocalDensity.current
    val maxBlurPx = if (!reduceMotion && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        with(density) { 2.dp.toPx() }
    } else {
        0f
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag(UiTestTags.VaultSearch),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = CashuTheme.spacing.section)
                .padding(bottom = CashuTheme.spacing.section),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = CashuTheme.spacing.default)
                    .clearAndSetSemantics { },
                contentAlignment = Alignment.Center,
            ) {
                SecretsGrid(
                    found = isFound,
                    modifier = Modifier.size(120.dp),
                )
            }

            // Both sentences take their place at once, so the screen is as
            // tall as the longer and nothing under them moves when one gives
            // way to the other. A 2 dp blur while they pass keeps the two from
            // ghosting.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = CashuTheme.spacing.page),
                contentAlignment = Alignment.TopStart,
            ) {
                SearchSentence(
                    lead = "Nine of 79. ",
                    rest = "Your phone changes a counter inside the transaction until nine of the vault's secrets fit.",
                    modifier = Modifier
                        .graphicsLayer {
                            alpha = 1f - foundProgress
                            val blur = maxBlurPx * foundProgress
                            renderEffect = if (blur > 0.05f) BlurEffect(blur, blur, TileMode.Decal) else null
                        }
                        .then(if (isFound) Modifier.clearAndSetSemantics { } else Modifier),
                )
                SearchSentence(
                    lead = "Found it. ",
                    rest = "Nine of 79 fit, after ${BlockConfirmation.millionsText(board.tries)} tries in ${VaultSearchCopy.seconds(board.elapsedSeconds, long = true)}.",
                    modifier = Modifier
                        .graphicsLayer {
                            alpha = foundProgress
                            val blur = maxBlurPx * (1f - foundProgress)
                            renderEffect = if (blur > 0.05f) BlurEffect(blur, blur, TileMode.Decal) else null
                        }
                        .then(if (!isFound) Modifier.clearAndSetSemantics { } else Modifier),
                )
            }

            VaultSearchLanes(
                lanes = board.lanes,
                foundBy = if (revealsFound) board.foundBy else null,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = CashuTheme.spacing.page)
                    .clearAndSetSemantics { },
            )

            Text(
                text = "One lane for each of your phone's ${board.lanes.size} cores. Each square is ${BlockConfirmation.number(board.pieceSize.toDouble())} tries.",
                style = CashuTheme.type.metadata,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = CashuTheme.spacing.comfortable),
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = CashuTheme.spacing.loose)
                    .semantics(mergeDescendants = true) {},
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (board.tries < 1_000L) "0 tries" else "${BlockConfirmation.millionsText(board.tries)} tries",
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold).withMonoDigits(),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = VaultSearchCopy.seconds(board.elapsedSeconds),
                    style = MaterialTheme.typography.bodyLarge.withMonoDigits(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SearchSentence(lead: String, rest: String, modifier: Modifier = Modifier) {
    val primary = MaterialTheme.colorScheme.onSurface
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    Text(
        text = buildAnnotatedString {
            withStyle(SpanStyle(color = primary)) { append(lead) }
            withStyle(SpanStyle(color = secondary)) { append(rest) }
        },
        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
        modifier = modifier.fillMaxWidth(),
    )
}

/** Formatting helpers shared with tests. */
object VaultSearchCopy {
    /** "0.41 s" beside the tries; "0.41 seconds" in a sentence. */
    fun seconds(value: Double, long: Boolean = false): String {
        val number = if (value < 10.0) {
            String.format(Locale.US, "%.2f", value)
        } else {
            value.roundToInt().toString()
        }
        return if (long) "$number seconds" else "$number s"
    }
}

/**
 * One lane for each search thread, a square for each piece it has gone
 * through. Every lane is two rows tall from the start and keeps its newest
 * two rows in view, so nothing under the lanes ever moves, however long the
 * search runs.
 *
 * The square that held the spend lights once the grid's nine have: green,
 * growing over a quarter of a second. Reduce Motion: it is lit at once.
 */
@Composable
fun VaultSearchLanes(
    lanes: List<Int>,
    /** The lane whose piece held the spend, once it is shown. */
    foundBy: Int?,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = rememberReducedMotion()
    val inspection = LocalInspectionMode.current
    val theme = CashuTheme.feltTheme
    val tones = rememberBlockTones()
    val ink = blockInk()
    val foundColor = theme.foundColor(tones)

    var foundAt by remember { mutableStateOf<Long?>(null) }
    var nowNanos by remember { mutableLongStateOf(0L) }
    val isFound = foundBy != null
    val dimProgress by animateFloatAsState(
        targetValue = if (isFound) 1f else 0f,
        animationSpec = if (reduceMotion) CashuMotion.reducedFade() else CashuMotion.crossFade(),
        label = "vault-lanes-dim",
    )

    val delaySeconds = SecretsGridSpec.BLOOM_LENGTH - 0.1
    val totalSeconds = delaySeconds + SecretsGridSpec.BLOOM

    LaunchedEffect(isFound, reduceMotion, inspection) {
        if (!isFound) {
            foundAt = null
            return@LaunchedEffect
        }
        if (reduceMotion || inspection) {
            foundAt = null
            return@LaunchedEffect
        }
        val start = withFrameNanos { it }
        foundAt = start
        nowNanos = start
        val end = start + (totalSeconds * 1e9).toLong()
        while (nowNanos < end) {
            nowNanos = withFrameNanos { it }
        }
        foundAt = null
    }

    val pitchDp = 9.dp
    val squareDp = 7.dp
    val laneGapDp = 8.dp
    val rowsPerLane = 2
    val totalHeight = pitchDp * (lanes.size * rowsPerLane) + laneGapDp * max(0, lanes.size - 1)

    BoxWithConstraints(modifier.fillMaxWidth().height(totalHeight)) {
        val density = LocalDensity.current
        val pitchPx = with(density) { pitchDp.toPx() }
        val squarePx = with(density) { squareDp.toPx() }
        val laneGapPx = with(density) { laneGapDp.toPx() }
        val columns = max(1, floor((constraints.maxWidth.toFloat() + pitchPx - squarePx) / pitchPx).toInt())

        Canvas(Modifier.fillMaxSize()) {
            val progress = foundAt?.let { start ->
                val elapsed = (nowNanos - start) / 1e9
                CheckGridSpec.strongEaseOut(((elapsed - delaySeconds) / SecretsGridSpec.BLOOM).coerceIn(0.0, 1.0)).toFloat()
            } ?: 1f

            var top = 0f
            lanes.forEachIndexed { lane, done ->
                val won = foundBy == lane
                val count = done + if (won) 1 else 0
                val rows = min(rowsPerLane, max(rowsPerLane, ceil(count.toDouble() / columns).toInt()))
                // Only the newest rows of a long lane: drop whole rows from the start.
                val skipped = max(0, ceil(count.toDouble() / columns).toInt() - rows) * columns
                val squareInk = ink.copy(alpha = 0.55f - 0.25f * dimProgress)
                for (index in skipped until count) {
                    val slot = index - skipped
                    val left = (slot % columns) * pitchPx
                    val y = top + (slot / columns) * pitchPx
                    val center = Offset(left + squarePx / 2f, y + squarePx / 2f)
                    if (won && index == count - 1) {
                        if (progress < 1f) {
                            drawThemeCell(theme, center, squarePx, squareInk)
                        }
                        if (progress > 0f) {
                            val grow = with(density) { (1.5f * progress).dp.toPx() }
                            val side = squarePx + grow * 2f
                            drawThemeOpenCell(theme, center, side, foundColor.copy(alpha = progress))
                        }
                    } else {
                        drawThemeCell(theme, center, squarePx, squareInk)
                    }
                }
                top += rows * pitchPx + laneGapPx
            }
        }
    }
}
