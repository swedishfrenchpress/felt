import SwiftUI
import XCTest
@testable import felt

/// The SHRINCS vault's picture: which leaves the comb shows, when each beat of
/// a signed spend lands, and what the vault does while it signs.
final class ShrincsUnfoldTests: XCTestCase {
    private typealias Unfold = ShrincsUnfold

    // MARK: - The comb's window

    func testTheFirstLeavesSitInTheirOwnSlots() {
        for leaf in 1...4 {
            let window = Unfold.window(leaf: leaf)
            XCTAssertEqual(window.start, 1)
            XCTAssertEqual(window.liveSlot, leaf - 1)
            XCTAssertFalse(window.hasAbove)
            XCTAssertTrue(window.hasBelow)
        }
    }

    func testTheWindowSlidesWithTheLiveLeafInTheFourthSlot() {
        for leaf in [5, 42, 120, 187] {
            let window = Unfold.window(leaf: leaf)
            XCTAssertEqual(window.start, leaf - 3)
            XCTAssertEqual(window.liveSlot, 3)
            XCTAssertTrue(window.hasAbove)
            XCTAssertTrue(window.hasBelow)
        }
    }

    func testTheWindowStopsAtTheEndOfTheSpine() {
        for leaf in 188...190 {
            let window = Unfold.window(leaf: leaf)
            XCTAssertEqual(window.start, 185)
            XCTAssertEqual(window.liveSlot, leaf - 185)
            XCTAssertFalse(window.hasBelow)
        }
        XCTAssertEqual(Unfold.window(leaf: 190).liveSlot, Unfold.visibleLeaves - 1)
    }

    func testNoLeafIsLiveOnceAllAreSpent() {
        let window = Unfold.window(leaf: 191)
        XCTAssertNil(window.liveSlot)
        XCTAssertEqual(window.start, 185)
    }

    func testTheWindowNeverMovesMoreThanOneLeafAtATime() {
        for leaf in 1..<190 {
            let step = Unfold.window(leaf: leaf + 1).start - Unfold.window(leaf: leaf).start
            XCTAssertTrue(step == 0 || step == 1, "Leaf \(leaf) to \(leaf + 1) moved the comb by \(step)")
        }
    }

    /// `auth_path` in `lib.rs`: one hash for the leaves after it, then every
    /// leaf before it. The last leaf has none after it.
    func testAProofIsAsLongAsItsLeafIsDeep() {
        XCTAssertEqual(Unfold.proofLength(leaf: 1), 1)
        XCTAssertEqual(Unfold.proofLength(leaf: 4), 4)
        XCTAssertEqual(Unfold.proofLength(leaf: 189), 189)
        XCTAssertEqual(Unfold.proofLength(leaf: 190), 189)
    }

    /// The two small counts beside the comb ("1–41", "…190") stand clear of
    /// every cell and line of the tree, at the largest size they are drawn.
    func testTheCountsBesideTheCombTouchNothing() {
        // caption2 is capped at xLarge in the picture: 13 pt, about 16 tall,
        // and "1–184" or "…190" fits in 40 points.
        let width: CGFloat = 40, height: CGFloat = 16
        let above = CGRect(x: Unfold.aboveCount.x - width, y: Unfold.aboveCount.y - height / 2, width: width, height: height)
        let below = CGRect(x: Unfold.belowCount.x, y: Unfold.belowCount.y - height / 2, width: width, height: height)

        func cell(_ center: CGPoint, _ side: CGFloat) -> CGRect {
            CGRect(x: center.x - side / 2, y: center.y - side / 2, width: side, height: side)
        }
        // Each cell at its largest: live, and grown as it turns the found colour.
        var cells = [cell(Unfold.statefulRoot, (Unfold.rootSide + 1.6) * 1.22)]
        var lines: [(CGPoint, CGPoint)] = [
            (CGPoint(x: Unfold.statefulRoot.x, y: Unfold.tee.y), CGPoint(x: Unfold.statefulRoot.x, y: Unfold.statefulRoot.y)),
            (Unfold.statefulRoot, Unfold.fork(0)),
        ]
        for slot in 0..<Unfold.visibleLeaves {
            let at = Unfold.leaf(CGFloat(slot))
            cells.append(cell(at, Unfold.liveLeafSide * 1.24))
            lines.append((Unfold.fork(CGFloat(slot)), CGPoint(x: at.x, y: at.y - 4.5)))
            if slot + 1 < Unfold.visibleLeaves {
                lines.append((Unfold.fork(CGFloat(slot)), Unfold.fork(CGFloat(slot + 1))))
            }
        }
        for (name, count) in [("above", above), ("below", below)] {
            XCTAssertGreaterThanOrEqual(count.minX, 0, "The count \(name) the comb starts inside the picture")
            for (index, rect) in cells.enumerated() {
                XCTAssertFalse(count.intersects(rect), "The count \(name) the comb covers cell \(index)")
            }
            for (index, line) in lines.enumerated() {
                let touches = (0...20).contains { step in
                    let u = CGFloat(step) / 20
                    return count.contains(CGPoint(x: line.0.x + (line.1.x - line.0.x) * u, y: line.0.y + (line.1.y - line.0.y) * u))
                }
                XCTAssertFalse(touches, "The count \(name) the comb crosses line \(index)")
            }
        }
    }

