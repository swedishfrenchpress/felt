import Darwin
import XCTest
@testable import felt

/// End-to-end Kyoto compact block filter tests against a local regtest
/// `bitcoind` (`dev/regtest/docker-compose.yml` with `-blockfilterindex=1
/// -peerblockfilters=1` on `127.0.0.1:18444` and RPC on `127.0.0.1:18443`).
///
/// Automatically skipped when no local regtest node is listening.
final class KyotoRegtestTests: XCTestCase {
    private static let peer = PeerAddress(host: "127.0.0.1", port: 18444)
    private static let walletName = "felt_test"
    private static let rpcBaseURL = URL(string: "http://127.0.0.1:18443")!
    private static let rpcWalletURL = URL(string: "http://127.0.0.1:18443/wallet/\(walletName)")!
    private static let rpcAuth = "Basic " + Data("felt:felt".utf8).base64EncodedString()

    private var directory: URL?
    private var storeURL: URL {
        (directory ?? FileManager.default.temporaryDirectory).appendingPathComponent("wallet-regtest.sqlite")
    }

    override func setUpWithError() throws {
        try XCTSkipUnless(
            Self.isPortOpen(host: "127.0.0.1", port: 18444),
            "Local regtest bitcoind (127.0.0.1:18444) not running — skipping Kyoto regtest suite"
        )
        directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("felt-kyoto-regtest-\(UUID().uuidString)", isDirectory: true)
    }

    override func tearDownWithError() throws {
        if let directory {
            try? FileManager.default.removeItem(at: directory)
        }
    }

    func testReceiveIsInvisibleUntilMinedThenConfirmedAndBroadcastHitsMempool() async throws {
        try await ensureFundedRegtestWallet()

        let engine = WalletEngine()
        let mnemonic = await engine.generateMnemonic()
        _ = try await engine.open(
            mnemonic: mnemonic,
            network: .regtest,
            storage: .sqlite(storeURL),
            serverURL: "http://127.0.0.1:3000",
            backend: .peers(Self.peer)
        )

        do {
            let receive = try await engine.receiveAddress()
            _ = try await engine.catchUp(needsFullScan: true, bornAt: nil, lastTipAt: nil, timeoutSeconds: 15)

            // Send 0.01 BTC to the wallet's address WITHOUT mining a block.
            let fundTxid = try await rpcString(method: "sendtoaddress", params: [receive.address, 0.01])
            XCTAssertEqual(fundTxid.count, 64)

            // BIP-157/158 does not index unconfirmed mempool transactions.
            try await Task.sleep(for: .seconds(1))
            let beforeMine = try await engine.snapshot()
            XCTAssertTrue(beforeMine.transactions.isEmpty)

            // Mine 1 block -> Kyoto detects the filter hit and confirms the payment.
            try await mine(blocks: 1)
            try await waitUntil(timeout: 20) {
                (try? await engine.snapshot().balance) == 1_000_000
            }

            // Ensure steady sync is connected after any partial-scan handover.
            _ = try await engine.catchUp(needsFullScan: false, bornAt: nil, lastTipAt: nil, timeoutSeconds: 10)

            // Build, sign, and broadcast a spend via Kyoto P2P.
            let destination = try await rpcString(method: "getnewaddress", params: [])
            let prepared = await engine.prepare(
                address: destination,
                amount: .exact(50_000),
                rates: FeeRates(fast: 5, normal: 2, slow: 1)
            )
            let send = try XCTUnwrap(prepared[.normal]?.get())
            let outcome = try await engine.broadcast(id: send.id)
            XCTAssertEqual(outcome, .sent(txid: send.txid))

            // Verify the transaction reached bitcoind's mempool, then confirm it.
            try await waitUntil(timeout: 10) {
                (try? await self.rpcMempoolContains(txid: send.txid)) == true
            }
            try await mine(blocks: 1)
            try await waitUntil(timeout: 20) {
                let txs = (try? await engine.snapshot().transactions) ?? []
                return txs.first(where: { $0.id == send.txid })?.status == .completed
            }

            await engine.close()
        } catch {
            await engine.close()
            throw error
        }
    }

