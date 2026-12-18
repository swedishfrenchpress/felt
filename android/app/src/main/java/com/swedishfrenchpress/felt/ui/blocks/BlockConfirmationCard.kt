package com.swedishfrenchpress.felt.ui.blocks

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swedishfrenchpress.felt.Core.DateDisplay
import com.swedishfrenchpress.felt.Models.Chain.BlockConfirmation
import com.swedishfrenchpress.felt.ui.components.LocalWalletNetwork
import com.swedishfrenchpress.felt.Models.Chain.ChainBlock
import com.swedishfrenchpress.felt.ui.components.morphBlur
import com.swedishfrenchpress.felt.ui.theme.FeltMotion
import com.swedishfrenchpress.felt.ui.theme.FeltTheme
import com.swedishfrenchpress.felt.ui.theme.LeadingLabel
import com.swedishfrenchpress.felt.ui.theme.atSize
import com.swedishfrenchpress.felt.ui.theme.delayed
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import com.swedishfrenchpress.felt.ui.theme.scaledBy
import com.swedishfrenchpress.felt.ui.theme.shrinkingToFit
import androidx.compose.ui.text.style.TextOverflow
import com.swedishfrenchpress.felt.ui.theme.withMonoDigits
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.floor
import kotlin.math.min

/** The card's test tag, iOS's `block-confirmation` identifier. */
const val BLOCK_CONFIRMATION_TAG = "block-confirmation"

/** How often the card looks at the clock: the times and the fill move on by themselves. */
internal const val BLOCK_TICK_MILLIS = 15_000L

/**
 * A payment waiting on the network, set beside the newest blocks: the
 * payment's own block first, a little apart, then the last three mined, each
 * with its height above it and how long ago it came below. Under the blocks,
 * the stage on the left, its one number on the right, and a line under both.
 *
 * The waiting block fills as its time passes and is full when the payment is
 * late. When the payment's block comes, it fills to the top and turns into
 * that block. Newer blocks then come in ahead of it. Once its block has left
 * the strip, the strip gives way: to the green block alone for a payment, to
 * the vault's padlocked grid for a protected vault, to the check grid for a
 * vault whose bitcoin is back. The card keeps one height through all of it.
 *
 * Used by the vault, every transaction's receipt and the Receive tab. What it
 * says is worked out in [BlockConfirmation]. The twin of iOS
 * `BlockConfirmationCard` (DESIGN.md, Block confirmation card).
 *
 * @param compact tighter: for the Receive tab, where the card shares the QR's square with the amount.
 * @param showsStatus when false, renders the block strip alone without the status heading and detail line underneath (used by ThemeSettingsScreen's specimens).
 * @param nowMillis a fixed clock, for previews and screenshots; null follows the phone's, every 15 seconds.
 */
@Composable
fun BlockConfirmationCard(
    story: BlockConfirmation.Story,
    blocks: List<ChainBlock>,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    showsStatus: Boolean = true,
    nowMillis: Long? = null,
) {
    val ticking by produceState(System.currentTimeMillis(), nowMillis) {
        if (nowMillis != null) return@produceState
        while (true) {
            delay(BLOCK_TICK_MILLIS)
            value = System.currentTimeMillis()
        }
    }
    val now = nowMillis ?: ticking
    val uses24HourClock = DateDisplay.systemUses24HourClock
    // The network's usual block time: two and a half minutes on SHRINCSnet.
    val blockInterval = LocalWalletNetwork.current.blockIntervalMillis
    val model = remember(story, blocks, now, uses24HourClock, blockInterval) {
        BlockConfirmation.of(
            story, blocks, now, DateDisplay(uses24HourClock = uses24HourClock), blockIntervalMillis = blockInterval,
        )
    }
    BlockConfirmationContent(
        model = model,
        newestHeight = blocks.firstOrNull()?.height,
        compact = compact,
        showsStatus = showsStatus,
        modifier = modifier,
    )
}

/** The section gap between the blocks and the words, on felt's 4 dp grid. */
private val WordsGap = 24.dp


