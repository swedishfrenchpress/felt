package com.swedishfrenchpress.felt.Core.Vault

import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.Bitcoin.FeeRates
import com.swedishfrenchpress.felt.Core.Bitcoin.FeeSpeed
import com.swedishfrenchpress.felt.Core.Bitcoin.RawBroadcastOutcome
import com.swedishfrenchpress.felt.Core.Bitcoin.ScriptCoin
import com.swedishfrenchpress.felt.Core.Bitcoin.SendAmount
import com.swedishfrenchpress.felt.Core.Bitcoin.SendDraft
import com.swedishfrenchpress.felt.Core.Bitcoin.SendOutcome
import com.swedishfrenchpress.felt.Core.Bitcoin.SendPreparation
import com.swedishfrenchpress.felt.Core.ReceivedPaymentEvent
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.Vault.VaultManager.Companion.toHex
import com.swedishfrenchpress.felt.Core.WalletManager
import com.swedishfrenchpress.felt.testing.FakeWalletEngine
import com.swedishfrenchpress.felt.testing.MemorySecureStorage
import com.swedishfrenchpress.felt.testing.MemorySettings
import com.swedishfrenchpress.felt.testing.MemoryVaultStore
import com.swedishfrenchpress.felt.testing.MemoryWalletCache
import com.swedishfrenchpress.felt.vaultkit.Vault
import com.swedishfrenchpress.felt.vaultkit.VaultDestination
import com.swedishfrenchpress.felt.vaultkit.VaultEntropy
import com.swedishfrenchpress.felt.vaultkit.VaultFunding
import com.swedishfrenchpress.felt.vaultkit.VaultLevel
import com.swedishfrenchpress.felt.vaultkit.VaultNetwork
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rules the vault's manager keeps (docs/product/VAULT.md, and the engine's
 * "What the app has to get right"): one vault at a time, each used once; its
 * state read from the wallet's own transactions; one spend, decided once,
 * saved before it is sent and sent again as it is.
 *
 * The wallet is the real `WalletManager` over a chain in memory, and the
 * engine is the real one, at level 64 so that a search takes a moment and not
 * minutes. The app's level is 80: only the length of the search differs.
 */
class VaultManagerTest {
    private val engine = FakeWalletEngine()
    private val storage = MemorySecureStorage()
    private val settings = SettingsManager(MemorySettings())
    private val store = MemoryVaultStore()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val wallet = WalletManager(
        secureStorage = storage,
        walletStore = MemoryWalletCache(),
        settingsManager = settings,
        engine = engine,
        syncsAutomatically = false,
        nowMillis = { NOW },
        scope = scope,
    )

    @After
    fun tearDown() = scope.cancel()

    private fun manager(
        level: VaultLevel = VaultLevel.LEVEL_64,
        store: VaultRecordStore = this.store,
    ) = VaultManager(
        wallet = wallet,
        store = store,
        level = level,
        scope = scope,
        // Only the search runs on threads of its own: everything else
        // happens where it is asked for, so a test reads what it just caused.
        workContext = Dispatchers.Unconfined,
        nowMillis = { now },
        monotonicMillis = { now },
    ).also { it.start() }

    /** The vault's clock, which a test moves on with [theFeesOnScreenGrowOld]. */
    @Volatile
    private var now = NOW

    /** Time passes until the fees the vault last loaded are too old to pay by. */
    private fun theFeesOnScreenGrowOld() {
        now += VaultManager.RATES_MAX_AGE_MS + 1
    }

    /** A wallet with [sats] in it, confirmed, and fees of [fastSatPerVb] at the fast speed. */
    private suspend fun fundedWallet(sats: Long = 200_000L, fastSatPerVb: Double = 2.0) {
        fees(fastSatPerVb)
        wallet.initialize()
        wallet.initializeNewWalletForOnboarding(WORDS)
        wallet.completeOnboarding()
        engine.receive(sats, confirmed = true)
        wallet.sync()
    }

    private fun fees(fastSatPerVb: Double, normalSatPerVb: Double = 1.0) {
        engine.feeRates = FeeRates(
            mapOf(
                FeeSpeed.Fast to (fastSatPerVb * 250).toLong(),
                FeeSpeed.Normal to (normalSatPerVb * 250).toLong(),
                FeeSpeed.Slow to 250L,
            ),
        )
    }

    /** The vault of the test's words on mainnet, made here from the words alone. */
    private fun vaultOfTheWords(index: Int, level: VaultLevel = VaultLevel.LEVEL_64, network: VaultNetwork = VaultNetwork.BITCOIN) =
        Vault(VaultEntropy.fromWords(WORDS, network, index), level, network)

    /** Pays [sats] into the vault, as the Send screen does, and returns the payment's ID. */
    private suspend fun moveIn(vault: VaultManager, sats: Long, speed: FeeSpeed = FeeSpeed.Normal): String {
        val address = checkNotNull(vault.state.value.addressForMovingIn) { "The vault takes no payment now." }
        val rates = checkNotNull(wallet.feeRates())
        val prepared = (wallet.prepareSend(SendDraft(address, SendAmount.Exact(sats)), rates).getValue(speed) as SendPreparation.Ready).prepared
        val sent = wallet.send(prepared) as SendOutcome.Sent
        return sent.txid
    }

    private suspend fun confirm(txid: String) {
        engine.confirm(txid)
        wallet.sync()
    }

    /** A vault holding [sats], in a block. */
    private suspend fun protectedVault(vault: VaultManager, sats: Long = 20_000L): String {
        val txid = moveIn(vault, sats)
        confirm(txid)
        assertEquals(VaultStatus.Stage.Protected, vault.state.value.status?.stage)
        return txid
    }

    private suspend fun VaultManager.await(what: String, condition: (VaultState) -> Boolean): VaultState = try {
        withTimeout(60_000) { state.first(condition) }
    } catch (error: Exception) {
        throw AssertionError("Timed out waiting for $what. The vault is ${state.value}", error)
    }

    /**
     * Moves back and waits until the attempt is over, one way or the other.
     * The search leaves the attempt on a thread of its own, which goes on
     * looking at the wallet after the result shows. Waiting for it to end
     * keeps what the test does next from running at the same time.
     */
    private suspend fun VaultManager.moveBackAndWait(): VaultState {
        val before = engine.rawBroadcasts.size
        val others = scope.coroutineContext.job.children.toSet()
        moveBack()
        val attempt = scope.coroutineContext.job.children.filter { it !in others }.toList()
        val ended = await("the attempt to move back to end") { current ->
            val stage = current.status?.stage
            val sent = stage == VaultStatus.Stage.MovingOut && current.status?.payment != null
            val refused = stage == VaultStatus.Stage.Protected && current.errorMessage != null
            sent || refused || (stage == null && engine.rawBroadcasts.size > before)
        }
        withTimeout(60_000) { attempt.joinAll() }
        return ended
    }

    private fun expectedFee(vault: Vault, fastSatPerVb: Double): Long {
        val size = vault.spendVirtualSize(VaultDestination.Address(checkNotNull(wallet.state.value.receiveAddress).address))
        return Math.ceil(maxOf(fastSatPerVb, 2.0) * size).toLong()
    }

    // region The vault and its words

