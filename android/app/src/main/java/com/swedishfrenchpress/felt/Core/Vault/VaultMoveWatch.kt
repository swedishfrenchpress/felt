package com.swedishfrenchpress.felt.Core.Vault

import com.swedishfrenchpress.felt.Core.AppLogger
import com.swedishfrenchpress.felt.Core.WalletManager
import kotlinx.coroutines.CancellationException

/**
 * Looks at the vault while felt is off screen and a move is on its way, so
 * that whoever left a move's finish is told when it lands (iOS
 * `PaymentActivities.registerBackgroundRefresh` and `scheduleRefresh`).
 *
 * felt asks Android for a look when it leaves the screen with a move on its
 * way, and again after each look while one still is. It asks for the look
 * five minutes on, as iOS is asked; Android decides when, from how the phone
 * is used, and runs it only with a network. Each look opens the wallet as
 * the app would, syncs it, reads the vault again, and says what landed
 * through [VaultMoveNotifier], with its words and rules. Nothing about the
 * move goes anywhere new: the wallet asks its own server, as on screen.
 */
class VaultMoveWatch(
    private val wallet: WalletManager,
    private val vault: VaultManager,
    private val notifier: VaultMoveNotifier,
    private val schedule: Schedule,
    /** False in deterministic UI tests, where nothing runs by itself. */
    private val enabled: Boolean = true,
    /** Whether felt is on screen, where the app syncs and its finish says what landed. */
    private val isOnScreen: () -> Boolean = VaultMoveNotifier::processIsOnScreen,
) {
    /** Where the next look is asked for: WorkManager in the app (`VaultMoveWorker`). */
    interface Schedule {
        /** A look a while from now, unless one is asked for already. */
        fun ask()

        /** The next look, a while after the one running now ends. */
        fun askAfterThisOne()

        /** No more looks: nothing is on its way. */
        fun cancel()
    }

    /** felt has left the screen: a look is asked for while a move is on its way, and none otherwise. */
    fun onAppEnteredBackground() {
        if (!enabled) return
        if (hasMoveOnItsWay()) schedule.ask() else schedule.cancel()
    }

    /**
     * One look in the background. Never alongside the app's own: while felt
     * is on screen the app syncs, and its finish says what landed, so the
     * look asks only for the next one. Calls on the wallet never run two at
     * a time in any case. Call on the main thread, where the vault changes.
     */
    suspend fun look() {
        if (!enabled) return
        if (isOnScreen()) {
            if (notifier.hasMoveOnItsWay) schedule.askAfterThisOne()
            return
        }
        try {
            notifier.start()
            // A process started for this look has opened nothing yet. App
            // Lock needs nothing here: the process started locked.
            wallet.initialize()
            // Read before the sync, so that a move landing in it is seen to land.
            vault.refresh()
            notifier.look()
            wallet.sync()
            vault.refresh()
            notifier.look()
        } catch (cancellation: CancellationException) {
            // Android stopped the look: it runs it again itself.
            throw cancellation
        } catch (error: Exception) {
            AppLogger.wallet.error("Background look at the vault failed", error)
        }
        if (hasMoveOnItsWay()) schedule.askAfterThisOne()
    }

    private fun hasMoveOnItsWay(): Boolean {
        val open = wallet.state.value.let { it.isInitialized && !it.needsOnboarding }
        return open && notifier.hasMoveOnItsWay
    }
}
