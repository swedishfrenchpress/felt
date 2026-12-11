package com.swedishfrenchpress.felt.Core.Vault

import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.Bitcoin.FeeSpeed
import com.swedishfrenchpress.felt.Core.Bitcoin.SendAmount
import com.swedishfrenchpress.felt.Core.Bitcoin.SendDraft
import com.swedishfrenchpress.felt.Core.Bitcoin.SendOutcome
import com.swedishfrenchpress.felt.Core.Bitcoin.SendPreparation
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.Shrincs.FakeChain
import com.swedishfrenchpress.felt.Core.Shrincs.FakeCore
import com.swedishfrenchpress.felt.Core.Shrincs.FakeSideSwap
import com.swedishfrenchpress.felt.Core.Shrincs.LiquidEsplora
import com.swedishfrenchpress.felt.Core.Shrincs.LiquidNetwork
import com.swedishfrenchpress.felt.Core.Shrincs.MemoryPrefs
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsPath
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultController
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultState
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultState.Stage
import com.swedishfrenchpress.felt.Core.Shrincs.SideSwapClient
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
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The background look at a vault move on its way (iOS
 * `PaymentActivities.registerBackgroundRefresh`): when felt asks for one,
 * and what one does. The wallet, the Bitcoin vault and the Liquid vault are
 * the real ones over chains in memory; WorkManager and the phone's
 * notifications are stood in for. Everything runs on one thread, the app's
 * main thread here, as in the app.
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
    private val memory = object : VaultMoveWatch.Memory {
        override var liquidMove: String? = null
    }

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
        val shrincs: ShrincsVaultController = ShrincsVaultController(
            initial = ShrincsVaultState.loadingInitial.copy(stage = Stage.Empty),
            isLive = false,
            scope = scope,
        ),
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
            shrincs = shrincs.also { it.attach(wallet) },
            settings = settings,
            deliver = { landing, _ -> landings += landing },
            isOnScreen = { onScreen },
            scope = scope,
        )
        val watch = VaultMoveWatch(
            wallet = wallet,
            vault = vault,
            shrincs = shrincs,
            notifier = notifier,
            schedule = schedule,
            memory = memory,
            enabled = enabled,
            isOnScreen = { onScreen },
            liquidOpenTimeoutMillis = 10_000,
            afterOpening = { openedBeforeAnyScreen += wallet.state.value.isRuntimeReady },
        )

        /** Whether the wallet was open each time the look said it had opened it, for App Lock. */
        val openedBeforeAnyScreen = CopyOnWriteArrayList<Boolean>()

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
    fun aMoveIsOnItsWayWhileBitcoinMovesIntoOrOutOfEitherVault() {
        val path = ShrincsPath.Stateful(3)
        assertTrue(VaultMoveNotifier.moveOnItsWay(VaultStatus.Stage.MovingIn, Stage.Empty))
        assertTrue(VaultMoveNotifier.moveOnItsWay(VaultStatus.Stage.MovingOut, Stage.Empty))
        assertTrue(VaultMoveNotifier.moveOnItsWay(null, Stage.Funding))
        assertTrue(VaultMoveNotifier.moveOnItsWay(null, Stage.Confirming(path)))
        // Nothing left to the network: resting, searching, being sent, or arrived.
        for (bitcoin in listOf(null, VaultStatus.Stage.Protected, VaultStatus.Stage.Opening(tries = 5), VaultStatus.Stage.Sending, VaultStatus.Stage.MovedOut)) {
            for (liquid in listOf(Stage.Loading, Stage.Empty, Stage.Protected, Stage.Signing(path), Stage.Confirmed(path))) {
                assertFalse("$bitcoin, $liquid", VaultMoveNotifier.moveOnItsWay(bitcoin, liquid))
            }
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
    fun theLiquidVaultsMoveOnItsWayIsKeptForALaterProcess() = test {
        val funding = ShrincsVaultController(initial = ShrincsVaultState.mainnetSample.copy(stage = Stage.Funding), isLive = false, scope = scope)
        val app = Process(shrincs = funding)
        app.fundedWallet()
        app.watch.onAppEnteredBackground()
        assertEquals(1, schedule.asked)
        assertEquals(VaultMoveNotifier.LiquidMove(Stage.Funding, LiquidNetwork.Mainnet), VaultMoveNotifier.LiquidMove.decode(memory.liquidMove))
    }

    @Test
    fun aKeptLiquidMoveReadsBackAsItWasWritten() {
        val moves = listOf(
            VaultMoveNotifier.LiquidMove(Stage.Funding, LiquidNetwork.Mainnet),
            VaultMoveNotifier.LiquidMove(Stage.Confirming(ShrincsPath.Stateful(12)), LiquidNetwork.Testnet),
            VaultMoveNotifier.LiquidMove(Stage.Confirming(ShrincsPath.StatelessFallback), LiquidNetwork.Mainnet),
        )
        for (move in moves) assertEquals(move, VaultMoveNotifier.LiquidMove.decode(move.encode()))
        assertNull(VaultMoveNotifier.LiquidMove.decode(null))
        assertNull(VaultMoveNotifier.LiquidMove.decode("funding"))
        assertNull(VaultMoveNotifier.LiquidMove.decode("other|Mainnet"))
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
    fun aLookThatOpensTheWalletLetsAppLockLockIt() = test {
        val before = Process()
        before.fundedWallet()
        before.moveIn()
        onScreen = false

        val started = Process()
        started.watch.look()
        // Locked before a screen could show the wallet open.
        assertEquals(listOf(true), started.openedBeforeAnyScreen)

        // On screen, the app opens the wallet and starts its own session.
        onScreen = true
        val shown = Process()
        shown.watch.look()
        assertTrue(shown.openedBeforeAnyScreen.isEmpty())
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

    // region The Liquid vault, in a process started for the look

    private val chain = FakeChain()
    private val sideSwap = FakeSideSwap()
    private val prefs = MemoryPrefs()

    private fun liquidVault() = ShrincsVaultController(
        prefs = prefs,
        scope = scope,
        signerContext = kotlin.coroutines.EmptyCoroutineContext,
        chain = chain,
        sideSwap = sideSwap,
        core = FakeCore(staging = "lq1qqstaging", lookup = "ex1qstaging", vault = "ex1pvault"),
    )

    /** A move back out through SideSwap, sent before felt's process ended, and kept on the phone. */
    private suspend fun movedOutThroughSideSwap() {
        Process().fundedWallet()
        val order = SideSwapClient.PegOrder(
            orderId = "out-kept",
            pegAddress = "lq1qqpegout",
            receiveAddress = "bc1qwallet",
            isPegIn = false,
            createdAtMillis = System.currentTimeMillis() - 50 * 60_000L,
            spendTxid = "spend-kept",
            expectedAmountSats = 48_500,
        )
        prefs.values["shrincs.pegOut.mainnet.cmr"] = Json.encodeToString(SideSwapClient.PegOrder.serializer(), order)
        prefs.values["shrincs.nextLeaf.mainnet.cmr"] = 2
        memory.liquidMove = VaultMoveNotifier.LiquidMove(Stage.Confirming(ShrincsPath.Stateful(1)), LiquidNetwork.Mainnet).encode()
        onScreen = false
    }

    private val paidOut = SideSwapClient.PegTxStatus(
        txHash = "spend-kept",
        amount = 48_500,
        payout = 47_900L,
        payoutTxid = "btc-payout",
        txState = "Done",
        detectedConfs = 2,
        totalConfs = 2,
    )

    @Test
    fun aLookTellsOfSideSwapsPayoutForAMoveFeltLeft() = test {
        movedOutThroughSideSwap()
        sideSwap.pegOutAnswers = ArrayDeque(listOf(paidOut))

        val started = Process(shrincs = liquidVault())
        started.watch.look()

        assertTrue(started.shrincs.snapshot.value.state.stage is Stage.Confirmed)
        assertEquals(
            listOf(VaultMoveNotifier.Landing("Back in your wallet", "SideSwap sent ${sats(47_900L)} from the quantum vault to your Bitcoin wallet.")),
            started.landings,
        )
        // The order asked SideSwap about is the one kept.
        assertTrue("out-kept" in sideSwap.statusAsked)
        assertNull(memory.liquidMove)
        assertEquals(0, schedule.askedAfter)
    }

    @Test
    fun aKeptMoveWaitsForBlockstreamToAnswer() = test {
        movedOutThroughSideSwap()
        chain.unreachable = true

        val started = Process(shrincs = liquidVault())
        started.watch.look()

        // Unread, the vault shows empty: that is not the move landing, nor its end.
        assertTrue(started.landings.isEmpty())
        assertEquals(1, schedule.askedAfter)
        assertEquals(VaultMoveNotifier.LiquidMove(Stage.Confirming(ShrincsPath.Stateful(1)), LiquidNetwork.Mainnet), VaultMoveNotifier.LiquidMove.decode(memory.liquidMove))

        // The next look, in the same process, finds it paid out.
        chain.unreachable = false
        sideSwap.pegOutAnswers = ArrayDeque(listOf(paidOut))
        started.watch.look()

        assertEquals(listOf("Back in your wallet"), started.landings.map { it.title })
        assertEquals(1, schedule.askedAfter)
    }

    /** The Liquid vault holds 50,000 sat, read in a process started for a look, with [kept] remembered from before. */
    private suspend fun lookAtALiquidVaultFilledWhileAway(kept: VaultMoveNotifier.LiquidMove): Process {
        Process().fundedWallet()
        memory.liquidMove = kept.encode()
        chain.utxos["ex1pvault"] = listOf(LiquidEsplora.Utxo("in", 0, value = 50_000))
        onScreen = false
        return Process(shrincs = liquidVault()).also { it.watch.look() }
    }

    @Test
    fun aLookTellsOfAMoveInFeltLeft() = test {
        val started = lookAtALiquidVaultFilledWhileAway(VaultMoveNotifier.LiquidMove(Stage.Funding, LiquidNetwork.Mainnet))
        assertEquals(
            listOf(VaultMoveNotifier.Landing("Locked in the vault", "${sats(50_000L)} is held by SHRINCS on Liquid.")),
            started.landings,
        )
    }

    @Test
    fun aMoveKeptOnAnotherNetworkSaysNothing() = test {
        val started = lookAtALiquidVaultFilledWhileAway(VaultMoveNotifier.LiquidMove(Stage.Funding, LiquidNetwork.Testnet))
        assertEquals(Stage.Protected, started.shrincs.snapshot.value.state.stage)
        assertTrue(started.landings.isEmpty())
    }

    // endregion

    companion object {
        const val WORDS = "legal winner thank year wave sausage worth useful legal winner thank yellow"
    }
}
