package com.swedishfrenchpress.felt.ui.settings

import com.swedishfrenchpress.felt.ui.components.BarTitle
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.AppAppearance
import com.swedishfrenchpress.felt.Core.AppIconSwitcher
import com.swedishfrenchpress.felt.Core.AppTheme
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.WalletHaptic
import com.swedishfrenchpress.felt.Core.rememberWalletHaptics
import com.swedishfrenchpress.felt.Models.Chain.BlockConfirmation
import com.swedishfrenchpress.felt.Models.Chain.ChainBlock
import com.swedishfrenchpress.felt.ui.blocks.BlockConfirmationCard
import com.swedishfrenchpress.felt.ui.blocks.Tulip
import com.swedishfrenchpress.felt.ui.components.BarBackButton
import com.swedishfrenchpress.felt.ui.components.TabTopBarHeight
import com.swedishfrenchpress.felt.ui.components.morphBlur
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import com.swedishfrenchpress.felt.ui.theme.CashuMotion
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.LocalFeltTheme
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import kotlinx.coroutines.delay

/**
 * Settings, Theme: how the app draws its pictures, and its appearance.
 *
 * One live preview at the top — a receipt's block card playing a payment
 * landing in the chosen theme — and under it a plain list of the themes, each
 * with its app icon, name and one line, followed by the Appearance control.
 * Picking a theme plays the landing again in the new look and switches the
 * launcher icon via [AppIconSwitcher]. Twin of iOS `ThemeSettingsView`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThemeSettingsScreen(
    settingsManager: SettingsManager,
    onClose: () -> Unit,
    contentPadding: PaddingValues,
) {
    val settings by settingsManager.state.collectAsState()
    val context = LocalContext.current
    val haptics = rememberWalletHaptics()

    Scaffold(
        modifier = Modifier
            .testTag(UiTestTags.SettingsThemeScreen)
            .padding(contentPadding)
            .consumeWindowInsets(contentPadding),
        topBar = {
            CenterAlignedTopAppBar(
                expandedHeight = TabTopBarHeight,
                title = { BarTitle("Theme") },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                navigationIcon = {
                    BarBackButton(onClick = onClose)
                },
            )
        },
    ) { padding ->
        ThemeSettingsContent(
            selectedTheme = settings.theme,
            selectedAppearance = settings.appearance,
            onSelectTheme = { theme ->
                if (theme != settings.theme) {
                    haptics.perform(WalletHaptic.Selection)
                    settingsManager.setTheme(theme)
                    AppIconSwitcher.apply(context, theme)
                }
            },
            onSelectAppearance = { appearance ->
                if (appearance != settings.appearance) {
                    haptics.perform(WalletHaptic.Selection)
                    settingsManager.setAppearance(appearance)
                }
            },
            modifier = Modifier.padding(padding),
        )
    }
}

@Composable
internal fun ThemeSettingsContent(
    selectedTheme: AppTheme,
    selectedAppearance: AppAppearance,
    onSelectTheme: (AppTheme) -> Unit,
    onSelectAppearance: (AppAppearance) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 720.dp)
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.Start,
        ) {
            ThemePreview(
                theme = selectedTheme,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 18.dp, bottom = 26.dp),
            )

            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup(),
            ) {
                AppTheme.entries.forEach { theme ->
                    ThemeRow(
                        theme = theme,
                        selected = selectedTheme == theme,
                        onClick = { onSelectTheme(theme) },
                    )
                }
            }

            AppearanceRow(
                selected = selectedAppearance,
                onSelect = onSelectAppearance,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
            )

            Text(
                text = "The app icon changes with the theme.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 2.dp, bottom = 32.dp),
            )
        }
    }
}

@Composable
private fun ThemeRow(
    theme: AppTheme,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(horizontal = 4.dp, vertical = 12.dp)
            .testTag(UiTestTags.themeOption(theme.rawValue)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ThemeIconMark(
            theme = theme,
            modifier = Modifier.size(52.dp),
        )
        Spacer(Modifier.width(14.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = theme.title,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = theme.summary,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(8.dp))
        Icon(
            imageVector = Icons.Outlined.Check,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .size(20.dp)
                .alpha(if (selected) 1f else 0f),
        )
    }
}

/**
 * Light, dark, or the system's, beside its name; stacked when the words are
 * too large to share a line.
 */