    @Test
    fun theVaultIsTheOneTheWalletsWordsGive() = runBlocking<Unit> {
        fundedWallet()
        val vault = manager()

        assertEquals(vaultOfTheWords(index = 0).address, vault.state.value.address)
        assertNull(vault.state.value.status)
        // The same as the iPhone app's call, by the engine's pinned vector.
        assertEquals(
            "ae83ca99e4f5bfa7dc2f3145e9b76a055606de10445fb27077c08e2c4f3a8338",
            VaultManager.entropy(WORDS, BitcoinNetwork.Bitcoin, 0).toHex(),
        )
        assertEquals(VaultLevel.LEVEL_80, VaultManager.LEVEL)
    }

    @Test
    fun aWalletThatIsNotOpenHasNoVault() = runBlocking<Unit> {
        val vault = manager()
        assertEquals(VaultState(), vault.state.value)
        vault.moveBack()
        assertEquals(VaultState(), vault.state.value)

        fundedWallet()
        assertNotNull(vault.state.value.address)

        wallet.deleteWallet()
        assertEquals(VaultState(), vault.state.value)
    }

    @Test
    fun everyNetworkHasItsOwnVault() = runBlocking<Unit> {
        fundedWallet()
        val vault = manager()
        protectedVault(vault)
        val onBitcoin = vault.state.value.address

        wallet.setNetwork(BitcoinNetwork.Signet)

        assertEquals(vaultOfTheWords(index = 0, network = VaultNetwork.SIGNET).address, vault.state.value.address)
        assertNotEquals(onBitcoin, vault.state.value.address)
        assertNull("Signet's vault holds nothing", vault.state.value.status)
    }

    // endregion

    // region The fee and the least amount

    @Test
    fun theFeeIsTheFastRateAndNeverUnderTwoSatsAVirtualByte() {
        fun rates(fast: Double) = FeeRates(
            mapOf(FeeSpeed.Fast to Math.ceil(fast * 250).toLong(), FeeSpeed.Normal to 250L, FeeSpeed.Slow to 250L),
        )
        assertEquals(2.0, VaultManager.MINIMUM_FEE_RATE, 0.0)
        // Under the floor, the floor.
        assertEquals(2_122L, VaultManager.fee(rates(1.0), 1_061))
        assertEquals(2_122L, VaultManager.fee(rates(2.0), 1_061))
        // Over it, the fast rate, rounded up to a whole satoshi.
        assertEquals(2_653L, VaultManager.fee(rates(2.5), 1_061))
        assertEquals(21_220L, VaultManager.fee(rates(20.0), 1_061))
        assertEquals(1_072L, VaultManager.fee(rates(1.01), 536))
    }

    @Test
    fun theLeastToMoveInIsTenThousandSatOrThreeTimesTheFee() = runBlocking<Unit> {
        fundedWallet(fastSatPerVb = 1.0)
        val vault = manager()
        val fee = expectedFee(vaultOfTheWords(0), fastSatPerVb = 1.0)

        assertEquals(fee, vault.state.value.feeEstimate)
        assertTrue("three times $fee is under the floor", fee * 3 < 10_000L)
        assertEquals(10_000L, vault.state.value.minimumAmount)
        assertEquals(10_000L, VaultState().minimumAmount)
        assertEquals(63_660L, VaultState(feeEstimate = 21_220L).minimumAmount)
        assertEquals(10_002L, VaultState(feeEstimate = 3_334L).minimumAmount)
    }

    @Test
    fun whenFeesAreHighTheLeastToMoveInIsThreeTimesTheFee() = runBlocking<Unit> {
        fundedWallet(fastSatPerVb = 20.0)
        val vault = manager()
        val fee = expectedFee(vaultOfTheWords(0), fastSatPerVb = 20.0)

        assertEquals(fee, vault.state.value.feeEstimate)
        assertEquals(fee * 3, vault.state.value.minimumAmount)
    }

    // endregion

    // region Its state is read from the wallet's transactions

    @Test
    fun nothingMayBePaidInUntilTheWalletsRecordsWereRead() = runBlocking<Unit> {
        val vault = manager()
        assertNull(vault.state.value.addressForMovingIn)

        fundedWallet()

        assertTrue(vault.state.value.isKnownEmpty)
        assertEquals(vault.state.value.address, vault.state.value.addressForMovingIn)
        assertTrue(vault.state.value.isVault(checkNotNull(vault.state.value.address)))
        assertFalse(vault.state.value.isVault(engine.address(0)))
    }

    @Test
    fun aPaymentInShowsAsMovingInThenProtected() = runBlocking<Unit> {
        fundedWallet()
        val vault = manager()

        val txid = moveIn(vault, 20_000L)

        val movingIn = checkNotNull(vault.state.value.status)
        assertEquals(VaultStatus.Stage.MovingIn, movingIn.stage)
        assertEquals(20_000L, movingIn.amount)
        assertEquals(0, movingIn.lifeStop)
        assertNull(movingIn.spendId)
        // The payment a block is waited for, as its receipt would show it.
        val payment = checkNotNull(movingIn.payment)
        assertEquals(txid, payment.id)
        assertEquals(wallet.state.value.transactions.first { it.id == txid }.fee, payment.fee)
        assertTrue(payment.fee > 0)
        assertEquals(wallet.state.value.transactions.first { it.id == txid }.dateEpochMillis, payment.sentAtMillis)
        // Paid at the normal rate: about an hour.
        assertEquals(60 * 60 * 1000L, payment.usualWaitMillis)

        confirm(txid)

        val safe = checkNotNull(vault.state.value.status)
        assertEquals(VaultStatus.Stage.Protected, safe.stage)
        assertEquals(1, safe.lifeStop)
        assertNull("nothing is waited for", safe.payment)
        assertEquals(expectedFee(vaultOfTheWords(0), 2.0), safe.fee)
        assertEquals(20_000L - safe.fee, safe.received)
        assertEquals(VaultLevel.LEVEL_64.expectedTries, safe.expectedTries, 0.0)
    }

    @Test
    fun aVaultTakesOnePayment() = runBlocking<Unit> {
        fundedWallet()
        val vault = manager()
        val address = checkNotNull(vault.state.value.addressForMovingIn)

        val txid = moveIn(vault, 20_000L)

        assertNull("moving in", vault.state.value.addressForMovingIn)
        assertTrue(vault.state.value.isVault(address))
        assertFalse(vault.state.value.isKnownEmpty)
        confirm(txid)
        assertNull("protected", vault.state.value.addressForMovingIn)
    }

    @Test
    fun onlyTheVaultsNumberIsKeptUntilMovingBackBegins() = runBlocking<Unit> {
        fundedWallet()
        val vault = manager()
        protectedVault(vault)

        assertTrue("nothing was written: ${store.writes}", store.writes.isEmpty())

        // Another start of the app, and then another phone: the same state,
        // from the wallet's transactions alone.
        val restarted = manager()
        assertEquals(vault.state.value.status, restarted.state.value.status)
        val elsewhere = manager(store = MemoryVaultStore())
        assertEquals(VaultStatus.Stage.Protected, elsewhere.state.value.status?.stage)
        assertEquals(20_000L, elsewhere.state.value.status?.amount)
    }

    // endregion

    // region Moving back

