package com.swedishfrenchpress.felt.Core.Bitcoin

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** A confirmed broadcast from felt's Signet faucet. */
@Serializable
data class SignetFaucetReceipt(
    val txid: String,
    val amountSats: Long,
    val address: String,
)

/** Factual failures returned when requesting Signet test coins. */
sealed class SignetFaucetError(val message: String) {
    data class RateLimited(val serverMessage: String) : SignetFaucetError(serverMessage)

    /** The faucet turned the claim down and said why, in its own words. */
    data class Refused(val serverMessage: String) : SignetFaucetError(serverMessage)
    data object Empty : SignetFaucetError("The faucet is empty right now.")
    data object Busy : SignetFaucetError("Waiting for the next Signet block. Try again in a few minutes.")
    data object InvalidAddress : SignetFaucetError("Couldn't send to this address.")
    data object Unreachable : SignetFaucetError("Couldn't reach the faucet. Try again in a moment.")
}

class SignetFaucetException(val error: SignetFaucetError) : Exception(error.message)

internal data class FaucetHttpResponse(val statusCode: Int, val body: String)

/**
 * Talks to felt's self-hosted Signet faucet to deposit test coins into the
 * current Signet receive address. Never used on Bitcoin mainnet.
 */
class SignetFaucetClient internal constructor(
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val postJson: suspend (url: String, jsonBody: String) -> FaucetHttpResponse = ::defaultPostJson,
) {
    suspend fun claim(address: String): SignetFaucetReceipt {
        val endpoint = "${baseUrl.trimEnd('/')}/claim"
        val body = json.encodeToString(ClaimRequest(address = address))
        val response = try {
            postJson(endpoint, body)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            throw SignetFaucetException(SignetFaucetError.Unreachable)
        }

        if (response.statusCode == 200) {
            return try {
                json.decodeFromString<SignetFaucetReceipt>(response.body)
            } catch (_: Throwable) {
                throw SignetFaucetException(SignetFaucetError.Unreachable)
            }
        }

        val serverError = runCatching {
            json.decodeFromString<ErrorResponse>(response.body)
        }.getOrNull()

        val mapped = when (response.statusCode) {
            400 -> SignetFaucetError.InvalidAddress
            429 -> {
                val detail = serverError?.message?.trim()?.takeIf { it.isNotEmpty() }
                    ?: "You already requested Signet bitcoin recently. Try again later."
                SignetFaucetError.RateLimited(detail)
            }
            503 -> when (serverError?.error) {
                "empty" -> SignetFaucetError.Empty
                "busy" -> SignetFaucetError.Busy
                else -> SignetFaucetError.Unreachable
            }
            else -> SignetFaucetError.Unreachable
        }
        throw SignetFaucetException(mapped)
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://faucet.feltwallet.com"

        val shared: SignetFaucetClient by lazy { SignetFaucetClient() }

        private val json = Json { ignoreUnknownKeys = true }
        private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
        private val httpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .callTimeout(20, TimeUnit.SECONDS)
                .build()
        }

        private suspend fun defaultPostJson(url: String, jsonBody: String): FaucetHttpResponse =
            withContext(Dispatchers.IO) {
                val request = Request.Builder()
                    .url(url)
                    .post(jsonBody.toRequestBody(jsonMediaType))
                    .header("Accept", "application/json")
                    .build()
                httpClient.newCall(request).execute().use { response ->
                    FaucetHttpResponse(
                        statusCode = response.code,
                        body = response.body?.string().orEmpty(),
                    )
                }
            }
    }
}

@Serializable
private data class ClaimRequest(val address: String)

@Serializable
private data class ErrorResponse(
    val error: String? = null,
    val message: String? = null,
)
