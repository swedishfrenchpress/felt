package com.swedishfrenchpress.felt.ui.components

import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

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
    LargeFlexibleTopAppBar(
        title = { Text(title, fontWeight = FontWeight.Bold) },
        modifier = modifier,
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
 * The height of a tab's top bar: Material's small top app bar. The Wallet
 * tab's bar is its own row of two corner buttons and takes the same height,
 * so what sits under the bar starts at the same place on every tab.
 */
val TabTopBarHeight = TopAppBarDefaults.TopAppBarExpandedHeight

/**
 * Extra room after a tab's trailing top-bar action. A Material top bar sets
 * its actions 4dp from the edge; the Wallet tab's own corner buttons sit at
 * the 16dp gutter. With this, Scan on the Send tab is where Scan on the
 * Wallet tab is, and switching tabs does not move it.
 */
val TabBarActionInset = 12.dp
