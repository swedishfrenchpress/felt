package com.swedishfrenchpress.felt.ui.settings

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import com.swedishfrenchpress.felt.ui.components.BarTitle
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.ui.components.BarBackButton
import com.swedishfrenchpress.felt.ui.components.animatedBlur
import com.swedishfrenchpress.felt.ui.components.compactTopBarHeight
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Autorenew
import androidx.compose.material.icons.outlined.CurrencyBitcoin
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Lan
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import com.swedishfrenchpress.felt.BuildConfig
import com.swedishfrenchpress.felt.Core.AppLockManager
import com.swedishfrenchpress.felt.Core.PriceService
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.SettingsState
import com.swedishfrenchpress.felt.Core.Update.AppUpdateManager
import com.swedishfrenchpress.felt.Core.Update.AppUpdatePhase
import com.swedishfrenchpress.felt.Core.Update.UpdateCheckFeedback
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.Vault.VaultManager
import com.swedishfrenchpress.felt.Core.WalletHaptic
import com.swedishfrenchpress.felt.Core.WalletManager
import com.swedishfrenchpress.felt.Core.rememberWalletHaptics
import com.swedishfrenchpress.felt.ui.components.ActionConfirmationSheet
import com.swedishfrenchpress.felt.ui.components.LocalConfirmationToastController
import com.swedishfrenchpress.felt.ui.components.NavRow
import com.swedishfrenchpress.felt.ui.components.SectionHeader
import com.swedishfrenchpress.felt.ui.components.ToggleRow
import com.swedishfrenchpress.felt.ui.security.findFragmentActivity
import com.swedishfrenchpress.felt.ui.theme.FeltMotion
import com.swedishfrenchpress.felt.ui.theme.FeltTheme
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import kotlinx.coroutines.launch

