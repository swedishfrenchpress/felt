package com.swedishfrenchpress.felt.ui.settings

import com.swedishfrenchpress.felt.ui.components.BarTitle
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.components.BarBackButton
import com.swedishfrenchpress.felt.ui.components.TabTopBarHeight
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.swedishfrenchpress.felt.Core.AppLockManager
import com.swedishfrenchpress.felt.Core.WalletManager
import com.swedishfrenchpress.felt.ui.components.NavRow
import com.swedishfrenchpress.felt.ui.components.ToolbarIcon
import com.swedishfrenchpress.felt.ui.testing.UiTestTags

/**
 * Settings, Backup & Restore (iOS BackupSettingsSection): the seed phrase,
 * the restore wizard behind one row, and Rescan wallet, the restore's full
 * scan without the words.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupRestoreScreen(
    walletManager: WalletManager,
    appLockManager: AppLockManager,
    onClose: () -> Unit,
    onOpenRestore: () -> Unit,
    onOpenRescan: () -> Unit,
    contentPadding: PaddingValues = PaddingValues(),
) {
    var showBackupSheet by remember { mutableStateOf(false) }

    Scaffold(
        modifier = Modifier
            .padding(contentPadding)
            .consumeWindowInsets(contentPadding),
        topBar = {
            CenterAlignedTopAppBar(
                expandedHeight = TabTopBarHeight,
                title = { BarTitle("Backup & Restore") },
                navigationIcon = {
                    BarBackButton(onClick = onClose)
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState()),
        ) {
            NavRow(
                title = "Backup seed phrase",
                subtitle = "View and copy your 12 recovery words.",
                leadingIcon = Icons.Outlined.Key,
                onClick = { showBackupSheet = true },
            )
            NavRow(
                title = "Restore",
                subtitle = "Restore a wallet from its 12 recovery words.",
                leadingIcon = Icons.Outlined.Replay,
                onClick = onOpenRestore,
            )
            NavRow(
                title = RescanCopy.RowTitle,
                subtitle = RescanCopy.RowSubtitle,
                leadingIcon = Icons.Outlined.Search,
                onClick = onOpenRescan,
                modifier = Modifier.testTag(UiTestTags.SettingsRescan),
            )
        }
    }

    if (showBackupSheet) {
        BackupSeedSheet(
            walletManager = walletManager,
            appLockManager = appLockManager,
            onDismiss = { showBackupSheet = false },
        )
    }
}
