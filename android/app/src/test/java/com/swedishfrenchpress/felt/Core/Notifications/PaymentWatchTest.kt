package com.swedishfrenchpress.felt.Core.Notifications

import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.Bitcoin.FeeSpeed
import com.swedishfrenchpress.felt.Core.Bitcoin.SendAmount
import com.swedishfrenchpress.felt.Core.Bitcoin.SendDraft
import com.swedishfrenchpress.felt.Core.Bitcoin.SendOutcome
import com.swedishfrenchpress.felt.Core.Bitcoin.SendPreparation
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.Vault.VaultManager
import com.swedishfrenchpress.felt.Core.Vault.VaultState
import com.swedishfrenchpress.felt.Core.Vault.VaultStatus
import com.swedishfrenchpress.felt.Core.WalletManager
import com.swedishfrenchpress.felt.testing.FakeWalletEngine
import com.swedishfrenchpress.felt.testing.MemorySecureStorage
import com.swedishfrenchpress.felt.testing.MemorySettings
import com.swedishfrenchpress.felt.testing.MemoryVaultStore
import com.swedishfrenchpress.felt.testing.MemoryWalletCache
import com.swedishfrenchpress.felt.vaultkit.VaultLevel
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The background look for a waiting payment's block (iOS
 * `PaymentNotifier.registerBackgroundRefresh`), and the notification as the
 * person leaves felt: when a look is asked for, and what one does. The wallet
 * and the vault are the real ones over chains in memory; WorkManager and the
 * phone's notifications are stood in for. Everything runs on one thread, the
 * app's main thread here, as in the app.
 */
