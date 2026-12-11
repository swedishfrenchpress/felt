package com.swedishfrenchpress.felt.Core.Vault

import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.Bitcoin.FeeSpeed
import com.swedishfrenchpress.felt.Core.Bitcoin.SendAmount
import com.swedishfrenchpress.felt.Core.Bitcoin.SendDraft
import com.swedishfrenchpress.felt.Core.Bitcoin.SendOutcome
import com.swedishfrenchpress.felt.Core.Bitcoin.SendPreparation
import com.swedishfrenchpress.felt.Core.SettingsManager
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
 * The background look at a vault move on its way (iOS
 * `PaymentActivities.registerBackgroundRefresh`): when felt asks for one,
 * and what one does. The wallet and the vault are the real ones over chains
 * in memory; WorkManager and the phone's notifications are stood in for.
 * Everything runs on one thread, the app's main thread here, as in the app.
 */
class VaultMoveWatchTest {
    private val main = Executors.newSingleThreadExecutor { Thread(it, "main") }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + main)

    // What outlives a process: the chain, and the phone's storage.
    private val engine = FakeWalletEngine()
    private val storage = MemorySecureStorage()
    private val cache = MemoryWalletCache()
    private val settingsStore = MemorySettings()
    private val vaultStore = MemoryVaultStore()
    private val schedule = RecordedSchedule()

    @Volatile
    private var onScreen = true

    @After
    fun tearDown() {
        scope.cancel()
        main.close()
    }

    /** WorkManager, stood in for: what was asked of it. */
    private class RecordedSchedule : VaultMoveWatch.Schedule {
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
        val landings = CopyOnWriteArrayList<VaultMoveNotifier.Landing>()
        val notifier = VaultMoveNotifier(
            vault = vault,
            settings = settings,
            deliver = { landing, _ -> landings += landing },
            isOnScreen = { onScreen },
            scope = scope,
        )
        val watch = VaultMoveWatch(
            wallet = wallet,
            vault = vault,
            notifier = notifier,
            schedule = schedule,
            enabled = enabled,
            isOnScreen = { onScreen },
        )

        /** The wallet made on this phone, paid and synced, as the app starts it. */
        suspend fun fundedWallet() {
            notifier.start()
            wallet.initialize()
            wallet.initializeNewWalletForOnboarding(WORDS)
            wallet.completeOnboarding()
            engine.receive(200_000L, confirmed = true)
            wallet.sync()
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

    // region When a look is asked for

    @Test
    fun aMoveIsOnItsWayWhileBitcoinMovesIntoOrOutOfTheVault() {
        assertTrue(VaultMoveNotifier.moveOnItsWay(VaultStatus.Stage.MovingIn))
        assertTrue(VaultMoveNotifier.moveOnItsWay(VaultStatus.Stage.MovingOut))
        // Nothing left to the network: resting, searching, being sent, or arrived.
        for (bitcoin in listOf(null, VaultStatus.Stage.Protected, VaultStatus.Stage.Opening(tries = 5), VaultStatus.Stage.Sending, VaultStatus.Stage.MovedOut)) {
            assertFalse("$bitcoin", VaultMoveNotifier.moveOnItsWay(bitcoin))
        }
    }

    @Test
    fun leavingTheScreenAsksForALookOnlyWhileAMoveIsOnItsWay() = test {
        val app = Process()
        app.fundedWallet()
        app.await("the vault read empty") { it.isKnownEmpty }

        app.watch.onAppEnteredBackground()
        assertEquals("nothing on its way", 0, schedule.asked)
        assertEquals(1, schedule.cancelled)

        app.moveIn()
        app.watch.onAppEnteredBackground()
        assertEquals("a move in on its way", 1, schedule.asked)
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
    }

    // endregion

    // region What a look does

    @Test
    fun aLookTellsOfAMoveInThatLandedWhileFeltWasAway() = test {
        val app = Process()
        app.fundedWallet()
        val txid = app.moveIn()
        onScreen = false
        app.watch.onAppEnteredBackground()

        engine.confirm(txid)
        app.watch.look()

        assertEquals(VaultStatus.Stage.Protected, app.vault.state.value.status?.stage)
        assertEquals(listOf(VaultMoveNotifier.Landing("Locked in the vault", "${sats(20_000L)} is behind the quantum vault's lock.")), app.landings)
        // Landed: no next look.
        assertEquals(0, schedule.askedAfter)
    }

    @Test
    fun aLookInAProcessStartedForItTellsOfTheLanding() = test {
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
        assertEquals(VaultStatus.Stage.Protected, started.vault.state.value.status?.stage)
        assertEquals(listOf(VaultMoveNotifier.Landing("Locked in the vault", "${sats(20_000L)} is behind the quantum vault's lock.")), started.landings)
        assertEquals(0, schedule.askedAfter)
    }

    @Test
    fun aLookAsksForTheNextWhileTheMoveIsStillOnItsWay() = test {
        val app = Process()
        app.fundedWallet()
        app.moveIn()
        onScreen = false

        app.watch.look()

        assertTrue(app.landings.isEmpty())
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

        // The app syncs on screen, and its finish says what landed.
        assertEquals(syncs, engine.syncCount)
        assertTrue(app.landings.isEmpty())
        assertEquals("the move is still on its way as far as felt knows", 1, schedule.askedAfter)
    }

    @Test
    fun hiddenBalancesSayOnlyThatAMoveLanded() = test {
        settingsStore.hideBalances = true
        val app = Process()
        app.fundedWallet()
        val txid = app.moveIn()
        onScreen = false
        engine.confirm(txid)

        app.watch.look()

        assertEquals(listOf(VaultMoveNotifier.Landing("Locked in the vault", "Your vault move has landed.")), app.landings)
    }

    // endregion

    companion object {
        const val WORDS = "legal winner thank year wave sausage worth useful legal winner thank yellow"
    }
}
