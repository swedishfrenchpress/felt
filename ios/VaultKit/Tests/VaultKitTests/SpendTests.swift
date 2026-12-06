import CVaultSolver
import XCTest
@testable import VaultKit

/// A vault made from entropy, funded by a made-up transaction, and spent by
/// VaultKit's own search.
final class SpendTests: XCTestCase {
    struct Case {
        let vault: Vault
        let fundingTransaction: [UInt8]
        let funding: VaultFunding
        let plan: SpendPlan
    }

    static func makeCase(level: VaultLevel, seed: UInt8 = 1, amount: UInt64 = 50_000, fee: UInt64 = 2_200) throws -> Case {
        let vault = try Vault(entropy: testEntropy(seed), level: level, network: .regtest)
        let transaction = fabricatedFunding(paying: Array(vault.scriptPubKey), amount: amount, salt: seed)
        let funding = try VaultFunding(transaction: Data(transaction), payingTo: vault)
        let plan = try SpendPlan(vault: vault, funding: funding, destination: .address(testDestination), fee: fee, options: VaultSpendOptions())
        return Case(vault: vault, fundingTransaction: transaction, funding: funding, plan: plan)
    }

    func testLevel64SpendIsFoundCheckedAndTheSameEveryTime() async throws {
        let test = try Self.makeCase(level: .level64)
        let spend = try await test.vault.spend(funding: test.funding, to: .address(testDestination), fee: 2_200)

        XCTAssertEqual(spend.fee, 2_200)
        XCTAssertEqual(spend.amountPaid, 47_800)
        XCTAssertEqual(spend.arrangements, 120)
        XCTAssertEqual(spend.virtualSize, 1_061)
        XCTAssertEqual(spend.sequence & SpendTransaction.sequenceFlag, SpendTransaction.sequenceFlag)
        XCTAssertGreaterThanOrEqual(spend.locktime, 500_000_000)

        let parsed = try ParsedTransaction(Array(spend.rawTransaction))
        XCTAssertEqual(parsed.txid, spend.txid)
        XCTAssertEqual(parsed.inputs[0].witness.count, 51)
        XCTAssertEqual(parsed.outputs.map(\.value), [47_800])
        XCTAssertEqual(parsed.outputs[0].script.hex, "0014751e76e8199196d454941c45d1b3a323f1433bd6")
        XCTAssertNoThrow(try test.vault.check(rawTransaction: spend.rawTransaction, funding: test.funding, destination: .address(testDestination), fee: 2_200))

        // Asking again gives the same bytes, however many threads search.
        for threads in [1, 3] {
            let again = try await test.vault.spend(funding: test.funding, to: .address(testDestination), fee: 2_200,
                                                   options: VaultSpendOptions(threads: threads))
            XCTAssertEqual(again, spend, "\(threads) threads")
        }
    }

    /// The search kernel in each of its three forms finds exactly what a
    /// search written in plain Swift finds, one nonce after another.
    func testEveryKernelAgreesWithThePlainSearch() async throws {
        let test = try Self.makeCase(level: .level64, seed: 2)

        var reference: VaultSpend?
        var realHitsNotPublished = 0
        var nonce: UInt32 = 0
        while reference == nil {
            switch try test.plan.evaluate(sequenceIndex: 0, locktime: SpendTransaction.firstLocktime + nonce) {
            case .spend(let spend): reference = spend
            case .rejected(.noOpening): break
            case .rejected: realHitsNotPublished += 1
            }
            nonce += 1
            XCTAssertLessThan(nonce, 3_000_000, "level 64 expects about 57,000 tries")
        }
        let expected = try XCTUnwrap(reference)
        XCTAssertEqual(expected.tries, UInt64(nonce))

        for mode in [VK_AUTO, VK_SINGLE, VK_PORTABLE] {
            let search = Search(plan: test.plan, threads: 4, mode: Int32(mode), progress: nil)
            let found = try await search.run()
            XCTAssertEqual(found, expected, "kernel \(mode)")
            XCTAssertEqual(search.rejectedCount >= realHitsNotPublished, true)
        }
    }

