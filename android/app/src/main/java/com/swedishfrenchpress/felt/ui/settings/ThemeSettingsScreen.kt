package com.swedishfrenchpress.felt.ui.settings

import com.swedishfrenchpress.felt.ui.components.BarTitle
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.AppAppearance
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
import com.swedishfrenchpress.felt.ui.components.rememberPressScale
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import com.swedishfrenchpress.felt.ui.theme.FeltMotion
import com.swedishfrenchpress.felt.ui.theme.LocalFeltTheme
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import kotlinx.coroutines.delay

/**
 * Settings, Theme: how the app draws its pictures, and its appearance.
 *
 * Both themes are shown directly as live block-strip specimens, without
 * repeating the app icons (the launcher icon is chosen separately in Settings,
 * App Icon). The selected specimen carries an inverted-ink border and a quiet
 * fill, and plays a payment landing in place when chosen. Twin of iOS
 * `ThemeSettingsView`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThemeSettingsScreen(
    settingsManager: SettingsManager,
    onClose: () -> Unit,
    contentPadding: PaddingValues,
) {
    val settings by settingsManager.state.collectAsState()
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
    var selectionGeneration by remember { mutableIntStateOf(0) }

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
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 14.dp, bottom = 18.dp)
                    .testTag(UiTestTags.SettingsThemePreview)
                    .selectableGroup(),
            ) {
                AppTheme.entries.forEach { theme ->
                    ThemeSpecimenCard(
                        theme = theme,
                        selected = selectedTheme == theme,
                        selectionGeneration = selectionGeneration,
                        onClick = {
                            if (theme != selectedTheme) {
                                selectionGeneration += 1
                                onSelectTheme(theme)
                            }
                        },
                    )
                }
            }

            AppearanceSection(
                selected = selectedAppearance,
                onSelect = onSelectAppearance,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 32.dp),
            )
        }
    }
}

private const val PREVIEW_NEWEST_HEIGHT = 978_925L
private const val PREVIEW_LAND_DELAY_MS = 700L

private data class StripRun(val session: Int, val replays: Boolean)

/**
 * One theme rendered as a selectable specimen: its name, summary, a live
 * four-block strip drawn in that theme, and an inverted-ink border when
 * active. Selecting it replays the payment landing in place.
 */