@Composable
private fun AppearanceRow(
    selected: AppAppearance,
    onSelect: (AppAppearance) -> Unit,
    modifier: Modifier = Modifier,
) {
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(
        modifier = modifier.padding(horizontal = 4.dp, vertical = 14.dp),
    ) {
        val stacked = fontScale >= 1.3f || maxWidth < 330.dp
        if (stacked) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Appearance",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                AppearanceSegmentedControl(
                    selected = selected,
                    onSelect = onSelect,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = "Appearance",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                AppearanceSegmentedControl(
                    selected = selected,
                    onSelect = onSelect,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun AppearanceSegmentedControl(
    selected: AppAppearance,
    onSelect: (AppAppearance) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SegmentedButtonDefaults.colors(
        activeContainerColor = MaterialTheme.colorScheme.primary,
        activeContentColor = MaterialTheme.colorScheme.onPrimary,
        activeBorderColor = MaterialTheme.colorScheme.outlineVariant,
        inactiveContainerColor = Color.Transparent,
        inactiveContentColor = MaterialTheme.colorScheme.onSurface,
        inactiveBorderColor = MaterialTheme.colorScheme.outlineVariant,
    )
    SingleChoiceSegmentedButtonRow(
        modifier = modifier.testTag(UiTestTags.SettingsThemeAppearance),
    ) {
        AppAppearance.entries.forEachIndexed { index, appearance ->
            SegmentedButton(
                selected = selected == appearance,
                onClick = { onSelect(appearance) },
                shape = SegmentedButtonDefaults.itemShape(
                    index = index,
                    count = AppAppearance.entries.size,
                ),
                colors = colors,
                icon = {},
                label = {
                    Text(
                        text = appearance.title,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }
    }
}

private const val PREVIEW_NEWEST_HEIGHT = 978_925L
private const val PREVIEW_LAND_DELAY_MS = 700L

/**
 * A receipt's block card in [theme]: a payment of 87,400 sat waits beside the
 * three newest blocks, then lands, as it would on any receipt. Plays once when
 * the page opens and again in each theme picked.
 */
@Composable
private fun ThemePreview(
    theme: AppTheme,
    modifier: Modifier = Modifier,
) {
    var landedIn by remember { mutableStateOf<AppTheme?>(null) }
    val openedMillis = remember { System.currentTimeMillis() }
    val reduceMotion = rememberReducedMotion()

    LaunchedEffect(theme) {
        delay(PREVIEW_LAND_DELAY_MS)
        landedIn = theme
    }

    val fadeSpec = if (reduceMotion) CashuMotion.reducedFade<Float>() else CashuMotion.crossFade()

    Box(
        modifier = modifier.clearAndSetSemantics {
            contentDescription = "A payment landing, drawn in the ${theme.title} theme"
            testTag = UiTestTags.SettingsThemePreview
        },
    ) {
        AnimatedContent(
            targetState = theme,
            transitionSpec = {
                fadeIn(fadeSpec) togetherWith fadeOut(fadeSpec) using SizeTransform(clip = false) { _, _ -> snap() }
            },
            label = "theme-preview",
        ) { previewTheme ->
            val landed = landedIn == previewTheme
            val landedAtMillis = openedMillis + 1_000L
            val story = remember(landed, openedMillis) {
                BlockConfirmation.Story.Payment(
                    isIncoming = true,
                    sentAtMillis = openedMillis - 7 * 60_000L,
                    expectedWaitMillis = 10 * 60_000L,
                    confirmedHeight = if (landed) PREVIEW_NEWEST_HEIGHT + 1L else null,
                    confirmedAtMillis = if (landed) landedAtMillis else null,
                    amount = 87_400L,
                )
            }
            val blocks = remember(landed, openedMillis) {
                val chain = listOf(4, 15, 23).mapIndexed { index, minutes ->
                    ChainBlock(
                        height = PREVIEW_NEWEST_HEIGHT - index.toLong(),
                        timeMillis = openedMillis - minutes * 60_000L,
                    )
                }
                if (landed) listOf(ChainBlock(PREVIEW_NEWEST_HEIGHT + 1L, landedAtMillis)) + chain else chain
            }
            CompositionLocalProvider(LocalFeltTheme provides previewTheme) {
                BlockConfirmationCard(
                    story = story,
                    blocks = blocks,
                    nowMillis = landedAtMillis,
                    modifier = morphBlur(
                        radius = 2.dp,
                        enterSpec = fadeSpec,
                        exitSpec = fadeSpec,
                    ),
                )
            }
        }
    }
}

private data class IconBar(val x: Float, val y: Float, val w: Float, val h: Float)

private val SquaredFBars = listOf(
    IconBar(386.4f, 214.4f, 79.1f, 595.1f),
    IconBar(386.4f, 214.4f, 337.1f, 79.1f),
    IconBar(644.4f, 214.4f, 79.1f, 165.1f),
    IconBar(300.4f, 386.4f, 251.1f, 79.1f),
)

/**
 * The app icon a theme sets, drawn in code at any size: the Squared f, its
 * grid of 81 cells faint behind it (buds and a pink f, for Tulip). Matches
 * `docs/brand/app-icon*.svg`, light and dark.
 */
@Composable
internal fun ThemeIconMark(
    theme: AppTheme,
    modifier: Modifier = Modifier,
) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val borderColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
    val shape = RoundedCornerShape(percent = 22)

    Canvas(
        modifier = modifier
            .clip(shape)
            .border(0.5.dp, borderColor, shape),
    ) {
        val scale = minOf(size.width, size.height) / 1024f
        val ground = if (dark) Color.Black else Color.White
        val cellColor = (if (dark) Color.White else Color.Black).copy(alpha = if (dark) 0.16f else 0.09f)
        val inkColor = when (theme) {
            AppTheme.Blocks -> if (dark) Color.White else Color.Black
            AppTheme.Tulip -> Tulip.petal(dark)
        }

        drawRect(color = ground)

        val cellSide = 53.3f * scale
        val cellRadius = CornerRadius(14.9f * scale)
        for (row in 0 until 9) {
            for (column in 0 until 9) {
                val left = (141.3f + 86f * column) * scale
                val top = (141.3f + 86f * row) * scale
                when (theme) {
                    AppTheme.Blocks -> drawRoundRect(
                        color = cellColor,
                        topLeft = Offset(left, top),
                        size = Size(cellSide, cellSide),
                        cornerRadius = cellRadius,
                    )
                    AppTheme.Tulip -> drawPath(
                        path = Tulip.cellPath(
                            center = Offset(left + cellSide / 2f, top + cellSide / 2f),
                            side = cellSide,
                        ),
                        color = cellColor,
                    )
                }
            }
        }

        val barRadius = CornerRadius(22.2f * scale)
        for (bar in SquaredFBars) {
            drawRoundRect(
                color = inkColor,
                topLeft = Offset(bar.x * scale, bar.y * scale),
                size = Size(bar.w * scale, bar.h * scale),
                cornerRadius = barRadius,
            )
        }
    }
}
