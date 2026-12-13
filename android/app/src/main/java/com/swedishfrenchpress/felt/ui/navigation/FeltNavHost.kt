package com.swedishfrenchpress.felt.ui.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import com.swedishfrenchpress.felt.App.AppContainer
import com.swedishfrenchpress.felt.Models.WalletTransaction
import com.swedishfrenchpress.felt.ui.components.animatedBlur
import com.swedishfrenchpress.felt.ui.history.HistoryScreen
import com.swedishfrenchpress.felt.ui.history.TransactionReceiptSheet
import com.swedishfrenchpress.felt.ui.home.HomeArrivalCoordinator
import com.swedishfrenchpress.felt.ui.home.HomeScreen
import com.swedishfrenchpress.felt.ui.receive.ReceiveScreen
import com.swedishfrenchpress.felt.ui.send.SendFlow
import com.swedishfrenchpress.felt.ui.send.SendScreen
import com.swedishfrenchpress.felt.ui.settings.BackupRestoreScreen
import com.swedishfrenchpress.felt.ui.settings.DonateScreen
import com.swedishfrenchpress.felt.ui.settings.LicensesScreen
import com.swedishfrenchpress.felt.ui.settings.RescanWalletScreen
import com.swedishfrenchpress.felt.ui.settings.RestoreWalletScreen
import com.swedishfrenchpress.felt.ui.settings.ServerScreen
import com.swedishfrenchpress.felt.ui.settings.SettingsScreen
import com.swedishfrenchpress.felt.ui.settings.ThemeSettingsScreen
import com.swedishfrenchpress.felt.ui.theme.FeltMotion
import com.swedishfrenchpress.felt.ui.vault.VaultScreen
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion

/**
 * The NavHost: the three tabs, and History, the vault and Settings pushed over
 * the Wallet tab. A transaction's receipt is a bottom sheet over whichever list
 * it was opened from. The sheet for typing an address is hosted by the shell
 * (see `ui.shell.WalletFlowSheetHost`); the one scanner is the Send tab's block.
 */
