package com.swedishfrenchpress.felt.Core.Update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class AppUpdateManifestTest {
    private val validSha = "a".repeat(64)

    @Test
    fun `parses valid manifest and ignores unknown fields`() {
        val raw = """
            {
              "versionCode": 3,
              "versionName": " 0.3.0 ",
              "apkUrl": "https://github.com/swedishfrenchpress/felt/releases/download/v0.3.0/felt-0.3.0.apk",
              "sha256": "${"ABCDEF01".repeat(8)}",
              "releaseNotes": "  Faster sync and bug fixes.  ",
              "apkSizeBytes": 14500000,
              "futureField": true
            }
        """.trimIndent()

        val manifest = AppUpdateManifest.parse(raw)

        assertEquals(3, manifest.versionCode)
        assertEquals("0.3.0", manifest.versionName)
        assertEquals(
            "https://github.com/swedishfrenchpress/felt/releases/download/v0.3.0/felt-0.3.0.apk",
            manifest.apkUrl,
        )
        assertEquals("abcdef01".repeat(8), manifest.sha256)
        assertEquals("Faster sync and bug fixes.", manifest.releaseNotes)
        assertEquals(14_500_000L, manifest.apkSizeBytes)
    }

    @Test
    fun `treats blank release notes and non-positive sizes as absent`() {
        val raw = """
            {
              "versionCode": 3,
              "versionName": "0.3.0",
              "apkUrl": "https://example.com/felt.apk",
              "sha256": "$validSha",
              "releaseNotes": "   ",
              "apkSizeBytes": 0
            }
        """.trimIndent()

        val manifest = AppUpdateManifest.parse(raw)

        assertNull(manifest.releaseNotes)
        assertNull(manifest.apkSizeBytes)
    }

    @Test
    fun `rejects non-HTTPS apkUrl in production`() {
        val raw = """
            {
              "versionCode": 3,
              "versionName": "0.3.0",
              "apkUrl": "http://example.com/felt.apk",
              "sha256": "$validSha"
            }
        """.trimIndent()

        assertThrows(IllegalArgumentException::class.java) {
            AppUpdateManifest.parse(raw, allowLoopbackHttp = false)
        }
    }

    @Test
    fun `allows loopback HTTP only when explicitly enabled for debug`() {
        val raw = """
            {
              "versionCode": 3,
              "versionName": "0.3.0",
              "apkUrl": "http://10.0.2.2:8080/felt.apk",
              "sha256": "$validSha"
            }
        """.trimIndent()

        assertThrows(IllegalArgumentException::class.java) {
            AppUpdateManifest.parse(raw, allowLoopbackHttp = false)
        }
        val parsed = AppUpdateManifest.parse(raw, allowLoopbackHttp = true)
        assertEquals("http://10.0.2.2:8080/felt.apk", parsed.apkUrl)
    }

    @Test
    fun `rejects malformed sha256 digest`() {
        val raw = """
            {
              "versionCode": 3,
              "versionName": "0.3.0",
              "apkUrl": "https://example.com/felt.apk",
              "sha256": "not-a-valid-hash"
            }
        """.trimIndent()

        assertThrows(IllegalArgumentException::class.java) {
            AppUpdateManifest.parse(raw)
        }
    }

    @Test
    fun `rejects non-positive versionCode`() {
        val raw = """
            {
              "versionCode": 0,
              "versionName": "0.3.0",
              "apkUrl": "https://example.com/felt.apk",
              "sha256": "$validSha"
            }
        """.trimIndent()

        assertThrows(IllegalArgumentException::class.java) {
            AppUpdateManifest.parse(raw)
        }
    }

    @Test
    fun `resolves explicit or derived GitHub releaseUrl and ignores unsafe schemes`() {
        val derivedRaw = """
            {
              "versionCode": 4,
              "versionName": "0.3.1",
              "apkUrl": "https://github.com/swedishfrenchpress/felt/releases/download/v0.3.1/felt-0.3.1.apk",
              "sha256": "$validSha"
            }
        """.trimIndent()
        val derived = AppUpdateManifest.parse(derivedRaw)
        assertNull(derived.releaseUrl)
        assertEquals(
            "https://github.com/swedishfrenchpress/felt/releases/tag/v0.3.1",
            derived.resolvedReleaseUrl,
        )

        val explicitRaw = """
            {
              "versionCode": 4,
              "versionName": "0.3.1",
              "apkUrl": "https://example.com/felt-0.3.1.apk",
              "sha256": "$validSha",
              "releaseUrl": "https://feltwallet.com/releases/0.3.1"
            }
        """.trimIndent()
        val explicit = AppUpdateManifest.parse(explicitRaw)
        assertEquals("https://feltwallet.com/releases/0.3.1", explicit.resolvedReleaseUrl)

        val unsafeRaw = """
            {
              "versionCode": 4,
              "versionName": "0.3.1",
              "apkUrl": "https://example.com/felt-0.3.1.apk",
              "sha256": "$validSha",
              "releaseUrl": "javascript:alert(1)"
            }
        """.trimIndent()
        val unsafe = AppUpdateManifest.parse(unsafeRaw)
        assertNull(unsafe.releaseUrl)
        assertNull(unsafe.resolvedReleaseUrl)
    }
}
