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
import com.swedishfrenchpress.felt.R
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Tells the person when a vault move they left lands (iOS
 * `VaultMoveNotifier`). A move says "Move complete" as soon as nothing is
 * left for them to do, while the payment still waits for its block.
 *
 * Watches the vault for a move landing: out of the vault into its block, and
 * into the vault. A notification is posted only when felt is not on screen;
 * on screen, the finish says it. While a move is on its way, felt looks in
 * the background as well ([VaultMoveWatch]).
 *
 * Everything here runs on the main thread, where the vault changes.
 */
class VaultMoveNotifier(
    private val vault: VaultManager,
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

    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch { vault.state.collect(::bitcoinVault) }
    }

    /**
     * Holds the vault as it is now against what was last seen, at once rather
     * than when the watch next hears of it: the background look calls it
     * before and after it asks the network.
     */
    fun look() {
        bitcoinVault(vault.state.value)
    }

    /** A move is on its way: worth looking in the background for. */
    val hasMoveOnItsWay: Boolean
        get() = moveOnItsWay(vault.state.value.status?.stage)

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

    private fun post(landing: Landing, id: Int) {
        // On screen, the finish says it; off in Settings, nothing is posted.
        if (isOnScreen() || !settings.state.value.notificationsEnabled) return
        deliver(landing, id)
    }

    /** What a landing says. */
    data class Landing(val title: String, val body: String)

    companion object {
        const val CHANNEL_ID = "vault-moves"

        /**
         * A move is on its way (iOS `hasMoveOnItsWay`): bitcoin moving into
         * or out of the vault.
         */
        fun moveOnItsWay(bitcoin: VaultStatus.Stage?): Boolean =
            bitcoin == VaultStatus.Stage.MovingIn || bitcoin == VaultStatus.Stage.MovingOut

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