@Composable
internal fun FeltNavHost(
    navController: NavHostController,
    container: AppContainer,
    contentPadding: PaddingValues,
    sendFlow: SendFlow,
    /** Something covers the Send tab, so its camera rests. */
    sendIsCovered: Boolean,
    /** The Wallet tab's scan button: on to the Send tab, whose block is the scanner. */
    onScan: () -> Unit,
    onEnterAddress: () -> Unit,
    onSendFinished: (showsHistory: Boolean) -> Unit,
    /** Back from a move-in payment on the Send tab returns to the vault. */
    onReturnToVault: () -> Unit,
    /** Move bitcoin in: an ordinary payment to the vault's address, from the Send tab. */
    onMoveIntoVault: (address: String) -> Unit,
    homeArrival: HomeArrivalCoordinator,
    onReceiptSheetChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var receiptTransaction by remember { mutableStateOf<WalletTransaction?>(null) }
    // A receipt sheet over Home holds its arrivals until the sheet is gone.
    val receiptSheetOpen = receiptTransaction != null
    LaunchedEffect(receiptSheetOpen) { onReceiptSheetChanged(receiptSheetOpen) }
    var receiptBackdropVisible by remember { mutableStateOf(false) }
    LaunchedEffect(receiptTransaction) {
        receiptBackdropVisible = receiptTransaction != null
    }
    val reducedMotion = rememberReducedMotion()
    val receiptBackdropBlur = animateDpAsState(
        targetValue = if (receiptBackdropVisible && !reducedMotion) 2.dp else 0.dp,
        animationSpec = tween(
            durationMillis = if (receiptBackdropVisible) 180 else 30,
            easing = LinearOutSlowInEasing,
        ),
        label = "transaction-receipt-backdrop-blur",
    )

    NavHost(
        navController = navController,
        startDestination = Routes.HOME,
        modifier = modifier.animatedBlur(receiptBackdropBlur),
        // Shared-axis X for pushed destinations; opacity-only under Reduce Motion.
        enterTransition = navPushEnter(reducedMotion),
        exitTransition = navPushExit(reducedMotion),
        popEnterTransition = navPopEnter(reducedMotion),
        popExitTransition = navPopExit(reducedMotion),
    ) {
        tabDestinations(
            navController = navController,
            container = container,
            contentPadding = contentPadding,
            sendFlow = sendFlow,
            sendIsCovered = sendIsCovered,
            reducedMotion = reducedMotion,
            onScan = onScan,
            onEnterAddress = onEnterAddress,
            onSendFinished = onSendFinished,
            onReturnToVault = onReturnToVault,
            onOpenTransaction = { transaction -> receiptTransaction = transaction },
            homeArrival = homeArrival,
        )

        // History and Settings are reached from the Wallet tab, not from the
        // bottom bar.
        composable(Routes.HISTORY) {
            HistoryScreen(
                walletManager = container.walletManager,
                settingsManager = container.settingsManager,
                priceService = container.priceService,
                onOpenTransaction = { transaction -> receiptTransaction = transaction },
                onClose = { navController.popBackStack() },
                contentPadding = contentPadding,
                vaultManager = container.vaultManager,
            )
        }
        composable(
            route = Routes.VAULT,
            enterTransition = {
                // Returning from Send (Back or Done on a vault move-in) comes
                // back along the pop axis instead of pushing forward from the right.
                if (initialState.destination.route == Routes.SEND) {
                    navPopEnter(reducedMotion)()
                } else {
                    navPushEnter(reducedMotion)()
                }
            },
        ) {
            VaultScreen(
                walletManager = container.walletManager,
                vaultManager = container.vaultManager,
                settingsManager = container.settingsManager,
                onClose = { navController.popBackStack(Routes.HOME, inclusive = false) },
                onMoveIn = onMoveIntoVault,
                onReceive = { navController.navigateToTab(TopTab.Receive) },
                espressoChecks = container.espressoChecks,
                contentPadding = contentPadding,
            )
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(
                walletManager = container.walletManager,
                settingsManager = container.settingsManager,
                priceService = container.priceService,
                appUpdateManager = container.appUpdateManager,
                onClose = { navController.popBackStack() },
                onOpenTheme = { navController.navigate(Routes.SETTINGS_THEME) },
                onOpenBackupRestore = { navController.navigate(Routes.SETTINGS_BACKUP_RESTORE) },
                appLockManager = container.appLockManager,
                onOpenServer = { navController.navigate(Routes.SETTINGS_SERVER) },
                onOpenLicenses = { navController.navigate(Routes.SETTINGS_LICENSES) },
                onOpenDonate = { navController.navigate(Routes.SETTINGS_DONATE) },
                contentPadding = contentPadding,
                vaultManager = container.vaultManager,
            )
        }

        // Settings sub-screens
        composable(Routes.SETTINGS_THEME) {
            ThemeSettingsScreen(
                settingsManager = container.settingsManager,
                onClose = { navController.popBackStack() },
                contentPadding = contentPadding,
            )
        }
        composable(Routes.SETTINGS_BACKUP_RESTORE) {
            BackupRestoreScreen(
                walletManager = container.walletManager,
                appLockManager = container.appLockManager,
                onClose = { navController.popBackStack() },
                onOpenRestore = { navController.navigate(Routes.SETTINGS_RESTORE) },
                onOpenRescan = { navController.navigate(Routes.SETTINGS_RESCAN) },
                contentPadding = contentPadding,
            )
        }
        composable(Routes.SETTINGS_RESCAN) {
            RescanWalletScreen(
                walletManager = container.walletManager,
                settingsManager = container.settingsManager,
                onClose = { navController.popBackStack() },
            )
        }
        composable(Routes.SETTINGS_RESTORE) {
            RestoreWalletScreen(
                walletManager = container.walletManager,
                settingsManager = container.settingsManager,
                onClose = { navController.popBackStack() },
                vaultManager = container.vaultManager,
                appLockManager = container.appLockManager,
            )
        }
        composable(Routes.SETTINGS_SERVER) {
            ServerScreen(
                walletManager = container.walletManager,
                settingsManager = container.settingsManager,
                onClose = { navController.popBackStack() },
                contentPadding = contentPadding,
            )
        }
        composable(Routes.SETTINGS_LICENSES) {
            LicensesScreen(
                onClose = { navController.popBackStack() },
                contentPadding = contentPadding,
            )
        }
        composable(Routes.SETTINGS_DONATE) {
            DonateScreen(
                onClose = { navController.popBackStack() },
                contentPadding = contentPadding,
            )
        }
    }

    receiptTransaction?.let { transaction ->
        TransactionReceiptSheet(
            transaction = transaction,
            walletManager = container.walletManager,
            settingsManager = container.settingsManager,
            priceService = container.priceService,
            onDismissRequest = { receiptTransaction = null },
            onBackdropVisibilityChanged = { receiptBackdropVisible = it },
            espressoChecks = container.espressoChecks,
            vaultManager = container.vaultManager,
        )
    }
}

