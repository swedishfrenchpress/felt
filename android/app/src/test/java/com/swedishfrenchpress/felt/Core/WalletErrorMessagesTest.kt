package com.swedishfrenchpress.felt.Core

import java.io.IOException
import com.swedishfrenchpress.felt.Core.Wallet.WalletErrorMessages
import com.swedishfrenchpress.felt.Core.Wallet.userFacingWalletMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class WalletErrorMessagesTest {
    @Test
    fun aFailureToReachTheServerSaysSoAndWhatToTry() {
        val unreachable = "Couldn't reach the server. Check your connection and try again."
        listOf(
            IOException("Esplora: connection refused"),
            IllegalStateException("Minreq: errorMessage=the timeout of the request was reached"),
            RuntimeException("HttpResponse: status=503, errorMessage=Service Unavailable"),
            RuntimeException("wrapper", IOException("network is unreachable")),
        ).forEach { assertEquals(unreachable, it.userFacingWalletMessage) }
    }

    @Test
    fun anythingElseGetsThePlainFallback() {
        val fallback = "The wallet couldn't finish that action. Try again in a moment."
        assertEquals(fallback, IllegalStateException().userFacingWalletMessage)
        assertEquals(fallback, IllegalStateException("code=11001, errorMessage=private storage detail").userFacingWalletMessage)
    }

    @Test
    fun anEnginesOwnWordsNeverReachTheScreen() {
        val messages = listOf(
            RuntimeException("Persist(errorMessage=sqlite: disk I/O error at /data/user/0/secret/path)"),
            RuntimeException("CreateTxException.CoinSelection(errorMessage=bdk_wallet::coin_selection)"),
            IOException("Minreq: errorMessage=io error"),
        ).map(WalletErrorMessages::message)
        messages.forEach { message ->
            val lowered = message.lowercase()
            assertFalse(lowered.contains("exception"))
            assertFalse(lowered.contains("errormessage"))
            assertFalse(lowered.contains("sqlite"))
            assertFalse(lowered.contains("minreq"))
            assertFalse(message.contains("::"))
            assertFalse(message.contains("/data/"))
        }
    }

    /** iOS: "Couldn't create the wallet. {user-facing message}", never the engine's own text. */
    @Test
    fun aFailedCreateSaysSoInTheWalletsOwnWords() {
        assertEquals(
            "Couldn't create the wallet. The wallet couldn't finish that action. Try again in a moment.",
            WalletErrorMessages.createWallet(IllegalStateException("Persist(errorMessage=sqlite: disk full)")),
        )
        assertEquals(
            "Couldn't create the wallet. Couldn't reach the server. Check your connection and try again.",
            WalletErrorMessages.createWallet(IOException("Esplora: connection refused")),
        )
    }
}
