package com.swedishfrenchpress.felt.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.AppTheme
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Models.Chain.BlockConfirmation
import com.swedishfrenchpress.felt.Models.Chain.ChainBlock
import com.swedishfrenchpress.felt.Models.Chain.NewestBlocks
import com.swedishfrenchpress.felt.ui.blocks.BLOCK_TICK_MILLIS
import com.swedishfrenchpress.felt.ui.blocks.BlockFace
import com.swedishfrenchpress.felt.ui.blocks.BlockLabel
import com.swedishfrenchpress.felt.ui.blocks.BlockStripHeight
import com.swedishfrenchpress.felt.ui.blocks.CappedLabelHeight
import com.swedishfrenchpress.felt.ui.blocks.MovingStrip
import com.swedishfrenchpress.felt.ui.blocks.StripTransition
import com.swedishfrenchpress.felt.ui.blocks.blockSize
import com.swedishfrenchpress.felt.ui.blocks.rememberBlockTones
import com.swedishfrenchpress.felt.ui.theme.FeltMotion
import com.swedishfrenchpress.felt.ui.theme.FeltTheme
import com.swedishfrenchpress.felt.ui.theme.LocalFeltTheme
import com.swedishfrenchpress.felt.ui.theme.delayed
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import kotlinx.coroutines.delay

/** The strip's test tag, iOS's `home-newest-blocks` identifier. */
const val HOME_NEWEST_BLOCKS_TAG = "home-newest-blocks"

private val BlockGap = 12.dp

/** The next block stands this much apart from the chain. */
private val Apart = 10.dp
private val LabelGap = 8.dp
private val MaxBlock = 64.dp
private const val PlaceholderAlpha = 0.4f

/**
 * Home's empty state: the next block, glass and filling as the minutes since
 * the newest block pass, beside the three newest blocks, drawn as the block
 * card draws them. No title and no words (DESIGN.md, "Empty states"); the
 * zero balance above already says nothing has happened yet. TalkBack reads
 * the strip as one element. The twin of iOS `NewestBlocksStrip`.
 *
 * No entrance: Home is opened many times a day and the strip is simply
 * there. When the next block is found it tops up and turns in its place,
 * then moves into the chain; the oldest block leaves on the right and a new
 * next block comes in on the left. Under reduced motion the strip
 * cross-fades as a whole.
 *
 * @param blocks newest first, as `WalletState.recentBlocks`. Empty until the first sync answers.
 * @param nowMillis a fixed clock, for previews and screenshots; null follows the phone's.
 */
/**
 * Placeholders carry no block height or time, so they always draw as blocks
 * even in the Tulip theme rather than blank, unlabeled flowers.
 */
internal fun newestBlockFaceTheme(kind: NewestBlocks.Kind, active: AppTheme): AppTheme =
    if (kind is NewestBlocks.Kind.Placeholder) AppTheme.Blocks else active

@Composable
fun NewestBlocksStrip(
    blocks: List<ChainBlock>,
    network: BitcoinNetwork,
    modifier: Modifier = Modifier,
    nowMillis: Long? = null,
    serverUnreachable: Boolean = false,
) {
    val ticking by produceState(System.currentTimeMillis(), nowMillis) {
        if (nowMillis != null) return@produceState
        while (true) {
            delay(BLOCK_TICK_MILLIS)
            value = System.currentTimeMillis()
        }
    }
    val now = nowMillis ?: ticking
    val model = remember(blocks, network, now, serverUnreachable) {
        NewestBlocks.of(blocks, network, now, serverUnreachable = serverUnreachable)
    }
    val reduceMotion = rememberReducedMotion()
    val labelHeight = CappedLabelHeight()
    Box(
        modifier
            .fillMaxWidth()
            .height(BlockStripHeight(labelHeight))
            .clearAndSetSemantics {
                contentDescription = model.spoken
                testTag = HOME_NEWEST_BLOCKS_TAG
            },
    ) {
        if (reduceMotion) {
            // Nothing slides and nothing jumps a place: the strip cross-fades as a whole.
            AnimatedContent(
                targetState = model,
                contentKey = { shown -> shown.items.map { it.id } },
                transitionSpec = { fadeIn(FeltMotion.reducedFade()) togetherWith fadeOut(FeltMotion.reducedFade()) },
                label = "newest-blocks",
            ) { shown -> Strip(shown.items, labelHeight, still = true) }
        } else {
            Strip(model.items, labelHeight, still = false)
        }
    }
}

/** What kind of change the strip is drawing. */
private class Change(old: List<NewestBlocks.Item>?, new: List<NewestBlocks.Item>) {
    /** The next block was just found. */
    val landing: Boolean = run {
        val lead = old?.firstOrNull() ?: return@run false
        lead.kind is NewestBlocks.Kind.Next && new.firstOrNull { it.id == lead.id }?.kind == NewestBlocks.Kind.Mined
    }

    /** The first blocks arriving over the placeholders. */
    val filling: Boolean = !old.isNullOrEmpty() &&
        old.all { it.kind is NewestBlocks.Kind.Placeholder } &&
        new.any { it.kind !is NewestBlocks.Kind.Placeholder }

