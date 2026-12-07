package com.swedishfrenchpress.felt.ui.components

import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Alignment
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material.icons.automirrored.filled.ArrowBackIos
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.border
import androidx.compose.foundation.background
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
        // The iPhone's large-title bar: its 44 row, and the title under it
        // where iOS sets it.
        collapsedHeight = TabTopBarHeight,
        expandedHeight = 104.dp,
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
 * The way back from a pushed screen, as the iPhone draws it: a chevron in a
 * filled circle, 38 from the screen's edge to its centre. Flat, never glass
 * (DESIGN.md, the No-Chrome Rule). For a top bar's `navigationIcon`.
 */
@Composable
fun BarBackButton(onClick: () -> Unit, enabled: Boolean = true) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.padding(start = 10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .background(if (dark) Color(0xFF1C1C1E) else Color(0xFFF4F4F5), CircleShape)
                .border(0.5.dp, (if (dark) Color.White else Color.Black).copy(alpha = 0.08f), CircleShape),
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
