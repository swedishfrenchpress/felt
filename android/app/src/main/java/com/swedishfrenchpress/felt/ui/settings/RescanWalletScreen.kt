package com.swedishfrenchpress.felt.ui.settings

import com.swedishfrenchpress.felt.ui.components.BarTitle
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.Vault.VaultManager
import com.swedishfrenchpress.felt.Core.Wallet.userFacingWalletMessage
import com.swedishfrenchpress.felt.Core.WalletHaptic
import com.swedishfrenchpress.felt.Core.WalletManager
import com.swedishfrenchpress.felt.Core.rememberWalletHaptics
import com.swedishfrenchpress.felt.ui.components.BarBackButton
import com.swedishfrenchpress.felt.ui.components.TabTopBarHeight
import com.swedishfrenchpress.felt.ui.restore.WalletScanPhase
import com.swedishfrenchpress.felt.ui.restore.WalletScanStep
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import com.swedishfrenchpress.felt.ui.theme.FeltTheme
import kotlinx.coroutines.CancellationException

/** Rescan wallet, in words. */
internal object RescanCopy {
    const val RowTitle = "Rescan wallet"
    const val RowSubtitle = "Look again for bitcoin sent to any of this wallet's addresses."
    const val DoneTitle = "Rescan complete"

    fun doneSubhead(balance: Long): String =
        if (balance == 0L) "No bitcoin found for this seed phrase." else "Your balance is up to date."
}

/**
 * Settings, Backup & Restore, Rescan wallet (iOS `RescanWalletView`): looks
 * for the wallet's bitcoin from scratch, as a restore does, without asking
 * for the words again. It finds what a sync cannot see, a payment to an
 * address another copy of this wallet handed out. The search starts as the
 * page opens, and leaving the page does not stop it. It ends on the balance,
 * or on Try Again when the server cannot be reached.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RescanWalletScreen(
    walletManager: WalletManager,
    settingsManager: SettingsManager,
    onClose: () -> Unit,
    vaultManager: VaultManager? = null,
) {
    val settings by settingsManager.state.collectAsState()
    val walletState by walletManager.state.collectAsState()
    val haptics = rememberWalletHaptics()
    // Counts the tries; Try Again starts another.
    var attempt by remember { mutableIntStateOf(0) }
    var phase by remember { mutableStateOf<WalletScanPhase>(WalletScanPhase.Scanning) }
    var vaultBalance by remember { mutableLongStateOf(0L) }
    LaunchedEffect(attempt) {
        phase = WalletScanPhase.Scanning
        vaultBalance = 0L
        phase = try {
            walletManager.rescanWallet()
            vaultBalance = vaultManager?.refreshForRestore() ?: 0L
            haptics.perform(WalletHaptic.Success)
            WalletScanPhase.Done
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            WalletScanPhase.Failed(error.userFacingWalletMessage)
        }
    }

    Scaffold(
        modifier = Modifier.testTag(UiTestTags.RescanScreen),
        topBar = {
            CenterAlignedTopAppBar(
                expandedHeight = TabTopBarHeight,
                title = { BarTitle("Rescan") },
                navigationIcon = { BarBackButton(onClick = onClose) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            val totalBalance = walletState.balance + vaultBalance
            WalletScanStep(
                phase = phase,
                doneTitle = RescanCopy.DoneTitle,
                doneSubhead = RescanCopy.doneSubhead(totalBalance),
                balance = totalBalance,
                useBitcoinSymbol = settings.useBitcoinSymbol,
                onRetry = { attempt += 1 },
                onDone = onClose,
            )
        }
    }
}
