package com.swedishfrenchpress.felt.ui.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.semantics
import com.swedishfrenchpress.felt.ui.theme.CashuTheme

/** Uppercase, letter-spaced overline used for section group headers: the
 *  iPhone's, 20 from the edge, 16 above and 14 below (iOS `sectionHeader`).
 *
 *  [contentPadding] exists for hosts that already own their horizontal gutter and
 *  vertical rhythm; leave it defaulted everywhere else. */
@Composable
fun SectionHeader(
    text: String,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(
        start = CashuTheme.spacing.loose,
        end = CashuTheme.spacing.loose,
        top = CashuTheme.spacing.comfortable,
        bottom = 14.dp,
    ),
) {
    Text(
        text = text.uppercase(),
        style = CashuTheme.type.overline,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
            .semantics { heading() }
            .padding(contentPadding),
    )
}
