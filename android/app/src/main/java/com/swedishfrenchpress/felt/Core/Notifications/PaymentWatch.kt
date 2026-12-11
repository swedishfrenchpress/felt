package com.swedishfrenchpress.felt.Core.Notifications

import com.swedishfrenchpress.felt.Core.AppLogger
import com.swedishfrenchpress.felt.Core.WalletManager
import kotlinx.coroutines.CancellationException

/**
 * Looks for a waiting payment's block while felt is off screen, so the
 * person is told when it lands (iOS `PaymentNotifier.registerBackgroundRefresh`
 * and `scheduleRefresh`).
 *
 * As felt leaves the screen, a payment still waiting drops in as "on its
 * way", and a look is asked for five minutes on, as iOS is asked; Android
 * decides when, from how the phone is used, and runs it only with a network.
 * Each look opens the wallet as the app would and syncs it; the sync tells
 * [PaymentNotifier] what is now in a block. Another look is asked for while a
 * payment still waits. Nothing about the payment goes anywhere new: the
 * wallet asks its own server, as on screen.
 */
class PaymentWatch(
    private val wallet: WalletManager,
    private val notifier: PaymentNotifier,
    private val schedule: Schedule,
    /** False in deterministic UI tests, where nothing runs by itself. */
    private val enabled: Boolean = true,
    /** Whether felt is on screen, where the app syncs by itself. */
    private val isOnScreen: () -> Boolean = PaymentNotifier::processIsOnScreen,
) {
    /** Where the next look is asked for: WorkManager in the app (`PaymentWatchWorker`). */
    interface Schedule {
        /** A look a while from now, unless one is asked for already. */
        fun ask()

        /** The next look, a while after the one running now ends. */
        fun askAfterThisOne()

        /** No more looks: nothing waits. */
        fun cancel()
    }

    /** felt has left the screen: "on its way" drops in, and a look is asked for while a payment waits. */
    fun onAppEnteredBackground() {
        if (!enabled) return
        notifier.appDidLeave()
        if (hasWaiting()) schedule.ask() else schedule.cancel()
    }

    /** Stops any queued background look, as when the wallet is deleted or notifications are cleared. */
    fun cancel() {
        if (!enabled) return
        schedule.cancel()
    }

    /**
     * One look in the background. Never alongside the app's own: while felt
     * is on screen the app syncs, so the look asks only for the next one.
     */
    suspend fun look() {
        if (!enabled) return
        if (isOnScreen()) {
            if (notifier.hasWaiting) schedule.askAfterThisOne()
            return
        }
        try {
            // A process started for this look has opened nothing yet. App
            // Lock needs nothing here: the process started locked.
            wallet.initialize()
            wallet.sync()
        } catch (cancellation: CancellationException) {
            // Android stopped the look: it runs it again itself.
            throw cancellation
        } catch (error: Exception) {
            AppLogger.wallet.error("Background look for a payment's block failed", error)
        }
        if (hasWaiting()) schedule.askAfterThisOne()
    }

    private fun hasWaiting(): Boolean {
        val open = wallet.state.value.let { it.isInitialized && !it.needsOnboarding }
        return open && notifier.hasWaiting
    }
}
