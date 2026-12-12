package com.swedishfrenchpress.felt.Core.Update

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** Network boundary for fetching update metadata and streaming APK bytes. */
interface AppUpdateTransport {
    suspend fun fetchManifest(url: String): AppUpdateManifest

    /**
     * Streams the APK at [url] into [destination], reporting progress, and
     * returns the lowercase hex SHA-256 digest of the written file.
     */
    suspend fun downloadApk(
        url: String,
        destination: File,
        onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
    ): String
}

/**
 * OkHttp-backed [AppUpdateTransport]. Enforces HTTPS across redirects, caps
 * response sizes, hashes the APK while streaming, and cleans up partial files
 * on error or cancellation.
 */
class OkHttpAppUpdateTransport(
    client: OkHttpClient = defaultClient(),
    private val allowLoopbackHttp: Boolean = false,
) : AppUpdateTransport {
    // Enforce the URL transport policy on every redirect hop (including
    // intermediate hops), not just on the final response URL.
    private val client: OkHttpClient = client.newBuilder()
        .followRedirects(true)
        .followSslRedirects(allowLoopbackHttp)
        .addNetworkInterceptor { chain ->
            val requestUrl = chain.request().url.toString()
            if (!AppUpdateManifest.isAllowedUrl(requestUrl, allowLoopbackHttp)) {
                throw IOException("Update request did not use HTTPS.")
            }
            chain.proceed(chain.request())
        }
        .build()

    override suspend fun fetchManifest(url: String): AppUpdateManifest = withContext(Dispatchers.IO) {
        require(AppUpdateManifest.isAllowedUrl(url, allowLoopbackHttp)) {
            "Update manifest URL must use HTTPS."
        }
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("Cache-Control", "no-cache")
            .build()
        val call = client.newCall(request)
        val cancelHandle = coroutineContext.job.invokeOnCompletion { cause ->
            if (cause is CancellationException) call.cancel()
        }
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("Update server returned HTTP ${response.code}.")
                }
                val finalUrl = response.request.url.toString()
                if (!AppUpdateManifest.isAllowedUrl(finalUrl, allowLoopbackHttp)) {
                    throw IOException("Update manifest redirect did not use HTTPS.")
                }
                val body = response.body ?: throw IOException("Empty update manifest response.")
                val contentLength = body.contentLength()
                if (contentLength > MAX_MANIFEST_BYTES) {
                    throw IOException("Update manifest is unexpectedly large.")
                }
                val bytes = body.byteStream().use { input ->
                    val buffer = ByteArray(4_096)
                    val out = java.io.ByteArrayOutputStream()
                    var total = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > MAX_MANIFEST_BYTES) {
                            throw IOException("Update manifest is unexpectedly large.")
                        }
                        out.write(buffer, 0, read)
                    }
                    out.toByteArray()
                }
                AppUpdateManifest.parse(
                    rawJson = bytes.decodeToString(),
                    allowLoopbackHttp = allowLoopbackHttp,
                )
            }
        } finally {
            cancelHandle.dispose()
        }
    }

    override suspend fun downloadApk(
        url: String,
        destination: File,
        onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        require(AppUpdateManifest.isAllowedUrl(url, allowLoopbackHttp)) {
            "APK download URL must use HTTPS."
        }
        destination.parentFile?.mkdirs()
        val partFile = File(destination.parentFile, "${destination.name}.part")
        if (partFile.exists()) partFile.delete()

        val request = Request.Builder()
            .url(url)
            .header("Cache-Control", "no-cache")
            .build()
        val call = client.newCall(request)
        val cancelHandle = coroutineContext.job.invokeOnCompletion { cause ->
            if (cause is CancellationException) call.cancel()
        }
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("Download failed with HTTP ${response.code}.")
                }
                val finalUrl = response.request.url.toString()
                if (!AppUpdateManifest.isAllowedUrl(finalUrl, allowLoopbackHttp)) {
                    throw IOException("APK download redirect did not use HTTPS.")
                }
                val body = response.body ?: throw IOException("Empty APK download response.")
                val totalBytes = body.contentLength().takeIf { it > 0L }
                if (totalBytes != null && totalBytes > MAX_APK_BYTES) {
                    throw IOException("Update package is unexpectedly large.")
                }

                val digest = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(16_384)
                var downloaded = 0L
                var lastReported = 0L
                onProgress(0L, totalBytes)

                body.byteStream().use { input ->
                    FileOutputStream(partFile).use { output ->
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            downloaded += read
                            if (downloaded > MAX_APK_BYTES) {
                                throw IOException("Update package is unexpectedly large.")
                            }
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            if (downloaded - lastReported >= PROGRESS_REPORT_STEP_BYTES) {
                                lastReported = downloaded
                                onProgress(downloaded, totalBytes)
                            }
                        }
                        output.fd.sync()
                    }
                }
                onProgress(downloaded, totalBytes ?: downloaded)
                if (destination.exists()) destination.delete()
                if (!partFile.renameTo(destination)) {
                    throw IOException("Could not save the downloaded update.")
                }
                digest.digest().toHexString()
            }
        } catch (error: Throwable) {
            partFile.delete()
            throw error
        } finally {
            cancelHandle.dispose()
        }
    }

    companion object {
        private const val MAX_MANIFEST_BYTES = 256L * 1024L
        private const val MAX_APK_BYTES = 250L * 1024L * 1024L
        private const val PROGRESS_REPORT_STEP_BYTES = 64L * 1024L

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(false)
            .build()
    }
}

internal fun sha256OfFile(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(16_384)
    file.inputStream().use { input ->
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().toHexString()
}

internal fun ByteArray.toHexString(): String = buildString(size * 2) {
    for (byte in this@toHexString) {
        val value = byte.toInt() and 0xFF
        append(HEX_DIGITS[value ushr 4])
        append(HEX_DIGITS[value and 0x0F])
    }
}

private const val HEX_DIGITS = "0123456789abcdef"
