package com.swedishfrenchpress.felt.ui.screenshots

import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.swedishfrenchpress.felt.ui.components.Artwork
import com.swedishfrenchpress.felt.ui.components.EmptyState
import com.swedishfrenchpress.felt.ui.components.EmptyStateSize
import com.swedishfrenchpress.felt.ui.theme.CashuTheme

// The empty states and the illustration each one carries (PRODUCT.md,
// Artwork). Distinct viewport sizes keep Layoutlib from reusing a cached layer.

/**
 * The four empty states as their screens show them: the Wallet tab and
 * History with no activity yet, a search with no results, and a filter with
 * no matches.
 */
@PreviewTest
@Preview(name = "empty-states", widthDp = 390, heightDp = 960, showBackground = true)
@Preview(name = "empty-states-dark", widthDp = 390, heightDp = 961, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun emptyStatesScreenshot() {
    EmptyStateFrame {
        EmptyState(
            icon = Icons.Outlined.Inbox,
            artwork = Artwork.Ball,
            title = "No Activity Yet",
            supporting = "Your recent payments will show up here.",
            fillHeight = false,
        )
        EmptyState(
            icon = Icons.Outlined.History,
            artwork = Artwork.Hourglass,
            title = "No Activity Yet",
            supporting = "Your first payment will show up here.",
            fillHeight = false,
        )
        EmptyState(
            icon = Icons.Outlined.Search,
            artwork = Artwork.Magnifier,
            title = "No matches",
            fillHeight = false,
        )
        EmptyState(
            icon = Icons.Outlined.Schedule,
            artwork = Artwork.Pot,
            title = "No pending transactions",
            fillHeight = false,
        )
    }
}

/**
 * An illustration at the two smaller sizes, and the glyph a state without an
 * illustration still falls back to.
 */
@PreviewTest
@Preview(name = "empty-state-sizes", widthDp = 390, heightDp = 560, showBackground = true)
@Composable
fun emptyStateSizesScreenshot() {
    EmptyStateFrame {
        EmptyState(
            icon = Icons.Outlined.Inbox,
            artwork = Artwork.Ball,
            title = "No Activity Yet",
            supporting = "Your recent payments will show up here.",
            fillHeight = false,
            size = EmptyStateSize.Section,
        )
        EmptyState(
            icon = Icons.Outlined.Inbox,
            artwork = Artwork.Ball,
            title = "No Activity Yet",
            supporting = "Your recent payments will show up here.",
            fillHeight = false,
            size = EmptyStateSize.Compact,
        )
        EmptyState(
            icon = Icons.Outlined.Inbox,
            title = "No Activity Yet",
            supporting = "Your recent payments will show up here.",
            fillHeight = false,
        )
    }
}

@Composable
private fun EmptyStateFrame(content: @Composable () -> Unit) {
    CashuTheme(darkTheme = isSystemInDarkTheme()) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(32.dp, Alignment.CenterVertically),
            ) {
                content()
            }
        }
    }
}
