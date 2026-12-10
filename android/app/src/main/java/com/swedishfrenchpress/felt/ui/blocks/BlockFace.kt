package com.swedishfrenchpress.felt.ui.blocks

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.AppTheme
import com.swedishfrenchpress.felt.Models.Chain.BlockConfirmation
import com.swedishfrenchpress.felt.ui.theme.CashuMotion
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import com.swedishfrenchpress.felt.ui.theme.shrinkingToFit
import com.swedishfrenchpress.felt.ui.theme.withMonoDigits
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * One block, the twin of iOS `BlockFace`. Glass with liquid rising while a
 * payment waits; the mined grey; the green block with a check once the
 * payment is in it; the inverted-ink block with a padlock while the vault
 * holds bitcoin; glass with the vault's 79 secrets flickering while the phone
 * searches. Home's next block is a waiting block, and its placeholders are
 * this face drawn faint.
 *
 * In the Tulip theme (DESIGN.md, the Tulip look) it is drawn as a tulip: a
 * waiting payment is a bud that fills with colour as its time passes, and
 * when its block comes it opens into a bloom as it settles. A mined block is
 * a grey bloom, your block a pink one, the vault a closed bud
 * with a padlock. Bud, bloom and vault read apart by shape; your bloom and
 * a mined one differ by colour.
 *
 * A block changes in place: when a payment's block comes it fills to the
 * top, turns, and settles from a little larger; Home's next block tops up and
 * turns into a mined one over a still copy of itself; a found spend keeps its
 * nine lit a moment before it waits like any payment. A change that comes
 * while the last one plays takes over from it. Decoration: hidden from
 * TalkBack, whose words are the card's.
 *
 * @param mark the amount written on a waiting block of your own.
 */
@Composable
fun BlockFace(
    kind: BlockConfirmation.Kind,
    size: Dp,
    modifier: Modifier = Modifier,
    mark: String? = null,
) {
    val reduceMotion = rememberReducedMotion()
    val tones = rememberBlockTones()
    val theme = CashuTheme.feltTheme
    var shown by remember { mutableStateOf(kind) }
    /** The face being left, drawn under the one coming in until it is in. */
    var leaving by remember { mutableStateOf<BlockConfirmation.Kind?>(null) }
    var found by remember { mutableStateOf(false) }
    var last by remember { mutableStateOf(kind) }
    val fade = remember { Animatable(1f) }
    val level = remember { Animatable(((kind as? BlockConfirmation.Kind.Waiting)?.fill ?: 0.0).toFloat()) }
    val scale = remember { Animatable(1f) }
    /** Closed (0) for the moment a bloom takes a bud's place, then opened (1) as it settles. */
    val petalsOpen = remember { Animatable(1f) }
    /** A change's later steps are still to play. */
    val playing = remember { booleanArrayOf(false) }

    LaunchedEffect(kind) {
        val old = last
        last = kind
        if (old == kind) return@LaunchedEffect
        // A change that arrives mid-flight retargets from the current animated
        // values rather than snapping back to rest.
        if (playing[0]) {
            leaving = null
            found = false
            launch {
                if (scale.value != 1f) scale.animateTo(1f, CashuMotion.blockSettle())
            }
            launch {
                if (petalsOpen.value != 1f) petalsOpen.animateTo(1f, CashuMotion.blockSettle())
            }
        }
        playing[0] = true

        suspend fun turnTo(new: BlockConfirmation.Kind, spec: FiniteAnimationSpec<Float>) {
            leaving = shown
            shown = new
            (new as? BlockConfirmation.Kind.Waiting)?.let { level.snapTo(it.fill.toFloat()) }
            fade.snapTo(0f)
            fade.animateTo(1f, spec)
            leaving = null
        }

        val oldWaiting = old is BlockConfirmation.Kind.Waiting
        when {
            oldWaiting && kind is BlockConfirmation.Kind.Waiting -> {
                shown = kind
                if (reduceMotion) {
                    level.snapTo(kind.fill.toFloat())
                } else {
                    level.animateTo(kind.fill.toFloat(), CashuMotion.blockFill(15.0))
                }
            }

            oldWaiting && (kind == BlockConfirmation.Kind.Yours || kind == BlockConfirmation.Kind.Vault) -> {
                if (reduceMotion) {
                    turnTo(kind, CashuMotion.reducedFade())
                    return@LaunchedEffect
                }
                level.animateTo(1f, CashuMotion.blockTopUp())
                petalsOpen.snapTo(0f)
                launch { turnTo(kind, CashuMotion.crossFade()) }
                // Rise smoothly to 1.06 then settle to 1.0 as the bloom opens,
                // avoiding a single-frame scale discontinuity.
                scale.animateTo(1.06f, tween(90, easing = CashuMotion.StrongEaseOut))
                launch { petalsOpen.animateTo(1f, CashuMotion.blockSettle()) }
                scale.animateTo(1f, CashuMotion.blockSettle())
            }

            oldWaiting && kind == BlockConfirmation.Kind.Mined -> {
                // Home's next block, found: it tops up, then turns into a
                // mined block over a still copy of itself, with no settle.
                if (reduceMotion) {
                    turnTo(kind, CashuMotion.reducedFade())
                    return@LaunchedEffect
                }
                launch { level.animateTo(1f, CashuMotion.blockTopUp()) }
                // Halfway through the top-up its strong curve is nearly
                // full, so the block never rests on the liquid's tone.
                delay(150)
                petalsOpen.snapTo(0f)
                launch { petalsOpen.animateTo(1f, CashuMotion.blockTurn()) }
                turnTo(kind, CashuMotion.blockTurn())
            }

            old == BlockConfirmation.Kind.Searching && kind is BlockConfirmation.Kind.Waiting -> {
                // Found: the nine stay lit a moment, then the spend waits like any payment.
                found = true
                delay(1200)
                turnTo(kind, if (reduceMotion) CashuMotion.reducedFade() else CashuMotion.crossFade())
                found = false
            }

            else -> turnTo(kind, if (reduceMotion) CashuMotion.reducedFade() else CashuMotion.crossFade())
        }
        playing[0] = false
    }

    Box(
        modifier
            .size(size)
            .graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
            }
            .clearAndSetSemantics { },
    ) {
        leaving?.let { from ->
            // Under a solid face coming in, the face it leaves stays whole,
            // so the cross-fade never shows the page through both.
            FaceLayer(
                theme = theme,
                kind = from,
                size = size,
                mark = mark,
                level = { level.value },
                petalsOpen = { 1f },
                found = false,
                alpha = { if (shown.isSolid && theme == AppTheme.Blocks) 1f else 1f - fade.value },
                tones = tones,
            )
        }
        FaceLayer(
            theme = theme,
            kind = shown,
            size = size,
            mark = mark,
            level = { level.value },
            petalsOpen = { petalsOpen.value },
            found = found,
            alpha = { if (leaving != null) fade.value else 1f },
            tones = tones,
        )
    }
}

