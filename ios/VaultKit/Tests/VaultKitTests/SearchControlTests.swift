import XCTest
@testable import VaultKit

/// Judged test 6: progress is reported, a search can be cancelled, and a
/// cancelled search leaves nothing behind.
final class SearchControlTests: XCTestCase {
    /// Collects progress reports from the search threads.
    final class Reports: @unchecked Sendable {
        private let lock = NSLock()
        private var items: [VaultSearchProgress] = []
        func add(_ item: VaultSearchProgress) { lock.lock(); items.append(item); lock.unlock() }
        var all: [VaultSearchProgress] { lock.lock(); defer { lock.unlock() }; return items }
    }

    func testProgressIsReportedUntilTheSpendIsFound() async throws {
        let test = try SpendTests.makeCase(level: .level72, seed: 51)
        let reports = Reports()
        let spend = try await test.vault.spend(funding: test.funding, to: .address(testDestination), fee: 2_200) { reports.add($0) }

        let all = reports.all
        XCTAssertFalse(all.isEmpty, "at least the last report is always made")
        XCTAssertEqual(all.map(\.tries), all.map(\.tries).sorted(), "the count of tries never goes back")
        XCTAssertEqual(all.map(\.elapsed), all.map(\.elapsed).sorted())
        let last = try XCTUnwrap(all.last)
        // Every nonce before the spend was tried, and the threads tried some behind it too.
        XCTAssertGreaterThanOrEqual(last.tries, spend.tries)
        XCTAssertEqual(last.expectedTries, VaultLevel.level72.expectedTries)
        XCTAssertGreaterThan(last.triesPerSecond, 0)
        // One count for each thread, and the last report names the thread that found it.
        XCTAssertEqual(last.piecesByThread.count, ProcessInfo.processInfo.activeProcessorCount)
        let finder = try XCTUnwrap(last.foundBy)
        XCTAssertTrue(last.piecesByThread.indices.contains(finder))
        // The pieces gone through in vain, with the one that held the spend, cover the nonces up to it.
        let pieces = UInt64(last.piecesByThread.reduce(0, +) + 1)
        XCTAssertGreaterThanOrEqual(pieces * Search.pieceSize, spend.tries)
    }

    func testACancelledSearchStopsAndLeavesNothingBehind() async throws {
        // Level 80 searches for about a minute: long enough to cancel.
        let test = try SpendTests.makeCase(level: .level80, seed: 52)
        let reports = Reports()
        XCTAssertEqual(Search.liveThreads, 0)

        let task = Task {
            try await test.vault.spend(funding: test.funding, to: .address(testDestination), fee: 2_200) { reports.add($0) }
        }
        try await Task.sleep(nanoseconds: 700_000_000)
        XCTAssertGreaterThan(Search.liveThreads, 0, "the search is running")
        let before = reports.all
        XCTAssertGreaterThanOrEqual(before.count, 3, "about ten reports a second")
        XCTAssertGreaterThan(try XCTUnwrap(before.last).tries, 1_000_000)

        let cancelledAt = Date()
        task.cancel()
        do {
            let spend = try await task.value
            XCTFail("a cancelled search returned a spend: \(spend.txid)")
        } catch is CancellationError {
            // What a cancelled search throws.
        }
        XCTAssertLessThan(Date().timeIntervalSince(cancelledAt), 1.0, "the search stops within a moment of the cancellation")
        XCTAssertEqual(Search.liveThreads, 0, "every search thread has ended before the call returns")

        // Nothing goes on afterwards: no report arrives late.
        let count = reports.all.count
        try await Task.sleep(nanoseconds: 300_000_000)
        XCTAssertEqual(reports.all.count, count)
        XCTAssertEqual(Search.liveThreads, 0)

        // And the vault can be searched again: a cancelled search has used up nothing.
        let easy = try SpendTests.makeCase(level: .level64, seed: 53)
        let spend = try await easy.vault.spend(funding: easy.funding, to: .address(testDestination), fee: 2_200)
        XCTAssertEqual(spend.arrangements, 120)
        XCTAssertEqual(Search.liveThreads, 0)
    }

    func testASearchCancelledBeforeItStartsNeverStarts() async throws {
        let test = try SpendTests.makeCase(level: .level80, seed: 54)
        let task = Task { () -> VaultSpend in
            try await Task.sleep(nanoseconds: 50_000_000)
            return try await test.vault.spend(funding: test.funding, to: .address(testDestination), fee: 2_200)
        }
        task.cancel()
        do {
            _ = try await task.value
            XCTFail("it should have been cancelled")
        } catch is CancellationError {
        }
        XCTAssertEqual(Search.liveThreads, 0)
    }

    func testASearchThatRunsOutOfNoncesSaysSo() async throws {
        let test = try SpendTests.makeCase(level: .level80, seed: 55)
        let search = Search(plan: test.plan, threads: 2, nonceLimit: 300_000, progress: nil)
        do {
            _ = try await search.run()
            XCTFail("300,000 tries do not find a level 80 spend")
        } catch {
            XCTAssertEqual(error as? VaultError, .searchExhausted)
        }
        XCTAssertEqual(search.triesMade, 300_000)
        XCTAssertEqual(Search.liveThreads, 0)
    }
}
