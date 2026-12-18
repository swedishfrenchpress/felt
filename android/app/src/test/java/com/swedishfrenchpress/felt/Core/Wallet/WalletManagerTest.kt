package com.swedishfrenchpress.felt.Core.Wallet

import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.Bitcoin.FeeRates
import com.swedishfrenchpress.felt.Core.Bitcoin.FeeSpeed
import com.swedishfrenchpress.felt.Core.Bitcoin.SendAmount
import com.swedishfrenchpress.felt.Core.Bitcoin.SendDraft
import com.swedishfrenchpress.felt.Core.Bitcoin.SendFailure
import com.swedishfrenchpress.felt.Core.Bitcoin.SendOutcome
import com.swedishfrenchpress.felt.Core.Bitcoin.SendPreparation
import com.swedishfrenchpress.felt.Core.Bitcoin.SendProblem
import com.swedishfrenchpress.felt.Core.Bitcoin.TransactionMapping
import com.swedishfrenchpress.felt.Core.DebugLaunch
import com.swedishfrenchpress.felt.Core.Protocols.StorageKeys
import com.swedishfrenchpress.felt.Core.ReceivedPaymentEvent
import com.swedishfrenchpress.felt.Core.SampleActivity
import com.swedishfrenchpress.felt.Core.SampleActivityData
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.WalletManager
import com.swedishfrenchpress.felt.Core.WalletState
import com.swedishfrenchpress.felt.Models.Chain.ChainBlock
import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.testing.FakeWalletEngine
import com.swedishfrenchpress.felt.testing.MemorySecureStorage
import com.swedishfrenchpress.felt.testing.MemorySettings
import com.swedishfrenchpress.felt.testing.MemoryWalletCache
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The wallet rules in PRODUCT.md that WalletManager is responsible for. */
class WalletManagerTest {
    private val engine = FakeWalletEngine()
    private val storage = MemorySecureStorage()
    private val cache = MemoryWalletCache()
    private val settingsStore = MemorySettings()
    // A debug build's settings, which offer Regtest, whatever build runs the tests.
    private val settings = SettingsManager(settingsStore, offersRegtest = true)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val theirs = "bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4"

    // The schedule is off: each test asks for the sync it is about. A debug
    // build's wallet, so the tests about launching into a known state can.
    private fun manager() = WalletManager(
        secureStorage = storage,
        walletStore = cache,
        settingsManager = settings,
        engine = engine,
        syncsAutomatically = false,
        allowsDebugLaunch = true,
        nowMillis = { 1_800_000_000_000L },
        pauseBeforeScanRetry = {},
        scope = scope,
    )

    /**
     * The wallet with its schedule on, and [pauses] standing in for the clock
     * between syncs. It has one server and no backup, so each try is one
     * question.
     */
    private fun timedManager(pauses: Pauses) = WalletManager(
        secureStorage = storage,
        walletStore = cache,
        settingsManager = settings,
        engine = engine,
        syncsAutomatically = true,
        nowMillis = { 1_800_000_000_000L },
        waitBetweenSyncs = pauses::pause,
        backupServers = { _, _ -> emptyList() },
        scope = scope,
    )

    /** The wallet as a release build makes it: no launching into a known state. */
    private fun releaseManager() = WalletManager(
        secureStorage = storage,
        walletStore = cache,
        settingsManager = settings,
        engine = engine,
        syncsAutomatically = false,
        nowMillis = { 1_800_000_000_000L },
        scope = scope,
    )

    @After
    fun tearDown() = scope.cancel()

    private suspend fun createdWallet(): WalletManager = manager().also { wallet ->
        wallet.initialize()
        wallet.initializeNewWalletForOnboarding(FakeWalletEngine.TEST_MNEMONIC)
        wallet.completeOnboarding()
    }

    private suspend fun WalletManager.collectReceipts(): Pair<MutableList<ReceivedPaymentEvent>, Job> {
        val events = mutableListOf<ReceivedPaymentEvent>()
        val job = scope.launch(start = CoroutineStart.UNDISPATCHED) { receivedPayments.collect { events += it } }
        return events to job
    }

    @Test
    fun aFirstLaunchHasNoWalletAndNeedsOnboarding() = runBlocking {
        val wallet = manager()
        wallet.initialize()
        val state = wallet.state.value
        assertTrue(state.isInitialized)
        assertTrue(state.isRuntimeReady)
        assertTrue(state.needsOnboarding)
        assertFalse(engine.isOpen)
        assertNull(state.receiveAddress)
    }

    @Test
    fun aCreatedWalletIsNewAndNeedsNoScan() = runBlocking {
        val wallet = createdWallet()
        assertEquals(FakeWalletEngine.TEST_MNEMONIC, storage.loadString(StorageKeys.secureWalletMnemonic))
        assertFalse(wallet.state.value.needsOnboarding)
        assertEquals(emptySet<String>(), cache.pendingFullScanNetworks)
        wallet.sync()
        assertEquals(0, engine.fullScanCount)
        assertEquals(1, engine.syncCount)
        assertEquals(engine.address(0), wallet.state.value.receiveAddress?.address)
    }

    @Test
    fun aRestoredWalletOwesAFullScanAndPaysItOnce() = runBlocking {
        val wallet = manager()
        wallet.initialize()
        engine.balanceSats = 75_000
        wallet.initializeRestoredWallet(FakeWalletEngine.TEST_MNEMONIC)
        assertTrue("onboarding stays up through the scan", wallet.state.value.needsOnboarding)
        assertTrue(wallet.hasUnfinishedRestore)
        assertTrue(BitcoinNetwork.Bitcoin.id in cache.pendingFullScanNetworks)

        engine.balanceSats = 75_000
        wallet.scanRestoredWallet()
        assertEquals(1, engine.fullScanCount)
        assertEquals(75_000L, wallet.state.value.balance)
        assertFalse(BitcoinNetwork.Bitcoin.id in cache.pendingFullScanNetworks)

        wallet.completeRestore()
        assertFalse(wallet.state.value.needsOnboarding)
        assertFalse(wallet.hasUnfinishedRestore)
        // After that it syncs like any wallet.
        wallet.sync()
        assertEquals(1, engine.fullScanCount)
        assertEquals(1, engine.syncCount)
    }

    @Test
    fun aRestoresScanIsTriedOnceMoreWhenItsServerStalls() = runBlocking {
        val wallet = manager()
        wallet.initialize()
        wallet.initializeRestoredWallet(FakeWalletEngine.TEST_MNEMONIC)
        engine.balanceSats = 75_000
        // The first scan's request goes unanswered; the second is answered.
        engine.unansweredRequests = 1
        wallet.scanRestoredWallet()
        assertEquals(1, engine.fullScanCount)
        assertEquals(75_000L, wallet.state.value.balance)
        assertFalse(BitcoinNetwork.Bitcoin.id in cache.pendingFullScanNetworks)
    }

    @Test
    fun aScanThatCannotReachTheServerFailsSoTheScreenCanOfferTryAgain() = runBlocking {
        val wallet = manager()
        wallet.initialize()
        wallet.initializeRestoredWallet(FakeWalletEngine.TEST_MNEMONIC)
        engine.serverReachable = false
        try {
            wallet.scanRestoredWallet()
            fail("the scan should not have succeeded")
        } catch (_: Exception) {
        }
        assertTrue("the scan is still owed", BitcoinNetwork.Bitcoin.id in cache.pendingFullScanNetworks)

        engine.serverReachable = true
        wallet.scanRestoredWallet()
        assertEquals(1, engine.fullScanCount)
    }

    @Test
    fun aRestoreInterruptedBeforeItsScanIsStillOwedOneOnTheNextLaunch() = runBlocking {
        val first = manager()
        first.initialize()
        first.initializeRestoredWallet(FakeWalletEngine.TEST_MNEMONIC)

        // The process dies; a new one starts over the same storage.
        val second = manager()
        second.initialize()
        assertTrue(second.state.value.needsOnboarding)
        assertTrue(second.hasUnfinishedRestore)
        second.scanRestoredWallet()
        second.completeRestore()
        assertFalse(second.hasUnfinishedRestore)
        assertEquals(1, engine.fullScanCount)
    }

    @Test
    fun aStoredWalletThatDoesNotMatchIsReplacedAndScannedInFull() = runBlocking {
        createdWallet()
        engine.replaceStoredWalletOnOpen = true
        val relaunched = manager()
        relaunched.initialize()
        assertTrue(BitcoinNetwork.Bitcoin.id in cache.pendingFullScanNetworks)
        relaunched.sync()
        assertEquals(1, engine.fullScanCount)
        assertEquals(0, engine.syncCount)
    }

    /**
     * iOS saves the new seed as Create is tapped. Back and Create again, or
     * a relaunch before the wallet is sealed, shows the same twelve words:
     * the person may already have written them down.
     */
    @Test
    fun createSavesItsSeedAtOnceAndEveryLaterCreateShowsTheSameWords() = runBlocking {
        engine.mnemonicsToGenerate += listOf(FIRST_SEED, SECOND_SEED)
        val wallet = manager()
        wallet.initialize()

        val words = wallet.createWalletForOnboarding()
        assertEquals(FIRST_SEED, words)
        assertEquals("saved as Create is tapped", FIRST_SEED, storage.loadString(StorageKeys.secureWalletMnemonic))
        assertTrue(wallet.state.value.needsOnboarding)
        assertTrue(wallet.state.value.isRuntimeReady)
        assertFalse(wallet.hasUnfinishedRestore)

        // Back to Welcome, then Create again.
        assertEquals(FIRST_SEED, wallet.createWalletForOnboarding())
        assertEquals(1, engine.generatedCount)

        // The process ends before the seal; a new one starts over the same storage.
        val relaunched = manager()
        relaunched.initialize()
        assertTrue(relaunched.state.value.needsOnboarding)
        assertTrue(relaunched.state.value.isRuntimeReady)
        assertFalse(relaunched.hasUnfinishedRestore)
        assertEquals(FIRST_SEED, relaunched.createWalletForOnboarding())
        assertEquals(1, engine.generatedCount)

        // The hold to seal installs nothing new: the wallet is the one Create made.
        val deleted = engine.storedWalletsDeleted
        relaunched.initializeNewWalletForOnboarding(FIRST_SEED)
        relaunched.completeOnboarding()
        assertEquals(deleted, engine.storedWalletsDeleted)
        assertEquals(FIRST_SEED, relaunched.backupMnemonic())
        assertFalse(relaunched.state.value.needsOnboarding)
    }

