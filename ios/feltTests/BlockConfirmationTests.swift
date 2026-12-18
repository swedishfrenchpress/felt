import XCTest
@testable import felt

final class BlockConfirmationTests: XCTestCase {
    private let now = Date(timeIntervalSince1970: 1_800_000_000)

    private func chain(tip: UInt32 = 978_929) -> [ChainBlock] {
        [4, 15, 23, 31].enumerated().map { index, minutes in
            ChainBlock(height: tip - UInt32(index), time: now.addingTimeInterval(-Double(minutes) * 60))
        }
    }

    private func payment(
        minutesAgo: Double, wait: TimeInterval? = 600, height: UInt32? = nil, incoming: Bool = false,
        confirmedMinutesAgo: Double? = nil, amount: UInt64? = 47_800
    ) -> BlockConfirmation.Story {
        .payment(BlockConfirmation.Payment(
            isIncoming: incoming, sentAt: now.addingTimeInterval(-minutesAgo * 60),
            expectedWait: wait, confirmedHeight: height,
            confirmedAt: confirmedMinutesAgo.map { now.addingTimeInterval(-$0 * 60) }, amount: amount
        ))
    }

    // MARK: - Reading the server

    func testReadsEsploraBlocksNewestFirstAndIgnoresTheRest() throws {
        let json = """
        [{"id":"a","height":978928,"timestamp":1800000000,"tx_count":3000,"size":1},
         {"id":"b","height":978929,"timestamp":1800000600,"extras":{"x":1}},
         {"id":"b","height":978929,"timestamp":1800000600}]
        """
        let blocks = try ChainBlock.decodeEsploraBlocks(Data(json.utf8))
        XCTAssertEqual(blocks.map(\.height), [978_929, 978_928])
        XCTAssertEqual(blocks.first?.time, Date(timeIntervalSince1970: 1_800_000_600))
    }

    func testRefusesAnswerThatIsNotABlockList() {
        XCTAssertThrowsError(try ChainBlock.decodeEsploraBlocks(Data("<html>".utf8)))
    }

    func testIgnoresOutOfRangeTimestampsAndHandlesExtremeDatesSafely() throws {
        let json = """
        [{"height":100,"timestamp":1800000000},
         {"height":101,"timestamp":1e300},
         {"height":102,"timestamp":-500},
         {"height":103,"timestamp":9999999999999}]
        """
        let blocks = try ChainBlock.decodeEsploraBlocks(Data(json.utf8))
        XCTAssertEqual(blocks.map(\.height), [100])

        XCTAssertFalse(BlockConfirmation.ago(.distantPast, now: now).isEmpty)
        XCTAssertEqual(BlockConfirmation.ago(.distantFuture, now: now), "just now")
        XCTAssertNil(BlockConfirmation.minutesLate(sentAt: now, expected: .infinity, now: now, blocks: []))
        XCTAssertEqual(BlockConfirmation.dueText(sentAt: now, expected: .infinity, now: now), "")
        XCTAssertEqual(BlockConfirmation.dueText(sentAt: now, expected: 1e20, now: now), "in >1 y")
        XCTAssertEqual(BlockConfirmation.dueText(sentAt: now, expected: 1e300, now: now), "in >1 y")
        XCTAssertEqual(NewestBlocks.upcomingLabel(minutesSinceNewest: .nan, network: .bitcoin), "soon")
    }

    // MARK: - A payment waiting

    func testWaitingPaymentLeadsThenTheThreeNewestBlocks() {
        let model = BlockConfirmation(story: payment(minutesAgo: 4), blocks: chain(), now: now)
        XCTAssertEqual(model.scene, .strip)
        XCTAssertTrue(model.leads)
        XCTAssertEqual(model.items.map(\.id), ["tx", "h978929", "h978928", "h978927"])
        XCTAssertEqual(model.items.map(\.top), ["Yours", "978,929", "978,928", "978,927"])
        XCTAssertEqual(model.items[0].bottom, "in 6 min", "the waiting block's time to go is under it")
        XCTAssertFalse(model.items[0].bottomIsCaution)
        XCTAssertEqual(model.items[1].bottom, "4 min ago")
        XCTAssertEqual(model.title, "Waiting for a block")
        XCTAssertTrue(model.detail.hasPrefix("Expected by "))
        XCTAssertFalse(model.detail.contains("is next"), "the strip already shows the blocks")
        guard case .waiting(let fill) = model.items[0].kind else { return XCTFail("not waiting") }
        XCTAssertEqual(fill, 0.4, accuracy: 0.001)
    }

