import CoreGraphics
import Foundation

/// Where a spend is while the vault signs it, for the picture on the vault screen.
enum ShrincsSigningStep: Equatable {
    /// Getting what the spend needs: where it pays, and the payment it spends.
    case preparing
    /// The signer is running on this iPhone.
    case grinding
    /// Signed, and checked on this iPhone. For a stateful spend, how far the
    /// iPhone walked each of the 64 hash chains: 0 to 3 each, 140 in all.
    /// Empty for the stateless fallback, which has no single set of chains.
    case found(chainSteps: [Int])

    var isFound: Bool {
        if case .found = self { true } else { false }
    }
}

/// The SHRINCS vault's picture, worked out apart from its drawing: where each
/// cell sits, which leaves the comb shows, and when each beat of a spend lands.
///
/// The picture is the key at the top, the stateful comb of one-time leaves on
/// the left and the stateless fallback on the right. When a spend is signed
/// the leaf opens: its 64 hash chains come out of it and hang from it while
/// the iPhone works, then fold back into it, and the leaf's hash climbs the
/// spine, meets the fallback branch's hash and matches the key. The user
/// picked it (Unfold) from the readings in `dev/prototypes/shrincs-visuals`;
/// DESIGN.md §5 "SHRINCS vault picture" and §6 "Leaf unfold" describe it.
/// `ShrincsUnfoldTests` pins the values.
enum ShrincsUnfold {

    // MARK: - The picture's own space

    /// The picture is drawn 345 points wide and 200 tall, and scaled down as
    /// one piece on a narrower screen.
    static let size = CGSize(width: 345, height: 200)

    /// The key everything is checked against, as one cell.
    static let key = CGPoint(x: 180, y: 14)
    /// The roots of the two branches the key commits to.
    static let statefulRoot = CGPoint(x: 92, y: 44)
    static let fallbackRoot = CGPoint(x: 256, y: 44)
    /// Where the two branches' connectors meet under the key.
    static let tee = CGPoint(x: 180, y: 29)

    static let keySide: CGFloat = 11
    static let rootSide: CGFloat = 9
    static let leafSide: CGFloat = 9
    static let liveLeafSide: CGFloat = 11

    /// How many leaves of the comb are drawn at once.
    static let visibleLeaves = 6

    /// Where the spine forks at slot `slot` of the comb, counted from the top.
    static func fork(_ slot: CGFloat) -> CGPoint {
        CGPoint(x: statefulRoot.x + slot * 11, y: statefulRoot.y + 11 + slot * 15.5)
    }

    /// The leaf that hangs off that fork.
    static func leaf(_ slot: CGFloat) -> CGPoint {
        CGPoint(x: statefulRoot.x - 17 + slot * 11, y: statefulRoot.y + 17 + slot * 15.5)
    }

    /// Where the count of leaves above the comb ("1–41") ends: its trailing
    /// edge, centred on this height. Beside the stateful root, level with it,
    /// so it clears the top leaf and the line out to it.
    static let aboveCount = CGPoint(x: statefulRoot.x - 9, y: statefulRoot.y)
    /// Where the count of leaves below the comb ("…190") starts: its leading
    /// edge, centred on this height.
    static var belowCount: CGPoint {
        let last = fork(CGFloat(visibleLeaves - 1))
        return CGPoint(x: last.x + 8, y: last.y + 10)
    }

    /// The way a branch root's hash travels to the key, along its connector.
    static let statefulRun = [statefulRoot, CGPoint(x: statefulRoot.x, y: tee.y), tee, key]
    static let fallbackRun = [fallbackRoot, CGPoint(x: fallbackRoot.x, y: tee.y), tee, key]

    /// The way a leaf's hash climbs from slot `slot` up the spine to the stateful root.
    static func climb(slot: Int) -> [CGPoint] {
        var run = [leaf(CGFloat(slot))]
        for step in stride(from: slot, through: 0, by: -1) { run.append(fork(CGFloat(step))) }
        run.append(statefulRoot)
        return run
    }

    // MARK: The 64 chains

    static let chainCount = 64
    static let chainColumns = 16
    static let chainSide: CGFloat = 5.6
    private static let chainPitch: CGFloat = 10
    private static let chainFirstRow: CGFloat = 163