    /** Create then Back, then Restore: the restored seed takes the created one's place. */
    @Test
    fun aRestoreAfterCreateReplacesTheCreatedSeed() = runBlocking {
        engine.mnemonicsToGenerate += listOf(FIRST_SEED, SECOND_SEED)
        val wallet = manager()
        wallet.initialize()
        wallet.createWalletForOnboarding()

        wallet.initializeRestoredWallet(FakeWalletEngine.TEST_MNEMONIC)
        assertEquals(FakeWalletEngine.TEST_MNEMONIC, wallet.backupMnemonic())
        assertTrue(wallet.hasUnfinishedRestore)
        assertTrue(wallet.state.value.needsOnboarding)

        // Its scan could not finish, and the person went back to Create
        // instead: the restore's words are not shown as a new wallet's.
        assertEquals(SECOND_SEED, wallet.createWalletForOnboarding())
        assertEquals(SECOND_SEED, wallet.backupMnemonic())
        assertFalse(wallet.hasUnfinishedRestore)
    }

    @Test
    fun aCreatedSeedLastsUntilTheWalletIsSealedOrDeleted() = runBlocking {
        engine.mnemonicsToGenerate += listOf(FIRST_SEED, SECOND_SEED)
        val wallet = manager()
        wallet.initialize()
        wallet.createWalletForOnboarding()
        wallet.initializeNewWalletForOnboarding(FIRST_SEED)
        wallet.completeOnboarding()

        // Delete Wallet: the next onboarding's Create makes a new seed.
        wallet.deleteWallet()
        assertTrue(wallet.state.value.needsOnboarding)
        assertEquals(SECOND_SEED, wallet.createWalletForOnboarding())
        assertEquals(2, engine.generatedCount)
    }

    /** A saved seed that can no longer be read cannot be shown again: Create makes a new one. */
    @Test
    fun aSavedSeedThatCannotBeReadIsReplacedByCreate() = runBlocking {
        engine.mnemonicsToGenerate += listOf(FIRST_SEED)
        storage.saveString(StorageKeys.secureWalletMnemonic, "not twelve words")
        val wallet = manager()
        wallet.initialize()

        assertEquals(FIRST_SEED, wallet.createWalletForOnboarding())
        assertEquals(FIRST_SEED, wallet.backupMnemonic())
    }

    /**
     * iOS starts the timed sync only once onboarding is passed. Create opens
     * the new wallet while its words are on screen; it waits for the seal.
     */
    @Test
    fun theWalletIsNotSyncedOnATimerDuringOnboarding() = runBlocking {
        val pauses = Pauses()
        val wallet = timedManager(pauses)
        wallet.onAppEnteredForeground()
        wallet.initialize()
        wallet.createWalletForOnboarding()
        wallet.onAppEnteredForeground()
        delay(200)
        assertTrue("nothing is scheduled before the seal", pauses.isEmpty)
        assertEquals(0, engine.serverQuestions)

        wallet.completeOnboarding()
        pauses.awaitWaitOf(60_000)
        assertEquals(1, engine.syncCount)
    }

    /**
     * iOS: a network's store opened for the first time owes a full scan,
     * unless the seed was made just now on that network. A created wallet
     * moved to Signet looks for its coins there in full, once.
     */
    @Test
    fun aCreatedWalletScansInFullTheFirstTimeItOpensOnAnotherNetwork() = runBlocking {
        val wallet = createdWallet()
        assertEquals(emptySet<String>(), cache.pendingFullScanNetworks)

        wallet.setNetwork(BitcoinNetwork.Signet)
        assertEquals(setOf(BitcoinNetwork.Signet.id), cache.pendingFullScanNetworks)
        wallet.sync()
        assertEquals(1, engine.fullScanCount)
        assertEquals(emptySet<String>(), cache.pendingFullScanNetworks)

        // Back to Bitcoin, where the seed was made, and to Signet again:
        // both stores are there now, and neither owes another scan.
        wallet.setNetwork(BitcoinNetwork.Bitcoin)
        assertEquals(emptySet<String>(), cache.pendingFullScanNetworks)
        wallet.setNetwork(BitcoinNetwork.Signet)
        assertEquals(emptySet<String>(), cache.pendingFullScanNetworks)
        wallet.sync()
        assertEquals(1, engine.fullScanCount)
    }

    /** Relaunched before the seal, the wallet Create made opens its own store: nothing to look for. */
    @Test
    fun aCreatedWalletRelaunchedBeforeItsSealOwesNoScan() = runBlocking {
        val first = manager()
        first.initialize()
        first.createWalletForOnboarding()

        val relaunched = manager()
        relaunched.initialize()
        assertEquals(emptySet<String>(), cache.pendingFullScanNetworks)
    }

    @Test
    fun theFullScanRuleMatchesIos() {
        val signet = BitcoinNetwork.Signet
        // A seed made just now has no history, whatever the store.
        assertEquals(emptySet<String>(), WalletManager.fullScansOwedAfterOpening(setOf(signet.id), signet, freshSeed = true, createdStore = true))
        // A store made for a seed that is not new owes one.
        assertEquals(setOf(signet.id), WalletManager.fullScansOwedAfterOpening(emptySet(), signet, freshSeed = false, createdStore = true))
        // A store that was already there keeps what it owed, and owes nothing new.
        assertEquals(setOf(signet.id), WalletManager.fullScansOwedAfterOpening(setOf(signet.id), signet, freshSeed = false, createdStore = false))
        assertEquals(emptySet<String>(), WalletManager.fullScansOwedAfterOpening(emptySet(), signet, freshSeed = false, createdStore = false))
        // Only the network opened is touched.
        val bitcoin = BitcoinNetwork.Bitcoin.id
        assertEquals(setOf(bitcoin, signet.id), WalletManager.fullScansOwedAfterOpening(setOf(bitcoin), signet, freshSeed = false, createdStore = true))
        assertEquals(setOf(bitcoin), WalletManager.fullScansOwedAfterOpening(setOf(bitcoin, signet.id), signet, freshSeed = true, createdStore = true))
    }

    /**
     * A saved wallet that fails to open is reported, not left preparing,
     * and Try Again opens it once whatever stood in the way has passed.
     */
    @Test
    fun aSavedWalletThatFailsToOpenSaysSoAndOpensOnTryAgain() = runBlocking {
        createdWallet()
        engine.openFailures = 1
        val relaunched = manager()
        relaunched.initialize()
        val failed = relaunched.state.value
        assertTrue(failed.isInitialized)
        assertFalse(failed.isRuntimeReady)
        assertFalse("the shell, and Home, show it", failed.needsOnboarding)
        assertEquals(
            "The saved wallet couldn't be opened. Try again. If this keeps happening, restore it from your seed phrase.",
            failed.startupFailure?.message,
        )

        relaunched.initialize()
        val opened = relaunched.state.value
        assertTrue(opened.isRuntimeReady)
        assertNull(opened.startupFailure)
        assertNull(opened.errorMessage)
        assertEquals(engine.address(0), opened.receiveAddress?.address)
    }

    /**
     * PRODUCT.md, Sync: pull to refresh is a sync of the revealed addresses,
     * not a full scan. A payment to an address another copy of the wallet
     * handed out is left to Rescan wallet.
     */
    @Test
    fun pullToRefreshIsASyncOfTheRevealedAddressesNotAFullScan() = runBlocking {
        val wallet = createdWallet()
        val (receipts, job) = wallet.collectReceipts()
        // The same seed on another phone handed out address 7 and was paid
        // there; this copy was paid at its own first address.
        engine.chainAtNextScan = { receive(25_000, index = 7, confirmed = true) }
        engine.receive(10_000, index = 0, confirmed = true)

        wallet.refresh()
        assertEquals("pull to refresh is a sync", 1, engine.syncCount)
        assertEquals("and not a full scan", 0, engine.fullScanCount)
        assertEquals(10_000L, wallet.state.value.balance)
        assertEquals(engine.address(0), wallet.state.value.transactions.single().address)
        // What it finds confirmed is announced, as any sync announces it.
        assertEquals(listOf(ReceivedPaymentEvent(10_000)), receipts)
        assertFalse(wallet.state.value.isOutOfDate)
        job.cancel()
    }

