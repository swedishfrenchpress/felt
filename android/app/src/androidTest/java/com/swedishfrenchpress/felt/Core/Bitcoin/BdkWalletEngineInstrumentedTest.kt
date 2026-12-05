package com.swedishfrenchpress.felt.Core.Bitcoin

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The real wallet engine, on a device: the Bitcoin Dev Kit ships native code,
 * so none of this can run in a host JVM test. Everything here works without a
 * network except the last test, which needs the local regtest server and is
 * skipped without it.
 */
@RunWith(AndroidJUnit4::class)
class BdkWalletEngineInstrumentedTest {
    private val directory = File(
        InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
        "engine-test-${UUID.randomUUID()}",
    )
    private val engine = BdkWalletEngine(directory)

    @After
    fun tearDown() = runBlocking {
        engine.close()
        directory.deleteRecursively()
        Unit
    }

    @Test
    fun bip84KnownAnswerOnMainnet() = runBlocking {
        val opened = engine.open(ABANDON, BitcoinNetwork.Bitcoin, NO_SERVER)
        val snapshot = engine.snapshot()

        assertFalse(opened.replacedStoredWallet)
        // The BIP84 test vector: m/84'/0'/0'/0/0.
        assertEquals(ReceiveAddress(0, "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"), snapshot.receiveAddress)
        assertEquals(0L, snapshot.balanceSats)
        assertTrue(snapshot.transactions.isEmpty())
        assertTrue(snapshot.canRevealReceiveAddress)
        // m/84'/0'/0'/0/1.
        assertEquals(
            ReceiveAddress(1, "bc1qnjg0jd8228aq7egyzacy8cys3knf9xvrerkf9g"),
            engine.revealNextReceiveAddress(),
        )
    }

    @Test
    fun testNetworksDeriveOnCoinTypeOne() = runBlocking {
        engine.open(ABANDON, BitcoinNetwork.Signet, NO_SERVER)
        // m/84'/1'/0'/0/0.
        assertEquals("tb1q6rz28mcfaxtmd6v789l9rrlrusdprr9pqcpvkl", engine.snapshot().receiveAddress.address)

        engine.open(ABANDON, BitcoinNetwork.Regtest, NO_SERVER)
        // The same key, written for regtest.
        assertTrue(engine.snapshot().receiveAddress.address.startsWith("bcrt1q6rz28mcfaxtmd6v789l9rrlrusdprr9p"))
    }

    @Test
    fun generatedSeedsAreTwelveValidWordsAndBadOnesAreRefused() = runBlocking {
        val mnemonic = engine.generateMnemonic()

        assertEquals(12, mnemonic.split(" ").size)
        assertTrue(engine.isValidMnemonic(mnemonic))
        assertNotEquals(mnemonic, engine.generateMnemonic())
        assertTrue(engine.isValidMnemonic(ABANDON))
        // Twelve real words whose checksum does not hold.
        assertFalse(engine.isValidMnemonic(ABANDON.replace("about", "abandon")))
        assertFalse(engine.isValidMnemonic("not a seed phrase at all"))
    }

    @Test
    fun useNewAddressStopsAtTwentyUnusedAddresses() = runBlocking {
        engine.open(ABANDON, BitcoinNetwork.Bitcoin, NO_SERVER)
        engine.snapshot()

        // Address 0 is out already; 19 more make twenty unused.
        val revealed = (1..19).map { engine.revealNextReceiveAddress()?.index }
        assertEquals((1..19).toList(), revealed)
        assertNull(engine.revealNextReceiveAddress())

        val snapshot = engine.snapshot()
        assertFalse(snapshot.canRevealReceiveAddress)
        // The next unused address is still the first one nobody has paid.
        assertEquals(0, snapshot.receiveAddress.index)
    }

    @Test
    fun revealedAddressesOutliveClosingTheWallet() = runBlocking {
        engine.open(ABANDON, BitcoinNetwork.Bitcoin, NO_SERVER)
        engine.snapshot()
        repeat(3) { engine.revealNextReceiveAddress() }
        engine.close()

        val reopened = engine.open(ABANDON, BitcoinNetwork.Bitcoin, NO_SERVER)

        assertFalse(reopened.replacedStoredWallet)
        // Indexes 0 to 3 were handed out before; none is handed out twice.
        assertEquals(4, engine.revealNextReceiveAddress()?.index)
    }

    @Test
    fun anotherSeedReplacesTheStoredWallet() = runBlocking {
        engine.open(ABANDON, BitcoinNetwork.Bitcoin, NO_SERVER)
        val first = engine.snapshot().receiveAddress.address
        engine.close()

        val other = engine.generateMnemonic()
        val opened = engine.open(other, BitcoinNetwork.Bitcoin, NO_SERVER)

        assertTrue(opened.replacedStoredWallet)
        assertNotEquals(first, engine.snapshot().receiveAddress.address)
        // And it is this seed's store now: opening it again replaces nothing.
        engine.close()
        assertFalse(engine.open(other, BitcoinNetwork.Bitcoin, NO_SERVER).replacedStoredWallet)
    }