    /// At the accessibility sizes the signer's time goes under the heading.
    /// Side by side there, "Matched key" broke mid-word and "12.45 s" broke
    /// between its number and its unit.
    func testTheSignersTimeGoesUnderTheHeadingAtAccessibilitySizes() {
        XCTAssertFalse(ShrincsVaultPicture.stacksDuration(at: .large))
        XCTAssertFalse(ShrincsVaultPicture.stacksDuration(at: .xxxLarge))
        for size in [DynamicTypeSize.accessibility1, .accessibility3, .accessibility5] {
            XCTAssertTrue(ShrincsVaultPicture.stacksDuration(at: size), "\(size)")
        }
    }

    /// Below the accessibility sizes the widest heading and a long time sit
    /// side by side on the narrowest screen (375 points, less the page's 24
    /// on each side) without breaking either.
    @MainActor
    func testTheHeadingAndTheTimeFitSideBySideBelowTheAccessibilitySizes() {
        func width(_ view: some View) -> CGFloat {
            UIHostingController(rootView: view.environment(\.dynamicTypeSize, .xxxLarge))
                .sizeThatFits(in: CGSize(width: CGFloat.infinity, height: .infinity)).width
        }
        let heading = ["Protected", "Moving in", "Signing", "Found it", "Matched key", "Sending", "Confirmed"]
            .map { width(Text($0).cashuText(.title3)) }.max() ?? 0
        let time = width(Text(ShrincsVaultPicture.duration(12_450)).cashuText(.body).monospacedDigit())
        XCTAssertLessThanOrEqual(heading + 12 + time, 375 - 48)
    }

    // MARK: - The chains

    func testTheSampleIsAValidSignaturesDigits() {
        XCTAssertEqual(Unfold.sampleChainSteps.count, Unfold.chainCount)
        XCTAssertEqual(Unfold.sampleChainSteps.reduce(0, +), Unfold.chainStepsTotal)
        XCTAssertTrue(Unfold.sampleChainSteps.allSatisfy { (0...3).contains($0) })
        XCTAssertEqual(Unfold.digitInk.count, 4, "One ink for each digit a chain can have")
    }

    func testTheChainsStandInsideThePictureUnderTheComb() {
        let lowestLeaf = Unfold.leaf(CGFloat(Unfold.visibleLeaves - 1))
        XCTAssertGreaterThan(Unfold.chainTop, lowestLeaf.y + Unfold.liveLeafSide / 2, "The block clears the comb's last leaf")
        for index in 0..<Unfold.chainCount {
            let at = Unfold.chain(index)
            XCTAssertGreaterThanOrEqual(at.x - Unfold.chainSide / 2, 0)
            XCTAssertLessThanOrEqual(at.x + Unfold.chainSide / 2, Unfold.size.width)
            XCTAssertLessThanOrEqual(at.y + Unfold.chainSide / 2, Unfold.size.height)
        }
    }

