import Foundation
import XCTest
@testable import felt

final class SignetFaucetClientTests: XCTestCase {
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

    private func makeClient() -> SignetFaucetClient {
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [StubURLProtocol.self]
        return SignetFaucetClient(
            baseURL: URL(string: "https://faucet.feltwallet.com")!,
            session: URLSession(configuration: config)
        )
    }

    override func tearDown() {
        StubURLProtocol.handler = nil
        super.tearDown()
    }

    func testClaimSendsAddressAndDecodesReceipt() async throws {
        let address = "tb1q6rz28mcfaxtmd6v789l9rrlrusdprr9pqcpvkl"
        let expectedTxid = String(repeating: "a", count: 64)

        StubURLProtocol.handler = { request in
            XCTAssertEqual(request.httpMethod, "POST")
            XCTAssertEqual(request.url?.absoluteString, "https://faucet.feltwallet.com/claim")
            XCTAssertEqual(request.value(forHTTPHeaderField: "Content-Type"), "application/json")

            let bodyData = request.httpBody ?? request.httpBodyStream.map { stream in
                stream.open()
                defer { stream.close() }
                var data = Data()
                let bufferSize = 1024
                let buffer = UnsafeMutablePointer<UInt8>.allocate(capacity: bufferSize)
                defer { buffer.deallocate() }
                while stream.hasBytesAvailable {
                    let read = stream.read(buffer, maxLength: bufferSize)
                    if read > 0 { data.append(buffer, count: read) } else { break }
                }
                return data
            }
            let json = try JSONSerialization.jsonObject(with: try XCTUnwrap(bodyData)) as? [String: String]
            XCTAssertEqual(json?["address"], address)

            let response = HTTPURLResponse(
                url: request.url!,
                statusCode: 200,
                httpVersion: nil,
                headerFields: ["Content-Type": "application/json"]
            )!
            let payload = #"{"txid":"\#(expectedTxid)","amountSats":35000,"address":"\#(address)"}"#
            return (response, Data(payload.utf8))
        }

        let receipt = try await makeClient().claim(address: address)
        XCTAssertEqual(receipt, SignetFaucetReceipt(txid: expectedTxid, amountSats: 35_000, address: address))
    }

    func testClaimMapsRateLimitError() async {
        StubURLProtocol.handler = { request in
            let response = HTTPURLResponse(
                url: request.url!,
                statusCode: 429,
                httpVersion: nil,
                headerFields: nil
            )!
            let payload = #"{"error":"rate_limited","message":"Try again tomorrow."}"#
            return (response, Data(payload.utf8))
        }

        do {
            _ = try await makeClient().claim(address: "tb1q6rz28mcfaxtmd6v789l9rrlrusdprr9pqcpvkl")
            XCTFail("Expected rateLimited error")
        } catch {
            XCTAssertEqual(error, .rateLimited("Try again tomorrow."))
        }
    }

    func testClaimMapsEmptyAndBusyErrors() async {
        StubURLProtocol.handler = { request in
            let response = HTTPURLResponse(url: request.url!, statusCode: 503, httpVersion: nil, headerFields: nil)!
            return (response, Data(#"{"error":"empty"}"#.utf8))
        }
        do {
            _ = try await makeClient().claim(address: "tb1q6rz28mcfaxtmd6v789l9rrlrusdprr9pqcpvkl")
            XCTFail("Expected empty error")
        } catch {
            XCTAssertEqual(error, .empty)
        }

        StubURLProtocol.handler = { request in
            let response = HTTPURLResponse(url: request.url!, statusCode: 503, httpVersion: nil, headerFields: nil)!
            return (response, Data(#"{"error":"busy"}"#.utf8))
        }
        do {
            _ = try await makeClient().claim(address: "tb1q6rz28mcfaxtmd6v789l9rrlrusdprr9pqcpvkl")
            XCTFail("Expected busy error")
        } catch {
            XCTAssertEqual(error, .busy)
        }
    }

    func testClaimMapsNetworkFailureToUnreachable() async {
        StubURLProtocol.handler = { _ in
            throw URLError(.notConnectedToInternet)
        }

        do {
            _ = try await makeClient().claim(address: "tb1q6rz28mcfaxtmd6v789l9rrlrusdprr9pqcpvkl")
            XCTFail("Expected unreachable error")
        } catch {
            XCTAssertEqual(error, .unreachable)
        }
    }
}