    func testOnlyIncomingAndVaultBlocksCarryTheirAmount() {
        let sent = BlockConfirmation(story: payment(minutesAgo: 4), blocks: chain(), now: now)
        XCTAssertNil(sent.items[0].mark, "a sent payment's bitcoin is leaving: its block stays plain")
        let received = BlockConfirmation(story: payment(minutesAgo: 4, wait: nil, incoming: true), blocks: chain(), now: now)
        XCTAssertEqual(received.items[0].mark, "47,800")
    }

    func testLatePaymentIsFullAndSaysSoInTheCautionColour() {
        let model = BlockConfirmation(story: payment(minutesAgo: 26), blocks: chain(), now: now)
        XCTAssertEqual(model.title, "Waiting for a block")
        XCTAssertEqual(model.items[0].bottom, "16 min late")
        XCTAssertTrue(model.items[0].bottomIsCaution)
        XCTAssertEqual(model.items[0].kind, .waiting(fill: 1))
        XCTAssertTrue(model.detail.hasPrefix("Not in block 978,929."))
    }

    private func blocks(minutesAgo: [Double], tip: UInt32 = 978_929) -> [ChainBlock] {
        minutesAgo.enumerated().map { index, minutes in
            ChainBlock(height: tip - UInt32(index), time: now.addingTimeInterval(-minutes * 60))
        }
    }

    /// On SHRINCSnet a five-minute wait is two blocks, so one block since
    /// is not enough to call the payment late, and two are.
    func testLateCountsBlocksAtTheNetworksBlockTime() {
        let sentAt = now.addingTimeInterval(-8 * 60)
        let interval = BitcoinNetwork.shrincsnet.blockInterval
        XCTAssertNil(BlockConfirmation.minutesLate(
            sentAt: sentAt, expected: 300, now: now, blocks: blocks(minutesAgo: [4, 9, 12]), blockInterval: interval
        ))
        XCTAssertEqual(BlockConfirmation.minutesLate(
            sentAt: sentAt, expected: 300, now: now, blocks: blocks(minutesAgo: [2, 5, 9]), blockInterval: interval
        ), 3)
        // With ten-minute blocks the same wait is one block, and one is enough.
        XCTAssertEqual(BlockConfirmation.minutesLate(
            sentAt: sentAt, expected: 300, now: now, blocks: blocks(minutesAgo: [4, 9, 12])
        ), 3)
    }

    func testPastDueWithNoBlockSinceIsDueNowNotLate() {
        // Sent 26 min ago, due in one block; the newest block is 30 min old.
        let model = BlockConfirmation(story: payment(minutesAgo: 26), blocks: blocks(minutesAgo: [30, 40, 50, 60]), now: now)
        XCTAssertEqual(model.items[0].bottom, "due now")
        XCTAssertFalse(model.items[0].bottomIsCaution)
        XCTAssertTrue(model.detail.hasPrefix("Expected by "))
        XCTAssertEqual(model.items[0].kind, .waiting(fill: 1))
    }

    func testLateOnlyOnceTheBlocksItWasDueInHaveCome() {
        // Due in two blocks (20 min), sent 26 min ago.
        let one = BlockConfirmation(story: payment(minutesAgo: 26, wait: 1200), blocks: blocks(minutesAgo: [4, 30, 40, 50]), now: now)
        XCTAssertEqual(one.items[0].bottom, "due now")
        XCTAssertFalse(one.items[0].bottomIsCaution)
        let two = BlockConfirmation(story: payment(minutesAgo: 26, wait: 1200), blocks: blocks(minutesAgo: [1, 4, 30, 40]), now: now)
        XCTAssertEqual(two.items[0].bottom, "6 min late")
        XCTAssertTrue(two.items[0].bottomIsCaution)
    }

    func testTheClockDecidesWhenEveryKnownBlockCameAfterIt() {
        // Due in six blocks, sent 80 min ago; all four known blocks are newer,
        // so more may have come than the list holds.
        let model = BlockConfirmation(story: payment(minutesAgo: 80, wait: 3600), blocks: blocks(minutesAgo: [2, 12, 25, 40]), now: now)
        XCTAssertEqual(model.items[0].bottom, "20 min late")
        XCTAssertTrue(model.items[0].bottomIsCaution)
    }

