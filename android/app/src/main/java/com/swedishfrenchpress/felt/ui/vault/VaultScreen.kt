package com.swedishfrenchpress.felt.ui.vault

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.Vault.EspressoChecks
import com.swedishfrenchpress.felt.Core.Vault.VaultManager
import com.swedishfrenchpress.felt.Core.Vault.VaultStatus
import com.swedishfrenchpress.felt.Core.Vault.VaultWay
import com.swedishfrenchpress.felt.Core.Notifications.rememberPaymentNotificationAsk
import com.swedishfrenchpress.felt.Core.WalletManager
import com.swedishfrenchpress.felt.ui.components.openInBrowser
import com.swedishfrenchpress.felt.ui.components.rememberCopyAction
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
    // Release a held move-out finish when this screen is left: a confirmed
    // move resets to the empty vault, and an unconfirmed one advances silently
    // if its block lands while off screen.
    DisposableEffect(vaultManager) {
        onDispose {
            val stage = vaultManager.state.value.status?.stage
            if (stage == VaultStatus.Stage.MovedOut || stage == VaultStatus.Stage.MovingOut) {
                vaultManager.finish()
            }
        }
    }
    val askToNotify = rememberPaymentNotificationAsk()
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

    // While this screen is waiting on the network (bitcoin on its way to the
    // wallet, into the vault or back out of it), look often, as the Receive
    // tab does, so the screen does not sit still for minutes. The search's
    // checkpoint on leaving the app, and the phone kept awake for the search,
    // are the app's (AppContainer.onAppEnteredBackground,
    // KeepAwakeWhileVaultSearches), so neither depends on this screen.
    val waiting by rememberUpdatedState(VaultWay.isWaitingOnTheNetwork(walletState.balance, vault))
    // Only while felt is on screen, as the wallet's own schedule: off screen
    // it schedules nothing (a move on its way has its background look,
    // PaymentWatch). The app's process says, not this screen's activity.
    LaunchedEffect(vaultManager) {
        vaultManager.refresh()
        if (looksUpEspresso) espressoChecks?.lookUp()
        while (true) {
            delay(WAITING_SYNC_MS)
            if (!ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) continue
            if (waiting) walletManager.sync()
            // Espresso's list, only while the vault's spend is in a block and
            // not yet found in it. At most once a minute.
            if (looksUpEspresso) espressoChecks?.lookUp()
        }
    }

    val espressoScope = rememberCoroutineScope()
    val settings by settingsManager.state.collectAsState()
    val context = LocalContext.current
    val copy = rememberCopyAction()
    val status = vault.status
    LaunchedEffect(status?.stage) {
        if (status?.stage == VaultStatus.Stage.MovingOut) {
            vaultManager.holdResultWhileWatching()
        }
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
            // Back to Home: the move is finished with, and the vault left.
            onDone = {
                vaultManager.finish()
                onClose()
            },
            onCopyTransactionId = { copy(it, "Copied transaction ID") },
            onOpenLink = openLink,
            onAskToNotify = { if (walletManager.paymentNotifier?.isActive == true) askToNotify() },
            search = vault.search,
            isPreparingMoveBack = vault.isPreparingMoveBack,
            blocks = walletState.recentBlocks,
            // Espresso's check, from Moving out on, on Bitcoin's main
            // network, in place of the link to their list.
            espressoCheck = espressoState?.let { state ->
                {
                    EspressoCheckSection(
                        state = state,
                        useBitcoinSymbol = settings.useBitcoinSymbol,
                        isLooking = espresso?.isLooking == true,
                        // Watched here: the checks tick in and the card folds by itself.
                        isLive = true,
                        onLookAgain = { espressoScope.launch { espressoChecks?.lookUp(force = true) } },
                    )
                }
            },
            contentPadding = contentPadding,
        )
    } else {
        VaultIntroView(
            way = VaultWay.of(walletState.balance, walletState.transactions, vault),
            publicListUrl = publicListUrl,
            onClose = onClose,
            onMoveIn = { vault.addressForMovingIn(walletState.transactions)?.let(onMoveIn) },
            onReceive = onReceive,
            onOpenLink = openLink,
            useBitcoinSymbol = settings.useBitcoinSymbol,
            requiresDisclaimer = walletState.requiresVaultDisclaimer,
            onAcceptDisclaimer = walletManager::acceptVaultDisclaimer,
            contentPadding = contentPadding,
        )
    }
}
