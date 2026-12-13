package com.swedishfrenchpress.felt.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.AppTheme
import com.swedishfrenchpress.felt.ui.blocks.Tulip
import com.swedishfrenchpress.felt.ui.theme.LocalFeltTheme

internal enum class LedgerRowIconGlyph {
    Incoming,
    Outgoing,
    Locked,
    Unlocked,
    ;

    val isLock: Boolean
        get() = this == Locked || this == Unlocked

    fun icon(inverted: Boolean): ImageVector = when (this) {
        Incoming -> Icons.Outlined.ArrowDownward
        Outgoing -> Icons.Outlined.ArrowUpward
        Locked -> if (inverted) Icons.Filled.Lock else QuietLockIcon
        Unlocked -> if (inverted) Icons.Filled.LockOpen else QuietLockOpenIcon
    }
}

internal sealed interface LedgerRowIconTone {
    /** Quiet neutral fill for all historical activity rows and an empty vault. */
    data object Quiet : LedgerRowIconTone

    /** Live vault moving in or out: quiet surface with a subtle rising fill. */
    data class Filling(val level: Double) : LedgerRowIconTone

    /** Solid inverted ink, reserved strictly for the live protected vault row. */
    data object LiveProtected : LedgerRowIconTone
}

/**
 * Clean 2dp-stroke closed padlock matching Material's `ArrowDownward` /
 * `ArrowUpward` stroke weight and iOS SF Symbol `lock` without a cramped
 * keyhole dot at 14–17dp.
 */
internal val QuietLockIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "FeltQuietLock",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        val ink = SolidColor(Color.Black)
        // Closed shackle
        path(
            stroke = ink,
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(8f, 10.5f)
            verticalLineTo(7.5f)
            arcTo(4f, 4f, 0f, isMoreThanHalf = false, isPositiveArc = true, 16f, 7.5f)
            verticalLineTo(10.5f)
        }
        // Rounded body (x: 5..19, y: 10.5..20.5, rx: 2.5)
        path(
            stroke = ink,
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(7.5f, 10.5f)
            horizontalLineTo(16.5f)
            arcTo(2.5f, 2.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, 19f, 13f)
            verticalLineTo(18f)
            arcTo(2.5f, 2.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, 16.5f, 20.5f)
            horizontalLineTo(7.5f)
            arcTo(2.5f, 2.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, 5f, 18f)
            verticalLineTo(13f)
            arcTo(2.5f, 2.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, 7.5f, 10.5f)
            close()
        }
    }.build()
}

/**
 * Clean 2dp-stroke swung-open padlock matching [QuietLockIcon] and iOS SF
 * Symbol `lock.open`, so open vs. closed reads unmistakably at row icon size
 * (Material's `LockOpen` only opens a 2dp slit).
 */
internal val QuietLockOpenIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "FeltQuietLockOpen",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        val ink = SolidColor(Color.Black)
        // Swung-open shackle to the right
        path(
            stroke = ink,
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(13.5f, 10.5f)
            verticalLineTo(7.2f)
            arcTo(3.5f, 3.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, 20.5f, 7.2f)
            verticalLineTo(8.8f)
        }
        // Rounded body shifted slightly left to balance the swung shackle (x: 3.5..16.5, y: 10.5..20.5, rx: 2.5)
        path(
            stroke = ink,
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(6f, 10.5f)
            horizontalLineTo(14f)
            arcTo(2.5f, 2.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, 16.5f, 13f)
            verticalLineTo(18f)
            arcTo(2.5f, 2.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, 14f, 20.5f)
            horizontalLineTo(6f)
            arcTo(2.5f, 2.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, 3.5f, 18f)
            verticalLineTo(13f)
            arcTo(2.5f, 2.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, 6f, 10.5f)
            close()
        }
    }.build()
}

/**
 * Unified 36dp leading icon for activity rows and the Wallet tab's vault row
 * (twin of iOS `LedgerRowIcon`).
 *
 * Every row shares one container silhouette: a flat rounded-square cell (28%
 * corner radius, matching felt's cell geometry) in [AppTheme.Blocks], and a
 * stemless tulip bud ([Tulip.RowBudShape]) in [AppTheme.Tulip].
 *
 * Historical activity rows always sit on the same quiet `surfaceContainerHigh`
 * surface with a muted `onSurfaceVariant` glyph. Solid inverted ink
 * (`onSurface` tile with `surface` glyph) is reserved strictly for the live
 * `Quantum vault` row while bitcoin is protected in it.
 */
@Composable
internal fun LedgerRowIcon(
    glyph: LedgerRowIconGlyph,
    modifier: Modifier = Modifier,
    tone: LedgerRowIconTone = LedgerRowIconTone.Quiet,
    size: Dp = DirectionIconCircle,
    contentDescription: String? = null,
) {
    val theme = LocalFeltTheme.current
    val scheme = MaterialTheme.colorScheme
    val isLiveProtected = tone is LedgerRowIconTone.LiveProtected
    val shape = when (theme) {
        AppTheme.Blocks -> RoundedCornerShape(size * 0.28f)
        AppTheme.Tulip -> Tulip.RowBudShape
    }
    val glyphSize = when (theme) {
        AppTheme.Blocks -> size * (if (glyph.isLock) 17f else 18f) / 36f
        AppTheme.Tulip -> size * (if (glyph.isLock) 14f else 15f) / 36f
    }
    val glyphTint = if (isLiveProtected) scheme.surface else scheme.onSurfaceVariant
    val yOffset = if (theme == AppTheme.Tulip) size * 0.083f else size * 0f

    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(
                color = if (isLiveProtected) scheme.onSurface else scheme.surfaceContainerHigh,
                shape = shape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (tone is LedgerRowIconTone.Filling) {
            val clamped = tone.level.coerceIn(0.0, 1.0).toFloat()
            if (clamped > 0f) {
                val dark = scheme.background.luminance() < 0.5f
                val fillColor = when (theme) {
                    AppTheme.Blocks -> scheme.onSurface.copy(alpha = 0.16f)
                    AppTheme.Tulip -> Tulip.petal(dark).copy(alpha = 0.32f)
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(size * clamped)
                        .background(fillColor),
                )
            }
        }
        Icon(
            imageVector = glyph.icon(inverted = isLiveProtected),
            contentDescription = contentDescription,
            tint = glyphTint,
            modifier = Modifier
                .size(glyphSize)
                .offset(y = yOffset),
        )
    }
}
