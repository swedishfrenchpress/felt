import XCTest
@testable import VaultKit

/// Longer runs for confidence. They run only when asked for.
///
///     VAULTKIT_SOAK=1 swift test --filter SoakTests
final class SoakTests: XCTestCase {
    private func requireOptIn() throws {
        guard ProcessInfo.processInfo.environment["VAULTKIT_SOAK"] == "1" else {
            throw XCTSkip("The soak tests run only with VAULTKIT_SOAK=1.")
        }
    }

    /// Many vaults, each made from fresh entropy with its own amount and fee,
    /// spent by VaultKit and given to Bitcoin Core's consensus library.
    func testManyVaultsAreSpentAndAccepted() async throws {
        try requireOptIn()
        _ = try External.verifier()
        var generator = SystemRandomNumberGenerator()

        for (level, count) in [(VaultLevel.level64, 200)] {
            var ratios: [Double] = []
            var sizes = Set<Int>()
            for round in 0..<count {
                let entropy = Data((0..<32).map { _ in UInt8.random(in: .min ... .max, using: &generator) })
                let vault = try Vault(entropy: entropy, level: level, network: .regtest)
                let amount = UInt64.random(in: 20_000...5_000_000, using: &generator)
                let fee = UInt64.random(in: 1_100...9_000, using: &generator)
                let transaction = fabricatedFunding(paying: Array(vault.scriptPubKey), amount: amount, salt: UInt8(truncatingIfNeeded: round))
                let funding = try VaultFunding(transaction: Data(transaction), payingTo: vault)
                let spend = try await vault.spend(funding: funding, to: .address(testDestination), fee: fee)
                let raw = Array(spend.rawTransaction)
                let script = Array(vault.scriptPubKey)

                XCTAssertTrue(try External.consensusAccepts(spend: raw, fundingScript: script, amount: amount), "level \(level.rawValue), vault \(round)")
                XCTAssertFalse(try External.consensusAccepts(spend: try payingLess(raw), fundingScript: script, amount: amount))
                XCTAssertEqual(spend.arrangements, 120)
                ratios.append(Double(spend.tries) / level.expectedTries)
                sizes.insert(spend.virtualSize)
            }
            let mean = ratios.reduce(0, +) / Double(ratios.count)
            print(String(format: "SOAK level %d: %d vaults spent and accepted; tries were %.2f times the expected number on average (least %.3f, most %.2f); sizes %@ vB",
                         level.rawValue, count, mean, ratios.min()!, ratios.max()!, sizes.sorted().map(String.init).joined(separator: ", ")))
            if count >= 100 {
                // The mean of 200 waiting times lies within a quarter of the expected number with near certainty.
                XCTAssertEqual(mean, 1, accuracy: 0.25)
            }
        }
    }
}

extension LockLayout {
    /// The chance that some scalar passes the first position: 2N windows of 2 (L_b - L_(b-1)) values each, out of q.
    var chanceOfFirstPosition: Double {
        let bytes = Double(lengths[0] - ShortSignature.overhead)
        return Double(commitments) * pow(2, 2 + (8 * bytes - 1) + log2(1 - 1 / 256.0) - 256)
    }
}
