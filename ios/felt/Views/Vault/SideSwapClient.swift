import Foundation

/// Minimal zero-dependency SideSwap Mainnet JSON-RPC WebSocket client
/// (`wss://api.sideswap.io/json-rpc-ws`) for seamless background BTC ↔ L-BTC
/// peg-in and peg-out swaps feeding the Liquid SHRINCS Simplicity vault.
enum SideSwapClient {
    static let mainnetURL = URL(string: "wss://api.sideswap.io/json-rpc-ws")!

    struct ServerStatus: Equatable, Sendable {
        let minPegInAmount: UInt64
        let minPegOutAmount: UInt64
        let serverFeePercentPegIn: Double
        let serverFeePercentPegOut: Double
        let elementsFeeRate: Double
    }

    struct PegOrder: Codable, Equatable, Sendable {
        let orderId: String
        let pegAddress: String
        let receiveAddress: String
        let isPegIn: Bool
        let createdAt: Date
        var spendTxid: String?
        var expectedAmountSats: UInt64?
    }

    struct PegTxStatus: Equatable, Sendable {
        let txHash: String
        let amount: UInt64
        let payout: UInt64?
        let payoutTxid: String?
        let txState: String
        let txStateCode: Int
        let detectedConfs: Int?
        let totalConfs: Int?
    }

    struct PegStatus: Equatable, Sendable {
        let orderId: String
        let isPegIn: Bool
        let address: String
        let receiveAddress: String
        let list: [PegTxStatus]
    }

    enum ClientError: LocalizedError {
        case serverError(String)
        case invalidResponse
        case timedOut

        var errorDescription: String? {
            switch self {
            case .serverError(let msg): "SideSwap: \(msg)"
            case .invalidResponse: "Unexpected response from SideSwap."
            case .timedOut: "SideSwap request timed out. Please try again."
            }
        }
    }

    // MARK: - Public RPC methods

    static func serverStatus() async throws -> ServerStatus {
        struct Wire: Decodable {
            let min_peg_in_amount: UInt64
            let min_peg_out_amount: UInt64
            let server_fee_percent_peg_in: Double
            let server_fee_percent_peg_out: Double
            let elements_fee_rate: Double
        }
        let wire: Wire = try await rpc(method: "server_status", params: NullParams())
        return ServerStatus(
            minPegInAmount: wire.min_peg_in_amount,
            minPegOutAmount: wire.min_peg_out_amount,
            serverFeePercentPegIn: wire.server_fee_percent_peg_in,
            serverFeePercentPegOut: wire.server_fee_percent_peg_out,
            elementsFeeRate: wire.elements_fee_rate
        )
    }

    /// Create a BTC → L-BTC peg-in order delivering explicit L-BTC to our
    /// Liquid Mainnet SHRINCS Simplicity (`ex1p...`) vault address.
    static func createPegIn(liquidReceiveAddress: String) async throws -> PegOrder {
        struct Params: Encodable {
            let peg_in = true
            let recv_addr: String
        }
        struct Wire: Decodable {
            let order_id: String
            let peg_addr: String
            let created_at: Int64?
        }
        let wire: Wire = try await rpc(method: "peg", params: Params(recv_addr: liquidReceiveAddress))
        let created = wire.created_at.map { Date(timeIntervalSince1970: TimeInterval($0) / 1000.0) } ?? Date()
        return PegOrder(
            orderId: wire.order_id,
            pegAddress: wire.peg_addr,
            receiveAddress: liquidReceiveAddress,
            isPegIn: true,
            createdAt: created,
            spendTxid: nil,
            expectedAmountSats: nil
        )
    }

