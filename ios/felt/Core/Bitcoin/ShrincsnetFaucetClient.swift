import CryptoKit
import Foundation

/// Asks SHRINCSnet's public faucet (`faucet.shrincsnet.com`, run by the
/// network's operators, not by felt) for test coins. Each claim needs a small
/// proof of work: the faucet hands out a challenge, and the wallet finds a
/// nonce whose `sha256("<challenge>:<nonce>")` starts with the asked number of
/// zero bits. Never used on Bitcoin mainnet.
struct ShrincsnetFaucetClient: Sendable {
    static let defaultBaseURL = URL(string: "https://faucet.shrincsnet.com")!

    /// What one claim asks for: 100,000 test sats. Enough for many payments
    /// at SHRINCSnet's 1 sat/vB, and well under the faucet's daily cap.
    static let claimSats: UInt64 = 100_000

    /// The most work felt does for one claim. 18 bits, today's ask, is about
    /// 260,000 hashes, a fraction of a second. A faucet asking for far more
    /// would keep the phone busy for minutes, so felt declines instead.
    static let maxBits = 26

    static let shared = ShrincsnetFaucetClient()

    let baseURL: URL
    private let session: URLSession

    init(baseURL: URL? = nil, session: URLSession? = nil) {
        self.baseURL = baseURL ?? Self.defaultBaseURL
        if let session {
            self.session = session
        } else {
            self.session = ShrincsnetHTTP.session(requestTimeout: 15, resourceTimeout: 20)
        }
    }

    func claim(address: String) async throws(SignetFaucetError) -> SignetFaucetReceipt {
        let challenge = try await fetchChallenge()
        guard challenge.bits >= 0, challenge.bits <= Self.maxBits else { throw .unreachable }

        // Off the caller's thread, and stopped with the caller: leaving
        // Receive, or changing network, ends the work instead of leaving
        // it running to its answer.
        let work = Task.detached(priority: .userInitiated) {
            Self.solve(challenge: challenge.challenge, bits: challenge.bits)
        }
        let nonce = await withTaskCancellationHandler {
            await work.value
        } onCancel: {
            work.cancel()
        }
        guard let nonce, !Task.isCancelled else { throw .unreachable }

        var request = URLRequest(url: baseURL.appendingPathComponent("api/claim"))
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        do {
            request.httpBody = try JSONEncoder().encode(ClaimRequest(
                address: address, sats: Self.claimSats, challenge: challenge.challenge, nonce: nonce
            ))
        } catch {
            throw .invalidAddress
        }

        let (data, status) = try await send(request)
        if status == 200 {
            guard let answer = try? JSONDecoder().decode(ClaimAnswer.self, from: data) else {
                throw .unreachable
            }
            return SignetFaucetReceipt(txid: answer.txid, amountSats: Self.claimSats, address: address)
        }
        let message = (try? JSONDecoder().decode(ErrorAnswer.self, from: data))?.error?
            .trimmingCharacters(in: .whitespacesAndNewlines)
        throw Self.error(status: status, message: message)
    }

    /// What a refused claim means to the person asking. The faucet says why in
    /// a short English line, which felt shows as it is, with a capital first.
    static func error(status: Int, message: String?) -> SignetFaucetError {
        let said = message.flatMap { $0.isEmpty ? nil : $0.prefix(1).uppercased() + $0.dropFirst() }
        switch status {
        case 429:
            return .rateLimited(said ?? "You already asked SHRINCSnet's faucet recently. Try again later.")
        case 400:
            return said.map(SignetFaucetError.refused) ?? .invalidAddress
        case 503:
            return .empty
        default:
            return .unreachable
        }
    }

    /// The first nonce, counting up from 0, whose hash with the challenge
    /// starts with `bits` zero bits. Nil if the task is cancelled first.
    static func solve(challenge: String, bits: Int) -> String? {
        var counter: UInt64 = 0
        while true {
            let nonce = String(counter)
            let digest = SHA256.hash(data: Data("\(challenge):\(nonce)".utf8))
            if leadingZeroBits(digest) >= bits { return nonce }
            counter += 1
            if counter & 0xFFFF == 0, Task.isCancelled { return nil }
        }
    }

    static func leadingZeroBits<D: Sequence>(_ bytes: D) -> Int where D.Element == UInt8 {
        var count = 0
        for byte in bytes {
            if byte == 0 {
                count += 8
                continue
            }
            return count + byte.leadingZeroBitCount
        }
        return count
    }

    private func fetchChallenge() async throws(SignetFaucetError) -> Challenge {
        var request = URLRequest(url: baseURL.appendingPathComponent("api/challenge"))
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        let (data, status) = try await send(request)
        guard status == 200, let challenge = try? JSONDecoder().decode(Challenge.self, from: data) else {
            throw status == 429 ? Self.error(status: 429, message: nil) : .unreachable
        }
        return challenge
    }

    private func send(_ request: URLRequest) async throws(SignetFaucetError) -> (Data, Int) {
        do {
            return try await ShrincsnetHTTP.data(for: request, session: session)
        } catch {
            throw .unreachable
        }
    }
}

private struct Challenge: Decodable {
    let challenge: String
    let bits: Int
}

private struct ClaimRequest: Encodable {
    let address: String
    let sats: UInt64
    let challenge: String
    let nonce: String
}

private struct ClaimAnswer: Decodable {
    let txid: String
}

private struct ErrorAnswer: Decodable {
    let error: String?
}
