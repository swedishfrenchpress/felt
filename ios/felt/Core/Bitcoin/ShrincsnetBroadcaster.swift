import Foundation

/// Sends a signed transaction into SHRINCSnet.
///
/// The network's explorer answers every `POST /api/tx` with a bare
/// `sendrawtransaction` error (code -1), even for a transaction its node
/// accepts, so felt hands transactions to the network's MCP server instead:
/// its `broadcast_transaction` tool, JSON-RPC over HTTPS, no account needed.
/// Seen on 2026-12-15; if the explorer is fixed, this can go.
struct ShrincsnetBroadcaster: Sendable {
    static let endpoint = URL(string: "https://mcp.shrincsnet.com/mcp")!
    static let shared = ShrincsnetBroadcaster()

    enum Answer: Equatable, Sendable {
        /// The node has it: just now, or already.
        case accepted(txid: String)
        /// The node refused it, and said why.
        case rejected(String)
        /// No answer that says either way.
        case unknown
    }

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

    func send(_ raw: Data) async -> Answer {
        let hex = raw.map { String(format: "%02x", $0) }.joined()
        var request = URLRequest(url: Self.endpoint)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.setValue("application/json, text/event-stream", forHTTPHeaderField: "Accept")
        let body: [String: Any] = [
            "jsonrpc": "2.0",
            "id": 1,
            "method": "tools/call",
            "params": ["name": "broadcast_transaction", "arguments": ["hex": hex]],
        ]
        guard let data = try? JSONSerialization.data(withJSONObject: body) else { return .unknown }
        request.httpBody = data

        guard let (answer, response) = try? await session.data(for: request),
              let http = response as? HTTPURLResponse, http.statusCode == 200 else {
            return .unknown
        }
        return Self.read(answer)
    }

    /// Reads the tool's answer: `{"result": {"content": [{"text": ...}], "isError": ...}}`.
    /// A success's text is JSON with the `txid`. A failure's text names the
    /// explorer's status: a 4xx is the node refusing the transaction.
    static func read(_ data: Data) -> Answer {
        struct Envelope: Decodable {
            struct Result: Decodable {
                struct Content: Decodable { let text: String? }
                let content: [Content]?
                let isError: Bool?
            }
            let result: Result?
        }
        struct Success: Decodable { let txid: String }

        guard let envelope = try? JSONDecoder().decode(Envelope.self, from: data),
              let result = envelope.result,
              let text = result.content?.first?.text else { return .unknown }
        if result.isError != true {
            guard let success = try? JSONDecoder().decode(Success.self, from: Data(text.utf8)) else {
                return .unknown
            }
            return .accepted(txid: success.txid)
        }
        if let range = text.range(of: #"API 4\d\d"#, options: .regularExpression),
           !text[range].hasSuffix("408"), !text[range].hasSuffix("429") {
            return .rejected(text)
        }
        return .unknown
    }
}
