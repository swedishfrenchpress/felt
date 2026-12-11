package com.swedishfrenchpress.felt.Core.Vault

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.Shrincs.LiquidNetwork
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsPath
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultController
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultSnapshot
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultState
import com.swedishfrenchpress.felt.R
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Tells the person when a vault move they left lands (iOS
 * `VaultMoveNotifier`). A move says "Move complete" as soon as nothing is
 * left for them to do, but the bitcoin can take a block, or SideSwap hours,
 * to arrive.
 *
 * Watches both vaults for a move landing: out of the Bitcoin vault into its
 * block, out of the Liquid vault to the end (Liquid's block on testnet,
 * SideSwap's payout on mainnet), and into either vault. A notification is
 * posted only when felt is not on screen; on screen, the finish says it.
 * While a move is on its way, felt looks in the background as well
 * ([VaultMoveWatch]).
 *
 * Everything here runs on the main thread, where the vaults change.
 */
class VaultMoveNotifier(
    private val vault: VaultManager,
    private val shrincs: ShrincsVaultController,
    private val settings: SettingsManager,
    /** Puts a landing on the phone as the notification [id]. See [systemDelivery]. */
    private val deliver: (landing: Landing, id: Int) -> Unit,
    /** Whether felt is on screen, where the finish says it instead. */
    private val isOnScreen: () -> Boolean = ::processIsOnScreen,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) {
    private val started = AtomicBoolean(false)

    /** The Bitcoin vault as last seen. */
    private var lastBitcoin: VaultStatus? = null

    /** The Liquid vault's stage as last seen. Null before the first look. */
    private var lastLiquid: ShrincsVaultState.Stage? = null

    /**
     * The Liquid vault's move that was on its way when felt last left the
     * screen, for a process started since: the vault keeps no record of its
     * stage, and opens as Loading. Taken once Liquid first answers about the
     * vault, as what came before the stage it gives, if the vault is on
     * [resumedNetwork].
     */
    private var resumedLiquid: ShrincsVaultState.Stage? = null
    private var resumedNetwork: LiquidNetwork? = null

    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch { vault.state.collect(::bitcoinVault) }
        scope.launch { shrincs.snapshot.collect(::liquidVault) }
    }

    /**
     * Holds both vaults as they are now against what was last seen, at
     * once rather than when the watch next hears of them: the background
     * look calls it before and after it asks the network.
     */
    fun look() {
        bitcoinVault(vault.state.value)
        liquidVault(shrincs.snapshot.value)
    }

    /** A move is on its way: worth looking in the background for. */
    val hasMoveOnItsWay: Boolean
        get() = moveOnItsWay(vault.state.value.status?.stage, shrincs.snapshot.value.state.stage)

    /** The Liquid vault's move on its way now, kept for a later process ([resumeLiquid]). */
    val liquidMoveOnItsWay: LiquidMove?
        get() = shrincs.snapshot.value.state
            .takeIf { isOnItsWay(it.stage) }
            ?.let { LiquidMove(it.stage, it.network) }

    /**
     * A process started since felt left the screen: [move] was on its way
     * then. Ignored once Liquid has answered about the vault in this process.
     */
    fun resumeLiquid(move: LiquidMove) {
        if (lastLiquid != null && shrincs.snapshot.value.isRead) return
        resumedLiquid = move.stage
        resumedNetwork = move.network
    }

    private fun bitcoinVault(state: VaultState) {
        val previous = lastBitcoin
        val status = state.status
        if (previous?.stage == status?.stage && previous?.address == status?.address) return
        lastBitcoin = status
        val current = settings.state.value
        val formatter = AmountFormatter()
        bitcoinLanding(previous, state, sats = { formatter.formatWalletSats(it, current.useBitcoinSymbol) }, hideBalances = current.hideBalances)
            ?.let { post(it, BITCOIN_NOTIFICATION_ID) }
    }

    private fun liquidVault(snapshot: ShrincsVaultSnapshot) {
        val state = snapshot.state
        val stage = state.stage
        // A move kept from before this process is what came before the
        // stage Liquid first gives: not the stage the vault opens at, nor the
        // empty one it shows when Blockstream could not be reached.
        val resumed = resumedLiquid?.takeIf { snapshot.isRead && stage != ShrincsVaultState.Stage.Loading }
        if (stage == lastLiquid && resumed == null) return
        var previous = lastLiquid
        if (resumed != null) {
            if (resumedNetwork == state.network) previous = resumed
            forgetResumed()
        }
        lastLiquid = stage
        val current = settings.state.value
        val formatter = AmountFormatter()
        landing(previous, state, sats = { formatter.formatWalletSats(it, current.useBitcoinSymbol) }, hideBalances = current.hideBalances)
            ?.let {
                // Said: a move kept from before has nothing more to say.
                forgetResumed()
                post(it, LIQUID_NOTIFICATION_ID)
            }
    }

    private fun forgetResumed() {
        resumedLiquid = null
        resumedNetwork = null
    }

    private fun post(landing: Landing, id: Int) {
        // On screen, the finish says it.
        if (isOnScreen()) return
        deliver(landing, id)
    }

    /** The Liquid vault's move on its way, as kept between processes. */
    data class LiquidMove(val stage: ShrincsVaultState.Stage, val network: LiquidNetwork) {
        /** One line for the phone's storage. */
        fun encode(): String {
            val kind = when (stage) {
                ShrincsVaultState.Stage.Funding -> "funding"
                is ShrincsVaultState.Stage.Confirming -> when (val path = stage.path) {
                    is ShrincsPath.Stateful -> "confirming:${path.leaf}"
                    ShrincsPath.StatelessFallback -> "confirming:stateless"
                }
                else -> "other"
            }
            return "$kind|${network.name}"
        }

        companion object {
            /** What [encode] wrote, or null for anything else. */
            fun decode(text: String?): LiquidMove? {
                val (kind, networkName) = text?.split('|')?.takeIf { it.size == 2 } ?: return null
                val network = LiquidNetwork.entries.firstOrNull { it.name == networkName } ?: return null
                val stage = when {
                    kind == "funding" -> ShrincsVaultState.Stage.Funding
                    kind == "confirming:stateless" -> ShrincsVaultState.Stage.Confirming(ShrincsPath.StatelessFallback)
                    kind.startsWith("confirming:") ->
                        kind.removePrefix("confirming:").toIntOrNull()
                            ?.let { ShrincsVaultState.Stage.Confirming(ShrincsPath.Stateful(it)) }
                    else -> null
                } ?: return null
                return LiquidMove(stage, network)
            }
        }
    }

    /** What a landing says. */
    data class Landing(val title: String, val body: String)

    companion object {
        const val CHANNEL_ID = "vault-moves"

        /**
         * A move is on its way (iOS `hasMoveOnItsWay`): bitcoin moving into
         * or out of the Bitcoin vault, or into or out of the Liquid vault.
         */
        fun moveOnItsWay(bitcoin: VaultStatus.Stage?, liquid: ShrincsVaultState.Stage): Boolean =
            bitcoin == VaultStatus.Stage.MovingIn || bitcoin == VaultStatus.Stage.MovingOut || isOnItsWay(liquid)

        private fun isOnItsWay(liquid: ShrincsVaultState.Stage): Boolean =
            liquid == ShrincsVaultState.Stage.Funding || liquid is ShrincsVaultState.Stage.Confirming

        /** Whether felt is on screen, as its process's lifecycle says. */
        fun processIsOnScreen(): Boolean =
            ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

        /**
         * Posts a landing as a notification on the phone's "Vault moves"
         * channel, when felt may: tapping it opens felt.
         */
        fun systemDelivery(context: Context): (Landing, Int) -> Unit = { landing, id ->
            notify(context.applicationContext, landing, id)
        }

        private fun notify(context: Context, landing: Landing, id: Int) {
            if (!canNotify(context)) return
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "Vault moves", NotificationManager.IMPORTANCE_DEFAULT).apply {
                        description = "When bitcoin you moved into or out of a vault lands."
                    },
                )
            }
            val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { intent ->
                PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            }
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(landing.title)
                .setContentText(landing.body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(landing.body))
                .setAutoCancel(true)
                .apply { if (open != null) setContentIntent(open) }
                .build()
            runCatching { NotificationManagerCompat.from(context).notify(id, notification) }
        }

        /** One for each vault, so a landing on one never replaces the other's. */
        private const val LIQUID_NOTIFICATION_ID = 4_200
        private const val BITCOIN_NOTIFICATION_ID = 4_201

        /**
         * What to post when the Bitcoin vault moves from [last] to [state],
         * or null when nothing landed. A move out lands when its spend is in
         * a block: the vault shows it moved out, or, used up, has already
         * made way for the next vault. Balances hidden: it says the move
         * landed, not how much.
         */
        fun bitcoinLanding(
            last: VaultStatus?,
            state: VaultState,
            sats: (Long) -> String,
            hideBalances: Boolean,
        ): Landing? {
            last ?: return null
            val now = state.status?.takeIf { it.address == last.address }
            val landing = when {
                last.stage == VaultStatus.Stage.MovingOut && now?.stage == VaultStatus.Stage.MovedOut ->
                    Landing("Back in your wallet", "${sats(now.received)} from the quantum vault is in a block.")
                last.stage == VaultStatus.Stage.MovingOut && now == null && last.address in state.usedAddresses ->
                    Landing("Back in your wallet", "${sats(last.received)} from the quantum vault is in a block.")
                last.stage == VaultStatus.Stage.MovingIn && now?.stage == VaultStatus.Stage.Protected ->
                    Landing("Locked in the vault", "${sats(now.amount)} is behind the quantum vault's lock.")
                else -> null
            } ?: return null
            return if (hideBalances) landing.copy(body = HIDDEN_BODY) else landing
        }

        private const val HIDDEN_BODY = "Your vault move has landed."

        /**
         * What to post when the Liquid vault moves from [last] to [state]'s
         * stage, or null when nothing landed. Balances hidden: it says the
         * move landed, not how much.
         */
        fun landing(
            last: ShrincsVaultState.Stage?,
            state: ShrincsVaultState,
            sats: (Long) -> String,
            hideBalances: Boolean,
        ): Landing? {
            last ?: return null
            val net = state.networkLabel
            val landing = when {
                last is ShrincsVaultState.Stage.Confirming && state.stage is ShrincsVaultState.Stage.Confirmed -> {
                    val payout = state.btcPayoutSats ?: 0
                    if (payout > 0) {
                        Landing("Back in your wallet", "SideSwap sent ${sats(payout)} from the quantum vault to your Bitcoin wallet.")
                    } else {
                        Landing("Back in your wallet", "${sats(state.receivedSats)} from the quantum vault is confirmed on $net.")
                    }
                }
                last == ShrincsVaultState.Stage.Funding && state.stage == ShrincsVaultState.Stage.Protected ->
                    Landing("Locked in the vault", "${sats(state.amountSats)} is held by SHRINCS on $net.")
                else -> null
            } ?: return null
            return if (hideBalances) landing.copy(body = HIDDEN_BODY) else landing
        }

        /** Whether felt may post: the switch in Settings, and from Android 13 the permission. */
        fun canNotify(context: Context): Boolean {
            if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
            return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        }
    }
}

/**
 * Asks to be allowed to post vault notifications, from Android 13: once a
 * move reaches its finish with something still on its way. Android shows its
 * own prompt, and stops asking once the person has said no.
 */
@Composable
fun rememberVaultNotificationAsk(): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    return {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            runCatching { launcher.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
    }
}
