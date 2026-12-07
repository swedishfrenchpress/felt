package com.swedishfrenchpress.felt.ui.blocks

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.foundation.layout.offset
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * How a block comes into the strip or leaves it: from or to [offsetX] along
 * the strip, at [scale], fading, on [spec]. A zero offset and a scale of 1
 * is a plain fade.
 */
internal class StripTransition(
    val offsetX: Dp,
    val scale: Float,
    val spec: FiniteAnimationSpec<Float>,
)

/** The blocks that are leaving, kept drawn until they have gone. */
private class StripMemory<T> {
    var previous: List<T>? = null
    val leaving = LinkedHashMap<String, Pair<T, Int>>()
    var version by mutableIntStateOf(0)
}

/**
 * A row of blocks laid out by hand, so each can slide to its new place: the
 * twin of the `ZStack` of offset columns iOS draws both strips with. Each
 * item keeps its place by [id]; one that moves slides on [move], one that is
 * new comes in on [enter] and one that is gone leaves on [exit]. Nothing
 * moves the first time the strip is drawn.
 */
@Composable
internal fun <T> MovingStrip(
    items: List<T>,
    id: (T) -> String,
    columnWidth: Dp,
    x: (index: Int) -> Dp,
    zIndex: (index: Int) -> Float,
    move: (index: Int) -> FiniteAnimationSpec<Float>?,
    enter: (item: T, index: Int) -> StripTransition,
    exit: (item: T, index: Int) -> StripTransition,
    modifier: Modifier = Modifier,
    content: @Composable (T) -> Unit,
) {
    val memory = remember { StripMemory<T>() }
    val previous = memory.previous
    val ids = items.map(id)
    if (previous != null && previous.map(id) != ids) {
        previous.forEachIndexed { index, item ->
            val itemId = id(item)
            if (itemId !in ids) memory.leaving[itemId] = item to index
        }
    }
    ids.forEach { memory.leaving.remove(it) }
    val previousIds = previous?.map(id)?.toSet()
    memory.previous = items
    // Read so the strip is drawn again once a block has gone.
    memory.version

    Box(modifier) {
        memory.leaving.forEach { (itemId, entry) ->
            key(itemId) {
                StripSlot(
                    targetX = x(entry.second),
                    columnWidth = columnWidth,
                    z = zIndex(entry.second) - 0.5f,
                    move = null,
                    entering = null,
                    leaving = exit(entry.first, entry.second),
                    onGone = {
                        memory.leaving.remove(itemId)
                        memory.version += 1
                    },
                ) { content(entry.first) }
            }
        }
        items.forEachIndexed { index, item ->
            val itemId = ids[index]
            key(itemId) {
                StripSlot(
                    targetX = x(index),
                    columnWidth = columnWidth,
                    z = zIndex(index),
                    move = move(index),
                    entering = if (previousIds != null && itemId !in previousIds) enter(item, index) else null,
                    leaving = null,
                    onGone = {},
                ) { content(item) }
            }
        }
    }
}

@Composable
private fun StripSlot(
    targetX: Dp,
    columnWidth: Dp,
    z: Float,
    move: FiniteAnimationSpec<Float>?,
    entering: StripTransition?,
    leaving: StripTransition?,
    onGone: () -> Unit,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val target = targetX.value
    val x = remember { Animatable(target + (entering?.offsetX?.value ?: 0f)) }
    val alpha = remember { Animatable(if (entering != null) 0f else 1f) }
    val scale = remember { Animatable(entering?.scale ?: 1f) }
    val currentMove by rememberUpdatedState(move)
    val currentOnGone by rememberUpdatedState(onGone)
    var placed by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        val transition = entering ?: return@LaunchedEffect
        launch { alpha.animateTo(1f, transition.spec) }
        launch { scale.animateTo(1f, transition.spec) }
        x.animateTo(target, transition.spec)
    }
    LaunchedEffect(target) {
        // The first place is where it was drawn, or where it comes in to.
        if (placed++ == 0 || leaving != null) return@LaunchedEffect
        val spec = currentMove
        if (spec == null) x.snapTo(target) else x.animateTo(target, spec)
    }
    if (leaving != null) {
        LaunchedEffect(Unit) {
            coroutineScope {
                launch { alpha.animateTo(0f, leaving.spec) }
                launch { scale.animateTo(leaving.scale, leaving.spec) }
                launch { x.animateTo(x.value + leaving.offsetX.value, leaving.spec) }
            }
            currentOnGone()
        }
    }

    Box(
        Modifier
            .zIndex(z)
            .offset { IntOffset(with(density) { x.value.dp.roundToPx() }, 0) }
            .width(columnWidth)
            .graphicsLayer {
                this.alpha = alpha.value
                scaleX = scale.value
                scaleY = scale.value
            },
    ) {
        content()
    }
}