/**
 * Settings root: Display, App, Backup & Security, Network, About and Danger,
 * with the version footer. A row that opens a page ends in a chevron; a row
 * that opens a bottom sheet ends in three dots.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    walletManager: WalletManager,
    settingsManager: SettingsManager,
    priceService: PriceService,
    appUpdateManager: AppUpdateManager,
    onClose: () -> Unit,
    onOpenTheme: () -> Unit,
    onOpenBackupRestore: () -> Unit,
    appLockManager: AppLockManager,
    onOpenServer: () -> Unit,
    onOpenLicenses: () -> Unit,
    onOpenDonate: () -> Unit = {},
    contentPadding: PaddingValues,
    vaultManager: VaultManager? = null,
) {
    val settings by settingsManager.state.collectAsState()
    val context = LocalContext.current
    val activity = remember(context) { context.findFragmentActivity() }
    val scope = rememberCoroutineScope()
    val updateState by appUpdateManager.state.collectAsState()
    val deletion = walletManager.deletionAction
    val deleting by deletion.running.collectAsState()
    val deletionError by deletion.error.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    val toastController = LocalConfirmationToastController.current
    LaunchedEffect(deletionError) {
        deletionError?.let { message ->
            snackbar.showSnackbar(message)
            deletion.acknowledgeError(message)
        }
    }
    LaunchedEffect(appUpdateManager) {
        appUpdateManager.feedback.collect { event ->
            when (event) {
                UpdateCheckFeedback.UpToDate -> toastController?.show("felt is up to date")
                is UpdateCheckFeedback.Failed -> snackbar.showSnackbar(event.message)
            }
        }
    }
    var confirmDelete by remember { mutableStateOf(false) }
    var currencyPickerOpen by remember { mutableStateOf(false) }
    var networkPickerOpen by remember { mutableStateOf(false) }
    // The network just tapped. The check moves to it on the tap, with the
    // haptic, instead of after the wallet has closed and reopened.
    var pendingNetwork by remember { mutableStateOf<BitcoinNetwork?>(null) }
    var appIconSheetOpen by remember { mutableStateOf(false) }
    var notificationsSheetOpen by remember { mutableStateOf(false) }
    var appLockSheetOpen by remember { mutableStateOf(false) }
    var sheetBackdropVisible by remember { mutableStateOf(false) }
    val anySheetOpen = currencyPickerOpen || networkPickerOpen || appIconSheetOpen ||
        notificationsSheetOpen || appLockSheetOpen || confirmDelete
    LaunchedEffect(anySheetOpen) { sheetBackdropVisible = anySheetOpen }
    val reducedMotion = rememberReducedMotion()
    val sheetBackdropBlur = animateDpAsState(
        targetValue = if (sheetBackdropVisible && !reducedMotion) 2.dp else 0.dp,
        animationSpec = tween(
            durationMillis = if (sheetBackdropVisible) 180 else 30,
            easing = FeltMotion.StrongEaseOut,
        ),
        label = "settings-sheet-backdrop-blur",
    )
    // A row that opens a page, a sheet or the delete confirmation answers
    // with the selection tick, as iOS's Settings rows do.
    val haptics = rememberWalletHaptics()
    val ticking: (() -> Unit) -> () -> Unit = { open ->
        {
            haptics.perform(WalletHaptic.Selection)
            open()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        modifier = Modifier
            .testTag(UiTestTags.SettingsScreen)
            .animatedBlur(sheetBackdropBlur)
            .padding(contentPadding)
            // The shell scaffold's padding already carries the status-bar inset;
            // consume it so the nested TopAppBar doesn't apply it a second time.
            .consumeWindowInsets(contentPadding),
        topBar = {
            CenterAlignedTopAppBar(
                expandedHeight = compactTopBarHeight(),
                title = { BarTitle("Settings") },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                navigationIcon = {
                    BarBackButton(onClick = onClose)
                },
            )
        },
    ) { padding ->
        SettingsList(
            settings = settings,
            deleting = deleting,
            checkingForUpdates = updateState.phase is AppUpdatePhase.Checking,
            availableUpdateVersion = updateState.availableUpdate?.versionName,
            onTheme = ticking(onOpenTheme),
            onCurrency = ticking { currencyPickerOpen = true },
            onUseBitcoinSymbol = settingsManager::setUseBitcoinSymbol,
            onOpenBackupRestore = ticking(onOpenBackupRestore),
            onAppIcon = ticking { appIconSheetOpen = true },
            onNotifications = ticking { notificationsSheetOpen = true },
            onAppLock = ticking { appLockSheetOpen = true },
            onOpenServer = ticking(onOpenServer),
            onNetwork = ticking { networkPickerOpen = true },
            onCheckForUpdates = ticking {
                if (updateState.availableUpdate != null) {
                    appUpdateManager.presentAvailableUpdate()
                } else {
                    appUpdateManager.checkNow()
                }
            },
            onAutoUpdateCheckChange = settingsManager::setAutoUpdateCheckEnabled,
            onOpenLicenses = ticking(onOpenLicenses),
            onDelete = ticking { if (!deleting) confirmDelete = true },
            onOpenDonate = ticking(onOpenDonate),
            modifier = Modifier.padding(padding),
        )
    }

    if (currencyPickerOpen) {
        CurrencyPickerSheet(
            settingsManager = settingsManager,
            priceService = priceService,
            onDismiss = { currencyPickerOpen = false },
            onBackdropVisibilityChanged = { sheetBackdropVisible = it },
        )
    }

    if (networkPickerOpen) {
        NetworkPickerSheet(
            networks = settingsManager.availableNetworks,
            selected = pendingNetwork ?: settings.network,
            // The sheet stays open, so the check moving to the network shows.
            onSelect = { network ->
                if (network != (pendingNetwork ?: settings.network)) {
                    haptics.perform(WalletHaptic.Selection)
                    pendingNetwork = network
                    walletManager.launch {
                        try {
                            walletManager.setNetwork(network)
                        } finally {
                            // A later tap owns the check; only the last one clears it.
                            if (pendingNetwork == network) pendingNetwork = null
                        }
                    }
                }
            },
            onDismiss = { networkPickerOpen = false },
            onBackdropVisibilityChanged = { sheetBackdropVisible = it },
        )
    }

    if (appIconSheetOpen) {
        AppIconSheet(
            settingsManager = settingsManager,
            onDismiss = { appIconSheetOpen = false },
            onBackdropVisibilityChanged = { sheetBackdropVisible = it },
        )
    }

    if (notificationsSheetOpen) {
        NotificationsSheet(
            settingsManager = settingsManager,
            onDismiss = { notificationsSheetOpen = false },
            onBackdropVisibilityChanged = { sheetBackdropVisible = it },
        )
    }

    if (appLockSheetOpen) {
        AppLockSheet(
            settingsManager = settingsManager,
            appLockManager = appLockManager,
            onDismiss = { appLockSheetOpen = false },
            onBackdropVisibilityChanged = { sheetBackdropVisible = it },
        )
    }

    if (confirmDelete) {
        val baseDeleteMessage = "This deletes the wallet from this device. Make sure you have backed up your seed phrase before continuing. This cannot be undone."
        val deleteMessage = if (vaultManager?.hasUnbroadcastVaultSpend() == true) {
            baseDeleteMessage + "\n\nYour quantum vault has an unbroadcast spend saved on this device. Deleting the wallet will erase it."
        } else {
            baseDeleteMessage
        }
        ActionConfirmationSheet(
            title = "Delete wallet?",
            message = deleteMessage,
            actionLabel = "Delete",
            destructive = true,
            onConfirm = {
                confirmDelete = false
                scope.launch {
                    if (appLockManager.authenticate(activity, "Delete your wallet")) {
                        deletion.submit()
                    }
                }
            },
            onDismiss = { confirmDelete = false },
            onBackdropVisibilityChanged = { sheetBackdropVisible = it },
        )
    }
}

/**
 * The Settings list itself, without the screen's sheets and state, so it can
 * be drawn on its own (screenshot tests).
 */
