package com.swedishfrenchpress.felt.Core.Bitcoin

import java.net.InetAddress
import java.net.URI

/** Outcome of checking a custom Esplora server URL against the transport policy. */
sealed interface ServerUrlValidation {
    /**
     * Accepted URL, normalized (trimmed, trailing slashes removed).
     * [isLocalHttp] is true when using plain `http://` to a loopback,
     * local-network, or private VPN host.
     */
    data class Allowed(val normalized: String, val isLocalHttp: Boolean) : ServerUrlValidation

    /** Public host using plain `http://` on a network that requires HTTPS. */
    data object RequiresHttps : ServerUrlValidation

    /** Malformed URL, unsupported scheme, credentials, query, fragment, or missing host. */
    data object Invalid : ServerUrlValidation
}

/**
 * Transport policy for custom Esplora servers, matching iOS `ServerURLPolicy`.
 *
 * Bitcoin mainnet and Signet require `https://` for public servers so wallet
 * addresses and transactions are encrypted in transit. Plain `http://` is
 * allowed only for loopback, local-network, and private VPN hosts (`localhost`,
 * `.local`, RFC 1918 IPv4, Tailscale `100.64.0.0/10`, IPv6 loopback/ULA) and
 * Regtest.
 */
object ServerUrlPolicy {
    private val strictIpv4Regex = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")

    fun normalize(rawUrl: String): String = rawUrl.trim().trimEnd('/')

    fun validate(rawUrl: String, network: BitcoinNetwork): ServerUrlValidation {
        val normalized = normalize(rawUrl)
        if (normalized.isEmpty()) return ServerUrlValidation.Invalid
        val uri = runCatching { URI(normalized) }.getOrNull() ?: return ServerUrlValidation.Invalid
        val scheme = uri.scheme?.lowercase() ?: return ServerUrlValidation.Invalid
        if (scheme != "https" && scheme != "http") return ServerUrlValidation.Invalid
        if (uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null) {
            return ServerUrlValidation.Invalid
        }
        val host = uri.host?.takeIf { it.isNotEmpty() } ?: return ServerUrlValidation.Invalid
        if (uri.port != -1 && uri.port !in 1..65_535) return ServerUrlValidation.Invalid

        if (scheme == "https") {
            return ServerUrlValidation.Allowed(normalized = normalized, isLocalHttp = false)
        }

        val isLocal = isLocalOrPrivateHost(host)
        return if (network == BitcoinNetwork.Regtest || isLocal) {
            ServerUrlValidation.Allowed(normalized = normalized, isLocalHttp = isLocal)
        } else {
            ServerUrlValidation.RequiresHttps
        }
    }

    /** True when [rawUrl] uses plain `http://` and is permitted on [network]. */
    fun allowsPlainHttp(rawUrl: String, network: BitcoinNetwork): Boolean {
        val normalized = normalize(rawUrl)
        val scheme = runCatching { URI(normalized).scheme?.lowercase() }.getOrNull()
        if (scheme != "http") return false
        return validate(normalized, network) is ServerUrlValidation.Allowed
    }

    /** True when [rawUrl] is an allowed local/private `http://` server off Regtest. */
    fun isLocalHttp(rawUrl: String, network: BitcoinNetwork): Boolean {
        if (network == BitcoinNetwork.Regtest) return false
        val result = validate(rawUrl, network)
        return result is ServerUrlValidation.Allowed && result.isLocalHttp
    }

    fun isLocalOrPrivateHost(rawHost: String): Boolean {
        var host = rawHost.trim().lowercase()
        if (host.startsWith("[") && host.endsWith("]")) {
            host = host.substring(1, host.length - 1)
        }
        val zoneIndex = host.indexOf('%')
        if (zoneIndex >= 0) {
            host = host.substring(0, zoneIndex)
        }
        if (host.isEmpty()) return false

        val dnsHost = if (host.endsWith(".")) host.dropLast(1) else host
        if (dnsHost == "localhost") return true
        if (dnsHost.endsWith(".localhost") && dnsHost.length > ".localhost".length) return true
        if (dnsHost.endsWith(".local") && dnsHost.length > ".local".length) return true

        parseStrictIpv4(host)?.let { return isPrivateIpv4(it) }
        if (host.contains(':')) {
            parseIpv6(host)?.let { return isPrivateIpv6(it) }
        }
        return false
    }

    private fun parseStrictIpv4(host: String): IntArray? {
        val match = strictIpv4Regex.matchEntire(host) ?: return null
        val octets = IntArray(4)
        for (i in 0 until 4) {
            val part = match.groupValues[i + 1]
            // Reject octal-style leading zeros such as "0177".
            if (part.length > 1 && part.startsWith('0')) return null
            val value = part.toIntOrNull() ?: return null
            if (value !in 0..255) return null
            octets[i] = value
        }
        return octets
    }

    private fun isPrivateIpv4(octets: IntArray): Boolean {
        val a = octets[0]
        val b = octets[1]
        if (a == 127) return true                // 127.0.0.0/8 loopback
        if (a == 10) return true                 // 10.0.0.0/8 RFC 1918
        if (a == 172 && b in 16..31) return true // 172.16.0.0/12 RFC 1918
        if (a == 192 && b == 168) return true    // 192.168.0.0/16 RFC 1918
        if (a == 100 && b in 64..127) return true // 100.64.0.0/10 Tailscale / CGNAT
        return false
    }

    private fun parseIpv6(host: String): ByteArray? {
        // Guard against any DNS lookup: only numeric IPv6 characters reach InetAddress.
        if (host.isEmpty() || !host.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }) {
            return null
        }
        val bytes = runCatching { InetAddress.getByName("[$host]").address }.getOrNull() ?: return null
        // InetAddress may return 4 bytes for IPv4-mapped IPv6 addresses (::ffff:a.b.c.d).
        if (bytes.size == 4) {
            return byteArrayOf(
                0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
                0xff.toByte(), 0xff.toByte(),
                bytes[0], bytes[1], bytes[2], bytes[3],
            )
        }
        return bytes.takeIf { it.size == 16 }
    }

    private fun isPrivateIpv6(bytes: ByteArray): Boolean {
        if (bytes.size != 16) return false
        // ::1 loopback
        if ((0 until 15).all { bytes[it].toInt() == 0 } && bytes[15].toInt() == 1) return true
        // fc00::/7 Unique Local Addresses (includes Tailscale fd7a:115c:a1e0::/48)
        if ((bytes[0].toInt() and 0xfe) == 0xfc) return true
        // ::ffff:a.b.c.d IPv4-mapped IPv6
        if ((0 until 10).all { bytes[it].toInt() == 0 } &&
            (bytes[10].toInt() and 0xff) == 0xff &&
            (bytes[11].toInt() and 0xff) == 0xff
        ) {
            return isPrivateIpv4(
                intArrayOf(
                    bytes[12].toInt() and 0xff,
                    bytes[13].toInt() and 0xff,
                    bytes[14].toInt() and 0xff,
                    bytes[15].toInt() and 0xff,
                ),
            )
        }
        return false
    }
}
