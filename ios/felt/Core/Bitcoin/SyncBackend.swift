import Darwin
import Foundation

/// How felt learns about the wallet's transactions and sends payments.
enum SyncBackend: Equatable, Sendable {
    /// An Esplora server (default or user-supplied).
    case server
    /// Direct Bitcoin peer-to-peer compact block filters, with an optional
    /// user-chosen node (`nil` uses DNS discovery on Bitcoin/Signet or the
    /// network's default peer on Regtest).
    case peers(PeerAddress?)

    var isPrivate: Bool {
        if case .peers = self { return true }
        return false
    }

    var customPeer: PeerAddress? {
        if case .peers(let peer) = self { return peer }
        return nil
    }
}

/// Stored preference key value for `SyncBackend` (kept separate from the
/// optional custom peer so switching modes preserves a saved node address).
enum SyncBackendMode: String, Codable, Equatable, Sendable {
    case server
    case peers
}

/// A Bitcoin peer's host and port, parsed from user input such as
/// `"127.0.0.1:18444"`, `"192.168.1.10"`, `"[::1]:8333"`, or `"node.local:8333"`.
struct PeerAddress: Equatable, Hashable, Sendable, CustomStringConvertible {
    let host: String
    let port: UInt16

    var description: String {
        if host.contains(":") {
            return "[\(host)]:\(port)"
        }
        return "\(host):\(port)"
    }

    /// Parses `input` into a `PeerAddress`, falling back to `defaultPort` when
    /// no port is given. Returns `nil` for empty, malformed, or out-of-range
    /// ports, or strings containing whitespace or URL schemes.
    static func parse(_ input: String, defaultPort: UInt16) -> PeerAddress? {
        let trimmed = input.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty,
              !trimmed.contains("://"),
              !trimmed.contains("/"),
              trimmed.rangeOfCharacter(from: .whitespacesAndNewlines) == nil else {
            return nil
        }

        // Bracketed IPv6: "[::1]" or "[::1]:8333"
        if trimmed.hasPrefix("[") {
            guard let close = trimmed.firstIndex(of: "]") else { return nil }
            let host = String(trimmed[trimmed.index(after: trimmed.startIndex)..<close])
            guard !host.isEmpty, Self.isIPv6Literal(host) else { return nil }
            let rest = trimmed[trimmed.index(after: close)...]
            if rest.isEmpty {
                return PeerAddress(host: host, port: defaultPort)
            }
            guard rest.hasPrefix(":"),
                  let port = UInt16(rest.dropFirst()),
                  port > 0 else {
                return nil
            }
            return PeerAddress(host: host, port: port)
        }

        // Bare IPv6 literal (multiple colons, no brackets)
        let colonCount = trimmed.filter { $0 == ":" }.count
        if colonCount > 1 {
            guard Self.isIPv6Literal(trimmed) else { return nil }
            return PeerAddress(host: trimmed, port: defaultPort)
        }

        // Hostname or IPv4, with optional ":port"
        if let colon = trimmed.lastIndex(of: ":") {
            let host = String(trimmed[..<colon])
            let portText = String(trimmed[trimmed.index(after: colon)...])
            guard !host.isEmpty, let port = UInt16(portText), port > 0 else { return nil }
            guard Self.isValidHost(host) else { return nil }
            return PeerAddress(host: host, port: port)
        }

        guard Self.isValidHost(trimmed) else { return nil }
        return PeerAddress(host: trimmed, port: defaultPort)
    }

    /// Resolved IP address suitable for Kyoto's `IpAddress`.
    enum ResolvedIP: Equatable, Sendable {
        case v4(UInt8, UInt8, UInt8, UInt8)
        case v6(UInt16, UInt16, UInt16, UInt16, UInt16, UInt16, UInt16, UInt16)
    }

