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
