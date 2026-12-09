import SwiftUI

/// The SHRINCS vault's picture, drawn on the page in the vault grid's cells:
/// the key at the top, the stateful comb of one-time leaves on the left and
/// the stateless fallback on the right. Nothing in it is labelled but the two
/// small counts beside the comb: the words under it name what it shows.
///
/// At rest that is all there is. When a spend is signed the live leaf opens:
/// its 64 hash chains come out of it and hang from it while the iPhone works,
/// flickering while the signer runs. Once it is signed they show the
/// signature's own digits, fold back into the leaf, and the leaf's hash climbs
/// the spine, meets the fallback branch's hash and turns the key the found
/// colour. Sending lets the colour go; Liquid's confirmation brings it back to
/// stay. Everything is ink until something is found or confirmed.
///
/// `ShrincsUnfold` holds where things sit and when each beat lands. One drawn
/// clock runs only while something moves. Reduce Motion: nothing travels or
/// grows, cells fade and turn where they stand.
struct ShrincsVaultPicture: View {
    enum Phase: Equatable {
        /// Nothing is being signed.
        case resting
        /// A spend is being signed.
        case signing(ShrincsSigningStep)
        /// Signed and sent; waiting for its block.
        case sending
        /// In a Liquid block, while SideSwap still sends the bitcoin back
        /// (mainnet): the path is lit, the spend is not yet done.
        case confirming
        /// Confirmed on Liquid, and on mainnet back in the Bitcoin wallet.
        case confirmed
    }

    /// What the words under the picture need to know.
    struct Caption: Equatable {
        /// "Liquid" or "Liquid Testnet".
        var network: String
        /// The bitcoin is still on its way in.
        var movingIn = false
        /// How long the signer took, once a spend is signed.
        var signingMs: UInt64?
        /// Which step a sent spend is on. The ring over the words shows it.
        var progress: ShrincsSendProgress?
        /// Mainnet: a spend goes on through SideSwap back to the Bitcoin wallet.
        var swapsBack = false
        /// The move's timeline is under the words, telling each step: the
        /// words keep only their heading while it is there.
        var timelineBelow = false
    }

    /// The leaf drawn as the live one: the next unused leaf, or the one a
    /// spend is signing with.
    let leaf: Int
    /// Whether the stateless fallback is the path in use.
    let stateless: Bool
    var phase: Phase = .resting
    /// The stage in a heading and a line, under the picture. None where the
    /// screen has its own title: nothing is signed there, so the picture is
    /// the tree alone, without the band the chains come out into.
    var caption: Caption?
    /// Told when the words are ready to say Liquid has confirmed, so the
    /// line under the amount can say it with them.
    var onAnswered: ((Bool) -> Void)?

    @Environment(\.feltTheme) private var theme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var typeSize

    @State private var marks = Marks()
    @State private var beat: Beat = .folding
    /// The words wait for the step ring to answer the key's ripple before
    /// they say Liquid has confirmed.
    @State private var answered = true
    /// The drawn clock runs until here, and is paused after.
    @State private var movingUntil = Date.distantPast
    @State private var moving = false

    /// When each thing last happened, for the drawing. A mark that was never
    /// set reads as long ago: a picture that arrives mid-spend stands settled.
    private struct Marks {
        var appeared: Date?
        /// The branch in use changed. `blendFrom` is where the blend stood then.
        var switched: Date?
        var blendFrom: Double = 0
        var blendTo: Double = 0
        /// The spend was started: the chains come out.
        var signed: Date?
        /// It was signed: the chains fold and the hash climbs.
        var found: Date?
        var sending: Date?
        var confirmed: Date?
        /// The picture came on screen, under Reduce Motion too.
        var arrived: Date?
        /// Liquid's confirmation climbs the path in the found colour from
        /// here, and ripples from the key when it gets there.
        var lit: Date?
        var keyRipple: Date?
        /// The spend is done with: the next leaf lights.
        var finished: Date?
        /// Stopped or failed before it was sent: the chains go back in.
        var left: Date?
        var leftStateless = false
        /// The confirmed colour lets go, of this leaf and branch.
        var released: Date?
        var releasedLeaf = 0
        var releasedStateless = false
        /// The comb moved on by one leaf, from this one.
        var advanced: Date?
        var previousLeaf = 0
    }

    /// How far through a signed spend the words have got.
    private enum Beat: Int {
        case folding, climbing, matching, matched
    }

    private struct Snapshot: Equatable {
        var phase: Phase
        var leaf: Int
        var stateless: Bool
    }

    private var isSigning: Bool {
        if case .signing = phase { true } else { false }
    }

    private var isGrinding: Bool { phase == .signing(.grinding) }

    private var isFound: Bool {
        if case .signing(let step) = phase { step.isFound } else { false }
    }

    private var timeline: ShrincsUnfold.Timeline {
        stateless
            ? ShrincsUnfold.fallbackTimeline(reduceMotion: reduceMotion)
            : ShrincsUnfold.timeline(leaf: leaf, reduceMotion: reduceMotion)
    }

    var body: some View {
        // The band the chains come out into stands empty at rest, so the
        // words sit close under it.
        VStack(spacing: 12) {
            picture
            if let caption { words(caption) }
        }
        .onAppear(perform: arrive)
        .onChange(of: Snapshot(phase: phase, leaf: leaf, stateless: stateless)) { old, new in
            change(from: old, to: new)
        }
        .task(id: marks.found) { await playBeats() }
        .task(id: PulseKey(phase: phase, lit: marks.lit, anchor: pulseAnchor)) { await keepPulsing() }
        .task(id: marks.keyRipple) { await answerWhenRingHas() }
        .onChange(of: answered) { _, answered in onAnswered?(answered) }
    }

