package com.swedishfrenchpress.felt.Core.Wallet

/**
 * A wallet failure in words for the person holding the phone. The text
 * follows the contract **{what broke}. {what to try next}** in the app's
 * quiet voice, and never carries an engine's or a server's own error text.
 */
object WalletErrorMessages {
    const val ServerUnreachable = "Couldn't reach the server. Check your connection and try again."
    const val Generic = "The wallet couldn't finish that action. Try again in a moment."

    fun message(error: Throwable): String {
        val text = generateSequence(error) { it.cause?.takeUnless { cause -> cause === it } }
            .take(5)
            .joinToString(" ") { "${it::class.simpleName.orEmpty()} ${it.message.orEmpty()}" }
            .lowercase()
        val unreachable = listOf(
            "esplora", "minreq", "http", "timed out", "timeout", "connect", "network", "unreachable", "resolve",
        ).any { it in text }
        return if (unreachable) ServerUnreachable else Generic
    }

    /** Create Wallet failed, in iOS's words: what broke, then the wallet's own line for why. */
    fun createWallet(error: Throwable): String = "Couldn't create the wallet. ${message(error)}"
}

/** Resolve any thrown error to the line the screen shows for it. */
val Throwable.userFacingWalletMessage: String
    get() = WalletErrorMessages.message(this)
