import Foundation
import ShrincsKit

/// A move back out of the Liquid vault, step by step, as it happened: when
/// each step began and ended. It is kept with the spend, so the spend's
/// receipt shows the same timeline afterwards.
///
/// The steps, in order: sent to Liquid, seen by Blockstream, the signature
/// checked by Blockstream, in a Liquid block, and on mainnet SideSwap's
/// further blocks and its payout to the Bitcoin wallet. Every time is a real
/// event: nothing here is drawn for show.
struct ShrincsMoveTimeline: Codable, Equatable, Sendable {
    var txid: String
    /// Mainnet: the spend goes on through SideSwap to the Bitcoin wallet.
    var swap: Bool
    /// When the broadcast call went out, and when Liquid took the spend.
    var broadcastStartedAt: Date
    var sentAt: Date
    /// When felt first asked Blockstream about the spend: the card arrives then.
    var lookupStartedAt: Date?
    /// When Blockstream first answered with the spend.
    var seenAt: Date?
    /// Blockstream's five witness checks, in its order, once read.
    var witnessChecks: [Bool]?
    var blockAt: Date?
    var blockHeight: UInt32?
    /// How many Liquid blocks SideSwap waits for before paying out.
    var sideSwapBlocks = 2
    /// When SideSwap had counted them.
    var sideSwapBlocksAt: Date?
    var payoutAt: Date?
    var payoutTxid: String?
    /// What SideSwap last said about the payout ("Processing", "Done").
    var sideSwapState: String?
    /// SideSwap's order for the swap, kept with the move so its receipt
    /// still has it after the open order is cleared: it is what SideSwap's
    /// support asks for.
    var sideSwapOrderId: String?
    /// When SideSwap said it would not pay the swap out (its
    /// `InsufficientAmount`, a final state). Nil while it is still going.
    var sideSwapFailedAt: Date?
    /// The app picked the move up partway through, after a restart or from
    /// a build that kept no timeline: what happened before this was not seen
    /// happening, so those steps show as done with no time, and the card
    /// shows no total.
    var resumedAt: Date?
    /// Built for a receipt from Blockstream's record, after the move, rather
    /// than watched as it happened.
    var readAfterwards: Bool?

    enum Kind: String, CaseIterable, Sendable {
        case sent, seen, checks, block, sideSwapBlocks, payout

        /// Blockstream's own steps carry its mark.
        var isBlockstream: Bool { self == .seen || self == .checks || self == .block }
        /// SideSwap's steps, not Blockstream's: marked with an asterisk, and
        /// said so under the timeline.
        var isSideSwap: Bool { self == .sideSwapBlocks || self == .payout }
    }

    struct Step: Identifiable, Equatable, Sendable {
        let kind: Kind
        /// Nil until the step has begun.
        let start: Date?
        /// Nil until the step is done.
        let end: Date?
        var id: Kind { kind }
        var isDone: Bool { end != nil }
        var isRunning: Bool { start != nil && end == nil }
        var duration: TimeInterval? {
            guard let start, let end else { return nil }
            return max(end.timeIntervalSince(start), 0)
        }
    }

    var steps: [Step] {
        let seenStart = lookupStartedAt ?? sentAt
        var steps = [
            Step(kind: .sent, start: broadcastStartedAt, end: sentAt),
            Step(kind: .seen, start: seenStart, end: seenAt),
            Step(kind: .checks, start: seenAt, end: seenAt),
            Step(kind: .block, start: seenAt ?? (blockAt != nil ? seenStart : nil), end: blockAt),
        ]
        if swap {
            steps.append(Step(kind: .sideSwapBlocks, start: blockAt, end: sideSwapBlocksAt))
            steps.append(Step(kind: .payout, start: sideSwapBlocksAt, end: payoutAt))
        }
        return steps
    }

    /// Whether a step's time was seen: always, unless the move was picked up
    /// partway through and the step began before that.
    func showsTime(_ step: Step) -> Bool {
        guard let resumedAt else { return true }
        guard let start = step.start, start > resumedAt else { return false }
        if let end = step.end, end <= start { return false }
        return true
    }