@Composable
private fun ThemeSpecimenCard(
    theme: AppTheme,
    selected: Boolean,
    selectionGeneration: Int,
    onClick: () -> Unit,
) {
    val reduceMotion = rememberReducedMotion()
    var landedGeneration by remember { mutableStateOf<Int?>(null) }
    val openedMillis = remember { System.currentTimeMillis() }
    val landedAtMillis = openedMillis + 1_000L

    // Keep an already-landed card on the same strip run when deselected so it
    // does not rebuild or cross-fade an identical landed strip on tap. Only a
    // freshly selected card (or one deselected mid-wait) swaps runs and
    // cross-fades cleanly.
    val lastSelectedSession = remember { intArrayOf(if (selected) selectionGeneration else -1) }
    if (selected) {
        SideEffect { lastSelectedSession[0] = selectionGeneration }
    }
    val stripRun = when {
        selected -> StripRun(session = selectionGeneration, replays = true)
        lastSelectedSession[0] >= 0 && lastSelectedSession[0] == landedGeneration ->
            StripRun(session = lastSelectedSession[0], replays = true)
        else -> StripRun(session = -1, replays = false)
    }

    LaunchedEffect(selected, selectionGeneration) {
        if (!selected) return@LaunchedEffect
        val targetGeneration = selectionGeneration
        delay(PREVIEW_LAND_DELAY_MS)
        landedGeneration = targetGeneration
    }

    val selectionSpec = if (reduceMotion) FeltMotion.reducedFade<Float>() else FeltMotion.crossFade()
    val interactionSource = remember { MutableInteractionSource() }
    val pressScaleState = rememberPressScale(interactionSource, enabled = !selected)
    val pressAlphaState = rememberReducedPressAlpha(interactionSource, enabled = reduceMotion && !selected)

    val cardAlphaState = animateFloatAsState(
        targetValue = if (selected) 1f else 0.72f,
        animationSpec = selectionSpec,
        label = "specimen-alpha",
    )
    val selectedProgressState = animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = selectionSpec,
        label = "specimen-selected-progress",
    )

    val containerTint = MaterialTheme.colorScheme.surfaceContainerLow
    val idleBorderColor = MaterialTheme.colorScheme.outlineVariant
    val activeBorderColor = MaterialTheme.colorScheme.onSurface
    val cornerRadius = 20.dp
    val shape = RoundedCornerShape(cornerRadius)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                val scale = pressScaleState.value
                scaleX = scale
                scaleY = scale
                alpha = cardAlphaState.value * pressAlphaState.value
            }
            .clip(shape)
            .drawWithContent {
                val progress = selectedProgressState.value
                val radiusPx = cornerRadius.toPx()
                if (progress > 0f) {
                    drawRoundRect(
                        color = containerTint.copy(alpha = containerTint.alpha * progress),
                        cornerRadius = CornerRadius(radiusPx, radiusPx),
                    )
                }
                drawContent()
                val idleStroke = 1.dp.toPx()
                drawRoundRect(
                    color = idleBorderColor,
                    topLeft = Offset(idleStroke / 2f, idleStroke / 2f),
                    size = Size(size.width - idleStroke, size.height - idleStroke),
                    cornerRadius = CornerRadius(radiusPx - idleStroke / 2f, radiusPx - idleStroke / 2f),
                    style = Stroke(width = idleStroke),
                )
                if (progress > 0f) {
                    val activeStroke = 2.dp.toPx()
                    drawRoundRect(
                        color = activeBorderColor.copy(alpha = activeBorderColor.alpha * progress),
                        topLeft = Offset(activeStroke / 2f, activeStroke / 2f),
                        size = Size(size.width - activeStroke, size.height - activeStroke),
                        cornerRadius = CornerRadius(radiusPx - activeStroke / 2f, radiusPx - activeStroke / 2f),
                        style = Stroke(width = activeStroke),
                    )
                }
            }
            .selectable(
                selected = selected,
                interactionSource = interactionSource,
                indication = null,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .semantics(mergeDescendants = true) {
                contentDescription = "${theme.title}. ${theme.summary}"
            }
            .testTag(UiTestTags.themeOption(theme.rawValue))
            .padding(horizontal = 14.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = theme.title,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = theme.summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        AnimatedContent(
            targetState = stripRun,
            transitionSpec = {
                fadeIn(selectionSpec) togetherWith fadeOut(selectionSpec) using
                    SizeTransform(clip = false) { _, _ -> snap() }
            },
            label = "specimen-strip",
        ) { run ->
            val isLanded = !run.replays || landedGeneration == run.session
            val story = remember(isLanded, openedMillis) {
                BlockConfirmation.Story.Payment(
                    isIncoming = true,
                    sentAtMillis = openedMillis - 7 * 60_000L,
                    expectedWaitMillis = 10 * 60_000L,
                    confirmedHeight = if (isLanded) PREVIEW_NEWEST_HEIGHT + 1L else null,
                    confirmedAtMillis = if (isLanded) landedAtMillis else null,
                    amount = 87_400L,
                )
            }
            val blocks = remember(isLanded, openedMillis) {
                val chain = listOf(4, 15, 23).mapIndexed { index, minutes ->
                    ChainBlock(
                        height = PREVIEW_NEWEST_HEIGHT - index.toLong(),
                        timeMillis = openedMillis - minutes * 60_000L,
                    )
                }
                if (isLanded) listOf(ChainBlock(PREVIEW_NEWEST_HEIGHT + 1L, landedAtMillis)) + chain else chain
            }
            CompositionLocalProvider(LocalFeltTheme provides theme) {
                BlockConfirmationCard(
                    story = story,
                    blocks = blocks,
                    compact = true,
                    showsStatus = false,
                    nowMillis = landedAtMillis,
                    modifier = morphBlur(
                        radius = 2.dp,
                        enterSpec = selectionSpec,
                        exitSpec = selectionSpec,
                    ).clearAndSetSemantics {},
                )
            }
        }
    }
}

