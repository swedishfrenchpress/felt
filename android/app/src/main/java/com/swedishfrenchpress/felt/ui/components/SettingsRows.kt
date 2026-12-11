package com.swedishfrenchpress.felt.ui.components

import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.swedishfrenchpress.felt.ui.theme.CashuTheme

/**
 * Settings rows, set as the iPhone's are (iOS `SettingsView.settingsRow`):
 * 20 from the edge, 14 above and below, the icon in secondary ink in a 28
 * wide slot, 14 before the title, and a small chevron in tertiary ink.
 * A row that opens a bottom sheet passes `opensSheet = true` and ends in
 * upright three dots instead (DESIGN.md, Settings rows say where a tap goes).
 * Pass `tint = colorScheme.error` for destructive rows.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun NavRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    subtitle: String? = null,
    enabled: Boolean = true,
    loading: Boolean = false,
    tint: Color? = null,
    showChevron: Boolean = true,
    trailingValue: String? = null,
    trailingIcon: ImageVector? = null,
    opensSheet: Boolean = false,
    destructive: Boolean = false,
) {
    val titleColor = tint ?: MaterialTheme.colorScheme.onSurface
    val iconColor = tint ?: MaterialTheme.colorScheme.onSurfaceVariant
    val chevronColor = tint ?: MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = ChevronAlpha)
    val stacksTrailingValue = trailingValue != null && subtitle == null && LocalDensity.current.fontScale >= 1.5f
    SettingsRowShell(
        modifier = modifier
            .clickable(enabled = enabled && !loading, role = Role.Button, onClick = onClick)
            .then(if (destructive) Modifier.semantics { stateDescription = "Destructive action" } else Modifier),
        leadingIcon = leadingIcon,
        iconColor = iconColor,
        title = title,
        titleColor = titleColor,
        subtitle = if (stacksTrailingValue) trailingValue else subtitle,
        subtitleColor = MaterialTheme.colorScheme.onSurfaceVariant,
        subtitleLarge = stacksTrailingValue,
    ) {
        if (loading) {
            LoadingIndicator(modifier = Modifier.size(CashuTheme.spacing.loose))
        } else {
            if (trailingValue != null && !stacksTrailingValue) {
                Text(
                    text = trailingValue,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(CashuTheme.spacing.tight))
            }
            when {
                opensSheet -> Icon(
                    imageVector = Icons.Filled.MoreVert,
                    contentDescription = null,
                    tint = chevronColor,
                    modifier = Modifier.size(ChevronSize),
                )
                trailingIcon != null -> Icon(
                    imageVector = trailingIcon,
                    contentDescription = null,
                    tint = chevronColor,
                    modifier = Modifier.size(ChevronSize),
                )
                showChevron -> Icon(
                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    tint = chevronColor,
                    modifier = Modifier.size(ChevronSize),
                )
            }
        }
    }
}

/** Settings list row with a trailing Switch, the iPhone's row geometry. */
@Composable
fun ToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
) {
    val contentAlpha = if (enabled) 1f else 0.38f
    SettingsRowShell(
        modifier = modifier.toggleable(
            value = checked,
            enabled = enabled,
            role = Role.Switch,
            onValueChange = onCheckedChange,
        ),
        leadingIcon = leadingIcon,
        iconColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = contentAlpha),
        title = title,
        titleColor = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha),
        subtitle = subtitle,
        subtitleColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = contentAlpha),
    ) {
        // The switch's own size, not a 48 touch target: the whole row is the control.
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
            Switch(
                // Taller than the row's line; it hangs into the row's padding,
                // as iOS's toggle does, so the row is no taller than the others.
                modifier = Modifier.layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
                    val line = 20.dp.roundToPx()
                    layout(placeable.width, line) { placeable.place(0, (line - placeable.height) / 2) }
                },
                checked = checked,
                // The iPhone's switch: a filled grey track, a full white
                // thumb, green when on.
                colors = SwitchDefaults.colors(
                    checkedTrackColor = Color(0xFF34C759),
                    checkedThumbColor = Color.White,
                    checkedBorderColor = Color.Transparent,
                    // Dark enough that the white thumb shows without iOS's shadow.
                    uncheckedTrackColor = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) MaterialTheme.colorScheme.surfaceContainerHighest else Color(0xFFD5D5DA),
                    uncheckedThumbColor = Color.White,
                    uncheckedBorderColor = Color.Transparent,
                ),
                thumbContent = {},
                // The whole row is the single switch control. A null callback
                // keeps the visual thumb from becoming a second TalkBack node.
                onCheckedChange = null,
                enabled = enabled,
            )
        }
    }
}

@Composable
private fun SettingsRowShell(
    modifier: Modifier,
    leadingIcon: ImageVector?,
    iconColor: Color,
    title: String,
    titleColor: Color,
    subtitle: String?,
    subtitleColor: Color,
    subtitleLarge: Boolean = false,
    trailing: @Composable () -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = CashuTheme.spacing.loose, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null) {
            Box(Modifier.width(28.dp), contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = iconColor,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge, color = titleColor)
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = if (subtitleLarge) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodySmall,
                    color = subtitleColor,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        Spacer(Modifier.width(CashuTheme.spacing.snug))
        Row(verticalAlignment = Alignment.CenterVertically) { trailing() }
    }
}

private val ChevronSize = 18.dp
private const val ChevronAlpha = 0.6f
