import XCTest
@testable import VaultKit

/// Tests against Espresso's tools themselves, used from the outside. They skip
/// when the tools are not installed (PQSB_HOME, default ~/Documents/GitHub/PQSB).
final class EspressoToolTests: XCTestCase {
    /// Judged test 1, live: fresh lock files from their tool at each level;
    /// VaultKit given the same secrets builds the identical script and address.
    func testSameBytesAsFreshLocksFromTheirTool() throws {
        let tools = try External.pqsbTools()
        try External.withScratchFolder { folder in
            for level in VaultLevel.allCases {
                for network in ["regtest", "main", "signet"] {
                    let file = folder.appendingPathComponent("lock-\(level.rawValue)-\(network).json")
                    let made = try External.run(External.env, ["python3", "-m", "qsb2", "p2wsh", "new", file.path, "--network", network, "--level", "\(level.rawValue)"], in: tools)
                    XCTAssertEqual(made.status, 0, made.error)

                    let data = try Data(contentsOf: file)
                    let object = try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
                    let vault = try Vault(lockFile: data)
                    XCTAssertEqual(vault.script.hex, object["script"] as? String, "level \(level.rawValue) on \(network): script")
                    XCTAssertEqual(vault.level, level)
                    // Their tool prints the address to fund.
                    XCTAssertTrue(made.out.contains(vault.address), "level \(level.rawValue) on \(network): \(vault.address) is not in: \(made.out)")
                }
            }
        }
    }

    /// Judged test 4, the way out: a vault made by VaultKit from entropy is
    /// exported in their lock-file format, spent by their `p2wsh spend`, and
    /// the result is accepted by Bitcoin Core's consensus library.
    func testTheirToolSpendsAVaultKitVault() throws {
        let tools = try External.pqsbTools()
        _ = try External.verifier()
        for (level, seed) in [(VaultLevel.level64, UInt8(31)), (.level72, 32)] {
            let test = try SpendTests.makeCase(level: level, seed: seed)
            try External.withScratchFolder { folder in
                let lockFile = folder.appendingPathComponent("LOCK.json")
                let fundingFile = folder.appendingPathComponent("FUND.hex")
                try test.vault.exportLockFile().write(to: lockFile)
                try test.fundingTransaction.hex.write(to: fundingFile, atomically: true, encoding: .utf8)

                let spent = try External.run(External.env, [
                    "python3", "-m", "qsb2", "p2wsh", "spend", lockFile.path,
                    "--outpoint", "\(test.funding.txid):\(test.funding.vout)", "--amount", "\(test.funding.amount)",
                    "--to", testDestination, "--fee", "2200", "--funding", fundingFile.path,
                ], in: tools)
                XCTAssertEqual(spent.status, 0, spent.out + spent.error)

                let text = try String(contentsOf: folder.appendingPathComponent("LOCK.spend.hex"), encoding: .utf8)
                let raw = try XCTUnwrap([UInt8](hex: text.filter { !$0.isWhitespace }))
                let script = Array(test.vault.scriptPubKey)
                XCTAssertTrue(try External.consensusAccepts(spend: raw, fundingScript: script, amount: test.funding.amount), "level \(level.rawValue)")
                XCTAssertFalse(try External.consensusAccepts(spend: try payingLess(raw), fundingScript: script, amount: test.funding.amount))

                // VaultKit's own check agrees: it is a spend of this vault to this destination, leaving 120 arrangements.
                XCTAssertNoThrow(try test.vault.check(rawTransaction: Data(raw), funding: test.funding, destination: .address(testDestination), fee: 2_200))
                print("their tool spent a VaultKit vault of level \(level.rawValue): " + spent.out.split(separator: "\n").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.contains("/") }.joined(separator: "; "))
            }
        }
    }
}
