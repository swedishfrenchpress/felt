import CShrincsCore
import Foundation

/// felt's wallet on SHRINCSnet: one Pay-to-Merkle-Root address with a
/// SHRINCS leaf and a P-521 leaf, spent through the SHRINCS leaf.
///
/// It is its two key seeds and the directory where the SHRINCS signing
/// counter lives. Every call blocks in Rust, and the two that ask the server
/// block for as long as it takes to answer. The `async` calls run on a queue
/// of their own, never on Swift's shared threads, which are few and must not
/// be held by a slow server. The `Blocking` ones are for a caller that
/// brings its own queue and deadline.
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

    /// Balance and every transaction, from the Esplora server.
    public func sync(server: String) async throws -> ShrincsSync {
        try await call(["op": "sync", "server": server])
    }

    /// `sync`, on the caller's thread: blocks until the server has answered.
    public func syncBlocking(server: String) throws -> ShrincsSync {
        try ask(["op": "sync", "server": server])
    }

    /// Builds, without signing, one payment for each fee rate. `sats` nil
    /// sends everything, less the fee. Spends no counter. `avoid` names coins
    /// ("txid:vout") a payment just sent already spends, which the server
    /// may not list as spent yet: nothing is built from them.
    public func plan(
        to address: String, sats: UInt64?, satPerVb: [Double], server: String, avoid: [String] = []
    ) async throws -> [ShrincsPlan] {
        let answer: PlanAnswer = try await call(Self.planRequest(address, sats, satPerVb, server, avoid))
        return answer.plans
    }

    /// `plan`, on the caller's thread: blocks until the server has answered.
    public func planBlocking(
        to address: String, sats: UInt64?, satPerVb: [Double], server: String, avoid: [String] = []
    ) throws -> [ShrincsPlan] {
        let answer: PlanAnswer = try ask(Self.planRequest(address, sats, satPerVb, server, avoid))
        return answer.plans
    }

    private static func planRequest(
        _ address: String, _ sats: UInt64?, _ satPerVb: [Double], _ server: String, _ avoid: [String]
    ) -> [String: Any] {
        var request: [String: Any] = [
            "op": "plan", "server": server, "to": address, "sat_per_vb": satPerVb, "avoid": avoid,
        ]
        if let sats { request["sats"] = sats } else { request["all"] = true }
        return request
    }

    /// Signs a planned payment through the SHRINCS leaf. A stateful
    /// signature spends a counter whether or not the payment is broadcast.
    public func sign(psbt: String) async throws -> ShrincsSigned {
        try await call(["op": "sign_psbt", "psbt": psbt])
    }

    /// Where the blocking calls run when the caller brings no queue.
    private static let queue = DispatchQueue(
        label: "com.swedishfrenchpress.felt.shrincs-core", qos: .userInitiated, attributes: .concurrent
    )

    private func call<Answer: Decodable & Sendable>(_ fields: [String: Any]) async throws -> Answer {
        let text = try request(fields)
        return try await withCheckedThrowingContinuation { continuation in
            Self.queue.async {
                continuation.resume(with: Result { try Self.answer(to: text) })
            }
        }
    }

    private func ask<Answer: Decodable>(_ fields: [String: Any]) throws -> Answer {
        try Self.answer(to: request(fields))
    }

    private func request(_ fields: [String: Any]) throws -> String {
        var request = fields
        request["shrincs_seed"] = shrincsSeed.hex
        request["p521_seed"] = p521Seed.hex
        request["state_dir"] = stateDirectory.path
        let body = try JSONSerialization.data(withJSONObject: request)
        guard let text = String(data: body, encoding: .utf8) else { throw ShrincsError("request") }
        return text
    }

    /// Blocks in Rust until the core has answered.
    private static func answer<Answer: Decodable>(to text: String) throws -> Answer {
        let answer: Data = text.withCString { pointer in
            guard let raw = shrincs_call(pointer) else { return Data() }
            defer { shrincs_free(raw) }
            return Data(String(cString: raw).utf8)
        }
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

    public init(kind: Kind, used: UInt64?, statefulLeft: UInt64, nextSignatureBytes: Int) {
        self.kind = kind
        self.used = used
        self.statefulLeft = statefulLeft
        self.nextSignatureBytes = nextSignatureBytes
    }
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

/// One output of a transaction.
public struct ShrincsOutput: Decodable, Equatable, Sendable {
    public let value: UInt64
    public let address: String?
    public let ours: Bool
}

/// How one of the wallet's coins was spent, read from the witness.
public struct ShrincsSpend: Codable, Equatable, Sendable {
    /// "pqc" (the SHRINCS leaf, 0xc2), "ecc" (the P-521 leaf, 0xc4), or "other".
    public let leaf: String
    /// The signature, with its sighash byte.
    public let signatureBytes: Int
    /// "stateful" or "stateless".
    public let kind: String
    /// For a stateful signature, its leaf, read from the signature's header:
    /// how many levels under the root, and its left-to-right index there.
    public let leafDepth: Int?
    public let leafIndex: UInt64?

    public init(leaf: String, signatureBytes: Int, kind: String, leafDepth: Int? = nil, leafIndex: UInt64? = nil) {
        self.leaf = leaf
        self.signatureBytes = signatureBytes
        self.kind = kind
        self.leafDepth = leafDepth
        self.leafIndex = leafIndex
    }

    /// Which of the key's 65 compact signatures this was, from its leaf. In
    /// felt's unbalanced tree (depth 64), compact signature n is the right-hand
    /// leaf n levels down, and the 65th is the left-hand leaf 64 levels down.
    public var compactNumber: Int? {
        guard kind == "stateful", let leafDepth else { return nil }
        return leafDepth == 64 && leafIndex == 0 ? 65 : leafDepth
    }
}

/// A transaction as the chain has it, for the app to map onto a row.
public struct ShrincsFacts: Decodable, Equatable, Sendable, Identifiable {
    public let txid: String
    public let sent: UInt64
    public let received: UInt64
    public let fee: UInt64?
    public let height: UInt32?
    public let confirmedAt: UInt64?
    public let firstSeen: UInt64?
    public let outputs: [ShrincsOutput]
    public let vsize: UInt64
    /// One per input that spent the wallet's coins.
    public let spends: [ShrincsSpend]
    public var id: String { txid }
}

public struct ShrincsSync: Decodable, Equatable, Sendable {
    public let address: String
    /// Confirmed coins and the wallet's own unconfirmed change.
    public let balance: UInt64
    public let transactions: [ShrincsFacts]
    public let signing: ShrincsSigning
}

/// One payment built for one fee rate, not yet signed.
public struct ShrincsPlan: Decodable, Equatable, Sendable {
    public let psbt: String?
    public let txid: String?
    public let fee: UInt64?
    public let amount: UInt64?
    /// How many outputs the payment has: one when it sends everything.
    public let outputs: Int?
    /// "insufficient_funds", "dust", "failed" or a rate problem.
    public let error: String?
}

public struct ShrincsSigned: Decodable, Equatable, Sendable {
    public let txid: String
    public let hex: String
    /// The coins it spends, each as "txid:vout".
    public let inputs: [String]
    public let fee: UInt64
    public let vsize: UInt64
    /// One per input: "stateful" or "stateless".
    public let signatures: [String]
    public let signatureBytes: [Int]
    /// The compact signatures' counters, in input order; empty when stateless.
    public let counters: [UInt64]
    public let signing: ShrincsSigning

    public var raw: Data { Data(hex: hex) }
}

private struct PlanAnswer: Decodable {
    let plans: [ShrincsPlan]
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