    /// The leaf's connector drops straight down onto the block, whichever slot is live.
    /// The vault's empty screen shows the tree alone, cut off above the chains.
    func testTheTreeAloneHoldsTheWholeTreeAndNoneOfTheChains() {
        XCTAssertLessThan(Unfold.treeHeight, Unfold.chainTop)
        XCTAssertLessThan(Unfold.treeHeight, Unfold.size.height)
        for slot in 0..<Unfold.visibleLeaves {
            // A leaf at its largest: live, and grown as it turns the found colour.
            XCTAssertLessThan(Unfold.leaf(CGFloat(slot)).y + Unfold.liveLeafSide * 1.24 / 2, Unfold.treeHeight)
        }
        for cell in Unfold.fallback {
            XCTAssertLessThan(cell.center.y + Unfold.fallbackSide, Unfold.treeHeight)
        }
    }

    func testEveryLeafDropsStraightOntoTheBlock() {
        let left = Unfold.chain(0).x - Unfold.chainSide / 2
        let right = Unfold.chain(Unfold.chainColumns - 1).x + Unfold.chainSide / 2
        for slot in 0..<Unfold.visibleLeaves {
            let x = Unfold.leaf(CGFloat(slot)).x
            XCTAssertTrue((left...right).contains(x), "Slot \(slot)'s leaf is not over the block")
        }
    }

    func testTheFallbackIsTwoLayersOverFiveTrees() {
        XCTAssertEqual(Unfold.fallback.count, 25)
        XCTAssertEqual(Unfold.fallback.filter { $0.part == .layer1 }.count, 5)
        XCTAssertEqual(Unfold.fallback.filter { $0.part == .layer2 }.count, 5)
        XCTAssertEqual(Unfold.fallback.filter { $0.part == .trees }.count, 15)
        XCTAssertEqual(Unfold.fallback.filter(\.isTreeRoot).count, 5)
        // Signed from the bottom up: the trees, then each layer above them.
        XCTAssertLessThan(Unfold.fallbackSettle(.trees), Unfold.fallbackSettle(.layer1))
        XCTAssertLessThan(Unfold.fallbackSettle(.layer1), Unfold.fallbackSettle(.layer2))
    }

    // MARK: - The beats of a signed spend

    func testTheBeatsComeInOrder() {
        for leaf in [1, 2, 4, 60, 189, 190] {
            let t = Unfold.timeline(leaf: leaf)
            XCTAssertGreaterThan(t.foldStart, 0.3, "The digits show before the chains fold")
            XCTAssertLessThan(t.foldStart, t.leafTurn)
            XCTAssertLessThan(t.leafTurn, t.climbStart)
            XCTAssertLessThan(t.climbStart, t.climbEnd)
            XCTAssertLessThanOrEqual(t.rootTurn, t.climbEnd)
            XCTAssertLessThan(t.climbEnd, t.pairStart)
            XCTAssertLessThan(t.pairStart, t.keyBloom)
            XCTAssertLessThanOrEqual(t.keyBloom, t.pairEnd)
            XCTAssertLessThan(t.keyBloom, t.end)
        }
    }

    func testADeeperLeafTakesLongerToClimbButNeverLong() {
        let shallow = Unfold.timeline(leaf: 1), deep = Unfold.timeline(leaf: 190)
        XCTAssertLessThan(shallow.climbEnd - shallow.climbStart, deep.climbEnd - deep.climbStart)
        XCTAssertLessThanOrEqual(deep.climbEnd - deep.climbStart, 0.72)
        XCTAssertLessThan(deep.end, 3, "From signed to matched is under three seconds at the deepest slot")
    }

    func testTheUsualSpendMatchesItsKeyInAboutTwoSeconds() {
        // The fourth slot, where the live leaf sits for all but six of the 190 spends.
        let t = Unfold.timeline(leaf: 60)
        XCTAssertEqual(t.keyBloom, 1.89, accuracy: 0.02)
        XCTAssertEqual(t.end, 2.19, accuracy: 0.02)
    }