    @Test
    fun movingBackDecidesItsSpendSavesItThenSendsIt() = runBlocking<Unit> {
        fundedWallet(fastSatPerVb = 3.0)
        val vault = manager()
        val funding = protectedVault(vault, sats = 20_000L)
        val receiveBefore = checkNotNull(wallet.state.value.receiveAddress).address
        val fee = expectedFee(vaultOfTheWords(0), fastSatPerVb = 3.0)
        val balanceBefore = wallet.state.value.balance

        // What is on disk at the moment the spend is handed to the server.
        var keptWhenSent: VaultRecord? = null
        engine.beforeRawBroadcast = { keptWhenSent = store.record }

        val sent = vault.moveBackAndWait()

        val raw = engine.rawBroadcasts.single()
        val destination = checkNotNull(store.record?.destination)
        assertNotEquals("move-back uses its own address, not Receive's", receiveBefore, destination)
        assertEquals("Receive's address stays unused", receiveBefore, wallet.state.value.receiveAddress?.address)
        assertEquals("the spend is saved before it is sent", raw.toHex(), keptWhenSent?.spendHex)
        val expectedSpendId = checkNotNull(sent.status?.spendId)
        assertEquals(
            VaultRecord(index = 0, destination = destination, fee = fee, spendHex = raw.toHex(), spendId = expectedSpendId),
            store.record,
        )
        // The request was kept before the search, and the spend added to it.
        assertEquals(
            listOf(
                VaultRecord(0, destination, fee),
                VaultRecord(0, destination, fee, raw.toHex(), spendId = expectedSpendId),
            ),
            store.writes,
        )
        // It is the spend the engine gives for that request, and it passes the engine's check.
        val made = vaultOfTheWords(0)
        val coin = VaultFunding.of(funding, 0u, 20_000uL)
        made.check(raw, coin, VaultDestination.Address(destination), fee.toULong())
        assertEquals(made.spend(coin, VaultDestination.Address(destination), fee.toULong()).rawTransactionHex, raw.toHex())

        // On its way: the wallet sees the spend, which pays it.
        val status = checkNotNull(sent.status)
        assertEquals(VaultStatus.Stage.MovingOut, status.stage)
        assertEquals(2, status.lifeStop)
        assertNull(sent.errorMessage)
        val spendId = checkNotNull(status.spendId)
        assertEquals(spendId, status.payment?.id)
        assertEquals(fee, status.payment?.fee)
        assertEquals(fee, status.fee)
        assertEquals(20_000L - fee, status.received)
        // It paid the fast rate: about ten minutes.
        assertEquals(10 * 60 * 1000L, status.payment?.usualWaitMillis)
        val arriving = wallet.state.value.transactions.first { it.id == spendId }
        assertEquals(20_000L - fee, arriving.amount)
        assertTrue(arriving.isPendingIncoming)

        // In a block: back in the wallet, and still on screen until Done.
        confirm(spendId)
        assertEquals(VaultStatus.Stage.MovedOut, vault.state.value.status?.stage)
        assertEquals(3, vault.state.value.status?.lifeStop)
        assertEquals(balanceBefore + 20_000L - fee, wallet.state.value.balance)
        wallet.sync()
        assertEquals("a sync does not take the result away", VaultStatus.Stage.MovedOut, vault.state.value.status?.stage)

        vault.finish()
        vault.await("the next vault") { it.status == null && it.isKnownEmpty }
    }

    @Test
    fun espressoIsHandedTheVaultFromItsSpendOnAndEarlierVaultsOnceARun() = runBlocking<Unit> {
        fundedWallet()
        val memory = object : EspressoStore {
            val values = mutableMapOf<String, String>()
            override fun read(key: String): String? = values[key]
            override fun write(key: String, value: String) {
                values[key] = value
            }
        }
        val noNetwork = EspressoLoader { throw java.io.IOException("no network in this test") }
        val espresso = EspressoChecks(store = memory, load = noNetwork, decodeContext = Dispatchers.Unconfined)
        val vault = VaultManager(
            wallet = wallet,
            store = store,
            level = VaultLevel.LEVEL_64,
            scope = scope,
            workContext = Dispatchers.Unconfined,
            nowMillis = { now },
            espresso = espresso,
        ).also { it.start() }
        val funding = protectedVault(vault)
        // Nothing of the vault is anyone's to check before its spend.
        assertTrue(espresso.snapshot.value.vaults.isEmpty())
        assertNull(espresso.state(funding))

        val spendId = checkNotNull(vault.moveBackAndWait().status?.spendId)
        vault.await("Espresso to be handed the spend") { espresso.state(spendId) != null }
        assertEquals(EspressoChecks.State.WaitingForBlock, espresso.state(spendId))
        assertEquals(funding, espresso.snapshot.value.vaults.single().funding)

        confirm(spendId)
        vault.await("the spend in a block") { it.status?.stage == VaultStatus.Stage.MovedOut }
        val kept = espresso.snapshot.value.vaults.single()
        assertTrue(kept.spendConfirmed)
        // The spend's block, as the wallet has it (the test chain gives none).
        assertEquals(wallet.state.value.transactions.first { it.id == spendId }.confirmedHeight, kept.spendHeight)

        // Another start of the app, with nothing kept for Espresso: the used
        // vault is found again from the wallet's own payments.
        vault.finish()
        vault.await("the next vault") { it.status == null && it.isKnownEmpty }
        val fresh = EspressoChecks(store = object : EspressoStore {
            override fun read(key: String): String? = null
            override fun write(key: String, value: String) = Unit
        }, load = noNetwork, decodeContext = Dispatchers.Unconfined)
        VaultManager(
            wallet = wallet,
            store = store,
            level = VaultLevel.LEVEL_64,
            scope = scope,
            workContext = Dispatchers.Unconfined,
            nowMillis = { now },
            espresso = fresh,
        ).refresh()
        val found = fresh.snapshot.value.vaults.single()
        assertEquals(spendId, found.spend)
        assertEquals(funding, found.funding)
        assertTrue(found.spendConfirmed)
    }

    @Test
    fun aUsedVaultMakesWayForTheNextOne() = runBlocking<Unit> {
        fundedWallet()
        val vault = manager()
        val first = checkNotNull(vault.state.value.addressForMovingIn)
        protectedVault(vault)
        val spendId = checkNotNull(vault.moveBackAndWait().status?.spendId)
        confirm(spendId)

        vault.finish()
        val next = vault.await("the next vault") { it.status == null && it.isKnownEmpty }

        assertEquals(VaultRecord(index = 1), store.record)
        assertEquals(vaultOfTheWords(index = 1).address, next.addressForMovingIn)
        assertNotEquals(first, next.addressForMovingIn)
        assertFalse("the used vault is not the vault any more", next.isVault(first))

        // And it works as the first did.
        protectedVault(vault, sats = 15_000L)
        assertEquals(15_000L, vault.state.value.status?.amount)
    }

