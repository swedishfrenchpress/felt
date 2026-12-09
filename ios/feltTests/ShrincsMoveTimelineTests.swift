import XCTest
@testable import felt

final class ShrincsMoveTimelineTests: XCTestCase {
    private let start = Date(timeIntervalSinceReferenceDate: 800_000_000)

    private func timeline(swap: Bool) -> ShrincsMoveTimeline {
        ShrincsMoveTimeline(
            txid: "c9ba05b2d46ccbfe718543e0393e3429146a6976368d1d8686aa59fb2093661f",
            swap: swap,
            broadcastStartedAt: start,
            sentAt: start.addingTimeInterval(0.4),
            lookupStartedAt: start.addingTimeInterval(1.3)
        )
    }

    func testLiquidTestnetHasFourStepsAndMainnetSix() {
        XCTAssertEqual(timeline(swap: false).steps.map(\.kind), [.sent, .seen, .checks, .block])
        XCTAssertEqual(timeline(swap: true).steps.map(\.kind), [.sent, .seen, .checks, .block, .sideSwapBlocks, .payout])
    }

    func testEachStepRunsFromTheEndOfTheOneBefore() {
        var t = timeline(swap: true)
        XCTAssertTrue(t.steps[1].isRunning)
        XCTAssertNil(t.steps[2].start)
        t.seenAt = start.addingTimeInterval(2.2)
        t.witnessChecks = [true, true, true, true, true]
        XCTAssertEqual(t.steps[1].duration ?? 0, 0.9, accuracy: 0.001)
        XCTAssertTrue(t.steps[2].isDone)
        XCTAssertTrue(t.steps[3].isRunning)
        t.blockAt = start.addingTimeInterval(40)
        t.blockHeight = 3_412_880
        XCTAssertTrue(t.steps[4].isRunning)
        XCTAssertFalse(t.isFinished)
        t.sideSwapBlocksAt = start.addingTimeInterval(97)
        t.payoutAt = start.addingTimeInterval(128)
        XCTAssertTrue(t.isFinished)
        XCTAssertEqual(t.total(at: .distantFuture), 128, accuracy: 0.001)
        XCTAssertEqual(t.doneLine(.sideSwapBlocks), "Block \(UInt32(3_412_881).formatted()), SideSwap pays out")
    }

    func testTestnetIsFinishedAtItsBlockOnlyOnceBlockstreamHasSeenIt() {
        var t = timeline(swap: false)
        t.blockAt = start.addingTimeInterval(30)
        XCTAssertFalse(t.isFinished)
        t.seenAt = start.addingTimeInterval(31)
        XCTAssertTrue(t.isFinished)
        XCTAssertEqual(t.doneLine(.seen), "Already in a Liquid block")
    }

    func testTheFoldedLineCountsTheChecksAndTheTime() {
        var t = ShrincsMoveTimeline.sample(swap: true, at: start.addingTimeInterval(140))
        XCTAssertTrue(t.finishedLine.hasPrefix("Passed all 6 checks, 2 min 8 s, done "), t.finishedLine)
        t.witnessChecks = [true, false, true, true, true]
        XCTAssertTrue(t.finishedLine.hasPrefix("1 of 6 checks did not pass, 2 min 8 s, done "), t.finishedLine)
        XCTAssertEqual(t.doneLine(.checks), "1 check did not pass")
    }

    func testTheNextBlockIsSaidToTheTenSecondsAndAnyMomentAroundTheMinute() {
        let last = start
        XCTAssertEqual(ShrincsMoveTimeline.nextBlock(now: last.addingTimeInterval(25), lastBlock: last), "in about 40 s")
        XCTAssertEqual(ShrincsMoveTimeline.nextBlock(now: last.addingTimeInterval(50), lastBlock: last), "in about 10 s")
        XCTAssertEqual(ShrincsMoveTimeline.nextBlock(now: last.addingTimeInterval(57), lastBlock: last), "any moment now")
        // A few seconds past the minute the block may have come and not been seen yet.
        XCTAssertEqual(ShrincsMoveTimeline.nextBlock(now: last.addingTimeInterval(63), lastBlock: last), "any moment now")
        // A block missed: the one after.
        XCTAssertEqual(ShrincsMoveTimeline.nextBlock(now: last.addingTimeInterval(80), lastBlock: last), "in about 40 s")
        XCTAssertEqual(ShrincsMoveTimeline.nextBlock(now: last, lastBlock: nil), "within about a minute")
    }