@Composable
internal fun SettingsList(
    settings: SettingsState,
    deleting: Boolean,
    checkingForUpdates: Boolean = false,
    availableUpdateVersion: String? = null,
    onTheme: () -> Unit,
    onCurrency: () -> Unit,
    onUseBitcoinSymbol: (Boolean) -> Unit,
    onOpenBackupRestore: () -> Unit,
    onAppIcon: () -> Unit,
    onNotifications: () -> Unit,
    onAppLock: () -> Unit,
    onOpenServer: () -> Unit,
    onNetwork: () -> Unit,
    onCheckForUpdates: () -> Unit = {},
    onAutoUpdateCheckChange: (Boolean) -> Unit = {},
    onOpenLicenses: () -> Unit,
    onDelete: () -> Unit,
    onOpenDonate: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .then(modifier)
            .testTag(UiTestTags.SettingsList),
        // Generous bottom inset so the footer clears the navigation bar.
        contentPadding = PaddingValues(bottom = FeltTheme.spacing.section + FeltTheme.spacing.snug),
    ) {
        item("display-header") { SectionHeader("Display", contentPadding = SettingsHeaderPadding(top = 25.dp)) }
        item("theme") {
            NavRow(
                title = "Theme",
                leadingIcon = Icons.Outlined.Palette,
                trailingValue = settings.theme.title,
                onClick = onTheme,
                modifier = Modifier.testTag(UiTestTags.SettingsTheme),
            )
        }
        item("currency") {
            NavRow(
                title = "Currency",
                leadingIcon = Icons.Outlined.Payments,
                trailingValue = if (settings.showFiatBalance) settings.bitcoinPriceCurrency else "Off",
                opensSheet = true,
                onClick = onCurrency,
            )
        }
        item("btc-symbol") {
            ToggleRow(
                title = "Use ₿ symbol",
                leadingIcon = Icons.Outlined.CurrencyBitcoin,
                checked = settings.useBitcoinSymbol,
                onCheckedChange = onUseBitcoinSymbol,
                modifier = Modifier.testTag(UiTestTags.BitcoinSymbolToggle),
            )
        }

        item("app-header") { SectionHeader("App", contentPadding = SettingsHeaderPadding()) }
        item("app-icon") {
            NavRow(
                title = "App Icon",
                leadingIcon = Icons.Outlined.Apps,
                trailingValue = settings.appIcon.title,
                opensSheet = true,
                onClick = onAppIcon,
                modifier = Modifier.testTag(UiTestTags.SettingsAppIcon),
            )
        }
        item("notifications") {
            NavRow(
                title = "Notifications",
                leadingIcon = Icons.Outlined.Notifications,
                trailingValue = if (settings.notificationsEnabled) "On" else "Off",
                opensSheet = true,
                onClick = onNotifications,
                modifier = Modifier.testTag(UiTestTags.SettingsNotifications),
            )
        }

        item("backup-header") { SectionHeader("Backup & Security", contentPadding = SettingsHeaderPadding()) }
        item("backup-restore") {
            NavRow(
                title = "Backup & Restore",
                leadingIcon = Icons.Outlined.Key,
                onClick = onOpenBackupRestore,
            )
        }
        item("app-lock") {
            NavRow(
                title = "App Lock",
                leadingIcon = Icons.Outlined.Security,
                trailingValue = if (settings.appLockEnabled) "On" else "Off",
                opensSheet = true,
                onClick = onAppLock,
                modifier = Modifier.testTag(UiTestTags.SettingsAppLock),
            )
        }

        item("network-header") { SectionHeader("Network", contentPadding = SettingsHeaderPadding()) }
        // SHRINCSnet has one server, its own, so there is nothing to choose.
        if (settings.network.allowsCustomServer) {
            item("server") {
                NavRow(
                    title = "Server",
                    leadingIcon = Icons.Outlined.Dns,
                    trailingValue = if (settings.usesDefaultServer) "Default" else "Custom",
                    onClick = onOpenServer,
                    modifier = Modifier.testTag(UiTestTags.SettingsServer),
                )
            }
        }
        item("network") {
            NavRow(
                title = "Network",
                leadingIcon = Icons.Outlined.Lan,
                trailingValue = settings.network.displayName,
                opensSheet = true,
                onClick = onNetwork,
                modifier = Modifier.testTag(UiTestTags.SettingsNetwork),
            )
        }

        item("about-header") { SectionHeader("About", contentPadding = SettingsHeaderPadding()) }
        item("check-updates") {
            NavRow(
                title = if (availableUpdateVersion != null) "Update available" else "Check for updates",
                leadingIcon = Icons.Outlined.SystemUpdate,
                loading = checkingForUpdates,
                trailingValue = availableUpdateVersion,
                opensSheet = availableUpdateVersion != null,
                showChevron = false,
                onClick = onCheckForUpdates,
                modifier = Modifier.testTag(UiTestTags.SettingsCheckForUpdates),
            )
        }
        item("auto-updates") {
            ToggleRow(
                title = "Automatic updates",
                leadingIcon = Icons.Outlined.Autorenew,
                checked = settings.autoUpdateCheckEnabled,
                onCheckedChange = onAutoUpdateCheckChange,
                modifier = Modifier.testTag(UiTestTags.SettingsAutoUpdateToggle),
            )
        }
        item("licenses") {
            NavRow(
                title = "Licenses",
                leadingIcon = Icons.Outlined.Description,
                onClick = onOpenLicenses,
            )
        }

        item("danger-header") { SectionHeader("Danger", contentPadding = SettingsHeaderPadding()) }
        item("delete") {
            NavRow(
                title = "Delete Wallet",
                leadingIcon = Icons.Outlined.DeleteOutline,
                onClick = onDelete,
                enabled = !deleting,
                tint = MaterialTheme.colorScheme.error,
                showChevron = false,
                destructive = true,
            )
        }

        item("support-header") { SectionHeader("Support", contentPadding = SettingsHeaderPadding()) }
        item("donate") {
            NavRow(
                title = "Donate",
                leadingIcon = Icons.Outlined.FavoriteBorder,
                onClick = onOpenDonate,
                modifier = Modifier.testTag(UiTestTags.SettingsDonate),
            )
        }

        item("footer") {
            Spacer(Modifier.height(FeltTheme.spacing.section))
            Text(
                text = "felt ${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** iOS's grouped list headers: 20 in, 9 above the first row. */
private fun SettingsHeaderPadding(top: androidx.compose.ui.unit.Dp = 16.dp) =
    androidx.compose.foundation.layout.PaddingValues(start = 20.dp, end = 20.dp, top = top, bottom = 9.dp)
