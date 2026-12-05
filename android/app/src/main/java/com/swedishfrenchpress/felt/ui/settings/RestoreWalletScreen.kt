package com.swedishfrenchpress.felt.ui.settings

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
import com.swedishfrenchpress.felt.Core.MnemonicInput
import com.swedishfrenchpress.felt.Core.WalletManager
import com.swedishfrenchpress.felt.ui.components.ActionConfirmationSheet
import com.swedishfrenchpress.felt.ui.components.ToolbarIcon
import com.swedishfrenchpress.felt.ui.restore.RestoreScanStep
import com.swedishfrenchpress.felt.ui.restore.RestoreSeedStep
import com.swedishfrenchpress.felt.ui.restore.restoreSeedInstallErrorMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class InAppRestoreStep { Seed, Scan }

/**
 * In-app restore (iOS `RestoreWalletView`): the seed phrase, then the scan.
 * A back arrow on the seed step; the scan is forward-only.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RestoreWalletScreen(
    walletManager: WalletManager,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf(InAppRestoreStep.Seed) }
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

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Restore", style = MaterialTheme.typography.titleMedium) },
                navigationIcon = {
                    // Forward-only on the scan: the wallet is already replaced.
                    if (step == InAppRestoreStep.Seed) {
                        IconButton(onClick = onClose, enabled = !restoring) {
                            ToolbarIcon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                        }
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
                    onFound = {
                        scope.launch {
                            try {
                                walletManager.completeRestore()
                                onClose()
                            } catch (t: Throwable) {
                                if (t is CancellationException) throw t
                                walletManager.reportRestoreCompletionFailure()
                            }
                        }
                    },
                )
            }
        }
    }

    pendingReplacement?.let { normalized ->
        ActionConfirmationSheet(
            title = "Replace this wallet?",
            message = "Restoring puts another wallet in this one's place. Make sure you have backed up " +
                "this wallet's seed phrase before continuing. This cannot be undone.",
            actionLabel = "Replace",
            destructive = true,
            onConfirm = {
                pendingReplacement = null
                install(normalized)
            },
            onDismiss = { pendingReplacement = null },
        )
    }
}
