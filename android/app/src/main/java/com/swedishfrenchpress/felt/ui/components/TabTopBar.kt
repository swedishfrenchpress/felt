package com.swedishfrenchpress.felt.ui.components

import androidx.compose.ui.Alignment
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material.icons.automirrored.filled.ArrowBackIos
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork

/**
 * The shared large-title top bar (History).
 *
 * Screens route through this wrapper so their titles are identical by
 * construction — same big collapsing `LargeFlexibleTopAppBar`, same background,
 * same weight. Titles render **Bold** (a deliberate carve-out from stock M3
 * `Typography()` W400) for cross-platform brand parity with the iOS large title;
 * the explicit `fontWeight` overrides the bar's default in both the expanded and
 * collapsed states while preserving each state's size. The native
 * collapse-on-scroll behavior is kept — a scrolled History still shrinks its
 * title, exactly as iOS does. See DESIGN-ANDROID.md §1.
 *
 * [navigationIcon] defaults to empty. History is pushed from the Wallet tab,
 * so it passes a back arrow. Settings and its pages use a compact native top
 * app bar, matching the iOS navigation hierarchy.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun TabTopBar(
    title: String,
    scrollBehavior: TopAppBarScrollBehavior,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
) {
    val collapsed = scrollBehavior.state.collapsedFraction > 0.5f
    val compactHeight = compactTopBarHeight()
    LargeFlexibleTopAppBar(
        title = { Text(title, fontWeight = FontWeight.Bold) },
        // On Signet the mark sits under the large title, shrinking with the bar as it collapses.
        subtitle = if (LocalWalletNetwork.current == BitcoinNetwork.Signet) {
            { SignetMark(if (collapsed) SignetMarkSize.Subtitle else SignetMarkSize.LargeSubtitle) }
        } else {
            null
        },
        modifier = modifier,
        // The iPhone's large-title bar: its 44 row, and the title under it
        // where iOS sets it.
        collapsedHeight = compactHeight,
        expandedHeight = max(104.dp, compactHeight + 60.dp),
        scrollBehavior = scrollBehavior,
        navigationIcon = navigationIcon,
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.background,
            scrolledContainerColor = MaterialTheme.colorScheme.background,
        ),
        actions = actions,
    )
}

/**
 * Compact top-bar height: 44dp at standard scale, growing on Signet at large
 * text sizes so a 2-line title + Signet subtitle never clips vertically.
 */
@Composable
fun compactTopBarHeight(): Dp {
    val scale = LocalDensity.current.fontScale
    return if (LocalWalletNetwork.current == BitcoinNetwork.Signet && scale > 1.1f) {
        max(TabTopBarHeight, (38f * scale).dp)
    } else {
        TabTopBarHeight
    }
}

/**
 * The height of a top bar: the iPhone's navigation bar, 44. Every screen's
 * bar uses it, the Wallet tab's own row of two corner buttons included, so
 * what sits under the bar starts where it does on the iPhone.
 */
val TabTopBarHeight = 44.dp

/**
 * Extra room after a tab's trailing top-bar action. A Material top bar sets
 * its actions 4dp from the edge; the Wallet tab's own corner buttons sit at
 * the 16dp gutter. With this, Scan on the Send tab is where Scan on the
 * Wallet tab is, and switching tabs does not move it.
 */
val TabBarActionInset = 18.dp

/**
 * The way back from a pushed screen, as the iPhone draws it: a bare chevron
 * on the canvas, no circle behind it, 38 from the screen's edge to its centre
 * (DESIGN.md, the No-Glass Rule). For a top bar's `navigationIcon`.
 */
@Composable
fun BarBackButton(onClick: () -> Unit, enabled: Boolean = true) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.padding(start = 10.dp),
    ) {
        Box(
            modifier = Modifier.size(40.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBackIos,
                contentDescription = "Back",
                tint = MaterialTheme.colorScheme.onSurface,
                // The glyph sits right of its box's middle; nudged back so the chevron is centred.
                modifier = Modifier.size(18.dp).offset(x = 3.dp),
            )
        }
    }
}
