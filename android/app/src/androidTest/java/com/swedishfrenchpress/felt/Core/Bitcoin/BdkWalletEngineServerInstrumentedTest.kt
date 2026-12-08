package com.swedishfrenchpress.felt.Core.Bitcoin

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.bitcoindevkit.Transaction
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The wallet engine and a server that is slow, or silent (PRODUCT.md, Sync):
 * the wallet is never held while the server is waited on, and an answer that
 * arrives for a wallet that has been closed, deleted or replaced is dropped.
 *
 * The server is a small one on this device that a test steers, so none of
 * this needs a network.
 */
@RunWith(AndroidJUnit4::class)
class BdkWalletEngineServerInstrumentedTest {
    private val directory = File(
        InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
        "engine-server-test-${UUID.randomUUID()}",
    )
    private val engine = BdkWalletEngine(directory)
    private val server = FakeEsploraServer()

    @After
    fun tearDown() = runBlocking {
        server.close()
        engine.close()
        directory.deleteRecursively()
        Unit
    }

    @Test
    fun aSyncShowsThePaymentTheServerKnowsOf() = runBlocking {
        engine.open(ABANDON, BitcoinNetwork.Regtest, server.url)
        val txid = server.pay(engine.scriptForTesting(change = false, index = 0), sats = 50_000)

        val synced = engine.sync().snapshot

        val payment = synced.transactions.single()
        assertEquals(txid, payment.txid)
        assertEquals(50_000L, payment.receivedSats)
        assertFalse(payment.isConfirmed)
    }

    /**
     * Deleting used to wait behind whatever the wallet was asking the server,
     * for as long as the server took: half a minute when it said nothing.
     */
    @Test
    fun deletingTheWalletDoesNotWaitForAServerThatNeverAnswers() = runBlocking {
        engine.open(ABANDON, BitcoinNetwork.Regtest, server.url)
        server.holdAnswers()
        val sync = async(Dispatchers.Default) { runCatching { engine.sync() } }
        // The wallet's question has reached the server, which says nothing.
        server.awaitQuestion()

        val started = SystemClock.elapsedRealtime()
        engine.close()
        engine.deleteStoredWallets()
        val took = SystemClock.elapsedRealtime() - started

        Log.i(TAG, "Deleting the wallet with a server that never answers took $took ms")
        assertTrue("deleting took $took ms", took < 2_000)
        assertTrue(directory.listFiles().orEmpty().isEmpty())
        // Whoever was waiting for the server is told at once the wallet is gone.
        val outcome = withTimeout(2_000) { sync.await() }
        assertTrue("${outcome.exceptionOrNull()}", outcome.exceptionOrNull() is WalletClosedException)
    }

    /** The wallet answers while the server is waited on: it is not held. */
    @Test
    fun theWalletAnswersWhileTheServerIsWaitedOn() = runBlocking {
        engine.open(ABANDON, BitcoinNetwork.Regtest, server.url)
        server.holdAnswers()
        val sync = async(Dispatchers.Default) { runCatching { engine.sync() } }
        server.awaitQuestion()

        val started = SystemClock.elapsedRealtime()
        val first = engine.snapshot().receiveAddress
        val next = checkNotNull(engine.revealNextReceiveAddress())
        val took = SystemClock.elapsedRealtime() - started

        assertTrue("showing an address took $took ms", took < 2_000)
        assertEquals(first.index + 1, next.index)

        // Released, the server's answer is still this wallet's to take.
        server.releaseAnswers()
        assertTrue(withTimeout(10_000) { sync.await() }.isSuccess)
    }