    /// The running total and the folded line's time, unless picked up partway.
    var showsTotal: Bool { resumedAt == nil }

    /// Every step done: Liquid's block on Liquid Testnet, the payout on mainnet.
    var isFinished: Bool { finishedAt != nil }

    /// SideSwap said it will not pay this swap out.
    var sideSwapFailed: Bool { swap && sideSwapFailedAt != nil && payoutAt == nil }

    /// The move has come to its end, paid out or not: nothing more will happen.
    var hasEnded: Bool { isFinished || sideSwapFailed }

    /// The SideSwap step under way, if one is.
    var runningSideSwapStep: Kind? {
        guard swap, !hasEnded else { return nil }
        return steps.last { $0.kind.isSideSwap && $0.isRunning }?.kind
    }

    var finishedAt: Date? {
        guard seenAt != nil else { return nil }
        return swap ? payoutAt : blockAt
    }

    /// From the broadcast to the last step, or to `now` while it runs.
    func total(at now: Date) -> TimeInterval {
        max((finishedAt ?? sideSwapFailedAt.flatMap { sideSwapFailed ? $0 : nil } ?? now).timeIntervalSince(broadcastStartedAt), 0)
    }

    // MARK: - SideSwap's usual time

    /// How long SideSwap's payout usually takes once Liquid has the spend.
    /// SideSwap's API documentation: a peg-out its hot wallet can cover is
    /// paid after two Liquid confirmations, about two minutes; a larger one
    /// is "usually paid within 20-30 minutes". So past half an hour from the
    /// spend is past SideSwap's own normal.
    static let usualSideSwapTime: TimeInterval = 30 * 60

    /// The swap has taken longer than SideSwap's usual time and has not paid
    /// out. Counted from the broadcast, a real time even for a move picked up
    /// partway, since it comes from the saved order.
    func isPastSideSwapUsualTime(at now: Date) -> Bool {
        guard swap, !hasEnded else { return false }
        return now.timeIntervalSince(broadcastStartedAt) > Self.usualSideSwapTime
    }

    /// Whether a SideSwap step offers a way to SideSwap's support: the one
    /// running once the swap is past its usual time, or the one that failed.
    func offersSideSwapContact(_ kind: Kind, at now: Date) -> Bool {
        guard kind.isSideSwap else { return false }
        if sideSwapFailed { return kind == .payout }
        return isPastSideSwapUsualTime(at: now) && runningSideSwapStep == kind
    }

    /// Blockstream's six checks: the five on the witness and the block.
    static let checkCount = 6

    var checksPassed: Int {
        (witnessChecks ?? []).filter { $0 }.count + (blockAt != nil ? 1 : 0)
    }

    var witnessFailures: Int {
        (witnessChecks ?? []).filter { !$0 }.count
    }

    // MARK: - Words

    /// The card keeps Blockstream's name, SideSwap's steps included: they
    /// are marked, and the note under the timeline says whose they are.
    static let title = "Checked by Blockstream"
    static let sideSwapNote = "SideSwap's steps. Blockstream checks the spend on Liquid; SideSwap swaps it back to bitcoin."
    /// Under a SideSwap step that is late or failed: copies the order ID and
    /// opens SideSwap's support page.
    static let contactSideSwap = "Contact SideSwap"
    /// SideSwap's support form, which asks for a transaction ID and answers
    /// within a day (sideswap.io/support).
    static let sideSwapSupportURL = URL(string: "https://sideswap.io/support/")!

    /// The folded card's line: the checks and how long it all took.
    var finishedLine: String {
        let time = showsTotal
            ? ", " + Self.duration(total(at: finishedAt ?? Date())) + (finishedAt.map { ", " + RailStamp.doneAt($0) } ?? "")
            : ""
        let failed = Self.checkCount - checksPassed
        if failed == 0 { return "Passed all \(Self.checkCount) checks\(time)" }
        return "\(failed) of \(Self.checkCount) checks did not pass\(time)"
    }

