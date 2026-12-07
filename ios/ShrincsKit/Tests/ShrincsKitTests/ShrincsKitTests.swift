import XCTest
@testable import ShrincsKit

final class ShrincsKitTests: XCTestCase {
    func testDeriveVaultInfoDeterministic() throws {
        let seed = ShrincsEngine.deriveSeed(from: Data("felt-test-seed".utf8))
        XCTAssertEqual(seed.count, 48)
        let info1 = try ShrincsEngine.vaultInfo(seed: seed, network: .testnet)
        let info2 = try ShrincsEngine.vaultInfo(seed: seed, network: .testnet)
        XCTAssertEqual(info1, info2)
        XCTAssertTrue(info1.address.hasPrefix("tex1p"), "Unexpected address: \(info1.address)")
        XCTAssertTrue(info1.stagingAddress.hasPrefix("tlq1q"), "Unexpected staging: \(info1.stagingAddress)")
        XCTAssertTrue(info1.stagingUnconfidentialAddress.hasPrefix("tex1q"))
        XCTAssertEqual(info1.cmr.count, 64)
    }

    func testLiveLiquidTestnetConfidentialRoundTrip() async throws {
        guard ProcessInfo.processInfo.environment["SHRINCS_LIVE_TESTNET"] == "1" else { return }
        let entropy = Data("felt-live-ct-roundtrip-\(Int(Date().timeIntervalSince1970))".utf8)
        let seed = ShrincsEngine.deriveSeed(from: entropy)
        let info = try ShrincsEngine.vaultInfo(seed: seed, network: .testnet)
        print("LIVE TEST staging=\(info.stagingAddress) vault=\(info.address)")

        // 1) Request real confidential tL-BTC from faucet to tlq1q...
        let faucetURL = URL(string: "https://liquidtestnet.com/faucet?address=\(info.stagingAddress)&action=lbtc")!
        let (faucetData, _) = try await URLSession.shared.data(from: faucetURL)
        print("FAUCET:", String(data: faucetData, encoding: .utf8)?.prefix(120) ?? "")

        // 2) Poll Esplora for the confidential UTXO at stagingUnconfidentialAddress
        struct UTXO: Decodable { let txid: String; let vout: UInt32 }
        var found: UTXO?
        let utxoURL = LiquidNetwork.testnet.esploraBaseURL
            .appendingPathComponent("address/\(info.stagingUnconfidentialAddress)/utxo")
        for _ in 0..<15 {
            try await Task.sleep(for: .seconds(2))
            let (d, _) = try await URLSession.shared.data(from: utxoURL)
            if let list = try? JSONDecoder().decode([UTXO].self, from: d), let first = list.first {
                found = first
                break
            }
        }
        let stagingUTXO = try XCTUnwrap(found, "Faucet UTXO did not arrive at \(info.stagingAddress)")
        print("STAGING UTXO:", stagingUTXO.txid, "vout:", stagingUTXO.vout)

        // 3) Fetch funding tx hex & sweep confidential staging -> explicit tex1p... vault
        let hexURL = LiquidNetwork.testnet.esploraBaseURL.appendingPathComponent("tx/\(stagingUTXO.txid)/hex")
        let (hexData, _) = try await URLSession.shared.data(from: hexURL)
        let fundingHex = String(data: hexData, encoding: .utf8)!.trimmingCharacters(in: .whitespacesAndNewlines)

        let sweep = try ShrincsEngine.sweepStaging(
            seed: seed,
            fundingTxHex: fundingHex,
            vout: stagingUTXO.vout,
            feeSats: 500,
            network: .testnet
        )
        print("SWEEP TXID:", sweep.txid, "in:", sweep.amountIn, "out:", sweep.amountOut, "vsize:", sweep.vsize)

        let unblinded = try ShrincsEngine.unblindOutput(
            seed: seed,
            txHex: sweep.rawHex,
            vout: 0,
            network: .testnet
        )
        XCTAssertTrue(unblinded.isLBTC)
        XCTAssertTrue(unblinded.confidential)
        XCTAssertEqual(unblinded.value, sweep.amountOut)

        func broadcast(_ rawHex: String) async throws -> String {
            var req = URLRequest(url: LiquidNetwork.testnet.esploraBaseURL.appendingPathComponent("tx"))
            req.httpMethod = "POST"
            req.httpBody = Data(rawHex.utf8)
            let (d, resp) = try await URLSession.shared.data(for: req)
            let body = String(data: d, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
            XCTAssertTrue((200..<300).contains(code), "Broadcast failed (\(code)): \(body)")
            return body
        }

        let sweepBroadcast = try await broadcast(sweep.rawHex)
        print("SWEEP BROADCAST OK:", sweepBroadcast)

        // 4) Immediately spend the unconfirmed explicit vault output -> confidential tlq1q... return!
        let returnAddr = "tlq1qq2tmze58e74rl0tw9cx23j47zxk0ddas95gdy0j2wzkcuejxwj8yypv93ju8yay2s3r4y6fwpuw0l322965qvse6u6zdd5mf5"
        let spend = try ShrincsEngine.spend(
            seed: seed,
            leafIndex: 1,
            fundingTxHex: sweep.rawHex,
            vout: 0,
            destinationAddress: returnAddr,
            feeSats: 2_000,
            network: .testnet
        )
        let spendBroadcast = try await broadcast(spend.rawHex)
        print("BLINDED SHRINCS SPEND BROADCAST OK:", spendBroadcast, "vsize:", spend.vsize)
    }
}
