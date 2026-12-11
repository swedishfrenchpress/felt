package com.swedishfrenchpress.felt.Core.Bitcoin

import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SignetFaucetClientTest {
    private val address = "tb1q6rz28mcfaxtmd6v789l9rrlrusdprr9pqcpvkl"

    @Test
    fun claimPostsAddressAndDecodesReceipt() = runBlocking {
        val expectedTxid = "a".repeat(64)
        var capturedUrl: String? = null
        var capturedBody: String? = null

        val client = SignetFaucetClient(
            baseUrl = "https://faucet.feltwallet.com",
            postJson = { url, body ->
                capturedUrl = url
                capturedBody = body
                FaucetHttpResponse(
                    statusCode = 200,
                    body = """{"txid":"$expectedTxid","amountSats":35000,"address":"$address"}""",
                )
            },
        )

        val receipt = client.claim(address)
        assertEquals("https://faucet.feltwallet.com/claim", capturedUrl)
        assertTrue(capturedBody.orEmpty().contains(address))
        assertEquals(SignetFaucetReceipt(expectedTxid, 35_000L, address), receipt)
    }

    @Test
    fun claimMapsRateLimitError() = runBlocking {
        val client = SignetFaucetClient(
            postJson = { _, _ ->
                FaucetHttpResponse(
                    statusCode = 429,
                    body = """{"error":"rate_limited","message":"Try again tomorrow."}""",
                )
            },
        )

        try {
            client.claim(address)
            fail("Expected SignetFaucetException")
        } catch (ex: SignetFaucetException) {
            assertEquals(SignetFaucetError.RateLimited("Try again tomorrow."), ex.error)
        }
    }

    @Test
    fun claimMapsEmptyAndBusyErrors() = runBlocking {
        val emptyClient = SignetFaucetClient(
            postJson = { _, _ -> FaucetHttpResponse(503, """{"error":"empty"}""") },
        )
        try {
            emptyClient.claim(address)
            fail("Expected empty error")
        } catch (ex: SignetFaucetException) {
            assertEquals(SignetFaucetError.Empty, ex.error)
        }

        val busyClient = SignetFaucetClient(
            postJson = { _, _ -> FaucetHttpResponse(503, """{"error":"busy"}""") },
        )
        try {
            busyClient.claim(address)
            fail("Expected busy error")
        } catch (ex: SignetFaucetException) {
            assertEquals(SignetFaucetError.Busy, ex.error)
        }
    }

    @Test
    fun claimMapsNetworkFailureToUnreachable() = runBlocking {
        val client = SignetFaucetClient(
            postJson = { _, _ -> throw IOException("offline") },
        )

        try {
            client.claim(address)
            fail("Expected unreachable error")
        } catch (ex: SignetFaucetException) {
            assertEquals(SignetFaucetError.Unreachable, ex.error)
        }
    }
}