private fun NavGraphBuilder.tabDestinations(
    navController: NavHostController,
    container: AppContainer,
    contentPadding: PaddingValues,
    sendFlow: SendFlow,
    sendIsCovered: Boolean,
    reducedMotion: Boolean,
    onScan: () -> Unit,
    onEnterAddress: () -> Unit,
    onSendFinished: (showsHistory: Boolean) -> Unit,
    onReturnToVault: () -> Unit,
    onOpenTransaction: (WalletTransaction) -> Unit,
    homeArrival: HomeArrivalCoordinator,
) {
    composable(
        route = Routes.RECEIVE,
        enterTransition = navTabEnter(reducedMotion),
        exitTransition = navTabExit(reducedMotion),
        popEnterTransition = navTabEnter(reducedMotion),
        popExitTransition = navTabExit(reducedMotion),
    ) {
        ReceiveScreen(
            walletManager = container.walletManager,
            settingsManager = container.settingsManager,
            contentPadding = contentPadding,
            onDone = { navController.navigateToTab(TopTab.Home) },
        )
    }
    composable(
        route = Routes.HOME,
        enterTransition = navTabEnter(reducedMotion),
        exitTransition = navTabExit(reducedMotion),
        popEnterTransition = navTabEnter(reducedMotion),
        popExitTransition = navTabExit(reducedMotion),
    ) {
        HomeScreen(
            walletManager = container.walletManager,
            vaultManager = container.vaultManager,
            settingsManager = container.settingsManager,
            priceService = container.priceService,
            onOpenHistory = { navController.navigate(Routes.HISTORY) { launchSingleTop = true } },
            onOpenTransaction = onOpenTransaction,
            onOpenSettings = { navController.navigate(Routes.SETTINGS) { launchSingleTop = true } },
            onOpenVault = { navController.navigate(Routes.VAULT) { launchSingleTop = true } },
            onScan = onScan,
            contentPadding = contentPadding,
            arrival = homeArrival,
        )
    }
    composable(
        route = Routes.SEND,
        enterTransition = navTabEnter(reducedMotion),
        exitTransition = {
            if (targetState.destination.route == Routes.VAULT) {
                navPopExit(reducedMotion)()
            } else {
                navTabExit(reducedMotion)()
            }
        },
        popEnterTransition = navTabEnter(reducedMotion),
        popExitTransition = {
            if (targetState.destination.route == Routes.VAULT) {
                navPopExit(reducedMotion)()
            } else {
                navTabExit(reducedMotion)()
            }
        },
    ) {
        SendScreen(
            walletManager = container.walletManager,
            vaultManager = container.vaultManager,
            settingsManager = container.settingsManager,
            appLockManager = container.appLockManager,
            priceService = container.priceService,
            flow = sendFlow,
            isCovered = sendIsCovered,
            usesTestCamera = container.runtimePolicy.useDeterministicCameraPermission,
            onEnterAddress = onEnterAddress,
            onFinished = onSendFinished,
            onReturnToVault = onReturnToVault,
            contentPadding = contentPadding,
        )
    }
}

