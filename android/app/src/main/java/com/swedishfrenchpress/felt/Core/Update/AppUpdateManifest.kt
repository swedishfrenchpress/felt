package com.swedishfrenchpress.felt.Core.Update

import java.net.URI
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Release metadata published alongside a signed Android APK (for example as
 * `android-update.json` on GitHub Releases).
 */
@Serializable
data class AppUpdateManifest(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val sha256: String,
    val releaseNotes: String? = null,
    val apkSizeBytes: Long? = null,
) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        private val sha256Pattern = Regex("^[0-9a-fA-F]{64}$")
        private val loopbackHosts = setOf("127.0.0.1", "10.0.2.2", "localhost")

        /**
         * Parses and validates an [AppUpdateManifest] JSON document.
         *
         * Rejects non-HTTPS APK URLs (unless [allowLoopbackHttp] is true for
         * debug/local testing) and malformed SHA-256 digests so the updater
         * never fetches or trusts an unverified package.
         */
        fun parse(
            rawJson: String,
            allowLoopbackHttp: Boolean = false,
        ): AppUpdateManifest {
            val decoded = json.decodeFromString(serializer(), rawJson)
            require(decoded.versionCode > 0) { "Manifest versionCode must be positive." }
            val normalizedName = decoded.versionName.trim()
            require(normalizedName.isNotEmpty()) { "Manifest versionName must not be blank." }
            val normalizedUrl = decoded.apkUrl.trim()
            require(isAllowedUrl(normalizedUrl, allowLoopbackHttp)) {
                "Manifest apkUrl must use HTTPS."
            }
            val normalizedSha = decoded.sha256.trim().lowercase()
            require(sha256Pattern.matches(normalizedSha)) {
                "Manifest sha256 must be a 64-character hex digest."
            }
            return AppUpdateManifest(
                versionCode = decoded.versionCode,
                versionName = normalizedName,
                apkUrl = normalizedUrl,
                sha256 = normalizedSha,
                releaseNotes = decoded.releaseNotes?.trim()?.takeIf { it.isNotEmpty() },
                apkSizeBytes = decoded.apkSizeBytes?.takeIf { it > 0L },
            )
        }

        internal fun isAllowedUrl(url: String, allowLoopbackHttp: Boolean): Boolean {
            val uri = runCatching { URI(url) }.getOrNull() ?: return false
            val scheme = uri.scheme?.lowercase() ?: return false
            val host = uri.host?.lowercase() ?: return false
            return when (scheme) {
                "https" -> host.isNotBlank()
                "http" -> allowLoopbackHttp && host in loopbackHosts
                else -> false
            }
        }
    }
}
