package com.swedishfrenchpress.felt.Core.Bitcoin

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** One answer from SHRINCSnet's own services: its status and body. */
internal data class ShrincsnetAnswer(val status: Int, val body: String)

/**
 * How felt asks SHRINCSnet's own services (its MCP server and its faucet),
 * which are run by the network's operators and not by felt (iOS
 * `ShrincsnetHTTP`). As the wallet's other requests: nothing is cached, no
 * cookie is kept or sent, and an answer past a set size is refused rather
 * than read into memory.
 */
internal object ShrincsnetHttp {
    /** The largest answer taken. The answers are a few kilobytes of JSON. */
    const val MAXIMUM_RESPONSE_BYTES = 2L * 1024L * 1024L

    /** A client with no cache and no cookies, given up on after [requestSeconds], or [callSeconds] in all. */
    fun client(requestSeconds: Long, callSeconds: Long): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(requestSeconds, TimeUnit.SECONDS)
        .readTimeout(requestSeconds, TimeUnit.SECONDS)
        .writeTimeout(requestSeconds, TimeUnit.SECONDS)
        .callTimeout(callSeconds, TimeUnit.SECONDS)
        .cache(null)
        .build()

    /**
     * Sends [request] and reads its answer, bounded in size. Cancelling the
     * caller cancels the call.
     */
    suspend fun send(client: OkHttpClient, request: Request): ShrincsnetAnswer = withContext(Dispatchers.IO) {
        val call = client.newCall(request.newBuilder().header("Cache-Control", "no-store").build())
        val response = suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        if (continuation.isActive) continuation.resume(response) else response.close()
                    }
                },
            )
        }
        response.use { ShrincsnetAnswer(it.code, readBounded(it)) }
    }

    private fun readBounded(response: Response): String {
        val body = response.body ?: return ""
        if (body.contentLength() > MAXIMUM_RESPONSE_BYTES) throw IOException("The answer is too large.")
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8_192)
        body.byteStream().use { input ->
            var total = 0L
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > MAXIMUM_RESPONSE_BYTES) throw IOException("The answer is too large.")
                out.write(buffer, 0, read)
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }

    /**
     * The JSON of an MCP server's answer. The server may send it plain, or
     * as a server-sent event (lines starting `data:`), which the request must
     * say it accepts; the last event's data is then the answer.
     */
    fun jsonFromMcp(text: String): String {
        if (text.trimStart().startsWith("{")) return text
        val events = mutableListOf(mutableListOf<String>())
        for (line in text.split("\r\n", "\n", "\r")) {
            if (line.isEmpty()) {
                if (events.last().isNotEmpty()) events += mutableListOf<String>()
            } else if (line.startsWith("data:")) {
                events.last() += line.removePrefix("data:").trimStart(' ')
            }
        }
        val last = events.lastOrNull { it.isNotEmpty() } ?: return text
        return last.joinToString("\n")
    }
}
