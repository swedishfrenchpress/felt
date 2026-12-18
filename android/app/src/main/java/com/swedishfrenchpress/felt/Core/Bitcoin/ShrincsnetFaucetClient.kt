package com.swedishfrenchpress.felt.Core.Bitcoin

import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import kotlin.coroutines.coroutineContext

/**
 * Asks SHRINCSnet's public faucet (`faucet.shrincsnet.com`, run by the
 * network's operators, not by felt) for test coins (iOS
 * `ShrincsnetFaucetClient`). Each claim needs a small proof of work: the
 * faucet hands out a challenge, and the wallet finds a nonce whose
 * `sha256("<challenge>:<nonce>")` starts with the asked number of zero bits.
 * Never used on Bitcoin mainnet.
 */
class ShrincsnetFaucetClient internal constructor(
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val get: suspend (url: String) -> ShrincsnetAnswer = ::defaultGet,
    private val postJson: suspend (url: String, body: String) -> ShrincsnetAnswer = ::defaultPost,
) {
    suspend fun claim(address: String): SignetFaucetReceipt {
        val challenge = fetchChallenge()
        if (challenge.bits !in 0..MAX_BITS) throw SignetFaucetException(SignetFaucetError.Unreachable)

        // Off the caller's thread, and stopped with the caller: leaving
        // Receive, or changing network, ends the work instead of leaving it
        // running to its answer.
        val nonce = withContext(Dispatchers.Default) { solve(challenge.challenge, challenge.bits) }

        val body = json.encodeToString(
            ClaimRequest.serializer(),
            ClaimRequest(address = address, sats = CLAIM_SATS, challenge = challenge.challenge, nonce = nonce),
        )
        val answer = send { postJson("${baseUrl.trimEnd('/')}/api/claim", body) }
        if (answer.status == 200) {
            val claimed = runCatching { json.decodeFromString(ClaimAnswer.serializer(), answer.body) }.getOrNull()
                ?: throw SignetFaucetException(SignetFaucetError.Unreachable)
            return SignetFaucetReceipt(txid = claimed.txid, amountSats = CLAIM_SATS, address = address)
        }
        val message = runCatching { json.decodeFromString(ErrorAnswer.serializer(), answer.body) }.getOrNull()?.error?.trim()
        throw SignetFaucetException(error(answer.status, message))
    }

    private suspend fun fetchChallenge(): Challenge {
        val answer = send { get("${baseUrl.trimEnd('/')}/api/challenge") }
        val challenge = if (answer.status == 200) {
            runCatching { json.decodeFromString(Challenge.serializer(), answer.body) }.getOrNull()
        } else {
            null
        }
        return challenge ?: throw SignetFaucetException(
            if (answer.status == 429) error(429, null) else SignetFaucetError.Unreachable,
        )
    }

    private suspend fun send(call: suspend () -> ShrincsnetAnswer): ShrincsnetAnswer = try {
        call()
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Exception) {
        throw SignetFaucetException(SignetFaucetError.Unreachable)
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://faucet.shrincsnet.com"

        /**
         * What one claim asks for: 100,000 test sats. Enough for many
         * payments at SHRINCSnet's 1 sat/vB, and well under the faucet's
         * daily cap.
         */
        const val CLAIM_SATS = 100_000L

        /**
         * The most work felt does for one claim. 18 bits, today's ask, is
         * about 260,000 hashes, a fraction of a second. A faucet asking for
         * far more would keep the phone busy for minutes, so felt declines
         * instead.
         */
        const val MAX_BITS = 26

        val shared: ShrincsnetFaucetClient by lazy { ShrincsnetFaucetClient() }

        private val json = Json { ignoreUnknownKeys = true }
        private val jsonType = "application/json".toMediaType()
        private val client: OkHttpClient by lazy { ShrincsnetHttp.client(requestSeconds = 15, callSeconds = 20) }

        private suspend fun defaultGet(url: String): ShrincsnetAnswer =
            ShrincsnetHttp.send(client, Request.Builder().url(url).header("Accept", "application/json").build())

        private suspend fun defaultPost(url: String, body: String): ShrincsnetAnswer = ShrincsnetHttp.send(
            client,
            Request.Builder().url(url).post(body.toRequestBody(jsonType)).header("Accept", "application/json").build(),
        )

        /**
         * What a refused claim means to the person asking. The faucet says
         * why in a short English line, which felt shows as it is, with a
         * capital first.
         */
        fun error(status: Int, message: String?): SignetFaucetError {
            val said = message?.takeIf { it.isNotEmpty() }?.let { it.substring(0, 1).uppercase() + it.substring(1) }
            return when (status) {
                429 -> SignetFaucetError.RateLimited(said ?: "You already asked SHRINCSnet's faucet recently. Try again later.")
                400 -> said?.let { SignetFaucetError.Refused(it) } ?: SignetFaucetError.InvalidAddress
                503 -> SignetFaucetError.Empty
                else -> SignetFaucetError.Unreachable
            }
        }

        /**
         * The first nonce, counting up from 0, whose hash with the challenge
         * starts with [bits] zero bits. Stops when the caller is cancelled.
         */
        suspend fun solve(challenge: String, bits: Int): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val prefix = "$challenge:".toByteArray(Charsets.UTF_8)
            var counter = 0L
            while (true) {
                val nonce = counter.toString()
                digest.reset()
                digest.update(prefix)
                digest.update(nonce.toByteArray(Charsets.UTF_8))
                if (leadingZeroBits(digest.digest()) >= bits) return nonce
                counter += 1
                if (counter and 0xFFFF == 0L) coroutineContext.ensureActive()
            }
        }

        fun leadingZeroBits(bytes: ByteArray): Int {
            var count = 0
            for (byte in bytes) {
                val value = byte.toInt() and 0xff
                if (value == 0) {
                    count += 8
                    continue
                }
                return count + Integer.numberOfLeadingZeros(value) - 24
            }
            return count
        }
    }

    @Serializable
    private data class Challenge(val challenge: String, val bits: Int)

    @Serializable
    private data class ClaimRequest(val address: String, val sats: Long, val challenge: String, val nonce: String)

    @Serializable
    private data class ClaimAnswer(val txid: String)

    @Serializable
    private data class ErrorAnswer(val error: String? = null)
}
