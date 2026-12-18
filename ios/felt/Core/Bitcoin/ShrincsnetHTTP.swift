import Foundation

/// How felt asks SHRINCSnet's own services (its MCP server and its faucet),
/// which are run by the network's operators and not by felt. As the wallet's
/// other requests: nothing is cached, no cookie is kept or sent, and an
/// answer past a set size is refused rather than read into memory.
enum ShrincsnetHTTP {
    /// The largest answer taken. The answers are a few kilobytes of JSON.
    static let maximumResponseBytes = 2 * 1024 * 1024

    static func session(requestTimeout: TimeInterval, resourceTimeout: TimeInterval) -> URLSession {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.urlCache = nil
        configuration.httpCookieStorage = nil
        configuration.httpShouldSetCookies = false
        configuration.timeoutIntervalForRequest = requestTimeout
        configuration.timeoutIntervalForResource = resourceTimeout
        return URLSession(configuration: configuration)
    }

    /// The answer's body and status.
    static func data(for request: URLRequest, session: URLSession) async throws -> (Data, Int) {
        var request = request
        request.cachePolicy = .reloadIgnoringLocalCacheData
        let (bytes, response) = try await session.bytes(for: request)
        guard let http = response as? HTTPURLResponse else { throw URLError(.badServerResponse) }
        guard response.expectedContentLength <= Int64(maximumResponseBytes) else {
            throw URLError(.dataLengthExceedsMaximum)
        }
        var data = Data()
        if response.expectedContentLength > 0 { data.reserveCapacity(Int(response.expectedContentLength)) }
        for try await byte in bytes {
            data.append(byte)
            if data.count > maximumResponseBytes { throw URLError(.dataLengthExceedsMaximum) }
        }
        return (data, http.statusCode)
    }

    /// The JSON of an MCP server's answer. The server may send it plain, or
    /// as a server-sent event (lines starting `data:`), which the request
    /// must say it accepts; the last event's data is then the answer.
    static func json(fromMCP data: Data) -> Data {
        guard let text = String(data: data, encoding: .utf8) else { return data }
        if text.drop(while: \.isWhitespace).hasPrefix("{") { return data }
        var events: [[Substring]] = [[]]
        for line in text.split(omittingEmptySubsequences: false, whereSeparator: \.isNewline) {
            if line.isEmpty {
                if events.last?.isEmpty == false { events.append([]) }
            } else if line.hasPrefix("data:") {
                events[events.count - 1].append(line.dropFirst(5).drop(while: { $0 == " " }))
            }
        }
        guard let last = events.last(where: { !$0.isEmpty }) else { return data }
        return Data(last.joined(separator: "\n").utf8)
    }
}