    func testEachMoveStaysShort() {
        XCTAssertLessThanOrEqual(Unfold.foldLength, 0.3)
        XCTAssertLessThanOrEqual(Unfold.turnLength, 0.3)
        XCTAssertLessThan(Unfold.unfoldLength + Unfold.unfoldStagger, 0.5, "The chains are all out within half a second")
        XCTAssertLessThan(Unfold.foldLength + Unfold.foldStagger, 0.5)
    }

    func testReduceMotionTurnsEverythingAtOnce() {
        for t in [Unfold.timeline(leaf: 4, reduceMotion: true), Unfold.fallbackTimeline(reduceMotion: true)] {
            XCTAssertEqual(t.keyBloom, 0)
            XCTAssertEqual(t.climbStart, 0)
            XCTAssertLessThanOrEqual(t.end, 0.2)
        }
    }

    func testTheVaultHoldsUntilThePictureHasPlayed() {
        let stateful = Unfold.holdAfterFound(path: .stateful(leaf: 4), reduceMotion: false)
        XCTAssertEqual(stateful, Unfold.timeline(leaf: 4).end + Unfold.foundHold, accuracy: 0.0001)
        let fallback = Unfold.holdAfterFound(path: .statelessFallback, reduceMotion: false)
        XCTAssertEqual(fallback, Unfold.fallbackTimeline().end + Unfold.foundHold, accuracy: 0.0001)
        let reduced = Unfold.holdAfterFound(path: .stateful(leaf: 4), reduceMotion: true)
        XCTAssertLessThan(reduced, 1, "With nothing to travel, the hold is short")
    }

    // MARK: - Runs and curves

    func testARunIsWalkedByDistance() {
        let run = Unfold.statefulRun
        XCTAssertEqual(Unfold.point(on: run, at: 0), Unfold.statefulRoot)
        XCTAssertEqual(Unfold.point(on: run, at: 1), Unfold.key)
        XCTAssertEqual(Unfold.point(on: run, at: -1), Unfold.statefulRoot)
        XCTAssertEqual(Unfold.point(on: run, at: 2), Unfold.key)
        // Half of 15 up, 88 across and 15 up is 59 along: 44 across the top.
        let half = Unfold.point(on: run, at: 0.5)
        XCTAssertEqual(half.y, Unfold.tee.y, accuracy: 0.0001)
        XCTAssertEqual(half.x, Unfold.statefulRoot.x + 44, accuracy: 0.0001)
    }

    func testTheTwoBranchesMeetUnderTheKey() {
        XCTAssertEqual(Unfold.statefulRun[2], Unfold.tee)
        XCTAssertEqual(Unfold.fallbackRun[2], Unfold.tee)
        XCTAssertEqual(Unfold.statefulRun.last, Unfold.fallbackRun.last)
    }

    func testAClimbStartsAtItsLeafAndEndsAtTheRoot() {
        for slot in 0..<Unfold.visibleLeaves {
            let run = Unfold.climb(slot: slot)
            XCTAssertEqual(run.first, Unfold.leaf(CGFloat(slot)))
            XCTAssertEqual(run.last, Unfold.statefulRoot)
            XCTAssertEqual(run.count, slot + 3, "The leaf, a fork for each slot up to the top, and the root")
        }
    }

    func testTheCurvesStartAndEndAtRest() {
        XCTAssertEqual(Unfold.quickOut(0), 0)
        XCTAssertEqual(Unfold.quickOut(1), 1)
        XCTAssertEqual(Unfold.quickOut(-3), 0)
        XCTAssertEqual(Unfold.quickOut(.infinity), 1)
        XCTAssertGreaterThan(Unfold.quickOut(0.2), 0.5, "A quick start")
        XCTAssertEqual(Unfold.glide(0), 0)
        XCTAssertEqual(Unfold.glide(0.5), 0.5, accuracy: 0.0001)
        XCTAssertEqual(Unfold.glide(1), 1)
        XCTAssertEqual(Unfold.lift(.infinity), 0)
    }

    // MARK: - The flicker