    /// Where chain `index` stands once it is out of the leaf: a block of 16
    /// by 4 under the comb, so every leaf of the comb drops straight onto it.
    static func chain(_ index: Int) -> CGPoint {
        CGPoint(
            x: leaf(0).x + CGFloat(index % chainColumns) * chainPitch,
            y: chainFirstRow + CGFloat(index / chainColumns) * chainPitch
        )
    }

    /// The top edge of the block of chains.
    static let chainTop: CGFloat = chainFirstRow - chainSide / 2

    /// The tree alone: the picture's height without the band under the comb
    /// that the chains come out into. For a screen where nothing is signed.
    static let treeHeight: CGFloat = 152

    /// How dark a chain's cell is for each digit of the signature: the
    /// further the iPhone walked the chain, the darker.
    static let digitInk: [Double] = [0.22, 0.45, 0.72, 1]

    /// The digits of a real SHRINCS_L signature (leaf 1 of the key made from
    /// the seed in `lib.rs`'s own tests), for the catalogue and the demo,
    /// where nothing is signed.
    static let sampleChainSteps: [Int] = [
        2, 3, 2, 2, 3, 1, 2, 2, 2, 2, 3, 2, 3, 3, 1, 1,
        2, 0, 1, 1, 2, 3, 1, 2, 2, 3, 1, 2, 2, 1, 2, 3,
        3, 2, 2, 3, 3, 3, 1, 2, 2, 3, 3, 3, 3, 3, 2, 3,
        1, 1, 1, 2, 2, 3, 3, 3, 3, 3, 2, 2, 3, 2, 3, 3,
    ]

    /// The digits a signature must add up to (`SWN` in `lib.rs`), which leaves
    /// Liquid 3 × 64 − 140 = 52 chain steps to finish.
    static let chainStepsTotal = 140

    // MARK: The stateless fallback

    /// What a cell of the fallback's block stands for, in the order it is signed.
    enum FallbackPart: Int, CaseIterable {
        /// The five FORS trees.
        case trees
        /// The two signing layers over them.
        case layer1, layer2
    }

    struct FallbackCell: Equatable {
        let part: FallbackPart
        /// Its place within its part, for the order the part settles in.
        let order: Int
        let center: CGPoint
        /// The top row of the trees: their five roots.
        let isTreeRoot: Bool
    }

    static let fallbackSide: CGFloat = 7

    /// The fallback's block under its root: two rows for the two signing
    /// layers (the second on top, nearest the root), then three rows for the
    /// five FORS trees.
    static let fallback: [FallbackCell] = {
        let columns = 5
        let pitchX: CGFloat = 12.5, pitchY: CGFloat = 11.5
        let left = fallbackRoot.x - CGFloat(columns - 1) * pitchX / 2
        let top = fallbackRoot.y + 20
        var cells: [FallbackCell] = []
        for (row, part) in [FallbackPart.layer2, .layer1].enumerated() {
            for column in 0..<columns {
                cells.append(FallbackCell(
                    part: part, order: column,
                    center: CGPoint(x: left + CGFloat(column) * pitchX, y: top + CGFloat(row) * pitchY),
                    isTreeRoot: false
                ))
            }
        }
        let treesTop = top + 2 * pitchY + 5
        for row in 0..<3 {
            for column in 0..<columns {
                cells.append(FallbackCell(
                    part: .trees, order: row * columns + column,
                    center: CGPoint(x: left + CGFloat(column) * pitchX, y: treesTop + CGFloat(row) * pitchY),
                    isTreeRoot: row == 0
                ))
            }
        }
        return cells
    }()

    // MARK: - The comb's window

    /// Which of the 190 leaves the comb shows, and where the live one sits.
    struct Window: Equatable {
        /// The number of the leaf in the top slot.
        let start: Int
        /// The slot of the live leaf. None once all 190 are spent.
        let liveSlot: Int?
        /// Leaves above the window, and below it.
        let hasAbove: Bool
        let hasBelow: Bool
    }