    /**
     * The pull ends when the balance and the payments are in; the newest
     * blocks follow on their own. A sync asked for in code waits for both.
     */
    @Test
    fun pullToRefreshEndsWhenThePaymentsAreInAndTheNewestBlocksFollow() = runBlocking {
        val wallet = createdWallet()
        val blocks = listOf(ChainBlock(height = 900_001, timeMillis = 1_800_000_000_000L))
        engine.recentBlocks = blocks
        val blocksMayCome = CompletableDeferred<Unit>()
        engine.beforeRecentBlocksReturn = { blocksMayCome.await() }
        engine.receive(10_000, confirmed = true)

        withTimeout(1_000) { wallet.refresh() }
        assertEquals(10_000L, wallet.state.value.balance)
        assertTrue("the blocks are still on their way", wallet.state.value.recentBlocks.isEmpty())

        blocksMayCome.complete(Unit)
        withTimeout(1_000) { while (wallet.state.value.recentBlocks != blocks) delay(5) }

        // sync() waits for the blocks too.
        val later = CompletableDeferred<Unit>()
        engine.beforeRecentBlocksReturn = { later.await() }
        val syncing = scope.launch(start = CoroutineStart.UNDISPATCHED) { wallet.sync() }
        assertFalse(syncing.isCompleted)
        later.complete(Unit)
        withTimeout(1_000) { syncing.join() }
    }

    @Test
    fun initialFullScanReportsScanningHistoryAndLoadsBlocksInParallel() = runBlocking {
        val wallet = createdWallet()
        assertFalse("new wallet does not owe a full scan", wallet.state.value.isScanningHistory)

        // First visit to Signet creates a fresh store and owes a full scan.
        wallet.setNetwork(BitcoinNetwork.Signet)
        val blocks = listOf(ChainBlock(height = 250_000, timeMillis = 1_800_000_000_000L))
        engine.recentBlocks = blocks
        val scanStarted = CompletableDeferred<Unit>()
        val scanMayFinish = CompletableDeferred<Unit>()
        engine.beforeFullScanReturns = {
            scanStarted.complete(Unit)
            scanMayFinish.await()
        }

        val scanning = scope.launch(start = CoroutineStart.UNDISPATCHED) { wallet.sync() }
        withTimeout(1_000) { scanStarted.await() }
        assertTrue("scanning state is active while full scan runs", wallet.state.value.isScanningHistory)
        // Newest blocks load in parallel without waiting for the full scan to finish.
        withTimeout(1_000) { while (wallet.state.value.recentBlocks != blocks) delay(5) }
        assertTrue("still scanning until full scan finishes", wallet.state.value.isScanningHistory)

        scanMayFinish.complete(Unit)
        withTimeout(1_000) { scanning.join() }
        assertFalse("scanning state clears once full scan finishes", wallet.state.value.isScanningHistory)
        assertFalse(wallet.state.value.isOutOfDate)
    }

    @Test
    fun initialFullScanFailureClearsScanningHistory() = runBlocking {
        val wallet = createdWallet()
        wallet.setNetwork(BitcoinNetwork.Signet)
        engine.serverReachable = false

        wallet.sync()
        assertFalse("failed scan stops spinning", wallet.state.value.isScanningHistory)
        assertTrue(wallet.state.value.isOutOfDate)
    }

    @Test
    fun scanForFundsAlsoLoadsTheNewestBlocks() = runBlocking {
        val wallet = createdWallet()
        val blocks = listOf(ChainBlock(height = 900_002, timeMillis = 1_800_000_000_000L))
        engine.recentBlocks = blocks

        withTimeout(1_000) { wallet.rescanWallet() }
        withTimeout(1_000) { while (wallet.state.value.recentBlocks != blocks) delay(5) }
        assertEquals(blocks, wallet.state.value.recentBlocks)
    }

    /**
     * A pull, or History opening, while a sync is under way waits for that
     * one instead of asking the server the same thing again.
     */
    @Test
    fun aSyncAskedForWhileOneIsUnderWayWaitsForThatOne() = runBlocking {
        val wallet = createdWallet()
        val syncMayFinish = CompletableDeferred<Unit>()
        engine.beforeSyncReturns = { syncMayFinish.await() }

        val syncing = scope.launch(start = CoroutineStart.UNDISPATCHED) { wallet.sync() }
        val refreshing = scope.launch(start = CoroutineStart.UNDISPATCHED) { wallet.refresh() }
        val opening = scope.launch(start = CoroutineStart.UNDISPATCHED) { wallet.sync() }
        assertFalse(refreshing.isCompleted)
        assertFalse(opening.isCompleted)

        syncMayFinish.complete(Unit)
        withTimeout(1_000) { listOf(syncing, refreshing, opening).forEach { it.join() } }
        assertEquals("one sync answered all three", 1, engine.syncCount)

        // Once it is over, the next one asks again.
        wallet.refresh()
        assertEquals(2, engine.syncCount)
    }

    /**
     * Settings, Rescan wallet: the restore's full scan without the words. It
     * finds a payment to an address another copy of the wallet handed out,
     * which a sync cannot see, and announces none of what it finds.
     */
    @Test
    fun rescanWalletRunsTheFullScanAndFindsWhatAnotherCopyOfTheWalletWasPaid() = runBlocking {
        val wallet = createdWallet()
        val (receipts, job) = wallet.collectReceipts()
        wallet.sync()
        engine.chainAtNextScan = { receive(25_000, index = 7, confirmed = true) }

        wallet.rescanWallet()
        assertEquals(1, engine.fullScanCount)
        assertEquals("and no sync besides the one before it", 1, engine.syncCount)
        assertEquals(25_000L, wallet.state.value.balance)
        assertEquals(engine.address(7), wallet.state.value.transactions.single().address)
        assertTrue("what a scan finds is not news", receipts.isEmpty())
        // The receive address comes back with the scan.
        assertEquals(0, wallet.state.value.receiveAddress?.index)
        assertFalse(wallet.state.value.isOutOfDate)
        job.cancel()
    }

    @Test
    fun aRescanThatCannotReachTheServerFailsSoTheScreenCanOfferTryAgain() = runBlocking {
        val wallet = createdWallet()
        engine.receive(40_000, confirmed = true)
        wallet.sync()
        engine.serverReachable = false
        try {
            wallet.rescanWallet()
            fail("the rescan should not have succeeded")
        } catch (_: Exception) {
        }
        assertEquals(0, engine.fullScanCount)
        assertEquals("the balance it had stays", 40_000L, wallet.state.value.balance)

        engine.serverReachable = true
        wallet.rescanWallet()
        assertEquals(1, engine.fullScanCount)
    }

    @Test
    fun pullToRefreshThatCannotReachTheServerMarksTheBalanceOutOfDate() = runBlocking {
        val wallet = createdWallet()
        engine.receive(40_000, confirmed = true)
        wallet.sync()

        engine.serverReachable = false
        wallet.refresh()
        assertTrue(wallet.state.value.isOutOfDate)
        assertEquals(40_000L, wallet.state.value.balance)
    }

    @Test
    fun aRestoresOwnScanStaysQuietEvenWhenItIsPulledFor() = runBlocking {
        // A wallet that still owes its restore scan pays it on pull to
        // refresh, and a restore's history is not news.
        createdWallet()
        engine.replaceStoredWalletOnOpen = true
        val relaunched = manager()
        relaunched.initialize()
        val (receipts, job) = relaunched.collectReceipts()
        engine.chainAtNextScan = { receive(60_000, index = 3, confirmed = true) }

        relaunched.refresh()
        assertEquals(1, engine.fullScanCount)
        assertEquals(60_000L, relaunched.state.value.balance)
        assertTrue(receipts.isEmpty())
        assertFalse(BitcoinNetwork.Bitcoin.id in cache.pendingFullScanNetworks)
        job.cancel()
    }

    @Test
    fun theBalanceLeavesOutAPaymentUntilItsFirstConfirmation() = runBlocking {
        val wallet = createdWallet()
        val (receipts, job) = wallet.collectReceipts()

        val txid = engine.receive(40_000)
        wallet.sync()
        assertEquals(0L, wallet.state.value.balance)
        val row = wallet.state.value.transactions.single()
        assertEquals(TransactionType.Incoming, row.type)
        assertEquals(TransactionStatus.Pending, row.status)
        assertTrue(wallet.state.value.hasUnconfirmed)
        assertTrue("seeing it is not receiving it", receipts.isEmpty())

        engine.confirm(txid)
        wallet.sync()
        assertEquals(40_000L, wallet.state.value.balance)
        assertEquals(TransactionStatus.Completed, wallet.state.value.transactions.single().status)
        assertEquals(listOf(ReceivedPaymentEvent(40_000)), receipts)
        assertFalse(wallet.state.value.hasUnconfirmed)
        job.cancel()
    }

    @Test
    fun aPaymentTheReceiveTabWatchedLandIsConfirmedThereNotOnHome() = runBlocking {
        val wallet = createdWallet()
        val (receipts, job) = wallet.collectReceipts()
        wallet.watchedReceiveAddress = engine.address(0)

        val watched = engine.receive(40_000, index = 0)
        val elsewhere = engine.receive(1_000, index = 1)
        engine.confirm(watched)
        engine.confirm(elsewhere)
        wallet.sync()

        assertEquals(
            listOf(ReceivedPaymentEvent(40_000, homeOwned = false), ReceivedPaymentEvent(1_000, homeOwned = true)),
            receipts.sortedByDescending { it.amount },
        )
        job.cancel()
    }

    @Test
    fun aVaultsOwnMoveIsNotAnnounced() = runBlocking {
        val wallet = createdWallet()
        val (receipts, job) = wallet.collectReceipts()
        val moveBack = engine.receive(18_000)
        wallet.isOwnMove = { it == moveBack }
        engine.confirm(moveBack)
        wallet.sync()
        assertEquals(18_000L, wallet.state.value.balance)
        assertTrue("a move back is the wallet's own bitcoin returning", receipts.isEmpty())
        job.cancel()
    }