    @Test
    fun anAnswerThatArrivesAfterTheWalletWasClosedIsDropped() = runBlocking {
        engine.open(ABANDON, BitcoinNetwork.Regtest, server.url)
        val txid = server.pay(engine.scriptForTesting(change = false, index = 0), sats = 50_000)
        server.holdAnswers()
        val sync = async(Dispatchers.Default) { runCatching { engine.sync() } }
        server.awaitQuestion()

        // Closed, and the same seed opened again: the answer on its way
        // would fit this wallet too, and still is not its to take.
        engine.close()
        engine.open(ABANDON, BitcoinNetwork.Regtest, NO_SERVER)
        server.releaseAnswers()
        server.awaitQuiet()

        assertTrue(withTimeout(2_000) { sync.await() }.exceptionOrNull() is WalletClosedException)
        assertTrue("nothing was applied", engine.snapshot().transactions.isEmpty())
        // Nothing was written either: the store opens as empty as it was.
        engine.close()
        engine.open(ABANDON, BitcoinNetwork.Regtest, server.url)
        assertTrue("nothing was written", engine.snapshot().transactions.isEmpty())

        // Asked by the wallet that is open, the same answer is taken.
        assertEquals(txid, engine.sync().snapshot.transactions.single().txid)
    }

    /**
     * Conversations with the server take turns in the order they were asked
     * for, so a payment is reviewed and sent in that order even behind a sync
     * that is still waiting.
     */
    @Test
    fun conversationsWithTheServerTakeTurnsInTheOrderAsked() = runBlocking {
        engine.open(ABANDON, BitcoinNetwork.Regtest, server.url)
        server.holdAnswers()
        val sync = async(Dispatchers.Default) { runCatching { engine.sync() } }
        server.awaitQuestion()
        val asked = server.questionCount

        // Fee estimates are asked for behind the sync and wait their turn.
        val fees = async(Dispatchers.Default) { runCatching { engine.feeRates() } }
        delay(500)
        assertFalse(fees.isCompleted)
        assertFalse("nothing is asked out of turn", server.questions.any { it.endsWith("/fee-estimates") })
        assertEquals(asked, server.questionCount)

        server.releaseAnswers()
        assertTrue(withTimeout(10_000) { sync.await() }.isSuccess)
        assertTrue(withTimeout(10_000) { fees.await() }.isSuccess)
        assertTrue(server.questions.last().endsWith("/fee-estimates"))
    }

    @Test
    fun feeRatesAcceptsHttp203FromMempoolStyleServer() = runBlocking {
        server.feeEstimatesStatus = "203 Non-Authoritative Information"
        server.feeEstimatesBody = """{"1":14.5,"6":6.25,"144":1.5}"""
        engine.open(ABANDON, BitcoinNetwork.Bitcoin, server.url)

        val rates = checkNotNull(engine.feeRates())

        assertEquals(3_625L, rates.satPerKwu(FeeSpeed.Fast))
        assertEquals(1_563L, rates.satPerKwu(FeeSpeed.Normal))
        assertEquals(375L, rates.satPerKwu(FeeSpeed.Slow))
    }

    @Test
    fun feeRatesFallsBackToMempoolPreciseWhenEndpointIsRemoved() = runBlocking {
        server.feeEstimatesStatus = "404 Not Found"
        server.feeEstimatesBody = "Not found"
        server.mempoolPreciseBody =
            """{"fastestFee":10.5,"halfHourFee":6.0,"hourFee":3.25,"economyFee":1.2,"minimumFee":0.5}"""
        engine.open(ABANDON, BitcoinNetwork.Bitcoin, server.url)

        val rates = checkNotNull(engine.feeRates())

        assertEquals(2_625L, rates.satPerKwu(FeeSpeed.Fast))
        assertEquals(813L, rates.satPerKwu(FeeSpeed.Normal))
        assertEquals(300L, rates.satPerKwu(FeeSpeed.Slow))
        assertTrue(server.questions.any { it.endsWith("/fee-estimates") })
        assertTrue(server.questions.any { it.endsWith("/v1/fees/precise") })
    }

