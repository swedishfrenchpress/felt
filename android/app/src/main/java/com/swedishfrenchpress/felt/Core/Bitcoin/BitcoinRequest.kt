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
 * What typed, pasted, scanned or linked text turned out to be. A refusal says
 * what it was given wherever felt can tell (`docs/product/copy-guidance.md`,
 * Refusals say what they were given).
 */
sealed interface BitcoinRequestParse {
    data class Valid(val request: BitcoinRequest) : BitcoinRequestParse

    /** Not an address or a `bitcoin:` request at all, as far as felt can tell. */
    data object NotBitcoin : BitcoinRequestParse

    /**
     * A Lightning invoice or LNURL: a real way to be paid, but not one an
     * on chain wallet can pay.
     */
    data object Lightning : BitcoinRequestParse

    /**
     * A real address, for a network this wallet is not on: the one it is
     * spelled for, where its spelling tells, and the one the wallet is on.
     */
    data class WrongNetwork(val address: AddressNetwork?, val wallet: BitcoinNetwork) : BitcoinRequestParse

    /** A request that requires something felt does not do. */
    data object Unsupported : BitcoinRequestParse

    /** The line shown for a refusal; null for [Valid]. */
    val message: String?
        get() = when (this) {
            is Valid -> null
            NotBitcoin -> BitcoinRequestCopy.NotBitcoin
            Lightning -> BitcoinRequestCopy.Lightning
            is WrongNetwork -> BitcoinRequestCopy.wrongNetwork(address, wallet)
            Unsupported -> BitcoinRequestCopy.Unsupported
        }

    /**
     * Something whole that felt will never be able to pay, as against a typo
     * or an address half typed. It is said as soon as it is seen.
     */
    val isFinishedEntry: Boolean
        get() = this is WrongNetwork || this == Lightning
}

/**
 * What an address's spelling says it is for. Testnet and Signet spell their
 * addresses alike, so they are one answer. SHRINCSnet's own addresses
 * (Pay-to-Merkle-Root) are told apart from those.
 */
enum class AddressNetwork(val spokenName: String) {
    Mainnet("Bitcoin mainnet"),
    Test("a test network"),
    Shrincsnet("SHRINCSnet"),
    Regtest("Regtest"),
}

object BitcoinRequestCopy {
    const val NotBitcoin = "Not a Bitcoin address"
    const val Lightning = "This is for Lightning. felt sends to Bitcoin addresses only."

    /** For an address of another network whose spelling does not say which. */
    const val WrongNetwork = "This address is for a different Bitcoin network"
    const val Unsupported = "This Bitcoin request isn't supported"

    /** Both networks named: the one the address is for, and the wallet's own. */
    fun wrongNetwork(address: AddressNetwork?, wallet: BitcoinNetwork): String =
        if (address == null) {
            WrongNetwork
        } else {
            "This address is for ${address.spokenName}. This wallet is on ${wallet.spokenName}."
        }

    /** The wallet's network as a refusal names it. */
    private val BitcoinNetwork.spokenName: String
        get() = when (this) {
            BitcoinNetwork.Bitcoin -> "Bitcoin mainnet"
            BitcoinNetwork.Signet -> "Signet"
            BitcoinNetwork.Regtest -> "Regtest"
            BitcoinNetwork.Shrincsnet -> "SHRINCSnet"
        }
}

/**
 * Reads a plain address or a BIP21 request, `bitcoin:<address>?amount=<BTC>`.
 * The scheme is case-insensitive, `label` and `message` are ignored, a
 * `lightning=` parameter is ignored in favour of the on chain address, and
 * any `req-` parameter is refused because felt understands none of them. A
 * Lightning invoice on its own is named as one.
 */
object BitcoinRequestParser {
    private const val SCHEME = "bitcoin:"
    private const val SATS_PER_BITCOIN = 100_000_000L
    private const val MAX_SATS = 21_000_000L * SATS_PER_BITCOIN
    private const val MAX_DECIMALS = 8