    @Test
    fun aPaymentKeepsItsPlaceInHistoryWhenItConfirms() = runBlocking {
        val wallet = createdWallet()
        val txid = engine.receive(40_000)
        wallet.sync()
        val seenAt = wallet.state.value.transactions.single().dateEpochMillis
        engine.confirm(txid)
        wallet.sync()
        assertEquals(seenAt, wallet.state.value.transactions.single().dateEpochMillis)
    }

    @Test
    fun theLastBalanceAndHistoryAreOnScreenBeforeTheWalletOpens() = runBlocking {
        val wallet = createdWallet()
        engine.receive(40_000, confirmed = true)
        wallet.sync()
        assertEquals(40_000L, cache.balance)
        assertEquals(1, cache.loadTransactions().size)

        // A new process, and a server that is not answering.
        engine.serverReachable = false
        val relaunched = manager()
        relaunched.initialize()
        assertEquals(40_000L, relaunched.state.value.balance)
        assertEquals(1, relaunched.state.value.transactions.size)
    }

    @Test
    fun whenTheServerCannotBeReachedTheBalanceIsMarkedOutOfDateAndKept() = runBlocking {
        val wallet = createdWallet()
        engine.receive(40_000, confirmed = true)
        wallet.sync()
        assertFalse(wallet.state.value.isOutOfDate)

        engine.serverReachable = false
        wallet.sync()
        assertTrue(wallet.state.value.isOutOfDate)
        assertEquals(40_000L, wallet.state.value.balance)
        assertEquals(1, wallet.state.value.transactions.size)

        engine.serverReachable = true
        wallet.sync()
        assertFalse(wallet.state.value.isOutOfDate)
    }

    @Test
    fun theReceiveTabPollsOnlyTheAddressItShows() = runBlocking {
        val wallet = createdWallet()
        val (receipts, job) = wallet.collectReceipts()
        val shown = checkNotNull(wallet.state.value.receiveAddress)

        val txid = engine.receive(12_000, index = shown.index)
        wallet.pollReceiveAddress(shown.index)
        assertEquals(listOf(shown.index), engine.addressSyncs)
        assertEquals(0, engine.syncCount)
        assertEquals(shown.address, wallet.state.value.transactions.single().address)
        // The address is used now, so the next visit gets a fresh one.
        assertEquals(shown.index + 1, wallet.state.value.receiveAddress?.index)

        engine.confirm(txid)
        wallet.pollReceiveAddress(shown.index)
        assertEquals(listOf(ReceivedPaymentEvent(12_000)), receipts)

        // A poll that fails changes nothing and says nothing.
        engine.serverReachable = false
        wallet.pollReceiveAddress(shown.index)
        assertFalse(wallet.state.value.isOutOfDate)
        job.cancel()
    }

    @Test
    fun useNewAddressStopsAtTwentyUnusedAddresses() = runBlocking {
        val wallet = createdWallet()
        assertTrue(wallet.state.value.canUseNewAddress)
        val revealed = (1..19).map { checkNotNull(wallet.useNewReceiveAddress()).index }
        assertEquals((1..19).toList(), revealed)
        assertFalse("twenty are unused now", wallet.state.value.canUseNewAddress)
        assertNull(wallet.useNewReceiveAddress())
        // Receive keeps the last one it was given.
        assertEquals(19, wallet.state.value.receiveAddress?.index)
    }

    /**
     * iOS keeps the address "Use new address" gave until it is used, across
     * tabs and launches: Receive does not go back to the lowest unused one
     * behind the person's back.
     */
    @Test
    fun aNewReceiveAddressIsKeptUntilItIsPaid() = runBlocking {
        val wallet = createdWallet()
        assertEquals(0, wallet.state.value.receiveAddress?.index)
        val fresh = checkNotNull(wallet.useNewReceiveAddress())
        assertEquals(1, fresh.index)
        assertEquals(fresh, wallet.state.value.receiveAddress)

        // A sync does not take it back to the lowest unused one.
        wallet.sync()
        assertEquals(fresh, wallet.state.value.receiveAddress)

        // Nor does the next launch.
        val relaunched = manager()
        relaunched.initialize()
        assertEquals(fresh, relaunched.state.value.receiveAddress)

        // Paid, it is let go of: the lowest unused one is shown again.
        engine.receive(10_000, index = 1)
        relaunched.sync()
        assertEquals(0, relaunched.state.value.receiveAddress?.index)
        assertNull(cache.pinnedReceiveIndex(BitcoinNetwork.Bitcoin.id))
    }

    @Test
    fun aNewReceiveAddressIsKeptForItsOwnNetwork() = runBlocking {
        val wallet = createdWallet()
        val fresh = checkNotNull(wallet.useNewReceiveAddress())

        // Signet has none of its own: its lowest unused address.
        wallet.setNetwork(BitcoinNetwork.Signet)
        assertEquals(0, wallet.state.value.receiveAddress?.index)

        // Back on Bitcoin, the one it was given is there again.
        wallet.setNetwork(BitcoinNetwork.Bitcoin)
        assertEquals(fresh, wallet.state.value.receiveAddress)

        // Replaced by another, which is kept in its place.
        val next = checkNotNull(wallet.useNewReceiveAddress())
        assertEquals(2, next.index)
        wallet.sync()
        assertEquals(next, wallet.state.value.receiveAddress)

        // A wallet deleted takes it with it.
        wallet.deleteWallet()
        assertNull(cache.pinnedReceiveIndex(BitcoinNetwork.Bitcoin.id))
    }

    @Test
    fun aSentPaymentIsInTheBalanceAndTheHistoryAtOnce() = runBlocking {
        val wallet = createdWallet()
        engine.receive(100_000, confirmed = true)
        wallet.sync()
        val syncsBefore = engine.syncCount

        val rates = checkNotNull(wallet.feeRates())
        val prepared = wallet.prepareSend(SendDraft(theirs, SendAmount.Exact(30_000)), rates)
        val normal = (prepared.getValue(FeeSpeed.Normal) as SendPreparation.Ready).prepared
        assertEquals(30_000L, normal.amountSats)
        assertEquals(30_000L + normal.feeSats, normal.totalSats)

        assertTrue(wallet.send(normal) is SendOutcome.Sent)
        assertEquals(1, engine.broadcastCount)
        assertEquals(100_000L - normal.totalSats, wallet.state.value.balance)
        val row = wallet.state.value.transactions.first { it.type == TransactionType.Outgoing }
        assertEquals(TransactionStatus.Pending, row.status)
        assertEquals(30_000L, row.amount)
        assertEquals(normal.feeSats, row.fee)
        assertEquals(theirs, row.address)
        assertEquals("no sync was needed for that", syncsBefore, engine.syncCount)
    }

    @Test
    fun aTransactionIsNeverBroadcastTwice() = runBlocking {
        val wallet = createdWallet()
        engine.receive(100_000, confirmed = true)
        wallet.sync()
        val rates = checkNotNull(wallet.feeRates())
        val prepared = wallet.prepareSend(SendDraft(theirs, SendAmount.Exact(30_000)), rates)
        val normal = (prepared.getValue(FeeSpeed.Normal) as SendPreparation.Ready).prepared
        val fast = (prepared.getValue(FeeSpeed.Fast) as SendPreparation.Ready).prepared

        assertTrue(wallet.send(normal) is SendOutcome.Sent)
        // The same review again, and the other speed built beside it.
        assertEquals(SendOutcome.Failed(SendFailure.Expired), wallet.send(normal))
        assertEquals(SendOutcome.Failed(SendFailure.Expired), wallet.send(fast))
        assertEquals(1, engine.broadcastCount)
        assertEquals(1, wallet.state.value.transactions.count { it.type == TransactionType.Outgoing })
    }

    @Test
    fun aRefusedPaymentSpendsNothing() = runBlocking {
        val wallet = createdWallet()
        engine.receive(100_000, confirmed = true)
        wallet.sync()
        val rates = checkNotNull(wallet.feeRates())
        val normal = (
            wallet.prepareSend(SendDraft(theirs, SendAmount.Exact(30_000)), rates)
                .getValue(FeeSpeed.Normal) as SendPreparation.Ready
            ).prepared
        engine.nextSendOutcome = { SendOutcome.Failed(SendFailure.Rejected) }

        assertEquals(SendOutcome.Failed(SendFailure.Rejected), wallet.send(normal))
        assertEquals(100_000L, wallet.state.value.balance)
        assertTrue(wallet.state.value.transactions.none { it.type == TransactionType.Outgoing })
    }

    @Test
    fun aPaymentWhoseOutcomeIsUnknownIsHeldAsPendingSoItsCoinsAreNotSpentAgain() = runBlocking {
        val wallet = createdWallet()
        engine.receive(100_000, confirmed = true)
        wallet.sync()
        val rates = checkNotNull(wallet.feeRates())
        val normal = (
            wallet.prepareSend(SendDraft(theirs, SendAmount.Exact(30_000)), rates)
                .getValue(FeeSpeed.Normal) as SendPreparation.Ready
            ).prepared
        engine.nextSendOutcome = { SendOutcome.Unconfirmed("f".repeat(64)) }

        assertTrue(wallet.send(normal) is SendOutcome.Unconfirmed)
        assertEquals(100_000L - normal.totalSats, wallet.state.value.balance)
        assertEquals(TransactionStatus.Pending, wallet.state.value.transactions.first { it.id == "f".repeat(64) }.status)
    }