    @Test
    fun aPaymentTheServerTakesIsSentOnceAndHeldByTheWallet() = runBlocking {
        engine.open(ABANDON, BitcoinNetwork.Regtest, server.url)
        fund(100_000)
        val prepared = review(10_000)

        val outcome = engine.send(prepared)

        assertTrue("$outcome", outcome is SendOutcome.Sent)
        val txid = (outcome as SendOutcome.Sent).txid
        assertEquals(listOf(txid), server.broadcasts)
        val snapshot = engine.snapshot()
        assertTrue(snapshot.transactions.any { it.txid == txid })
        assertEquals(100_000L - prepared.totalSats, snapshot.balanceSats)
        // The same review cannot be sent again.
        assertEquals(SendOutcome.Failed(SendFailure.Expired), engine.send(prepared))
        assertEquals(1, server.broadcasts.size)
    }

    @Test
    fun aPaymentTheServerRefusesIsNotSentAndItsCoinsStay() = runBlocking {
        engine.open(ABANDON, BitcoinNetwork.Regtest, server.url)
        fund(100_000)
        val prepared = review(10_000)
        server.refuseBroadcasts = true

        assertEquals(SendOutcome.Failed(SendFailure.Rejected), engine.send(prepared))

        val snapshot = engine.snapshot()
        assertEquals(1, snapshot.transactions.size)
        assertEquals(100_000L, snapshot.balanceSats)
    }

    /**
     * A review and its payment keep their order behind a sync that is still
     * waiting, and the payment is built from the wallet as the sync left it.
     */
    @Test
    fun aPaymentAskedForDuringASyncIsReviewedAndSentAfterIt() = runBlocking {
        engine.open(ABANDON, BitcoinNetwork.Regtest, server.url)
        fund(100_000)
        server.holdAnswers()
        val sync = async(Dispatchers.Default) { runCatching { engine.sync() } }
        server.awaitQuestion()

        val sent = async(Dispatchers.Default) { engine.send(review(10_000)) }
        delay(500)
        assertFalse(sent.isCompleted)
        assertTrue("nothing is sent out of turn", server.broadcasts.isEmpty())

        server.releaseAnswers()
        assertTrue(withTimeout(10_000) { sync.await() }.isSuccess)
        assertTrue(withTimeout(10_000) { sent.await() } is SendOutcome.Sent)
        assertEquals(1, server.broadcasts.size)
    }

    @Test
    fun closingTheWalletEndsTheWaitForAPaymentOnItsWay() = runBlocking {
        engine.open(ABANDON, BitcoinNetwork.Regtest, server.url)
        fund(100_000)
        val prepared = review(10_000)
        server.holdAnswers()
        val sent = async(Dispatchers.Default) { runCatching { engine.send(prepared) } }
        server.awaitQuestion()

        engine.close()

        // There is no wallet left to keep the payment in.
        assertTrue(withTimeout(2_000) { sent.await() }.exceptionOrNull() is WalletClosedException)
    }

    /**
     * Spendable coins without a chain: a payment to the wallet's own first
     * change address, which the server lists too, so a sync keeps it.
     */
    private suspend fun fund(sats: Long) {
        val script = engine.scriptForTesting(change = true, index = 0)
        server.pay(script, sats)
        engine.admitForTesting(rawTransaction(sats, script))
    }

    private suspend fun review(sats: Long): PreparedSend =
        (engine.prepareSend(SendDraft(RECIPIENT, SendAmount.Exact(sats)), RATES)
            .getValue(FeeSpeed.Normal) as SendPreparation.Ready).prepared

    /**
     * An Esplora server on this device: a one-block regtest chain, the
     * payments a test gives it, and answers it can hold back until released.
     */
    private class FakeEsploraServer : AutoCloseable {
        private val socket = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
        val url = "http://127.0.0.1:${socket.localPort}"

        /** Every path asked for, in the order the questions arrived. */
        val questions = CopyOnWriteArrayList<String>()
        val questionCount: Int get() = questions.size

        /** The id of every transaction handed in for broadcast. */
        val broadcasts = CopyOnWriteArrayList<String>()

        /** Makes the server turn down every transaction handed to it. */
        @Volatile
        var refuseBroadcasts = false

        @Volatile
        var feeEstimatesStatus = "200 OK"