    @Test
    fun aRestoreOnAnotherPhonePassesOverEveryUsedVault() = runBlocking<Unit> {
        fundedWallet()
        val here = manager()
        repeat(2) {
            protectedVault(here)
            confirm(checkNotNull(here.moveBackAndWait().status?.spendId))
            here.finish()
            here.await("the next vault") { it.status == null && it.isKnownEmpty }
        }
        protectedVault(here, sats = 30_000L)

        // Another phone knows the words and the wallet's transactions, and nothing else.
        val elsewhere = MemoryVaultStore()
        val there = manager(store = elsewhere)

        assertEquals(VaultStatus.Stage.Protected, there.state.value.status?.stage)
        assertEquals(30_000L, there.state.value.status?.amount)
        assertEquals(vaultOfTheWords(index = 2).address, there.state.value.address)
        assertEquals(VaultRecord(index = 2), elsewhere.record)
        assertNull("a vault that holds bitcoin takes no second payment", there.state.value.addressForMovingIn)
        // Every address it ever offered on the way was passed over in one look.
        assertFalse(there.state.value.isVault(vaultOfTheWords(index = 0).address))
        assertFalse(there.state.value.isVault(vaultOfTheWords(index = 1).address))
        // And a Send screen still holding one of them is refused.
        val used = vaultOfTheWords(index = 0).address
        assertEquals(
            setOf(used, vaultOfTheWords(index = 1).address),
            there.state.value.usedAddresses,
        )
        val transactions = wallet.state.value.transactions
        assertFalse(VaultSendRule.allows(there.state.value, used, 50_000L, transactions))
        assertEquals(VaultSendRule.ALREADY_USED, VaultSendRule.note(there.state.value, used, 50_000L) { "$it" })
    }

    @Test
    fun anEmptyVaultIsOfferedOnlyForTheHistoryItWasReadFrom() = runBlocking<Unit> {
        fundedWallet()
        val vault = manager()
        val read = vault.await("the vault read empty") { it.isKnownEmpty }
        val address = checkNotNull(read.addressForMovingIn)
        assertEquals(address, read.addressForMovingIn(wallet.state.value.transactions))

        // The wallet's history moves on before the vault is read again from
        // it, as it does right after a restore: nothing is offered until then.
        val newer = wallet.state.value.transactions + wallet.state.value.transactions.first().copy(id = "f".repeat(64))
        assertNull(read.addressForMovingIn(newer))
        assertEquals(VaultWay.Unknown, VaultWay.of(200_000L, newer, read))
        assertFalse(VaultSendRule.allows(read, address, 20_000L, newer))
        assertTrue(VaultSendRule.allows(read, address, 20_000L, wallet.state.value.transactions))
    }

    @Test
    fun aSpendThatLeftOnAnotherStartOfTheAppIsNotShownAgainOnceItIsInABlock() = runBlocking<Unit> {
        fundedWallet()
        val vault = manager()
        protectedVault(vault)
        val spendId = checkNotNull(vault.moveBackAndWait().status?.spendId)

        // The app is started again while the spend waits for its block.
        val restarted = manager()
        assertEquals(VaultStatus.Stage.MovingOut, restarted.state.value.status?.stage)
        assertEquals(spendId, restarted.state.value.status?.payment?.id)
        restarted.moveBack()
        assertEquals("a vault on its way out cannot be moved back again", 1, engine.rawBroadcasts.size)

        confirm(spendId)

        restarted.await("the next vault") { it.status == null && it.isKnownEmpty }
        assertEquals(vaultOfTheWords(index = 1).address, restarted.state.value.address)
    }

    @Test
    fun whereItPaysAndWhatItPaysAreDecidedOnce() = runBlocking<Unit> {
        // Level 80: a search that does not end by itself, so stopping it is certain.
        fundedWallet(fastSatPerVb = 3.0)
        val vault = manager(level = VaultLevel.LEVEL_80)
        protectedVault(vault)
        val receiveBefore = checkNotNull(wallet.state.value.receiveAddress).address
        val fee = expectedFee(vaultOfTheWords(0, VaultLevel.LEVEL_80), fastSatPerVb = 3.0)

        vault.moveBack()

        val opening = vault.await("the search") { it.status?.stage is VaultStatus.Stage.Opening }
        val destination = checkNotNull(store.record?.destination)
        assertNotEquals("move-back reserves its own address before searching", receiveBefore, destination)
        assertEquals("Receive still shows its own address", receiveBefore, wallet.state.value.receiveAddress?.address)
        assertEquals(2, opening.status?.lifeStop)
        assertEquals(fee, opening.status?.fee)
        assertEquals("kept before the search", VaultRecord(0, destination, fee), store.record)
        vault.moveBack()

        vault.cancelSearch()

        vault.await("the vault as it was") { it.status?.stage == VaultStatus.Stage.Protected }
        assertNull("stopping is not a failure", vault.state.value.errorMessage)
        assertTrue("nothing was sent", engine.rawBroadcasts.isEmpty())
        assertEquals(destination, store.record?.destination)
        assertEquals(fee, store.record?.fee)
        assertNull(store.record?.spendHex)

        // Fees double and the wallet's Receive address is paid: Receive skips
        // past the reserved vault destination, and the vault's one spend is
        // still the one that was decided.
        fees(fastSatPerVb = 6.0)
        engine.receive(5_000L, index = checkNotNull(wallet.state.value.receiveAddress).index, confirmed = true)
        wallet.sync()
        assertNotEquals(destination, wallet.state.value.receiveAddress?.address)
        assertNotEquals(receiveBefore, wallet.state.value.receiveAddress?.address)
        assertEquals(fee, vault.state.value.status?.fee)

        vault.moveBack()
        vault.await("the search") { it.status?.stage is VaultStatus.Stage.Opening }
        assertEquals(destination, store.record?.destination)
        assertEquals(fee, store.record?.fee)
        vault.cancelSearch()
        vault.await("the vault as it was") { it.status?.stage == VaultStatus.Stage.Protected }
        assertTrue(engine.rawBroadcasts.isEmpty())
    }

    @Test
    fun theSearchCountsItsTriesOnScreen() = runBlocking<Unit> {
        fundedWallet()
        val vault = manager(level = VaultLevel.LEVEL_80)
        protectedVault(vault)

        vault.moveBack()

        val counting = vault.await("tries") { (it.status?.stage as? VaultStatus.Stage.Opening)?.tries?.let { tries -> tries > 0 } == true }
        assertEquals(VaultLevel.LEVEL_80.expectedTries, counting.status?.expectedTries ?: 0.0, 0.0)
        val board = checkNotNull(counting.search)
        assertTrue("lanes reported", board.lanes.isNotEmpty())
        assertNull("not found yet", board.foundBy)
        // The wallet syncing meanwhile does not take the search off the screen.
        wallet.sync()
        vault.refresh()
        assertTrue(vault.state.value.status?.stage is VaultStatus.Stage.Opening)
        vault.cancelSearch()
        vault.await("the vault as it was") { it.status?.stage == VaultStatus.Stage.Protected }
        assertNull("cancelling clears the search board", vault.state.value.search)
    }

    @Test
    fun movingBackTwiceAtOnceSendsOnce() = runBlocking<Unit> {
        fundedWallet()
        val vault = manager()
        protectedVault(vault)

        vault.moveBack()
        vault.moveBack()
        vault.await("the spend on its way") { it.status?.stage == VaultStatus.Stage.MovingOut && it.status?.payment != null }
        vault.moveBack()

        assertEquals(1, engine.rawBroadcasts.size)
        assertEquals(2, store.writes.size)
    }

    // endregion

    // region A spend that did not go out

