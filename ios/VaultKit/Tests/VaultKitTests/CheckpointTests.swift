import XCTest
@testable import VaultKit

/// A search can be cut short and taken up again, and still finds the same transaction.
final class CheckpointTests: XCTestCase {
    func testAResumedSearchFindsTheSameSpend() async throws {
        // Find a deterministic level 64 vault whose spend sits past the first piece so the search can be cut in two.
        var foundCase: (SpendTests.Case, VaultSpend)?
        for seed in UInt8(1)...UInt8(255) {
            let candidate = try SpendTests.makeCase(level: .level64, seed: seed)
            let spend = try await candidate.vault.spend(funding: candidate.funding, to: .address(testDestination), fee: 2_200)
            if spend.tries > Search.pieceSize {
                foundCase = (candidate, spend)
                break
            }
        }
        let (test, whole) = try XCTUnwrap(foundCase, "expected a level 64 seed whose spend lies past the first piece")

        // The first part of the search, up to a point short of the spend, finds nothing.
        let cut = max(Search.pieceSize, (whole.tries / 2 / Search.pieceSize) * Search.pieceSize)
        let first = Search(plan: test.plan, threads: 4, nonceLimit: cut, progress: nil)
        do {
            _ = try await first.run()
            XCTFail("the spend lies behind the cut")
        } catch {
            XCTAssertEqual(error as? VaultError, .searchExhausted)
        }
        let checkpoint = first.checkpoint
        XCTAssertEqual(checkpoint.tries, cut)

        // The checkpoint survives being stored.
        let stored = try JSONEncoder().encode(checkpoint)
        let restored = try JSONDecoder().decode(VaultSearchCheckpoint.self, from: stored)
        XCTAssertEqual(restored, checkpoint)

        // Taken up from there, the search finds the same transaction with fewer tries.
        let reports = SearchControlTests.Reports()
        let resumed = try await test.vault.spend(funding: test.funding, to: .address(testDestination), fee: 2_200,
                                                 options: VaultSpendOptions(resumeFrom: restored)) { reports.add($0) }
        XCTAssertEqual(resumed, whole)
        let last = try XCTUnwrap(reports.all.last)
        XCTAssertEqual(last.resumedFrom, cut)
        XCTAssertGreaterThanOrEqual(last.resumedFrom + last.tries, whole.tries)
        for report in reports.all {
            XCTAssertEqual(report.checkpoint.request, checkpoint.request)
            XCTAssertEqual(report.checkpoint.tries % Search.pieceSize, 0)
            XCTAssertGreaterThanOrEqual(report.checkpoint.tries, cut)
            XCTAssertLessThan(report.checkpoint.tries, whole.tries, "a checkpoint never passes the spend")
        }
        XCTAssertEqual(reports.all.map(\.checkpoint.tries), reports.all.map(\.checkpoint.tries).sorted())
    }

    func testACheckpointOfAnotherRequestIsIgnored() async throws {
        let test = try SpendTests.makeCase(level: .level64, seed: 72)
        let whole = try await test.vault.spend(funding: test.funding, to: .address(testDestination), fee: 2_200)

        // The same vault and coin with another fee is another request: its checkpoint must not skip anything here.
        let other = try SpendPlan(vault: test.vault, funding: test.funding, destination: .address(testDestination), fee: 2_300, options: VaultSpendOptions())
        XCTAssertNotEqual(other.requestFingerprint, test.plan.requestFingerprint)
        let foreign = VaultSearchCheckpoint(tries: 1 << 40, request: other.requestFingerprint)
        let reports = SearchControlTests.Reports()
        let again = try await test.vault.spend(funding: test.funding, to: .address(testDestination), fee: 2_200,
                                               options: VaultSpendOptions(resumeFrom: foreign)) { reports.add($0) }
        XCTAssertEqual(again, whole)
        XCTAssertEqual(reports.all.last?.resumedFrom, 0)

        // The fingerprint follows every part of the request.
        let otherDestination = try SpendPlan(vault: test.vault, funding: test.funding, destination: .scriptPubKey(Data([0x00, 0x14] + [UInt8](repeating: 9, count: 20))), fee: 2_200, options: VaultSpendOptions())
        let otherCoin = try SpendPlan(vault: test.vault, funding: try VaultFunding(txid: test.funding.txid, vout: 1, amount: 50_000), destination: .address(testDestination), fee: 2_200, options: VaultSpendOptions())
        let otherVault = try SpendTests.makeCase(level: .level64, seed: 73).plan
        XCTAssertEqual(Set([test.plan, other, otherDestination, otherCoin, otherVault].map(\.requestFingerprint)).count, 5)
    }

    func testACancelledSearchLeavesACheckpointToGoOnFrom() async throws {
        let test = try SpendTests.makeCase(level: .level80, seed: 74)
        var checkpoint: VaultSearchCheckpoint?
        for round in 0..<2 {
            let reports = SearchControlTests.Reports()
            let options = VaultSpendOptions(resumeFrom: checkpoint)
            let task = Task { try await test.vault.spend(funding: test.funding, to: .address(testDestination), fee: 2_200, options: options) { reports.add($0) } }
            try await Task.sleep(nanoseconds: 600_000_000)
            task.cancel()
            _ = try? await task.value
            let last = try XCTUnwrap(reports.all.last)
            XCTAssertEqual(last.resumedFrom, checkpoint?.tries ?? 0, "round \(round)")
            XCTAssertGreaterThan(last.checkpoint.tries, checkpoint?.tries ?? 0, "the second run goes on where the first stopped")
            checkpoint = last.checkpoint
        }
    }

    func testTheDeviceCanMeasureItsOwnSpeed() async throws {
        let speed = await Vault.measureSearchSpeed(seconds: 0.5)
        print(String(format: "this machine searches at %.1f million tries a second right now", speed / 1e6))
        XCTAssertGreaterThan(speed, 200_000)
        XCTAssertEqual(Search.liveThreads, 0)
    }
}

extension SpendPlan: Equatable {
    public static func == (a: SpendPlan, b: SpendPlan) -> Bool { a.requestFingerprint == b.requestFingerprint }
}