    fun parse(input: String, network: BitcoinNetwork): BitcoinRequestParse {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return BitcoinRequestParse.NotBitcoin
        if (isLightning(trimmed)) return BitcoinRequestParse.Lightning
        val isUri = trimmed.startsWith(SCHEME, ignoreCase = true)
        val body = if (isUri) trimmed.substring(SCHEME.length).removePrefix("//") else trimmed
        val addressPart = body.substringBefore('?')
        val query = body.substringAfter('?', missingDelimiterValue = "")
        // Only a `bitcoin:` request carries parameters; anything else with a
        // query is a web link or some other payload.
        if (!isUri && query.isNotEmpty()) return BitcoinRequestParse.NotBitcoin

        var amountSats: Long? = null
        var sawAmount = false
        var unsupported = false
        var namesLightning = false
        for (parameter in query.split('&')) {
            if (parameter.isEmpty()) continue
            val rawKey = parameter.substringBefore('=')
            val decodedKey = decodeOrNull(rawKey)
            if (decodedKey == null) {
                unsupported = true
                continue
            }
            val key = decodedKey.lowercase()
            val rawValue = parameter.substringAfter('=', missingDelimiterValue = "")
            when {
                key.startsWith("req-") -> unsupported = true
                key == "lightning" -> namesLightning = true
                key == "amount" -> {
                    if (sawAmount) {
                        unsupported = true
                    } else {
                        sawAmount = true
                        val decodedValue = decodeOrNull(rawValue)
                        amountSats = decodedValue?.let(::amountSats) ?: run {
                            unsupported = true
                            null
                        }
                    }
                }
            }
        }

        // A request with only a Lightning invoice has nothing on chain to pay.
        if (addressPart.isEmpty() && namesLightning) return BitcoinRequestParse.Lightning
        val family = BitcoinAddressValidator.family(addressPart)
            ?: return BitcoinRequestParse.NotBitcoin
        if (!family.matches(network)) {
            return BitcoinRequestParse.WrongNetwork(address = family.addressNetwork, wallet = network)
        }
        if (unsupported) return BitcoinRequestParse.Unsupported
        return BitcoinRequestParse.Valid(
            BitcoinRequest(
                address = BitcoinAddressValidator.normalized(addressPart),
                amountSats = amountSats?.takeIf { it > 0L },
            ),
        )
    }

    /**
     * A Lightning invoice or LNURL, with or without its `lightning:` scheme.
     * A Lightning address is left out on purpose: it is spelled exactly as
     * an email address is.
     */
    fun isLightning(text: String): Boolean {
        val body = text.trim().lowercase()
        if (body.startsWith(LIGHTNING_SCHEME)) return body.length > LIGHTNING_SCHEME.length
        if (body.length < 20 || body.any { it !in 'a'..'z' && it !in '0'..'9' }) return false
        return LIGHTNING_PREFIXES.any { body.startsWith(it) }
    }

    private const val LIGHTNING_SCHEME = "lightning:"
    private val LIGHTNING_PREFIXES = listOf("lnbc", "lntb", "lnurl")

    /** The network an address family is spelled for. */
    private val BitcoinAddressValidator.AddressFamily.addressNetwork: AddressNetwork
        get() = when (this) {
            BitcoinAddressValidator.AddressFamily.Mainnet -> AddressNetwork.Mainnet
            BitcoinAddressValidator.AddressFamily.TestBech32,
            BitcoinAddressValidator.AddressFamily.TestBase58 -> AddressNetwork.Test
            BitcoinAddressValidator.AddressFamily.TestPayToMerkleRoot -> AddressNetwork.Shrincsnet
            BitcoinAddressValidator.AddressFamily.RegtestBech32 -> AddressNetwork.Regtest
        }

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

    private fun decodeOrNull(component: String): String? =
        runCatching { URLDecoder.decode(component, StandardCharsets.UTF_8.name()) }.getOrNull()
}
