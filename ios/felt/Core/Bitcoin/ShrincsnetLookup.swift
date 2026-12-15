import Foundation

/// What SHRINCSnet's own tools say about a transaction: its block, and which
/// leaf each Pay-to-Merkle-Root input was spent through. A second opinion that
/// does not come from felt: the network's explorer reads the transaction with
/// its own code, through its MCP server's `get_transaction` tool.
struct ShrincsnetReading: Equatable, Sendable {
    let height: UInt32?
    let blockTime: Date?
    /// One per P2MR input, as the explorer names its leaf: "pqc (0xc2)",
    /// "ecc (0xc4)" or "hashcover (0xc0)".
    let spends: [String]
    /// How many of its outputs are P2MR outputs.
    let p2mrOutputs: Int

    var spentThroughSHRINCS: Bool {
        !spends.isEmpty && spends.allSatisfy { $0.hasPrefix("pqc") }
    }
}

struct ShrincsnetLookup: Sendable {
    static let shared = ShrincsnetLookup()

    private let session: URLSession

    init(session: URLSession? = nil) {
        if let session {
            self.session = session
        } else {
            let configuration = URLSessionConfiguration.ephemeral
            configuration.timeoutIntervalForRequest = 20
            configuration.timeoutIntervalForResource = 30
            self.session = URLSession(configuration: configuration)
        }
    }

    /// Nil when SHRINCSnet cannot be reached or does not know the transaction.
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
        guard let (answer, response) = try? await session.data(for: request),
              (response as? HTTPURLResponse)?.statusCode == 200 else { return nil }
        return Self.read(answer)
    }

    /// Reads the tool's answer: its text is JSON with a `summary` holding the
    /// block (`status`) and the P2MR reading (`p2mr.spends`, `p2mr.outputs`).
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
                struct P2MR: Decodable {
                    let outputs: Int?
                    let spends: [String]?
                }
                let status: Status?
                let p2mr: P2MR?
            }
            let summary: Summary?
        }
        guard let envelope = try? JSONDecoder().decode(Envelope.self, from: data),
              envelope.result?.isError != true,
              let text = envelope.result?.content?.first?.text,
              let answer = try? JSONDecoder().decode(Answer.self, from: Data(text.utf8)),
              let summary = answer.summary else { return nil }
        let confirmed = summary.status?.confirmed == true
        return ShrincsnetReading(
            height: confirmed ? summary.status?.block_height : nil,
            blockTime: confirmed ? summary.status?.block_time.map { Date(timeIntervalSince1970: $0) } : nil,
            spends: summary.p2mr?.spends ?? [],
            p2mrOutputs: summary.p2mr?.outputs ?? 0
        )
    }
}
