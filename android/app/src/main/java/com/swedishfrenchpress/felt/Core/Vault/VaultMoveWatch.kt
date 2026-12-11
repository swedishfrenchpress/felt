package com.swedishfrenchpress.felt.Core.Vault

import com.swedishfrenchpress.felt.Core.AppLogger
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultController
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultState
import com.swedishfrenchpress.felt.Core.WalletManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Looks at the vaults while felt is off screen and a move is on its way, so
 * that whoever left a move's finish is told when it lands (iOS
 * `PaymentActivities.registerBackgroundRefresh` and `scheduleRefresh`).
 *
 * felt asks Android for a look when it leaves the screen with a move on its
 * way, and again after each look while one still is. It asks for the look
 * five minutes on, as iOS is asked; Android decides when, from how the phone
 * is used, and runs it only with a network. Each look opens the wallet as
 * the app would, syncs it, reads both vaults again (an open SideSwap order
 * with the Liquid vault), and says what landed through [VaultMoveNotifier],
 * with its words and rules. Nothing about the move goes anywhere new: the
 * wallet asks its own server, and the Liquid vault Blockstream and SideSwap,
 * as on screen.
 */
class VaultMoveWatch(
    private val wallet: WalletManager,
    private val vault: VaultManager,
    private val shrincs: ShrincsVaultController,
    private val notifier: VaultMoveNotifier,
    private val schedule: Schedule,
    private val memory: Memory,
    /** False in deterministic UI tests, where nothing runs by itself. */
    private val enabled: Boolean = true,
    /** Whether felt is on screen, where the app syncs and its finish says what landed. */
    private val isOnScreen: () -> Boolean = VaultMoveNotifier::processIsOnScreen,
    /** How long a look waits for the Liquid vault to open, in a process started for it. */
    private val liquidOpenTimeoutMillis: Long = LIQUID_OPEN_TIMEOUT_MS,
    /**
     * Called once the look has opened the wallet, before anything else: App
     * Lock locks a wallet opened before any screen showed it, as the app's
     * own opening does.
     */
    private val afterOpening: () -> Unit = {},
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

    /**
     * The phone's storage for the Liquid vault's move on its way, read by a
     * process started later ([VaultMoveNotifier.LiquidMove]).
     */
    interface Memory {
        var liquidMove: String?
    }

    /** felt has left the screen: a look is asked for while a move is on its way, and none otherwise. */
    fun onAppEnteredBackground() {
        if (!enabled) return
        if (keepWhatIsOnItsWay()) schedule.ask() else schedule.cancel()
    }

    /**
     * One look in the background. Never alongside the app's own: while felt
     * is on screen the app syncs, and its finish says what landed, so the
     * look asks only for the next one. Calls on the wallet never run two at
     * a time in any case. Call on the main thread, where the vaults change.
     */
    suspend fun look() {
        if (!enabled) return
        if (isOnScreen()) {
            if (notifier.hasMoveOnItsWay) schedule.askAfterThisOne()
            return
        }
        try {
            notifier.start()
            // In a process started for this look, the Liquid vault opens
            // knowing nothing of the move felt left: what was kept says it.
            // Ignored where the vault has been read already.
            VaultMoveNotifier.LiquidMove.decode(memory.liquidMove)?.let(notifier::resumeLiquid)
            // A process started for this look has opened nothing yet.
            wallet.initialize()
            afterOpening()
            // Read before the sync, so that a move landing in it is seen to land.
            vault.refresh()
            notifier.look()
            wallet.sync()
            vault.refresh()
            // The Liquid vault opens by itself once the wallet has.
            withTimeoutOrNull(liquidOpenTimeoutMillis) {
                shrincs.snapshot.first { it.state.stage != ShrincsVaultState.Stage.Loading }
            }
            // A read the vault began as it opened ends first: what it finds
            // has to be told before this look ends.
            shrincs.refreshAfterAnyUnderWay()
            notifier.look()
        } catch (cancellation: CancellationException) {
            // Android stopped the look: it runs it again itself.
            throw cancellation
        } catch (error: Exception) {
            AppLogger.wallet.error("Background look at the vaults failed", error)
        }
        if (keepWhatIsOnItsWay()) schedule.askAfterThisOne()
    }

    /**
     * Keeps the Liquid vault's move on its way for a later process, and says
     * whether any move is. A move kept before stays while Liquid has not
     * answered about the vault (Blockstream out of reach as a process
     * started for the look opened it), and goes with the wallet.
     */
    private fun keepWhatIsOnItsWay(): Boolean {
        val open = wallet.state.value.let { it.isInitialized && !it.needsOnboarding }
        if (!open) {
            memory.liquidMove = null
            return false
        }
        val liquid = notifier.liquidMoveOnItsWay?.encode()
            ?: memory.liquidMove.takeUnless { shrincs.snapshot.value.isRead }
        memory.liquidMove = liquid
        return notifier.hasMoveOnItsWay || liquid != null
    }

    companion object {
        const val LIQUID_OPEN_TIMEOUT_MS = 60_000L
    }
}
