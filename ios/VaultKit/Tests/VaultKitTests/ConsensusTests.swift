import XCTest
@testable import VaultKit

/// Judged test 2: a vault made by VaultKit from entropy and spent by VaultKit
/// is accepted by Bitcoin Core's consensus library, and refused when it pays
/// one satoshi less. Skips when the verifier of the PQSB tools is not built.
final class ConsensusTests: XCTestCase {
    func testBitcoinCoreAcceptsOurSpendsAndRefusesOneSatoshiLess() async throws {
        _ = try External.verifier()
        for (level, seed) in [(VaultLevel.level64, UInt8(21)), (.level64, 22), (.level72, 23)] {
            let test = try SpendTests.makeCase(level: level, seed: seed)
            let spend = try await test.vault.spend(funding: test.funding, to: .address(testDestination), fee: 2_200)
            let raw = Array(spend.rawTransaction)
            let script = Array(test.vault.scriptPubKey)

            XCTAssertTrue(try External.consensusAccepts(spend: raw, fundingScript: script, amount: 50_000), "level \(level.rawValue)")
            XCTAssertFalse(try External.consensusAccepts(spend: try payingLess(raw), fundingScript: script, amount: 50_000), "one satoshi less")
            XCTAssertFalse(try External.consensusAccepts(spend: raw, fundingScript: script, amount: 50_001), "another amount in the vault")
        }
    }

    /// The same through felt's own reader, which parses both transactions
    /// itself, checks where the spend pays, and runs the consensus library on
    /// the spend and on the spend changed by one satoshi.
    func testFeltsReaderPassesOurSpend() async throws {
        let reader = try External.spendReader()
        _ = try External.verifier()
        let test = try SpendTests.makeCase(level: .level72, seed: 24)
        let spend = try await test.vault.spend(funding: test.funding, to: .address(testDestination), fee: 2_200)

        try External.withScratchFolder { folder in
            let fundingFile = folder.appendingPathComponent("FUND.hex")
            let spendFile = folder.appendingPathComponent("SPEND.hex")
            try test.fundingTransaction.hex.write(to: fundingFile, atomically: true, encoding: .utf8)
            try spend.rawTransactionHex.write(to: spendFile, atomically: true, encoding: .utf8)

            let output = try External.run(External.env, ["python3", reader.path, fundingFile.path, spendFile.path,
                                                         "--expect", testDestination, "--network", "regtest"])
            XCTAssertEqual(output.status, 0, output.out + output.error)
            XCTAssertTrue(output.out.contains("Every check passed"), output.out)
            XCTAssertTrue(output.out.contains("Bitcoin Core's consensus code accepts it"), output.out)
            XCTAssertTrue(output.out.contains("Changed to pay 1 sat less, the same unlocking data is refused"), output.out)
            XCTAssertTrue(output.out.contains(spend.txid), output.out)
            XCTAssertFalse(output.out.contains("NO "), output.out)

            // The reader refuses it when told to expect another address.
            let other = try External.run(External.env, ["python3", reader.path, fundingFile.path, spendFile.path,
                                                        "--expect", "bcrt1qrp33g0q5c5txsp9arysrx4k6zdkfs4nce4xj0gdcccefvpysxf3qzf4jry", "--network", "regtest"])
            XCTAssertNotEqual(other.status, 0)
        }
    }
}