    func stepTitle(_ kind: Kind) -> String {
        switch kind {
        case .sent: "Sent to Liquid"
        case .seen: "Seen by Blockstream"
        case .checks: "Signature checked"
        case .block: "In a Liquid block"
        case .sideSwapBlocks: sideSwapBlocks == 2 ? "A second Liquid block" : "\(sideSwapBlocks) Liquid blocks"
        case .payout: "Bitcoin sent to your wallet"
        }
    }

    /// What a step says once it is done.
    func doneLine(_ kind: Kind) -> String {
        switch kind {
        case .sent:
            return OpaqueString.middleTruncated(txid)
        case .seen:
            if readAfterwards == true { return "Read from Blockstream's Liquid API" }
            if let blockAt, let seenAt, blockAt <= seenAt { return "Already in a Liquid block" }
            return "In the Liquid mempool"
        case .checks:
            let count = witnessChecks?.count ?? 5
            let failed = witnessFailures
            if failed == 0 { return "\(count) of \(count) checks passed" }
            return failed == 1 ? "1 check did not pass" : "\(failed) checks did not pass"
        case .block:
            return blockHeight.map { "Block \($0.formatted())" } ?? "In a block"
        case .sideSwapBlocks:
            guard let blockHeight else { return "SideSwap pays out" }
            let last = blockHeight + UInt32(max(sideSwapBlocks - 1, 0))
            return "Block \(last.formatted()), SideSwap pays out"
        case .payout:
            if sideSwapFailed { return "SideSwap says the amount was too small to pay out" }
            return payoutTxid.map { "Payout \(OpaqueString.middleTruncated($0))" } ?? "Paid out"
        }
    }

    /// What a step says while it runs. `lastBlock` is the newest Liquid block
    /// felt knows of, for when the next one is due.
    func runningLine(_ kind: Kind, now: Date, lastBlock: Date?, blockstreamUnreachable: Bool = false) -> String {
        switch kind {
        case .sent:
            return "Broadcasting"
        case .seen:
            if blockstreamUnreachable { return readAfterwards == true ? "Couldn't reach Blockstream" : "Couldn't reach Blockstream, trying again" }
            return "Reading Blockstream's Liquid API"
        case .checks:
            return "Reading the witness"
        case .block:
            return "Next Liquid block \(Self.nextBlock(now: now, lastBlock: lastBlock))"
        case .sideSwapBlocks:
            if isPastSideSwapUsualTime(at: now) { return Self.pastUsualLine }
            let more = max(sideSwapBlocks - 1, 1)
            let wait = more == 1 ? "one more" : "\(more) more"
            return "SideSwap waits for \(wait), \(Self.nextBlock(now: now, lastBlock: blockAt ?? lastBlock))"
        case .payout:
            // Said plainly whose step it is and what SideSwap last said:
            // its payout has no usual time to promise. Past SideSwap's own
            // usual time, it says so, and that felt is still watching.
            if isPastSideSwapUsualTime(at: now) { return Self.pastUsualLine }
            if sideSwapState == "Processing" { return "Waiting for SideSwap, which is processing the payout" }
            return "Waiting for SideSwap to send your bitcoin"
        }
    }

    /// A SideSwap step past SideSwap's usual time: plain, without alarm.
    static let pastUsualLine = "Slower than SideSwap's usual 30 minutes. felt is still watching"

    // MARK: - Time

    /// A Liquid block comes every minute.
    static let blockInterval: TimeInterval = 60

    /// When the next Liquid block is due, from the newest one felt knows of:
    /// "in about 30 s", or "any moment now" in the few seconds either side of
    /// the minute (felt looks for the block every 5 seconds, so it may have
    /// come and not yet been seen).
    static func nextBlock(now: Date, lastBlock: Date?) -> String {
        guard let lastBlock else { return "within about a minute" }
        let since = now.timeIntervalSince(lastBlock)
        let phase = since.truncatingRemainder(dividingBy: blockInterval)
        let into = phase < 0 ? phase + blockInterval : phase
        if into < 8 || into > blockInterval - 6 { return "any moment now" }
        let left = blockInterval - into
        return "in about \(Int((left / 10).rounded(.up)) * 10) s"
    }

