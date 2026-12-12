package com.swedishfrenchpress.felt.ui.theme

import android.app.Activity
import android.graphics.drawable.ColorDrawable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.swedishfrenchpress.felt.Core.AppTheme

/** The theme the app's pictures are drawn in (Settings, Theme). */
val LocalFeltTheme = compositionLocalOf { AppTheme.Blocks }

object CashuTheme {
    val colors: CashuColors
        @Composable get() = LocalCashuColors.current
    val spacing: CashuSpacing
        @Composable get() = LocalCashuSpacing.current
    val iconSizes: CashuIconSizes
        @Composable get() = LocalCashuIconSizes.current
    val type: CashuTypeRoles
        @Composable get() = LocalCashuTypeRoles.current
    val fonts: CashuFonts
        @Composable get() = LocalCashuFonts.current
    val feltTheme: AppTheme
        @Composable get() = LocalFeltTheme.current
}

/**
 * The direction the app is laid out in: the direction of the language its text
 * is in. All of it is English, so left to right, even on a phone set to Arabic
 * or Hebrew, as iOS lays out an app that's only in English. Following the
 * phone's language instead mirrored English sentences: a note's closing period
 * landed at the start of its line, and the detail rows read value, then label.
 * When the app is translated into a right-to-left language, make this follow it.
 */
internal val AppLayoutDirection: LayoutDirection = LayoutDirection.Ltr

/**
 * Material 3 Expressive with the brand's monochrome "inverted ink" scheme.
 *
 * - Color: custom zero-chroma [LightInkColorScheme] / [DarkInkColorScheme] —
 *   white canvas + black ink in light mode, black canvas + white ink in dark
 *   mode (shared brand identity with iOS). No Material You dynamic color:
 *   the palette never shifts with the wallpaper. Chromatic color is reserved
 *   for payment state (received green / pending orange / error red).
 * - Motion: [MotionScheme.expressive] — spring physics drive all component
 *   motion (sheets, switches, indicators) instead of hand-tuned tweens.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CashuTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    theme: AppTheme = AppTheme.Blocks,
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkInkColorScheme else LightInkColorScheme
    val cashuColors = if (darkTheme) DarkCashuColors else LightCashuColors

    // Status/navigation bar tinting. enableEdgeToEdge() makes the bars transparent;
    // here we only flip the icon-tint (light vs dark) based on background luminance.
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            window.setBackgroundDrawable(ColorDrawable(colorScheme.background.toArgb()))
            val controller = WindowCompat.getInsetsController(window, view)
            val lightSurface = colorScheme.background.luminance() > 0.5f
            controller.isAppearanceLightStatusBars = lightSurface
            controller.isAppearanceLightNavigationBars = lightSurface
        }
    }

    val fonts = CashuFonts.Geist
    val spacing = remember { CashuSpacing() }
    val iconSizes = remember { CashuIconSizes() }
    val typeRoles = remember(fonts) { cashuTypeRoles(fonts) }
    val typography = remember(fonts) { cashuTypography(fonts) }
    val motionScheme = remember { MotionScheme.expressive() }
    val reducedMotion = LocalReducedMotion.current ?: observeReducedMotion()

    CompositionLocalProvider(
        LocalCashuColors provides cashuColors,
        LocalCashuSpacing provides spacing,
        LocalCashuIconSizes provides iconSizes,
        LocalCashuFonts provides fonts,
        LocalCashuTypeRoles provides typeRoles,
        LocalReducedMotion provides reducedMotion,
        LocalFeltTheme provides theme,
        LocalLayoutDirection provides AppLayoutDirection,
    ) {
        MaterialExpressiveTheme(
            colorScheme = colorScheme,
            motionScheme = motionScheme,
            shapes = CashuShapes,
            typography = typography,
            content = content,
        )
    }
}
