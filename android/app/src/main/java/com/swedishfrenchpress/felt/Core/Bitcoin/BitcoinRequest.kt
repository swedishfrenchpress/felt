package com.swedishfrenchpress.felt.Core.Bitcoin

import java.math.BigDecimal
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import com.swedishfrenchpress.felt.Core.BitcoinAddressValidator

/** Where a payment goes, and how much it asks for when it says. */
data class BitcoinRequest(
    val address: String,
    val amountSats: Long? = null,
)

/**
 * What typed, pasted, scanned or linked text turned out to be. The three
 * refusals each have their own words (PRODUCT.md, Send and Scanner).
 */
sealed interface BitcoinRequestParse {
    data class Valid(val request: BitcoinRequest) : BitcoinRequestParse

    /** Not an address or a `bitcoin:` request at all. */
    data object NotBitcoin : BitcoinRequestParse

    /** A real address, for a network this wallet is not on. */
    data object WrongNetwork : BitcoinRequestParse

    /** A request that requires something felt does not do. */
    data object Unsupported : BitcoinRequestParse

    /** The line shown for a refusal; null for [Valid]. */
    val message: String?
        get() = when (this) {
            is Valid -> null
            NotBitcoin -> BitcoinRequestCopy.NotBitcoin
            WrongNetwork -> BitcoinRequestCopy.WrongNetwork
            Unsupported -> BitcoinRequestCopy.Unsupported
        }
}

object BitcoinRequestCopy {
    const val NotBitcoin = "Not a Bitcoin address"
    const val WrongNetwork = "This address is for a different Bitcoin network"
    const val Unsupported = "This Bitcoin request isn't supported"
}

/**
 * Reads a plain address or a BIP21 request, `bitcoin:<address>?amount=<BTC>`.
 * The scheme is case-insensitive, `label` and `message` are ignored, a
 * `lightning=` parameter is ignored in favour of the on-chain address, and
 * any `req-` parameter is refused because felt understands none of them.
 */
object BitcoinRequestParser {
    private const val SCHEME = "bitcoin:"
    private const val SATS_PER_BITCOIN = 100_000_000L
    private const val MAX_SATS = 21_000_000L * SATS_PER_BITCOIN
    private const val MAX_DECIMALS = 8

    fun parse(input: String, network: BitcoinNetwork): BitcoinRequestParse {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return BitcoinRequestParse.NotBitcoin
        val isUri = trimmed.startsWith(SCHEME, ignoreCase = true)
        val body = if (isUri) trimmed.substring(SCHEME.length).removePrefix("//") else trimmed
        val addressPart = body.substringBefore('?')
        val query = body.substringAfter('?', missingDelimiterValue = "")
        // Only a `bitcoin:` request carries parameters; anything else with a
        // query is a web link or some other payload.
        if (!isUri && query.isNotEmpty()) return BitcoinRequestParse.NotBitcoin

        val family = BitcoinAddressValidator.family(addressPart)
            ?: return BitcoinRequestParse.NotBitcoin
        if (!family.matches(network)) return BitcoinRequestParse.WrongNetwork

        var amountSats: Long? = null
        for (parameter in query.split('&')) {
            if (parameter.isEmpty()) continue
            val key = decode(parameter.substringBefore('=')).lowercase()
            val value = decode(parameter.substringAfter('=', missingDelimiterValue = ""))
            when {
                key.startsWith("req-") -> return BitcoinRequestParse.Unsupported
                key == "amount" && amountSats == null ->
                    amountSats = amountSats(value) ?: return BitcoinRequestParse.Unsupported
            }
        }
        return BitcoinRequestParse.Valid(
            BitcoinRequest(
                address = BitcoinAddressValidator.normalized(addressPart),
                amountSats = amountSats?.takeIf { it > 0L },
            ),
        )
    }

    /** A request for [amountSats] to [address], for the Receive QR code. */
    fun uri(address: String, amountSats: Long?): String =
        if (amountSats == null || amountSats <= 0L) address else "$SCHEME$address?amount=${btcString(amountSats)}"

    /** Whole bitcoin with up to eight decimals and no trailing zeros. */
    internal fun btcString(amountSats: Long): String =
        BigDecimal.valueOf(amountSats, MAX_DECIMALS).stripTrailingZeros().toPlainString()

    /**
     * `amount` in whole bitcoin, digits and one decimal point only. Null for
     * anything else, including more precision than a satoshi.
     */
    private fun amountSats(value: String): Long? {
        if (value.isEmpty() || value.any { !it.isDigit() && it != '.' } || value.count { it == '.' } > 1) return null
        if (value == ".") return null
        val decimals = value.substringAfter('.', missingDelimiterValue = "")
        if (decimals.length > MAX_DECIMALS) return null
        val sats = runCatching { BigDecimal(value).movePointRight(MAX_DECIMALS).longValueExact() }.getOrNull()
        return sats?.takeIf { it in 0..MAX_SATS }
    }

    private fun decode(component: String): String =
        runCatching { URLDecoder.decode(component, StandardCharsets.UTF_8.name()) }.getOrDefault(component)
}