    private var height: CGFloat {
        caption == nil ? ShrincsUnfold.treeHeight : ShrincsUnfold.size.height
    }

    private var picture: some View {
        // While a sent spend waits, only the light moves: 60 a second is plenty
        // for it, for minutes at a time, and spares the battery on ProMotion.
        TimelineView(.animation(
            minimumInterval: moving
                ? (phase == .sending || phase == .confirming ? 1.0 / 60 : nil)
                : ShrincsUnfold.flickerInterval(reduceMotion: reduceMotion),
            paused: !(moving || isGrinding)
        )) { context in
            Canvas { canvas, size in
                draw(in: &canvas, size: size, at: context.date)
            }
        }
        .aspectRatio(ShrincsUnfold.size.width / height, contentMode: .fit)
        .frame(maxWidth: ShrincsUnfold.size.width)
        .frame(maxWidth: .infinity)
        // The two small counts beside the comb are part of the drawing, not text to grow.
        .dynamicTypeSize(...DynamicTypeSize.xLarge)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(summary)
    }

    // MARK: - What happened when

    private func arrive() {
        let blend: Double = stateless ? 1 : 0
        marks.blendFrom = blend
        marks.blendTo = blend
        marks.arrived = Date()
        // Already signed when the picture arrives: its words say so.
        beat = isFound || phase == .sending || phase == .confirming || phase == .confirmed ? .matched : .folding
        guard !reduceMotion else { return }
        marks.appeared = Date()
        run(for: 0.6)
    }

    private func change(from old: Snapshot, to new: Snapshot) {
        let now = Date()
        if old.stateless != new.stateless {
            marks.blendFrom = blend(at: now)
            marks.blendTo = new.stateless ? 1 : 0
            marks.switched = now
            run(for: 0.4)
        }
        switch (old.phase, new.phase) {
        case (.resting, .signing(let step)):
            marks.signed = now
            marks.left = nil
            marks.found = step.isFound ? now : nil
            beat = .folding
            run(for: step.isFound ? timeline.end + 0.5 : 0.7)
        case (.signing(let before), .signing(let after)) where !before.isFound && after.isFound:
            marks.found = now
            run(for: timeline.end + 0.5)
        case (.signing, .sending):
            marks.sending = now
            run(for: 0.5)
        case (.sending, .confirming), (.sending, .confirmed):
            // Liquid has it: its light climbs the path, after any climb under way.
            let anchor = pulseAnchor ?? now
            let start = reduceMotion ? now : anchor.addingTimeInterval(
                ShrincsUnfold.litStart(confirmedAt: now.timeIntervalSince(anchor)))
            let ripple = reduceMotion ? start : start.addingTimeInterval(ShrincsUnfold.pulseClimb)
            marks.lit = start
            marks.keyRipple = ripple
            marks.confirmed = now
            beat = .matched
            answered = false
            if new.phase == .confirmed { marks.finished = ripple.addingTimeInterval(ShrincsUnfold.ringAnswer) }
            run(for: ripple.timeIntervalSince(now) + ShrincsUnfold.rippleLength + 0.1)
        case (.confirming, .confirmed):
            // Back in the Bitcoin wallet: the path is already lit.
            marks.finished = now
            run(for: 0.6)
        case (_, .confirmed) where old.phase != .confirmed:
            marks.confirmed = now
            marks.finished = now
            beat = .matched
            run(for: 0.6)
        case (.signing, .resting):
            marks.left = now
            marks.leftStateless = old.stateless
            marks.found = nil
            run(for: 0.4)
        case (.sending, .resting), (.confirming, .resting), (.confirmed, .resting):
            marks.released = now
            marks.releasedLeaf = old.leaf
            marks.releasedStateless = old.stateless
            run(for: 0.5)
        default:
            break
        }
        if new.phase == .resting, new.leaf == old.leaf + 1, !reduceMotion {
            marks.advanced = now
            marks.previousLeaf = old.leaf
            run(for: 0.5)
        }
    }

    /// The words follow the drawing's beats, and the one haptic lands as the
    /// key turns.
    private func playBeats() async {
        guard let found = marks.found else { return }
        let timeline = self.timeline
        for (next, at) in [(Beat.climbing, timeline.climbStart), (.matching, timeline.pairStart), (.matched, timeline.keyBloom)] {
            let wait = at - Date().timeIntervalSince(found)
            if wait > 0 { try? await Task.sleep(for: .seconds(wait)) }
            guard !Task.isCancelled else { return }
            beat = next
        }
        HapticFeedback.notification(.success)
    }

    // MARK: - Waiting

    private struct PulseKey: Equatable {
        var phase: Phase
        var lit: Date?
        var anchor: Date?
    }

    /// The waiting light's clock starts as the spend is sent, or as the
    /// picture arrives on a spend already sent.
    private var pulseAnchor: Date? { marks.sending ?? marks.arrived }

    /// When Liquid's climb began, in the light's clock. A picture arriving on
    /// a spend already in a block finds it lit, and the slower climbs start at once.
    private func litOffset(anchor: Date) -> TimeInterval? {
        if let lit = marks.lit { return lit.timeIntervalSince(anchor) }
        return phase == .confirming ? -ShrincsUnfold.pulseEveryLater : nil
    }