    func testTheFlickerHoldsForOneIntervalThenChanges() {
        let interval = Unfold.flickerInterval(reduceMotion: false)
        let start = Date(timeIntervalSinceReferenceDate: 1_000 * interval)
        let a = Unfold.flicker(at: start.addingTimeInterval(interval * 0.1), among: 64, count: 12, reduceMotion: false)
        let b = Unfold.flicker(at: start.addingTimeInterval(interval * 0.9), among: 64, count: 12, reduceMotion: false)
        let c = Unfold.flicker(at: start.addingTimeInterval(interval * 1.1), among: 64, count: 12, reduceMotion: false)
        XCTAssertEqual(a.count, 12)
        XCTAssertEqual(a, b)
        XCTAssertNotEqual(a, c)
        XCTAssertTrue(a.allSatisfy { (0..<64).contains($0) })
    }

    func testTheFlickerIsFiveTimesSlowerUnderReduceMotion() {
        XCTAssertEqual(Unfold.flickerInterval(reduceMotion: true), Unfold.flickerInterval(reduceMotion: false) * 5, accuracy: 0.0001)
    }

    func testTheFlickerNeverAsksForMoreCellsThanThereAre() {
        XCTAssertEqual(Unfold.flicker(at: Date(), among: 5, count: 12, reduceMotion: false).count, 5)
        XCTAssertTrue(Unfold.flicker(at: Date(), among: 0, count: 12, reduceMotion: false).isEmpty)
    }

    // MARK: - The vault while it signs

    /// A spend that is not yet signed can be stopped; the vault goes back to protected.
    @MainActor
    func testASpendCanBeStoppedBeforeItIsSigned() async {
        let vault = ShrincsVaultController(initial: .testnetSample, isLive: false)
        vault.signAndMoveBack(reduceMotion: true)
        XCTAssertEqual(vault.state.stage, .signing(path: .stateful(leaf: 1)))
        XCTAssertEqual(vault.signingStep, .preparing)
        vault.cancelSigning()
        XCTAssertEqual(vault.state.stage, .protected)
    }

    /// Once a spend is signed it is sent, so Cancel does nothing: the vault
    /// must not fall back to protected with its payment already spent.
    @MainActor
    func testASignedSpendCannotBeStopped() async {
        var state = ShrincsVaultState.testnetSample
        state.stage = .signing(path: .stateful(leaf: 1))
        let vault = ShrincsVaultController(
            initial: state, isLive: false,
            signingStep: .found(chainSteps: ShrincsUnfold.sampleChainSteps)
        )
        vault.cancelSigning()
        XCTAssertEqual(vault.state.stage, .signing(path: .stateful(leaf: 1)))
        XCTAssertTrue(vault.signingStep.isFound)
    }

    /// A spend already sent keeps naming the leaf that signed it, though that
    /// leaf was marked spent the moment it signed and the vault's next leaf
    /// has moved on. Mainnet's swap back reads the path from here.
    func testASentSpendNamesTheLeafThatSignedIt() {
        var state = ShrincsVaultState.testnetSample
        state.nextLeaf = 6
        state.stage = .confirming(path: .stateful(leaf: 5))
        XCTAssertEqual(state.sentSpendPath, .stateful(leaf: 5))
        state.stage = .confirmed(path: .stateful(leaf: 5))
        XCTAssertEqual(state.sentSpendPath, .stateful(leaf: 5))
        // Opened again with the spend still on its way: the leaf before the next.
        state.stage = .loading
        XCTAssertEqual(state.sentSpendPath, .stateful(leaf: 5))
        state.nextLeaf = 191
        state.stage = .empty
        XCTAssertEqual(state.sentSpendPath, .stateful(leaf: 190))
    }

    /// The catalogue's vault passes through each step in order and comes out signed.
    @MainActor
    func testTheDemoVaultSignsStepByStep() async throws {
        let vault = ShrincsVaultController(initial: .testnetSample, isLive: false)
        vault.signAndMoveBack(reduceMotion: true)
        var seen: [ShrincsSigningStep] = [vault.signingStep]
        let deadline = Date().addingTimeInterval(4)
        while !vault.signingStep.isFound, Date() < deadline {
            try await Task.sleep(for: .milliseconds(40))
            if seen.last != vault.signingStep { seen.append(vault.signingStep) }
        }
        XCTAssertEqual(seen, [.preparing, .grinding, .found(chainSteps: ShrincsUnfold.sampleChainSteps)])
        vault.resetAfterConfirm()
    }