/** Navigate to a top-level tab, popping back to the start destination and saving state. */
fun NavHostController.navigateToTab(tab: TopTab) {
    navigate(tab.route) {
        popUpTo(graph.startDestinationId) {
            saveState = true
        }
        launchSingleTop = true
        restoreState = true
    }
}

// ---------------------------------------------------------------------------
// Motion: Material Shared Axis X (push/pop) + subtle fade-through (tabs).
// Under Reduce Motion, movement and scale drop to a clean opacity fade.
// ---------------------------------------------------------------------------

/** Incoming content travels ~25% of width while fading in after the outgoing fade. */
private fun navPushEnter(reducedMotion: Boolean): AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
    if (reducedMotion) {
        fadeIn(FeltMotion.reducedFade())
    } else {
        slideInHorizontally(
            animationSpec = tween(FeltMotion.SharedAxisDurationMs, easing = FeltMotion.StrongEaseOut),
        ) { it / 4 } + fadeIn(
            tween(
                durationMillis = FeltMotion.SharedAxisInMs,
                delayMillis = FeltMotion.SharedAxisOutMs,
                easing = FeltMotion.StrongEaseOut,
            ),
        )
    }
}

private fun navPushExit(reducedMotion: Boolean): AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
    if (reducedMotion) {
        fadeOut(FeltMotion.reducedFade())
    } else {
        slideOutHorizontally(
            animationSpec = tween(FeltMotion.SharedAxisDurationMs, easing = FeltMotion.StrongEaseOut),
        ) { -it / 4 } + fadeOut(
            tween(durationMillis = FeltMotion.SharedAxisOutMs, easing = FeltMotion.StrongEaseOut),
        )
    }
}

private fun navPopEnter(reducedMotion: Boolean): AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
    if (reducedMotion) {
        fadeIn(FeltMotion.reducedFade())
    } else {
        slideInHorizontally(
            animationSpec = tween(FeltMotion.SharedAxisDurationMs, easing = FeltMotion.StrongEaseOut),
        ) { -it / 4 } + fadeIn(
            tween(
                durationMillis = FeltMotion.SharedAxisInMs,
                delayMillis = FeltMotion.SharedAxisOutMs,
                easing = FeltMotion.StrongEaseOut,
            ),
        )
    }
}

private fun navPopExit(reducedMotion: Boolean): AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
    if (reducedMotion) {
        fadeOut(FeltMotion.reducedFade())
    } else {
        slideOutHorizontally(
            animationSpec = tween(FeltMotion.SharedAxisDurationMs, easing = FeltMotion.StrongEaseOut),
        ) { it / 4 } + fadeOut(
            tween(durationMillis = FeltMotion.SharedAxisOutMs, easing = FeltMotion.StrongEaseOut),
        )
    }
}

/** Subtle fade-through between sibling tabs — soft scale, short stagger. */
private fun navTabEnter(reducedMotion: Boolean): AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
    if (reducedMotion) {
        fadeIn(FeltMotion.reducedFade())
    } else {
        fadeIn(
            tween(
                durationMillis = FeltMotion.TabFadeInMs,
                delayMillis = FeltMotion.TabFadeOutMs,
                easing = FeltMotion.StrongEaseOut,
            ),
        ) + scaleIn(
            initialScale = FeltMotion.TabFadeInitialScale,
            animationSpec = tween(
                durationMillis = FeltMotion.TabFadeInMs,
                delayMillis = FeltMotion.TabFadeOutMs,
                easing = FeltMotion.StrongEaseOut,
            ),
        )
    }
}

private fun navTabExit(reducedMotion: Boolean): AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
    if (reducedMotion) {
        fadeOut(FeltMotion.reducedFade())
    } else {
        fadeOut(
            tween(
                durationMillis = FeltMotion.TabFadeOutMs,
                easing = FeltMotion.StrongEaseOut,
            ),
        )
    }
}