    @Test
    fun maxSendsEverythingSpendableLessTheFeeOfEachSpeed() = runBlocking {
        val wallet = createdWallet()
        engine.receive(100_000, confirmed = true)
        wallet.sync()
        val rates = checkNotNull(wallet.feeRates())
        val prepared = wallet.prepareSend(SendDraft(theirs, SendAmount.Max), rates)
        FeeSpeed.entries.forEach { speed ->
            val send = (prepared.getValue(speed) as SendPreparation.Ready).prepared
            assertEquals(100_000L, send.totalSats)
            assertEquals(100_000L - send.feeSats, send.amountSats)
        }
        val fast = (prepared.getValue(FeeSpeed.Fast) as SendPreparation.Ready).prepared
        val slow = (prepared.getValue(FeeSpeed.Slow) as SendPreparation.Ready).prepared
        assertTrue(fast.amountSats < slow.amountSats)
    }

    @Test
    fun anAmountTheBalanceCannotCoverWithItsFeeAndADustAmountAreRefused() = runBlocking {
        val wallet = createdWallet()
        engine.receive(10_000, confirmed = true)
        wallet.sync()
        val rates = checkNotNull(wallet.feeRates())

        val tooMuch = wallet.prepareSend(SendDraft(theirs, SendAmount.Exact(10_000)), rates)
        assertEquals(SendPreparation.Failed(SendProblem.InsufficientFunds), tooMuch.getValue(FeeSpeed.Normal))
        assertEquals("Not enough bitcoin to cover the network fee", SendProblem.InsufficientFunds.message)

        val dust = wallet.prepareSend(SendDraft(theirs, SendAmount.Exact(100)), rates)
        assertEquals(SendPreparation.Failed(SendProblem.Dust), dust.getValue(FeeSpeed.Normal))
        assertEquals("Amount is too small to send", SendProblem.Dust.message)
    }

    @Test
    fun withoutFeeEstimatesThereAreNoRatesAndNoGuess() = runBlocking {
        val wallet = createdWallet()
        engine.feeRates = null
        assertNull(wallet.feeRates())
        engine.serverReachable = false
        assertNull(wallet.feeRates())
    }

    /** SHRINCSnet has one server, its own: no other is checked or saved for it. */
    @Test
    fun shrincsnetTakesNoOtherServer() = runBlocking {
        val wallet = createdWallet()
        wallet.setNetwork(BitcoinNetwork.Shrincsnet)
        assertEquals("https://mempool.shrincsnet.com/api", engine.serverUrl)
        engine.serverReachable = true
        assertEquals(WalletManager.ServerUpdateResult.Unreachable, wallet.updateServer("https://blockstream.info/signet/api"))
        assertTrue(settings.state.value.usesDefaultServer)
        assertEquals("https://mempool.shrincsnet.com/api", engine.serverUrl)
    }

    /**
     * Words made here have signed nowhere, so their SHRINCS key may keep a
     * counter. Words restored or entered from elsewhere never start one:
     * they may have signed on another phone.
     */
    @Test
    fun onlyWordsMadeHereStartASigningCounter() = runBlocking {
        createdWallet()
        assertEquals(listOf(FakeWalletEngine.TEST_MNEMONIC), engine.freshSeedsRegistered)

        val restored = manager()
        restored.initializeRestoredWallet("legal winner thank year wave sausage worth useful legal winner thank yellow")
        assertEquals(listOf(FakeWalletEngine.TEST_MNEMONIC), engine.freshSeedsRegistered)
    }

    /** Deleting a wallet on SHRINCSnet leaves the wallet on Bitcoin, as on Signet. */
    @Test
    fun deletingAWalletOnShrincsnetReturnsToBitcoin() = runBlocking {
        val wallet = createdWallet()
        wallet.setNetwork(BitcoinNetwork.Shrincsnet)
        wallet.deleteWallet()
        assertEquals(BitcoinNetwork.Bitcoin, settings.state.value.network)
        assertEquals(BitcoinNetwork.Bitcoin, wallet.state.value.network)
    }

    @Test
    fun aCustomServerIsCheckedBeforeItIsSaved() = runBlocking {
        val wallet = createdWallet()
        engine.serverReachable = false
        assertFalse(wallet.setServer("https://nobody.example.com/api"))
        assertTrue(settings.state.value.usesDefaultServer)
        assertEquals("https://blockstream.info/api", engine.serverUrl)

        engine.serverReachable = true
        assertTrue(wallet.setServer("https://esplora.example.com/api/"))
        assertEquals("https://esplora.example.com/api", settings.state.value.serverUrl)
        assertEquals("https://esplora.example.com/api", engine.serverUrl)

        // "Use default" needs no check.
        engine.serverReachable = false
        assertTrue(wallet.setServer(null))
        assertTrue(settings.state.value.usesDefaultServer)
        assertEquals("https://blockstream.info/api", engine.serverUrl)
    }

    /**
     * PRODUCT.md, Settings, Server: while the wallet is on the default
     * server and it does not answer, the backup is asked at once and kept
     * until it fails in its turn. The stored setting is not changed.
     */
    @Test
    fun theBackupIsAskedWhenTheWalletsServerDoesNotAnswerAndItsPaymentShows() = runBlocking {
        val wallet = createdWallet()
        engine.receive(50_000, confirmed = true)
        engine.deadServers += BLOCKSTREAM

        wallet.sync()

        assertEquals(50_000L, wallet.state.value.balance)
        assertEquals(1, wallet.state.value.transactions.size)
        assertFalse("one server answered, so nothing is wrong", wallet.state.value.isOutOfDate)
        assertEquals(listOf<String?>(BLOCKSTREAM, MEMPOOL), engine.serversAsked)
        assertEquals(MEMPOOL, wallet.standInServer)
        // The wallet's own server setting is untouched.
        assertEquals(BLOCKSTREAM, settings.state.value.serverUrl)
        assertTrue(settings.state.value.usesDefaultServer)
        assertNull(settingsStore.serverUrl(BitcoinNetwork.Bitcoin))

        // It stays with the backup: the server that failed is not asked again
        // while the backup answers.
        wallet.sync()
        assertEquals(listOf<String?>(BLOCKSTREAM, MEMPOOL, MEMPOOL), engine.serversAsked)

        // The backup fails in its turn: back to the wallet's own.
        engine.deadServers.clear()
        engine.deadServers += MEMPOOL
        wallet.sync()
        assertEquals(listOf<String?>(BLOCKSTREAM, MEMPOOL, MEMPOOL, MEMPOOL, BLOCKSTREAM), engine.serversAsked)
        assertNull(wallet.standInServer)
        assertFalse(wallet.state.value.isOutOfDate)
    }

    /**
     * A stand-in is kept only for a while: once it is five minutes old, the
     * wallet's own server is asked first again, so one bad moment does not
     * keep the wallet on the backup all session.
     */
    @Test
    fun aStandInGivesWayToTheWalletsOwnServerOnceItIsOld() = runBlocking {
        var now = 1_800_000_000_000L
        val wallet = WalletManager(
            secureStorage = storage,
            walletStore = cache,
            settingsManager = settings,
            engine = engine,
            syncsAutomatically = false,
            allowsDebugLaunch = true,
            nowMillis = { now },
            pauseBeforeScanRetry = {},
            scope = scope,
        ).also {
            it.initialize()
            it.initializeNewWalletForOnboarding(FakeWalletEngine.TEST_MNEMONIC)
            it.completeOnboarding()
        }
        engine.deadServers += BLOCKSTREAM
        wallet.sync()
        assertEquals(MEMPOOL, wallet.standInServer)

        // The wallet's own server answers again, but the stand-in is young: it is kept.
        engine.deadServers.clear()
        now += 4 * 60_000L
        wallet.sync()
        assertEquals(MEMPOOL, engine.serversAsked.last())
        assertEquals(MEMPOOL, wallet.standInServer)

        // Past five minutes the wallet's own server is asked first again.
        now += 2 * 60_000L
        wallet.sync()
        assertEquals(BLOCKSTREAM, engine.serversAsked.last())
        assertNull(wallet.standInServer)
        assertFalse(wallet.state.value.isOutOfDate)
    }

    @Test
    fun couldntReachTheServerMeansNeitherTheWalletsServerNorItsBackupAnswered() = runBlocking {
        val wallet = createdWallet()
        engine.deadServers += listOf(BLOCKSTREAM, MEMPOOL)

        wallet.sync()

        assertTrue(wallet.state.value.isOutOfDate)
        assertEquals(listOf<String?>(BLOCKSTREAM, MEMPOOL), engine.serversAsked)

        // Either one coming back is enough.
        engine.deadServers -= BLOCKSTREAM
        wallet.sync()
        assertFalse(wallet.state.value.isOutOfDate)
    }

    @Test
    fun withNoBackupTheWalletSaysItCannotReachTheServerAndNoOtherIsAsked() = runBlocking {
        val wallet = createdWallet()
        wallet.setNetwork(BitcoinNetwork.Regtest)
        engine.receive(50_000, confirmed = true)
        engine.deadServers += REGTEST

        wallet.sync()

        assertTrue(wallet.state.value.isOutOfDate)
        assertTrue(wallet.state.value.transactions.isEmpty())
        assertNull(wallet.standInServer)
        assertEquals("a server nobody chose was never asked", listOf<String?>(REGTEST), engine.serversAsked)
        assertEquals(REGTEST, engine.serverUrl)
    }

