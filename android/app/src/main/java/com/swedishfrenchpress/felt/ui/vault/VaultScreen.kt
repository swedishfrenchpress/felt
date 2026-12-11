package com.swedishfrenchpress.felt.ui.vault

import android.content.Context
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import com.swedishfrenchpress.felt.Core.Vault.rememberVaultNotificationAsk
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
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.Vault.EspressoChecks
import com.swedishfrenchpress.felt.Core.Vault.VaultManager
import com.swedishfrenchpress.felt.Core.Vault.VaultStatus
import com.swedishfrenchpress.felt.Core.Vault.VaultWay
import com.swedishfrenchpress.felt.Core.WalletManager
import com.swedishfrenchpress.felt.Models.WalletTransaction
import com.swedishfrenchpress.felt.ui.components.openInBrowser
import com.swedishfrenchpress.felt.ui.components.rememberCopyAction
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultController
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultSnapshot
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultState
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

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
    /** The Liquid SHRINCS vault, offered beside this one: on Liquid mainnet for a wallet on Bitcoin, on Liquid Testnet otherwise. */
    shrincsVault: ShrincsVaultController? = null,
    contentPadding: PaddingValues = PaddingValues(),
) {
    val shrincs = shrincsVault?.snapshot?.collectAsState()?.value
    // Which vault is shown: the one shown last, kept across launches, and
    // the Liquid one while it is in use and the Bitcoin one is empty.
    val (rail, setRail) = rememberVaultRail(
        prefersShrincs = { vaultManager.state.value.status == null && shrincs?.state?.let(::shrincsInUse) == true },
    )
    // On every network: a Bitcoin wallet's Liquid vault is on Liquid mainnet.
    val offersShrincs = shrincsVault != null && shrincs != null
    val picker: (@Composable () -> Unit)? = if (offersShrincs) {
        { VaultRailPicker(rail = rail, onPick = setRail) }
    } else {
        null
    }
    // A finished move resets once the vault's screen is left: there is no
    // Done to tap, and the vault never sits on an old move.
    DisposableEffect(vaultManager) {
        onDispose {
            if (vaultManager.state.value.status?.stage == VaultStatus.Stage.MovedOut) vaultManager.finish()
        }
    }
    val askToNotify = rememberVaultNotificationAsk()
    val walletState by walletManager.state.collectAsState()
    if (offersShrincs && rail == VaultRail.Shrincs && shrincsVault != null && shrincs != null) {
        ShrincsVaultRoute(
            controller = shrincsVault,
            vault = shrincs,
            way = shrincsWay(shrincs, walletState.balance, walletState.transactions),
            settingsManager = settingsManager,
            onClose = onClose,
            onMoveIn = onMoveIn,
            onReceive = onReceive,
            picker = picker,
            contentPadding = contentPadding,
        )
        return
    }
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
            // Back to Home: the move is finished with, and the vault left.
            onDone = {
                vaultManager.finish()
                onClose()
            },
            onCopyTransactionId = { copy(it, "Copied transaction ID") },
            onOpenLink = openLink,
            onAskToNotify = askToNotify,
            search = vault.search,
            isPreparingMoveBack = vault.isPreparingMoveBack,
            blocks = walletState.recentBlocks,
            topAccessory = picker,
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
            selectedLevel = vault.selectedLevel,
            onSelectLevel = vaultManager::selectLevel,
            useBitcoinSymbol = settings.useBitcoinSymbol,
            contentPadding = contentPadding,
            topAccessory = picker,
        )
    }
}

/** The two vaults (iOS `VaultScreen.Rail`). */
enum class VaultRail(val label: String) {
    Pqsb("Bitcoin PQSB"),
    Shrincs("Liquid SHRINCS"),
}

const val VAULT_RAIL_PICKER_TAG = "vault-rail-picker"

private const val RAIL_KEY = "vault.selectedRail"

/**
 * The vault on show, kept across launches (iOS `vault.selectedRail`). When
 * [prefersShrincs] says so as the screen opens, the Liquid vault is shown
 * and kept instead.
 */