private val BlockConfirmation.Kind.isSolid: Boolean
    get() = this == BlockConfirmation.Kind.Mined || this == BlockConfirmation.Kind.Yours || this == BlockConfirmation.Kind.Vault

@Composable
private fun FaceLayer(
    theme: AppTheme,
    kind: BlockConfirmation.Kind,
    size: Dp,
    mark: String?,
    level: () -> Float,
    petalsOpen: () -> Float,
    found: Boolean,
    alpha: () -> Float,
    tones: BlockTones,
) {
    when (theme) {
        AppTheme.Blocks -> GlassFaceLayer(kind, size, mark, level, found, alpha, tones)
        AppTheme.Tulip -> TulipFaceLayer(kind, size, mark, level, petalsOpen, found, alpha, tones)
    }
}

@Composable
private fun TulipFaceLayer(
    kind: BlockConfirmation.Kind,
    size: Dp,
    mark: String?,
    level: () -> Float,
    petalsOpen: () -> Float,
    found: Boolean,
    alpha: () -> Float,
    tones: BlockTones,
) {
    Box(
        Modifier
            .size(size)
            .graphicsLayer { this.alpha = alpha() },
    ) {
        when {
            kind == BlockConfirmation.Kind.Searching ->
                SecretsGrid(found = false, modifier = Modifier.fillMaxSize().padding(size * 0.06f))

            kind is BlockConfirmation.Kind.Waiting && found ->
                SecretsGrid(found = true, modifier = Modifier.fillMaxSize().padding(size * 0.06f))

            kind is BlockConfirmation.Kind.Waiting -> {
                Canvas(Modifier.matchParentSize()) {
                    Tulip.run { drawBudBase(Rect(Offset.Zero, this@Canvas.size), tones) }
                }
                if (mark != null) {
                    CappedFontScale {
                        Text(
                            text = mark,
                            style = MaterialTheme.typography.labelSmall
                                .copy(fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                                .withMonoDigits(),
                            color = tones.ink.copy(alpha = 0.8f),
                            maxLines = 1,
                            softWrap = false,
                            autoSize = MaterialTheme.typography.labelSmall.shrinkingToFit(0.6f),
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .width(size * 0.42f)
                                .offset(y = size * (33f / Tulip.BOX) - 7.dp),
                        )
                    }
                }
                Canvas(Modifier.matchParentSize()) {
                    Tulip.run { drawBudLiquidAndRim(Rect(Offset.Zero, this@Canvas.size), level(), tones) }
                }
            }

            kind == BlockConfirmation.Kind.Mined -> Canvas(Modifier.matchParentSize()) {
                Tulip.run { drawBloom(Rect(Offset.Zero, this@Canvas.size), yours = false, openProgress = petalsOpen(), tones = tones) }
            }

            kind == BlockConfirmation.Kind.Yours -> Canvas(Modifier.matchParentSize()) {
                Tulip.run { drawBloom(Rect(Offset.Zero, this@Canvas.size), yours = true, openProgress = petalsOpen(), tones = tones) }
            }

            kind == BlockConfirmation.Kind.Vault -> Canvas(Modifier.matchParentSize()) {
                Tulip.run { drawLockedBud(Rect(Offset.Zero, this@Canvas.size), tones) }
            }
        }
    }
}

@Composable
private fun GlassFaceLayer(
    kind: BlockConfirmation.Kind,
    size: Dp,
    mark: String?,
    level: () -> Float,
    found: Boolean,
    alpha: () -> Float,
    tones: BlockTones,
) {
    val corner = size * 0.22f
    val inset = size * 0.125f
    val innerShape = RoundedCornerShape(corner * 0.6f)
    Box(
        Modifier
            .size(size)
            .graphicsLayer { this.alpha = alpha() },
    ) {
        Canvas(Modifier.matchParentSize()) {
            drawBlock(kind, corner.toPx(), inset.toPx(), tones)
        }
        Box(
            Modifier
                .matchParentSize()
                .padding(inset)
                .clip(innerShape),
        ) {
            // The amount sits high, behind the liquid, so the surface rises over it.
            if (mark != null && kind is BlockConfirmation.Kind.Waiting) {
                CappedFontScale {
                    Text(
                        text = mark,
                        style = MaterialTheme.typography.labelSmall
                            .copy(fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                            .withMonoDigits(),
                        color = tones.ink.copy(alpha = 0.8f),
                        maxLines = 1,
                        softWrap = false,
                        autoSize = MaterialTheme.typography.labelSmall.shrinkingToFit(0.6f),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = size * 0.08f)
                            .padding(horizontal = 3.dp),
                    )
                }
            }
            if (kind is BlockConfirmation.Kind.Waiting) {
                Canvas(Modifier.fillMaxSize()) { drawLiquid(level().coerceIn(0f, 1f), tones) }
            }
            when {
                kind == BlockConfirmation.Kind.Yours -> Canvas(Modifier.align(Alignment.Center).size(size * 0.3f)) {
                    drawCheck(Color.White)
                }

                kind == BlockConfirmation.Kind.Vault -> Icon(
                    imageVector = Icons.Filled.Lock,
                    contentDescription = null,
                    tint = tones.background,
                    // Material's padlock fills 16 of its 24: drawn at the
                    // width iOS gives `lock.fill`, 26% of the block.
                    modifier = Modifier.align(Alignment.Center).size(size * 0.26f * 24f / 16f),
                )

                kind == BlockConfirmation.Kind.Searching -> SecretsGrid(found = false, modifier = Modifier.fillMaxSize().padding(size * 0.06f))
                kind is BlockConfirmation.Kind.Waiting && found -> SecretsGrid(found = true, modifier = Modifier.fillMaxSize().padding(size * 0.06f))
            }
        }
    }
}

/** The block's body: its outer face, the lit edge, and the inner face. */
private fun DrawScope.drawBlock(kind: BlockConfirmation.Kind, corner: Float, inset: Float, tones: BlockTones) {
    val solid = kind.isSolid
    val outerRadius = CornerRadius(corner)
    if (solid) {
        // A soft lift, no more: 6 blur, 3 down.
        drawIntoCanvas { canvas ->
            val paint = android.graphics.Paint().apply {
                isAntiAlias = true
                color = android.graphics.Color.BLACK
                setShadowLayer(6.dp.toPx(), 0f, 3.dp.toPx(), tones.shadow.toArgb())
            }
            canvas.nativeCanvas.drawRoundRect(0f, 0f, size.width, size.height, corner, corner, paint)
        }
    }
    drawRoundRect(brush = outerBrush(kind, tones), cornerRadius = outerRadius)
    // The lit top edge, and on glass, its rim.
    val stroke = 1.dp.toPx()
    val rim = if (solid) {
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = if (tones.dark) 0.22f else 0.55f),
            1f to Color.Transparent,
            startY = 0f,
            endY = size.height / 2,
        )
    } else {
        Brush.linearGradient(listOf(tones.ink.copy(alpha = 0.08f), tones.ink.copy(alpha = 0.08f)))
    }
    drawRoundRect(
        brush = rim,
        topLeft = Offset(stroke / 2, stroke / 2),
        size = Size(size.width - stroke, size.height - stroke),
        cornerRadius = CornerRadius(corner - stroke / 2),
        style = Stroke(stroke),
    )
    val innerSize = Size(size.width - 2 * inset, size.height - 2 * inset)
    drawRoundRect(
        brush = faceBrush(kind, tones, inset, innerSize.height),
        topLeft = Offset(inset, inset),
        size = innerSize,
        cornerRadius = CornerRadius(corner * 0.6f),
    )
}