    func testWithNoBlocksKnownTheClockDecides() {
        let model = BlockConfirmation(story: payment(minutesAgo: 26), blocks: [], now: now)
        XCTAssertEqual(model.items[0].bottom, "16 min late")
        XCTAssertTrue(model.items[0].bottomIsCaution)
    }

    func testNotLateWithinAMinuteOfDue() {
        let model = BlockConfirmation(story: payment(minutesAgo: 10.5), blocks: chain(), now: now)
        XCTAssertFalse(model.items[0].bottomIsCaution)
    }

    func testPaymentOfUnknownTimingNeverFillsOrCallsItselfLate() {
        let model = BlockConfirmation(story: payment(minutesAgo: 300, wait: nil, incoming: true), blocks: chain(), now: now)
        XCTAssertEqual(model.title, "Pending")
        XCTAssertEqual(model.items[0].bottom, "")
        XCTAssertFalse(model.items[0].bottomIsCaution)
        XCTAssertEqual(model.items[0].kind, .waiting(fill: BlockConfirmation.unknownFillCeiling))
    }

    // MARK: - A payment in a block

    func testConfirmedPaymentKeepsItsIdentityAndJoinsTheChain() {
        let waiting = BlockConfirmation(story: payment(minutesAgo: 8), blocks: chain(), now: now)
        let landed = BlockConfirmation(
            story: payment(minutesAgo: 8, height: 978_930, confirmedMinutesAgo: 1), blocks: chain(tip: 978_930), now: now
        )
        XCTAssertEqual(landed.scene, .strip)
        XCTAssertFalse(landed.leads)
        XCTAssertEqual(landed.items.first?.id, waiting.items.first?.id, "the waiting block turns in place")
        XCTAssertEqual(landed.items.first?.kind, .yours)
        XCTAssertEqual(landed.title, "In block 978,930")
        XCTAssertFalse(landed.items[0].bottomIsCaution)
    }

    func testOurBlockShowsEvenBeforeTheServerListsIt() {
        let model = BlockConfirmation(
            story: payment(minutesAgo: 8, height: 978_930, confirmedMinutesAgo: 0), blocks: chain(tip: 978_929), now: now
        )
        XCTAssertEqual(model.items.map(\.id), ["tx", "h978929", "h978928", "h978927"])
        XCTAssertEqual(model.items[0].bottom, "just now")
    }

    func testNewerBlocksComeInAheadOfOurs() {
        let model = BlockConfirmation(
            story: payment(minutesAgo: 30, height: 978_930, incoming: true, confirmedMinutesAgo: 20),
            blocks: chain(tip: 978_932), now: now
        )
        XCTAssertEqual(model.items.map(\.id), ["h978932", "h978931", "tx", "h978929"])
        XCTAssertEqual(model.title, "In block 978,930")
        XCTAssertEqual(model.detail, "It counts toward your balance now. 2 blocks have come since.")
    }

    func testOncePastTheStripAPaymentSettles() {
        let threeOn = BlockConfirmation(
            story: payment(minutesAgo: 40, height: 978_930, incoming: true, confirmedMinutesAgo: 30),
            blocks: chain(tip: 978_933), now: now
        )
        XCTAssertEqual(threeOn.scene, .strip, "three blocks on, its block is still the oldest shown")
        let fourOn = BlockConfirmation(
            story: payment(minutesAgo: 50, height: 978_930, incoming: true, confirmedMinutesAgo: 40),
            blocks: chain(tip: 978_934), now: now
        )
        XCTAssertEqual(fourOn.scene, .settled)
        XCTAssertEqual(fourOn.title, "In block 978,930")
        XCTAssertTrue(fourOn.detail.hasPrefix("Settled "), "a settled payment says the date it landed")
    }

    func testAnOldPaymentSettlesEvenWithNoBlocksKnown() {
        let old = BlockConfirmation(
            story: payment(minutesAgo: 2_000, height: 900_000, confirmedMinutesAgo: 1_990), blocks: [], now: now
        )
        XCTAssertEqual(old.scene, .settled)
        let fresh = BlockConfirmation(
            story: payment(minutesAgo: 12, height: 978_930, confirmedMinutesAgo: 2), blocks: [], now: now
        )
        XCTAssertEqual(fresh.scene, .strip)
    }

    func testNoBlocksKnownStillSaysWhereThePaymentStands() {
        let model = BlockConfirmation(story: payment(minutesAgo: 4), blocks: [], now: now)
        XCTAssertEqual(model.items.map(\.id), ["tx"])
        XCTAssertFalse(model.detail.contains("is next"))
        XCTAssertTrue(model.detail.hasPrefix("Expected by "))
    }