    /// Runs the drawn clock for each climb of the light and rests it
    /// between them, for as long as the spend is on its way.
    private func keepPulsing() async {
        guard !reduceMotion, phase == .sending || phase == .confirming, let anchor = pulseAnchor else { return }
        let lit = litOffset(anchor: anchor)
        while !Task.isCancelled {
            let t = Date().timeIntervalSince(anchor)
            if let climb = ShrincsUnfold.pulse(at: t, lit: lit) {
                run(for: (1 - climb.along) * ShrincsUnfold.pulseClimb + 0.05)
            }
            let next = ShrincsUnfold.nextPulse(after: t + 0.01, lit: lit)
            try? await Task.sleep(for: .seconds(max(next - t, 0.05)))
            guard !Task.isCancelled else { return }
            run(for: ShrincsUnfold.pulseClimb + 0.05)
        }
    }

    /// The words say Liquid has confirmed once the step ring has answered the key.
    private func answerWhenRingHas() async {
        guard let ripple = marks.keyRipple else { return }
        let wait = ripple.addingTimeInterval(ShrincsUnfold.ringAnswer).timeIntervalSinceNow
        if wait > 0 { try? await Task.sleep(for: .seconds(wait)) }
        guard !Task.isCancelled else { return }
        answered = true
        run(for: 0.6)
    }

    private func run(for seconds: TimeInterval) {
        let until = max(movingUntil, Date().addingTimeInterval(seconds))
        movingUntil = until
        moving = true
        Task { @MainActor in
            try? await Task.sleep(for: .seconds(until.timeIntervalSinceNow))
            if movingUntil == until { moving = false }
        }
    }

    /// 0 with the stateful branch in use, 1 with the fallback, and between
    /// while one gives way to the other.
    private func blend(at now: Date) -> Double {
        guard let switched = marks.switched else { return marks.blendTo }
        let t = now.timeIntervalSince(switched)
        let u = reduceMotion ? min(max(t / 0.2, 0), 1) : ShrincsUnfold.quickOut(t / 0.28)
        return marks.blendFrom + (marks.blendTo - marks.blendFrom) * u
    }

    private var exhausted: Bool { leaf > ShrincsVaultState.maxStatefulLeaves }

    // MARK: - The words under it

    private enum Stage: CaseIterable {
        case resting, signing, found, matched, sending
        /// Mainnet: in a Liquid block, SideSwap waits for the rest.
        case confirming
        /// Mainnet: SideSwap is sending the bitcoin.
        case payingOut
        case confirmed
    }

    private var stage: Stage {
        switch phase {
        case .resting: .resting
        case .signing(let step): step.isFound ? (beat == .matched ? .matched : .found) : .signing
        // Liquid's confirmation is said once the ring has answered the key.
        case .sending: .sending
        case .confirming: answered ? .confirming : .sending
        case .confirmed: answered ? .confirmed : .sending
        }
    }

    /// The stage the words say: a sent spend on mainnet goes on through
    /// SideSwap's steps.
    private func stage(_ caption: Caption) -> Stage {
        let stage = self.stage
        if !answered, phase == .confirming || phase == .confirmed { return .sending }
        guard stage == .sending || stage == .confirming, caption.swapsBack, let progress = caption.progress else { return stage }
        if progress.isPayingOut { return .payingOut }
        return stage == .confirming || progress.step > 0 ? .confirming : .sending
    }

    /// The step ring's steps. On mainnet the first is done the moment Liquid
    /// confirms, whether or not SideSwap has said so yet.
    private func ringProgress(_ caption: Caption) -> ShrincsSendProgress? {
        guard var progress = caption.progress else { return nil }
        if caption.swapsBack, phase == .confirming || phase == .confirmed, progress.step == 0 {
            progress.swap = true
            progress.count = max(progress.count, 3)
            progress.step = 1
            progress.stepStartedAt = marks.keyRipple
            progress.usualWait = ShrincsSendProgress.usualBlockWait
        }
        return progress
    }

    private func heading(_ stage: Stage, _ caption: Caption) -> String {
        switch stage {
        case .resting: caption.movingIn ? "Moving in" : "Protected"
        case .signing: "Signing"
        case .found: "Found it"
        case .matched: "Matched key"
        case .sending: "Sending"
        case .confirming: "Confirming on \(caption.network)"
        case .payingOut: "Moving to Bitcoin"
        case .confirmed: caption.swapsBack ? "Back in your wallet" : "Confirmed"
        }
    }

    private func line(_ stage: Stage, _ caption: Caption, stateless: Bool) -> String {
        let leaves = ShrincsVaultState.maxStatefulLeaves
        switch stage {
        case .resting:
            // The picture carries no labels, so these name what is in it.
            if exhausted { return "All \(leaves) leaves are spent. The backup on the right is only a placeholder, so this vault can't sign again." }
            if stateless { return "A demonstration of the backup path. In felt the right branch of your key is a placeholder that can't sign yet." }
            if caption.movingIn { return "Leaf \(leaf) of \(leaves) signs the first spend once your bitcoin is in." }
            return "Leaf \(leaf) of \(leaves) signs your next spend. The backup on the right is a placeholder for now."
        case .signing:
            return stateless
                ? "Your iPhone readies the spend, then signs with the backup trees and each signing layer."
                : "Your iPhone readies the spend, then grinds a counter until the 64 chains add up to 140."
        case .found, .matched:
            return stateless
                ? "The backup branch pairs with the stateful root and matches your key."
                : "64 chains fold into leaf \(leaf), climb the spine, pair with the backup hash and match your key."
        case .sending:
            return "Checked on your iPhone first.\nWaiting for a \(caption.network) block."
        case .confirming:
            let left = max((caption.progress?.blocksLeft ?? 1), 1)
            return "\(checked(caption, stateless: stateless))\nSideSwap waits for \(left == 1 ? "one more block" : "\(left) more blocks")."
        case .payingOut:
            return "SideSwap is sending the bitcoin to your wallet."
        case .confirmed:
            // What happened, and what is next.
            // The last leaf has signed: felt has no stateless signer yet, so say so.
            if !stateless, leaf >= leaves {
                return caption.swapsBack
                    ? "That was the vault's last leaf.\nDon't move bitcoin into it again."
                    : "\(checked(caption, stateless: stateless))\nThat was the last leaf. Don't send to this vault again."
            }
            let next = stateless
                ? "The backup branch signs the next spend"
                : "Leaf \(leaf + 1) signs the next spend"
            return caption.swapsBack
                ? "\(next),\nwhenever you move bitcoin in again."
                : "\(checked(caption, stateless: stateless))\n\(next)."
        }
    }