    @Test
    fun eachNetworkKeepsItsOwnStore() = runBlocking {
        engine.open(ABANDON, BitcoinNetwork.Bitcoin, NO_SERVER)
        engine.snapshot()
        repeat(2) { engine.revealNextReceiveAddress() }

        // Switching network opens another file and leaves this one alone.
        assertFalse(engine.open(ABANDON, BitcoinNetwork.Signet, NO_SERVER).replacedStoredWallet)
        assertEquals(0, engine.snapshot().receiveAddress.index)

        assertFalse(engine.open(ABANDON, BitcoinNetwork.Bitcoin, NO_SERVER).replacedStoredWallet)
        assertEquals(3, engine.revealNextReceiveAddress()?.index)
    }

    @Test
    fun deletingStoredWalletsRemovesEveryFile() = runBlocking {
        engine.open(ABANDON, BitcoinNetwork.Bitcoin, NO_SERVER)
        engine.open(ABANDON, BitcoinNetwork.Signet, NO_SERVER)
        assertTrue(directory.listFiles().orEmpty().isNotEmpty())

        engine.close()
        engine.deleteStoredWallets()

        assertTrue(directory.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun emptyWalletCannotPayAndCallsDustByItsName() = runBlocking {
        engine.open(ABANDON, BitcoinNetwork.Bitcoin, NO_SERVER)

        fun failed(problem: SendProblem) = FeeSpeed.entries.associateWith { SendPreparation.Failed(problem) }
        assertEquals(
            failed(SendProblem.InsufficientFunds),
            engine.prepareSend(SendDraft(RECIPIENT, SendAmount.Exact(10_000)), RATES),
        )
        assertEquals(
            failed(SendProblem.InsufficientFunds),
            engine.prepareSend(SendDraft(RECIPIENT, SendAmount.Max), RATES),
        )
        // Below the 294 sat a native SegWit output must carry.
        assertEquals(
            failed(SendProblem.Dust),
            engine.prepareSend(SendDraft(RECIPIENT, SendAmount.Exact(100)), RATES),
        )
    }

    @Test
    fun addressForAnotherNetworkOrNoAddressAtAllIsRefused() = runBlocking {
        engine.open(ABANDON, BitcoinNetwork.Bitcoin, NO_SERVER)

        fun failed(problem: SendProblem) = FeeSpeed.entries.associateWith { SendPreparation.Failed(problem) }
        assertEquals(
            failed(SendProblem.WrongNetwork),
            engine.prepareSend(
                SendDraft("tb1q6rz28mcfaxtmd6v789l9rrlrusdprr9pqcpvkl", SendAmount.Exact(10_000)),
                RATES,
            ),
        )
        assertEquals(
            failed(SendProblem.InvalidAddress),
            engine.prepareSend(SendDraft("not an address", SendAmount.Exact(10_000)), RATES),
        )
    }

    @Test
    fun reviewThatNoLongerExistsIsNotSent() = runBlocking {
        engine.open(ABANDON, BitcoinNetwork.Bitcoin, NO_SERVER)

        val outcome = engine.send(PreparedSend(id = 99, address = RECIPIENT, amountSats = 10_000, feeSats = 141))

        assertEquals(SendOutcome.Failed(SendFailure.Expired), outcome)
    }

    @Test
    fun serverThatDoesNotAnswerIsReportedAndSyncFails() = runBlocking {
        engine.open(ABANDON, BitcoinNetwork.Bitcoin, NO_SERVER)

        assertFalse(engine.canReachServer(NO_SERVER))
        assertTrue(runCatching { engine.sync() }.isFailure)
        assertTrue(runCatching { engine.feeRates() }.isFailure)
        // The wallet is as it was: nothing was applied.
        assertEquals(0L, engine.snapshot().balanceSats)
    }

    @Test
    fun regtestServerScansAndFallsBackToFixedFees() = runBlocking {
        val url = BitcoinNetwork.Regtest.defaultServerUrl
        assumeTrue("The local regtest server is not running.", engine.canReachServer(url))
        // A seed of its own, so nobody else's payments are in its history.
        engine.open(engine.generateMnemonic(), BitcoinNetwork.Regtest, url)

        val scanned = engine.fullScan()
        assertEquals(0L, scanned.snapshot.balanceSats)
        assertTrue(scanned.confirmedReceipts.isEmpty())
        assertTrue(engine.sync().snapshot.transactions.isEmpty())

        // Regtest has no fee market: 5, 2 and 1 sat/vB.
        val rates = checkNotNull(engine.feeRates())
        assertEquals(1_250L, rates.satPerKwu(FeeSpeed.Fast))
        assertEquals(500L, rates.satPerKwu(FeeSpeed.Normal))
        assertEquals(250L, rates.satPerKwu(FeeSpeed.Slow))
    }

    private companion object {
        const val ABANDON =
            "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
        const val RECIPIENT = "bc1qnjg0jd8228aq7egyzacy8cys3knf9xvrerkf9g"

        /** Nothing listens here, so a call fails at once instead of timing out. */
        const val NO_SERVER = "http://127.0.0.1:9"
        val RATES = FeeRates(
            mapOf(FeeSpeed.Fast to 5_000L, FeeSpeed.Normal to 2_000L, FeeSpeed.Slow to 250L),
        )
    }
}
