import CVaultSolver
import Foundation

/// Runs the search for one spend on every core, and stops it cleanly.
///
/// The nonces are cut into pieces of 2^18. Threads take pieces in order from
/// a shared counter. When a thread finds a spend, no piece after that one is
/// started, and the pieces before it run to their end, since one of them may
/// hold an earlier spend. The earliest spend wins, so the answer does not
/// depend on how many threads ran or how they were scheduled.
///
/// Every hit the C kernel reports is decided again in Swift from scratch
/// (`SpendPlan.evaluate`). Nothing the kernel says is used in the transaction.
final class Search: @unchecked Sendable {
    /// Nonces in one piece. At ten million tries a second a piece is about 25 ms.
    static let pieceSize: UInt64 = 1 << 18

    private let plan: SpendPlan
    private let threadCount: Int
    private let mode: Int32
    private let nonceLimit: UInt64
    private let progress: (@Sendable (VaultSearchProgress) -> Void)?
    private let measuring: Bool
    private let firstPiece: UInt64
    private let request: Data
    private let table: UnsafeMutablePointer<vk_table>
    private let stop: UnsafeMutablePointer<Int32>
    /// Monotonic start timestamp so wall-clock / NTP adjustments never skew
    /// elapsed time, rate calculations, or progress-report cadence.
    private let startedNanos = DispatchTime.now().uptimeNanoseconds

    private let lock = NSLock()
    // Everything below is read and written under `lock`.
    private var nextPiece: UInt64
    /// The pieces threads are working on now. Every piece before the lowest of them is done.
    private var inFlight = Set<UInt64>()
    private var ended: TimeInterval?
    private var best: (nonce: UInt64, spend: VaultSpend)?
    private var failure: Error?
    private var cancelled = false
    private var tries: UInt64 = 0
    private var rejected = 0
    private var running = 0
    private var lastReport: TimeInterval = 0
    /// Pieces each thread has gone through in vain, by thread number.
    private var piecesDone: [Int]
    /// The thread whose spend is kept, once there is one.
    private var winner: Int?
    private var completion: ((Result<VaultSpend, Error>) -> Void)?

    private let reportLock = NSLock()

    /// How many search threads are alive in the whole process. Zero whenever
    /// no search is running; a test checks that after a cancellation.
    static var liveThreads: Int {
        liveLock.lock(); defer { liveLock.unlock() }
        return liveCount
    }
    private static let liveLock = NSLock()
    private static var liveCount = 0

    /// - Parameters:
    ///   - mode: VK_AUTO in the app; tests force the other kernels.
    ///   - nonceLimit: where the search gives up. Tests lower it.
    ///   - resumeFrom: a checkpoint of this same request; any other is ignored.
    ///   - measuring: only count tries: hits are passed over and the search runs until it is cancelled.
    init(plan: SpendPlan, threads: Int?, mode: Int32 = Int32(VK_AUTO), nonceLimit: UInt64 = SpendPlan.nonceCount,
         resumeFrom: VaultSearchCheckpoint? = nil, measuring: Bool = false,
         progress: (@Sendable (VaultSearchProgress) -> Void)?) {
        self.plan = plan
        self.threadCount = max(1, threads ?? ProcessInfo.processInfo.activeProcessorCount)
        self.mode = mode
        self.nonceLimit = min(nonceLimit, SpendPlan.nonceCount)
        self.progress = progress
        self.measuring = measuring
        self.request = plan.requestFingerprint
        if let resumeFrom, resumeFrom.request == request, resumeFrom.tries < self.nonceLimit {
            self.firstPiece = resumeFrom.tries / Self.pieceSize
        } else {
            self.firstPiece = 0
        }
        self.nextPiece = firstPiece
        self.piecesDone = Array(repeating: 0, count: threadCount)
        self.table = .allocate(capacity: 1)
        self.stop = .allocate(capacity: 1)
        self.stop.initialize(to: 0)
        plan.fill(table: table)
    }

    deinit {
        // The table holds every secret scalar.
        vk_wipe(table, MemoryLayout<vk_table>.size)
        table.deallocate()
        stop.deallocate()
    }