    /// "Liquid checked leaf 2 against your key."
    private func checked(_ caption: Caption, stateless: Bool) -> String {
        stateless
            ? "\(caption.network) checked the backup branch against your key."
            : "\(caption.network) checked leaf \(leaf) against your key."
    }

    /// Every stage's words take their place at once, so the block is as tall
    /// as the longest and nothing under it moves when one gives way to the
    /// next. A 2 pt blur while they pass keeps the two from ghosting.
    private func words(_ caption: Caption) -> some View {
        let shown = stage(caption)
        let swap = caption.swapsBack
        // Found and Matched share a line: only the heading changes between them.
        // SideSwap's steps take their place only where there is a swap.
        let lines: [Stage] = [.resting, .signing, .found, .sending] + (swap ? [.confirming, .payingOut] : []) + [.confirmed]
        let lineShown: Stage = shown == .matched ? .found : shown
        let headings = ZStack(alignment: .topLeading) {
            ForEach(Stage.allCases.filter { swap || ($0 != .confirming && $0 != .payingOut) }, id: \.self) { stage in
                Text(heading(stage, caption))
                    .cashuText(.title3)
                    .fixedSize(horizontal: false, vertical: true)
                    .passing(shown: stage == shown, reduceMotion: reduceMotion)
            }
        }
        let time = caption.signingMs.map { ms in
            Text(Self.duration(ms))
                .cashuText(.body)
                .monospacedDigit()
                .foregroundStyle(.secondary)
                .fixedSize()
                .passing(shown: shown == .found || shown == .matched, reduceMotion: reduceMotion)
        }
        return VStack(alignment: .leading, spacing: 4) {
            // At the accessibility sizes the heading and the signer's time
            // do not both fit on one line: side by side, the heading broke
            // mid-word and the time broke between its number and its unit.
            if Self.stacksDuration(at: typeSize) {
                VStack(alignment: .leading, spacing: 2) {
                    headings
                    time
                }
            } else {
                HStack(alignment: .firstTextBaseline, spacing: 12) {
                    headings
                    Spacer(minLength: 0)
                    time
                }
            }
            // Both paths' lines take their place too: switching to the backup
            // path changes every line, and on a narrow screen at large text
            // the block would shrink and pull the row under it away from the
            // finger that switched it. Once the spend is sent the timeline
            // under the words says each step, so the heading stands alone and
            // the timeline takes the lines' room.
            if !(caption.timelineBelow && Self.timelineStages.contains(shown)) {
            ZStack(alignment: .topLeading) {
                ForEach([false, true], id: \.self) { backup in
                    ForEach(lines, id: \.self) { stage in
                        Text(line(stage, caption, stateless: backup))
                            .cashuText(.callout)
                            .foregroundStyle(.secondary)
                            .fixedSize(horizontal: false, vertical: true)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .passing(shown: stage == lineShown && backup == stateless, reduceMotion: reduceMotion)
                    }
                }
            }
            .transition(.opacity)
            }
        }
        .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade, value: shown)
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("shrincs-stage")
        // The ring stands over the heading, in the band the chains come out
        // into, which is empty once a spend is sent: nothing moves for it.
        .overlay(alignment: .topLeading) {
            let shows = phase == .sending || phase == .confirming || phase == .confirmed
            ZStack {
                if let progress = ringProgress(caption), shows {
                    ShrincsStepRing(
                        progress: progress,
                        finished: phase == .confirmed,
                        answerAt: marks.keyRipple?.addingTimeInterval(ShrincsUnfold.ringAnswer)
                    )
                    .transition(reduceMotion ? .opacity : .opacity.combined(with: .scale(scale: 0.94, anchor: .leading)))
                }
            }
            .animation(reduceMotion ? FeltMotion.reducedFade : .timingCurve(0.23, 1, 0.32, 1, duration: 0.3), value: shows)
            .offset(y: -(ShrincsStepRing.side + 12))
        }
    }

    /// The stages the move's timeline tells, while it is on screen.
    private static let timelineStages: Set<Stage> = [.sending, .confirming, .payingOut, .confirmed]

    /// Whether the signer's time goes under the heading rather than beside it.
    static func stacksDuration(at typeSize: DynamicTypeSize) -> Bool {
        typeSize.isAccessibilitySize
    }

    /// "38 ms" beside the heading: the signer's own time.
    static func duration(_ ms: UInt64) -> String {
        if ms == 0 { return "under 1 ms" }
        if ms >= 10_000 {
            let seconds = Double(ms) / 1_000
            return "\(seconds.formatted(.number.precision(.fractionLength(2)))) s"
        }
        return "\(ms.formatted()) ms"
    }

    private var summary: String {
        let path: String
        if exhausted {
            path = "All 190 stateful leaves are spent. The stateless backup is a placeholder, so this vault can't sign again."
        } else if stateless {
            path = "A demonstration of the stateless backup, which felt can't sign with yet."
        } else {
            path = "Stateful leaf \(leaf) of \(ShrincsVaultState.maxStatefulLeaves) signs next."
        }
        let now: String = switch phase {
        case .resting: ""
        case .signing(let step): step.isFound ? " The spend is signed and matches the key." : " Signing a spend."
        case .sending: " The spend is sent."
        case .confirming: " The spend is confirmed on Liquid, and on its way back."
        case .confirmed: " The spend is confirmed."
        }
        return "SHRINCS key tree. \(path)\(now)"
    }

    // MARK: - The drawing

    private func draw(in canvas: inout GraphicsContext, size: CGSize, at now: Date) {
        typealias G = ShrincsUnfold
        let scale = min(1, size.width / G.size.width)
        canvas.translateBy(x: (size.width - G.size.width * scale) / 2, y: 0)
        canvas.scaleBy(x: scale, y: scale)

        let still = reduceMotion
        let ink = Color.primary
        let found = theme.found

        func clamp(_ x: Double) -> Double { min(max(x, 0), 1) }
        func mix(_ a: Double, _ b: Double, _ u: Double) -> Double { a + (b - a) * u }
        func between(_ a: CGPoint, _ b: CGPoint, _ u: Double) -> CGPoint {
            CGPoint(x: a.x + (b.x - a.x) * u, y: a.y + (b.y - a.y) * u)
        }
        func since(_ mark: Date?) -> TimeInterval { mark.map { now.timeIntervalSince($0) } ?? .infinity }
        // A fade stays a short fade under Reduce Motion; movement and growth are dropped.
        func fade(_ t: TimeInterval, _ length: TimeInterval, _ curve: (Double) -> Double = G.quickOut) -> Double {
            still ? clamp(t / 0.2) : curve(t / length)
        }
        func travel(_ t: TimeInterval, _ length: TimeInterval) -> Double {
            still ? (t >= 0 ? 1 : 0) : G.quickOut(t / length)
        }

        func rect(_ center: CGPoint, _ side: CGFloat) -> CGRect {
            CGRect(x: center.x - side / 2, y: center.y - side / 2, width: side, height: side)
        }
        func fill(_ center: CGPoint, _ side: CGFloat, _ alpha: Double) {
            guard alpha > 0.003, side > 0.2 else { return }
            canvas.fill(theme.cell(in: rect(center, side)), with: .color(ink.opacity(min(alpha, 1))))
        }
        func outline(_ center: CGPoint, _ side: CGFloat, _ alpha: Double) {
            guard alpha > 0.003 else { return }
            canvas.stroke(theme.cell(in: rect(center, side - 1.1)), with: .color(ink.opacity(min(alpha, 1))), lineWidth: 1.1)
        }
        /// A cell turning from the ink to the found colour, a little larger.
        func turn(_ center: CGPoint, _ side: CGFloat, _ alpha: Double, _ u: Double, grow: Double = 0.22) {
            if u < 1 { fill(center, side, alpha * (1 - u)) }
            guard u > 0.003 else { return }
            let grown = side * CGFloat(1 + grow * (still ? 1 : u))
            canvas.fill(theme.openCell(in: rect(center, grown)), with: .color(found.opacity(min(u, 1))))
        }
        /// A connector: faint when its branch is not in use, the found colour
        /// taking it over by `green`, drawn as far as `upTo`.
        func wire(_ points: [CGPoint], weight: Double, green: Double = 0, alpha: Double = 1, upTo: Double = 1) {
            let strength = (0.13 + 0.42 * weight) * alpha
            guard strength > 0.004, upTo > 0.001, let first = points.first else { return }
            var path = Path()
            path.move(to: first)
            for point in points.dropFirst() { path.addLine(to: point) }
            if upTo < 1 { path = path.trimmedPath(from: 0, to: upTo) }
            let style = StrokeStyle(lineWidth: CGFloat(0.75 + 0.45 * weight), lineJoin: .round)
            if green < 1 { canvas.stroke(path, with: .color(ink.opacity(strength * (1 - green))), style: style) }
            if green > 0.003 { canvas.stroke(path, with: .color(found.opacity(strength * green)), style: style) }
        }

        // Where the spend is.
        let signing = isSigning
        // In a Liquid block: the path is lit from here on.
        let confirmed = phase == .confirmed || phase == .confirming
        let sending = phase == .sending
        let revealed = isFound || sending
        let s = since(marks.found)
        let timeline = self.timeline
        var digits: [Int]?
        if case .signing(.found(let steps)) = phase, steps.count == G.chainCount { digits = steps }

        let enter = fade(since(marks.appeared), 0.28)
        let fallbackShare = blend(at: now), statefulShare = 1 - fallbackShare

        // Two kinds of found colour. The iPhone's own check lights the path
        // while it signs and lets go as the spend is sent; Liquid's
        // confirmation lights it to stay, until the vault is used again.
        // Liquid's light climbs the path in the found colour, and the
        // cells turn as it reaches them; the wires take it over once it is up.
        let litU: Double = confirmed
            ? (still ? clamp(since(marks.lit) / 0.2) : G.climbCurve(since(marks.lit) / G.pulseClimb))
            : 0
        let confirm: Double = confirmed && litU >= 1 ? 1 : 0
        let relax = sending ? fade(since(marks.sending), 0.3, G.glide) : (confirmed ? 1 : 0)
        let release = phase == .resting ? 1 - fade(since(marks.released), 0.3, G.glide) : 0
        let pathGreen = max(confirm, release)
        let greenFallback = confirmed ? stateless : marks.releasedStateless
        let greenLeaf = confirmed ? leaf : marks.releasedLeaf
        let statefulGreen = greenFallback ? 0 : pathGreen, fallbackGreen = greenFallback ? pathGreen : 0
        let local = revealed ? 1 - relax : 0
        let leafLocal = revealed && !stateless ? local * fade(s - timeline.leafTurn, G.turnLength) : 0
        let statefulLocal = revealed && !stateless ? local * fade(s - timeline.rootTurn, G.turnLength) : 0
        let fallbackLocal = revealed && stateless ? local * fade(s - timeline.rootTurn, G.turnLength) : 0
        let keyLocal = revealed ? local * fade(s - timeline.keyBloom, 0.26) : 0
        // The other branch's root gives its hash to the key: a rise and a settle, in ink.
        let pairSpan = max(timeline.pairEnd - timeline.pairStart, 0.01)
        let pairBump = isFound && !still ? G.lift((s - timeline.pairStart) / pairSpan) : 0

        // The comb's window, sliding one leaf when a spend moves it on.
        let window = G.window(leaf: leaf)
        let advance = since(marks.advanced)
        let advancing = !still && phase == .resting && advance >= 0 && advance < 0.42
        let leafU = advancing ? 1 - pow(1 - clamp(advance / 0.36), 3) : 1
        let previous = marks.previousLeaf
        let start: Double = advancing ? mix(Double(G.window(leaf: previous).start), Double(window.start), leafU) : Double(window.start)
        let reach: Double = exhausted ? 0 : (advancing ? Double(previous) + leafU : Double(leaf))
        func live(_ n: Int) -> Double { advancing ? (n == leaf ? leafU : (n == previous ? 1 - leafU : 0)) : (n == leaf ? 1 : 0) }
        func spent(_ n: Int) -> Double { n < leaf ? (advancing && n == previous ? leafU : 1) : 0 }
        func edge(_ slot: Double) -> Double { clamp(slot + 1) * clamp(Double(G.visibleLeaves) - slot) }
        let liveSlot = window.liveSlot ?? 0
        let liveLeaf = G.leaf(CGFloat(liveSlot))

        // The signed path, the light that climbs it while the spend waits,
        // and the glint it gives each cell it passes.
        let signedPath = G.signedPath(slot: liveSlot, stateless: stateless)
        let rootShare = G.rootShare(slot: liveSlot, stateless: stateless)
        var light: (head: Double, along: Double, later: Bool)?
        // A climb under way when Liquid confirms finishes before Liquid's own starts.
        let finishingClimb = phase == .confirmed && (marks.lit.map { now < $0 } ?? false)
        if !still, phase == .sending || phase == .confirming || finishingClimb, let anchor = pulseAnchor {
            light = G.pulse(at: now.timeIntervalSince(anchor), lit: litOffset(anchor: anchor))
        }
        let climbing = confirmed && !still && litU > 0 && litU < 1
        func reached(_ share: Double) -> Double { confirmed ? clamp((litU - share) / 0.06) : 0 }
        func glint(_ share: Double) -> Double {
            var g = 0.0
            if let light { g = max(0, 1 - abs(light.head - share) / 0.1) * sin(.pi * light.along) }
            if climbing { g = max(g, max(0, 1 - abs(litU - share) / 0.1)) }
            return g
        }
        let leafGlint = glint(0), rootGlint = glint(rootShare), keyGlint = glint(1)

        // MARK: Connectors, under everything

        wire([CGPoint(x: G.key.x, y: G.key.y + 6.5), G.tee], weight: 1, green: pathGreen, alpha: enter)
        wire([G.tee, CGPoint(x: G.statefulRoot.x, y: G.tee.y), CGPoint(x: G.statefulRoot.x, y: G.statefulRoot.y - 6.5)],
             weight: statefulShare, green: statefulGreen, alpha: enter)
        wire([G.tee, CGPoint(x: G.fallbackRoot.x, y: G.tee.y), CGPoint(x: G.fallbackRoot.x, y: G.fallbackRoot.y - 6.5)],
             weight: fallbackShare, green: fallbackGreen, alpha: enter)
        wire([CGPoint(x: G.statefulRoot.x, y: G.statefulRoot.y + 6), G.fork(0)],
             weight: exhausted ? 0 : statefulShare, green: statefulGreen, alpha: enter)
        wire([CGPoint(x: G.fallbackRoot.x, y: G.fallbackRoot.y + 6), CGPoint(x: G.fallbackRoot.x, y: G.fallbackRoot.y + 15)],
             weight: fallbackShare, green: fallbackGreen, alpha: enter)

        var leaves: [(n: Int, slot: Double, alpha: Double)] = []
        let first = Int(start.rounded(.down))
        for n in first...(first + G.visibleLeaves) where n >= 1 && n <= ShrincsVaultState.maxStatefulLeaves {
            let slot = Double(n) - start
            let alpha = edge(slot) * fade(since(marks.appeared) - clamp(slot / 5) * 0.11, 0.2)
            guard alpha > 0.003 else { continue }
            leaves.append((n, slot, alpha))
            if n < ShrincsVaultState.maxStatefulLeaves, slot + 1 < Double(G.visibleLeaves) {
                wire([G.fork(CGFloat(slot)), G.fork(CGFloat(slot + 1))], weight: clamp(reach - Double(n)) * statefulShare,
                     green: n < greenLeaf ? statefulGreen : 0, alpha: min(alpha, edge(slot + 1)))
            }
            let at = G.leaf(CGFloat(slot))
            wire([G.fork(CGFloat(slot)), CGPoint(x: at.x, y: at.y - 4.5)], weight: live(n) * statefulShare,
                 green: n == greenLeaf ? statefulGreen : 0, alpha: alpha)
        }

        // While it signs, the leaf's chains hang from it the way the fallback hangs from its root.
        let out = since(marks.signed)
        let back = since(marks.left)
        let leaving = phase == .resting && back >= 0 && back < 0.24 && !marks.leftStateless
        if !stateless, signing || leaving {
            let gone = leaving ? fade(back, 0.18) : (revealed ? fade(s - timeline.foldStart, G.foldLength) : 0)
            let drawn = leaving ? 1 : travel(out - 0.04, 0.26)
            if gone < 1, drawn > 0.001 {
                var drop = Path()
                drop.move(to: CGPoint(x: liveLeaf.x, y: liveLeaf.y + 6.5))
                drop.addLine(to: CGPoint(x: liveLeaf.x, y: G.chainTop - 4))
                canvas.stroke(drop.trimmedPath(from: 0, to: drawn), with: .color(ink.opacity(0.55 * (1 - gone))), lineWidth: 1.2)
            }
        }

        // MARK: The key and the two branch roots

        turn(G.key, G.keySide * CGFloat(1 + 0.18 * keyGlint), enter, max(keyLocal, pathGreen, reached(1)), grow: 0.28)
        let statefulBump = stateless ? pairBump : 0, fallbackBump = stateless ? 0 : pairBump
        let statefulGlint = stateless ? 0 : rootGlint, fallbackGlint = stateless ? rootGlint : 0
        turn(G.statefulRoot, (G.rootSide + CGFloat(1.6 * statefulBump)) * CGFloat(1 + 0.18 * statefulGlint),
             clamp(0.2 + 0.65 * statefulShare + 0.5 * statefulBump + 0.5 * statefulGlint) * enter,
             max(statefulLocal, statefulGreen, stateless ? 0 : reached(rootShare)))
        turn(G.fallbackRoot, (G.rootSide + CGFloat(1.6 * fallbackBump)) * CGFloat(1 + 0.18 * fallbackGlint),
             clamp(0.2 + 0.65 * fallbackShare + 0.5 * fallbackBump + 0.5 * fallbackGlint) * enter,
             max(fallbackLocal, fallbackGreen, stateless ? reached(0) : 0))

        // Liquid's light, part way up; and the key's ripple as it arrives.
        if confirmed, litU > 0.001, litU < 1 {
            let style = StrokeStyle(lineWidth: 1.2, lineCap: .round, lineJoin: .round)
            var run = Path()
            run.move(to: signedPath[0])
            for point in signedPath.dropFirst() { run.addLine(to: point) }
            canvas.stroke(still ? run : run.trimmedPath(from: 0, to: litU),
                          with: .color(found.opacity(0.55 * enter * (still ? litU : 1))), style: style)
        }
        let rippled = since(marks.keyRipple)
        if !still, rippled >= 0, rippled < G.rippleLength {
            let u = G.quickOut(rippled / G.rippleLength)
            canvas.stroke(theme.cell(in: rect(G.key, G.keySide * CGFloat(1 + 2.4 * u))),
                          with: .color(found.opacity(0.6 * (1 - u) * enter)), lineWidth: 1.2)
        }

        // The waiting light: a head and a tail, each piece longer and fainter.
        // Once Liquid has the spend it climbs paler, over the lit path.
        if let light {
            var run = Path()
            run.move(to: signedPath[0])
            for point in signedPath.dropFirst() { run.addLine(to: point) }
            let rise = sin(.pi * light.along) * enter * (light.later ? 0.75 : 1)
            for piece in G.pulseTail {
                let from = max(light.head - piece.length, 0)
                guard light.head - from > 0.002 else { continue }
                canvas.stroke(run.trimmedPath(from: from, to: light.head),
                              with: .color(ink.opacity(piece.alpha * rise)),
                              style: StrokeStyle(lineWidth: 1.6, lineCap: .round, lineJoin: .round))
            }
        }

        // MARK: The comb

        func number(_ text: String, at point: CGPoint, anchor: UnitPoint, alpha: Double) {
            guard alpha > 0.003 else { return }
            var layer = canvas
            layer.opacity = alpha
            layer.draw(Text(text).font(.caption2).monospacedDigit().foregroundStyle(.tertiary), at: point, anchor: anchor)
        }
        if window.hasAbove {
            let fresh = advancing && !G.window(leaf: previous).hasAbove ? leafU : 1
            number(window.start == 2 ? "1" : "1–\(window.start - 1)",
                  at: G.aboveCount, anchor: .trailing, alpha: enter * fresh)
        }
        if window.hasBelow {
            number("…\(ShrincsVaultState.maxStatefulLeaves)", at: G.belowCount, anchor: .leading, alpha: enter)
        }
        for (n, slot, alpha) in leaves {
            let at = G.leaf(CGFloat(slot))
            let current = live(n), used = spent(n), ahead = max(0, 1 - current - used)
            let green = max(n == leaf ? leafLocal : 0, n == greenLeaf ? statefulGreen : 0,
                            n == leaf && !stateless ? reached(0) : 0)
            let side = CGFloat(mix(Double(G.leafSide), Double(G.liveLeafSide), statefulShare))
                * CGFloat(n == leaf && !stateless ? 1 + 0.18 * leafGlint : 1)
            // Done with: the leaf that signs next lights, as the words name it.
            let next = phase == .confirmed && n == leaf + 1 && !stateless ? fade(since(marks.finished) - 0.2, 0.3) : 0
            if ahead > 0.003 { fill(at, G.leafSide, mix(0.13 + 0.1 * statefulShare, 0.9, next) * ahead * alpha * (1 - green)) }
            if used > 0.003 { outline(at, G.leafSide, 0.28 * used * alpha * (1 - green)) }
            if current > 0.003 { fill(at, side, mix(0.13, 1, statefulShare) * current * alpha * (1 - green)) }
            if green > 0.003 {
                let grown = side * CGFloat(1 + 0.24 * (still ? 1 : green))
                canvas.fill(theme.openCell(in: rect(at, grown)), with: .color(found.opacity(green * alpha)))
            }
        }

        // MARK: The fallback's block: two signing layers over five FORS trees

        let blockLit = isGrinding && stateless ? G.flicker(at: now, among: G.fallback.count, count: 6, reduceMotion: still) : []
        for (index, cell) in G.fallback.enumerated() {
            let arrive = fade(since(marks.appeared) - Double(index) * 0.008, 0.2)
            let isLayer = cell.part != .trees
            var alpha = mix(isLayer ? 0.18 : (cell.isTreeRoot ? 0.24 : 0.13), isLayer ? 0.56 : (cell.isTreeRoot ? 0.92 : 0.34), fallbackShare)
            var side = G.fallbackSide
            if stateless, revealed {
                // Signed: this part settles a tier darker, and holds until the spend is sent.
                let t = s - G.fallbackSettle(cell.part) - Double(cell.order) * 0.016
                alpha = mix(alpha, min(1, alpha + 0.34), fade(t, 0.24) * (1 - relax))
                if !still { side += CGFloat(1.3 * G.lift(t / 0.42)) }
            }
            if blockLit.contains(index) { alpha = 1 }
            if cell.isTreeRoot, fallbackGreen > 0.003 {
                turn(cell.center, side, alpha * arrive, fallbackGreen, grow: 0.25)
            } else {
                fill(cell.center, side, alpha * arrive)
            }
        }

        // MARK: The 64 chains

        var presence: Double = 0
        if !stateless, signing { presence = 1 }
        else if !stateless, sending { presence = 1 - fade(since(marks.sending), 0.3, G.glide) }
        else if leaving { presence = 1 - fade(back, 0.18) }
        if presence > 0.003 {
            let waiting = (signing && !isFound) || leaving
            let lit = isGrinding ? G.flicker(at: now, among: G.chainCount, count: 12, reduceMotion: still) : []
            let far = (0..<G.chainCount).map { hypot(G.chain($0).x - liveLeaf.x, G.chain($0).y - liveLeaf.y) }.max() ?? 1
            for index in 0..<G.chainCount {
                let home = G.chain(index)
                if waiting {
                    // Out of the leaf, nearest first; back into it when the spend is stopped.
                    let lag = Double(hypot(home.x - liveLeaf.x, home.y - liveLeaf.y) / far) * G.unfoldStagger
                    let u = leaving ? 1 - travel(back, 0.2) : travel(out - lag, G.unfoldLength)
                    let at = still ? home : between(liveLeaf, home, u)
                    let side = still ? G.chainSide : G.chainSide * CGFloat(0.2 + 0.8 * u)
                    var alpha = 0.28 * (still ? (leaving ? 1 : fade(out, 0.24)) : clamp(u * 4))
                    if lit.contains(index), u > 0.92 { alpha = 1 }
                    fill(at, side, alpha * presence)
                    continue
                }
                // Signed: each chain shows its digit, then folds into the leaf, leaving a faint print.
                let column = Double(index % G.chainColumns) / Double(G.chainColumns - 1)
                let fold = fade(s - timeline.foldStart - column * G.foldStagger, G.foldLength)
                if fold > 0.003 { fill(home, G.chainSide, 0.14 * clamp(fold * 3) * presence) }
                guard fold < 0.995, let digits else { continue }
                let digit = min(max(digits[index], 0), G.digitInk.count - 1)
                let alpha = mix(0.28, G.digitInk[digit], fade(s - Double(index) * 0.004, 0.2))
                if still {
                    fill(home, G.chainSide, alpha * (1 - fold))
                } else {
                    fill(between(home, liveLeaf, fold), G.chainSide * CGFloat(1 - 0.95 * fold), alpha)
                }
            }
        }

        // MARK: What travels: the leaf's hash, and the hash that joins it

        if isFound, !still {
            func hash(_ at: CGPoint) { canvas.fill(theme.openCell(in: rect(at, 8)), with: .color(found)) }
            let progress = (s - timeline.pairStart) / pairSpan
            let eased = G.glide(progress)
            func joiner(_ at: CGPoint) {
                fill(at, CGFloat(5.5 * (progress > 0.8 ? mix(1, 0.4, (progress - 0.8) / 0.2) : 1)), 0.62 * clamp(progress * 5))
            }
            if !stateless, s >= timeline.climbStart, s < timeline.pairStart {
                let climbed = (s - timeline.climbStart) / max(timeline.climbEnd - timeline.climbStart, 0.01)
                hash(G.point(on: G.climb(slot: liveSlot), at: G.glide(climbed)))
            } else if progress >= 0, progress < 1 {
                joiner(G.point(on: stateless ? G.statefulRun : G.fallbackRun, at: eased))
                hash(G.point(on: stateless ? G.fallbackRun : G.statefulRun, at: eased))
            }
        }
    }
}

private extension View {
    /// One of several faces laid over each other: the one shown is sharp, the
    /// others clear and a little blurred while they pass.
    func passing(shown: Bool, reduceMotion: Bool) -> some View {
        opacity(shown ? 1 : 0)
            .blur(radius: shown || reduceMotion ? 0 : 2)
            .accessibilityHidden(!shown)
    }
}