    // MARK: - The vault

    private func vault(
        _ stage: BlockConfirmation.Vault.Stage, inHeight: UInt32? = nil, outHeight: UInt32? = nil, tries: UInt64 = 0
    ) -> BlockConfirmation.Story {
        let waiting = stage == .movingIn || stage == .movingOut
        return .vault(BlockConfirmation.Vault(
            stage: stage,
            sentAt: waiting ? now.addingTimeInterval(-120) : nil,
            expectedWait: waiting ? 600 : nil,
            inHeight: inHeight, outHeight: outHeight, tries: tries, expectedTries: 14_484_520,
            amount: 17_866
        ))
    }

    func testVaultJourneyKeepsEachBlockItsOwnIdentity() {
        let movingIn = BlockConfirmation(story: vault(.movingIn), blocks: chain(), now: now)
        XCTAssertEqual(movingIn.items[0].id, "in")
        XCTAssertEqual(movingIn.items[0].top, "Into vault")
        XCTAssertEqual(movingIn.items[0].mark, "17,866")
        XCTAssertEqual(movingIn.title, "Moving in")
        XCTAssertEqual(movingIn.items[0].bottom, "in 8 min")
        XCTAssertTrue(movingIn.detail.hasPrefix("Protected by about "))

        let protected = BlockConfirmation(story: vault(.protected, inHeight: 978_930), blocks: chain(tip: 978_930), now: now)
        XCTAssertEqual(protected.items[0].id, "in")
        XCTAssertEqual(protected.items[0].kind, .vault)
        XCTAssertEqual(protected.items[0].top, "Vault")
        XCTAssertEqual(protected.detail, "Locked by hashes in block 978,930. Only your 12 words can open it.")

        let searching = BlockConfirmation(story: vault(.searching, inHeight: 978_930, tries: 3_200_000), blocks: chain(tip: 978_930), now: now)
        XCTAssertEqual(searching.items.map(\.id), ["out", "in", "h978929", "h978928"])
        XCTAssertEqual(searching.items[0].kind, .searching)
        XCTAssertTrue(searching.detail.hasPrefix("3.2 million tries so far, about "), searching.detail)
        XCTAssertEqual(searching.title, "Searching")
        XCTAssertTrue(searching.detail.hasSuffix("Keep felt open."))

        let movingOut = BlockConfirmation(story: vault(.movingOut, inHeight: 978_930), blocks: chain(tip: 978_930), now: now)
        XCTAssertEqual(movingOut.items[0].id, "out")
        XCTAssertEqual(movingOut.items[1].kind, .mined, "the vault's block is ordinary once the bitcoin has left")
        XCTAssertEqual(movingOut.items[0].top, "Out of vault")

        let movedOut = BlockConfirmation(story: vault(.movedOut, inHeight: 978_930, outHeight: 978_931), blocks: chain(tip: 978_931), now: now)
        XCTAssertEqual(movedOut.items[0].id, "out")
        XCTAssertEqual(movedOut.items[0].kind, .yours)
        XCTAssertEqual(movedOut.title, "Back in your wallet")
    }

    func testTheVaultEndsOnItsGridWithACheckOnceItsBlockHasLeftTheStrip() {
        let three = BlockConfirmation(story: vault(.movedOut, inHeight: 978_927, outHeight: 978_930), blocks: chain(tip: 978_933), now: now)
        XCTAssertEqual(three.scene, .strip)
        let four = BlockConfirmation(story: vault(.movedOut, inHeight: 978_927, outHeight: 978_930), blocks: chain(tip: 978_934), now: now)
        XCTAssertEqual(four.scene, .checked)
        XCTAssertEqual(four.title, "Back in your wallet")
        XCTAssertEqual(four.detail, "Settled in block 978,930. This vault is used up.")
        let paid = BlockConfirmation(story: payment(minutesAgo: 60, height: 978_930), blocks: chain(tip: 978_934), now: now)
        XCTAssertEqual(paid.scene, .settled, "an ordinary payment keeps its green block")
    }

