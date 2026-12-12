package com.swedishfrenchpress.felt.ui.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import com.swedishfrenchpress.felt.ui.send.isDarkCanvas
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CurrencyBitcoin
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import com.swedishfrenchpress.felt.ui.home.HomeArrivalCoordinator
import com.swedishfrenchpress.felt.ui.send.SendFlow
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
    sendFlow: SendFlow,
    sendIsCovered: Boolean,
    onScan: () -> Unit,
    onEnterAddress: () -> Unit,
    onSendFinished: (showsHistory: Boolean) -> Unit,
    onReturnToVault: () -> Unit,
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
            // On every screen, pushed ones too, as the iPhone's tab bar stays;
            // only restoring a wallet and rescanning it take the whole screen
            // (iOS hides it there alone). Slides away rather than blinking out.
            AnimatedVisibility(
                visible = currentRoute != Routes.SETTINGS_RESTORE && currentRoute != Routes.SETTINGS_RESCAN,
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
                        if (selectedTab == null && tab == TopTab.Home) {
                            navController.popBackStack(Routes.HOME, inclusive = false)
                        } else if (tab != selectedTab) {
                            navController.navigateToTab(tab)
                        }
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
            sendIsCovered = sendIsCovered,
            onScan = onScan,
            onEnterAddress = onEnterAddress,
            onSendFinished = onSendFinished,
            onReturnToVault = onReturnToVault,
            onMoveIntoVault = onMoveIntoVault,
            homeArrival = homeArrival,
            onReceiptSheetChanged = onReceiptSheetChanged,
        )
    }
}

/**
 * Receive, Wallet, Send: three icon-only tabs in a capsule floating over the
 * bottom of the screen, as the iPhone's tab bar is (iOS 26 `TabView`): 275 by
 * 63, 21 above the screen's bottom edge, the chosen tab on a grey pill. Drawn
 * flat, a filled capsule with a faint edge and a soft shadow, never glass
 * (DESIGN.md, the No-Chrome Rule). Each icon carries its tab's name as a
 * content description, since the bar shows no text.
 */
@Composable
private fun CashuNavigationBar(
    selected: TopTab,
    onSelect: (TopTab) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val dark = isDarkCanvas()
    val fill = if (dark) Color(0xFF1C1C1E) else Color(0xFFFCFCFC)
    val edge = if (dark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.12f)
    val pill = if (dark) Color.White.copy(alpha = 0.14f) else Color(0xFFE8E8E8)
    // The iPhone's 21 above the bottom edge, or above the system's own
    // navigation where that is taller (three-button navigation).
    val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bottom = maxOf(TabBarBottomGap, navInset)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = bottom),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .size(TabBarWidth, TabBarHeight)
                .shadow(16.dp, CircleShape, ambientColor = Color.Black.copy(alpha = 0.08f), spotColor = Color.Black.copy(alpha = 0.08f))
                .background(fill, CircleShape)
                .border(0.5.dp, edge, CircleShape)
                .padding(TabBarPillInset)
                .selectableGroup(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Routes.TopTabs.forEach { tab ->
                val isSelected = tab == selected
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(if (isSelected) pill else Color.Transparent)
                        .selectable(
                            selected = isSelected,
                            role = Role.Tab,
                            onClick = {
                                if (!isSelected) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelect(tab)
                            },
                        )
                        .testTag(UiTestTags.tab(tab.route)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = tab.label,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(TabIconSize),
                    )
                }
            }
        }
    }
}

private val TabBarWidth = 275.dp
private val TabBarHeight = 63.dp
private val TabBarPillInset = 4.dp
private val TabBarBottomGap = 21.dp
private val TabIconSize = 28.dp

private val TopTab.icon: ImageVector
    get() = when (this) {
        TopTab.Receive -> Icons.Filled.ArrowDownward
        TopTab.Home -> Icons.Filled.CurrencyBitcoin
        TopTab.Send -> Icons.Filled.ArrowUpward
    }
