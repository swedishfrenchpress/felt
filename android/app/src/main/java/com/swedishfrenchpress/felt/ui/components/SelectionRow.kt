package com.swedishfrenchpress.felt.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.withMonoDigits

/**
 * A row in a single-choice group: title, optional explanatory line, and a
 * trailing checkmark on the active choice (iOS `keySourceRow`).
 *
 * The row carries `Role.RadioButton` and its own selected state, so assistive
 * technology announces the choice rather than relying on the checkmark glyph —
 * which is invisible to it. Wrap the group in `Modifier.selectableGroup()`.
 */
@Composable
fun SelectionRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    enabled: Boolean = true,
    /**
     * A value at the row's end, before the checkmark (a fee, a balance).
     * Rows that carry one always hold the checkmark's room, so the values
     * line up whichever row is chosen.
     */
    trailingValue: String? = null,
    titleWeight: FontWeight? = null,
    reservesCheckSpace: Boolean = false,
) {
    val contentAlpha = if (enabled) 1f else 0.38f
    Row(
        modifier = modifier
            .fillMaxWidth()
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(
                horizontal = CashuTheme.spacing.comfortable,
                vertical = CashuTheme.spacing.default,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(CashuTheme.spacing.snug),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(CashuTheme.spacing.micro),
        ) {
            Text(
                text = title,
                style = if (titleWeight != null) MaterialTheme.typography.bodyLarge.copy(fontWeight = titleWeight) else MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha),
            )
            if (description != null) {
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = contentAlpha),
                )
            }
        }
        if (trailingValue != null) {
            Text(
                text = trailingValue,
                style = MaterialTheme.typography.bodyLarge.withMonoDigits(),
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha),
                maxLines = 1,
            )
        }
        if (selected || trailingValue != null || reservesCheckSpace) {
            Icon(
                imageVector = Icons.Filled.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = if (selected) contentAlpha else 0f),
                modifier = Modifier.size(CashuTheme.spacing.loose),
            )
        }
    }
}