    @Test
    fun aServerTheUserChoseHasNoBackup() = runBlocking {
        assertEquals(listOf(MEMPOOL), WalletManager.standardBackupServers(BitcoinNetwork.Bitcoin, BLOCKSTREAM))
        assertEquals(listOf(MEMPOOL), WalletManager.standardBackupServers(BitcoinNetwork.Bitcoin, "$BLOCKSTREAM/"))
        assertEquals(
            listOf("https://mempool.space/signet/api"),
            WalletManager.standardBackupServers(BitcoinNetwork.Signet, "https://blockstream.info/signet/api"),
        )
        assertEquals(
            emptyList<String>(),
            WalletManager.standardBackupServers(BitcoinNetwork.Bitcoin, "https://my-own-server.example/api"),
        )
        // The backup is nobody's backup when it is the server someone chose.
        assertEquals(emptyList<String>(), WalletManager.standardBackupServers(BitcoinNetwork.Bitcoin, MEMPOOL))
        assertEquals(emptyList<String>(), WalletManager.standardBackupServers(BitcoinNetwork.Regtest, REGTEST))

        // And in the wallet: a chosen server that stops answering is the
        // only one asked.
        val own = "https://my-own-server.example/api"
        val wallet = createdWallet()
        assertTrue(wallet.setServer(own))
        engine.serversAsked.clear()
        engine.deadServers += own

        wallet.sync()

        assertTrue(wallet.state.value.isOutOfDate)
        assertEquals(listOf<String?>(own), engine.serversAsked)
        assertNull(wallet.standInServer)
        assertEquals(own, engine.serverUrl)
    }

    @Test
    fun feeRatesFallBackBetweenDefaultAndBackupButNeverOnACustomServer() = runBlocking {
        val wallet = createdWallet()
        val backupRates = FeeRates(mapOf(FeeSpeed.Fast to 3_000L, FeeSpeed.Normal to 1_500L, FeeSpeed.Slow to 500L))
        val primaryRates = FeeRates(mapOf(FeeSpeed.Fast to 4_000L, FeeSpeed.Normal to 2_000L, FeeSpeed.Slow to 750L))

        // Active server (default) has no fee estimates -> backup supplies them without moving standInServer.
        engine.feeRatesByServer[BLOCKSTREAM] = null
        engine.feeRatesByServer[MEMPOOL] = backupRates
        engine.serversAsked.clear()
        assertEquals(backupRates, wallet.feeRates())
        assertEquals(listOf<String?>(BLOCKSTREAM, MEMPOOL), engine.serversAsked)
        assertNull(wallet.standInServer)

        // Fail sync over onto the stand-in server, then have stand-in lack fee estimates -> own server supplies them.
        engine.deadServers += BLOCKSTREAM
        wallet.sync()
        assertEquals(MEMPOOL, wallet.standInServer)
        engine.deadServers.clear()
        engine.feeRatesByServer[MEMPOOL] = null
        engine.feeRatesByServer[BLOCKSTREAM] = primaryRates
        engine.serversAsked.clear()
        assertEquals(primaryRates, wallet.feeRates())
        assertEquals(listOf<String?>(MEMPOOL, BLOCKSTREAM), engine.serversAsked)
        assertEquals(MEMPOOL, wallet.standInServer)

        // A custom server never falls back to another server for fee estimates.
        val custom = "https://my-own-server.example/api"
        assertTrue(wallet.setServer(custom))
        engine.feeRatesByServer[custom] = null
        engine.serversAsked.clear()
        assertNull(wallet.feeRates())
        assertEquals(listOf<String?>(custom), engine.serversAsked)
    }

    /**
     * A new wallet session (delete, replace, network change, the user
     * saving a server) starts on the wallet's own server again.
     */
    @Test
    fun aNewWalletSessionStartsOnTheWalletsOwnServerAgain() = runBlocking {
        suspend fun WalletManager.fallBackToTheBackup() {
            engine.deadServers += BLOCKSTREAM
            sync()
            assertEquals(MEMPOOL, standInServer)
            assertEquals(MEMPOOL, engine.serverUrl)
            engine.deadServers.clear()
        }
        val wallet = createdWallet()

        // The network is changed, and changed back.
        wallet.fallBackToTheBackup()
        wallet.setNetwork(BitcoinNetwork.Signet)
        assertNull(wallet.standInServer)
        assertEquals("https://blockstream.info/signet/api", engine.serverUrl)
        wallet.setNetwork(BitcoinNetwork.Bitcoin)
        assertEquals(BLOCKSTREAM, engine.serverUrl)

        // The user saves a server, here the default again.
        wallet.fallBackToTheBackup()
        assertTrue(wallet.setServer(null))
        assertNull(wallet.standInServer)
        assertEquals(BLOCKSTREAM, engine.serverUrl)

        // The wallet is replaced.
        wallet.fallBackToTheBackup()
        wallet.initializeRestoredWallet(OTHER_MNEMONIC)
        assertNull(wallet.standInServer)
        assertEquals(BLOCKSTREAM, engine.serverUrl)

        // The wallet is deleted and a new one made.
        wallet.completeRestore()
        wallet.fallBackToTheBackup()
        wallet.deleteWallet()
        assertNull(wallet.standInServer)
        wallet.initializeNewWalletForOnboarding(FakeWalletEngine.TEST_MNEMONIC)
        assertEquals(BLOCKSTREAM, engine.serverUrl)
    }

    /**
     * The vault re-marks its move-back address while the wallet is deleted
     * under it: nothing is marked, and nothing is thrown.
     */
    @Test
    fun markingAVaultAddressAfterTheWalletIsDeletedChangesNothing() = runBlocking {
        val wallet = createdWallet()
        val address = checkNotNull(wallet.state.value.receiveAddress).address
        wallet.deleteWallet()

        wallet.markVaultReceiveAddressUsed(address)

        assertNull(wallet.state.value.receiveAddress)
    }

    @Test
    fun switchingNetworkOpensThatNetworksOwnWallet() = runBlocking {
        val wallet = createdWallet()
        engine.receive(40_000, confirmed = true)
        wallet.sync()
        engine.balanceSats = 0
        engine.transactions.clear()

        wallet.setNetwork(BitcoinNetwork.Signet)
        assertEquals(BitcoinNetwork.Signet, engine.network)
        assertEquals("https://blockstream.info/signet/api", engine.serverUrl)
        assertEquals(BitcoinNetwork.Signet, wallet.state.value.network)
        assertEquals(0L, wallet.state.value.balance)
        assertTrue(wallet.state.value.transactions.isEmpty())
        assertTrue(checkNotNull(wallet.state.value.receiveAddress).address.startsWith("tb1"))
    }

    /**
     * PRODUCT.md, Sync: after a sync the server did not answer, the wallet
     * tries again 15 seconds later, so "Couldn't reach the server" never sits
     * for minutes.
     */
    @Test
    fun afterASyncTheServerDidNotAnswerTheWalletTriesAgainFifteenSecondsLater() = runBlocking {
        val pauses = Pauses()
        val wallet = timedManager(pauses)
        wallet.onAppEnteredForeground()
        engine.serverReachable = false
        wallet.initialize()
        wallet.initializeNewWalletForOnboarding(FakeWalletEngine.TEST_MNEMONIC)
        wallet.completeOnboarding()

        pauses.awaitWaitOf(15_000)
        assertTrue(wallet.state.value.isOutOfDate)

        // Still no answer: it keeps asking at that pace.
        val asked = engine.serverQuestions
        pauses.pass()
        pauses.awaitWaitOf(15_000)
        assertEquals(asked + 1, engine.serverQuestions)
        assertTrue(wallet.state.value.isOutOfDate)

        // The server is back: the next try clears the notice, and the
        // wallet goes back to its ordinary pace.
        engine.serverReachable = true
        pauses.pass()
        pauses.awaitWaitOf(60_000)
        assertFalse(wallet.state.value.isOutOfDate)
    }

    /**
     * The schedule runs only while the app is on screen. Off screen Android
     * gives the app no network, so a schedule left running would fail every
     * 15 seconds and leave "Couldn't reach the server" showing; and coming
     * back syncs at once instead of waiting out a pause already under way.
     */
    @Test
    fun theWalletSyncsOnAScheduleOnlyWhileTheAppIsOnScreen() = runBlocking {
        val pauses = Pauses()
        val wallet = timedManager(pauses)
        engine.serverReachable = false
        // The process starts with the phone asleep: the wallet opens, but nothing is scheduled.
        wallet.initialize()
        wallet.initializeNewWalletForOnboarding(FakeWalletEngine.TEST_MNEMONIC)
        wallet.completeOnboarding()
        delay(200)
        assertTrue("no sync was scheduled off screen", pauses.isEmpty)
        assertEquals(0, engine.serverQuestions)
        assertFalse(wallet.state.value.isOutOfDate)

        // The phone is picked up: it syncs at once, then keeps its pace.
        wallet.onAppEnteredForeground()
        pauses.awaitWaitOf(15_000)
        assertEquals(1, engine.serverQuestions)

        // Put down again: the schedule stops where it is.
        wallet.onAppEnteredBackground()
        withTimeout(2_000) { while (!pauses.isEmpty) delay(5) }
        delay(100)
        assertEquals(1, engine.serverQuestions)

        // And picked up once more: a sync straight away, not after the old pause.
        engine.serverReachable = true
        wallet.onAppEnteredForeground()
        pauses.awaitWaitOf(60_000)
        assertEquals(2, engine.serverQuestions)
        assertFalse(wallet.state.value.isOutOfDate)
    }