    func testTheCheckIsDrawnDownTheShortLegThenUpTheLongOne() {
        let order = CheckGrid.strokeOrder.sorted { $0.value < $1.value }.map { VaultGuardGridPosition.of($0.key) }
        XCTAssertEqual(order.count, 13)
        XCTAssertEqual(order.first?.column, 1, "it starts at the short leg's top")
        XCTAssertEqual(order.first?.row, 5)
        XCTAssertEqual(order.last?.column, 7, "it ends at the long leg's top")
        XCTAssertEqual(order.last?.row, 2)
        let lowest = order.max { $0.row < $1.row }
        XCTAssertEqual(lowest?.row, 7, "the turn at the bottom")
        XCTAssertTrue(zip(order, order.dropFirst()).allSatisfy { $0.column <= $1.column }, "left to right")
        XCTAssertLessThan(CheckGrid.landLength, 1, "the check is lit within a second of the block")
    }

    func testASpendBeingHandedToTheNetworkPromisesNoTimeYet() {
        let sending = BlockConfirmation(story: vault(.sending, inHeight: 978_930), blocks: chain(tip: 978_930), now: now)
        XCTAssertEqual(sending.items[0].id, "out", "the same block that waits once the server has it")
        XCTAssertEqual(sending.items[0].kind, .waiting(fill: 0))
        XCTAssertEqual(sending.title, "Sending")
        XCTAssertEqual(sending.items[0].bottom, "", "no time is promised yet")
    }

    func testTheVaultGuardsImmediatelyOnceProtected() {
        let fresh = BlockConfirmation(story: vault(.protected, inHeight: 978_930), blocks: chain(tip: 978_930), now: now)
        XCTAssertEqual(fresh.scene, .guarding(blocks: 0))
        XCTAssertEqual(fresh.detail, "Locked by hashes in block 978,930. Only your 12 words can open it.")
        let three = BlockConfirmation(story: vault(.protected, inHeight: 978_930), blocks: chain(tip: 978_933), now: now)
        XCTAssertEqual(three.scene, .guarding(blocks: 3))
        XCTAssertEqual(three.detail, "Locked by hashes since block 978,930, 3 blocks ago. Only your 12 words can open it.")
        let four = BlockConfirmation(story: vault(.protected, inHeight: 978_930), blocks: chain(tip: 978_934), now: now)
        XCTAssertEqual(four.scene, .guarding(blocks: 4))
        XCTAssertEqual(four.detail, "Locked by hashes since block 978,930, 4 blocks ago. Only your 12 words can open it.")
        let searching = BlockConfirmation(story: vault(.searching, inHeight: 978_930), blocks: chain(tip: 978_940), now: now)
        XCTAssertEqual(searching.scene, .strip, "the search always shows the strip")
    }

    func testSpokenSummaryNamesTheStageWhereItStandsAndTheBlocks() {
        let model = BlockConfirmation(story: payment(minutesAgo: 4), blocks: chain(), now: now)
        XCTAssertTrue(model.spoken.hasPrefix("Waiting for a block. Expected by "), model.spoken)
        XCTAssertTrue(model.spoken.contains("Yours, not in a block yet, in 6 min"), model.spoken)
        XCTAssertTrue(model.spoken.contains("Block 978,929, 4 min ago"))
    }

    // MARK: - Words

    func testAmountsOnABlockStayShort() {
        XCTAssertEqual(BlockConfirmation.compactAmount(8_400), "8,400")
        XCTAssertEqual(BlockConfirmation.compactAmount(99_999), "99,999")
        XCTAssertEqual(BlockConfirmation.compactAmount(250_000), "250k")
        XCTAssertEqual(BlockConfirmation.compactAmount(847_500), "847k")
        XCTAssertEqual(BlockConfirmation.compactAmount(1_250_000), "1.25M")
        XCTAssertEqual(BlockConfirmation.compactAmount(10_000_000), "10M")
        XCTAssertEqual(BlockConfirmation.compactAmount(210_000_000), "210M")
        XCTAssertEqual(BlockConfirmation.compactAmount(2_100_000_000_000_000), "2,100,000B")
    }

    /// A payment stuck for days rolls up to days, as `ago` does.
    func testLatenessRollsUpToDays() {
        XCTAssertEqual(BlockConfirmation.lateText(minutes: 16), "16 min late")
        XCTAssertEqual(BlockConfirmation.lateText(minutes: 47 * 60), "47 h late")
        XCTAssertEqual(BlockConfirmation.lateText(minutes: 71 * 60), "2 d late")
    }