    /**
     * No network: the spend may never have left the phone. It is not shown
     * as on its way, and it is not in the wallet's history. It is kept, and
     * the next attempt sends the same bytes, whatever has changed since.
     */
    @Test
    fun aSpendNotKnownToBeSentIsNotOnItsWayAndIsSentAgainAsItIs() = runBlocking<Unit> {
        fundedWallet(fastSatPerVb = 3.0)
        val vault = manager()
        protectedVault(vault)
        val history = wallet.state.value.transactions

        engine.nextRawBroadcastOutcome = RawBroadcastOutcome.Unknown
        var whileSending: VaultStatus.Stage? = null
        engine.beforeRawBroadcast = { whileSending = vault.state.value.status?.stage }
        val tried = CopyOnWriteArrayList<VaultStatus.Stage?>()
        val following: Job = scope.launch(start = CoroutineStart.UNDISPATCHED) { vault.state.collect { tried += it.status?.stage } }
        val failed = vault.moveBackAndWait()
        following.cancel()
        engine.beforeRawBroadcast = null

        // Never shown on its way: being sent while the server is asked, then back in the vault.
        assertEquals(VaultStatus.Stage.Sending, whileSending)
        assertTrue("never on its way: $tried", VaultStatus.Stage.MovingOut !in tried)
        assertEquals(VaultStatus.Stage.Protected, failed.status?.stage)
        assertEquals(VaultManager.NOT_KNOWN_SENT, failed.errorMessage)
        assertNull(failed.status?.spendId)
        assertEquals("nothing new in the wallet's history", history, wallet.state.value.transactions)
        val kept = checkNotNull(store.record?.spendHex)
        assertEquals(kept, engine.rawBroadcasts.single().toHex())
        val record = store.record
        val writes = store.writes.size

        // Fees have doubled and the wallet has moved on to another address.
        fees(fastSatPerVb = 6.0)
        engine.receive(5_000L, index = checkNotNull(wallet.state.value.receiveAddress).index, confirmed = true)
        wallet.sync()

        val stages = CopyOnWriteArrayList<VaultStatus.Stage?>()
        val watching: Job = scope.launch(start = CoroutineStart.UNDISPATCHED) { vault.state.collect { stages += it.status?.stage } }
        val sent = vault.moveBackAndWait()
        watching.cancel()

        assertEquals(VaultStatus.Stage.MovingOut, sent.status?.stage)
        assertNull("the notice is gone", sent.errorMessage)
        assertEquals(2, engine.rawBroadcasts.size)
        assertArrayEquals("the same bytes", engine.rawBroadcasts[0], engine.rawBroadcasts[1])
        assertTrue("nothing was searched for again: $stages", stages.none { it is VaultStatus.Stage.Opening })
        assertEquals("nothing was decided again", record, store.record)
        assertEquals(writes, store.writes.size)
    }

    /** The same after the app was closed in between: the spend is on disk. */
    @Test
    fun aKeptSpendIsSentAgainAfterTheAppWasClosed() = runBlocking<Unit> {
        fundedWallet()
        val vault = manager()
        protectedVault(vault)
        engine.nextRawBroadcastOutcome = RawBroadcastOutcome.Unknown
        vault.moveBackAndWait()
        fees(fastSatPerVb = 9.0)

        val restarted = manager()
        assertEquals(VaultStatus.Stage.Protected, restarted.state.value.status?.stage)
        val sent = restarted.moveBackAndWait()

        assertEquals(VaultStatus.Stage.MovingOut, sent.status?.stage)
        assertArrayEquals(engine.rawBroadcasts[0], engine.rawBroadcasts[1])
        assertEquals(2, store.writes.size)
    }

    /** The answer was lost but the spend did arrive: the wallet's next sync shows it. */
    @Test
    fun aSpendThatArrivedAfterAllShowsOnceTheWalletSeesIt() = runBlocking<Unit> {
        fundedWallet()
        val vault = manager()
        protectedVault(vault)
        engine.nextRawBroadcastOutcome = RawBroadcastOutcome.Unknown
        val failed = vault.moveBackAndWait()
        assertEquals(VaultManager.NOT_KNOWN_SENT, failed.errorMessage)

        // The server had it all along.
        engine.broadcastRaw(engine.rawBroadcasts.single())
        wallet.sync()

        val seen = vault.state.value
        assertEquals(VaultStatus.Stage.MovingOut, seen.status?.stage)
        assertNotNull(seen.status?.payment)
        assertNull("it is out: the notice is gone", seen.errorMessage)
    }

    @Test
    fun aRefusedSpendLeavesTheBitcoinInTheVaultAndIsTheSameSpendNextTime() = runBlocking<Unit> {
        fundedWallet()
        val vault = manager()
        protectedVault(vault)

        engine.nextRawBroadcastOutcome = RawBroadcastOutcome.Rejected
        val refused = vault.moveBackAndWait()

        assertEquals(VaultStatus.Stage.Protected, refused.status?.stage)
        assertEquals(VaultManager.REJECTED, refused.errorMessage)
        assertEquals(
            "The network did not take the payment. The bitcoin is still in the vault. Try again later.",
            refused.errorMessage,
        )

        val sent = vault.moveBackAndWait()
        assertEquals(VaultStatus.Stage.MovingOut, sent.status?.stage)
        assertArrayEquals(engine.rawBroadcasts[0], engine.rawBroadcasts[1])
    }

    /** A spend the network let go of is sent again as it is: never a second, different one. */
    @Test
    fun aSpendTheNetworkDroppedIsSentAgainAsItIs() = runBlocking<Unit> {
        fundedWallet()
        val vault = manager()
        protectedVault(vault)
        val spendId = checkNotNull(vault.moveBackAndWait().status?.spendId)

        engine.drop(spendId)
        wallet.sync()
        assertEquals(VaultStatus.Stage.Protected, vault.state.value.status?.stage)
        fees(fastSatPerVb = 12.0)

        val again = vault.moveBackAndWait()
        assertEquals(spendId, again.status?.spendId)
        assertArrayEquals(engine.rawBroadcasts[0], engine.rawBroadcasts[1])
    }

    @Test
    fun withoutFeeEstimatesNothingIsDecidedAndNothingSearched() = runBlocking<Unit> {
        fundedWallet()
        val vault = manager()
        protectedVault(vault)

        theFeesOnScreenGrowOld()
        engine.feeRates = null
        val failed = vault.moveBackAndWait()

        assertEquals("Couldn't load network fees. Try again.", failed.errorMessage)
        assertEquals(VaultStatus.Stage.Protected, failed.status?.stage)
        assertTrue(store.writes.isEmpty())
        assertTrue(engine.rawBroadcasts.isEmpty())

        fees(fastSatPerVb = 2.0)
        assertEquals(VaultStatus.Stage.MovingOut, vault.moveBackAndWait().status?.stage)
    }

    /**
     * Fees rose until moving back would cost as much as the vault holds. The
     * engine refuses that before any search, so it is not kept as the
     * vault's one spend, and a later attempt at lower fees goes through.
     */
    @Test
    fun aRequestTheEngineRefusesIsNotKeptAsTheVaultsOneSpend() = runBlocking<Unit> {
        fundedWallet(fastSatPerVb = 2.0)
        val vault = manager()
        protectedVault(vault, sats = 10_000L)

        theFeesOnScreenGrowOld()
        fees(fastSatPerVb = 20.0)
        val refused = vault.moveBackAndWait()

        assertEquals("The fee is as large as the amount in the vault.", refused.errorMessage)
        assertEquals(VaultStatus.Stage.Protected, refused.status?.stage)
        assertTrue("nothing was kept: ${store.writes}", store.writes.isEmpty())
        assertTrue(engine.rawBroadcasts.isEmpty())

        theFeesOnScreenGrowOld()
        fees(fastSatPerVb = 2.0)
        val sent = vault.moveBackAndWait()

        assertEquals(VaultStatus.Stage.MovingOut, sent.status?.stage)
        assertEquals(expectedFee(vaultOfTheWords(0), 2.0), store.record?.fee)
    }