    /**
     * PRODUCT.md, Sync: every 60 seconds while something is unconfirmed or
     * the wallet has no payments yet, and every 3 minutes otherwise.
     */
    @Test
    fun theWalletSyncsEveryMinuteWhileItWaitsOnSomethingAndEveryThreeOtherwise() = runBlocking {
        val pauses = Pauses()
        val wallet = timedManager(pauses)
        wallet.onAppEnteredForeground()
        wallet.initialize()
        wallet.initializeNewWalletForOnboarding(FakeWalletEngine.TEST_MNEMONIC)
        wallet.completeOnboarding()

        // Nothing in it yet: it is most likely waiting for its first payment.
        pauses.awaitWaitOf(60_000)
        assertTrue(wallet.state.value.transactions.isEmpty())

        // A payment that has its block: nothing to wait on.
        engine.receive(40_000, confirmed = true)
        pauses.pass()
        pauses.awaitWaitOf(180_000)
        assertEquals(40_000L, wallet.state.value.balance)

        // One on its way in: back to every minute until it confirms.
        val arriving = engine.receive(5_000)
        pauses.pass()
        pauses.awaitWaitOf(60_000)
        assertTrue(wallet.state.value.hasUnconfirmed)

        engine.confirm(arriving)
        pauses.pass()
        pauses.awaitWaitOf(180_000)
        assertFalse(wallet.state.value.hasUnconfirmed)
    }

    @Test
    fun theSyncPaceFollowsTheWalletAsItStands() {
        val settled = TransactionMapping.walletTransaction(
            FakeWalletEngine().run {
                receive(40_000, confirmed = true)
                transactions.single()
            },
            firstSeenMillis = null,
        )
        val arriving = TransactionMapping.walletTransaction(
            FakeWalletEngine().run {
                receive(5_000)
                transactions.single()
            },
            firstSeenMillis = 1_800_000_000_000L,
        )
        fun interval(state: WalletState) = WalletManager.syncIntervalMillis(state)

        assertEquals(60_000L, interval(WalletState()))
        assertEquals(180_000L, interval(WalletState(transactions = listOf(settled))))
        assertEquals(60_000L, interval(WalletState(transactions = listOf(settled, arriving))))
        // Not reaching the server outranks the rest, whatever the wallet holds.
        assertEquals(15_000L, interval(WalletState(isOutOfDate = true)))
        assertEquals(15_000L, interval(WalletState(transactions = listOf(settled), isOutOfDate = true)))
    }

    /**
     * PRODUCT.md, Sync: the wallet is never held while the server is waited
     * on. Deleting it answers at once, the sync that was waiting ends there,
     * and nothing is said about a wallet that is gone.
     */
    @Test
    fun deletingTheWalletDoesNotWaitForAServerThatNeverAnswers() = runBlocking {
        val wallet = createdWallet()
        engine.receive(40_000, confirmed = true)
        wallet.sync()
        engine.holdServerAnswers()
        val sync = scope.launch { wallet.sync() }
        assertEquals(1, engine.waitingForServer)

        withTimeout(1_000) { wallet.deleteWallet() }

        assertTrue(wallet.state.value.needsOnboarding)
        assertFalse(engine.isOpen)
        withTimeout(1_000) { sync.join() }
        assertEquals(0, engine.waitingForServer)
        assertFalse("a wallet that is gone cannot be out of date", wallet.state.value.isOutOfDate)
        assertEquals(0L, wallet.state.value.balance)
        assertTrue(wallet.state.value.transactions.isEmpty())
        assertEquals(0L, cache.balance)

        // A wallet made straight away is not kept waiting by the one before.
        engine.releaseServerAnswers()
        wallet.initializeNewWalletForOnboarding(FakeWalletEngine.TEST_MNEMONIC)
        wallet.completeOnboarding()
        val syncs = engine.syncCount
        withTimeout(1_000) { wallet.sync() }
        assertEquals(syncs + 1, engine.syncCount)
        assertFalse(wallet.state.value.isOutOfDate)
    }

    /**
     * PRODUCT.md, Sync: an answer that arrives for a wallet that has been
     * deleted or replaced is dropped. Here the answer is ready just as the
     * wallet moves to another network, and is heard of afterwards.
     */
    @Test
    fun anAnswerThatArrivesForAWalletThatWasReplacedIsNeverShown() = runBlocking {
        val wallet = createdWallet()
        val (events, collecting) = wallet.collectReceipts()
        val late = CompletableDeferred<Unit>()
        engine.beforeSyncReturns = {
            late.await()
            engine.receive(40_000, confirmed = true)
        }
        val sync = scope.launch { wallet.sync() }

        wallet.setNetwork(BitcoinNetwork.Signet)
        late.complete(Unit)
        withTimeout(1_000) { sync.join() }

        assertEquals(BitcoinNetwork.Signet, wallet.state.value.network)
        assertEquals(0L, wallet.state.value.balance)
        assertTrue(wallet.state.value.transactions.isEmpty())
        assertTrue("nothing is announced", events.isEmpty())
        assertFalse(wallet.state.value.isOutOfDate)
        // Nothing was written either.
        assertEquals(0L, cache.balance)
        assertTrue(cache.loadTransactions().isEmpty())
        collecting.cancel()
    }

    @Test
    fun aRestoreStillOwesItsScanWhenAnEarlierWalletsScanAnswersLate() = runBlocking {
        val wallet = manager()
        wallet.initialize()
        wallet.initializeRestoredWallet(FakeWalletEngine.TEST_MNEMONIC)
        wallet.completeRestore()
        engine.holdServerAnswers()
        val sync = scope.launch { wallet.sync() }
        assertEquals(1, engine.waitingForServer)

        // Another seed is restored over it while its scan waits on the server.
        wallet.initializeRestoredWallet(OTHER_MNEMONIC)
        withTimeout(1_000) { sync.join() }

        assertTrue(
            "the new wallet's own scan is still owed",
            BitcoinNetwork.Bitcoin.id in cache.pendingFullScanNetworks,
        )
        assertFalse(wallet.state.value.isOutOfDate)
    }

    @Test
    fun aServerCheckThatEndsAfterTheWalletMovedSavesNothing() = runBlocking {
        val wallet = createdWallet()
        engine.holdServerAnswers()
        val saved = scope.async { wallet.setServer("https://esplora.example.com/api") }
        assertEquals(1, engine.waitingForServer)

        wallet.setNetwork(BitcoinNetwork.Signet)

        assertFalse(withTimeout(1_000) { saved.await() })
        assertTrue(settings.state.value.usesDefaultServer)
        wallet.setNetwork(BitcoinNetwork.Bitcoin)
        assertTrue(settings.state.value.usesDefaultServer)
    }

    @Test
    fun deletingTheWalletRemovesTheSeedTheStoreAndTheCache() = runBlocking {
        val wallet = createdWallet()
        engine.receive(40_000, confirmed = true)
        wallet.sync()

        wallet.deleteWallet()
        assertFalse(storage.contains(StorageKeys.secureWalletMnemonic))
        assertFalse(engine.isOpen)
        assertEquals(0L, cache.balance)
        assertTrue(cache.loadTransactions().isEmpty())
        assertTrue(wallet.state.value.needsOnboarding)
        assertEquals(0L, wallet.state.value.balance)
        assertFalse(settingsStore.onboardingCompleted)
    }

    @Test
    fun aDebugLaunchPutsTheWalletInAKnownState() = runBlocking {
        val wallet = manager()
        wallet.initialize()
        wallet.applyDebugLaunch(
            DebugLaunch(
                network = BitcoinNetwork.Regtest,
                serverUrl = "http://10.0.2.2:3002",
                mnemonic = FakeWalletEngine.TEST_MNEMONIC,
            ),
        )
        assertFalse(wallet.state.value.needsOnboarding)
        assertEquals(BitcoinNetwork.Regtest, engine.network)
        assertEquals("http://10.0.2.2:3002", engine.serverUrl)
        assertEquals(FakeWalletEngine.TEST_MNEMONIC, engine.mnemonic)
        assertTrue("a seeded wallet is scanned like a restored one", BitcoinNetwork.Regtest.id in cache.pendingFullScanNetworks)
    }

    @Test
    fun aDebugLaunchCanShowMadeUpActivityThatIsNeverSyncedOverOrSaved() = runBlocking {
        val wallet = createdWallet()
        engine.receive(40_000, confirmed = true)
        wallet.sync()
        val syncs = engine.syncCount

        wallet.applyDebugLaunch(DebugLaunch(sample = SampleActivity.Worst))
        assertEquals(SampleActivityData.ALL_THE_BITCOIN, wallet.state.value.balance)
        assertEquals(6, wallet.state.value.transactions.size)
        assertFalse(wallet.state.value.isOutOfDate)

        // Nothing made up is saved: the next launch shows the real wallet.
        assertEquals(40_000L, cache.balance)
        assertEquals(1, cache.loadTransactions().size)

        // And the wallet is not synced over it, however it is asked.
        wallet.sync()
        wallet.refresh()
        wallet.pollReceiveAddress(0)
        wallet.onAppEnteredForeground()
        assertEquals(syncs, engine.syncCount)
        assertEquals(0, engine.fullScanCount)
        assertTrue(engine.addressSyncs.isEmpty())
        assertEquals(SampleActivityData.ALL_THE_BITCOIN, wallet.state.value.balance)

        // The address under it is still the wallet's own.
        val fresh = checkNotNull(wallet.useNewReceiveAddress())
        assertEquals(engine.address(fresh.index), fresh.address)
        assertEquals(SampleActivityData.ALL_THE_BITCOIN, wallet.state.value.balance)
        assertEquals(6, wallet.state.value.transactions.size)
        assertEquals(40_000L, cache.balance)
    }

