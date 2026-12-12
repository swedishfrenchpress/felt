package com.swedishfrenchpress.felt.Core.Notifications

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
import com.swedishfrenchpress.felt.Core.Notifications.PaymentNotificationText.Kind
import com.swedishfrenchpress.felt.Core.Notifications.PaymentNotificationText.Stage
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.TransactionDisplay
import com.swedishfrenchpress.felt.Models.WalletTransaction
import com.swedishfrenchpress.felt.R
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Tells the person about a payment with one notification (iOS
 * `PaymentNotifier`): when it is on its way, and again, in its place, when it
 * is in a block. "On its way" waits until the person leaves felt, since the
 * screen already says it; it drops in from the top as they go, and "in a
 * block" replaces it later. A payment sent, a payment coming in, and a move
 * into or out of the vault each have their own words
 * ([PaymentNotificationText]).
 *
 * felt has no server of its own, so nothing is pushed: the wallet asks its
 * own server, as on screen, and while a payment waits felt looks in the
 * background as well ([PaymentWatch]). Safe to call from any thread.
 */
class PaymentNotifier(
    private val settings: SettingsManager,
    private val store: Store,
    /** Puts a notification on the phone. See [systemDelivery]. */
    private val deliver: (Note) -> Unit,
    /** Whether an address is one of the wallet's vaults: a payment to it is a move in. */
    private val isVaultAddress: (String) -> Boolean,
    /** Whether felt is on screen, where the screen says it instead. */
    private val isOnScreen: () -> Boolean = ::processIsOnScreen,
    /** False in deterministic UI tests. */
    private val enabled: Boolean = true,
    /** Removes delivered notifications from the system shade when the wallet is forgotten. */
    private val clearDelivered: () -> Unit = {},
    /** Runs when all waiting payments are forgotten, e.g. to cancel queued background checks. */
    private val onCleared: () -> Unit = {},
) {
    /** A payment waiting for its block. */
    @Serializable
    data class Waiting(
        val kind: Kind,
        val amount: Long,
        val address: String? = null,
        val sinceMillis: Long,
        /** "On its way" has been posted. */
        val told: Boolean = false,
        /** Which network this payment belongs to (null for entries saved before network tagging). */
        val networkId: String? = null,
    )

    /** Where the payments waited on are kept, so a background look still knows them. */
    interface Store {
        fun load(): Map<String, Waiting>
        fun save(waiting: Map<String, Waiting>)
    }

    /** One notification: [tag] is the payment's id, so a later one takes its place. */
    data class Note(val tag: String, val title: String, val body: String, val silent: Boolean)

    private var waiting: Map<String, Waiting> = store.load()
        set(value) {
            field = value
            store.save(value)
        }

    /** A payment waits for its block: worth looking in the background for. */
    val hasWaiting: Boolean
        @Synchronized get() = isEnabled && waiting.isNotEmpty()

    /** Whether notifications are enabled both by runtime policy (false in UI tests) and Settings. */
    val isActive: Boolean
        get() = isEnabled

    /** Off in UI tests, or when the person turned notifications off in Settings. */
    private val isEnabled: Boolean
        get() = enabled && settings.state.value.notificationsEnabled

    private val currentNetworkId: String
        get() = settings.state.value.network.id

    // region On its way

    /** A payment this wallet just sent, once the server has it. A payment to a vault is a move in. */
    @Synchronized
    fun paymentSent(txid: String, amount: Long, address: String, nowMillis: Long = System.currentTimeMillis()) {
        val kind = if (isVaultAddress(address)) Kind.IntoVault else Kind.Sent
        val short = if (kind == Kind.Sent) TransactionDisplay.middleTruncated(address) else null
        startWaiting(txid, Waiting(kind, amount, short, nowMillis, networkId = currentNetworkId))
    }

    /** A move out of the vault, once the server has it. [amount] is what comes back, after the fee. */
    @Synchronized
    fun vaultMoveSent(txid: String, amount: Long, nowMillis: Long = System.currentTimeMillis()) {
        startWaiting(txid, Waiting(Kind.OutOfVault, amount, sinceMillis = nowMillis, networkId = currentNetworkId))
    }

    /** With felt on screen, "on its way" is kept for when the person leaves ([appDidLeave]). */
    private fun startWaiting(txid: String, payment: Waiting) {
        if (!isEnabled || txid in waiting) return
        if (isOnScreen()) {
            waiting = waiting + (txid to payment)
        } else {
            waiting = waiting + (txid to payment.copy(told = true))
            post(txid, payment, Stage.OnItsWay, silent = false)
        }
    }

    /** The person left felt: each payment still waiting, and not yet told, drops in as "on its way". */
    @Synchronized
    fun appDidLeave() {
        if (!isEnabled) return
        val activeNetwork = currentNetworkId
        val untold = waiting.filterValues { !it.told && (it.networkId == null || it.networkId == activeNetwork) }
        if (untold.isEmpty()) return
        waiting = waiting + untold.mapValues { it.value.copy(told = true) }
        untold.forEach { (txid, payment) -> post(txid, payment, Stage.OnItsWay, silent = false) }
    }

    // endregion

    // region After a sync

    /**
     * Tells of a payment found coming in, and of each one waited on that is
     * now in a block. [announcing] is false for the wallet's first look and a
     * restore's history, which are not news.
     */
    @Synchronized
    fun walletDidSync(
        previous: List<WalletTransaction>,
        transactions: List<WalletTransaction>,
        announcing: Boolean,
        isOwnMove: (String) -> Boolean,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        val activeEnabled = isEnabled
        val activeNetwork = currentNetworkId
        if (activeEnabled && announcing) {
            PaymentNotificationText.arrivals(previous, transactions)
                .filter { it.id !in waiting && !isOwnMove(it.id) }
                .forEach { arrival ->
                    val payment = Waiting(Kind.Received, arrival.amount, sinceMillis = nowMillis, networkId = activeNetwork)
                    if (PaymentNotificationText.isInBlock(arrival)) {
                        post(arrival.id, payment, Stage.Done, silent = isOnScreen())
                    } else {
                        startWaiting(arrival.id, payment)
                    }
                }
        }
        if (waiting.isEmpty()) return
        val byId = transactions.associateBy { it.id }
        val remaining = waiting.filter { (txid, payment) ->
            if (payment.networkId != null && payment.networkId != activeNetwork) {
                return@filter nowMillis - payment.sinceMillis <= FORGET_AFTER_MS
            }
            val transaction = byId[txid]
            when {
                transaction != null && PaymentNotificationText.isInBlock(transaction) -> {
                    if (activeEnabled) post(txid, payment, Stage.Done, silent = isOnScreen())
                    false
                }
                // Dropped or replaced, or the wallet itself is gone. A payment
                // just sent can be missing from a sync that raced the send, so
                // it is given a day before it is forgotten.
                transaction == null -> nowMillis - payment.sinceMillis <= FORGET_AFTER_MS
                else -> true
            }
        }
        if (remaining != waiting) waiting = remaining
    }

    /** Forgets every payment waited on, as when the wallet is deleted. */
    @Synchronized
    fun forgetAll() {
        waiting = emptyMap()
        clearDelivered()
        onCleared()
    }

    // endregion

    private fun post(txid: String, payment: Waiting, stage: Stage, silent: Boolean) {
        val current = settings.state.value
        val amount = if (current.hideBalances) null else AmountFormatter().formatWalletSats(payment.amount, current.useBitcoinSymbol)
        val address = PaymentNotificationText.visibleAddress(payment.address, hideBalances = current.hideBalances)
        val text = PaymentNotificationText.text(payment.kind, stage, amount, address)
        deliver(Note(txid, text.title, text.body, silent))
    }

    companion object {
        const val CHANNEL_ID = "payments"

        /** The vault-only channel felt used before; removed on first post. */
        private const val OLD_CHANNEL_ID = "vault-moves"

        private const val NOTIFICATION_ID = 4_202
        private const val FORGET_AFTER_MS = 24 * 60 * 60 * 1000L

        /** Whether felt is on screen, as its process's lifecycle says. */
        fun processIsOnScreen(): Boolean =
            ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

        /** Keeps the payments waited on in the app's own preferences. */
        fun preferencesStore(context: Context): Store = object : Store {
            private val prefs = context.applicationContext.getSharedPreferences("payment-notifications", Context.MODE_PRIVATE)
            private val json = Json { ignoreUnknownKeys = true }
            private val serializer = MapSerializer(String.serializer(), Waiting.serializer())

            override fun load(): Map<String, Waiting> =
                prefs.getString(KEY, null)?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()

            override fun save(waiting: Map<String, Waiting>) {
                prefs.edit().putString(KEY, json.encodeToString(serializer, waiting)).apply()
            }
        }

        private const val KEY = "waiting"
        private const val PERMISSION_ASKED_KEY = "permission_asked"
        private const val PREFS_NAME = "payment-notifications"

        /** Records that felt has presented the Android 13+ notification permission prompt. */
        fun markPermissionRequested(context: Context) {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(PERMISSION_ASKED_KEY, true)
                .apply()
        }

        /** Whether felt has already asked the system for notification permission. */
        fun wasPermissionRequested(context: Context): Boolean =
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(PERMISSION_ASKED_KEY, false)

        /**
         * True when notifications are turned off or denied in Android settings
         * (matching iOS `UNAuthorizationStatus.denied`). On a fresh Android 13+
         * install before felt has ever asked for `POST_NOTIFICATIONS`, this is
         * false (`notDetermined`), so Settings does not falsely claim
         * notifications were turned off in Android settings.
         */
        fun isSystemDenied(context: Context): Boolean {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) return wasPermissionRequested(context)
            }
            if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return true
            return isPaymentsChannelMuted(context)
        }

        private fun isPaymentsChannelMuted(context: Context): Boolean {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return false
            val channel = manager.getNotificationChannel(CHANNEL_ID) ?: return false
            return channel.importance == NotificationManager.IMPORTANCE_NONE
        }

        /** Clears any delivered payment notifications from the system shade. */
        fun systemClear(context: Context): () -> Unit = {
            val app = context.applicationContext
            runCatching { NotificationManagerCompat.from(app).cancelAll() }
        }

        /**
         * Posts on the phone's "Payments" channel, which drops in from the
         * top: tapping it opens felt. One notification per payment, so "in a
         * block" takes the place of "on its way".
         */
        fun systemDelivery(context: Context): (Note) -> Unit = { note -> notify(context.applicationContext, note) }

        private fun notify(context: Context, note: Note) {
            if (!canNotify(context)) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                return
            }
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                manager.deleteNotificationChannel(OLD_CHANNEL_ID)
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "Payments", NotificationManager.IMPORTANCE_HIGH).apply {
                        description = "When a payment is on its way, and when it is in a block."
                    },
                )
            }
            val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { intent ->
                PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            }
            val publicVersion = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle("felt")
                .setContentText("Payment update")
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .build()
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(note.title)
                .setContentText(note.body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(note.body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(publicVersion)
                // With felt open the screen says it: no sound and no drop-in.
                .setSilent(note.silent)
                .setAutoCancel(true)
                .apply { if (open != null) setContentIntent(open) }
                .build()
            runCatching { NotificationManagerCompat.from(context).notify(note.tag, NOTIFICATION_ID, notification) }
        }

        /** Whether felt may post: system settings, channel importance, and from Android 13 the permission. */
        fun canNotify(context: Context): Boolean {
            if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
            if (isPaymentsChannelMuted(context)) return false
            return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        }
    }
}

/**
 * Asks to be allowed to post payment notifications, from Android 13: the
 * first time the person sends or moves bitcoin. Android shows its own
 * prompt, and stops asking once the person has said no.
 */
@Composable
fun rememberPaymentNotificationAsk(): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    return {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            PaymentNotifier.markPermissionRequested(context)
            runCatching { launcher.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
    }
}
