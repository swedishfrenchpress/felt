package com.swedishfrenchpress.felt.ui.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CurrencyBitcoin
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.swedishfrenchpress.felt.App.AppContainer
import com.swedishfrenchpress.felt.ui.components.CanvasDivider
import com.swedishfrenchpress.felt.ui.home.HomeArrivalCoordinator
import com.swedishfrenchpress.felt.ui.send.SendFlowState
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import com.swedishfrenchpress.felt.ui.navigation.CashuNavHost
import com.swedishfrenchpress.felt.ui.navigation.Routes
import com.swedishfrenchpress.felt.ui.navigation.TopTab
import com.swedishfrenchpress.felt.ui.navigation.navigateToTab
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.quietSpec
@Composable
internal fun WalletScaffold(
    container: AppContainer,
    sendFlow: SendFlowState,
    onScan: () -> Unit,
    onSendContinue: () -> Unit,
    onMoveIntoVault: (address: String) -> Unit,
    homeArrival: HomeArrivalCoordinator,
    onReceiptSheetChanged: (Boolean) -> Unit,
    navController: NavHostController = rememberNavController(),
) {
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route
    val selectedTab = Routes.TopTabs.firstOrNull { it.route == currentRoute }
    Scaffold(
        bottomBar = {
            // Slide the bar away on pushed destinations instead of blinking it out.
            AnimatedVisibility(
                visible = selectedTab != null,
                enter = slideInVertically(
                    spring(
                        stiffness = Spring.StiffnessMediumLow,
                        visibilityThreshold = IntOffset.VisibilityThreshold,
                    ),
                ) { it } + fadeIn(quietSpec()),
                exit = slideOutVertically(
                    spring(
                        stiffness = Spring.StiffnessMediumLow,
                        visibilityThreshold = IntOffset.VisibilityThreshold,
                    ),
                ) { it } + fadeOut(quietSpec()),
            ) {
                CashuNavigationBar(
                    selected = selectedTab ?: TopTab.Home,
                    onSelect = { tab ->
                        if (tab != selectedTab) navController.navigateToTab(tab)
                    },
                )
            }
        },
    ) { padding ->
        CashuNavHost(
            navController = navController,
            container = container,
            contentPadding = padding,
            sendFlow = sendFlow,
            onScan = onScan,
            onSendContinue = onSendContinue,
            onMoveIntoVault = onMoveIntoVault,
            homeArrival = homeArrival,
            onReceiptSheetChanged = onReceiptSheetChanged,
        )
    }
}

/**
 * Receive, Wallet, Send: three icon-only tabs. Each icon carries its tab's
 * name as a content description, since the bar shows no text.
 */
@Composable
private fun CashuNavigationBar(
    selected: TopTab,
    onSelect: (TopTab) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    // Unified with the canvas: the bar shares the page background (white/black
    // inverted ink) instead of sitting on a tonal surface band; a full-bleed
    // hairline is the only separation — nearly invisible in dark mode.
    Column {
        CanvasDivider(leadingInset = 0.dp, trailingInset = 0.dp)
        NavigationBar(containerColor = MaterialTheme.colorScheme.background) {
            Routes.TopTabs.forEach { tab ->
                val isSelected = tab == selected
                NavigationBarItem(
                    selected = isSelected,
                    onClick = {
                        if (!isSelected) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSelect(tab)
                    },
                    icon = {
                        Icon(
                            imageVector = tab.icon,
                            contentDescription = tab.label,
                            modifier = Modifier.size(CashuTheme.iconSizes.navigation),
                        )
                    },
                    modifier = Modifier.testTag(UiTestTags.tab(tab.route)),
                )
            }
        }
    }
}

private val TopTab.icon: ImageVector
    get() = when (this) {
        TopTab.Receive -> Icons.Filled.ArrowDownward
        TopTab.Home -> Icons.Filled.CurrencyBitcoin
        TopTab.Send -> Icons.Filled.ArrowUpward
    }