    /// A block from another year says its year, or it reads as this one.
    func testASettledDateFromAnotherYearSaysItsYear() {
        let lastYear = Calendar.current.date(byAdding: .year, value: -1, to: now)!
        let year = String(Calendar.current.component(.year, from: lastYear))
        XCTAssertTrue(BlockConfirmation.settledDate(lastYear, now: now).contains(year))
        let thisYear = String(Calendar.current.component(.year, from: now))
        XCTAssertFalse(BlockConfirmation.settledDate(now.addingTimeInterval(-60), now: now).contains(thisYear))
    }

    func testTimesAreSaidToTheMinute() {
        XCTAssertEqual(BlockConfirmation.ago(now.addingTimeInterval(-30), now: now), "just now")
        XCTAssertEqual(BlockConfirmation.ago(now.addingTimeInterval(-61 * 60), now: now), "61 min ago")
        XCTAssertEqual(BlockConfirmation.ago(now.addingTimeInterval(-3 * 3600), now: now), "3 h ago")
        XCTAssertEqual(BlockConfirmation.dueText(sentAt: now, expected: 3600, now: now), "in 60 min")
        XCTAssertEqual(BlockConfirmation.dueText(sentAt: now, expected: 86_400, now: now), "in 24 h")
    }

    func testOldBlocksRollUpToDaysThenTheDate() {
        XCTAssertEqual(BlockConfirmation.ago(now.addingTimeInterval(-47 * 3600), now: now), "47 h ago")
        XCTAssertEqual(BlockConfirmation.ago(now.addingTimeInterval(-3 * 86_400), now: now), "3 d ago")
        let genesis = Date(timeIntervalSince1970: 1_296_688_602)
        XCTAssertEqual(
            BlockConfirmation.ago(genesis, now: now),
            genesis.formatted(.dateTime.day().month(.abbreviated).year())
        )
        XCTAssertFalse(BlockConfirmation.ago(genesis, now: now).contains("h ago"))
    }

    // MARK: - Home's newest blocks

    /// DESIGN.md: the upcoming block never says "late". It says "in ~N min",
    /// then "soon"; its liquid stops at 85%; Regtest says "next".
    func testUpcomingBlockNeverLate() {
        for minutes in stride(from: 0.0, through: 24 * 60, by: 0.5) {
            let label = NewestBlocks.upcomingLabel(minutesSinceNewest: minutes, network: .bitcoin)
            XCTAssertFalse(label.contains("late"), "\(minutes) min: \(label)")
            XCTAssertTrue(label == "soon" || label.hasPrefix("in ~"), "\(minutes) min: \(label)")
            XCTAssertLessThanOrEqual(NewestBlocks.upcomingFill(minutesSinceNewest: minutes, network: .bitcoin), 0.85)
        }
        XCTAssertEqual(NewestBlocks.upcomingLabel(minutesSinceNewest: 0, network: .bitcoin), "in ~10 min")
        // SHRINCSnet's blocks come every two and a half minutes.
        XCTAssertEqual(NewestBlocks.upcomingLabel(minutesSinceNewest: 1, network: .shrincsnet), "in ~2 min")
        XCTAssertEqual(NewestBlocks.upcomingLabel(minutesSinceNewest: 2, network: .shrincsnet), "soon")
        XCTAssertEqual(
            NewestBlocks.upcomingFill(minutesSinceNewest: 2.5, network: .shrincsnet),
            NewestBlocks.upcomingFill(minutesSinceNewest: 10, network: .bitcoin)
        )
        XCTAssertEqual(NewestBlocks.upcomingLabel(minutesSinceNewest: 3, network: .signet), "in ~7 min")
        XCTAssertEqual(NewestBlocks.upcomingLabel(minutesSinceNewest: 9.6, network: .bitcoin), "soon")
        XCTAssertEqual(NewestBlocks.upcomingLabel(minutesSinceNewest: 30, network: .regtest), "next")
        XCTAssertEqual(NewestBlocks.upcomingFill(minutesSinceNewest: 30, network: .regtest), 0)
        XCTAssertEqual(NewestBlocks.upcomingFill(minutesSinceNewest: 5, network: .bitcoin), 0.425, accuracy: 0.001)
    }

    func testNewestBlocksAreTheNextBlockThenTheThreeNewest() {
        let model = NewestBlocks(blocks: chain(), network: .bitcoin, now: now)
        XCTAssertEqual(model.items.map(\.id), ["h978930", "h978929", "h978928", "h978927"])
        XCTAssertEqual(model.items.map(\.top), ["978,930", "978,929", "978,928", "978,927"])
        XCTAssertEqual(model.items.map(\.bottom), ["in ~6 min", "4 min ago", "15 min ago", "23 min ago"])
        guard case .next(let fill) = model.items[0].kind else { return XCTFail("not the next block") }
        XCTAssertEqual(fill, 0.34, accuracy: 0.001)
        XCTAssertEqual(
            model.spoken,
            "Next block 978,930, in about 6 minutes. Block 978,929, 4 min ago. Block 978,928, 15 min ago. Block 978,927, 23 min ago."
        )
    }