    /**
     * PRODUCT.md, Networks: a build that does not offer Regtest opens a
     * wallet left on it on Bitcoin, and never shows what it cached for it.
     */
    @Test
    fun aReleaseBuildOpensAWalletLeftOnRegtestOnBitcoin() = runBlocking {
        val debug = createdWallet()
        debug.setNetwork(BitcoinNetwork.Regtest)
        engine.receive(50_000, confirmed = true)
        debug.sync()
        assertEquals(50_000L, cache.balance)
        // The chain the release build will see holds nothing for this seed.
        engine.balanceSats = 0
        engine.transactions.clear()

        val releaseSettings = SettingsManager(settingsStore, offersRegtest = false)
        val release = WalletManager(
            secureStorage = storage,
            walletStore = cache,
            settingsManager = releaseSettings,
            engine = engine,
            syncsAutomatically = false,
            nowMillis = { 1_800_000_000_000L },
            scope = scope,
        )
        val balances = CopyOnWriteArrayList<Long>()
        val watching = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            release.state.collect { balances += it.balance }
        }
        release.initialize()
        watching.cancel()

        assertEquals(BitcoinNetwork.Bitcoin, release.state.value.network)
        assertEquals(BitcoinNetwork.Bitcoin, engine.network)
        assertEquals("https://blockstream.info/api", engine.serverUrl)
        assertEquals(BitcoinNetwork.Bitcoin.id, settingsStore.networkId)
        assertFalse("Regtest's balance was never shown as Bitcoin's", 50_000L in balances)
        assertTrue(release.state.value.transactions.isEmpty())

        // And Regtest cannot be chosen.
        release.setNetwork(BitcoinNetwork.Regtest)
        assertEquals(BitcoinNetwork.Bitcoin, release.state.value.network)
        assertEquals(BitcoinNetwork.Bitcoin, engine.network)
    }

    /**
     * After a send, the sync waits two seconds, for the server to take in
     * what it just accepted (iOS `send`).
     */
    @Test
    fun theSyncAfterASendWaitsForTheServerToHaveThePayment() = runBlocking {
        val pause = CompletableDeferred<Unit>()
        var pausing = false
        val wallet = WalletManager(
            secureStorage = storage,
            walletStore = cache,
            settingsManager = settings,
            engine = engine,
            syncsAutomatically = true,
            nowMillis = { 1_800_000_000_000L },
            pauseAfterSend = {
                pausing = true
                pause.await()
            },
            backupServers = { _, _ -> emptyList() },
            scope = scope,
        ).also {
            // Off screen, so no timed sync runs beside the one this is about.
            it.initialize()
            it.initializeNewWalletForOnboarding(FakeWalletEngine.TEST_MNEMONIC)
            it.completeOnboarding()
        }
        engine.receive(100_000, confirmed = true)
        wallet.sync()
        val syncsBefore = engine.syncCount
        val rates = checkNotNull(wallet.feeRates())
        val prepared = wallet.prepareSend(SendDraft(theirs, SendAmount.Exact(30_000)), rates)
        val normal = (prepared.getValue(FeeSpeed.Normal) as SendPreparation.Ready).prepared

        assertTrue(wallet.send(normal) is SendOutcome.Sent)
        assertTrue("the sync is waiting", pausing)
        assertEquals("and has not asked yet", syncsBefore, engine.syncCount)

        pause.complete(Unit)
        withTimeout(1_000) { while (engine.syncCount == syncsBefore) delay(5) }
        assertEquals(syncsBefore + 1, engine.syncCount)
        assertEquals(2_000L, WalletManager.SYNC_AFTER_SEND_MS)
    }

    @Test
    fun aReleaseBuildIgnoresADebugLaunch() = runBlocking {
        val release = releaseManager()
        release.initialize()
        release.applyDebugLaunch(
            DebugLaunch(
                network = BitcoinNetwork.Regtest,
                mnemonic = FakeWalletEngine.TEST_MNEMONIC,
                sample = SampleActivity.Worst,
            ),
        )
        assertTrue(release.state.value.needsOnboarding)
        assertEquals(BitcoinNetwork.Bitcoin, release.state.value.network)
        assertEquals(null, settingsStore.networkId)
        assertFalse(storage.contains(StorageKeys.secureWalletMnemonic))
        assertFalse(engine.isOpen)
        assertTrue(release.state.value.transactions.isEmpty())
    }

    /**
     * The network choice is offered in every build (PRODUCT.md, Networks): a
     * release build's wallet moves to the chosen network, syncs there with
     * that network's server, and is on it again at the next launch.
     */
    @Test
    fun aReleaseBuildCanSwitchNetworkSyncThereAndComeBackToItNextLaunch() = runBlocking {
        val release = releaseManager()
        release.initialize()
        release.initializeNewWalletForOnboarding(FakeWalletEngine.TEST_MNEMONIC)
        release.completeOnboarding()

        release.setNetwork(BitcoinNetwork.Regtest)
        assertEquals(BitcoinNetwork.Regtest, release.state.value.network)
        assertEquals(BitcoinNetwork.Regtest, engine.network)
        assertEquals("http://10.0.2.2:3000", engine.serverUrl)
        assertEquals("regtest", settingsStore.networkId)
        assertTrue(checkNotNull(release.state.value.receiveAddress).address.startsWith("bcrt1"))

        engine.receive(40_000, confirmed = true)
        release.sync()
        assertEquals(40_000L, release.state.value.balance)
        assertFalse(release.state.value.isOutOfDate)

        // The next launch reads the stored choice and opens that wallet.
        val nextLaunch = WalletManager(
            secureStorage = storage,
            walletStore = cache,
            settingsManager = SettingsManager(settingsStore),
            engine = engine,
            syncsAutomatically = false,
            scope = scope,
        )
        nextLaunch.initialize()
        assertEquals(BitcoinNetwork.Regtest, nextLaunch.state.value.network)
        assertEquals(BitcoinNetwork.Regtest, engine.network)
        assertEquals(40_000L, nextLaunch.state.value.balance)
    }

    @Test
    fun aSeedPhraseWithABadChecksumIsRefused() = runBlocking {
        val wallet = manager()
        wallet.initialize()
        assertTrue(wallet.validateMnemonic("  ${FakeWalletEngine.TEST_MNEMONIC.uppercase()}  "))
        assertFalse(wallet.validateMnemonic(FakeWalletEngine.INVALID_CHECKSUM_MNEMONIC))
        assertFalse(wallet.validateMnemonic("abandon abandon"))
        try {
            wallet.initializeRestoredWallet(FakeWalletEngine.INVALID_CHECKSUM_MNEMONIC)
            fail("an invalid seed phrase was installed")
        } catch (_: IllegalArgumentException) {
        }
        assertFalse(storage.contains(StorageKeys.secureWalletMnemonic))
    }

    @Test
    fun deleteWalletRemovesMnemonicBeforeInvokingDeletionHook() = runBlocking {
        var mnemonicPresentDuringHook: Boolean? = null
        var hookCalls = 0
        val wallet = WalletManager(
            secureStorage = storage,
            walletStore = cache,
            settingsManager = settings,
            engine = engine,
            syncsAutomatically = false,
            scope = scope,
        ).apply {
            onWalletDeleted = {
                hookCalls += 1
                mnemonicPresentDuringHook = storage.contains(StorageKeys.secureWalletMnemonic)
            }
        }
        wallet.initialize()
        wallet.initializeNewWalletForOnboarding(FakeWalletEngine.TEST_MNEMONIC)
        wallet.completeOnboarding()
        assertTrue(storage.contains(StorageKeys.secureWalletMnemonic))

        wallet.deleteWallet()

        assertEquals(1, hookCalls)
        assertEquals(false, mnemonicPresentDuringHook)
        assertFalse(storage.contains(StorageKeys.secureWalletMnemonic))
    }

    @Test
    fun deletingWalletOnSignetResetsNetworkBackToBitcoin() = runBlocking {
        val wallet = createdWallet()
        wallet.setNetwork(BitcoinNetwork.Signet)
        assertEquals(BitcoinNetwork.Signet, wallet.state.value.network)

        wallet.deleteWallet()

        assertEquals(BitcoinNetwork.Bitcoin, wallet.state.value.network)
        assertEquals(BitcoinNetwork.Bitcoin, settings.state.value.network)
    }

    /**
     * Stands in for the clock between timed syncs: it notes how long the
     * wallet asked to wait, and the wait lasts until the test lets it pass.
     */
    private class Pauses {
        private val waiting = CopyOnWriteArrayList<Pair<Long, CompletableDeferred<Unit>>>()

        suspend fun pause(milliseconds: Long) {
            val wait = milliseconds to CompletableDeferred<Unit>()
            waiting += wait
            try {
                wait.second.await()
            } finally {
                waiting -= wait
            }
        }

        /** No wait is under way: nothing is scheduled. */
        val isEmpty: Boolean get() = waiting.isEmpty()

        /** Returns once the wallet has settled into one wait of [milliseconds]. */
        suspend fun awaitWaitOf(milliseconds: Long) {
            try {
                withTimeout(2_000) {
                    while (waiting.map { it.first } != listOf(milliseconds)) delay(5)
                }
            } catch (timeout: TimeoutCancellationException) {
                fail("expected one wait of $milliseconds ms, found ${waiting.map { it.first }}")
            }
        }

        /** The wait in progress runs out. */
        suspend fun pass() {
            val passed = waiting.toList()
            passed.forEach { it.second.complete(Unit) }
            withTimeout(2_000) { while (waiting.any { it in passed }) delay(5) }
        }
    }

    private companion object {
        const val BLOCKSTREAM = "https://blockstream.info/api"
        const val MEMPOOL = "https://mempool.space/api"
        const val REGTEST = "http://10.0.2.2:3000"

        /** A second valid seed phrase, for a wallet that replaces another. */
        const val OTHER_MNEMONIC = "legal winner thank year wave sausage worth useful legal winner thank yellow"

        /** Seeds for Create to hand out, in turn. */
        const val FIRST_SEED = "zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo wrong"
        const val SECOND_SEED = OTHER_MNEMONIC
    }
}