@Composable
private fun BlockConfirmationContent(
    model: BlockConfirmation,
    newestHeight: Long?,
    compact: Boolean,
    showsStatus: Boolean,
    modifier: Modifier,
) {
    val reduceMotion = rememberReducedMotion()
    val labelHeight = CappedLabelHeight()
    val view = LocalView.current
    val announced = remember { arrayOf(model.title) }
    LaunchedEffect(model.title) {
        // A new stage is announced; "16 min late" becoming "17 min late" is not.
        if (announced[0] != model.title) {
            announced[0] = model.title
            @Suppress("DEPRECATION")
            view.announceForAccessibility(model.title)
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            // Straight on the page, with no surface of its own: the gaps group it.
            .padding(
                horizontal = if (compact) 0.dp else 4.dp,
                vertical = if (showsStatus) (if (compact) 4.dp else 8.dp) else 0.dp,
            )
            .clearAndSetSemantics {
                contentDescription = model.spoken
                testTag = BLOCK_CONFIRMATION_TAG
            },
        verticalArrangement = Arrangement.spacedBy(if (compact) 16.dp else WordsGap),
    ) {
        val visualHeight = when (model.scene) {
            is BlockConfirmation.Scene.Guarding -> VaultReceiptGridSpec.SIZE_DP.dp
            else -> BlockStripHeight(labelHeight)
        }
        SceneSwitcher(
            model = model,
            reduceMotion = reduceMotion,
            modifier = Modifier
                .fillMaxWidth()
                .height(visualHeight),
        ) { shown ->
            when (shown.scene) {
                BlockConfirmation.Scene.Strip -> BlockStrip(shown, labelHeight)
                is BlockConfirmation.Scene.Guarding -> VaultReceiptGrid(open = false, settled = true, animateEntrance = false)
                BlockConfirmation.Scene.Settled -> BlockFace(BlockConfirmation.Kind.Yours, size = 72.dp)
                // The grid that guarded the vault, its padlock now a check.
                BlockConfirmation.Scene.Checked -> CheckGrid(level = 1.0, landed = true)
            }
        }

        if (showsStatus) {
            val wordsSpec = if (reduceMotion) FeltMotion.reducedFade<Float>() else FeltMotion.crossFade()
            AnimatedContent(
                targetState = model,
                contentKey = { it.title },
                transitionSpec = {
                    fadeIn(wordsSpec) togetherWith fadeOut(wordsSpec) using SizeTransform(clip = false) { _, _ -> snap() }
                },
                label = "block-words",
            ) { shown ->
                Words(
                    model = shown,
                    modifier = morphBlur(
                        radius = 2.dp,
                        enterSpec = wordsSpec,
                        exitSpec = wordsSpec,
                    ),
                )
            }
        }
    }
}

/**
 * One scene gives way to the next in place: a cross-fade with a slight
 * settle, the next coming in once the leaving block has slid out. Drawn by
 * hand rather than with AnimatedContent, inside which the strip's words were
 * measured with no room and drawn at their smallest.
 */
@Composable
private fun SceneSwitcher(
    model: BlockConfirmation,
    reduceMotion: Boolean,
    modifier: Modifier,
    content: @Composable (BlockConfirmation) -> Unit,
) {
    var current by remember { mutableStateOf(model) }
    var leaving by remember { mutableStateOf<BlockConfirmation?>(null) }
    val arriving = remember { Animatable(1f) }
    val going = remember { Animatable(1f) }
    val key = model.scene.key
    LaunchedEffect(key) {
        if (current.scene.key == key) return@LaunchedEffect
        leaving = current
        current = model
        arriving.snapTo(0f)
        going.snapTo(0f)
        coroutineScope {
            if (reduceMotion) {
                launch { going.animateTo(1f, FeltMotion.reducedFade()) }
                arriving.animateTo(1f, FeltMotion.reducedFade())
            } else {
                launch { going.animateTo(1f, FeltMotion.blockScene()) }
                arriving.animateTo(1f, FeltMotion.blockScene<Float>().delayed(450))
            }
        }
        leaving = null
    }
    // The scene in place follows the card; only a change of scene hands over.
    val shown = if (current.scene.key == key) model else current
    Box(modifier, contentAlignment = Alignment.Center) {
        leaving?.let { old ->
            Box(
                Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        alpha = 1f - going.value
                        if (!reduceMotion) {
                            scaleX = 1f - 0.03f * going.value
                            scaleY = scaleX
                        }
                    },
                contentAlignment = Alignment.Center,
            ) { content(old) }
        }
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer {
                    alpha = arriving.value
                    if (!reduceMotion) {
                        scaleX = 0.96f + 0.04f * arriving.value
                        scaleY = scaleX
                    }
                },
            contentAlignment = Alignment.Center,
        ) { content(shown) }
    }
}