class PaymentWatchTest {
    private val main = Executors.newSingleThreadExecutor { Thread(it, "main") }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + main)

    // What outlives a process: the chain, and the phone's storage.
    private val engine = FakeWalletEngine()
    private val storage = MemorySecureStorage()
    private val cache = MemoryWalletCache()
    private val settingsStore = MemorySettings()
    private val vaultStore = MemoryVaultStore()
    private val waitingStore = MemoryWaitingStore()
    private val schedule = RecordedSchedule()

    @Volatile
    private var onScreen = true

    @After
    fun tearDown() {
        scope.cancel()
        main.close()
    }

    /** WorkManager, stood in for: what was asked of it. */
    private class RecordedSchedule : PaymentWatch.Schedule {
        var asked = 0
        var askedAfter = 0
        var cancelled = 0
        override fun ask() {
            asked++
        }
        override fun askAfterThisOne() {
            askedAfter++
        }
        override fun cancel() {
            cancelled++
        }
    }

    /** The app's preferences, stood in for. */
    private class MemoryWaitingStore : PaymentNotifier.Store {
        var saved: Map<String, PaymentNotifier.Waiting> = emptyMap()
        override fun load() = saved
        override fun save(waiting: Map<String, PaymentNotifier.Waiting>) {
            saved = waiting
        }
    }

    /**
     * felt's objects in one process. A second one over the same chain and
     * storage is a process Android started for a look, after the first ended.
     */
    private inner class Process(
        enabled: Boolean = true,
    ) {
        val settings = SettingsManager(settingsStore)
        val wallet = WalletManager(
            secureStorage = storage,
            walletStore = cache,
            settingsManager = settings,
            engine = engine,
            syncsAutomatically = false,
            scope = scope,
        )
        val vault = VaultManager(
            wallet = wallet,
            store = vaultStore,
            level = VaultLevel.LEVEL_64,
            scope = scope,
            workContext = Dispatchers.Unconfined,
        ).also { it.start() }
        val notes = CopyOnWriteArrayList<PaymentNotifier.Note>()
        val notifier = PaymentNotifier(
            settings = settings,
            store = waitingStore,
            deliver = { notes += it },
            isVaultAddress = { vault.state.value.isNamedVault(it) },
            isOnScreen = { onScreen },
            enabled = enabled,
        ).also { wallet.paymentNotifier = it }
        val watch = PaymentWatch(
            wallet = wallet,
            notifier = notifier,
            schedule = schedule,
            enabled = enabled,
            isOnScreen = { onScreen },
        )

        /** The wallet made on this phone, paid and synced, as the app starts it. */
        suspend fun fundedWallet() {
            wallet.initialize()
            wallet.initializeNewWalletForOnboarding(WORDS)
            wallet.completeOnboarding()
            engine.receive(200_000L, confirmed = true)
            wallet.sync()
            // The wallet's own funding is not what these tests are about.
            notes.clear()
        }

        /** Pays [sats] into the Bitcoin vault, as Send does, and waits for it to show moving in. */
        suspend fun moveIn(sats: Long = 20_000L): String {
            val address = await("an address to move in to") { it.addressForMovingIn(wallet.state.value.transactions) != null }
                .addressForMovingIn(wallet.state.value.transactions)!!
            val rates = checkNotNull(wallet.feeRates())
            val prepared = (wallet.prepareSend(SendDraft(address, SendAmount.Exact(sats)), rates).getValue(FeeSpeed.Normal) as SendPreparation.Ready).prepared
            val txid = (wallet.send(prepared) as SendOutcome.Sent).txid
            await("moving in") { it.status?.stage == VaultStatus.Stage.MovingIn }
            return txid
        }

        suspend fun await(what: String, condition: (VaultState) -> Boolean): VaultState = try {
            withTimeout(30_000) { vault.state.first(condition) }
        } catch (error: Exception) {
            throw AssertionError("Timed out waiting for $what. The vault is ${vault.state.value}", error)
        }
    }

    private fun test(body: suspend () -> Unit) = runBlocking(main) { withTimeout(60_000) { body() } }

    private fun sats(amount: Long) = AmountFormatter().formatWalletSats(amount, useBitcoinSymbol = settingsStore.useBitcoinSymbol)

    private fun note(txid: String, title: String, body: String) = PaymentNotifier.Note(txid, title, body, silent = false)

    // region Leaving felt

    @Test
    fun onItsWayWaitsForThePersonToLeaveFelt() = test {
        val app = Process()
        app.fundedWallet()
        val txid = app.moveIn()
        assertTrue("on screen, the screen says it", app.notes.isEmpty())

        onScreen = false
        app.watch.onAppEnteredBackground()

        assertEquals(listOf(note(txid, "Moving into your vault", "${sats(20_000L)} is on its way into the quantum vault.")), app.notes)
        assertEquals(1, schedule.asked)

        // Told once.
        app.watch.onAppEnteredBackground()
        assertEquals(1, app.notes.size)
    }

    @Test
    fun leavingTheScreenAsksForALookOnlyWhileAPaymentWaits() = test {
        val app = Process()
        app.fundedWallet()

        app.watch.onAppEnteredBackground()
        assertEquals("nothing waits", 0, schedule.asked)
        assertEquals(1, schedule.cancelled)
    }

    @Test
    fun nothingRunsByItselfInUiTests() = test {
        val app = Process(enabled = false)
        app.fundedWallet()
        app.moveIn()
        onScreen = false
        val syncs = engine.syncCount
        app.watch.onAppEnteredBackground()
        app.watch.look()
        assertEquals(0, schedule.asked + schedule.askedAfter + schedule.cancelled)
        assertEquals(syncs, engine.syncCount)
        assertTrue(app.notes.isEmpty())
    }

    // endregion

    // region What a look does

    @Test
    fun aLookTellsOfABlockThatCameWhileFeltWasAway() = test {
        val app = Process()
        app.fundedWallet()
        val txid = app.moveIn()
        onScreen = false
        app.watch.onAppEnteredBackground()

        engine.confirm(txid)
        app.watch.look()

        assertEquals(note(txid, "Locked in your vault", "${sats(20_000L)} is behind the quantum vault's lock."), app.notes.last())
        // In a block: no next look.
        assertEquals(0, schedule.askedAfter)
        assertFalse(app.notifier.hasWaiting)
    }

    @Test
    fun aLookInAProcessStartedForItTellsOfTheBlock() = test {
        val before = Process()
        before.fundedWallet()
        val txid = before.moveIn()
        onScreen = false
        before.watch.onAppEnteredBackground()
        assertEquals(1, schedule.asked)

        // felt's process ends, and Android starts one for the look. The
        // block came meanwhile: the wallet opens on what it had kept, and
        // its sync brings the block.
        engine.beforeSyncReturns = { engine.confirm(txid) }
        val started = Process()
        val syncs = engine.syncCount
        started.watch.look()

        assertTrue("the wallet was synced", engine.syncCount > syncs)
        assertEquals(listOf(note(txid, "Locked in your vault", "${sats(20_000L)} is behind the quantum vault's lock.")), started.notes)
        assertEquals(0, schedule.askedAfter)
    }

    @Test
    fun aLookAsksForTheNextWhileThePaymentStillWaits() = test {
        val app = Process()
        app.fundedWallet()
        app.moveIn()
        onScreen = false

        app.watch.look()

        assertEquals(1, schedule.askedAfter)
    }

    @Test
    fun aLookWhileFeltIsOnScreenLeavesTheWalletToTheApp() = test {
        val app = Process()
        app.fundedWallet()
        val txid = app.moveIn()
        engine.confirm(txid)
        val syncs = engine.syncCount

        onScreen = true
        app.watch.look()

        assertEquals(syncs, engine.syncCount)
        assertTrue(app.notes.isEmpty())
        assertEquals("still waiting as far as felt knows", 1, schedule.askedAfter)
    }

    @Test
    fun hiddenBalancesNameNoAmount() = test {
        settingsStore.hideBalances = true
        val app = Process()
        app.fundedWallet()
        val txid = app.moveIn()
        onScreen = false
        engine.confirm(txid)

        app.watch.look()

        assertEquals(note(txid, "Locked in your vault", "Your bitcoin is behind the quantum vault's lock."), app.notes.last())
    }

    // endregion

    companion object {
        const val WORDS = "legal winner thank year wave sausage worth useful legal winner thank yellow"
    }
}