    func testRunningClocksCountWholeSecondsAndFinishedStepsKeepTenths() {
        XCTAssertEqual(ShrincsMoveTimeline.runningDuration(13.7), "13 s")
        XCTAssertEqual(ShrincsMoveTimeline.runningDuration(132), "2 min 12 s")
        XCTAssertEqual(ShrincsMoveTimeline.duration(38.4), "38 s")
        XCTAssertEqual(ShrincsMoveTimeline.duration(72), "1 min 12 s")
        XCTAssertEqual(ShrincsMoveTimeline.duration(2 * 3_600 + 14 * 60 + 4), "2 h 14 min")
        XCTAssertEqual(ShrincsMoveTimeline.runningDuration(2 * 3_600 + 40 * 60 + 59), "2 h 40 min")
        XCTAssertTrue(ShrincsMoveTimeline.duration(0.9).hasSuffix(" s"))
    }

    func testAMovePickedUpPartwayShowsNoTimeItDidNotSee() {
        let now = start.addingTimeInterval(3_000)
        var t = timeline(swap: true)
        t.lookupStartedAt = now
        t.resumedAt = now
        t.blockAt = now
        t.blockHeight = 4_180_975
        t.sideSwapBlocksAt = now
        t.sideSwapState = "Processing"
        t.seenAt = now.addingTimeInterval(0.8)
        t.witnessChecks = [true, true, true, true, true]
        let steps = Dictionary(uniqueKeysWithValues: t.steps.map { ($0.kind, $0) })
        XCTAssertFalse(t.showsTime(steps[.sent]!))
        XCTAssertFalse(t.showsTime(steps[.seen]!))
        XCTAssertFalse(t.showsTime(steps[.block]!))
        XCTAssertFalse(t.showsTime(steps[.payout]!))
        XCTAssertFalse(t.showsTotal)
        XCTAssertEqual(t.doneLine(.seen), "Already in a Liquid block")
        // Picked up 50 minutes after the spend: past SideSwap's usual time,
        // counted from the saved order, not from when felt picked it up.
        XCTAssertEqual(t.runningLine(.payout, now: now, lastBlock: nil), ShrincsMoveTimeline.pastUsualLine)
        t.payoutAt = now.addingTimeInterval(600)
        XCTAssertEqual(t.finishedLine, "Passed all 6 checks")
    }

    func testTheFirstStampCarriesTheDateWhenItWasNotToday() {
        let today = Date()
        let lastWeek = today.addingTimeInterval(-7 * 86_400)
        let todays = RailStamp.stamps([(today, false), nil, (today, true)])
        XCTAssertEqual(todays[1], "")
        XCTAssertEqual(todays[0], RailStamp.text(today, withDate: false))
        XCTAssertTrue(todays[2].hasPrefix("since "))
        let old = RailStamp.stamps([nil, (lastWeek, false), (lastWeek, false)])
        XCTAssertEqual(old[1], RailStamp.text(lastWeek, withDate: true))
        XCTAssertEqual(old[2], RailStamp.text(lastWeek, withDate: false))
    }

    func testATimelineSurvivesBeingKept() throws {
        let t = ShrincsMoveTimeline.sample(swap: true, at: start)
        let back = try JSONDecoder().decode(ShrincsMoveTimeline.self, from: JSONEncoder().encode(t))
        XCTAssertEqual(back, t)
    }

    // MARK: - SideSwap's payout

    /// A mainnet move with Liquid's block and SideSwap's blocks done, so the
    /// payout is the step under way.
    private func payingOut() -> ShrincsMoveTimeline {
        var t = timeline(swap: true)
        t.seenAt = start.addingTimeInterval(2.2)
        t.witnessChecks = [true, true, true, true, true]
        t.blockAt = start.addingTimeInterval(40)
        t.blockHeight = 3_412_880
        t.sideSwapBlocksAt = start.addingTimeInterval(97)
        t.sideSwapState = "Processing"
        t.sideSwapOrderId = "order-under-test"
        return t
    }

    func testAPayoutWithinSideSwapsUsualTimeIsNotCalledLate() {
        let t = payingOut()
        let now = start.addingTimeInterval(29 * 60)
        XCTAssertFalse(t.isPastSideSwapUsualTime(at: now))
        XCTAssertFalse(t.offersSideSwapContact(.payout, at: now))
        XCTAssertEqual(t.runningLine(.payout, now: now, lastBlock: nil), "Waiting for SideSwap, which is processing the payout")
    }

    func testAPayoutPastSideSwapsUsualTimeSaysSoAndOffersSupport() {
        let t = payingOut()
        let now = start.addingTimeInterval(2 * 60 * 60)
        XCTAssertTrue(t.isPastSideSwapUsualTime(at: now))
        XCTAssertEqual(t.runningSideSwapStep, .payout)
        XCTAssertTrue(t.offersSideSwapContact(.payout, at: now))
        XCTAssertFalse(t.offersSideSwapContact(.sideSwapBlocks, at: now))
        XCTAssertFalse(t.offersSideSwapContact(.block, at: now))
        XCTAssertEqual(t.runningLine(.payout, now: now, lastBlock: nil), ShrincsMoveTimeline.pastUsualLine)
    }