        @Volatile
        var feeEstimatesBody = "{}"

        @Volatile
        var mempoolPreciseBody: String? = null

        private val paymentsByScriptHash = ConcurrentHashMap<String, String>()
        private val connections = CopyOnWriteArrayList<Socket>()

        @Volatile
        private var release: CountDownLatch? = null

        @Volatile
        private var firstQuestion = CountDownLatch(1)
        private val waiting = AtomicInteger(0)
        private val lastActivity = AtomicLong(SystemClock.elapsedRealtime())

        private val acceptor = thread(isDaemon = true, name = "fake-esplora") {
            while (!socket.isClosed) {
                val connection = runCatching { socket.accept() }.getOrNull() ?: break
                connections += connection
                thread(isDaemon = true, name = "fake-esplora-answer") {
                    runCatching { connection.use { answer(it) } }
                    connections -= connection
                    lastActivity.set(SystemClock.elapsedRealtime())
                }
            }
        }

        /** From now on every answer waits for [releaseAnswers]. */
        fun holdAnswers() {
            firstQuestion = CountDownLatch(1)
            release = CountDownLatch(1)
        }

        fun releaseAnswers() {
            release?.countDown()
            release = null
        }

        /** Returns once a question has arrived that is being held. */
        fun awaitQuestion() {
            check(firstQuestion.await(10, TimeUnit.SECONDS)) { "The wallet never asked the server." }
        }

        /** Returns once every answer is out and nothing more has been asked for a moment. */
        fun awaitQuiet() {
            val deadline = SystemClock.elapsedRealtime() + 20_000
            while (SystemClock.elapsedRealtime() < deadline) {
                val idleFor = SystemClock.elapsedRealtime() - lastActivity.get()
                if (waiting.get() == 0 && connections.isEmpty() && idleFor > 700) return
                Thread.sleep(50)
            }
            error("The server never went quiet.")
        }

        /**
         * The server now knows of an unconfirmed payment of [sats] to
         * [script]. Returns its transaction id.
         */
        fun pay(script: ByteArray, sats: Long): String {
            val bytes = rawTransaction(sats, script)
            val txid = Transaction(bytes).computeTxid().toString()
            val spent = "07".repeat(32)
            paymentsByScriptHash[MessageDigest.getInstance("SHA-256").digest(script).hex()] =
                """{"txid":"$txid","version":2,"locktime":0,"vin":[{"txid":"$spent","vout":0,""" +
                """"prevout":null,"scriptsig":"","scriptsig_asm":"","witness":[],"is_coinbase":false,""" +
                """"sequence":4294967293}],"vout":[{"scriptpubkey":"${script.hex()}","value":$sats}],""" +
                """"size":${bytes.size},"weight":${bytes.size * 4},"fee":0,"status":{"confirmed":false}}"""
            return txid
        }

