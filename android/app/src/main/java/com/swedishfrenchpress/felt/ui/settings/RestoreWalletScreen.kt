package com.swedishfrenchpress.felt.ui.settings

import com.swedishfrenchpress.felt.ui.components.BarTitle
import com.swedishfrenchpress.felt.ui.theme.FeltTheme
import com.swedishfrenchpress.felt.ui.components.BarBackButton
import com.swedishfrenchpress.felt.ui.components.TabTopBarHeight
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.activity.compose.BackHandler
import com.swedishfrenchpress.felt.Core.SettingsManager
import androidx.compose.runtime.collectAsState
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.swedishfrenchpress.felt.Core.AppLockManager
import com.swedishfrenchpress.felt.Core.MnemonicInput
import com.swedishfrenchpress.felt.Core.Vault.VaultManager
import com.swedishfrenchpress.felt.Core.WalletManager
import com.swedishfrenchpress.felt.ui.components.ActionConfirmationSheet
import com.swedishfrenchpress.felt.ui.components.ToolbarIcon
import com.swedishfrenchpress.felt.ui.restore.RestoreScanStep
import com.swedishfrenchpress.felt.ui.restore.RestoreSeedStep
import com.swedishfrenchpress.felt.ui.restore.restoreSeedInstallErrorMessage
import com.swedishfrenchpress.felt.ui.security.SecureWindowEffect
import com.swedishfrenchpress.felt.ui.security.findFragmentActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class InAppRestoreStep { Seed, Scan }

/**
 * In-app restore (iOS `RestoreWalletView`): the seed phrase, then the scan.
 * Going back, by the arrow, the back button or the back gesture, is allowed
 * on the seed step. It is held once the wallet is being replaced: while the
 * seed is being installed, and through the scan, which is forward-only.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RestoreWalletScreen(
    walletManager: WalletManager,
    settingsManager: SettingsManager,
    onClose: () -> Unit,
    vaultManager: VaultManager? = null,
    appLockManager: AppLockManager? = null,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val activity = remember(context) { context.findFragmentActivity() }
    val settings by settingsManager.state.collectAsState()
    var step by remember { mutableStateOf(InAppRestoreStep.Seed) }
    SecureWindowEffect(enabled = step == InAppRestoreStep.Seed)
    var restoring by remember { mutableStateOf(false) }
    var restoreGeneration by remember { mutableStateOf(0L) }
    var seedError by remember { mutableStateOf<String?>(null) }
    var pendingReplacement by remember { mutableStateOf<String?>(null) }

    fun install(normalized: String) {
        if (restoring) return
        val generation = ++restoreGeneration
        scope.launch {
            restoring = true
            seedError = null
            try {
                walletManager.initializeRestoredWallet(normalized)
                if (restoreGeneration == generation) step = InAppRestoreStep.Scan
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                if (restoreGeneration == generation) {
                    seedError = restoreSeedInstallErrorMessage(t)
                }
            } finally {
                if (restoreGeneration == generation) {
                    restoring = false
                }
            }
        }
    }

    // The system's back follows the arrow: where there is none, or it is
    // disabled, back does nothing either. Leaving in the middle would walk
    // away from a wallet that is half replaced.
    BackHandler(enabled = step != InAppRestoreStep.Seed || restoring) {}

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                expandedHeight = TabTopBarHeight,
                title = { BarTitle("Restore") },
                navigationIcon = {
                    // Forward-only on the scan: the wallet is already replaced.
                    if (step == InAppRestoreStep.Seed) {
                        BarBackButton(onClick = onClose, enabled = !restoring)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { padding ->
        AnimatedContent(
            targetState = step,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding(),
            transitionSpec = { fadeIn(tween(280)).togetherWith(fadeOut(tween(280))) },
            label = "restore-wallet-step",
        ) { current ->
            when (current) {
                InAppRestoreStep.Seed -> RestoreSeedStep(
                    restoring = restoring,
                    errorText = seedError,
                    onClearError = { seedError = null },
                    onBack = null,
                    onValidateChecksum = { walletManager.validateMnemonic(it) },
                    onNext = { mnemonic ->
                        val normalized = MnemonicInput.normalize(mnemonic)
                        // Another seed takes this wallet's place for good, so
                        // that is asked first. The same seed only rescans.
                        if (normalized == walletManager.backupMnemonic()) {
                            install(normalized)
                        } else {
                            pendingReplacement = normalized
                        }
                    },
                )

                InAppRestoreStep.Scan -> RestoreScanStep(
                    walletManager = walletManager,
                    useBitcoinSymbol = settings.useBitcoinSymbol,
                    onDone = onClose,
                    vaultManager = vaultManager,
                )
            }
        }
    }

    pendingReplacement?.let { normalized ->
        val hasUnbroadcastSpend = vaultManager?.hasUnbroadcastVaultSpend() == true
        val replaceMessage = buildString {
            append(
                "Restoring puts another wallet in this one's place. Make sure you have backed up " +
                    "this wallet's seed phrase before continuing. This cannot be undone.",
            )
            if (hasUnbroadcastSpend) {
                append(
                    "\n\nThis wallet has a signed vault unlock waiting to be broadcast. " +
                        "Replacing it now will discard that signed unlock.",
                )
            }
        }
        ActionConfirmationSheet(
            title = "Replace this wallet?",
            message = replaceMessage,
            actionLabel = "Replace",
            destructive = true,
            onConfirm = {
                pendingReplacement = null
                if (appLockManager != null) {
                    scope.launch {
                        if (appLockManager.authenticate(activity, "Replace your wallet")) {
                            install(normalized)
                        }
                    }
                } else {
                    install(normalized)
                }
            },
            onDismiss = { pendingReplacement = null },
        )
    }
}
