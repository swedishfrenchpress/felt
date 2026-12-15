import CryptoKit
import Foundation

/// A small Esplora server on a local port, for tests.
///
/// It knows one chain (the Regtest genesis block alone) and whatever
/// unconfirmed transactions a test gives it. It can keep every request
/// waiting until it is released, the way a slow or silent server does, and
/// then either answer or hang up.
final class FakeEsploraServer {
    enum BroadcastAnswer {
        /// The server takes the transaction.
        case accept
        /// A clear refusal: a 400 with the node's reason.
        case refuse
        /// A specific HTTP status line and body (for example 408 or 429).
        case status(String, String)
        /// The connection drops with no answer either way.
        case hangUp
    }

    let port: UInt16
    var url: String { "http://127.0.0.1:\(port)" }

    private let listener: Int32
    private let state = NSCondition()
    private var isHolding: Bool
    private var hangsUpOnRelease = false
    private var dropsLeft = 0
    private var isStopped = false
    private var broadcastAnswer = BroadcastAnswer.accept
    private var feeEstimatesAnswer: (status: String, body: String) = ("200 OK", "{}")
    private var mempoolPreciseAnswer: (status: String, body: String)?
    private var received: [String] = []
    private var answered: [String] = []
    /// Requests that are over: answered, or hung up on.
    private var finished = 0
    /// Transactions as Esplora describes them, by the hash of the script they pay.
    private var transactions: [String: [String]] = [:]

    private static let regtestGenesisHash = "0f9188f13cb7b2c71f2a335e3a4fc328bf5beb436012afca590b1a11466e2206"
    static let bitcoinGenesisHash = "000000000019d6689c085ae165831e934ff763ae46a2a6c172b3f1b60a8ce26f"
    static let signetGenesisHash = "00000008819873e925422c1ff0f99f7cc9bbb232af63a077a480a3633bee1ef6"
    private let genesisHash: String
    private var genesisBlock: String {
        """
        {"id":"\(genesisHash)","height":0,"version":1,"timestamp":1296688602,"tx_count":1,\
        "size":285,"weight":1140,\
        "merkle_root":"4a5e1e4baab89f3a32518a88c31bc87f618f76673e2cc77ab2127b7afdeda33b",\
        "previousblockhash":null,"mediantime":1296688602,"nonce":2,"bits":545259519,"difficulty":0}
        """
    }

    /// - Parameter holding: keep every request waiting until `release()`.
    init(holding: Bool = false, genesisHash: String = FakeEsploraServer.regtestGenesisHash) throws {
        isHolding = holding
        self.genesisHash = genesisHash
        let descriptor = socket(AF_INET, SOCK_STREAM, 0)
        guard descriptor >= 0 else { throw POSIXError(.EIO) }
        var reuse: Int32 = 1
        setsockopt(descriptor, SOL_SOCKET, SO_REUSEADDR, &reuse, socklen_t(MemoryLayout<Int32>.size))

        var address = sockaddr_in()
        address.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
        address.sin_family = sa_family_t(AF_INET)
        address.sin_port = 0
        address.sin_addr.s_addr = inet_addr("127.0.0.1")
        var length = socklen_t(MemoryLayout<sockaddr_in>.size)
        let bound = withUnsafeMutablePointer(to: &address) { pointer in
            pointer.withMemoryRebound(to: sockaddr.self, capacity: 1) { generic -> Bool in
                Darwin.bind(descriptor, generic, length) == 0
                    && listen(descriptor, 64) == 0
                    && getsockname(descriptor, generic, &length) == 0
            }
        }
        guard bound else {
            close(descriptor)
            throw POSIXError(.EADDRNOTAVAIL)
        }
        listener = descriptor
        port = UInt16(bigEndian: address.sin_port)

        Thread.detachNewThread { [weak self] in
            while true {
                let connection = accept(descriptor, nil, nil)
                guard connection >= 0 else { return }
                guard let self else {
                    close(connection)
                    return
                }
                Thread.detachNewThread { self.serve(connection) }
            }
        }
    }

    deinit { stop() }

    /// Answers everything that is waiting, and stops making requests wait.
    func release() {
        state.lock()
        isHolding = false
        state.broadcast()
        state.unlock()
    }

