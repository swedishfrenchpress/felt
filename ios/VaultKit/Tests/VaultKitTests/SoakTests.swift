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

        for (level, count) in [(VaultLevel.level64, 200), (.level72, 12)] {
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

    /// The tries of a hundred level 72 searches against the documents' figure of 2^23.79.
    func testLevel72TakesTheExpectedTriesOnAverage() async throws {
        try requireOptIn()
        var generator = SystemRandomNumberGenerator()
        var ratios: [Double] = []
        let started = Date()
        for round in 0..<100 {
            let entropy = Data((0..<32).map { _ in UInt8.random(in: .min ... .max, using: &generator) })
            let vault = try Vault(entropy: entropy, level: .level72, network: .regtest)
            let transaction = fabricatedFunding(paying: Array(vault.scriptPubKey), amount: 50_000, salt: UInt8(round))
            let funding = try VaultFunding(transaction: Data(transaction), payingTo: vault)
            let spend = try await vault.spend(funding: funding, to: .address(testDestination), fee: 2_200)
            ratios.append(Double(spend.tries) / VaultLevel.level72.expectedTries)
        }
        let mean = ratios.reduce(0, +) / Double(ratios.count)
        let sorted = ratios.sorted()
        print(String(format: "SOAK level 72: 100 searches, tries %.2f times the expected number on average, median %.2f, most %.2f, in %.0f s",
                     mean, sorted[50], sorted[99], Date().timeIntervalSince(started)))
        XCTAssertEqual(mean, 1, accuracy: 0.3)
    }

    /// One level 72 search checked nonce by nonce in plain Swift: no spend
    /// lies before the one the kernel returned. Takes a few minutes.
    func testNoEarlierSpendAtLevel72() async throws {
        try requireOptIn()
        // A vault whose spend lies early, so the plain search is short.
        var chosen: (SpendTests.Case, VaultSpend)?
        for seed in UInt8(100)..<UInt8(140) {
            let test = try SpendTests.makeCase(level: .level72, seed: seed)
            let spend = try await test.vault.spend(funding: test.funding, to: .address(testDestination), fee: 2_200)
            if spend.tries > 1_000_000, spend.tries < 5_000_000 { chosen = (test, spend); break }
        }
        let (test, spend) = try XCTUnwrap(chosen)
        var firstPositionPasses = 0
        var notPublished = 0
        for nonce in 0..<UInt32(spend.tries - 1) {
            let locktime = SpendTransaction.firstLocktime + nonce
            let transaction = test.plan.transaction(sequenceIndex: 0, locktime: locktime)
            let z0 = Hash.sha256d(transaction.signaturePreimage(scriptCode: test.plan.scriptCodes[0], amount: test.funding.amount))
            let z1 = Hash.sha256d(transaction.signaturePreimage(scriptCode: test.plan.scriptCodes[1], amount: test.funding.amount))
            guard test.plan.fit(position: 0, before: z0, after: z1) != nil else { continue }
            firstPositionPasses += 1
            switch try test.plan.evaluate(sequenceIndex: 0, locktime: locktime) {
            case .spend(let earlier): XCTFail("a spend at try \(earlier.tries) lies before the one returned at \(spend.tries)")
            case .rejected(.noOpening): break
            case .rejected: notPublished += 1
            }
        }
        print("SOAK plain search of \(spend.tries - 1) nonces before the level 72 spend: \(firstPositionPasses) pass the first position, \(notPublished) fill every position but may not be published, none is a spend")
        // The first position passes about once in 2^16.7 tries at level 72.
        let expected = Double(spend.tries) * VaultLevel.level72.layout.chanceOfFirstPosition
        XCTAssertEqual(Double(firstPositionPasses), expected, accuracy: 6 * expected.squareRoot() + 3)
    }
}

extension LockLayout {
    /// The chance that some scalar passes the first position: 2N windows of 2 (L_b - L_(b-1)) values each, out of q.
    var chanceOfFirstPosition: Double {
        let bytes = Double(lengths[0] - ShortSignature.overhead)
        return Double(commitments) * pow(2, 2 + (8 * bytes - 1) + log2(1 - 1 / 256.0) - 256)
    }
}