    // MARK: - Waiting for the network

    func testTheLightClimbsEveryFewSecondsUntilLiquidConfirms() {
        XCTAssertNil(Unfold.pulse(at: 0.2, lit: nil), "Nothing climbs the moment it is sent")
        let first = Unfold.pulse(at: Unfold.pulseFirst + Unfold.pulseClimb / 2, lit: nil)
        XCTAssertEqual(first?.along ?? -1, 0.5, accuracy: 0.001)
        XCTAssertEqual(first?.later, false)
        XCTAssertNil(Unfold.pulse(at: Unfold.pulseFirst + Unfold.pulseClimb + 0.1, lit: nil), "It rests between climbs")
        XCTAssertNotNil(Unfold.pulse(at: Unfold.pulseFirst + Unfold.pulseEvery + 0.1, lit: nil))
    }

    func testLiquidsLightNeverStartsHalfwayUpAClimb() {
        // Confirmed in the middle of a climb: its own climb waits for that one to end.
        let midClimb = Unfold.pulseFirst + Unfold.pulseEvery + 0.7
        let start = Unfold.litStart(confirmedAt: midClimb)
        XCTAssertEqual(start, Unfold.pulseFirst + Unfold.pulseEvery + Unfold.pulseClimb, accuracy: 0.0001)
        // Confirmed while the light rests: it climbs at once.
        let resting = Unfold.pulseFirst + Unfold.pulseClimb + 0.3
        XCTAssertEqual(Unfold.litStart(confirmedAt: resting), resting)
        // No climb of the waiting light is under way while Liquid's climbs.
        for t in stride(from: start, to: start + Unfold.pulseClimb, by: 0.05) {
            XCTAssertNil(Unfold.pulse(at: t, lit: start), "At \(t)")
        }
    }

    func testTheLightSlowsOnceLiquidHasTheSpend() {
        let lit = 7.0
        XCTAssertNil(Unfold.pulse(at: lit + Unfold.pulseEvery + 0.1, lit: lit), "No climb where one would have come before")
        let later = Unfold.pulse(at: lit + Unfold.pulseEveryLater + 0.2, lit: lit)
        XCTAssertEqual(later?.later, true)
        XCTAssertEqual(Unfold.nextPulse(after: lit + 0.1, lit: lit), lit + Unfold.pulseEveryLater, accuracy: 0.0001)
        XCTAssertEqual(Unfold.nextPulse(after: 1, lit: nil), Unfold.pulseFirst + Unfold.pulseEvery, accuracy: 0.0001)
    }

    func testTheLightsCurveIsTheStrongEaseInOut() {
        XCTAssertEqual(Unfold.climbCurve(0), 0)
        XCTAssertEqual(Unfold.climbCurve(1), 1)
        // It leans late: past halfway by the middle of its time.
        XCTAssertEqual(Unfold.climbCurve(0.5), 0.6, accuracy: 0.02)
        let samples = stride(from: 0.0, through: 1.0, by: 0.05).map(Unfold.climbCurve)
        XCTAssertEqual(samples, samples.sorted(), "It never goes back down the path")
        // cubic-bezier(0.77, 0, 0.175, 1) starts slowly and lands softly.
        XCTAssertLessThan(Unfold.climbCurve(0.2), 0.08)
        XCTAssertGreaterThan(Unfold.climbCurve(0.8), 0.92)
    }

    func testTheSignedPathRunsFromTheLeafThroughItsRootToTheKey() {
        for slot in 0..<Unfold.visibleLeaves {
            let path = Unfold.signedPath(slot: slot, stateless: false)
            XCTAssertEqual(path.first, Unfold.leaf(CGFloat(slot)))
            XCTAssertEqual(path.last, Unfold.key)
            XCTAssertTrue(path.contains(Unfold.statefulRoot))
            let root = Unfold.rootShare(slot: slot, stateless: false)
            XCTAssertGreaterThan(root, 0)
            XCTAssertLessThan(root, 1)
        }
        XCTAssertEqual(Unfold.signedPath(slot: 0, stateless: true).first, Unfold.fallbackRoot)
    }
}
