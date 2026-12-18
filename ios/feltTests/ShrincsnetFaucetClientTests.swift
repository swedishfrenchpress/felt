import CryptoKit
import Foundation
import XCTest
@testable import felt

final class ShrincsnetFaucetClientTests: XCTestCase {
    private final class StubURLProtocol: URLProtocol, @unchecked Sendable {
        nonisolated(unsafe) static var handler: ((URLRequest) throws -> (HTTPURLResponse, Data))?

        override class func canInit(with request: URLRequest) -> Bool { true }
        override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

        override func startLoading() {
            guard let handler = Self.handler else {
                client?.urlProtocol(self, didFailWithError: URLError(.badServerResponse))
                return
            }
            do {
                let (response, data) = try handler(request)
                client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
                client?.urlProtocol(self, didLoad: data)
                client?.urlProtocolDidFinishLoading(self)
            } catch {
                client?.urlProtocol(self, didFailWithError: error)
            }
        }

        override func stopLoading() {}
    }

    private func makeClient() -> ShrincsnetFaucetClient {
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [StubURLProtocol.self]
        return ShrincsnetFaucetClient(
            baseURL: URL(string: "https://faucet.shrincsnet.com")!,
            session: URLSession(configuration: config)
        )
    }

    override func tearDown() {
        StubURLProtocol.handler = nil
        super.tearDown()
    }

    private static func response(_ request: URLRequest, _ status: Int, _ json: String) -> (HTTPURLResponse, Data) {
        (HTTPURLResponse(url: request.url!, statusCode: status, httpVersion: nil, headerFields: nil)!, Data(json.utf8))
    }

    /// URLProtocol hands over a POST body as a stream.
    private static func body(of request: URLRequest) -> Data {
        if let data = request.httpBody { return data }
        guard let stream = request.httpBodyStream else { return Data() }
        stream.open()
        defer { stream.close() }
        var data = Data()
        var buffer = [UInt8](repeating: 0, count: 1024)
        while stream.hasBytesAvailable {
            let read = stream.read(&buffer, maxLength: buffer.count)
            guard read > 0 else { break }
            data.append(buffer, count: read)
        }
        return data
    }

    /// The work for a claim stops when the claim is given up: leaving Receive
    /// must not leave it running to its answer. 26 bits is tens of millions
    /// of hashes, far more than the moment this waits.
    func testTheWorkStopsWhenTheClaimIsGivenUp() async {
        StubURLProtocol.handler = { request in
            Self.response(request, 200, #"{"challenge":"felt-test-stop","bits":26}"#)
        }
        let client = makeClient()
        let started = ContinuousClock.now
        let claim = Task { try? await client.claim(address: "tb1zme") }
        try? await Task.sleep(for: .milliseconds(200))
        claim.cancel()
        let receipt = await claim.value
        XCTAssertNil(receipt)
        XCTAssertLessThan(ContinuousClock.now - started, .seconds(3))
    }

    /// The same nonces the faucet's own Python solver finds.
    func testSolveMatchesTheFaucetsReferenceSolver() {
        XCTAssertEqual(ShrincsnetFaucetClient.solve(challenge: "felt-test", bits: 12), "1070")
        XCTAssertEqual(ShrincsnetFaucetClient.solve(challenge: "felt-test", bits: 16), "54504")
        XCTAssertEqual(ShrincsnetFaucetClient.solve(challenge: "anything", bits: 0), "0")
    }

    func testLeadingZeroBits() {
        XCTAssertEqual(ShrincsnetFaucetClient.leadingZeroBits([0x00, 0x00, 0x80]), 16)
        XCTAssertEqual(ShrincsnetFaucetClient.leadingZeroBits([0x00, 0x0f]), 12)
        XCTAssertEqual(ShrincsnetFaucetClient.leadingZeroBits([0xff]), 0)
        XCTAssertEqual(ShrincsnetFaucetClient.leadingZeroBits([0x00, 0x00]), 16)
    }

    func testClaimSolvesTheChallengeAndSendsTheAddress() async throws {
        let address = "tb1qexampleaddress0000000000000000000000000"
        let challenge = "abc.1797354426.10.def"
        let txid = String(repeating: "a", count: 64)
        nonisolated(unsafe) var claimed: [String: Any] = [:]

        StubURLProtocol.handler = { request in
            switch request.url?.path {
            case "/api/challenge":
                XCTAssertEqual(request.httpMethod, "GET")
                return Self.response(request, 200, #"{"challenge": "\#(challenge)", "bits": 10}"#)
            case "/api/claim":
                XCTAssertEqual(request.httpMethod, "POST")
                claimed = try JSONSerialization.jsonObject(with: Self.body(of: request)) as? [String: Any] ?? [:]
                return Self.response(request, 200, #"{"txid": "\#(txid)"}"#)
            default:
                return Self.response(request, 404, "{}")
            }
        }

        let receipt = try await makeClient().claim(address: address)
        XCTAssertEqual(receipt, SignetFaucetReceipt(txid: txid, amountSats: 100_000, address: address))
        XCTAssertEqual(claimed["address"] as? String, address)
        XCTAssertEqual(claimed["challenge"] as? String, challenge)
        XCTAssertEqual((claimed["sats"] as? NSNumber)?.uint64Value, 100_000)
        let nonce = try XCTUnwrap(claimed["nonce"] as? String)
        let digest = SHA256.hash(data: Data("\(challenge):\(nonce)".utf8))
        XCTAssertGreaterThanOrEqual(ShrincsnetFaucetClient.leadingZeroBits(digest), 10)
    }

    /// A faucet asking for far more work than today is declined, not solved.
    func testTooMuchWorkIsDeclined() async {
        StubURLProtocol.handler = { request in
            XCTAssertEqual(request.url?.path, "/api/challenge", "Nothing is claimed")
            return Self.response(request, 200, #"{"challenge": "x", "bits": 40}"#)
        }
        do {
            _ = try await makeClient().claim(address: "tb1qexample")
            XCTFail("Expected unreachable")
        } catch {
            XCTAssertEqual(error, .unreachable)
        }
    }

    func testRefusalsSayWhatTheFaucetSaid() {
        XCTAssertEqual(
            ShrincsnetFaucetClient.error(status: 400, message: "enter a signet address"),
            .refused("Enter a signet address")
        )
        XCTAssertEqual(ShrincsnetFaucetClient.error(status: 400, message: nil), .invalidAddress)
        XCTAssertEqual(
            ShrincsnetFaucetClient.error(status: 429, message: "wait 12 minutes"),
            .rateLimited("Wait 12 minutes")
        )
        if case .rateLimited(let message) = ShrincsnetFaucetClient.error(status: 429, message: "") {
            XCTAssertFalse(message.isEmpty)
        } else {
            XCTFail("Expected a rate limit")
        }
        XCTAssertEqual(ShrincsnetFaucetClient.error(status: 503, message: nil), .empty)
        XCTAssertEqual(ShrincsnetFaucetClient.error(status: 500, message: "boom"), .unreachable)
    }
}
