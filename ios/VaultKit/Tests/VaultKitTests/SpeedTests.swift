import CVaultSolver
import XCTest
@testable import VaultKit

/// Measures the search on this machine. Not a test of correctness: it runs
/// only when VAULTKIT_SPEED=1, and prints tries a second.
///
///     VAULTKIT_SPEED=1 swift test -c release --filter SpeedTests
final class SpeedTests: XCTestCase {
    private func requireOptIn() throws {
        guard ProcessInfo.processInfo.environment["VAULTKIT_SPEED"] == "1" else {
            throw XCTSkip("Speed measurements run only with VAULTKIT_SPEED=1.")
        }
    }

    /// Tries a second of one thread running the kernel at a given priority.
    /// On Apple silicon a background thread runs on the efficiency cores.
    private func rate(plan: SpendPlan, mode: Int32, quality: QualityOfService, tries: UInt32) -> Double {
        let table = UnsafeMutablePointer<vk_table>.allocate(capacity: 1)
        defer { table.deallocate() }
        plan.fill(table: table)
        let jobs = plan.digestJobs(sequenceIndex: 5)
        let done = DispatchSemaphore(value: 0)
        var seconds = 0.0
        var made: UInt64 = 0
        let thread = Thread {
            var first = SpendTransaction.firstLocktime
            var left = tries
            let start = DispatchTime.now().uptimeNanoseconds
            while left > 0 {
                var hit = vk_hit()
                var tried: UInt64 = 0
                _ = vk_search(table, jobs, first, left, nil, mode, &hit, &tried)
                made += tried
                first += UInt32(tried)
                left -= UInt32(tried)
            }
            seconds = Double(DispatchTime.now().uptimeNanoseconds - start) / 1e9
            done.signal()
        }
        thread.qualityOfService = quality
        thread.start()
        done.wait()
        return Double(made) / seconds
    }

    func testOneCore() throws {
        try requireOptIn()
        let plan = try SpendTests.makeCase(level: .level80, seed: 9).plan
        let million = { (rate: Double) in String(format: "%.2f", rate / 1e6) }
        for (name, mode, tries) in [("several at once", VK_AUTO, 40_000_000), ("one at a time", VK_SINGLE, 20_000_000), ("portable C", VK_PORTABLE, 4_000_000)] {
            let fast = (0..<3).map { _ in rate(plan: plan, mode: Int32(mode), quality: .userInteractive, tries: UInt32(tries)) }.max()!
            let slow = (0..<3).map { _ in rate(plan: plan, mode: Int32(mode), quality: .background, tries: UInt32(tries / 4)) }.max()!
            print("SPEED one thread, \(name): \(million(fast)) million tries a second at user-interactive priority, \(million(slow)) at background priority")
        }
    }

    func testEveryCore() async throws {
        try requireOptIn()
        let plan = try SpendTests.makeCase(level: .level80, seed: 9).plan
        for threads in [1, 2, 4, 8, ProcessInfo.processInfo.activeProcessorCount] {
            // A fixed stretch of nonces. If a spend turns up inside it the stretch ends early; the rate still holds.
            let search = Search(plan: plan, threads: threads, nonceLimit: UInt64(threads) * 60_000_000, progress: nil)
            let start = DispatchTime.now().uptimeNanoseconds
            _ = try? await search.run()
            let seconds = Double(DispatchTime.now().uptimeNanoseconds - start) / 1e9
            print(String(format: "SPEED %d threads: %.1f million tries a second (%llu tries in %.2f s)", threads, Double(search.triesMade) / seconds / 1e6, search.triesMade, seconds))
        }
    }
}