    /**
     * The tap is answered at once. Deciding the fee may wait on the server
     * before the search has a screen to show, and until then the button says
     * it is working instead of sitting there as if nothing was pressed.
     */
    @Test
    fun movingBackSaysItIsWorkingUntilTheSearchStarts() = runBlocking<Unit> {
        // Level 80: a search that does not end by itself, so stopping it is certain.
        fundedWallet()
        val vault = manager(level = VaultLevel.LEVEL_80)
        protectedVault(vault)
        assertFalse(vault.state.value.isPreparingMoveBack)

        theFeesOnScreenGrowOld()
        engine.holdServerAnswers()
        vault.moveBack()

        assertTrue("said while the server is waited for", vault.state.value.isPreparingMoveBack)
        assertEquals(VaultStatus.Stage.Protected, vault.state.value.status?.stage)
        assertNull(vault.state.value.search)

        engine.releaseServerAnswers()
        val opening = vault.await("the search") { it.status?.stage is VaultStatus.Stage.Opening }
        assertFalse("the search has its own screen", opening.isPreparingMoveBack)

        vault.cancelSearch()
        val stopped = vault.await("the vault as it was") { it.status?.stage == VaultStatus.Stage.Protected }
        assertFalse(stopped.isPreparingMoveBack)
    }

    @Test
    fun anAttemptThatFailsStopsSayingItIsWorking() = runBlocking<Unit> {
        fundedWallet()
        val vault = manager()
        protectedVault(vault)

        theFeesOnScreenGrowOld()
        engine.feeRates = null
        val failed = vault.moveBackAndWait()

        assertNotNull(failed.errorMessage)
        assertFalse(vault.state.value.isPreparingMoveBack)
    }

    /**
     * The fees the screen's estimate came from are what moving back pays
     * while they are recent: the tap does not ask the server again, and the
     * fee is the one that was shown.
     */
    @Test
    fun movingBackPaysTheFeeTheScreenShowed() = runBlocking<Unit> {
        fundedWallet(fastSatPerVb = 3.0)
        val vault = manager()
        protectedVault(vault)
        val shown = checkNotNull(vault.state.value.status?.fee)
        assertEquals(expectedFee(vaultOfTheWords(0), 3.0), shown)

        // The server's fees have moved since, but the ones on screen are recent.
        fees(fastSatPerVb = 9.0)
        val sent = vault.moveBackAndWait()

        assertEquals(VaultStatus.Stage.MovingOut, sent.status?.stage)
        assertEquals(shown, store.record?.fee)
    }

    /** Fees too old to pay by are asked for again, on screen and at the tap. */
    @Test
    fun feesTooOldToPayByAreAskedForAgain() = runBlocking<Unit> {
        fundedWallet(fastSatPerVb = 3.0)
        val vault = manager()
        protectedVault(vault)

        theFeesOnScreenGrowOld()
        fees(fastSatPerVb = 9.0)
        vault.refresh()
        val fee = expectedFee(vaultOfTheWords(0), 9.0)
        vault.await("the screen's estimate follows") { it.status?.fee == fee }

        val sent = vault.moveBackAndWait()

        assertEquals(VaultStatus.Stage.MovingOut, sent.status?.stage)
        assertEquals(fee, store.record?.fee)
    }

    /**
     * New fees are never waited on to show the vault: a slow server leaves
     * the last estimate on screen until the new one is in.
     */
    @Test
    fun anOldEstimateNeverHoldsUpTheVault() = runBlocking<Unit> {
        fundedWallet(fastSatPerVb = 3.0)
        val vault = manager()
        protectedVault(vault)
        val old = expectedFee(vaultOfTheWords(0), 3.0)

        theFeesOnScreenGrowOld()
        fees(fastSatPerVb = 9.0)
        engine.holdServerAnswers()
        withTimeout(5_000) { vault.refresh() }
        assertEquals(VaultStatus.Stage.Protected, vault.state.value.status?.stage)
        assertEquals("the last estimate stays meanwhile", old, vault.state.value.status?.fee)

        engine.releaseServerAnswers()
        vault.await("the new estimate") { it.status?.fee == expectedFee(vaultOfTheWords(0), 9.0) }
    }

    @Test
    fun defaultVaultUsesLevel80AndRestoresFromWords() = runBlocking<Unit> {
        fundedWallet()
        val here = manager(level = VaultManager.LEVEL)
        val addr80 = vaultOfTheWords(0, VaultLevel.LEVEL_80).address

        assertEquals(addr80, here.state.value.addressForMovingIn)
        protectedVault(here, sats = 30_000L)
        assertEquals(VaultLevel.LEVEL_80, here.state.value.status?.level)
        assertEquals(VaultLevel.LEVEL_80.expectedTries, here.state.value.status?.expectedTries ?: 0.0, 0.0)

        // Restore on a brand-new phone with an empty store: discovers the Level 80 vault at index 0.
        val elsewhere = MemoryVaultStore()
        val there = manager(level = VaultManager.LEVEL, store = elsewhere)
        assertEquals(VaultStatus.Stage.Protected, there.state.value.status?.stage)
        assertEquals(VaultLevel.LEVEL_80, there.state.value.status?.level)
        assertEquals(30_000L, there.state.value.status?.amount)
        assertEquals(addr80, there.state.value.address)
    }

    @Test
    fun pausingLevel80SavesCheckpointAndResumesFromIt() = runBlocking<Unit> {
        fundedWallet()
        val vault = manager(level = VaultLevel.LEVEL_80)
        protectedVault(vault)

        vault.moveBack()
        // Wait until every worker lane has completed at least one piece, which
        // guarantees piece 0 has finished and the contiguous checkpoint > 0.
        vault.await("every lane finished >= 1 piece") {
            it.search?.let { board -> board.lanes.isNotEmpty() && board.lanes.all { done -> done >= 1 } } == true
        }
        vault.pauseSearch()

        val paused = vault.await("paused protected state") { it.status?.stage == VaultStatus.Stage.Protected }
        val savedTries = checkNotNull(paused.status?.pausedTries)
        assertTrue("checkpoint saved > 0 tries: $savedTries", savedTries > 0L)
        assertNotNull(store.record?.checkpoint)

        // Resuming starts from the saved checkpoint rather than zero.
        vault.moveBack()
        val resumed = vault.await("resumed board") { it.search != null && it.search!!.resumedFrom >= savedTries }
        assertTrue(resumed.search!!.totalTries >= savedTries)
        vault.pauseSearch()
        vault.await("paused again") { it.status?.stage == VaultStatus.Stage.Protected }
    }

