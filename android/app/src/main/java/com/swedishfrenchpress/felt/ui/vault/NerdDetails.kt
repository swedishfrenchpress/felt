package com.swedishfrenchpress.felt.ui.vault

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.ui.blocks.foundColor
import com.swedishfrenchpress.felt.ui.blocks.rememberBlockTones
import com.swedishfrenchpress.felt.ui.components.rememberPressScale
import com.swedishfrenchpress.felt.Core.AppTheme
import com.swedishfrenchpress.felt.ui.theme.CashuMotion
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.quietSpec
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import kotlinx.coroutines.launch

const val VAULT_NERD_SWITCH_TAG = "vault-nerd-switch"

/** The vault screens' own settings, kept across launches: the nerd switch and the vault on show. */
internal const val VAULT_PREFS = "felt.vault"
private const val NERD_KEY = "vault.nerdMode"

/**
 * The vault screen's longer explainers, behind one switch: the website's Nerd
 * mode on the phone (iOS `NerdDetails`). Off, the screen keeps only what is
 * needed to use the vault; on, the sections come back under the switch. One
 * setting for both vaults, kept across launches.
 */
@Composable
internal fun NerdDetails(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences(VAULT_PREFS, Context.MODE_PRIVATE) }
    var isOn by remember { mutableStateOf(prefs.getBoolean(NERD_KEY, false)) }
    // Both vaults' switches follow the one setting.
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { p, key ->
            if (key == NERD_KEY) isOn = p.getBoolean(NERD_KEY, false)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val reduceMotion = rememberReducedMotion()
    val rise = with(LocalDensity.current) { 8.dp.roundToPx() }
    val spec = CashuMotion.DisclosureMs

    Column(modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            NerdSwitch(isOn = isOn, onChange = { on ->
                isOn = on
                prefs.edit().putBoolean(NERD_KEY, on).apply()
            })
        }
        AnimatedVisibility(
            visible = isOn,
            enter = if (reduceMotion) {
                fadeIn(CashuMotion.reducedFade())
            } else {
                fadeIn(tween(spec, easing = CashuMotion.StrongEaseOut)) +
                    slideInVertically(tween(spec, easing = CashuMotion.StrongEaseOut)) { rise } +
                    expandVertically(tween(spec, easing = CashuMotion.StrongEaseOut), expandFrom = Alignment.Top)
            },
            exit = if (reduceMotion) {
                fadeOut(CashuMotion.reducedFade())
            } else {
                fadeOut(tween(160, easing = CashuMotion.StrongEaseOut)) +
                    shrinkVertically(tween(spec, easing = CashuMotion.StrongEaseOut), shrinkTowards = Alignment.Top)
            },
        ) {
            Column(Modifier.fillMaxWidth(), content = content)
        }
    }
}

/**
 * The one Details for nerds setting, as a value and a way to change it, for a
 * switch outside [NerdDetails]: the vault search's own (iOS `@AppStorage`).
 * Every switch follows it.
 */
@Composable
internal fun rememberNerdMode(): Pair<Boolean, (Boolean) -> Unit> {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences(VAULT_PREFS, Context.MODE_PRIVATE) }
    var isOn by remember { mutableStateOf(prefs.getBoolean(NERD_KEY, false)) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { p, key ->
            if (key == NERD_KEY) isOn = p.getBoolean(NERD_KEY, false)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return isOn to { on: Boolean ->
        isOn = on
        prefs.edit().putBoolean(NERD_KEY, on).apply()
    }
}

/** Each cell starts its scramble a little apart from the others (ms). */
private val ScrambleDelays = listOf(20, 70, 0, 50, 30, 80, 10, 60, 40)

/**
 * A pill with the vault's nine cells, its words and a small square switch.
 * Turned on, the nine scramble and settle in the found colour.
 */
@Composable
internal fun NerdSwitch(isOn: Boolean, onChange: (Boolean) -> Unit) {
    val theme = CashuTheme.feltTheme
    val tones = rememberBlockTones()
    val found = theme.foundColor(tones)
    val ink = MaterialTheme.colorScheme.onSurface
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val reduceMotion = rememberReducedMotion()
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressScale by rememberPressScale(interaction)

    val alphas = remember { List(9) { Animatable(1f) } }
    var scrambles by remember { mutableIntStateOf(0) }
    LaunchedEffect(scrambles) {
        if (scrambles == 0) return@LaunchedEffect
        alphas.forEachIndexed { index, alpha ->
            launch {
                val start = ScrambleDelays[index]
                alpha.animateTo(1f, keyframes {
                    durationMillis = start + 280
                    1f at start
                    0.15f at start + 10
                    1f at start + 60
                    0.2f at start + 110
                    0.9f at start + 160
                    0.3f at start + 210
                })
            }
        }
    }

    val trackColor by animateColorAsState(
        if (isOn) found else ink.copy(alpha = 0.14f),
        animationSpec = if (reduceMotion) CashuMotion.reducedFade() else quietSpec(),
        label = "nerd-track",
    )
    val knob by animateDpAsState(
        if (isOn) 16.dp else 0.dp,
        animationSpec = if (reduceMotion) CashuMotion.reducedFade() else quietSpec(),
        label = "nerd-knob",
    )

    Row(
        modifier = Modifier
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .clip(CircleShape)
            .background(ink.copy(alpha = if (dark) 0.24f else 0.12f))
            .toggleable(
                value = isOn,
                interactionSource = interaction,
                indication = null,
                role = Role.Switch,
                onValueChange = { on ->
                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    if (on && !reduceMotion) scrambles++
                    onChange(on)
                },
            )
            .heightIn(min = 46.dp)
            .padding(start = 16.dp, end = 10.dp)
            .testTag(VAULT_NERD_SWITCH_TAG),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Canvas(Modifier.size(19.dp)) {
            val cell = 5.dp.toPx()
            val gap = 2.dp.toPx()
            for (index in 0 until 9) {
                val x = (index % 3) * (cell + gap)
                val y = (index / 3) * (cell + gap)
                val base = if (isOn) found else ink.copy(alpha = 0.3f)
                drawRoundRect(
                    color = base.copy(alpha = base.alpha * alphas[index].value),
                    topLeft = Offset(x, y),
                    size = Size(cell, cell),
                    cornerRadius = if (theme == AppTheme.Tulip) CornerRadius(cell / 2) else CornerRadius(cell * 0.28f),
                )
            }
        }
        Text(
            text = "Details for nerds",
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
            color = ink,
        )
        Box(
            Modifier
                .size(width = 42.dp, height = 26.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(trackColor)
                .padding(3.dp),
        ) {
            Box(
                Modifier
                    .offset { IntOffset(knob.roundToPx(), 0) }
                    .size(20.dp)
                    .shadow(if (dark) 0.dp else 1.dp, RoundedCornerShape(6.dp))
                    .background(Color.White, RoundedCornerShape(6.dp)),
            )
        }
    }
}