    /// Searches until a spend is found, the task is cancelled, or the nonces
    /// run out. Returns only after every search thread has finished.
    func run() async throws -> VaultSpend {
        try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<VaultSpend, Error>) in
                start { continuation.resume(with: $0) }
            }
        } onCancel: {
            cancel()
        }
    }

    func cancel() {
        lock.lock()
        cancelled = true
        lock.unlock()
        vk_flag_set(stop, 1)
    }

    private func start(completion: @escaping (Result<VaultSpend, Error>) -> Void) {
        lock.lock()
        self.completion = completion
        running = threadCount
        lock.unlock()
        Self.liveLock.lock(); Self.liveCount += threadCount; Self.liveLock.unlock()

        for number in 0..<threadCount {
            let thread = Thread { [self] in
                work(thread: number)
                finished()
            }
            thread.name = "VaultKit search \(number)"
            thread.qualityOfService = .userInitiated
            thread.stackSize = 1 << 20
            thread.start()
        }
    }

    /// The next piece to search, or nil when this thread should stop.
    private func claim() -> UInt64? {
        lock.lock(); defer { lock.unlock() }
        if cancelled || failure != nil { return nil }
        let first = nextPiece * Self.pieceSize
        if first >= nonceLimit { return nil }
        if let best, first > best.nonce { return nil }
        nextPiece += 1
        inFlight.insert(nextPiece - 1)
        return nextPiece - 1
    }

    /// A thread has gone through a whole piece and found no spend in it.
    private func complete(_ piece: UInt64, by thread: Int) {
        lock.lock()
        inFlight.remove(piece)
        piecesDone[thread] += 1
        lock.unlock()
    }

    /// Call with `lock` held. Everything before the lowest piece still being
    /// worked on has been tried in vain.
    private var checkpointLocked: VaultSearchCheckpoint {
        let piece = inFlight.min() ?? nextPiece
        return VaultSearchCheckpoint(tries: min(piece * Self.pieceSize, nonceLimit), request: request)
    }

    private func progressLocked(at now: TimeInterval) -> VaultSearchProgress {
        VaultSearchProgress(tries: tries, expectedTries: plan.vault.level.expectedTries, elapsed: now,
                            resumedFrom: firstPiece * Self.pieceSize, checkpoint: checkpointLocked,
                            piecesByThread: piecesDone, foundBy: winner)
    }

    private func work(thread: Int) {
        let perSequence = UInt64(SpendTransaction.locktimeCount)
        var jobsFor: UInt32?
        var jobs: [vk_digest] = []

        while let piece = claim() {
            let firstNonce = piece * Self.pieceSize
            let sequenceIndex = UInt32(firstNonce / perSequence)
            if jobsFor != sequenceIndex {
                jobs = plan.digestJobs(sequenceIndex: sequenceIndex)
                jobsFor = sequenceIndex
            }
            var offset = UInt32(firstNonce % perSequence)
            var remaining = UInt32(min(Self.pieceSize, nonceLimit - firstNonce))

            while remaining > 0 {
                var hit = vk_hit()
                var tried: UInt64 = 0
                let outcome = vk_search(table, jobs, SpendTransaction.firstLocktime + offset, remaining, stop, mode, &hit, &tried)
                add(tries: tried)
                if outcome == Int32(VK_NONE) { complete(piece, by: thread) }
                guard outcome == Int32(VK_FOUND) else { break }   // nothing in the rest of the piece, or told to stop

                if measuring {
                    offset += UInt32(tried)
                    remaining -= UInt32(tried)
                    if remaining == 0 { complete(piece, by: thread) }
                    continue
                }
                do {
                    switch try plan.evaluate(sequenceIndex: sequenceIndex, locktime: hit.locktime) {
                    case .spend(let spend):
                        offer(spend, nonce: spend.tries - 1, by: thread)
                        remaining = 0
                    case .rejected(.noOpening):
                        throw VaultError.checkFailed("the search kernel reported a transaction that has no opening at some position")
                    case .rejected:
                        // A real hit that may not be published. Go on behind it.
                        noteRejected()
                        offset += UInt32(tried)
                        remaining -= UInt32(tried)
                        if remaining == 0 { complete(piece, by: thread) }
                    }
                } catch {
                    fail(error)
                    return
                }
            }
        }
    }

    private func elapsedSeconds() -> TimeInterval {
        let now = DispatchTime.now().uptimeNanoseconds
        return now >= startedNanos ? Double(now - startedNanos) / 1_000_000_000.0 : 0
    }

    private func add(tries count: UInt64) {
        lock.lock()
        tries += count
        let now = elapsedSeconds()
        var report: VaultSearchProgress?
        if progress != nil, now - lastReport >= 0.1 {
            lastReport = now
            report = progressLocked(at: now)
        }
        lock.unlock()
        // One report at a time and in order; a thread that finds the handler busy skips its report.
        if let report, reportLock.try() {
            progress?(report)
            reportLock.unlock()
        }
    }

    private func offer(_ spend: VaultSpend, nonce: UInt64, by thread: Int) {
        lock.lock()
        if best == nil || nonce < best!.nonce { best = (nonce, spend); winner = thread }
        lock.unlock()
    }

    private func noteRejected() {
        lock.lock(); rejected += 1; lock.unlock()
    }

    private func fail(_ error: Error) {
        lock.lock()
        if failure == nil { failure = error }
        lock.unlock()
        vk_flag_set(stop, 1)
    }

    /// Called by each thread as its last act. The last one hands over the result.
    private func finished() {
        Self.liveLock.lock(); Self.liveCount -= 1; Self.liveLock.unlock()

        lock.lock()
        running -= 1
        guard running == 0, let completion else { lock.unlock(); return }
        self.completion = nil
        let result: Result<VaultSpend, Error>
        if cancelled {
            result = .failure(CancellationError())
        } else if let failure {
            result = .failure(failure)
        } else if let best {
            result = .success(best.spend)
        } else {
            result = .failure(VaultError.searchExhausted)
        }
        let now = elapsedSeconds()
        ended = now
        let final = progressLocked(at: now)
        lock.unlock()

        if case .success = result {
            reportLock.lock()
            progress?(final)
            reportLock.unlock()
        }
        completion(result)
    }

    /// Hits that were real but not published, for tests and measurements.
    var rejectedCount: Int {
        lock.lock(); defer { lock.unlock() }
        return rejected
    }

    /// Tries made on all threads, for tests and measurements.
    var triesMade: UInt64 {
        lock.lock(); defer { lock.unlock() }
        return tries
    }

    /// Seconds from the start to the end of the last thread, or to now while it runs.
    var secondsRun: TimeInterval {
        lock.lock(); defer { lock.unlock() }
        return ended ?? elapsedSeconds()
    }

    /// Where this search could be taken up again.
    var checkpoint: VaultSearchCheckpoint {
        lock.lock(); defer { lock.unlock() }
        return checkpointLocked
    }
}