    func testFoundBlockKeepsItsIdentityIntoTheChain() {
        let before = NewestBlocks(blocks: chain(), network: .bitcoin, now: now)
        let found = [ChainBlock(height: 978_930, time: now)] + chain()
        let after = NewestBlocks(blocks: found, network: .bitcoin, now: now)
        XCTAssertEqual(before.items[0].id, after.items[1].id)
        XCTAssertEqual(after.items[1].kind, .mined)
        XCTAssertEqual(after.items[1].bottom, "just now")
        XCTAssertEqual(after.items[0].id, "h978931")
    }

    func testTheOldestBlockLeavesOnePlaceAlongWithTheChain() {
        let before = NewestBlocks(blocks: chain(), network: .bitcoin, now: now)
        let found = [ChainBlock(height: 978_930, time: now)] + chain()
        let after = NewestBlocks(blocks: found, network: .bitcoin, now: now)
        let leaving = NewestBlocks.departures(from: before.items, to: after.items)
        XCTAssertEqual(leaving.map(\.item.id), ["h978927"])
        XCTAssertEqual(leaving.map(\.slot), [NewestBlocks.slots], "one place past the last slot")
    }

    func testSeveralBlocksFoundAtOnceLeaveTogetherAsFarAsTheChainMoves() {
        let before = NewestBlocks(blocks: chain(), network: .bitcoin, now: now)
        let found = (978_930...978_932).reversed().map { ChainBlock(height: UInt32($0), time: now) } + chain()
        let after = NewestBlocks(blocks: found, network: .bitcoin, now: now)
        let leaving = NewestBlocks.departures(from: before.items, to: after.items)
        XCTAssertEqual(leaving.map(\.item.id), ["h978929", "h978928", "h978927"])
        XCTAssertEqual(leaving.map(\.slot), [4, 5, 6])
    }

    func testBlocksWithNoneStayingFadeWhereTheyAre() {
        let before = NewestBlocks(blocks: chain(), network: .bitcoin, now: now)
        let far = (979_000...979_003).reversed().map { ChainBlock(height: UInt32($0), time: now) }
        let after = NewestBlocks(blocks: far, network: .bitcoin, now: now)
        let leaving = NewestBlocks.departures(from: before.items, to: after.items)
        XCTAssertEqual(leaving.map(\.slot), [0, 1, 2, 3])
    }

    func testPlaceholdersNeverLeaveAsBlocks() {
        let before = NewestBlocks(blocks: [], network: .bitcoin, now: now)
        let after = NewestBlocks(blocks: chain(), network: .bitcoin, now: now)
        XCTAssertTrue(NewestBlocks.departures(from: before.items, to: after.items).isEmpty)
    }

    func testNoBlocksYetIsFourQuietShapes() {
        let model = NewestBlocks(blocks: [], network: .bitcoin, now: now)
        XCTAssertEqual(model.items.map(\.id), ["p0", "p1", "p2", "p3"])
        XCTAssertEqual(model.items[0].kind, .placeholder(leading: true))
        XCTAssertTrue(model.items.allSatisfy { $0.top.isEmpty && $0.bottom.isEmpty })
        XCTAssertEqual(model.spoken, "Newest blocks, loading.")
    }

    func testNoBlocksWhenServerUnreachableSaysUnavailable() {
        let model = NewestBlocks(blocks: [], network: .bitcoin, now: now, serverUnreachable: true)
        XCTAssertEqual(model.items.map(\.id), ["p0", "p1", "p2", "p3"])
        XCTAssertEqual(model.spoken, "Newest blocks unavailable.")
    }

    func testNewestBlocksPlaceholdersAlwaysDrawAsBlocksEvenInTulip() {
        XCTAssertEqual(NewestBlocksStrip.faceTheme(for: .placeholder(leading: true), active: .tulip), .blocks)
        XCTAssertEqual(NewestBlocksStrip.faceTheme(for: .placeholder(leading: false), active: .tulip), .blocks)
        XCTAssertEqual(NewestBlocksStrip.faceTheme(for: .placeholder(leading: true), active: .blocks), .blocks)
        XCTAssertEqual(NewestBlocksStrip.faceTheme(for: .next(fill: 0.5), active: .tulip), .tulip)
        XCTAssertEqual(NewestBlocksStrip.faceTheme(for: .mined, active: .tulip), .tulip)
        XCTAssertEqual(NewestBlocksStrip.faceTheme(for: .next(fill: 0.5), active: .blocks), .blocks)
    }