private fun DrawScope.outerBrush(kind: BlockConfirmation.Kind, tones: BlockTones): Brush {
    val colors = when (kind) {
        BlockConfirmation.Kind.Mined -> if (tones.dark) {
            listOf(tones.gray3, tones.gray4, tones.gray5)
        } else {
            listOf(tones.gray6, tones.gray5, tones.gray4)
        }

        BlockConfirmation.Kind.Yours -> listOf(tones.green.mix(Color.White, 0.3f), tones.green, tones.green.mix(Color.Black, 0.12f))
        BlockConfirmation.Kind.Vault -> if (tones.dark) {
            listOf(Color.White, tones.gray3.mix(Color.White, 0.6f), tones.gray2.mix(Color.White, 0.3f))
        } else {
            listOf(Color.Black.mix(Color.White, 0.28f), Color.Black.mix(Color.White, 0.18f), Color.Black.mix(Color.White, 0.08f))
        }

        else -> return Brush.linearGradient(listOf(tones.glass, tones.glass))
    }
    return Brush.linearGradient(colors, start = Offset.Zero, end = Offset(size.width, size.height))
}

private fun faceBrush(kind: BlockConfirmation.Kind, tones: BlockTones, top: Float, height: Float): Brush {
    val colors = when (kind) {
        BlockConfirmation.Kind.Mined -> if (tones.dark) listOf(tones.gray5, tones.gray6) else listOf(tones.gray6, tones.gray5)
        BlockConfirmation.Kind.Yours -> listOf(tones.green.mix(Color.Black, 0.04f), tones.green.mix(Color.Black, 0.14f))
        BlockConfirmation.Kind.Vault -> if (tones.dark) {
            listOf(tones.gray5.mix(Color.White, 0.85f), tones.gray4.mix(Color.White, 0.7f))
        } else {
            listOf(Color.Black.mix(Color.White, 0.18f), Color.Black.mix(Color.White, 0.1f))
        }

        else -> return Brush.linearGradient(listOf(tones.glass, tones.glass))
    }
    return Brush.verticalGradient(colors, startY = top, endY = top + height)
}

/** Liquid rising in a waiting block as its time passes, with a bright line on its surface. */
private fun DrawScope.drawLiquid(level: Float, tones: BlockTones) {
    if (level <= 0.01f) return
    val height = size.height * level
    val top = size.height - height
    drawRect(
        brush = Brush.verticalGradient(
            listOf(tones.ink.copy(alpha = 0.34f), tones.ink.copy(alpha = 0.22f)),
            startY = top,
            endY = size.height,
        ),
        topLeft = Offset(0f, top),
        size = Size(size.width, height),
    )
    drawRect(
        color = Color.White.copy(alpha = if (tones.dark) 0.5f else 0.7f),
        topLeft = Offset(0f, top),
        size = Size(size.width, minOf(1.5.dp.toPx(), height)),
    )
}

/** A bold check, as iOS draws `checkmark` at a bold weight. */
private fun DrawScope.drawCheck(color: Color) {
    val w = size.width
    val path = Path().apply {
        moveTo(w * 0.06f, w * 0.54f)
        lineTo(w * 0.37f, w * 0.84f)
        lineTo(w * 0.94f, w * 0.16f)
    }
    drawPath(path, color, style = Stroke(width = w * 0.17f, cap = StrokeCap.Round, join = StrokeJoin.Round))
}
