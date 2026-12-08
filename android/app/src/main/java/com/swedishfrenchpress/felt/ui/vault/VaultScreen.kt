package com.swedishfrenchpress.felt.ui.vault

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.Vault.EspressoChecks
import com.swedishfrenchpress.felt.Core.Vault.VaultManager
import com.swedishfrenchpress.felt.Core.Vault.VaultStatus
import com.swedishfrenchpress.felt.Core.Vault.VaultWay
import com.swedishfrenchpress.felt.Core.WalletManager
import com.swedishfrenchpress.felt.ui.components.openInBrowser
import com.swedishfrenchpress.felt.ui.components.rememberCopyAction

/** While the vault's screen waits on the network it looks this often. */
private const val WAITING_SYNC_MS = 20_000L

/**
 * The vault, from the Wallet tab: what to know and the way in while it is
 * empty, and its one screen while it holds bitcoin.
 */
@Composable
fun VaultScreen(
    walletManager: WalletManager,
    vaultManager: VaultManager,
    settingsManager: SettingsManager,
    onClose: () -> Unit,
    /** Moving in is an ordinary payment to the vault's address, on the Send tab. */
    onMoveIn: (address: String) -> Unit,
    onReceive: () -> Unit,
    /** Espresso's list of vault spends, read for the vault once its bitcoin moves back out. */
    espressoChecks: EspressoChecks? = null,
    contentPadding: PaddingValues = PaddingValues(),
) {
    val walletState by walletManager.state.collectAsState()
    val vault by vaultManager.state.collectAsState()
    // What Espresso's list says about the vault, once its bitcoin is moving
    // back out: before that there is nothing of it anyone can check.
    // Bitcoin's main network only.
    val espresso = espressoChecks?.snapshot?.collectAsState()?.value
    val espressoState = vault.status
        ?.takeIf { walletState.network == BitcoinNetwork.Bitcoin }
        ?.takeIf { it.stage == VaultStatus.Stage.MovingOut || it.stage == VaultStatus.Stage.MovedOut }
        ?.spendId
        ?.let { espresso?.state(it) }
    val looksUpEspresso by rememberUpdatedState(espressoState != null)
    val espressoScope = rememberCoroutineScope()
    val settings by settingsManager.state.collectAsState()
    val context = LocalContext.current
    val copy = rememberCopyAction()
    val formatter = remember { AmountFormatter() }
    val sats: (Long) -> String = { formatter.formatWalletSats(it, settings.useBitcoinSymbol) }

    // While this screen is waiting on the network (bitcoin on its way to the
    // wallet, into the vault or back out of it), look often, as the Receive
    // tab does, so the screen does not sit still for minutes.
    val waiting by rememberUpdatedState(VaultWay.isWaitingOnTheNetwork(walletState.balance, vault))
    LaunchedEffect(vaultManager) {
        vaultManager.refresh()
        if (looksUpEspresso) espressoChecks?.lookUp()
        while (true) {
            delay(WAITING_SYNC_MS)
            if (waiting) walletManager.sync()
            // Espresso's list, only while the vault's spend is in a block and
            // not yet found in it. At most once a minute.
            if (looksUpEspresso) espressoChecks?.lookUp()
        }
    }

    val status = vault.status
    // The search stops when the phone sleeps: keep the screen on for it, and
    // pause cleanly on background so the checkpoint is saved.
    val isActivelySearching = status?.stage is VaultStatus.Stage.Opening || vault.search != null
    KeepScreenOn(enabled = isActivelySearching)
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, vaultManager) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                vaultManager.pauseSearch()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Espresso's explorer lists Bitcoin's main network only.
    val publicListUrl = VaultExplainer.publicListUrl(status?.spendId)
        .takeIf { walletState.network == BitcoinNetwork.Bitcoin }
    val openLink: (String) -> Unit = { url -> runCatching { context.openInBrowser(url) } }

    if (status != null) {
        VaultView(
            status = status,
            notice = vault.errorMessage,
            explorerUrl = status.payment?.let { walletState.network.transactionUrl(it.id) },
            publicListUrl = publicListUrl,
            useBitcoinSymbol = settings.useBitcoinSymbol,
            onClose = onClose,
            onMoveOut = vaultManager::moveBack,
            onCancel = vaultManager::cancelSearch,
            onDone = {
                vaultManager.finish()
                onClose()
            },
            onCopyTransactionId = { copy(it, "Copied transaction ID") },
            onOpenLink = openLink,
            search = vault.search,
            blocks = walletState.recentBlocks,
            // Espresso's check, from Moving out on, on Bitcoin's main
            // network, in place of the link to their list.
            espressoCheck = espressoState?.let { state ->
                {
                    EspressoCheckSection(
                        state = state,
                        useBitcoinSymbol = settings.useBitcoinSymbol,
                        isLooking = espresso?.isLooking == true,
                        onLookAgain = { espressoScope.launch { espressoChecks?.lookUp(force = true) } },
                    )
                }
            },
            contentPadding = contentPadding,
        )
    } else {
        VaultIntroView(
            way = VaultWay.of(walletState.balance, walletState.transactions, vault, sats),
            publicListUrl = publicListUrl,
            onClose = onClose,
            onMoveIn = { vault.addressForMovingIn(walletState.transactions)?.let(onMoveIn) },
            onReceive = onReceive,
            onOpenLink = openLink,
            selectedLevel = vault.selectedLevel,
            onSelectLevel = vaultManager::selectLevel,
            selectedKeySource = vault.selectedKeySource,
            onSelectKeySource = vaultManager::selectKeySource,
            onConnectTrezor = { vaultManager.prepareTrezorVault(onMoveIn) },
            showKeyPicker = true,
            contentPadding = contentPadding,
        )
    }

    vault.trezorSheet?.let { sheetState ->
        TrezorVaultSheet(
            state = sheetState,
            // What opening the vault brings back: its amount less the fee of moving it.
            backToWallet = status?.let { sats(it.received) },
            onRetry = vaultManager::retryTrezor,
            onDismiss = vaultManager::dismissTrezorSheet,
        )
    }
}

/** Keeps the phone awake while [enabled], and lets it sleep again after. */
@Composable
private fun KeepScreenOn(enabled: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, enabled) {
        if (enabled) view.keepScreenOn = true
        onDispose { if (enabled) view.keepScreenOn = false }
    }
}
