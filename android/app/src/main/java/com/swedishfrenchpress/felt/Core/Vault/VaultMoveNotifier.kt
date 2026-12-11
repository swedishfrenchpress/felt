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
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultController
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultState
import com.swedishfrenchpress.felt.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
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
 * posted only when felt is not on screen; on screen, the finish says it. It
 * is posted only while felt's process is alive and still following the move.
 */
class VaultMoveNotifier(
    private val context: Context,
    private val vault: VaultManager,
    private val shrincs: ShrincsVaultController,
    private val settings: SettingsManager,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) {
    private var started = false

    fun start() {
        if (started) return
        started = true
        scope.launch {
            var last: VaultStatus? = null
            vault.state
                .distinctUntilChanged { a, b -> a.status?.stage == b.status?.stage && a.status?.address == b.status?.address }
                .collect { state ->
                    val previous = last
                    last = state.status
                    val current = settings.state.value
                    val formatter = AmountFormatter()
                    bitcoinLanding(previous, state, sats = { formatter.formatWalletSats(it, current.useBitcoinSymbol) }, hideBalances = current.hideBalances)
                        ?.let { post(it, BITCOIN_NOTIFICATION_ID) }
                }
        }
        scope.launch {
            var last: ShrincsVaultState.Stage? = null
            shrincs.snapshot
                .map { it.state }
                .distinctUntilChanged { a, b -> a.stage == b.stage }
                .collect { state ->
                    val previous = last
                    last = state.stage
                    val current = settings.state.value
                    val formatter = AmountFormatter()
                    landing(previous, state, sats = { formatter.formatWalletSats(it, current.useBitcoinSymbol) }, hideBalances = current.hideBalances)
                        ?.let { post(it, LIQUID_NOTIFICATION_ID) }
                }
        }
    }

    private fun post(landing: Landing, id: Int) {
        // On screen, the finish says it.
        if (ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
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

    /** What a landing says. */
    data class Landing(val title: String, val body: String)

    companion object {
        const val CHANNEL_ID = "vault-moves"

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