    func testFreshRegtestChainFillsTheRestWithShapes() {
        let genesis = ChainBlock(height: 0, time: Date(timeIntervalSince1970: 1_296_688_602))
        let model = NewestBlocks(blocks: [genesis], network: .regtest, now: now)
        XCTAssertEqual(model.items.map(\.id), ["h1", "h0", "p2", "p3"])
        XCTAssertEqual(model.items[0].bottom, "next")
        XCTAssertTrue(model.spoken.hasPrefix("Next block 1, when it is mined. Block 0, "))
    }

    func testBlockStampedAheadIsJustIn() {
        let ahead = [ChainBlock(height: 978_930, time: now.addingTimeInterval(120))] + chain()
        let model = NewestBlocks(blocks: ahead, network: .bitcoin, now: now)
        XCTAssertEqual(model.items[0].bottom, "in ~10 min")
        XCTAssertEqual(model.items[1].bottom, "just now")
    }

    /// A level 80 search runs into the billions: it is said as billions, not thousands of millions.
    func testTriesAreSaidInBillionsPastABillion() {
        XCTAssertEqual(UInt64(640_000).millionsText, "640 thousand")
        XCTAssertEqual(UInt64(14_030_000).millionsText, "14.0 million")
        XCTAssertEqual(UInt64(3_080_100_000).millionsText, "3.1 billion")
    }

    /// All three petals in a Tulip bloom cell must wind in the same direction so
    /// overlapping petals never cancel out into transparent holes under non-zero fill.
    func testTulipBloomCellFillsPetalOverlapsWithoutHoles() {
        let rect = CGRect(x: 0, y: 0, width: 64, height: 64)
        let bloom = Tulip.bloomCell(in: rect)
        let s = rect.width * 1.05 / 36
        let leftOverlap = CGPoint(x: rect.midX - 4 * s, y: rect.midY + 11.5 * s)
        let rightOverlap = CGPoint(x: rect.midX + 4 * s, y: rect.midY + 11.5 * s)
        XCTAssertTrue(bloom.contains(leftOverlap, eoFill: false))
        XCTAssertTrue(bloom.contains(rightOverlap, eoFill: false))

        // The three-petal bloom is horizontally symmetric around rect.midX.
        for row in stride(from: 1.0, through: 63.0, by: 2.0) {
            for col in stride(from: 1.0, through: 31.0, by: 2.0) {
                let left = CGPoint(x: col, y: row)
                let right = CGPoint(x: rect.width - col, y: row)
                XCTAssertEqual(
                    bloom.contains(left, eoFill: false),
                    bloom.contains(right, eoFill: false),
                    "asymmetric fill at (\(col), \(row))"
                )
            }
        }
    }

    /// The open padlock on an empty vault tulip sits centered on the bud's axis
    /// and stays inside the bud's silhouette, matching the locked vault bud.
    func testTulipOpenPadlockIsCenteredInsideBud() {
        let rect = CGRect(x: 0, y: 0, width: 64, height: 64)
        let bud = Tulip.Bud().path(in: rect)
        let body = Tulip.LockBody(open: true).path(in: rect).boundingRect
        let shackle = Tulip.Shackle(open: true).path(in: rect).boundingRect

        XCTAssertEqual(body.midX, rect.midX, accuracy: 0.01)
        XCTAssertEqual(shackle.midX, rect.midX, accuracy: 0.01)

        // All four corners of the body and the shackle's arch stay inside the bud.
        let samplePoints = [
            CGPoint(x: body.minX, y: body.minY),
            CGPoint(x: body.maxX, y: body.minY),
            CGPoint(x: body.minX, y: body.maxY),
            CGPoint(x: body.maxX, y: body.maxY),
            CGPoint(x: shackle.midX, y: shackle.minY),
            CGPoint(x: shackle.minX, y: shackle.midY),
            CGPoint(x: shackle.maxX, y: shackle.midY),
        ]
        for point in samplePoints {
            XCTAssertTrue(bud.contains(point), "open padlock point \(point) falls outside bud")
        }
    }
}