    /// The comb slides so the live leaf sits in the fourth slot, except at
    /// the two ends of the spine.
    static func window(leaf: Int) -> Window {
        let last = ShrincsVaultState.maxStatefulLeaves
        let lastStart = last - visibleLeaves + 1
        if leaf > last { return Window(start: lastStart, liveSlot: nil, hasAbove: true, hasBelow: false) }
        if leaf <= 4 { return Window(start: 1, liveSlot: max(leaf, 1) - 1, hasAbove: false, hasBelow: true) }
        if leaf >= lastStart + 3 { return Window(start: lastStart, liveSlot: leaf - lastStart, hasAbove: true, hasBelow: false) }
        return Window(start: leaf - 3, liveSlot: 3, hasAbove: true, hasBelow: true)
    }

    /// How many hashes prove a leaf belongs to the stateful root: one
    /// standing for all the leaves after it, then each leaf before it
    /// (`auth_path` in `lib.rs`). The last leaf has none after it.
    static func proofLength(leaf: Int) -> Int {
        let last = ShrincsVaultState.maxStatefulLeaves
        return min(max(leaf, 1), last - 1)
    }

    // MARK: - When each beat lands

    /// The beats of a signed spend, in seconds after it is signed.
    struct Timeline: Equatable {
        /// The chains start folding into the leaf. Before it they show their digits.
        var foldStart: TimeInterval
        /// The leaf turns the found colour.
        var leafTurn: TimeInterval
        /// The leaf's hash leaves it, and reaches the branch's root. For the
        /// fallback, the block's signing layers settle here.
        var climbStart: TimeInterval
        var climbEnd: TimeInterval
        /// The branch's root turns.
        var rootTurn: TimeInterval
        /// The root's hash and the other branch's travel to the key together.
        var pairStart: TimeInterval
        var pairEnd: TimeInterval
        /// The key turns: the spend matches it.
        var keyBloom: TimeInterval
        /// Everything has settled.
        var end: TimeInterval
    }

    /// How long one chain takes to fold into the leaf, and how much later
    /// the last column starts than the first.
    static let foldLength: TimeInterval = 0.3
    static let foldStagger: TimeInterval = 0.12
    /// How long the chains take to come out of the leaf, and how much later
    /// the farthest starts than the nearest.
    static let unfoldLength: TimeInterval = 0.34
    static let unfoldStagger: TimeInterval = 0.11
    /// How long a cell takes to turn the found colour.
    static let turnLength: TimeInterval = 0.22
    /// How long the key matched stays on screen before the vault says Sending.
    static let foundHold: TimeInterval = 0.9
    /// The same hold under Reduce Motion, where nothing has to travel first.
    static let reducedFoundHold: TimeInterval = 0.4

    /// A stateful spend from `leaf`. Under Reduce Motion nothing travels, so
    /// every cell turns at once.
    static func timeline(leaf: Int, reduceMotion: Bool = false) -> Timeline {
        guard !reduceMotion else { return .atOnce }
        let slot = window(leaf: leaf).liveSlot ?? 0
        let foldStart = 0.5
        let leafTurn = foldStart + 0.26
        let climbStart = leafTurn + 0.12
        let climbEnd = climbStart + min(max(0.3 + length(of: climb(slot: slot)) / 300, 0.38), 0.72)
        let pairStart = climbEnd + 0.05
        let pairEnd = pairStart + 0.42
        let keyBloom = pairEnd - 0.05
        return Timeline(
            foldStart: foldStart, leafTurn: leafTurn, climbStart: climbStart, climbEnd: climbEnd,
            rootTurn: climbEnd - 0.05, pairStart: pairStart, pairEnd: pairEnd,
            keyBloom: keyBloom, end: keyBloom + 0.3
        )
    }

    /// A spend by the stateless fallback: its block settles part by part,
    /// then its root's hash meets the stateful root's at the key.
    static func fallbackTimeline(reduceMotion: Bool = false) -> Timeline {
        guard !reduceMotion else { return .atOnce }
        return Timeline(
            foldStart: 0, leafTurn: 0, climbStart: 0.12, climbEnd: 0.4,
            rootTurn: 0.44, pairStart: 0.5, pairEnd: 0.92,
            keyBloom: 0.87, end: 1.17
        )
    }

    /// When each part of the fallback's block settles, after it is signed.
    static func fallbackSettle(_ part: FallbackPart) -> TimeInterval {
        switch part {
        case .trees: 0
        case .layer1: 0.12
        case .layer2: 0.24
        }
    }

