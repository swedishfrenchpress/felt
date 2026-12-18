import Foundation

/// A confirmed broadcast from felt's Signet faucet.
struct SignetFaucetReceipt: Decodable, Equatable, Sendable {
    let txid: String
    let amountSats: UInt64
    let address: String
}

/// Factual failures returned when requesting Signet test coins.
enum SignetFaucetError: LocalizedError, Equatable, Identifiable, Sendable {
    case rateLimited(String)
    /// The faucet turned the claim down and said why, in its own words.
    case refused(String)
    case empty
    case busy
    case invalidAddress
    case unreachable

    var id: String {
        switch self {
        case .rateLimited: "rateLimited"
        case .refused: "refused"
        case .empty: "empty"
        case .busy: "busy"
        case .invalidAddress: "invalidAddress"
        case .unreachable: "unreachable"
        }
    }

    var message: String {
        switch self {
        case .rateLimited(let serverMessage), .refused(let serverMessage):
            serverMessage
        case .empty:
            "The faucet is empty right now."
        case .busy:
            "Waiting for the next Signet block. Try again in a few minutes."
        case .invalidAddress:
            "Couldn't send to this address."
        case .unreachable:
            "Couldn't reach the faucet. Try again in a moment."
        }
    }

    var errorDescription: String? { message }
}

/// Talks to felt's self-hosted Signet faucet to deposit test coins into the
/// current Signet receive address. Never used on Bitcoin mainnet.
struct SignetFaucetClient: Sendable {
    static let defaultBaseURL = URL(string: "https://faucet.feltwallet.com")!

    static let shared = SignetFaucetClient()

    let baseURL: URL
    private let session: URLSession

    init(
        baseURL: URL? = nil,
        session: URLSession? = nil
    ) {
        if let baseURL {
            self.baseURL = baseURL
        } else {
            #if DEBUG
            if let override = ProcessInfo.processInfo.environment["FELT_SIGNET_FAUCET_URL"],
               let url = URL(string: override) {
                self.baseURL = url
            } else {
                self.baseURL = Self.defaultBaseURL
            }
            #else
            self.baseURL = Self.defaultBaseURL
            #endif
        }

        if let session {
            self.session = session
        } else {
            let configuration = URLSessionConfiguration.ephemeral
            configuration.timeoutIntervalForRequest = 15
            configuration.timeoutIntervalForResource = 20
            self.session = URLSession(configuration: configuration)
        }
    }

    func claim(address: String) async throws(SignetFaucetError) -> SignetFaucetReceipt {
        let endpoint = baseURL.appendingPathComponent("claim")
        var request = URLRequest(url: endpoint)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.setValue("application/json", forHTTPHeaderField: "Accept")

        do {
            request.httpBody = try JSONEncoder().encode(ClaimRequest(address: address))
        } catch {
            throw .invalidAddress
        }

        let data: Data
        let response: URLResponse
        do {
            (data, response) = try await session.data(for: request)
        } catch {
            throw .unreachable
        }

        guard let http = response as? HTTPURLResponse else {
            throw .unreachable
        }

        if http.statusCode == 200 {
            do {
                return try JSONDecoder().decode(SignetFaucetReceipt.self, from: data)
            } catch {
                throw .unreachable
            }
        }

        let serverError = try? JSONDecoder().decode(ErrorResponse.self, from: data)
        switch http.statusCode {
        case 400:
            throw .invalidAddress
        case 429:
            let detail = serverError?.message?.trimmingCharacters(in: .whitespacesAndNewlines)
            let message = (detail?.isEmpty == false ? detail! : nil)
                ?? "You already requested Signet bitcoin recently. Try again later."
            throw .rateLimited(message)
        case 503:
            if serverError?.error == "empty" {
                throw .empty
            }
            if serverError?.error == "busy" {
                throw .busy
            }
            throw .unreachable
        default:
            throw .unreachable
        }
    }
}

private struct ClaimRequest: Encodable {
    let address: String
}

private struct ErrorResponse: Decodable {
    let error: String?
    let message: String?
}