    @Test
    fun thePhoneIsKeptAwakeOnlyWhileTheSearchRuns() = runBlocking<Unit> {
        fundedWallet()
        val vault = manager(level = VaultLevel.LEVEL_80)
        protectedVault(vault)
        assertFalse("protected", vault.state.value.isSearching)

        vault.moveBack()
        vault.await("searching") { it.isSearching }
        // What the app does as it leaves the screen, wherever the person is in it.
        vault.pauseSearch()
        val paused = vault.await("paused") { it.status?.stage == VaultStatus.Stage.Protected }
        assertFalse("paused", paused.isSearching)

        // Found: the search is over while its board stays on screen.
        val found = VaultSearchBoard.starting(level = VaultLevel.LEVEL_80, resumedFrom = 0L, priorElapsedSeconds = 0.0).copy(foundBy = 1)
        val opening = checkNotNull(paused.status).copy(stage = VaultStatus.Stage.Opening(tries = 1L))
        assertFalse("found", paused.copy(status = opening, search = found).isSearching)
        assertTrue("running", paused.copy(status = opening, search = found.copy(foundBy = null)).isSearching)
    }

    @Test
    fun refreshForRestoreFindsFundsInVaultWhileOnboardingIsUp() = runBlocking<Unit> {
        val vaultAddress = vaultOfTheWords(0).address
        val restoredEngine = FakeWalletEngine().apply {
            feeRates = FeeRates(
                mapOf(FeeSpeed.Fast to 750L, FeeSpeed.Normal to 500L, FeeSpeed.Slow to 250L),
            )
        }
        val restoredStorage = MemorySecureStorage()
        val restoredWallet = WalletManager(
            engine = restoredEngine,
            secureStorage = restoredStorage,
            settingsManager = SettingsManager(MemorySettings()),
            walletStore = MemoryWalletCache(),
            scope = scope,
            syncsAutomatically = false,
        )
        val restoredVaultStore = MemoryVaultStore()
        val restoredVault = VaultManager(
            wallet = restoredWallet,
            store = restoredVaultStore,
            scope = scope,
            level = VaultLevel.LEVEL_64,
        )

        // Fresh install on onboarding: initializeRestoredWallet keeps needsOnboarding = true,
        // and the full scan finds the wallet's balance at 0 while the entire balance sits in the vault (MovingIn).
        restoredWallet.initialize()
        assertTrue(restoredWallet.state.value.needsOnboarding)
        restoredWallet.initializeRestoredWallet(WORDS)
        restoredEngine.receive(20_000L, confirmed = true)
        val rates = checkNotNull(restoredEngine.feeRates())
        val prepared = (restoredEngine.prepareSend(SendDraft(vaultAddress, SendAmount.Max), rates)[FeeSpeed.Normal]
            as SendPreparation.Ready).prepared
        val fundingId = (restoredEngine.send(prepared) as SendOutcome.Sent).txid
        val vaultedAmount = prepared.amountSats
        restoredWallet.scanRestoredWallet()
        assertTrue("still on onboarding scan", restoredWallet.state.value.needsOnboarding)
        assertEquals(0L, restoredWallet.state.value.balance)

        // Normal refresh stays quiet during onboarding, while refreshForRestore discovers the vault.
        restoredVault.refresh()
        assertNull(restoredVault.state.value.status)

        val movingInSats = restoredVault.refreshForRestore()
        assertEquals(vaultedAmount, movingInSats)
        assertEquals(VaultStatus.Stage.MovingIn, restoredVault.state.value.status?.stage)

        // Once confirmed (Protected), refreshForRestore still reports the vaulted balance.
        restoredEngine.confirm(fundingId)
        restoredWallet.scanRestoredWallet()
        assertEquals(0L, restoredWallet.state.value.balance)
        assertEquals(vaultedAmount, restoredVault.refreshForRestore())
        assertEquals(VaultStatus.Stage.Protected, restoredVault.state.value.status?.stage)

        // While moving back out (unconfirmed MovingOut), reports the returning amount.
        restoredWallet.completeRestore()
        val movingOut = restoredVault.moveBackAndWait()
        assertEquals(VaultStatus.Stage.MovingOut, movingOut.status?.stage)
        val spendId = checkNotNull(movingOut.status?.spendId)
        val expectedReturning = movingOut.status!!.received
        assertEquals(expectedReturning, restoredVault.refreshForRestore())

        // Once confirmed back in the wallet (MovedOut), vault returns 0 so balance is not double-counted.
        restoredEngine.confirm(spendId)
        restoredWallet.sync()
        assertEquals(0L, restoredVault.refreshForRestore())
        assertTrue(restoredWallet.state.value.balance > 0L)
    }

    // endregion

    // region Vault moves

    @Test
    fun bothHalvesOfATripAreKeptAsVaultMoves() = runBlocking<Unit> {
        fundedWallet()
        val vault = manager()
        val funding = protectedVault(vault, sats = 20_000L)
        assertEquals(VaultMove.Into(VaultTrip(funding, null, 20_000L, 64)), vault.state.value.moves[funding])

        val spendId = checkNotNull(vault.moveBackAndWait().status?.spendId)
        val trip = VaultTrip(funding, spendId, 20_000L, 64)
        assertEquals(VaultMove.Into(trip), vault.state.value.moves[funding])
        assertEquals(VaultMove.OutOf(trip), vault.state.value.moves[spendId])
        // The move back reaches the wallet as a payment in; it reads as the vault's.
        val back = wallet.state.value.transactions.first { it.id == spendId }
        assertEquals(VaultMove.OutOf(trip), vault.state.value.move(back))

        confirm(spendId)
        vault.finish()
        vault.await("the next vault") { it.status == null && it.isKnownEmpty }
        assertEquals("the next vault keeps the used one's moves", VaultMove.OutOf(trip), vault.state.value.moves[spendId])

        // Another start of the app reads them back.
        assertEquals(VaultMove.OutOf(trip), manager().state.value.moves[spendId])

        // Another phone, with the words alone, finds them again from the wallet's payments.
        val there = manager(store = MemoryVaultStore())
        assertEquals(VaultMove.Into(trip), there.state.value.moves[funding])
        assertEquals(VaultMove.OutOf(trip), there.state.value.moves[spendId])
    }

    @Test
    fun aMoveBackIsNeverAnnouncedAsAPaymentReceived() = runBlocking<Unit> {
        fundedWallet()
        val vault = manager()
        protectedVault(vault)
        val announced = CopyOnWriteArrayList<ReceivedPaymentEvent>()
        val listening = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            wallet.receivedPayments.collect { announced += it }
        }

        val spendId = checkNotNull(vault.moveBackAndWait().status?.spendId)
        confirm(spendId)
        assertEquals(VaultStatus.Stage.MovedOut, vault.state.value.status?.stage)
        assertTrue("a move back plays no arrival", announced.isEmpty())

