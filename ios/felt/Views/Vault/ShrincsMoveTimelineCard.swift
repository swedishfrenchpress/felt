import ShrincsKit
import SwiftUI

/// Blockstream's check of a move back out of the Liquid vault, as a rail
/// (`RailAccordion`) under the vault's picture and on the spend's receipt.
///
/// The whole route is drawn from the start, faint, and fills in: sent to
/// Liquid, seen by Blockstream, the signature checked, in a Liquid block, and
/// on mainnet SideSwap's steps, marked with an asterisk. Each step keeps how
/// long it took, so the finished card reads like a receipt.
///
/// On the vault screen the card arrives open as felt first asks Blockstream
/// about the spend, and folds to one line once the move is done. On a receipt
/// it starts folded. Blockstream's mark glows behind it (`BlockstreamGlow`).
struct ShrincsMoveTimelineCard: View {
    let timeline: ShrincsMoveTimeline
    /// Blockstream's answer: the check names as they land, and the finished
    /// card's statistics.
    var check: BlockstreamEsploraCheck?
    var blockstreamUnreachable = false
    /// The newest Liquid block felt knows of, for when the next is due.
    var lastBlock: Date?
    /// On the vault screen, while the move is watched: the checks tick in as
    /// they land and the card folds by itself once everything is done.
    var isLive = true
    var onLookAgain: (() -> Void)?
    var isLooking = false

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.openURL) private var openURL
    @State private var folded: Bool
    /// The finished words are in the title: from the moment it folds.
    @State private var settled: Bool
    /// How many of the five witness checks are shown as passed so far.
    @State private var ticked: Int

    /// How long a finished timeline stays open before it folds.
    static let foldHold: Duration = .seconds(1.6)
    /// The five checks land this far apart.
    static let tickGap: Duration = .milliseconds(200)

    init(
        timeline: ShrincsMoveTimeline,
        check: BlockstreamEsploraCheck? = nil,
        blockstreamUnreachable: Bool = false,
        lastBlock: Date? = nil,
        isLive: Bool = true,
        isLooking: Bool = false,
        onLookAgain: (() -> Void)? = nil
    ) {
        self.timeline = timeline
        self.check = check
        self.blockstreamUnreachable = blockstreamUnreachable
        self.lastBlock = lastBlock
        self.isLive = isLive
        self.isLooking = isLooking
        self.onLookAgain = onLookAgain
        let done = timeline.isFinished && (!isLive || (timeline.finishedAt.map { Date().timeIntervalSince($0) > 2 } ?? false))
        _folded = State(initialValue: done)
        _settled = State(initialValue: done)
        let freshlySeen = isLive && (timeline.seenAt.map { Date().timeIntervalSince($0) < 3 } ?? false)
        _ticked = State(initialValue: timeline.seenAt != nil && !freshlySeen ? Self.witnessCount(timeline) : 0)
    }

    private static func witnessCount(_ timeline: ShrincsMoveTimeline) -> Int {
        timeline.witnessChecks?.count ?? 5
    }

    private var witnessCount: Int { Self.witnessCount(timeline) }

    var body: some View {
        RailAccordion(
            title: ShrincsMoveTimeline.title,
            settled: settled,
            folded: folded,
            settledLine: timeline.finishedLine,
            settledPassed: timeline.checksPassed == ShrincsMoveTimeline.checkCount,
            total: timeline.showsTotal ? { ShrincsMoveTimeline.runningDuration(timeline.total(at: $0)) } : nil,
            ticking: !timeline.hasEnded,
            steps: steps(at:),
            footnote: timeline.swap ? "*" + ShrincsMoveTimeline.sideSwapNote : nil,
            footnoteSpoken: ShrincsMoveTimeline.sideSwapNote,
            identifier: "shrincs-move-timeline",
            onToggle: { withAnimation(foldAnimation) { folded.toggle() } }
        ) {
            surface
        } extras: {
            extras
        }
        .task(id: timeline.seenAt) { await tickChecks() }
        .task(id: timeline.isFinished) { await foldWhenDone() }
    }

    // MARK: - Surface and glow

    /// Blockstream has the spend and nothing it checked failed.
    private var accepted: Bool { timeline.seenAt != nil && timeline.witnessFailures == 0 }
    private var verified: Bool { timeline.isFinished && timeline.checksPassed == ShrincsMoveTimeline.checkCount }

    /// The quiet fill, tinted Blockstream's ice while open once it has the
    /// spend, with its mark glowing behind the top right: grey until then,
    /// its blue and teal after, brightest open and verified. No glow on a
    /// check that did not pass.
    private var surface: some View {
        let shape = RoundedRectangle(cornerRadius: 16, style: .continuous)
        return shape
            .fill(!folded && accepted ? BlockstreamPalette.ice : Color(.quaternarySystemFill))
            .animation(FeltMotion.espressoTint, value: folded)
            .animation(FeltMotion.espressoTint, value: accepted)
            .overlay(alignment: .topTrailing) {
                if timeline.witnessFailures == 0 {
                    BlockstreamGlow(isOpen: !folded, isVerified: verified, isPendingBrand: accepted && !verified)
                        .offset(x: 72, y: -48)
                }
            }
            .clipShape(shape)
    }

    private var foldAnimation: Animation {
        reduceMotion ? FeltMotion.reducedFade : FeltMotion.timelineFold
    }

    // MARK: - The steps

    /// Each step as the rail draws it. The checks run while they tick in, and
    /// nothing after them starts until the last one has landed.
    private func steps(at now: Date) -> [RailStep] {
        var checksShownDone = false
        var moments: [(date: Date, since: Bool)?] = []
        var rails: [RailStep] = timeline.steps.map { step in
            let mark: RailStep.Mark
            switch step.kind {
            case .checks:
                if timeline.seenAt == nil {
                    mark = .future
                } else if ticked < witnessCount {
                    mark = .running
                } else {
                    checksShownDone = true
                    mark = timeline.witnessFailures > 0 ? .failed : .done
                }
            case .sent, .seen:
                mark = step.isDone ? .done : (step.isRunning ? .running : .future)
            case .payout where timeline.sideSwapFailed:
                // SideSwap said it will not pay out: a failed step, with the
                // same way to SideSwap's support as a late one.
                mark = .failed
            default:
                if !checksShownDone {
                    mark = step.isDone && timeline.seenAt == nil ? .done : .future
                } else {
                    mark = step.isDone ? .done : (step.isRunning ? .running : .future)
                }
            }
            let kind = step.kind
            let text = line(step, mark: mark, now: now)
            var rail = RailStep(
                id: kind.rawValue,
                title: timeline.stepTitle(kind) + (kind.isSideSwap ? "*" : ""),
                mark: mark,
                lights: kind == .block || kind == .payout,
                time: time(step, mark: mark, now: now),
                line: text,
                credit: kind.isBlockstream ? .blockstream : nil,
                ticks: kind == .checks && mark == .running ? (witnessCount, ticked) : nil,
                spoken: spoken(step, mark: mark, line: text, now: now)
            )
            if kind == .seen, mark == .running, blockstreamUnreachable, let onLookAgain {
                rail.action = RailStep.Action(title: "Look again", identifier: "blockstream-look-again", isBusy: isLooking, run: onLookAgain)
            }
            if mark == .running || mark == .failed, timeline.offersSideSwapContact(kind, at: now) {
                rail.action = RailStep.Action(
                    title: ShrincsMoveTimeline.contactSideSwap,
                    identifier: "sideswap-contact",
                    run: contactSideSwap
                )
            }
            moments.append(moment(step, mark: mark))
            return rail
        }
        for (index, stamp) in RailStamp.stamps(moments).enumerated() { rails[index].stamp = stamp }
        return rails
    }

    /// When a step happened by the clock: when it landed, or since when it
    /// has run. None for a step still to come or one not seen happening.
    private func moment(_ step: ShrincsMoveTimeline.Step, mark: RailStep.Mark) -> (date: Date, since: Bool)? {
        guard timeline.showsTime(step) else { return nil }
        switch mark {
        case .done, .failed: return step.end.map { ($0, false) }
        case .running: return step.kind == .checks ? nil : step.start.map { ($0, true) }
        case .future: return nil
        }
    }

    private func time(_ step: ShrincsMoveTimeline.Step, mark: RailStep.Mark, now: Date) -> String {
        guard step.kind != .checks, timeline.showsTime(step) else { return "" }
        switch mark {
        case .running:
            return step.start.map { ShrincsMoveTimeline.runningDuration(now.timeIntervalSince($0)) } ?? ""
        case .done, .failed:
            return step.duration.map(ShrincsMoveTimeline.duration) ?? ""
        case .future:
            return ""
        }
    }

    private func line(_ step: ShrincsMoveTimeline.Step, mark: RailStep.Mark, now: Date) -> String? {
        let kind = step.kind
        switch mark {
        case .future:
            return nil
        case .done, .failed:
            return timeline.doneLine(kind)
        case .running:
            if kind == .checks, ticked > 0 {
                return check?.shortLine(at: ticked - 1) ?? timeline.runningLine(kind, now: now, lastBlock: lastBlock)
            }
            return timeline.runningLine(kind, now: now, lastBlock: lastBlock, blockstreamUnreachable: blockstreamUnreachable)
        }
    }

    private func spoken(_ step: ShrincsMoveTimeline.Step, mark: RailStep.Mark, line: String?, now: Date) -> String {
        let where_: String
        switch mark {
        case .future: return "To come"
        case .running:
            where_ = step.start.flatMap { timeline.showsTime(step) ? $0 : nil }
                .map { "Under way, \(ShrincsMoveTimeline.spokenDuration(now.timeIntervalSince($0)))" } ?? "Under way"
        case .done:
            where_ = step.duration.flatMap { timeline.showsTime(step) ? $0 : nil }
                .map { "Done, \(ShrincsMoveTimeline.spokenDuration($0))" } ?? "Done"
        case .failed:
            where_ = step.kind.isSideSwap ? "Not paid out" : "Did not pass"
        }
        let credit = step.kind.isBlockstream ? "Blockstream. " : (step.kind.isSideSwap ? "SideSwap. " : "")
        return [where_, credit + (line ?? "")].filter { !$0.isEmpty }.joined(separator: ". ")
    }

    /// SideSwap's support asks for the order: it goes on the clipboard, then
    /// SideSwap's support page opens.
    private func contactSideSwap() {
        if let orderId = timeline.sideSwapOrderId {
            UIPasteboard.general.string = orderId
            HapticFeedback.notification(.success)
            ConfirmationToast.show("Copied SideSwap order ID")
        }
        openURL(ShrincsMoveTimeline.sideSwapSupportURL)
    }

    // MARK: - Once it is done

    @ViewBuilder
    private var extras: some View {
        VStack(alignment: .leading, spacing: 0) {
            if let check {
                BlockstreamNerdStats(check: check)
            }
            if let url = check?.explorerURL ?? timeline.explorerURL {
                RailLink(
                    title: "Open it in Blockstream's explorer",
                    url: url,
                    identifier: "shrincs-move-timeline-explorer"
                )
            }
        }
    }

    // MARK: - Timing

    /// The five checks come from one answer of Blockstream's, so they land
    /// together; on the vault screen they light one after another, a fifth of
    /// a second apart, so each can be read. Reduce Motion lights them at once.
    private func tickChecks() async {
        guard timeline.seenAt != nil else { return }
        guard ticked < witnessCount else { return }
        if reduceMotion || !isLive {
            withAnimation(FeltMotion.reducedFade) { ticked = witnessCount }
            return
        }
        while ticked < witnessCount {
            try? await Task.sleep(for: Self.tickGap)
            guard !Task.isCancelled else { return }
            withAnimation(FeltMotion.crossFade) { ticked += 1 }
        }
    }

    private func foldWhenDone() async {
        guard timeline.isFinished, !settled else { return }
        if isLive {
            try? await Task.sleep(for: Self.foldHold)
            guard !Task.isCancelled else { return }
        }
        withAnimation(foldAnimation) {
            settled = true
            folded = true
        }
    }
}

