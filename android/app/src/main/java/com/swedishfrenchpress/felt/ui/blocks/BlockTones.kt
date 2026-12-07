package com.swedishfrenchpress.felt.ui.blocks

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.swedishfrenchpress.felt.ui.theme.CashuTheme

/**
 * The colours felt's blocks are drawn in: the iPhone's system greys for the
 * appearance (`systemGray2` to `systemGray6`, `secondarySystemFill`), the
 * state green and the inverted ink (DESIGN.md, Block confirmation card,
 * "Faces"). The blocks are a drawing shared with iOS, so they keep its exact
 * tones rather than Material's surface ramp. This is the one place a
 * gradient is allowed, and only of these colours.
 */
@Immutable
internal class BlockTones(
    val dark: Boolean,
    /** The ink: black on the white canvas, white on the black one. */
    val ink: Color,
    /** The page, for the padlock cut out of the vault block. */
    val background: Color,
    val green: Color,
    /** Words under and above a block (iOS `.secondary`). */
    val secondary: Color,
) {
    val gray2 = if (dark) Color(0xFF636366) else Color(0xFFAEAEB2)
    val gray3 = if (dark) Color(0xFF48484A) else Color(0xFFC7C7CC)
    val gray4 = if (dark) Color(0xFF3A3A3C) else Color(0xFFD1D1D6)
    val gray5 = if (dark) Color(0xFF2C2C2E) else Color(0xFFE5E5EA)
    val gray6 = if (dark) Color(0xFF1C1C1E) else Color(0xFFF2F2F7)

    /** Glass: `secondarySystemFill`, the grey of a waiting block. */
    val glass = Color(0x78, 0x78, 0x80).copy(alpha = if (dark) 0.32f else 0.16f)

    /** The soft lift under a solid block: these are drawings, not objects. */
    val shadow = Color.Black.copy(alpha = if (dark) 0.3f else 0.07f)
}

/** iOS `Color.mix(with:by:)`: [by] of the way from this colour to [other]. */
internal fun Color.mix(other: Color, by: Float): Color = lerp(this, other, by)

@Composable
internal fun rememberBlockTones(): BlockTones {
    val scheme = MaterialTheme.colorScheme
    val green = CashuTheme.colors.received
    return remember(scheme, green) {
        BlockTones(
            dark = scheme.background.luminance() < 0.5f,
            ink = scheme.onSurface,
            background = scheme.background,
            green = green,
            secondary = scheme.onSurfaceVariant,
        )
    }
}

/** The ink the vault's grids are drawn in (iOS `.primary`). */
@Composable
internal fun blockInk(): Color = MaterialTheme.colorScheme.onSurface

/**
 * The largest text a block's words grow to: iOS stops them at its largest
 * standard size (xxxLarge), since they are drawn on a column as wide as the
 * block. Past that a height would be cut, so they stop growing.
 */
internal const val BLOCK_WORDS_MAX_FONT_SCALE = 1.3f

/** Draws [content] with the text scale held at [max] at most. */
@Composable
internal fun CappedFontScale(max: Float = BLOCK_WORDS_MAX_FONT_SCALE, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    if (density.fontScale <= max) {
        content()
        return
    }
    CompositionLocalProvider(LocalDensity provides Density(density.density, max)) { content() }
}
