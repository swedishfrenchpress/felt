import XCTest
@testable import VaultKit

/// Judged test 3: a VaultKit spend is accepted into a real node's mempool
/// under the default relay rules, and mined.
///
/// Needs felt's local regtest network (dev/regtest/regtest.sh up): Bitcoin
/// Core behind an Esplora server at http://localhost:3000, or the address in
/// VAULTKIT_ESPLORA. Skips when it is not running. The network is shared, so
/// each run funds its vaults once and mines a single block.
///
/// Level 80 takes about a minute of search on a laptop and runs only with
/// VAULTKIT_LEVEL80=1.
final class RegtestTests: XCTestCase {
    private var esplora: URL {
        URL(string: ProcessInfo.processInfo.environment["VAULTKIT_ESPLORA"] ?? "http://localhost:3000")!
    }

    private func get(_ path: String) async throws -> (status: Int, body: String) {
        var request = URLRequest(url: esplora.appendingPathComponent(path))
        request.timeoutInterval = 10
        let (data, response) = try await URLSession.shared.data(for: request)
        return ((response as? HTTPURLResponse)?.statusCode ?? 0, String(decoding: data, as: UTF8.self))
    }

    private func post(_ path: String, _ body: String) async throws -> (status: Int, body: String) {
        var request = URLRequest(url: esplora.appendingPathComponent(path))
        request.httpMethod = "POST"
        request.httpBody = Data(body.utf8)
        request.timeoutInterval = 30
        let (data, response) = try await URLSession.shared.data(for: request)
        return ((response as? HTTPURLResponse)?.statusCode ?? 0, String(decoding: data, as: UTF8.self))
    }

    private func requireNetwork() async throws -> URL {
        // The network is shared: a run that does not need it can leave it alone.
        guard ProcessInfo.processInfo.environment["VAULTKIT_NO_REGTEST"] != "1" else {
            throw XCTSkip("The regtest tests were switched off with VAULTKIT_NO_REGTEST=1.")
        }
        let script = try External.regtestScript()
        guard let tip = try? await get("blocks/tip/height"), tip.status == 200, Int(tip.body.trimmingCharacters(in: .whitespacesAndNewlines)) != nil else {
            throw XCTSkip("The regtest network is not running at \(esplora.absoluteString). Start it with dev/regtest/regtest.sh up.")
        }
        return script
    }

    /// Funds a fresh vault of this level from the node, spends it with
    /// VaultKit, and broadcasts the spend. Returns the spend.
    private func fundSpendAndBroadcast(level: VaultLevel, script: URL) async throws -> VaultSpend {
        var generator = SystemRandomNumberGenerator()
        let entropy = Data((0..<32).map { _ in UInt8.random(in: .min ... .max, using: &generator) })
        let vault = try Vault(entropy: entropy, level: level, network: .regtest)

        let funded = try External.run(script, ["fund", vault.address, "0.0005"])
        XCTAssertEqual(funded.status, 0, funded.error)
        let fundingId = funded.out.trimmingCharacters(in: .whitespacesAndNewlines)
        XCTAssertEqual(fundingId.count, 64, funded.out)

        // The server takes a few seconds to learn of a new transaction.
        var fundingHex: String?
        for _ in 0..<40 {
            if let answer = try? await get("tx/\(fundingId)/hex"), answer.status == 200 { fundingHex = answer.body.trimmingCharacters(in: .whitespacesAndNewlines); break }
            try await Task.sleep(nanoseconds: 1_000_000_000)
        }
        let fundingBytes = try XCTUnwrap([UInt8](hex: try XCTUnwrap(fundingHex, "the server never showed the funding transaction")))
        let funding = try VaultFunding(transaction: Data(fundingBytes), payingTo: vault)
        XCTAssertEqual(funding.txid, fundingId)
        XCTAssertEqual(funding.amount, 50_000)

        let started = Date()
        let spend = try await vault.spend(funding: funding, to: .address(testDestination), fee: 2_200)
        let seconds = Date().timeIntervalSince(started)

        let sent = try await post("tx", spend.rawTransactionHex)
        XCTAssertEqual(sent.status, 200, "the node refused the spend: \(sent.body)")
        XCTAssertEqual(sent.body.trimmingCharacters(in: .whitespacesAndNewlines), spend.txid)

        print(String(format: "REGTEST level %d: txid %@, try %llu (2^%.2f, expected 2^%.2f), %.2f s of search, %d vB, %d bytes, mempool accepted",
                     level.rawValue, spend.txid, spend.tries, log2(Double(spend.tries)), log2(level.expectedTries), seconds, spend.virtualSize, spend.rawTransaction.count))
        return spend
    }

    private func mineAndCheckConfirmed(_ spends: [VaultSpend], script: URL) async throws {
        let mined = try External.run(script, ["mine", "1"])
        XCTAssertEqual(mined.status, 0, mined.error)
        for spend in spends {
            var confirmed = false
            for _ in 0..<30 where !confirmed {
                if let answer = try? await get("tx/\(spend.txid)/status"), answer.status == 200, answer.body.contains("\"confirmed\":true") { confirmed = true; break }
                try await Task.sleep(nanoseconds: 1_000_000_000)
            }
            XCTAssertTrue(confirmed, "the spend \(spend.txid) was not mined")
            print("REGTEST mined: \(spend.txid)")
        }
    }

    func testLevels64And72AreRelayedAndMined() async throws {
        let script = try await requireNetwork()
        var spends: [VaultSpend] = []
        for level in [VaultLevel.level64, .level72] {
            spends.append(try await fundSpendAndBroadcast(level: level, script: script))
        }
        try await mineAndCheckConfirmed(spends, script: script)
    }

    func testLevel80IsRelayedAndMined() async throws {
        guard ProcessInfo.processInfo.environment["VAULTKIT_LEVEL80"] == "1" else {
            throw XCTSkip("Level 80 searches for about a minute. Run it with VAULTKIT_LEVEL80=1.")
        }
        let script = try await requireNetwork()
        let spend = try await fundSpendAndBroadcast(level: .level80, script: script)
        try await mineAndCheckConfirmed([spend], script: script)
    }
}