    /// From the spend being signed to the vault moving on to Sending: the
    /// picture plays through to the key, then holds. The spend itself is
    /// never held for this; it is sent as soon as it is signed.
    static func holdAfterFound(path: ShrincsPath, reduceMotion: Bool) -> TimeInterval {
        let timeline: Timeline = switch path {
        case .stateful(let leaf): self.timeline(leaf: leaf, reduceMotion: reduceMotion)
        case .statelessFallback: fallbackTimeline(reduceMotion: reduceMotion)
        }
        return timeline.end + (reduceMotion ? reducedFoundHold : foundHold)
    }

    // MARK: - Curves

    /// A strong ease-out, cubic-bezier(0.23, 1, 0.32, 1) near enough: a quick
    /// start that settles long. The curve the vault's found cells light on.
    static func quickOut(_ t: Double) -> Double {
        1 - pow(1 - min(max(t, 0), 1), 4)
    }

    /// An ease-in-out, for something already on screen travelling from one
    /// place to another: the leaf's hash up the spine, and on to the key.
    static func glide(_ t: Double) -> Double {
        let t = min(max(t, 0), 1)
        return t < 0.5 ? 2 * t * t : 1 - pow(-2 * t + 2, 2) / 2
    }

    /// A rise and a settle, 0 outside its span: the copy reading's lift.
    static func lift(_ t: Double) -> Double {
        FeltMotion.CopyReading.lift(t)
    }

    // MARK: - Runs

    static func length(of run: [CGPoint]) -> CGFloat {
        zip(run, run.dropFirst()).reduce(0) { $0 + hypot($1.1.x - $1.0.x, $1.1.y - $1.0.y) }
    }

    /// The point `progress` of the way along a run, by distance.
    static func point(on run: [CGPoint], at progress: Double) -> CGPoint {
        guard let first = run.first, let last = run.last else { return .zero }
        var left = CGFloat(min(max(progress, 0), 1)) * length(of: run)
        for (from, to) in zip(run, run.dropFirst()) {
            let span = hypot(to.x - from.x, to.y - from.y)
            if left <= span {
                let share = span > 0 ? left / span : 0
                return CGPoint(x: from.x + (to.x - from.x) * share, y: from.y + (to.y - from.y) * share)
            }
            left -= span
        }
        return run.count > 1 ? last : first
    }

    // MARK: - Waiting for the network

    /// While a sent spend waits, a light climbs the path it signed, from the
    /// leaf to the key: every `pulseEvery` until Liquid confirms it, then
    /// every `pulseEveryLater` while SideSwap does its part. Liquid's
    /// confirmation is the same light in the found colour, climbing once to
    /// stay; it never starts halfway through a climb.
    static let pulseClimb: TimeInterval = 1.8
    static let pulseFirst: TimeInterval = 0.5
    static let pulseEvery: TimeInterval = 3.2
    static let pulseEveryLater: TimeInterval = 6.8
    /// The key's ripple, when the found colour reaches it.
    static let rippleLength: TimeInterval = 0.9
    /// The step ring answers the key's ripple this long after it.
    static let ringAnswer: TimeInterval = 0.3

    /// The light's tail: five pieces, each longer and fainter, as shares of the path.
    static let pulseTail: [(length: Double, alpha: Double)] = [
        (0.04, 0.85), (0.07, 0.69), (0.10, 0.53), (0.13, 0.37), (0.16, 0.21),
    ]

    /// The path a spend signed, from its leaf to the key.
    static func signedPath(slot: Int, stateless: Bool) -> [CGPoint] {
        stateless ? fallbackRun : climb(slot: slot) + statefulRun.dropFirst()
    }

    /// How far along `signedPath` its branch root sits: the light glints it there.
    static func rootShare(slot: Int, stateless: Bool) -> Double {
        guard !stateless else { return 0 }
        let whole = length(of: signedPath(slot: slot, stateless: false))
        return whole > 0 ? Double(length(of: climb(slot: slot)) / whole) : 0
    }