    /// Drops everything that is waiting without an answer, as a server that
    /// has gone away does.
    func hangUp() {
        state.lock()
        hangsUpOnRelease = true
        isHolding = false
        state.broadcast()
        state.unlock()
    }

    /// Drops the next `count` requests without an answer, as a server that
    /// stalls for a moment does, then answers as before.
    func drop(next count: Int) {
        state.lock()
        dropsLeft = count
        state.unlock()
    }

    /// Starts answering requests again after `hangUp()`.
    func resumeAnswering() {
        state.lock()
        hangsUpOnRelease = false
        isHolding = false
        state.broadcast()
        state.unlock()
    }

    func stop() {
        release()
        state.lock()
        let wasOpen = !isStopped
        isStopped = true
        state.unlock()
        if wasOpen { close(listener) }
    }

    func answerBroadcasts(_ answer: BroadcastAnswer) {
        state.lock()
        broadcastAnswer = answer
        state.unlock()
    }

    func answerFeeEstimates(status: String = "200 OK", body: String) {
        state.lock()
        feeEstimatesAnswer = (status, body)
        state.unlock()
    }

    func answerMempoolPrecise(status: String = "200 OK", body: String) {
        state.lock()
        mempoolPreciseAnswer = (status, body)
        state.unlock()
    }

    /// Makes the server show an unconfirmed transaction at the script it pays.
    func add(transaction bytes: Data, txid: String, paying script: Data, value: UInt64) {
        add(transaction: bytes, txid: txid, outputs: [(script, value)], indexedAt: script)
    }

    /// Makes the server show a transaction with multiple outputs, indexed
    /// under `indexedScript`. Unconfirmed unless `confirmed`, which puts it in
    /// the genesis block, the only block this server knows.
    func add(
        transaction bytes: Data,
        txid: String,
        outputs: [(script: Data, value: UInt64)],
        indexedAt indexedScript: Data,
        confirmed: Bool = false
    ) {
        let input = bytes.subdata(in: 5..<37).reversed().map { String(format: "%02x", $0) }.joined()
        let vouts = outputs
            .map { "{\"scriptpubkey\":\"\(Self.hex($0.script))\",\"value\":\($0.value)}" }
            .joined(separator: ",")
        let status = confirmed
            ? "{\"confirmed\":true,\"block_height\":0,\"block_hash\":\"\(genesisHash)\",\"block_time\":1296688602}"
            : "{\"confirmed\":false}"
        let json = """
            {"txid":"\(txid)","version":2,"locktime":0,\
            "vin":[{"txid":"\(input)","vout":0,"prevout":null,"scriptsig":"","scriptsig_asm":"",\
            "is_coinbase":false,"sequence":4294967295}],\
            "vout":[\(vouts)],\
            "size":\(bytes.count),"weight":\(bytes.count * 4),"fee":0,"status":\(status)}
            """
        let scriptHash = Self.hex(Data(SHA256.hash(data: indexedScript)))
        state.lock()
        transactions[scriptHash, default: []].append(json)
        state.unlock()
    }

    /// The paths asked for so far, held or answered.
    var requests: [String] {
        state.lock()
        defer { state.unlock() }
        return received
    }

    /// The paths that have been answered so far.
    var answers: [String] {
        state.lock()
        defer { state.unlock() }
        return answered
    }

    /// Waits until every request is over and no new one has come for a
    /// moment: the conversation that was under way has ended.
    func goesQuiet(timeout: TimeInterval = 10) async throws {
        let deadline = Date().addingTimeInterval(timeout)
        var last = -1
        while Date() < deadline {
            state.lock()
            let (asked, done) = (received.count, finished)
            state.unlock()
            if asked == done, asked == last { return }
            last = asked == done ? asked : -1
            try await Task.sleep(for: .milliseconds(150))
        }
        throw POSIXError(.ETIMEDOUT)
    }

    // MARK: - Serving