        private fun answer(connection: Socket) {
            val reader = connection.getInputStream().bufferedReader()
            val request = reader.readLine()?.split(" ").orEmpty()
            val path = request.getOrNull(1).orEmpty()
            // The rest of the request: its headers, up to the empty line that
            // ends them, then as much body as they announce.
            var bodyLength = 0
            while (true) {
                val header = reader.readLine()
                if (header.isNullOrEmpty()) break
                if (header.startsWith("content-length:", ignoreCase = true)) {
                    bodyLength = header.substringAfter(":").trim().toInt()
                }
            }
            val sent = CharArray(bodyLength).also { buffer ->
                var read = 0
                while (read < bodyLength) read += reader.read(buffer, read, bodyLength - read).also { if (it < 0) return }
            }.concatToString()
            questions += path
            lastActivity.set(SystemClock.elapsedRealtime())
            release?.let { held ->
                waiting.incrementAndGet()
                firstQuestion.countDown()
                held.await()
                waiting.decrementAndGet()
            }
            if (request.firstOrNull() == "POST" && path.endsWith("/tx")) {
                val response = if (refuseBroadcasts) {
                    val refusal = """sendrawtransaction RPC error: {"code":-26,"message":"min relay fee not met"}"""
                    "HTTP/1.1 400 Bad Request\r\nContent-Type: text/plain\r\nContent-Length: ${refusal.length}\r\n" +
                        "Connection: close\r\n\r\n$refusal"
                } else {
                    val txid = Transaction(sent.trim().chunked(2).map { it.toInt(16).toByte() }.toByteArray())
                        .computeTxid().toString()
                    broadcasts += txid
                    "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: ${txid.length}\r\n" +
                        "Connection: close\r\n\r\n$txid"
                }
                connection.getOutputStream().apply {
                    write(response.toByteArray())
                    flush()
                }
                return
            }
            if (path.endsWith("/fee-estimates")) {
                val status = feeEstimatesStatus
                val body = feeEstimatesBody
                val response = "HTTP/1.1 $status\r\nContent-Type: application/json\r\nContent-Length: ${body.length}\r\n" +
                    "Connection: close\r\n\r\n$body"
                connection.getOutputStream().apply {
                    write(response.toByteArray())
                    flush()
                }
                return
            }
            if (path.endsWith("/v1/fees/precise")) {
                val body = mempoolPreciseBody
                val response = if (body != null) {
                    "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.length}\r\n" +
                        "Connection: close\r\n\r\n$body"
                } else {
                    "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                }
                connection.getOutputStream().apply {
                    write(response.toByteArray())
                    flush()
                }
                return
            }
            val body = when {
                path.endsWith("/blocks/tip/height") -> "0"
                path.endsWith("/blocks/tip/hash") -> REGTEST_FIRST_BLOCK
                path.endsWith("/block-height/0") -> REGTEST_FIRST_BLOCK
                path.endsWith("/blocks") || path.endsWith("/blocks/0") -> "[$REGTEST_FIRST_BLOCK_SUMMARY]"
                "/scripthash/" in path && path.endsWith("/txs") ->
                    "[${paymentsByScriptHash[path.substringAfter("/scripthash/").substringBefore("/")].orEmpty()}]"
                "/scripthash/" in path -> "[]"
                else -> null
            }
            val response = if (body != null) {
                "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.length}\r\n" +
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
            releaseAnswers()
            socket.close()
            connections.forEach { runCatching { it.close() } }
            acceptor.join(2_000)
        }

        private fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val TAG = "FeltEngineServerTest"
        const val RECIPIENT = "bcrt1qw508d6qejxtdg4y5r3zarvary0c5xw7kygt080"
        val RATES = FeeRates(
            mapOf(FeeSpeed.Fast to 5_000L, FeeSpeed.Normal to 2_000L, FeeSpeed.Slow to 250L),
        )

        /** A serialized transaction with one made-up input and one output paying [to]. */
        fun rawTransaction(paying: Long, to: ByteArray): ByteArray {
            val bytes = ByteArrayOutputStream()
            bytes.write(byteArrayOf(2, 0, 0, 0)) // version 2
            bytes.write(1) // one input
            bytes.write(ByteArray(32) { 7 }) // the transaction it spends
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

        const val ABANDON =
            "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"

        /** Nothing listens here, so a call fails at once instead of timing out. */
        const val NO_SERVER = "http://127.0.0.1:9"
        const val REGTEST_FIRST_BLOCK = "0f9188f13cb7b2c71f2a335e3a4fc328bf5beb436012afca590b1a11466e2206"
        const val REGTEST_FIRST_BLOCK_SUMMARY =
            """{"id":"$REGTEST_FIRST_BLOCK","height":0,"version":1,"timestamp":1296688602,"tx_count":1,""" +
                """"size":285,"weight":1140,"merkle_root":"4a5e1e4baab89f3a32518a88c31bc87f618f76673e2cc77ab2127b7afdeda33b",""" +
                """"previousblockhash":null,"mediantime":1296688602,"nonce":2,"bits":545259519,"difficulty":0}"""
    }
}