    /// Where the light is, `t` seconds after the spend was sent: how far up
    /// the path its head has got, 0 to 1, or nil between climbs. `lit` is
    /// when Liquid's own climb began, if it has; after it the climbs are
    /// slower and `later`. The confirmation's climb itself is not one of these.
    static func pulse(at t: TimeInterval, lit: TimeInterval?) -> (head: Double, along: Double, later: Bool)? {
        if let lit, t >= lit {
            let since = t - lit
            let k = (since / pulseEveryLater).rounded(.down)
            guard k >= 1 else { return nil }
            let along = (since - k * pulseEveryLater) / pulseClimb
            return along < 1 ? (climbCurve(along), along, true) : nil
        }
        guard t >= pulseFirst else { return nil }
        let start = pulseFirst + ((t - pulseFirst) / pulseEvery).rounded(.down) * pulseEvery
        let along = (t - start) / pulseClimb
        return along < 1 ? (climbCurve(along), along, false) : nil
    }

    /// When Liquid's climb starts, for a confirmation `t` seconds after the
    /// spend was sent: then, or as the climb under way ends.
    static func litStart(confirmedAt t: TimeInterval) -> TimeInterval {
        guard t >= pulseFirst else { return t }
        let start = pulseFirst + ((t - pulseFirst) / pulseEvery).rounded(.down) * pulseEvery
        return t < start + pulseClimb ? start + pulseClimb : t
    }

    /// When the next climb starts after `t`, so the picture's clock can rest between them.
    static func nextPulse(after t: TimeInterval, lit: TimeInterval?) -> TimeInterval {
        if let lit, t >= lit {
            let k = max(((t - lit) / pulseEveryLater).rounded(.up), 1)
            return lit + k * pulseEveryLater
        }
        guard t >= pulseFirst else { return pulseFirst }
        return pulseFirst + ((t - pulseFirst) / pulseEvery).rounded(.up) * pulseEvery
    }

    /// The light's curve: a strong ease-in-out, cubic-bezier(0.77, 0, 0.175, 1).
    static func climbCurve(_ t: Double) -> Double {
        bezier(t, 0.77, 0, 0.175, 1)
    }

    /// A CSS cubic-bezier from (0, 0) to (1, 1), solved for x by halving.
    static func bezier(_ x: Double, _ x1: Double, _ y1: Double, _ x2: Double, _ y2: Double) -> Double {
        guard x > 0 else { return 0 }
        guard x < 1 else { return 1 }
        func at(_ t: Double, _ a: Double, _ b: Double) -> Double {
            let u = 1 - t
            return 3 * u * u * t * a + 3 * u * t * t * b + t * t * t
        }
        var low = 0.0, high = 1.0, t = x
        for _ in 0..<30 {
            if at(t, x1, x2) < x { low = t } else { high = t }
            t = (low + high) / 2
        }
        return at(t, y1, y2)
    }

    // MARK: - The flicker

    /// How often the flicker changes while the signer runs: the secrets
    /// grid's own rate, and five times slower under Reduce Motion.
    static func flickerInterval(reduceMotion: Bool) -> TimeInterval {
        reduceMotion ? 0.45 : 0.09
    }

    /// Which `count` of `among` cells are lit at `date`. The same cells for
    /// the whole of one interval.
    static func flicker(at date: Date, among: Int, count: Int, reduceMotion: Bool) -> Set<Int> {
        guard among > 0 else { return [] }
        let tick = UInt64(max(date.timeIntervalSinceReferenceDate / flickerInterval(reduceMotion: reduceMotion), 0))
        var state = tick &* 0x9E37_79B9_7F4A_7C15
        var lit = Set<Int>()
        while lit.count < min(count, among) {
            state &+= 0x9E37_79B9_7F4A_7C15
            var z = state
            z = (z ^ (z >> 30)) &* 0xBF58_476D_1CE4_E5B9
            z = (z ^ (z >> 27)) &* 0x94D0_49BB_1331_11EB
            lit.insert(Int((z ^ (z >> 31)) % UInt64(among)))
        }
        return lit
    }
}

extension ShrincsUnfold.Timeline {
    /// Reduce Motion: no travel, so every cell turns as the spend is signed.
    static let atOnce = ShrincsUnfold.Timeline(
        foldStart: 0, leafTurn: 0, climbStart: 0, climbEnd: 0,
        rootTurn: 0, pairStart: 0, pairEnd: 0, keyBloom: 0, end: 0.2
    )
}
