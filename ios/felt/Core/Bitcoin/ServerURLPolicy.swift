import Darwin
import Foundation

/// Outcome of validating a custom Esplora server URL against the network's
/// transport policy.
enum ServerURLValidation: Equatable, Sendable {
    /// Accepted URL, normalized (trimmed, no trailing slash).
    /// `isLocalHTTP` is true when using plain `http://` to a loopback,
    /// local-network, or private VPN host.
    case allowed(normalized: String, isLocalHTTP: Bool)
    /// Public host using plain `http://` on a network that requires HTTPS.
    case requiresHTTPS
    /// Malformed URL, unsupported scheme, embedded credentials, query,
    /// fragment, or missing host.
    case invalid
}

/// Transport policy for custom Esplora servers.
///
/// Bitcoin mainnet and Signet require `https://` for public servers so wallet
/// addresses and transactions are encrypted in transit. Plain `http://` is
/// allowed only for loopback, local-network, and private VPN hosts (such as
/// `localhost`, `.local`, RFC 1918 LAN addresses, and Tailscale `100.64.0.0/10`),
/// as well as Regtest.
enum ServerURLPolicy {
    static func validate(_ rawURL: String, network: BitcoinNetwork) -> ServerURLValidation {
        let normalized = WalletEngine.normalizedServerURL(rawURL)
        guard !normalized.isEmpty,
              let components = URLComponents(string: normalized),
              let scheme = components.scheme?.lowercased(),
              scheme == "https" || scheme == "http",
              components.user == nil,
              components.password == nil,
              components.query == nil,
              components.fragment == nil,
              let host = components.host,
              !host.isEmpty else {
            return .invalid
        }

        if let port = components.port, !(1...65535).contains(port) {
            return .invalid
        }

        if scheme == "https" {
            return .allowed(normalized: normalized, isLocalHTTP: false)
        }

        let isLocal = isLocalOrPrivateHost(host)
        if network == .regtest || isLocal {
            return .allowed(normalized: normalized, isLocalHTTP: isLocal)
        }
        return .requiresHTTPS
    }

    /// True when `rawURL` uses plain `http://` and is permitted by policy on
    /// `network`.
    static func allowsPlainHTTP(_ rawURL: String, network: BitcoinNetwork) -> Bool {
        guard let scheme = URLComponents(string: WalletEngine.normalizedServerURL(rawURL))?.scheme?.lowercased(),
              scheme == "http" else {
            return false
        }
        if case .allowed = validate(rawURL, network: network) {
            return true
        }
        return false
    }

    /// True when `rawURL` is a permitted local/private `http://` URL on a
    /// non-Regtest network, used to show a quiet inline note in Server settings.
    static func isLocalHTTP(_ rawURL: String, network: BitcoinNetwork) -> Bool {
        guard network != .regtest else { return false }
        if case .allowed(_, let isLocalHTTP) = validate(rawURL, network: network) {
            return isLocalHTTP
        }
        return false
    }

    /// True for loopback, mDNS `.local`, RFC 1918 IPv4, Tailscale CGNAT
    /// (`100.64.0.0/10`), IPv6 loopback (`::1`), and IPv6 ULA (`fc00::/7`).
    static func isLocalOrPrivateHost(_ rawHost: String) -> Bool {
        var host = rawHost.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if host.hasPrefix("["), host.hasSuffix("]") {
            host = String(host.dropFirst().dropLast())
        }
        // Strip IPv6 zone identifier if present (e.g. fe80::1%en0 -> fe80::1).
        if let zoneIndex = host.firstIndex(of: "%") {
            host = String(host[..<zoneIndex])
        }
        guard !host.isEmpty else { return false }

        // Strip a single trailing DNS root dot when checking hostnames.
        let dnsHost = host.hasSuffix(".") ? String(host.dropLast()) : host
        if dnsHost == "localhost" {
            return true
        }
        if dnsHost.hasSuffix(".localhost"), dnsHost.count > ".localhost".count {
            return true
        }
        if dnsHost.hasSuffix(".local"), dnsHost.count > ".local".count {
            return true
        }

        if let ipv4 = parseIPv4(host) {
            return isPrivateIPv4(ipv4)
        }
        if let ipv6 = parseIPv6(host) {
            return isPrivateIPv6(ipv6)
        }
        return false
    }

    private static func parseIPv4(_ host: String) -> (UInt8, UInt8, UInt8, UInt8)? {
        var addr = in_addr()
        guard host.withCString({ inet_pton(AF_INET, $0, &addr) }) == 1 else {
            return nil
        }
        let value = UInt32(bigEndian: addr.s_addr)
        return (
            UInt8((value >> 24) & 0xff),
            UInt8((value >> 16) & 0xff),
            UInt8((value >> 8) & 0xff),
            UInt8(value & 0xff)
        )
    }

    private static func isPrivateIPv4(_ octets: (UInt8, UInt8, UInt8, UInt8)) -> Bool {
        let (a, b, _, _) = octets
        if a == 127 { return true }                          // 127.0.0.0/8 loopback
        if a == 10 { return true }                           // 10.0.0.0/8 RFC 1918
        if a == 172 && (16...31).contains(b) { return true } // 172.16.0.0/12 RFC 1918
        if a == 192 && b == 168 { return true }              // 192.168.0.0/16 RFC 1918
        if a == 100 && (64...127).contains(b) { return true } // 100.64.0.0/10 Tailscale / CGNAT
        return false
    }

    private static func parseIPv6(_ host: String) -> [UInt8]? {
        var addr = in6_addr()
        guard host.withCString({ inet_pton(AF_INET6, $0, &addr) }) == 1 else {
            return nil
        }
        return withUnsafeBytes(of: &addr) { Array($0) }
    }

    private static func isPrivateIPv6(_ bytes: [UInt8]) -> Bool {
        guard bytes.count == 16 else { return false }
        // ::1 loopback
        if bytes[0..<15].allSatisfy({ $0 == 0 }) && bytes[15] == 1 {
            return true
        }
        // fc00::/7 Unique Local Addresses (includes Tailscale fd7a:115c:a1e0::/48)
        if (bytes[0] & 0xfe) == 0xfc {
            return true
        }
        // ::ffff:a.b.c.d IPv4-mapped IPv6 address
        if bytes[0..<10].allSatisfy({ $0 == 0 }) && bytes[10] == 0xff && bytes[11] == 0xff {
            return isPrivateIPv4((bytes[12], bytes[13], bytes[14], bytes[15]))
        }
        return false
    }
}