        // A payment from someone else still is one.
        val paid = engine.receive(5_000L, index = 3)
        confirm(paid)
        assertEquals(listOf(ReceivedPaymentEvent(5_000L)), announced.toList())
        listening.cancel()
    }

    @Test
    fun reopeningWhileMovingOutHoldsMoveCompleteUntilLeft() = runBlocking<Unit> {
        fundedWallet()
        val vault = manager()
        protectedVault(vault)

        val spendId = checkNotNull(vault.moveBackAndWait().status?.spendId)
        assertEquals(VaultStatus.Stage.MovingOut, vault.state.value.status?.stage)

        // Leaving while still unconfirmed clears the hold; reopening while still
        // moving out restores it so confirmation transitions to Move complete
        // instead of jumping straight to the empty vault.
        vault.finish()
        vault.holdResultWhileWatching()
        confirm(spendId)
        assertEquals(VaultStatus.Stage.MovedOut, vault.state.value.status?.stage)

        // Leaving once confirmed resets cleanly to the empty vault.
        vault.finish()
        vault.await("the next empty vault") { it.status == null && it.isKnownEmpty }
    }

    @Test
    fun clearAllWipesStoredVaultRecordsAndResetsState() = runBlocking<Unit> {
        fundedWallet()
        val vault = manager()
        protectedVault(vault)
        assertNotNull(vault.state.value.status)

        vault.clearAll()

        assertEquals(VaultState(), vault.state.value)
        assertFalse(vault.hasUnbroadcastVaultSpend())
    }

    @Test
    fun vaultFeeHelpersClampExtremeRatesToMainnetCeiling() {
        val extreme = FeeRates(
            mapOf(
                FeeSpeed.Fast to Long.MAX_VALUE / 2,
                FeeSpeed.Normal to Long.MAX_VALUE / 2,
                FeeSpeed.Slow to 250L,
            ),
        )
        val maxRate = com.swedishfrenchpress.felt.Core.Bitcoin.FeeEstimates.MAX_SAT_PER_VB
        assertEquals(Math.ceil(maxRate * 1_000).toLong(), VaultManager.fee(extreme, 1_000))
        assertEquals(Math.ceil(maxRate * VaultManager.MOVE_IN_VIRTUAL_SIZE).toLong(), VaultManager.moveInFee(extreme))
    }

    @Test
    fun scanForwardFindsActiveVaultPastGapAndAdvancesPastHighestSpentIndex() {
        val v0 = vaultOfTheWords(0, level = VaultLevel.LEVEL_80, network = VaultNetwork.SIGNET)
        // Index 1 is empty; an unrelated P2WSH output exists in the wallet history.
        val unrelatedScriptHex = "0020" + "ab".repeat(32)
        val v2 = vaultOfTheWords(2, level = VaultLevel.LEVEL_80, network = VaultNetwork.SIGNET)
        val v3 = vaultOfTheWords(3, level = VaultLevel.LEVEL_80, network = VaultNetwork.SIGNET)

        val coins = mapOf(
            v0.scriptPubKey.joinToString("") { "%02x".format(it) } to ScriptCoin("fund0", 0, 20_000L, true, "spend0", true),
            unrelatedScriptHex to ScriptCoin("other", 0, 16_000L, true, "other_spend", true),
            v2.scriptPubKey.joinToString("") { "%02x".format(it) } to ScriptCoin("fund2", 0, 20_000L, true, "spend2", true),
            v3.scriptPubKey.joinToString("") { "%02x".format(it) } to ScriptCoin("fund3", 0, 54_982L, true, null, false),
        )

        val found = VaultManager.scanForward(
            startIndex = 0,
            holdsResult = false,
            coinsByScript = coins,
        ) { index -> vaultOfTheWords(index, level = VaultLevel.LEVEL_80, network = VaultNetwork.SIGNET) }

        assertEquals(listOf(0, 2), found.passedOver.map { it.index })
        assertEquals(3, found.active?.index)
        assertEquals(54_982L, found.active?.coin?.amountSats)
        assertEquals(3, found.nextIndex)
        assertFalse(found.exhaustedGap)

        // When all vaults are spent across a gap, nextIndex advances past the highest used index.
        val allSpent = mapOf(
            v0.scriptPubKey.joinToString("") { "%02x".format(it) } to ScriptCoin("fund0", 0, 20_000L, true, "spend0", true),
            v2.scriptPubKey.joinToString("") { "%02x".format(it) } to ScriptCoin("fund2", 0, 20_000L, true, "spend2", true),
        )
        val spentResult = VaultManager.scanForward(
            startIndex = 0,
            holdsResult = false,
            coinsByScript = allSpent,
        ) { index -> vaultOfTheWords(index, level = VaultLevel.LEVEL_80, network = VaultNetwork.SIGNET) }

        assertEquals(listOf(0, 2), spentResult.passedOver.map { it.index })
        assertNull(spentResult.active)
        assertEquals(3, spentResult.nextIndex)
        assertFalse(spentResult.exhaustedGap)

        // Respects STOP_GAP boundary.
        val beyond = vaultOfTheWords(VaultManager.STOP_GAP, level = VaultLevel.LEVEL_80, network = VaultNetwork.SIGNET)
        val beyondResult = VaultManager.scanForward(
            startIndex = 0,
            holdsResult = false,
            coinsByScript = mapOf(
                beyond.scriptPubKey.joinToString("") { "%02x".format(it) } to ScriptCoin("beyond", 0, 30_000L, true, null, false),
            ),
        ) { index -> vaultOfTheWords(index, level = VaultLevel.LEVEL_80, network = VaultNetwork.SIGNET) }

        assertNull(beyondResult.active)
        assertEquals(0, beyondResult.nextIndex)
        assertTrue(beyondResult.exhaustedGap)
    }

    @Test
    fun restoreFindsActiveVaultPastSkippedIndices() = runBlocking<Unit> {
        fundedWallet(sats = 80_000L)
        // Fund index 2 directly while indices 0 and 1 have never been funded.
        val v2 = vaultOfTheWords(2)
        val rates = checkNotNull(wallet.feeRates())
        val prepared = (wallet.prepareSend(SendDraft(v2.address, SendAmount.Exact(54_982L)), rates)
            .getValue(FeeSpeed.Normal) as SendPreparation.Ready).prepared
        val fundingId = (wallet.send(prepared) as SendOutcome.Sent).txid
        confirm(fundingId)

        val restored = manager(store = MemoryVaultStore())
        restored.refresh()

        assertEquals(VaultStatus.Stage.Protected, restored.state.value.status?.stage)
        assertEquals(v2.address, restored.state.value.status?.address)
        assertEquals(54_982L, restored.state.value.status?.amount)
    }

    @Test
    fun hasUnbroadcastVaultSpendChecksAllNetworks() = runBlocking<Unit> {
        fundedWallet(sats = 80_000L)
        val vault = manager()
        vault.refresh()
        assertFalse(vault.hasUnbroadcastVaultSpend())

        val tag = VaultManager.walletTag(WORDS)
        // Save an unbroadcast spend on Signet while the active network is Bitcoin.
        store.save(
            "vault.v1.${BitcoinNetwork.Signet.id}.$tag",
            VaultRecord(index = 0, spendHex = "deadbeef").encode(),
        )

        assertTrue(vault.hasUnbroadcastVaultSpend())
    }

    @Test
    fun vaultSearchCopyRateHandlesNonFiniteValuesSafely() {
        assertEquals(
            "Measuring the speed",
            com.swedishfrenchpress.felt.ui.vault.VaultSearchCopy.rate(Double.NaN),
        )
        assertEquals(
            "Measuring the speed",
            com.swedishfrenchpress.felt.ui.vault.VaultSearchCopy.rate(Double.POSITIVE_INFINITY),
        )
        assertEquals(
            "Measuring the speed",
            com.swedishfrenchpress.felt.ui.vault.VaultSearchCopy.rate(1e16),
        )
        assertEquals(
            "About 12 million tries a second",
            com.swedishfrenchpress.felt.ui.vault.VaultSearchCopy.rate(12_300_000.0),
        )
    }

    // endregion

    private companion object {
        /** A BIP39 test phrase, not the one the app's other tests install. */
        const val WORDS = "legal winner thank year wave sausage worth useful legal winner thank yellow"
        const val NOW = 1_800_000_000_000L
    }
}
