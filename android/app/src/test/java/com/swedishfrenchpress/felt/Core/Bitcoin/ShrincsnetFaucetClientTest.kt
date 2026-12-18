package com.swedishfrenchpress.felt.Core.Bitcoin

import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** SHRINCSnet's faucet and its small proof of work (iOS `ShrincsnetFaucetClientTests`). */
class ShrincsnetFaucetClientTest {
    /** The same nonces the faucet's own Python solver finds. */
    @Test
    fun solveMatchesTheFaucetsReferenceSolver() = runBlocking {
        assertEquals("1070", ShrincsnetFaucetClient.solve("felt-test", 12))
        assertEquals("54504", ShrincsnetFaucetClient.solve("felt-test", 16))
        assertEquals("0", ShrincsnetFaucetClient.solve("anything", 0))
    }

    @Test
    fun leadingZeroBits() {
        assertEquals(16, ShrincsnetFaucetClient.leadingZeroBits(byteArrayOf(0x00, 0x00, 0x80.toByte())))
        assertEquals(12, ShrincsnetFaucetClient.leadingZeroBits(byteArrayOf(0x00, 0x0f)))
        assertEquals(0, ShrincsnetFaucetClient.leadingZeroBits(byteArrayOf(0xff.toByte())))
        assertEquals(16, ShrincsnetFaucetClient.leadingZeroBits(byteArrayOf(0x00, 0x00)))
    }

    @Test
    fun aClaimSolvesTheChallengeAndSendsTheAddress() = runBlocking {
        val address = "tb1qexampleaddress0000000000000000000000000"
        val challenge = "abc.1797354426.10.def"
        val txid = "a".repeat(64)
        var claimedUrl = ""
        var claimed = ""
        val client = ShrincsnetFaucetClient(
            baseUrl = "https://faucet.shrincsnet.com",
            get = { url ->
                assertEquals("https://faucet.shrincsnet.com/api/challenge", url)
                ShrincsnetAnswer(200, """{"challenge": "$challenge", "bits": 10}""")
            },
            postJson = { url, body ->
                claimedUrl = url
                claimed = body
                ShrincsnetAnswer(200, """{"txid": "$txid"}""")
            },
        )
        val receipt = client.claim(address)
        assertEquals(SignetFaucetReceipt(txid = txid, amountSats = 100_000, address = address), receipt)
        assertEquals("https://faucet.shrincsnet.com/api/claim", claimedUrl)
        val body = Json.parseToJsonElement(claimed).jsonObject
        assertEquals(address, body.getValue("address").jsonPrimitive.content)
        assertEquals(challenge, body.getValue("challenge").jsonPrimitive.content)
        assertEquals(100_000L, body.getValue("sats").jsonPrimitive.long)
        val nonce = body.getValue("nonce").jsonPrimitive.content
        val digest = MessageDigest.getInstance("SHA-256").digest("$challenge:$nonce".toByteArray())
        assertTrue(ShrincsnetFaucetClient.leadingZeroBits(digest) >= 10)
    }

    /** A faucet asking for far more work than today is declined, not solved. */
    @Test
    fun tooMuchWorkIsDeclined() = runBlocking {
        val client = ShrincsnetFaucetClient(
            get = { ShrincsnetAnswer(200, """{"challenge": "x", "bits": 40}""") },
            postJson = { _, _ -> fail("Nothing is claimed"); ShrincsnetAnswer(500, "") },
        )
        try {
            client.claim("tb1qexample")
            fail("Expected unreachable")
        } catch (refused: SignetFaucetException) {
            assertEquals(SignetFaucetError.Unreachable, refused.error)
        }
    }

    /**
     * The work for a claim stops when the claim is given up: leaving Receive
     * must not leave it running to its answer. 26 bits is tens of millions
     * of hashes, far more than the moment this waits.
     */
    @Test
    fun theWorkStopsWhenTheClaimIsGivenUp() = runBlocking {
        val client = ShrincsnetFaucetClient(
            get = { ShrincsnetAnswer(200, """{"challenge":"felt-test-stop","bits":26}""") },
            postJson = { _, _ -> ShrincsnetAnswer(200, """{"txid":"ab"}""") },
        )
        val started = System.nanoTime()
        val claim = async { runCatching { client.claim("tb1zme") } }
        delay(200)
        claim.cancel()
        val result = runCatching { withTimeout(3_000) { claim.await() } }
        assertTrue(result.exceptionOrNull() is CancellationException)
        assertTrue((System.nanoTime() - started) / 1_000_000 < 3_000)
    }

    @Test
    fun refusalsSayWhatTheFaucetSaid() {
        assertEquals(SignetFaucetError.Refused("Enter a signet address"), ShrincsnetFaucetClient.error(400, "enter a signet address"))
        assertEquals(SignetFaucetError.InvalidAddress, ShrincsnetFaucetClient.error(400, null))
        assertEquals(SignetFaucetError.RateLimited("Wait 12 minutes"), ShrincsnetFaucetClient.error(429, "wait 12 minutes"))
        val limited = ShrincsnetFaucetClient.error(429, "")
        assertTrue(limited is SignetFaucetError.RateLimited)
        assertFalse(limited.message.isEmpty())
        assertEquals(SignetFaucetError.Empty, ShrincsnetFaucetClient.error(503, null))
        assertEquals(SignetFaucetError.Unreachable, ShrincsnetFaucetClient.error(500, "boom"))
    }
}