    /** A found block turns in its place first; the chain moves after it. */
    private val hold: Long = if (landing) FeltMotion.BlockFoundHoldMs else 0L

    /**
     * The chain moves right, so the block furthest right moves first and each
     * block moves into room already made: the oldest leaves, then each newer
     * block a moment later, the found block last. A new next block comes in
     * once the found block is mostly out of its place.
     */
    fun delay(index: Int): Long {
        if (index == 0) return hold + 2 * FeltMotion.BlockCascadeMs + NEXT_BLOCK_WAIT_MS
        return hold + (NewestBlocks.SLOTS - 1 - index) * FeltMotion.BlockCascadeMs
    }

    private companion object {
        /** How long after the found block starts moving the new next block comes in. */
        const val NEXT_BLOCK_WAIT_MS = 200L
    }
}

/** The items as last drawn, to tell a found block and the first blocks arriving apart from an ordinary move. */
private class Previous {
    var items: List<NewestBlocks.Item>? = null
}

@Composable
private fun Strip(items: List<NewestBlocks.Item>, labelHeight: Dp, still: Boolean) {
    val previous = remember { Previous() }
    val change = Change(previous.items, items)
    val moved = previous.items?.map { it.id } != items.map { it.id }
    previous.items = items
    BoxWithConstraints(Modifier.fillMaxWidth().height(BlockStripHeight(labelHeight))) {
        val width = maxWidth
        // As the card's strip: blocks shrink to fit a narrow screen and never grow past 64.
        val size = blockSize(width)
        fun x(index: Int): Dp {
            val total = size * 4 + BlockGap * 3 + Apart
            return (width - total) / 2 + (size + BlockGap) * index + (if (index > 0) Apart else 0.dp) - BlockGap / 2
        }
        MovingStrip(
            items = items,
            id = { it.id },
            columnWidth = size + BlockGap,
            x = ::x,
            zIndex = { index -> (NewestBlocks.SLOTS + 1 - index).toFloat() },
            // Keyed on the blocks, not the width: a rotation moves them at once.
            move = { index -> if (still || !moved) null else FeltMotion.blockSlide<Float>().delayed(change.delay(index)) },
            enter = { item, index ->
                when {
                    still -> StripTransition(0.dp, 1f, FeltMotion.reducedFade())
                    // Placeholders only ever leave by being filled: they go in place.
                    item.kind is NewestBlocks.Kind.Placeholder -> StripTransition(0.dp, 1f, FeltMotion.reflow())
                    // The first blocks fill their places where they stand.
                    change.filling -> StripTransition(
                        0.dp,
                        0.96f,
                        FeltMotion.reflow<Float>().delayed(index * FeltMotion.BlockCascadeMs),
                    )
                    // A newer block comes in from the left, as on the card.
                    else -> StripTransition((-46).dp, 0.9f, FeltMotion.blockSlide<Float>().delayed(change.delay(index)))
                }
            },
            exit = { item, _ ->
                when {
                    still -> StripTransition(0.dp, 1f, FeltMotion.reducedFade())
                    item.kind is NewestBlocks.Kind.Placeholder -> StripTransition(0.dp, 1f, FeltMotion.crossFade())
                    // Exits are quicker than entrances, and lead the move: the
                    // oldest block makes room first, once the found block has turned.
                    else -> StripTransition(28.dp, 0.9f, FeltMotion.reflow<Float>().delayed(FeltMotion.BlockFoundHoldMs))
                }
            },
        ) { item -> NewestColumn(item, size, labelHeight) }
    }
}

@Composable
private fun NewestColumn(item: NewestBlocks.Item, size: Dp, labelHeight: Dp) {
    val tones = rememberBlockTones()
    // One BlockFace whatever the kind, never a branch per kind: the next
    // block must stay the same face when it is found, so it can top up and
    // turn in place instead of being swapped for another.
    val (kind, alpha) = when (val k = item.kind) {
        is NewestBlocks.Kind.Next -> BlockConfirmation.Kind.Waiting(k.fill) to 1f
        NewestBlocks.Kind.Mined -> BlockConfirmation.Kind.Mined to 1f
        is NewestBlocks.Kind.Placeholder ->
            (if (k.leading) BlockConfirmation.Kind.Waiting(0.0) else BlockConfirmation.Kind.Mined) to PlaceholderAlpha
    }
    val faceTheme = newestBlockFaceTheme(item.kind, FeltTheme.feltTheme)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(LabelGap),
    ) {
        // Words swap the moment their block changes and travel with it.
        BlockLabel(item.top, tones.secondary, FontWeight.Normal, labelHeight, floor = 0.7f, fades = false, horizontalPadding = 2.dp)
        Box(Modifier.height(MaxBlock), contentAlignment = Alignment.Center) {
            CompositionLocalProvider(LocalFeltTheme provides faceTheme) {
                BlockFace(kind = kind, size = size, modifier = Modifier.graphicsLayer { this.alpha = alpha })
            }
        }
        BlockLabel(item.bottom, tones.secondary, FontWeight.Normal, labelHeight, floor = 0.7f, fades = false, horizontalPadding = 2.dp)
    }
}