    private func serve(_ connection: Int32) {
        defer { close(connection) }
        var wasReceived = false
        defer {
            if wasReceived {
                state.lock()
                finished += 1
                state.unlock()
            }
        }
        var quiet: Int32 = 1
        setsockopt(connection, SOL_SOCKET, SO_NOSIGPIPE, &quiet, socklen_t(MemoryLayout<Int32>.size))
        guard let request = readRequest(connection) else { return }

        state.lock()
        received.append(request)
        wasReceived = true
        while isHolding { state.wait() }
        let dropped = dropsLeft > 0
        if dropped { dropsLeft -= 1 }
        let hangsUp = hangsUpOnRelease || dropped
        let broadcastAnswer = broadcastAnswer
        state.unlock()
        guard !hangsUp else { return }

        let parts = request.split(separator: " ")
        let (status, body) = answer(method: String(parts[0]), path: String(parts[1]), broadcast: broadcastAnswer)
        guard let status else { return }
        let head = "HTTP/1.1 \(status)\r\nContent-Type: text/plain\r\nContent-Length: \(body.utf8.count)\r\n"
            + "Connection: close\r\n\r\n"
        let bytes = Array((head + body).utf8)
        // Noted before it is sent, so whoever gets the answer finds it here.
        state.lock()
        answered.append(request)
        state.unlock()
        var sent = 0
        while sent < bytes.count {
            let count = bytes[sent...].withUnsafeBytes { send(connection, $0.baseAddress, $0.count, 0) }
            guard count > 0 else { return }
            sent += count
        }
    }

    /// "GET /path" or "POST /path", once the whole request has arrived.
    private func readRequest(_ connection: Int32) -> String? {
        var data = Data()
        var buffer = [UInt8](repeating: 0, count: 4096)
        while true {
            if let end = data.range(of: Data("\r\n\r\n".utf8)) {
                let head = String(decoding: data[..<end.lowerBound], as: UTF8.self)
                let bodyLength = head.split(separator: "\r\n")
                    .first { $0.lowercased().hasPrefix("content-length:") }
                    .flatMap { Int($0.split(separator: ":")[1].trimmingCharacters(in: .whitespaces)) } ?? 0
                if data.count - end.upperBound >= bodyLength {
                    let line = head.split(separator: "\r\n").first.map(String.init) ?? ""
                    let parts = line.split(separator: " ")
                    return parts.count >= 2 ? "\(parts[0]) \(parts[1])" : nil
                }
            }
            let count = recv(connection, &buffer, buffer.count, 0)
            guard count > 0 else { return nil }
            data.append(contentsOf: buffer[..<count])
        }
    }

    /// The status line and body for a request; no status means hang up.
    private func answer(method: String, path: String, broadcast: BroadcastAnswer) -> (String?, String) {
        if method == "POST", path == "/tx" {
            switch broadcast {
            case .accept: return ("200 OK", String(repeating: "0", count: 64))
            case .refuse: return ("400 Bad Request", "sendrawtransaction RPC error: bad-txns-inputs-missingorspent")
            case .status(let line, let body): return (line, body)
            case .hangUp: return (nil, "")
            }
        }
        if path == "/blocks" { return ("200 OK", "[\(genesisBlock)]") }
        if path == "/blocks/tip/height" { return ("200 OK", "0") }
        if path == "/blocks/tip/hash" || path == "/block-height/0" { return ("200 OK", genesisHash) }
        if path == "/fee-estimates" {
            state.lock()
            let answer = feeEstimatesAnswer
            state.unlock()
            return (answer.status, answer.body)
        }
        if path == "/v1/fees/precise" {
            state.lock()
            let answer = mempoolPreciseAnswer
            state.unlock()
            if let answer { return (answer.status, answer.body) }
        }
        let pieces = path.split(separator: "/").map(String.init)
        if pieces.count >= 3, pieces[0] == "scripthash", pieces[2] == "txs" {
            // Only the first page holds anything.
            guard pieces.count == 3 else { return ("200 OK", "[]") }
            state.lock()
            let found = transactions[pieces[1]] ?? []
            state.unlock()
            return ("200 OK", "[\(found.joined(separator: ","))]")
        }
        return ("404 Not Found", "Not found")
    }

    private static func hex(_ data: Data) -> String {
        data.map { String(format: "%02x", $0) }.joined()
    }
}