    /// Create an L-BTC → BTC peg-out order delivering real Bitcoin Mainnet directly
    /// back to our wallet's fresh `bc1q...` receive address.
    static func createPegOut(bitcoinReceiveAddress: String, blocks: Int = 2) async throws -> PegOrder {
        struct Params: Encodable {
            let peg_in = false
            let recv_addr: String
            let blocks: Int
        }
        struct Wire: Decodable {
            let order_id: String
            let peg_addr: String
            let created_at: Int64?
        }
        let wire: Wire = try await rpc(
            method: "peg",
            params: Params(recv_addr: bitcoinReceiveAddress, blocks: blocks)
        )
        let created = wire.created_at.map { Date(timeIntervalSince1970: TimeInterval($0) / 1000.0) } ?? Date()
        return PegOrder(
            orderId: wire.order_id,
            pegAddress: wire.peg_addr,
            receiveAddress: bitcoinReceiveAddress,
            isPegIn: false,
            createdAt: created,
            spendTxid: nil,
            expectedAmountSats: nil
        )
    }

    static func pegStatus(orderId: String, isPegIn: Bool) async throws -> PegStatus {
        struct Params: Encodable {
            let peg_in: Bool
            let order_id: String
        }
        struct WireTx: Decodable {
            let tx_hash: String
            let amount: UInt64
            let payout: UInt64?
            let payout_txid: String?
            let tx_state: String
            let tx_state_code: Int
            let detected_confs: Int?
            let total_confs: Int?
        }
        struct Wire: Decodable {
            let order_id: String
            let peg_in: Bool
            let addr: String
            let addr_recv: String
            let list: [WireTx]
        }
        let wire: Wire = try await rpc(
            method: "peg_status",
            params: Params(peg_in: isPegIn, order_id: orderId)
        )
        return PegStatus(
            orderId: wire.order_id,
            isPegIn: wire.peg_in,
            address: wire.addr,
            receiveAddress: wire.addr_recv,
            list: wire.list.map {
                PegTxStatus(
                    txHash: $0.tx_hash,
                    amount: $0.amount,
                    payout: $0.payout,
                    payoutTxid: $0.payout_txid,
                    txState: $0.tx_state,
                    txStateCode: $0.tx_state_code,
                    detectedConfs: $0.detected_confs,
                    totalConfs: $0.total_confs
                )
            }
        )
    }

    // MARK: - Transport

    private struct NullParams: Encodable {
        func encode(to encoder: Encoder) throws {
            var container = encoder.singleValueContainer()
            try container.encodeNil()
        }
    }

    private struct RPCRequest<P: Encodable>: Encodable {
        let id: Int
        let method: String
        let params: P
    }

    private struct RPCErrorBody: Decodable {
        let code: Int?
        let message: String
    }

    private struct RPCEnvelope<R: Decodable>: Decodable {
        let id: Int?
        let result: R?
        let error: RPCErrorBody?
    }

    private static func rpc<P: Encodable, R: Decodable>(
        method: String,
        params: P,
        timeoutSeconds: Double = 15
    ) async throws -> R {
        let requestID = 1
        let payload = try JSONEncoder().encode(RPCRequest(id: requestID, method: method, params: params))
        guard let text = String(data: payload, encoding: .utf8) else {
            throw ClientError.invalidResponse
        }

        let session = URLSession(configuration: .ephemeral)
        let task = session.webSocketTask(with: mainnetURL)
        task.resume()
        defer {
            task.cancel(with: .goingAway, reason: nil)
            session.invalidateAndCancel()
        }

        return try await withThrowingTaskGroup(of: R.self) { group in
            group.addTask {
                try await task.send(.string(text))
                while !Task.isCancelled {
                    let message = try await task.receive()
                    let data: Data
                    switch message {
                    case .string(let str):
                        data = Data(str.utf8)
                    case .data(let raw):
                        data = raw
                    @unknown default:
                        continue
                    }
                    let envelope = try JSONDecoder().decode(RPCEnvelope<R>.self, from: data)
                    guard envelope.id == requestID else { continue }
                    if let err = envelope.error {
                        throw ClientError.serverError(err.message)
                    }
                    if let result = envelope.result {
                        return result
                    }
                    throw ClientError.invalidResponse
                }
                throw CancellationError()
            }

            group.addTask {
                try await Task.sleep(for: .seconds(timeoutSeconds))
                throw ClientError.timedOut
            }

            let first = try await group.next()!
            group.cancelAll()
            return first
        }
    }
}