/**
 * Gently dims an inactive specimen card on press under reduced motion, where
 * press-scale is dropped. Scoped to its own composable so press changes never
 * recompose the parent card.
 */
@Composable
private fun rememberReducedPressAlpha(
    interactionSource: MutableInteractionSource,
    enabled: Boolean,
): State<Float> {
    val pressed by interactionSource.collectIsPressedAsState()
    val dim = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val restore = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    return animateFloatAsState(
        targetValue = if (enabled && pressed) 0.85f else 1f,
        animationSpec = if (enabled && pressed) dim else restore,
        label = "specimen-reduced-press-alpha",
    )
}

/**
 * System, Light, and Dark as three side-by-side tonal swatch tiles, ringed
 * outside in inverted ink when active to echo App Icon and the theme cards.
 * Twin of iOS `ThemeSettingsView.appearanceSection`.
 */
@Composable
private fun AppearanceSection(
    selected: AppAppearance,
    onSelect: (AppAppearance) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(top = 2.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "Appearance",
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag(UiTestTags.SettingsThemeAppearance)
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AppAppearance.entries.forEach { appearance ->
                AppearanceSwatchTile(
                    appearance = appearance,
                    selected = selected == appearance,
                    onClick = { onSelect(appearance) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

private val SWATCH_HEIGHT = 62.dp
private val SWATCH_RADIUS = 15.dp
private val SWATCH_RING_GAP = 4.dp
private val SWATCH_RING_RADIUS = SWATCH_RADIUS + SWATCH_RING_GAP
private val SWATCH_CELL_SIZE = 8.dp
private val SWATCH_CELL_GAP = 3.5.dp
private val SWATCH_CELL_RADIUS = 2.24.dp

/**
 * One appearance option rendered as a tonal swatch tile with an external
 * inverted-ink ring when active and its label underneath.
 */
@Composable
private fun AppearanceSwatchTile(
    appearance: AppAppearance,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = rememberReducedMotion()
    val selectionSpec = if (reduceMotion) FeltMotion.reducedFade<Float>() else FeltMotion.crossFade()
    val colorSpec = if (reduceMotion) FeltMotion.reducedFade<Color>() else FeltMotion.crossFade()
    val interactionSource = remember { MutableInteractionSource() }
    val pressScaleState = rememberPressScale(interactionSource, enabled = !selected)
    val pressAlphaState = rememberReducedPressAlpha(interactionSource, enabled = reduceMotion && !selected)
    val ringAlphaState = animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = selectionSpec,
        label = "appearance-swatch-ring",
    )
    val labelColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = colorSpec,
        label = "appearance-swatch-label",
    )

    val isDarkCanvas = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val ringColor = MaterialTheme.colorScheme.onSurface
    val rimColor = MaterialTheme.colorScheme.onSurface.copy(alpha = if (isDarkCanvas) 0.24f else 0.16f)
    val tileShape = RoundedCornerShape(SWATCH_RADIUS)

    Column(
        modifier = modifier
            .graphicsLayer {
                val scale = pressScaleState.value
                scaleX = scale
                scaleY = scale
                alpha = pressAlphaState.value
            }
            .selectable(
                selected = selected,
                interactionSource = interactionSource,
                indication = null,
                role = Role.RadioButton,
                onClick = onClick,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .drawWithContent {
                    drawContent()
                    val ringAlpha = ringAlphaState.value
                    if (ringAlpha > 0f) {
                        val stroke = 2.dp.toPx()
                        val radiusPx = SWATCH_RING_RADIUS.toPx()
                        drawRoundRect(
                            color = ringColor.copy(alpha = ringColor.alpha * ringAlpha),
                            topLeft = Offset(stroke / 2f, stroke / 2f),
                            size = Size(size.width - stroke, size.height - stroke),
                            cornerRadius = CornerRadius(radiusPx - stroke / 2f, radiusPx - stroke / 2f),
                            style = Stroke(width = stroke),
                        )
                    }
                }
                .padding(SWATCH_RING_GAP),
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(SWATCH_HEIGHT)
                    .clip(tileShape),
            ) {
                when (appearance) {
                    AppAppearance.Light -> drawAppearanceGridSurface(dark = false)
                    AppAppearance.Dark -> drawAppearanceGridSurface(dark = true)
                    AppAppearance.System -> {
                        drawAppearanceGridSurface(dark = false)
                        val diagonal = Path().apply {
                            moveTo(size.width, 0f)
                            lineTo(size.width, size.height)
                            lineTo(0f, size.height)
                            close()
                        }
                        clipPath(diagonal) {
                            drawAppearanceGridSurface(dark = true)
                        }
                    }
                }
                val rimStroke = 1.dp.toPx()
                val tileRadiusPx = SWATCH_RADIUS.toPx()
                drawRoundRect(
                    color = rimColor,
                    topLeft = Offset(rimStroke / 2f, rimStroke / 2f),
                    size = Size(size.width - rimStroke, size.height - rimStroke),
                    cornerRadius = CornerRadius(tileRadiusPx - rimStroke / 2f, tileRadiusPx - rimStroke / 2f),
                    style = Stroke(width = rimStroke),
                )
            }
        }

        Text(
            text = appearance.title,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = labelColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun DrawScope.drawAppearanceGridSurface(dark: Boolean) {
    val surface = if (dark) Color.Black else Color.White
    val ink = if (dark) Color.White else Color.Black
    val outerColor = ink.copy(alpha = if (dark) 0.18f else 0.11f)

    drawRect(color = surface)

    val cellPx = SWATCH_CELL_SIZE.toPx()
    val gapPx = SWATCH_CELL_GAP.toPx()
    val radiusPx = SWATCH_CELL_RADIUS.toPx()
    val gridSide = cellPx * 3f + gapPx * 2f
    val originX = (size.width - gridSide) / 2f
    val originY = (size.height - gridSide) / 2f

    for (row in 0 until 3) {
        for (column in 0 until 3) {
            val isCenter = row == 1 && column == 1
            val x = originX + column * (cellPx + gapPx)
            val y = originY + row * (cellPx + gapPx)
            drawRoundRect(
                color = if (isCenter) ink else outerColor,
                topLeft = Offset(x, y),
                size = Size(cellPx, cellPx),
                cornerRadius = CornerRadius(radiusPx, radiusPx),
            )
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
    /** Holds the icon light or dark (Paper, Goth); null follows the app. */
    dark: Boolean? = null,
    /** Overrides the surface, `f`, and grid when an icon fixes its own palette (Paper, Goth). */
    surface: Color? = null,
    ink: Color? = null,
    gridInk: Color? = null,
    gridAlpha: Float? = null,
) {
    val dark = dark ?: (MaterialTheme.colorScheme.background.luminance() < 0.5f)
    val borderColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
    val shape = RoundedCornerShape(percent = 22)

    Canvas(
        modifier = modifier
            .clip(shape)
            .border(0.5.dp, borderColor, shape),
    ) {
        val scale = minOf(size.width, size.height) / 1024f
        val ground = surface ?: if (dark) Color.Black else Color.White
        val cellColor = (gridInk ?: if (dark) Color.White else Color.Black).copy(
            alpha = gridAlpha ?: if (dark) 0.16f else 0.09f,
        )
        val inkColor = ink ?: when (theme) {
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
