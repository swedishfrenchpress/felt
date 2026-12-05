package com.swedishfrenchpress.felt.Core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class AppLoggerTest {
    @Test
    fun privacySafeMessageRedactsLabeledSecrets() {
        val message = AppLogger.privacySafeMessage(
            "seed phrase: abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about",
        )

        assertFalse(message.contains("abandon"))
        assertEquals("seed phrase=<redacted>", message)
    }

    @Test
    fun privacySafeMessageRedactsUrlsAndLocalPaths() {
        val message = AppLogger.privacySafeMessage(
            "server https://esplora.example.com/private/path?x=1 path /data/user/0/felt/files/wallet.db",
        )

        assertFalse(message.contains("esplora.example.com"))
        assertFalse(message.contains("/data/user"))
        assertEquals("server <redacted-url> path <redacted-path>", message)
    }

    @Test
    fun privacySafeMessageRedactsAddressesRequestsAndContactDetails() {
        val message = AppLogger.privacySafeMessage(
            "to bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu or 1BoatSLRHtKNngkdXEeobR76b53LETtpyT " +
                "from bitcoin:bc1qexamplewalletaddress0123456789?amount=0.1 and alice@example.com",
        )

        assertEquals(
            "to <redacted-bitcoin-address> or <redacted-bitcoin-address> " +
                "from <redacted-bitcoin-uri> and <redacted-email>",
            message,
        )
    }

    @Test
    fun privacySafeThrowableRedactsMessageButKeepsStack() {
        val error = IllegalStateException("failed for bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu")
        error.stackTrace = arrayOf(StackTraceElement("Example", "method", "Example.kt", 12))

        val safe = AppLogger.privacySafeThrowable(error)

        assertFalse(safe.message.orEmpty().contains("bc1qcr8te4kr609"))
        assertEquals(error.stackTrace.toList(), safe.stackTrace.toList())
    }
}