private val BlockConfirmation.Scene.key: Int
    get() = when (this) {
        BlockConfirmation.Scene.Strip -> 0
        is BlockConfirmation.Scene.Guarding -> 1
        BlockConfirmation.Scene.Settled -> 2
        BlockConfirmation.Scene.Checked -> 3
    }

/** The stage and one line under it, centred under the blocks as the sheet's title and amount are above them. */
@Composable
private fun Words(model: BlockConfirmation, modifier: Modifier = Modifier) {
    // iOS title3 semibold, at its point size.
    val titleStyle = MaterialTheme.typography.titleLarge
        .atSize(20.sp, leading = LeadingLabel)
        .copy(fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Title(model.title, titleStyle, Modifier.fillMaxWidth())
        if (model.detail.isNotEmpty()) {
            Text(
                text = model.detail,
                style = MaterialTheme.typography.bodyMedium.copy(textAlign = TextAlign.Center).withMonoDigits(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun Title(text: String, style: TextStyle, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = style,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        softWrap = false,
        autoSize = style.shrinkingToFit(0.8f),
        modifier = modifier,
    )
}

// region The strip

private val MaxBlock = 64.dp
private val BlockGap = 12.dp

/** The extra room that sets a waiting payment apart from the chain. */
private val Apart = 10.dp
private val LabelGap = 8.dp

/** The strip's one height: a line of words above and below a 64 dp block. */
internal fun BlockStripHeight(labelHeight: Dp): Dp = labelHeight * 2 + LabelGap * 2 + MaxBlock

/** The height of a block's line of words, at the text size the words stop growing at. */
@Composable
internal fun CappedLabelHeight(): Dp =
    (LabelLine * min(LocalDensity.current.fontScale, BLOCK_WORDS_MAX_FONT_SCALE)).dp

/** A block's line of words at the standard text size: iOS's 18 pt, scaled with the text. */
private const val LabelLine = 18f

/**
 * A block's words: iOS's metadata role (footnote, 13 pt, an 18 pt line),
 * tabular. Android's metadata role is a point larger, which cut "15 min ago"
 * down on a 64 dp column.
 */
@Composable
internal fun blockLabelStyle(): TextStyle =
    FeltTheme.type.metadata.atSize(13.sp, leading = LabelLine / 13f).copy(textAlign = TextAlign.Center).withMonoDigits()

/** Blocks shrink to fit a narrow screen and never grow past 64. */
internal fun blockSize(width: Dp): Dp =
    min(MaxBlock.value, floor((width - BlockGap * 3 - Apart).value / 4)).dp

/** The four blocks, laid out by hand so each can slide to its new place. */
@Composable
private fun BlockStrip(model: BlockConfirmation, labelHeight: Dp) {
    val reduceMotion = rememberReducedMotion()
    BoxWithConstraints(Modifier.fillMaxWidth().height(BlockStripHeight(labelHeight))) {
        val width = maxWidth
        val size = blockSize(width)
        fun x(index: Int): Dp {
            val total = size * 4 + BlockGap * 3 + (if (model.leads) Apart else 0.dp)
            return (width - total) / 2 + (size + BlockGap) * index + (if (model.leads && index > 0) Apart else 0.dp) - BlockGap / 2
        }
        MovingStrip(
            items = model.items,
            id = { it.id },
            columnWidth = size + BlockGap,
            x = ::x,
            zIndex = { index -> if (model.leads && index == 0) 10f else (6 - index).toFloat() },
            // Each block a moment after the one before it.
            move = { index -> if (reduceMotion) null else FeltMotion.blockSlide<Float>().delayed(index * FeltMotion.BlockCascadeMs) },
            // A new block comes in from the leading edge; one that leaves the
            // waiting payment out comes from behind it. The oldest fades out.
            enter = { _, index ->
                if (reduceMotion) {
                    StripTransition(0.dp, 1f, FeltMotion.reducedFade())
                } else {
                    val from = if (model.leads && index == 1) -(size + BlockGap + Apart) else (-46).dp
                    StripTransition(from, 0.9f, FeltMotion.blockSlide())
                }
            },
            exit = { _, _ ->
                if (reduceMotion) {
                    StripTransition(0.dp, 1f, FeltMotion.reducedFade())
                } else {
                    StripTransition(28.dp, 0.9f, FeltMotion.blockSlide())
                }
            },
        ) { item -> BlockColumn(item, size, labelHeight) }
    }
}

@Composable
private fun BlockColumn(item: BlockConfirmation.Item, size: Dp, labelHeight: Dp) {
    val tones = rememberBlockTones()
    val isLead = item.kind is BlockConfirmation.Kind.Waiting || item.kind == BlockConfirmation.Kind.Searching
    val topColor = when (item.kind) {
        BlockConfirmation.Kind.Mined -> tones.secondary
        BlockConfirmation.Kind.Yours -> tones.green
        else -> tones.ink
    }
    val bottomColor = when {
        item.bottomIsCaution -> FeltTheme.colors.cautionText
        isLead -> tones.ink
        else -> tones.secondary
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(LabelGap),
    ) {
        BlockLabel(
            text = item.top,
            color = topColor,
            weight = if (item.kind == BlockConfirmation.Kind.Mined) FontWeight.Normal else FontWeight.SemiBold,
            height = labelHeight,
            floor = 0.5f,
            fades = true,
        )
        Box(Modifier.height(MaxBlock), contentAlignment = Alignment.Center) {
            BlockFace(kind = item.kind, size = size, mark = item.mark)
        }
        BlockLabel(
            text = item.bottom,
            color = bottomColor,
            weight = if (isLead) FontWeight.SemiBold else FontWeight.Normal,
            height = labelHeight,
            floor = 0.5f,
            fades = true,
        )
    }
}

/**
 * A line of a block's words: one line on a column as wide as the block,
 * drawn smaller before it is cut, and growing no further than the largest
 * standard text size.
 */
@Composable
internal fun BlockLabel(
    text: String,
    color: Color,
    weight: FontWeight,
    height: Dp,
    floor: Float,
    fades: Boolean,
    horizontalPadding: Dp = 3.dp,
) {
    CappedFontScale {
        val style = blockLabelStyle().copy(fontWeight = weight)
        Box(
            Modifier
                .fillMaxWidth()
                .height(height)
                .padding(horizontal = horizontalPadding),
            contentAlignment = Alignment.Center,
        ) {
            if (fades) {
                // Cross-faded by hand: inside AnimatedContent the line was
                // measured as if it had no room and drawn at its smallest.
                var shown by remember { mutableStateOf(text) }
                var leaving by remember { mutableStateOf<String?>(null) }
                val fade = remember { Animatable(1f) }
                LaunchedEffect(text) {
                    if (text == shown) return@LaunchedEffect
                    leaving = shown
                    shown = text
                    fade.snapTo(0f)
                    fade.animateTo(1f, FeltMotion.crossFade())
                    leaving = null
                }
                leaving?.let { LabelText(it, style, color, floor, Modifier.graphicsLayer { alpha = 1f - fade.value }) }
                LabelText(shown, style, color, floor, Modifier.graphicsLayer { alpha = if (leaving != null) fade.value else 1f })
            } else {
                LabelText(text, style, color, floor)
            }
        }
    }
}

@Composable
private fun LabelText(text: String, style: TextStyle, color: Color, floor: Float, modifier: Modifier = Modifier) {
    // Drawn smaller before it would be cut, down to [floor] of its size: the
    // scale worked out from the line's own width, as iOS's minimum scale
    // factor does. (Material's autosize drew these at their floor inside the
    // card's scene transition.)
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val natural = remember(text, style) { measurer.measure(text, style, maxLines = 1, softWrap = false).size.width }
        val room = constraints.maxWidth
        val scale = if (natural <= room || natural == 0) 1f else maxOf(floor, room.toFloat() / natural)
        Text(
            text = text,
            style = if (scale < 1f) style.scaledBy(scale) else style,
            color = color,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
        )
    }
}

// endregion