    /// The kernel's digests are the reference's digests, at awkward locktimes too.
    func testKernelDigestsMatchTheReference() throws {
        for level in VaultLevel.allCases {
            let test = try Self.makeCase(level: level, seed: 3)
            let sequenceIndexes: [UInt32] = [0, 1, 77_777, 2_147_483_647]
            for sequenceIndex in sequenceIndexes {
                let jobs = test.plan.digestJobs(sequenceIndex: sequenceIndex)
                XCTAssertEqual(jobs.count, 10)
                let locktimes: [UInt32] = [500_000_000, 500_000_001, 500_000_255, 500_000_256, 873_553_473, 1_036_870_911]
                for locktime in locktimes {
                    let expected = test.plan.digests(sequenceIndex: sequenceIndex, locktime: locktime).map { U256(bigEndian: $0)! }
                    for mode in [VK_AUTO, VK_SINGLE, VK_PORTABLE] {
                        var out = [(UInt64, UInt64, UInt64, UInt64)](repeating: (0, 0, 0, 0), count: jobs.count)
                        vk_digests_at(jobs, UInt32(jobs.count), locktime, Int32(mode), &out)
                        XCTAssertEqual(out.map { U256(l0: $0.0, l1: $0.1, l2: $0.2, l3: $0.3) }, expected)
                    }
                }
            }
        }
    }

    /// The same for the path that hashes several tries side by side: every
    /// lane's two digests are the reference's, for digests of any alignment.
    func testSideBySideDigestsMatchTheReference() throws {
        typealias Number = (UInt64, UInt64, UInt64, UInt64)
        var checked = 0
        for level in VaultLevel.allCases {
            let test = try Self.makeCase(level: level, seed: 5)
            let sequenceIndexes: [UInt32] = [0, 3, 2_147_483_647]
            for sequenceIndex in sequenceIndexes {
                let jobs = test.plan.digestJobs(sequenceIndex: sequenceIndex)
                // Every pair of neighbouring digests stands in for digests 0 and 1: their locktimes sit at
                // different places in the block, so every way of patching the locktime in is exercised.
                for first in 0..<(jobs.count - 1) {
                    let pair = [jobs[first], jobs[first + 1]]
                    let locktimes: [UInt32] = [500_000_000, 500_000_250, 777_777_777, 1_036_870_900]
                    for locktime in locktimes {
                        var z0 = [Number](repeating: (0, 0, 0, 0), count: 16)
                        var z1 = [Number](repeating: (0, 0, 0, 0), count: 16)
                        let lanes = Int(vk_side_by_side_digests(pair, locktime, &z0, &z1))
                        if lanes == 0 {
                            #if arch(arm64)
                            XCTAssertGreaterThan(pair.map(\.lock_offset).max()!, 60, "only a locktime that crosses into the next block has no side-by-side path")
                            #endif
                            continue
                        }
                        for lane in 0..<lanes {
                            let expected = test.plan.digests(sequenceIndex: sequenceIndex, locktime: locktime + UInt32(lane)).map { U256(bigEndian: $0)! }
                            XCTAssertEqual(U256(l0: z0[lane].0, l1: z0[lane].1, l2: z0[lane].2, l3: z0[lane].3), expected[first], "digest \(first), lane \(lane)")
                            XCTAssertEqual(U256(l0: z1[lane].0, l1: z1[lane].1, l2: z1[lane].2, l3: z1[lane].3), expected[first + 1], "digest \(first + 1), lane \(lane)")
                            checked += 1
                        }
                    }
                }
            }
        }
        #if arch(arm64)
        XCTAssertGreaterThan(checked, 1_000)
        #endif
    }

    func testLevel72SpendIsFound() async throws {
        let test = try Self.makeCase(level: .level72, seed: 4)
        let started = Date()
        let spend = try await test.vault.spend(funding: test.funding, to: .address(testDestination), fee: 2_200)
        let seconds = Date().timeIntervalSince(started)
        print("level 72: found at try \(spend.tries) (expected \(Int(VaultLevel.level72.expectedTries))) in \(String(format: "%.2f", seconds)) s")
        XCTAssertEqual(spend.arrangements, 120)
        XCTAssertNoThrow(try ScriptModel.check(transaction: Array(spend.rawTransaction), fundingScript: Array(test.vault.scriptPubKey), amount: 50_000).get())
        XCTAssertNotNil(ScriptModel.check(transaction: try payingLess(Array(spend.rawTransaction)), fundingScript: Array(test.vault.scriptPubKey), amount: 50_000).failure)
    }
}