@Composable
private fun rememberVaultRail(prefersShrincs: () -> Boolean): Pair<VaultRail, (VaultRail) -> Unit> {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences(VAULT_PREFS, Context.MODE_PRIVATE) }
    var rail by remember {
        val stored = VaultRail.entries.firstOrNull { it.name == prefs.getString(RAIL_KEY, null) } ?: VaultRail.Pqsb
        mutableStateOf(stored)
    }
    val pick: (VaultRail) -> Unit = { picked ->
        rail = picked
        prefs.edit().putString(RAIL_KEY, picked.name).apply()
    }
    LaunchedEffect(Unit) { if (prefersShrincs()) pick(VaultRail.Shrincs) }
    return rail to pick
}

private fun shrincsInUse(state: ShrincsVaultState): Boolean = when (state.stage) {
    ShrincsVaultState.Stage.Loading, ShrincsVaultState.Stage.Empty, is ShrincsVaultState.Stage.Confirmed -> false
    else -> true
}

/**
 * What the wallet can do about the empty Liquid vault (iOS `shrincsWay`).
 * On Liquid Testnet the faucet fills it, so moving in is always offered. On
 * mainnet it is filled from the wallet's own bitcoin through SideSwap, so a
 * wallet with less than the minimum receives first, and waits for it to be
 * in a block.
 */
internal fun shrincsWay(vault: ShrincsVaultSnapshot, balanceSats: Long, transactions: List<WalletTransaction>): VaultWay = when {
    !vault.isMainnet -> VaultWay.MoveIn
    balanceSats >= vault.minimumMoveInSats -> VaultWay.MoveIn
    transactions.any { it.isPendingIncoming } -> VaultWay.Waiting(VaultWay.WAITING_NOTE)
    else -> VaultWay.Receive
}

/** The platform's own segmented control, under the bar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VaultRailPicker(rail: VaultRail, onPick: (VaultRail) -> Unit) {
    SingleChoiceSegmentedButtonRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(top = 8.dp, bottom = 4.dp)
            .testTag(VAULT_RAIL_PICKER_TAG),
    ) {
        VaultRail.entries.forEachIndexed { index, item ->
            SegmentedButton(
                selected = rail == item,
                onClick = { onPick(item) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = VaultRail.entries.size),
                icon = {},
                label = { Text(item.label, maxLines = 1) },
                modifier = Modifier.testTag("vault-rail-${item.name.lowercase()}"),
            )
        }
    }
}

/** The Liquid vault, wired to its controller. */
@Composable
private fun ShrincsVaultRoute(
    controller: ShrincsVaultController,
    vault: ShrincsVaultSnapshot,
    way: VaultWay,
    settingsManager: SettingsManager,
    onClose: () -> Unit,
    /** Opens Send on the address that moves bitcoin in: on mainnet, SideSwap's peg-in. */
    onMoveIn: (address: String) -> Unit,
    onReceive: () -> Unit,
    picker: (@Composable () -> Unit)?,
    contentPadding: PaddingValues,
) {
    val settings by settingsManager.state.collectAsState()
    val context = LocalContext.current
    val copy = rememberCopyAction()
    val askToNotify = rememberVaultNotificationAsk()
    // Fresh on the way in. While bitcoin is moving, the vault keeps looking
    // for itself on every screen (ShrincsVaultController.startWatching).
    LaunchedEffect(controller) { controller.refresh() }
    ShrincsVaultView(
        vault = vault,
        useBitcoinSymbol = settings.useBitcoinSymbol,
        onClose = onClose,
        way = way,
        // Mainnet: SideSwap makes a peg-in order, and moving in is an
        // ordinary payment to its address on the Send tab. Testnet: the faucet.
        onMoveIn = { if (vault.isMainnet) controller.moveIn(onMoveIn) else controller.fundFromFaucet() },
        onReceive = onReceive,
        onSign = controller::signAndMoveBack,
        onCancel = controller::cancelSigning,
        // The finish's Back to Home leaves; a confirmed move resets once the screen is left.
        onDone = controller::resetAfterConfirm,
        onBackToHome = onClose,
        onAskToNotify = askToNotify,
        onRefresh = controller::refresh,
        onLookAgain = controller::lookAgain,
        onCopyTransactionId = { copy(it, "Copied transaction ID") },
        onOpenLink = { url -> runCatching { context.openInBrowser(url) } },
        onCopy = copy,
        topAccessory = picker,
        contentPadding = contentPadding,
    )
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