    /// "0.9 s" for a finished step under ten seconds, "38 s", "2 min 12 s",
    /// "2 h 14 min".
    static func duration(_ seconds: TimeInterval) -> String {
        let s = max(seconds, 0)
        if s < 10 { return "\(s.formatted(.number.precision(.fractionLength(1)))) s" }
        if s < 60 { return "\(Int(s)) s" }
        let whole = Int(s)
        // A slow payout runs for hours: hours and minutes, no seconds.
        if whole >= 3_600 { return "\(whole / 3_600) h \(whole % 3_600 / 60) min" }
        return "\(whole / 60) min \(whole % 60) s"
    }

    /// A running clock in whole seconds, so it does not flicker.
    static func runningDuration(_ seconds: TimeInterval) -> String {
        let s = max(seconds, 0)
        if s < 60 { return "\(Int(s)) s" }
        let whole = Int(s)
        // A slow payout runs for hours: hours and minutes, no seconds.
        if whole >= 3_600 { return "\(whole / 3_600) h \(whole % 3_600 / 60) min" }
        return "\(whole / 60) min \(whole % 60) s"
    }

    /// The same, spoken.
    static func spokenDuration(_ seconds: TimeInterval) -> String {
        let units: Set<Duration.UnitsFormatStyle.Unit> = seconds >= 3_600 ? [.hours, .minutes] : [.minutes, .seconds]
        return Duration.seconds(max(seconds, 0)).formatted(.units(allowed: units, width: .wide, fractionalPart: .show(length: seconds < 10 ? 1 : 0)))
    }

    // MARK: - Samples

    /// A finished mainnet move, for the catalogue.
    static func sample(swap: Bool, finished: Bool = true, at now: Date = Date()) -> ShrincsMoveTimeline {
        let start = now.addingTimeInterval(finished ? -140 : -22)
        var t = ShrincsMoveTimeline(
            txid: "c9ba05b2d46ccbfe718543e0393e3429146a6976368d1d8686aa59fb2093661f",
            swap: swap,
            broadcastStartedAt: start,
            sentAt: start.addingTimeInterval(0.4),
            lookupStartedAt: start.addingTimeInterval(1.3)
        )
        t.seenAt = start.addingTimeInterval(2.2)
        t.witnessChecks = [true, true, true, true, true]
        guard finished else { return t }
        t.blockAt = start.addingTimeInterval(40)
        t.blockHeight = 3_412_880
        if swap {
            t.sideSwapBlocksAt = start.addingTimeInterval(97)
            t.payoutAt = start.addingTimeInterval(128)
            t.payoutTxid = "7f3ac1d0b2e94a51c6d7a8e3f0b1c2d3e4f5a6b7c8d9e0f1a2b3c4d5e09c21e4"
        }
        return t
    }

    /// A mainnet move whose payout is past SideSwap's usual time, or that
    /// SideSwap said it will not pay, for the catalogue.
    static func lateSample(failed: Bool = false, at now: Date = Date()) -> ShrincsMoveTimeline {
        let start = now.addingTimeInterval(-(2 * 60 * 60 + 14 * 60))
        var t = ShrincsMoveTimeline(
            txid: "c9ba05b2d46ccbfe718543e0393e3429146a6976368d1d8686aa59fb2093661f",
            swap: true,
            broadcastStartedAt: start,
            sentAt: start.addingTimeInterval(0.4),
            lookupStartedAt: start.addingTimeInterval(1.3)
        )
        t.seenAt = start.addingTimeInterval(2.2)
        t.witnessChecks = [true, true, true, true, true]
        t.blockAt = start.addingTimeInterval(40)
        t.blockHeight = 3_412_880
        t.sideSwapBlocksAt = start.addingTimeInterval(97)
        t.sideSwapState = failed ? "InsufficientAmount" : "Processing"
        t.sideSwapOrderId = "c328f861519afb1847ca306a0022fc7201e207215c2a651c2e3e7f7b0152c4da"
        if failed { t.sideSwapFailedAt = start.addingTimeInterval(99) }
        return t
    }
}