    func testSideSwapStuckOnItsBlocksIsLateOnThatStep() {
        var t = payingOut()
        t.sideSwapBlocksAt = nil
        let now = start.addingTimeInterval(45 * 60)
        XCTAssertEqual(t.runningSideSwapStep, .sideSwapBlocks)
        XCTAssertTrue(t.offersSideSwapContact(.sideSwapBlocks, at: now))
        XCTAssertFalse(t.offersSideSwapContact(.payout, at: now))
        XCTAssertEqual(t.runningLine(.sideSwapBlocks, now: now, lastBlock: nil), ShrincsMoveTimeline.pastUsualLine)
    }

    func testAPayoutThatLandsIsNeverLate() {
        var t = payingOut()
        t.payoutAt = start.addingTimeInterval(3 * 60 * 60)
        t.payoutTxid = "7f3ac1d0b2e94a51c6d7a8e3f0b1c2d3e4f5a6b7c8d9e0f1a2b3c4d5e09c21e4"
        let now = start.addingTimeInterval(4 * 60 * 60)
        XCTAssertTrue(t.isFinished)
        XCTAssertFalse(t.isPastSideSwapUsualTime(at: now))
        XCTAssertFalse(t.offersSideSwapContact(.payout, at: now))
    }

    func testLiquidTestnetHasNoSideSwapToBeLate() {
        var t = timeline(swap: false)
        t.seenAt = start.addingTimeInterval(2)
        XCTAssertFalse(t.isPastSideSwapUsualTime(at: start.addingTimeInterval(5 * 60 * 60)))
    }

    func testAPayoutSideSwapWillNotMakeEndsTheMoveAsFailedWithAWayOut() {
        var t = payingOut()
        t.sideSwapState = "InsufficientAmount"
        t.sideSwapFailedAt = start.addingTimeInterval(120)
        let now = start.addingTimeInterval(3 * 60 * 60)
        XCTAssertTrue(t.sideSwapFailed)
        XCTAssertTrue(t.hasEnded)
        XCTAssertFalse(t.isFinished)
        XCTAssertFalse(t.isPastSideSwapUsualTime(at: now))
        XCTAssertTrue(t.offersSideSwapContact(.payout, at: now))
        XCTAssertEqual(t.doneLine(.payout), "SideSwap says the amount was too small to pay out")
        // The clock stops where SideSwap said no.
        XCTAssertEqual(t.total(at: now), 120, accuracy: 0.001)
    }

    func testTheSideSwapOrderSurvivesBeingKept() throws {
        var t = ShrincsMoveTimeline.lateSample(failed: true, at: start)
        t.sideSwapOrderId = "order-under-test"
        let back = try JSONDecoder().decode(ShrincsMoveTimeline.self, from: JSONEncoder().encode(t))
        XCTAssertEqual(back.sideSwapOrderId, "order-under-test")
        XCTAssertEqual(back.sideSwapFailedAt, t.sideSwapFailedAt)
        XCTAssertEqual(back, t)
    }

    func testATimelineKeptBeforeTheOrderWasStoredStillReads() throws {
        // A timeline saved by a build without the order: the new fields are absent.
        var json = try XCTUnwrap(JSONSerialization.jsonObject(with: JSONEncoder().encode(payingOut())) as? [String: Any])
        json["sideSwapOrderId"] = nil
        json["sideSwapFailedAt"] = nil
        let back = try JSONDecoder().decode(ShrincsMoveTimeline.self, from: JSONSerialization.data(withJSONObject: json))
        XCTAssertNil(back.sideSwapOrderId)
        XCTAssertFalse(back.sideSwapFailed)
    }

    @MainActor
    func testAnOpenPegOutIsAskedAboutOftenAtFirstThenGently() {
        XCTAssertEqual(ShrincsVaultController.pegOutPollInterval(sinceSpend: 30, failed: false), 5)
        XCTAssertEqual(ShrincsVaultController.pegOutPollInterval(sinceSpend: 4 * 60, failed: false), 5)
        XCTAssertEqual(ShrincsVaultController.pegOutPollInterval(sinceSpend: 6 * 60, failed: false), 60)
        XCTAssertEqual(ShrincsVaultController.pegOutPollInterval(sinceSpend: 5 * 60 * 60, failed: false), 60)
        XCTAssertEqual(ShrincsVaultController.pegOutPollInterval(sinceSpend: 6 * 60, failed: true), 15 * 60)
    }
}
