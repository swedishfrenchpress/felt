package com.swedishfrenchpress.felt.Core.Bitcoin

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.concurrent.thread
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
        // A first open makes the network's store: the wallet manager owes it
        // a full scan unless the seed is new.
        assertTrue(opened.createdStore)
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
    fun reserveReceiveAddressUsesDedicatedAddressAndRespectsGapLimit() = runBlocking {
        engine.open(ABANDON, BitcoinNetwork.Bitcoin, NO_SERVER)
        val receive0 = engine.snapshot().receiveAddress
        assertEquals(0, receive0.index)

        // Reserving reveals index 1 and marks it used, leaving index 0 for Receive.
        val reserved = engine.reserveReceiveAddress()
        assertEquals(1, reserved.index)
        assertNotEquals(receive0.address, reserved.address)
        assertEquals(0, engine.snapshot().receiveAddress.index)

        // Survives closing and reopening once VaultManager re-marks its saved
        // destination (BDK only persists used state from transactions in store).
        engine.close()
        engine.open(ABANDON, BitcoinNetwork.Bitcoin, NO_SERVER)
        engine.markReceiveAddressUsed(reserved.address)
        assertEquals(0, engine.snapshot().receiveAddress.index)

        // Once index 0 is paid, Receive skips past reserved index 1 to index 2.
        engine.admitForTesting(
            transaction(paying = 10_000, to = engine.scriptForTesting(change = false, index = 0), seed = 11),
        )
        assertEquals(2, engine.snapshot().receiveAddress.index)

        // When 20 revealed addresses are already unused, reserve claims the lowest
        // unused one (index 2) rather than widening the gap past 20.
        repeat(19) { engine.revealNextReceiveAddress() }
        assertFalse(engine.snapshot().canRevealReceiveAddress)
        val claimed = engine.reserveReceiveAddress()
        assertEquals(2, claimed.index)
        assertEquals(3, engine.snapshot().receiveAddress.index)
    }

    @Test
    fun revealedAddressesOutliveClosingTheWallet() = runBlocking {
        engine.open(ABANDON, BitcoinNetwork.Bitcoin, NO_SERVER)
        engine.snapshot()
        repeat(3) { engine.revealNextReceiveAddress() }
        engine.close()

        val reopened = engine.open(ABANDON, BitcoinNetwork.Bitcoin, NO_SERVER)

        assertFalse(reopened.replacedStoredWallet)
        assertFalse(reopened.createdStore)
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
        assertTrue(opened.createdStore)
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
        val signet = engine.open(ABANDON, BitcoinNetwork.Signet, NO_SERVER)
        assertFalse(signet.replacedStoredWallet)
        assertTrue("Signet's store is made the first time", signet.createdStore)
        assertEquals(0, engine.snapshot().receiveAddress.index)

        val bitcoin = engine.open(ABANDON, BitcoinNetwork.Bitcoin, NO_SERVER)
        assertFalse(bitcoin.replacedStoredWallet)
        assertFalse(bitcoin.createdStore)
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
    fun aCustomServerMustBeOnTheWalletsOwnChain() = runBlocking {
        engine.open(ABANDON, BitcoinNetwork.Bitcoin, NO_SERVER)

        EsploraStub(firstBlock = BITCOIN_FIRST_BLOCK).use { bitcoin ->
            assertTrue(engine.canReachServer(bitcoin.url))
            // The trailing slash a person pastes makes no difference.
            assertTrue(engine.canReachServer(bitcoin.url + "/"))
        }
        // A Signet server offered to a Bitcoin wallet answers every question
        // and is still refused: its chain is not the wallet's.
        EsploraStub(firstBlock = SIGNET_FIRST_BLOCK).use { signet ->
            assertFalse(engine.canReachServer(signet.url))
        }
        // And the other way round.
        engine.open(ABANDON, BitcoinNetwork.Signet, NO_SERVER)
        EsploraStub(firstBlock = SIGNET_FIRST_BLOCK).use { signet ->
            assertTrue(engine.canReachServer(signet.url))
        }
        EsploraStub(firstBlock = BITCOIN_FIRST_BLOCK).use { bitcoin ->
            assertFalse(engine.canReachServer(bitcoin.url))
        }
    }

    @Test
    fun aServerThatAnswersButIsNotEsploraIsRefused() = runBlocking {
        engine.open(ABANDON, BitcoinNetwork.Bitcoin, NO_SERVER)

        // It knows its height and nothing about its first block.
        EsploraStub(firstBlock = null).use { other ->
            assertFalse(engine.canReachServer(other.url))
        }
    }

    @Test
    fun ownUnconfirmedChangeIsSpendableAndAnIncomingPaymentIsNot() = runBlocking {
        engine.open(ABANDON, BitcoinNetwork.Bitcoin, NO_SERVER)
        fund(100_000)
        assertEquals(100_000L, engine.snapshot().balanceSats)

        // Somebody else's payment, still in the mempool: a row, not money.
        val receive = engine.snapshot().receiveAddress
        engine.admitForTesting(transaction(paying = 80_000, to = engine.scriptForTesting(change = false, index = receive.index), seed = 3))
        val snapshot = engine.snapshot()
        assertEquals(100_000L, snapshot.balanceSats)
        assertEquals(2, snapshot.transactions.size)

        // So neither an amount nor Max may reach for it.
        val over = engine.prepareSend(SendDraft(RECIPIENT, SendAmount.Exact(120_000)), RATES)
        assertEquals(SendPreparation.Failed(SendProblem.InsufficientFunds), over[FeeSpeed.Slow])
        val max = engine.prepareSend(SendDraft(RECIPIENT, SendAmount.Max), RATES)[FeeSpeed.Slow] as SendPreparation.Ready
        assertEquals(100_000L, max.prepared.totalSats)
    }

    @Test
    fun eachSpeedCarriesTheExactFeeOfItsOwnTransaction() = runBlocking {
        engine.open(ABANDON, BitcoinNetwork.Bitcoin, NO_SERVER)
        fund(100_000)

        val prepared = engine.prepareSend(SendDraft(RECIPIENT, SendAmount.Exact(10_000)), RATES)
            .mapValues { (it.value as SendPreparation.Ready).prepared }
        val fees = FeeSpeed.entries.map { prepared.getValue(it).feeSats }
        assertEquals("a faster speed costs more", fees.sortedDescending(), fees)
        assertEquals(3, fees.toSet().size)
        // One input and two outputs of native SegWit: 141 vbytes at 1 sat/vB.
        assertEquals(141L, prepared.getValue(FeeSpeed.Slow).feeSats)
        prepared.values.forEach { assertEquals(10_000L, it.amountSats) }

        // Max sends what is left after its own fee, at each speed.
        val max = engine.prepareSend(SendDraft(RECIPIENT, SendAmount.Max), RATES)
            .mapValues { (it.value as SendPreparation.Ready).prepared }
        max.values.forEach { assertEquals(100_000L, it.amountSats + it.feeSats) }
        assertTrue(max.getValue(FeeSpeed.Fast).amountSats < max.getValue(FeeSpeed.Slow).amountSats)
    }

    @Test
    fun aDustAmountIsRefusedByNameWithFundsToo() = runBlocking {
        engine.open(ABANDON, BitcoinNetwork.Bitcoin, NO_SERVER)
        fund(100_000)

        val prepared = engine.prepareSend(SendDraft(RECIPIENT, SendAmount.Exact(100)), RATES)
        assertEquals(SendPreparation.Failed(SendProblem.Dust), prepared[FeeSpeed.Normal])
        assertEquals("Amount is too small to send", SendProblem.Dust.message)
    }

    @Test
    fun reviewsShareOneChangeAddressHoweverManyAreBuilt() = runBlocking {
        engine.open(ABANDON, BitcoinNetwork.Bitcoin, NO_SERVER)
        fund(100_000)
        val before = engine.revealedChangeAddressCountForTesting()

        // Eight reviews, three transactions each, none of them sent.
        repeat(8) {
            val prepared = engine.prepareSend(SendDraft(RECIPIENT, SendAmount.Exact(10_000)), RATES)
            assertTrue(prepared.values.all { it is SendPreparation.Ready })
        }

        // A restore stops after 20 unused addresses in a row, so closed
        // reviews must not leave a trail of them.
        assertEquals(before + 1, engine.revealedChangeAddressCountForTesting())
    }

    @Test
    fun aBroadcastWithNoAnswerKeepsThePaymentAsPendingAndIsNeverRepeated() = runBlocking {
        engine.open(ABANDON, BitcoinNetwork.Bitcoin, NO_SERVER)
        fund(100_000)
        val prepared = (engine.prepareSend(SendDraft(RECIPIENT, SendAmount.Exact(10_000)), RATES)
            .getValue(FeeSpeed.Normal) as SendPreparation.Ready).prepared

        // Nothing listens at the server: the call fails without an answer,
        // and asking afterwards fails too. That is not "nothing was sent".
        val outcome = engine.send(prepared)
        assertTrue(outcome is SendOutcome.Unconfirmed)
        val txid = (outcome as SendOutcome.Unconfirmed).txid

        val snapshot = engine.snapshot()
        val held = snapshot.transactions.single { it.txid == txid }
        assertFalse(held.isConfirmed)
        // Its coins are spoken for: only the change is left to spend.
        assertEquals(100_000L - prepared.totalSats, snapshot.balanceSats)

        // The same review cannot be sent again.
        assertEquals(SendOutcome.Failed(SendFailure.Expired), engine.send(prepared))
    }

    @Test
    fun aPaymentJustSentOutlastsASyncThatDoesNotListItForTwoMinutes() = runBlocking {
        engine.open(ABANDON, BitcoinNetwork.Bitcoin, NO_SERVER)
        fund(100_000)
        val prepared = (engine.prepareSend(SendDraft(RECIPIENT, SendAmount.Exact(10_000)), RATES)
            .getValue(FeeSpeed.Normal) as SendPreparation.Ready).prepared
        val txid = engine.admitPreparedForTesting(prepared)
        val now = System.currentTimeMillis() / 1000

        // Inside the window the wallet's own record wins.
        val kept = engine.evictForTesting(txid, atSeconds = now + 30)
        assertTrue(kept.transactions.any { it.txid == txid })
        assertEquals(100_000L - prepared.totalSats, kept.balanceSats)

        // After it the server's word is final: the payment is dropped and
        // its coins are back.
        val dropped = engine.evictForTesting(txid, atSeconds = now + 200)
        assertFalse(dropped.transactions.any { it.txid == txid })
        assertEquals(100_000L, dropped.balanceSats)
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

        // A regtest node has no fee market until it has seen enough blocks
        // with payments in them: until then 5, 2 and 1 sat/vB stand in. Once
        // it has estimates of its own they are used, as any server's are.
        val rates = checkNotNull(engine.feeRates())
        val serverHasNoEstimates = URL("$url/fee-estimates").readText().trim() == "{}"
        if (serverHasNoEstimates) {
            assertEquals(1_250L, rates.satPerKwu(FeeSpeed.Fast))
            assertEquals(500L, rates.satPerKwu(FeeSpeed.Normal))
            assertEquals(250L, rates.satPerKwu(FeeSpeed.Slow))
        } else {
            assertTrue(FeeSpeed.entries.all { rates.satPerKwu(it) >= 250L })
        }
    }

    /**
     * Gives the wallet spendable coins without a chain: a payment to its own
     * first change address, which counts as spendable while unconfirmed,
     * where an incoming payment would not.
     */
    private suspend fun fund(sats: Long, seed: Int = 1) {
        engine.admitForTesting(transaction(paying = sats, to = engine.scriptForTesting(change = true, index = 0), seed = seed))
    }

    /** A serialized transaction with one made-up input and one output paying [to]. */
    private fun transaction(paying: Long, to: ByteArray, seed: Int): ByteArray {
        val bytes = ByteArrayOutputStream()
        bytes.write(byteArrayOf(2, 0, 0, 0)) // version 2
        bytes.write(1) // one input
        bytes.write(ByteArray(32) { seed.toByte() }) // the transaction it spends
        bytes.write(byteArrayOf(0, 0, 0, 0)) // that transaction's first output
        bytes.write(0) // no script
        bytes.write(byteArrayOf(-3, -1, -1, -1)) // sequence 0xfffffffd
        bytes.write(1) // one output
        bytes.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(paying).array())
        bytes.write(to.size)
        bytes.write(to)
        bytes.write(byteArrayOf(0, 0, 0, 0)) // no lock time
        return bytes.toByteArray()
    }

    /**
     * Just enough of an Esplora server for the server check, on this device:
     * it knows its height and, when given one, the hash of its first block.
     */
    private class EsploraStub(private val firstBlock: String?) : AutoCloseable {
        private val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val url = "http://127.0.0.1:${socket.localPort}"

        private val thread = thread(isDaemon = true, name = "esplora-stub") {
            while (!socket.isClosed) {
                val connection = runCatching { socket.accept() }.getOrNull() ?: break
                connection.use { answer(it) }
            }
        }

        private fun answer(connection: Socket) {
            val reader = connection.getInputStream().bufferedReader()
            val path = reader.readLine()?.split(" ")?.getOrNull(1).orEmpty()
            // The rest of the request, up to the empty line that ends it.
            while (!reader.readLine().isNullOrEmpty()) Unit
            val body = when {
                path.endsWith("/blocks/tip/height") -> "850000"
                path.endsWith("/block-height/0") -> firstBlock
                else -> null
            }
            val response = if (body != null) {
                "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: ${body.length}\r\n" +
                    "Connection: close\r\n\r\n$body"
            } else {
                "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
            }
            connection.getOutputStream().apply {
                write(response.toByteArray())
                flush()
            }
        }

        override fun close() {
            socket.close()
            thread.join(2_000)
        }
    }

    private companion object {
        const val ABANDON =
            "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
        const val RECIPIENT = "bc1qnjg0jd8228aq7egyzacy8cys3knf9xvrerkf9g"

        /** Nothing listens here, so a call fails at once instead of timing out. */
        const val NO_SERVER = "http://127.0.0.1:9"

        /** The first block of Bitcoin and of Signet: every chain has its own. */
        const val BITCOIN_FIRST_BLOCK = "000000000019d6689c085ae165831e934ff763ae46a2a6c172b3f1b60a8ce26f"
        const val SIGNET_FIRST_BLOCK = "00000008819873e925422c1ff0f99f7cc9bbb232af63a077a480a3633bee1ef6"
        val RATES = FeeRates(
            mapOf(FeeSpeed.Fast to 5_000L, FeeSpeed.Normal to 2_000L, FeeSpeed.Slow to 250L),
        )
    }
}