extension ShrincsMoveTimeline {
    var explorerURL: URL? {
        (swap ? LiquidNetwork.mainnet : LiquidNetwork.testnet).explorerTransactionURL(txid: txid)
    }

    /// A spend's check for a receipt felt did not watch: the Blockstream steps
    /// built from what Blockstream's API says now, with no times, since none
    /// were seen.
    static func record(txid: String, state: BlockstreamCheckState, network: LiquidNetwork) -> ShrincsMoveTimeline {
        let then = Date.distantPast
        var timeline = ShrincsMoveTimeline(txid: txid, swap: false, broadcastStartedAt: then, sentAt: then, lookupStartedAt: then)
        timeline.resumedAt = then.addingTimeInterval(1)
        timeline.readAfterwards = true
        if case .checked(let check) = state {
            timeline.seenAt = then
            timeline.witnessChecks = check.namedChecks.dropLast().map(\.passed)
            if check.confirmed {
                timeline.blockAt = then.addingTimeInterval(0.5)
                timeline.blockHeight = check.blockHeight
            }
        }
        return timeline
    }
}

extension BlockstreamEsploraCheck {
    /// One check in a few words, for the line under "Signature checked" as it lands.
    func shortLine(at index: Int) -> String? {
        let checks = namedChecks
        guard checks.indices.contains(index) else { return nil }
        let item = checks[index]
        guard item.passed else { return "\(item.title) did not pass" }
        switch item.id {
        case "leaf": return "Simplicity Taproot leaf, \(leafVersionHex ?? "0xbe")"
        case "cmr": return "Program commitment matches this vault"
        case "annex": return "No Taproot annex, \(witnessLengths.count) witness items"
        case "program": return "Pruned program, \((prunedProgramBytes ?? 0).formatted()) bytes"
        case "witness": return "SHRINCS signature, \((witnessPayloadBytes ?? 0).formatted()) bytes"
        default: return item.title
        }
    }
}
