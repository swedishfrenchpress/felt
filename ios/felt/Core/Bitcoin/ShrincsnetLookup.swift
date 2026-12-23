import Foundation

/// What SHRINCSnet's own tools say about a transaction: its block, how each
/// Pay-to-Merkle-Root input was spent, and with which keys. A second opinion that
/// does not come from felt: the network's explorer reads the transaction with
/// its own code, through its MCP server's `get_transaction` tool.
struct ShrincsnetReading: Codable, Equatable, Sendable {
    let height: UInt32?
    let blockTime: Date?
    /// One per input the explorer read a leaf of, as it names it: "p2mr_c2"
    /// for a Pay-to-Merkle-Root leaf of version 0xc2, "p2mr_c0", "taproot_c2".
    let spends: [String]
    /// The keys in the 0xc2 leaves spent: "shrincs", "secp256k1" or "p521".
    let keyTypes: [String]
    /// How many of its outputs are P2MR outputs.
    let p2mrOutputs: Int

    var spentThroughSHRINCS: Bool {
        !spends.isEmpty && spends.allSatisfy { $0 == "p2mr_c2" } && keyTypes == ["shrincs"]
    }

    /// The reading can no longer change: its transaction is in a block, and,
    /// for a payment out, the explorer has said how its coins were spent. A
    /// block with no spend read yet is the explorer not having got to it.
    func isFinal(outgoing: Bool) -> Bool {
        height != nil && (!outgoing || !spends.isEmpty)
    }
}

struct ShrincsnetLookup: Sendable {
    static let shared = ShrincsnetLookup()

    private let session: URLSession

    init(session: URLSession? = nil) {
        if let session {
            self.session = session
        } else {
            self.session = ShrincsnetHTTP.session(requestTimeout: 20, resourceTimeout: 30)
        }
    }

    /// Nil when SHRINCSnet cannot be reached, does not know the transaction,
    /// or answers in a form felt does not know.
    func reading(txid: String) async -> ShrincsnetReading? {
        var request = URLRequest(url: ShrincsnetBroadcaster.endpoint)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.setValue("application/json, text/event-stream", forHTTPHeaderField: "Accept")
        let body: [String: Any] = [
            "jsonrpc": "2.0", "id": 1, "method": "tools/call",
            "params": ["name": "get_transaction", "arguments": ["txid": txid]],
        ]
        guard let data = try? JSONSerialization.data(withJSONObject: body) else { return nil }
        request.httpBody = data
        guard let (answer, status) = try? await ShrincsnetHTTP.data(for: request, session: session),
              status == 200 else { return nil }
        return Self.read(ShrincsnetHTTP.json(fromMCP: answer))
    }

    /// Reads the tool's answer: its text is JSON with a `summary` holding the
    /// block (`status`) and the reading under the network's rules
    /// (`hashstone`). An answer without that reading is no reading: the
    /// network has renamed it before, and its absence says nothing about the
    /// payment.
    static func read(_ data: Data) -> ShrincsnetReading? {
        struct Envelope: Decodable {
            struct Result: Decodable {
                struct Content: Decodable { let text: String? }
                let content: [Content]?
                let isError: Bool?
            }
            let result: Result?
        }
        struct Answer: Decodable {
            struct Summary: Decodable {
                struct Status: Decodable {
                    let confirmed: Bool?
                    let block_height: UInt32?
                    let block_time: Double?
                }
                struct Hashstone: Decodable {
                    let p2mr_outputs: Int
                    let spends: [String: Int]
                    let c2_key_types: [String]
                }
                let status: Status?
                let hashstone: Hashstone?
            }
            let summary: Summary?
        }
        guard let envelope = try? JSONDecoder().decode(Envelope.self, from: data),
              envelope.result?.isError != true,
              let text = envelope.result?.content?.first?.text,
              let answer = try? JSONDecoder().decode(Answer.self, from: Data(text.utf8)),
              let summary = answer.summary, let hashstone = summary.hashstone else { return nil }
        let confirmed = summary.status?.confirmed == true
        return ShrincsnetReading(
            height: confirmed ? summary.status?.block_height : nil,
            blockTime: confirmed ? summary.status?.block_time.map { Date(timeIntervalSince1970: $0) } : nil,
            spends: hashstone.spends.sorted { $0.key < $1.key }
                .flatMap { Array(repeating: $0.key, count: min(max($0.value, 0), 1_000)) },
            keyTypes: hashstone.c2_key_types,
            p2mrOutputs: hashstone.p2mr_outputs
        )
    }
}

/// SHRINCSnet's readings of transactions already in a block, kept on this
/// phone: such a reading never changes, so a receipt opened again shows it at
/// once, folded, rather than opening, reading and folding every time. Kept in
/// Caches, and deleted with the wallet.
final class ShrincsnetReadingStore: @unchecked Sendable {
    struct Kept: Codable, Equatable {
        let reading: ShrincsnetReading
        let readAt: Date
    }

    static let shared = ShrincsnetReadingStore()

    private let url: URL
    private let lock = NSLock()
    private var kept: [String: Kept]?

    init(url: URL? = nil) {
        self.url = url ?? FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("shrincsnet-readings.json")
    }

    func reading(txid: String) -> Kept? {
        lock.withLock { loaded()[txid] }
    }

    /// Keeps a reading only once its transaction is in a block. The caller
    /// keeps only a reading that `isFinal`.
    func keep(_ reading: ShrincsnetReading, txid: String, at date: Date = Date()) {
        guard reading.height != nil else { return }
        lock.withLock {
            var all = loaded()
            all[txid] = Kept(reading: reading, readAt: date)
            kept = all
            if let data = try? JSONEncoder().encode(all) { try? data.write(to: url, options: .atomic) }
        }
    }

    func forget() {
        lock.withLock {
            kept = [:]
            try? FileManager.default.removeItem(at: url)
        }
    }

    private func loaded() -> [String: Kept] {
        if let kept { return kept }
        let read = (try? Data(contentsOf: url)).flatMap { try? JSONDecoder().decode([String: Kept].self, from: $0) } ?? [:]
        kept = read
        return read
    }
}
