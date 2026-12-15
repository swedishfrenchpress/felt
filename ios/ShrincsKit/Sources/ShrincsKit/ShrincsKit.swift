import CShrincsCore
import Foundation

/// felt's quantum account on SHRINCSnet: one Pay-to-Merkle-Root address with a
/// SHRINCS leaf and a P-521 leaf, spent through the SHRINCS leaf.
///
/// The account is its two key seeds and the directory where the SHRINCS
/// signing counter lives. Every call blocks in Rust, so each runs off the
/// caller's thread.
public struct ShrincsAccount: Sendable {
    /// 48 bytes: the SHRINCS key's seed.
    public let shrincsSeed: Data
    /// 32 bytes: the P-521 key's seed.
    public let p521Seed: Data
    /// Where the signing counter lives. Device only: never backed up, copied
    /// or restored, or the same one-time key could sign twice.
    public let stateDirectory: URL

    public init(shrincsSeed: Data, p521Seed: Data, stateDirectory: URL) {
        precondition(shrincsSeed.count == 48 && p521Seed.count == 32)
        self.shrincsSeed = shrincsSeed
        self.p521Seed = p521Seed
        self.stateDirectory = stateDirectory
    }

    /// The address and signing state, without asking a server.
    public func describe() async throws -> ShrincsDescription {
        try await call(["op": "describe"])
    }

    /// Starts keeping a counter for the key, so it can make compact stateful
    /// signatures. Only for a key made from words this app made: never for
    /// words restored from a backup, which may have signed elsewhere.
    /// Doing it again changes nothing.
    @discardableResult
    public func register() async throws -> ShrincsRegistration {
        try await call(["op": "register"])
    }

    /// Balance, coins and payments, from the Esplora server.
    public func sync(server: String) async throws -> ShrincsSnapshot {
        try await call(["op": "sync", "server": server])
    }

    /// Builds and signs a payment through the SHRINCS leaf. `sats` nil sends
    /// everything, less the fee. A stateful signature spends a counter
    /// whether or not the payment is ever broadcast.
    public func sign(to address: String, sats: UInt64?, satPerVb: Double, server: String) async throws -> ShrincsSigned {
        var request: [String: Any] = ["op": "sign", "server": server, "to": address, "sat_per_vb": satPerVb]
        if let sats { request["sats"] = sats } else { request["all"] = true }
        return try await call(request)
    }

    private func call<Answer: Decodable>(_ fields: [String: Any]) async throws -> Answer {
        var request = fields
        request["shrincs_seed"] = shrincsSeed.hex
        request["p521_seed"] = p521Seed.hex
        request["state_dir"] = stateDirectory.path
        let body = try JSONSerialization.data(withJSONObject: request)
        guard let text = String(data: body, encoding: .utf8) else { throw ShrincsError("request") }
        let answer: Data = await Task.detached(priority: .userInitiated) {
            text.withCString { pointer in
                guard let raw = shrincs_call(pointer) else { return Data() }
                defer { shrincs_free(raw) }
                return Data(String(cString: raw).utf8)
            }
        }.value
        let envelope = try JSONDecoder.shrincs.decode(Envelope<Answer>.self, from: answer)
        if let ok = envelope.ok { return ok }
        throw ShrincsError(envelope.error ?? "no answer")
    }
}

public struct ShrincsError: LocalizedError, Equatable, Sendable {
    public let message: String
    public init(_ message: String) { self.message = message }
    public var errorDescription: String? { message }
}

/// How the next signature will be made.
public struct ShrincsSigning: Decodable, Equatable, Sendable {
    public enum Kind: String, Decodable, Sendable {
        /// Compact: a counter is left.
        case stateful
        /// No counter: a key restored from words, which may have signed elsewhere.
        case stateless
        /// Every counter has been used.
        case exhausted
    }

    public let kind: Kind
    /// Counters used so far, when the key has state.
    public let used: UInt64?
    public let statefulLeft: UInt64
    public let nextSignatureBytes: Int
}

public struct ShrincsDescription: Decodable, Equatable, Sendable {
    public let address: String
    public let descriptor: String
    public let signing: ShrincsSigning
}

public struct ShrincsRegistration: Decodable, Equatable, Sendable {
    public let registered: Bool
    public let signing: ShrincsSigning
}

public struct ShrincsPayment: Decodable, Equatable, Sendable, Identifiable {
    public let txid: String
    /// Sats in less sats out: negative for a payment out of the account.
    public let net: Int64
    public let fee: UInt64?
    public let height: UInt32?
    public let time: UInt64?
    public var id: String { txid }
}

public struct ShrincsSnapshot: Decodable, Equatable, Sendable {
    public let address: String
    public let confirmed: UInt64
    public let pending: UInt64
    public let coins: Int
    public let payments: [ShrincsPayment]
    public let signing: ShrincsSigning

    public var total: UInt64 { confirmed + pending }
}

public struct ShrincsSigned: Decodable, Equatable, Sendable {
    public let txid: String
    public let hex: String
    public let fee: UInt64
    public let vsize: UInt64
    /// One per input: "stateful" or "stateless".
    public let signatures: [String]
    public let signatureBytes: Int
    public let signing: ShrincsSigning

    public var raw: Data { Data(hex: hex) }
}

private struct Envelope<Answer: Decodable>: Decodable {
    let ok: Answer?
    let error: String?
}

private extension JSONDecoder {
    static var shrincs: JSONDecoder {
        let decoder = JSONDecoder()
        decoder.keyDecodingStrategy = .convertFromSnakeCase
        return decoder
    }
}

extension Data {
    var hex: String { map { String(format: "%02x", $0) }.joined() }

    init(hex: String) {
        var bytes = [UInt8]()
        bytes.reserveCapacity(hex.count / 2)
        var index = hex.startIndex
        while index < hex.endIndex, let next = hex.index(index, offsetBy: 2, limitedBy: hex.endIndex) {
            if let byte = UInt8(hex[index..<next], radix: 16) { bytes.append(byte) }
            index = next
        }
        self.init(bytes)
    }
}
