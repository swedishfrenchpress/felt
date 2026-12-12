package com.swedishfrenchpress.felt.ui.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.swedishfrenchpress.felt.ui.theme.FeltTheme

/**
 * Quiet explanatory prose under a settings section (iOS `SettingsSectionFooter`).
 * The single home for this treatment — settings screens previously carried three
 * near-identical copies with drifting vertical padding.
 */
@Composable
fun SettingsFooterText(
    text: String,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(
        start = FeltTheme.spacing.comfortable,
        end = FeltTheme.spacing.comfortable,
        top = FeltTheme.spacing.snug,
        bottom = FeltTheme.spacing.default,
    ),
) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
            .fillMaxWidth()
            .padding(contentPadding),
    )
}
