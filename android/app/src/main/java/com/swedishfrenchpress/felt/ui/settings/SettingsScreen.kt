package com.swedishfrenchpress.felt.ui.settings

import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.ui.components.BarBackButton
import com.swedishfrenchpress.felt.ui.components.TabTopBarHeight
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
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.CurrencyBitcoin
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Lan
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import com.swedishfrenchpress.felt.BuildConfig
import com.swedishfrenchpress.felt.Core.PriceService
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.SettingsState
import com.swedishfrenchpress.felt.Core.WalletManager
import com.swedishfrenchpress.felt.ui.components.ActionConfirmationSheet
import com.swedishfrenchpress.felt.ui.components.NavRow
import com.swedishfrenchpress.felt.ui.components.SectionHeader
import com.swedishfrenchpress.felt.ui.components.ToggleRow
import com.swedishfrenchpress.felt.ui.components.ToolbarIcon
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.testing.UiTestTags

/**
 * Settings root: Display, Backup & Security, Connection, About and Danger,
 * with the version footer.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    walletManager: WalletManager,
    settingsManager: SettingsManager,
    priceService: PriceService,
    onClose: () -> Unit,
    onOpenBackupRestore: () -> Unit,
    onOpenAppLock: () -> Unit,
    onOpenServer: () -> Unit,
    onOpenLicenses: () -> Unit,
    contentPadding: PaddingValues,
) {
    val settings by settingsManager.state.collectAsState()
    val deletion = walletManager.deletionAction
    val deleting by deletion.running.collectAsState()
    val deletionError by deletion.error.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(deletionError) {
        deletionError?.let { message ->
            snackbar.showSnackbar(message)
            deletion.acknowledgeError(message)
        }
    }
    var confirmDelete by remember { mutableStateOf(false) }
    var currencyPickerOpen by remember { mutableStateOf(false) }
    var networkPickerOpen by remember { mutableStateOf(false) }
    var themePickerOpen by remember { mutableStateOf(false) }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        modifier = Modifier
            .testTag(UiTestTags.SettingsScreen)
            .padding(contentPadding)
            // The shell scaffold's padding already carries the status-bar inset;
            // consume it so the nested TopAppBar doesn't apply it a second time.
            .consumeWindowInsets(contentPadding),
        topBar = {
            CenterAlignedTopAppBar(
                expandedHeight = TabTopBarHeight,
                title = { Text("Settings", style = CashuTheme.type.sheetTitle) },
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
            onTheme = { themePickerOpen = true },
            onCurrency = { currencyPickerOpen = true },
            onUseBitcoinSymbol = settingsManager::setUseBitcoinSymbol,
            onOpenBackupRestore = onOpenBackupRestore,
            onOpenAppLock = onOpenAppLock,
            onOpenServer = onOpenServer,
            onNetwork = { networkPickerOpen = true },
            onOpenLicenses = onOpenLicenses,
            onDelete = { if (!deleting) confirmDelete = true },
            modifier = Modifier.padding(padding),
        )
    }

    if (currencyPickerOpen) {
        CurrencyPickerSheet(
            settingsManager = settingsManager,
            priceService = priceService,
            onDismiss = { currencyPickerOpen = false },
        )
    }

    if (themePickerOpen) {
        ThemePickerSheet(
            selected = settings.appearance,
            onSelect = {
                themePickerOpen = false
                settingsManager.setAppearance(it)
            },
            onDismiss = { themePickerOpen = false },
        )
    }

    if (networkPickerOpen) {
        NetworkPickerSheet(
            selected = settings.network,
            onSelect = { network ->
                networkPickerOpen = false
                walletManager.launch { walletManager.setNetwork(network) }
            },
            onDismiss = { networkPickerOpen = false },
        )
    }

    if (confirmDelete) {
        ActionConfirmationSheet(
            title = "Delete wallet?",
            message = "This deletes the wallet from this device. Make sure you have backed up your seed phrase before continuing. This cannot be undone.",
            actionLabel = "Delete",
            destructive = true,
            onConfirm = {
                confirmDelete = false
                deletion.submit()
            },
            onDismiss = { confirmDelete = false },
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
    onTheme: () -> Unit,
    onCurrency: () -> Unit,
    onUseBitcoinSymbol: (Boolean) -> Unit,
    onOpenBackupRestore: () -> Unit,
    onOpenAppLock: () -> Unit,
    onOpenServer: () -> Unit,
    onNetwork: () -> Unit,
    onOpenLicenses: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .then(modifier)
            .testTag(UiTestTags.SettingsList),
        // Generous bottom inset so the footer clears the navigation bar.
        contentPadding = PaddingValues(bottom = CashuTheme.spacing.section + CashuTheme.spacing.snug),
    ) {
        item("display-header") { SectionHeader("Display", contentPadding = SettingsHeaderPadding(top = 25.dp)) }
        item("theme") {
            NavRow(
                title = "Theme",
                leadingIcon = Icons.Outlined.Contrast,
                trailingValue = settings.appearance.title,
                // A chooser that opens in place says so with the
                // up-and-down chevron; the plain chevron promises a page.
                trailingIcon = Icons.Outlined.UnfoldMore,
                onClick = onTheme,
                modifier = Modifier.testTag(UiTestTags.SettingsTheme),
            )
        }
        item("currency") {
            NavRow(
                title = "Currency",
                leadingIcon = Icons.Outlined.Payments,
                trailingValue = if (settings.showFiatBalance) settings.bitcoinPriceCurrency else "Off",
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
                onClick = onOpenAppLock,
            )
        }

        item("network-header") { SectionHeader("Network", contentPadding = SettingsHeaderPadding()) }
        item("server") {
            NavRow(
                title = "Server",
                leadingIcon = Icons.Outlined.Dns,
                trailingValue = if (settings.usesDefaultServer) "Default" else "Custom",
                onClick = onOpenServer,
                modifier = Modifier.testTag(UiTestTags.SettingsServer),
            )
        }
        item("network") {
            NavRow(
                title = "Network",
                leadingIcon = Icons.Outlined.Lan,
                trailingValue = settings.network.displayName,
                trailingIcon = Icons.Outlined.UnfoldMore,
                onClick = onNetwork,
                modifier = Modifier.testTag(UiTestTags.SettingsNetwork),
            )
        }

        item("about-header") { SectionHeader("About", contentPadding = SettingsHeaderPadding()) }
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
            )
        }

        item("footer") {
            Spacer(Modifier.height(CashuTheme.spacing.section))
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