    /// Resolves `host` (IP literal or DNS name) via `getaddrinfo` with
    /// `AI_ADDRCONFIG` so iOS NAT64 synthesizes IPv6 addresses for IPv4
    /// literals on IPv6-only cellular networks. Blocks; call off the main thread.
    func resolve() -> ResolvedIP? {
        var hints = addrinfo()
        hints.ai_family = AF_UNSPEC
        hints.ai_socktype = SOCK_STREAM
        hints.ai_flags = AI_ADDRCONFIG

        var result: UnsafeMutablePointer<addrinfo>?
        if getaddrinfo(host, String(port), &hints, &result) == 0, let first = result {
            defer { freeaddrinfo(first) }
            var cursor: UnsafeMutablePointer<addrinfo>? = first
            while let current = cursor {
                let info = current.pointee
                if info.ai_family == AF_INET, let addr = info.ai_addr {
                    let sin = addr.withMemoryRebound(to: sockaddr_in.self, capacity: 1) { $0.pointee }
                    let raw = UInt32(bigEndian: sin.sin_addr.s_addr)
                    return .v4(
                        UInt8((raw >> 24) & 0xFF),
                        UInt8((raw >> 16) & 0xFF),
                        UInt8((raw >> 8) & 0xFF),
                        UInt8(raw & 0xFF)
                    )
                } else if info.ai_family == AF_INET6, let addr = info.ai_addr {
                    let sin6 = addr.withMemoryRebound(to: sockaddr_in6.self, capacity: 1) { $0.pointee }
                    let words = Self.ipv6Words(from: sin6.sin6_addr)
                    return .v6(words.0, words.1, words.2, words.3, words.4, words.5, words.6, words.7)
                }
                cursor = info.ai_next
            }
        }

        // Fallback for literal addresses when no interface matches AI_ADDRCONFIG.
        if let v4 = Self.parseIPv4(host) { return v4 }
        if let v6 = Self.parseIPv6(host) { return v6 }
        return nil
    }

    private static func isValidHost(_ host: String) -> Bool {
        if parseIPv4(host) != nil { return true }
        // Standard hostname label check (letters, digits, hyphens, dots).
        guard host.count <= 253, !host.hasPrefix("."), !host.hasSuffix(".") else { return false }
        let labels = host.split(separator: ".", omittingEmptySubsequences: false)
        guard !labels.isEmpty else { return false }
        return labels.allSatisfy { label in
            guard !label.isEmpty, label.count <= 63,
                  !label.hasPrefix("-"), !label.hasSuffix("-") else { return false }
            return label.unicodeScalars.allSatisfy {
                CharacterSet.alphanumerics.contains($0) || $0 == "-"
            }
        }
    }

    private static func isIPv6Literal(_ host: String) -> Bool {
        parseIPv6(host) != nil
    }

    private static func parseIPv4(_ host: String) -> ResolvedIP? {
        var addr = in_addr()
        guard inet_pton(AF_INET, host, &addr) == 1 else { return nil }
        let raw = UInt32(bigEndian: addr.s_addr)
        return .v4(
            UInt8((raw >> 24) & 0xFF),
            UInt8((raw >> 16) & 0xFF),
            UInt8((raw >> 8) & 0xFF),
            UInt8(raw & 0xFF)
        )
    }

    private static func parseIPv6(_ host: String) -> ResolvedIP? {
        var addr = in6_addr()
        guard inet_pton(AF_INET6, host, &addr) == 1 else { return nil }
        let w = ipv6Words(from: addr)
        return .v6(w.0, w.1, w.2, w.3, w.4, w.5, w.6, w.7)
    }

    private static func ipv6Words(
        from addr: in6_addr
    ) -> (UInt16, UInt16, UInt16, UInt16, UInt16, UInt16, UInt16, UInt16) {
        var copy = addr
        return withUnsafeBytes(of: &copy) { raw in
            func word(_ index: Int) -> UInt16 {
                (UInt16(raw[index * 2]) << 8) | UInt16(raw[index * 2 + 1])
            }
            return (word(0), word(1), word(2), word(3), word(4), word(5), word(6), word(7))
        }
    }
}