    func testTenOpenCloseCyclesLeaveZeroZombieNodes() async throws {
        let engine = WalletEngine()
        for cycle in 0..<10 {
            _ = try await engine.open(
                mnemonic: TestWallet.mnemonic,
                network: .regtest,
                storage: .inMemory,
                serverURL: "http://127.0.0.1:3000",
                backend: .peers(Self.peer)
            )
            _ = try await engine.catchUp(needsFullScan: false, bornAt: nil, lastTipAt: nil, timeoutSeconds: 10)
            let start = Date()
            await engine.close()
            XCTAssertLessThan(
                Date().timeIntervalSince(start), 2.0,
                "Cycle \(cycle) close() must not block on Kyoto teardown"
            )
            try await waitUntil(timeout: 3) {
                await engine.runningPeerLinkCountForTesting() == 0
            }
        }
        let remaining = await engine.runningPeerLinkCountForTesting()
        XCTAssertEqual(remaining, 0, "Expected zero running Kyoto nodes after 10 cycles")
    }

    // MARK: - Regtest RPC helpers

    private func ensureFundedRegtestWallet() async throws {
        if (try? await rpcRaw(url: Self.rpcBaseURL, method: "loadwallet", params: [Self.walletName])) == nil {
            _ = try? await rpcRaw(url: Self.rpcBaseURL, method: "createwallet", params: [Self.walletName])
        }
        let balance = try await rpcDouble(method: "getbalance", params: [])
        if balance < 1.0 {
            try await mine(blocks: 101)
        }
    }

    private func mine(blocks: Int) async throws {
        let addr = try await rpcString(method: "getnewaddress", params: [])
        _ = try await rpcRaw(url: Self.rpcWalletURL, method: "generatetoaddress", params: [blocks, addr])
    }

    private func rpcMempoolContains(txid: String) async throws -> Bool {
        let obj = try await rpcRaw(url: Self.rpcBaseURL, method: "getrawmempool", params: [])
        return (obj as? [String])?.contains(txid) ?? false
    }

    private func rpcString(method: String, params: [Any]) async throws -> String {
        guard let value = try await rpcRaw(url: Self.rpcWalletURL, method: method, params: params) as? String else {
            throw NSError(domain: "RegtestRPC", code: 1)
        }
        return value
    }

    private func rpcDouble(method: String, params: [Any]) async throws -> Double {
        guard let value = try await rpcRaw(url: Self.rpcWalletURL, method: method, params: params) as? Double else {
            throw NSError(domain: "RegtestRPC", code: 2)
        }
        return value
    }

    private func rpcRaw(url: URL, method: String, params: [Any]) async throws -> Any {
        var request = URLRequest(url: url, timeoutInterval: 10)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.setValue(Self.rpcAuth, forHTTPHeaderField: "Authorization")
        request.httpBody = try JSONSerialization.data(withJSONObject: [
            "jsonrpc": "1.0",
            "id": "felt",
            "method": method,
            "params": params,
        ])
        let (data, _) = try await URLSession.shared.data(for: request)
        guard let json = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw NSError(domain: "RegtestRPC", code: 3)
        }
        if let error = json["error"], !(error is NSNull) {
            throw NSError(domain: "RegtestRPC", code: 4, userInfo: ["error": error])
        }
        guard let result = json["result"], !(result is NSNull) else {
            throw NSError(domain: "RegtestRPC", code: 5)
        }
        return result
    }

    private func waitUntil(timeout: TimeInterval, condition: () async -> Bool) async throws {
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            if await condition() { return }
            try await Task.sleep(for: .milliseconds(250))
        }
        throw NSError(domain: "KyotoRegtestTests", code: 10, userInfo: [
            NSLocalizedDescriptionKey: "Timed out waiting for regtest condition",
        ])
    }

    private static func isPortOpen(host: String, port: UInt16) -> Bool {
        let fd = socket(AF_INET, SOCK_STREAM, 0)
        guard fd >= 0 else { return false }
        defer { close(fd) }
        var addr = sockaddr_in()
        addr.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
        addr.sin_family = sa_family_t(AF_INET)
        addr.sin_port = port.bigEndian
        addr.sin_addr.s_addr = inet_addr(host)
        return withUnsafePointer(to: &addr) {
            $0.withMemoryRebound(to: sockaddr.self, capacity: 1) {
                connect(fd, $0, socklen_t(MemoryLayout<sockaddr_in>.size)) == 0
            }
        }
    }
}
