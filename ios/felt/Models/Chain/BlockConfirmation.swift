import Foundation

/// What the block confirmation card shows: the payment being waited on, set
/// beside the newest blocks on the chain, and a stage with one line under it
/// saying where it stands. Worked out here from plain values so it can be
/// tested without a screen; `BlockConfirmationCard` draws it.
///
/// The card has three scenes:
/// - **The strip:** four blocks. While a payment waits, the first is the
///   payment itself, set a little apart, and the other three are the newest
///   blocks, newest first. Once it is in a block, that block takes its place
///   in the chain and newer blocks come in ahead of it.
/// - **Guarding:** once the vault's own block has left the strip, the strip
///   gives way to the vault's 79 secrets, a grid in which a padlock is drawn
///   one tone brighter.
/// - **Settled:** once a payment's own block has left the strip, the strip
///   gives way to that green block alone. Every settled transaction's receipt
///   shows it.
struct BlockConfirmation: Equatable {
    /// The payment, told the way the card tells it.
    enum Story: Equatable {
        /// An ordinary payment, sent or received.
        case payment(Payment)
        /// The quantum vault, at one stage of its journey.
        case vault(Vault)
    }

    struct Payment: Equatable {
        var isIncoming: Bool
        var sentAt: Date
        /// How long a payment like it usually waits for its block. Unknown
        /// for a payment someone else made, whose fee the wallet cannot see.
        var expectedWait: TimeInterval?
        /// The height of its block, once it is in one.
        var confirmedHeight: UInt32?
        /// The time of its block, once it is in one.
        var confirmedAt: Date?
        /// What it brings in, in sat, for an incoming payment: written on its
        /// block while it waits.
        var amount: UInt64?
    }

    struct Vault: Equatable {
        enum Stage: Equatable {
            case movingIn, protected, searching, sending, movingOut, movedOut
        }
        var stage: Stage
        /// The payment being waited on, while one is.
        var sentAt: Date?
        var expectedWait: TimeInterval?
        /// The block that took the bitcoin in.
        var inHeight: UInt32?
        /// The block that took the vault's spend.
        var outHeight: UInt32?
        /// The tries so far, while searching, and the tries it takes on average.
        var tries: UInt64 = 0
        var expectedTries: Double = 0
        /// What is moving, in sat: written on the waiting block.
        var amount: UInt64?
    }

    enum Scene: Equatable {
        case strip
        /// The vault, its own block gone from the strip, `blocks` after it.
        case guarding(blocks: Int)
        /// The payment, its own block gone from the strip.
        case settled
        /// The vault's bitcoin back in the wallet, its block gone from the
        /// strip: the vault's grid with a green check where its padlock stood.
        case checked
    }

    /// One block in the strip.
    struct Item: Equatable, Identifiable {
        enum Kind: Equatable {
            /// The payment, not yet in a block. `fill` runs from 0 when it is
            /// sent to 1 when it is due; it is held below 1 when no one knows
            /// when it is due.
            case waiting(fill: Double)
            /// The phone looking for the vault's spend.
            case searching
            /// Somebody else's block.
            case mined
            /// The block with the payment in it.
            case yours
            /// The block that took the bitcoin into the vault, while it is there.
            case vault
        }

        /// Stays the same while a block moves along the strip and while the
        /// payment goes from waiting to in a block, so it changes in place.
        let id: String
        let kind: Kind
        /// The height, or what the block is to you.
        let top: String
        /// When it was mined. On a waiting payment, when it is due or how
        /// late it is.
        let bottom: String
        /// A waiting payment gone late: its time is drawn in the caution colour.
        var bottomIsCaution = false
        /// The amount written on a waiting block of your own.
        var mark: String?
        let spoken: String
    }

    let scene: Scene
    let items: [Item]
    /// The payment's own block leads the strip and stands apart from the chain.
    let leads: Bool
    /// The stage, centred under the blocks.
    let title: String
    /// One line under it saying where it stands. A waiting payment's time
    /// to go is under its own block, not here.
    let detail: String

    /// What a screen reader says for the whole card.
    var spoken: String {
        let blocks = scene == .strip ? items.map(\.spoken) : []
        return ([title, detail] + blocks).filter { !$0.isEmpty }.joined(separator: ". ")
    }

    // MARK: - Working it out

    /// The share of the strip's fill a payment of unknown timing reaches, so a
    /// full block always means late and nothing claims that without knowing.
    static let unknownFillCeiling = 0.85
    /// When a payment of unknown timing is treated as due, only for its fill:
    /// one block, ten minutes where the network's own time is not given.
    static let assumedWait: TimeInterval = 10 * 60
    /// A minute's grace before a payment counts as late.
    static let lateGrace: TimeInterval = 60
    /// The strip shows four blocks; a block this many behind the newest has
    /// left it.
    static let stripDepth = 4
    /// `blockInterval` is the network's usual block time; ten minutes unless
    /// the network says otherwise. With no blocks known, a payment confirmed
    /// four of them ago is taken to have left the strip.
    init(story: Story, blocks: [ChainBlock], now: Date, blockInterval: TimeInterval = MempoolHistogram.blockInterval) {
        let newest = blocks.first
        let next = newest.flatMap { $0.height < UInt32.max ? $0.height + 1 : nil }

        /// How many blocks have come after `height`; `nil` when no blocks are known.
        func depth(_ height: UInt32) -> Int? {
            guard let newest else { return nil }
            return newest.height > height ? Int(newest.height - height) : 0
        }
        func hasLeft(_ height: UInt32, at time: Date?) -> Bool {
            if let depth = depth(height) { return depth >= Self.stripDepth }
            return time.map { now.timeIntervalSince($0) >= Double(Self.stripDepth) * blockInterval } ?? false
        }

        // The lead, if the payment is not yet in a block, and which block in
        // the chain is ours and how it shows.
        var lead: (id: String, kind: Item.Kind, top: String, sentAt: Date?, expected: TimeInterval?, amount: UInt64?)?
        var marks: [UInt32: (id: String, kind: Item.Kind, top: String)] = [:]
        var scene = Scene.strip
        let title: String
        var detail: String

        /// The time under a waiting block: when it is due, or how late it is.
        func due(_ sentAt: Date?, _ expected: TimeInterval?) -> String {
            guard let sentAt, expected != nil else { return "" }
            if let late = Self.minutesLate(
                sentAt: sentAt, expected: expected, now: now, blocks: blocks, blockInterval: blockInterval
            ) {
                return Self.lateText(minutes: late)
            }
            return Self.dueText(sentAt: sentAt, expected: expected, now: now)
        }
        func isLate(_ sentAt: Date?, _ expected: TimeInterval?) -> Bool {
            sentAt.flatMap {
                Self.minutesLate(sentAt: $0, expected: expected, now: now, blocks: blocks, blockInterval: blockInterval)
            } != nil
        }
        /// "14:01", the clock time a waiting payment is due, when anyone knows.
        func dueBy(_ sentAt: Date?, _ expected: TimeInterval?) -> String? {
            guard let sentAt, let expected else { return nil }
            return sentAt.addingTimeInterval(expected).formatted(date: .omitted, time: .shortened)
        }

        switch story {
        case .payment(let payment):
            let confirmed = payment.confirmedHeight != nil || payment.confirmedAt != nil
            if confirmed, payment.confirmedHeight == nil {
                // In a block the wallet knows only the time of: settled, by that time.
                scene = .settled
                title = "Settled"
                detail = payment.confirmedAt.map { "On \(Self.settledDate($0, now: now))." } ?? ""
            } else if let height = payment.confirmedHeight {
                title = "In block \(Self.height(height))"
                marks[height] = ("tx", .yours, "Yours")
                if hasLeft(height, at: payment.confirmedAt) {
                    scene = .settled
                    detail = payment.confirmedAt.map { "Settled \(Self.settledDate($0, now: now))." } ?? "Settled."
                } else {
                    detail = (payment.isIncoming ? "It counts toward your balance now." : "It is in the chain now.")
                        + Self.since(height, in: blocks)
                }
            } else {
                title = payment.isIncoming ? "Pending" : "Waiting for a block"
                lead = ("tx", .waiting(fill: 0), "Yours", payment.sentAt, payment.expectedWait,
                        payment.isIncoming ? payment.amount : nil)
                if isLate(payment.sentAt, payment.expectedWait) {
                    detail = Self.lateDetail(newest: newest)
                } else if payment.isIncoming {
                    detail = "Added to your balance once it is in a block."
                } else if let time = dueBy(payment.sentAt, payment.expectedWait) {
                    detail = "Expected by \(time)."
                } else {
                    detail = next.map { "Block \(Self.height($0)) is next." } ?? ""
                }
            }

        case .vault(let vault):
            if let height = vault.inHeight {
                // The vault's own block: locked while the bitcoin is in it, an
                // ordinary block once the bitcoin has left.
                switch vault.stage {
                case .protected, .searching: marks[height] = ("in", .vault, "Vault")
                default: marks[height] = ("in", .mined, Self.height(height))
                }
            }
            if let height = vault.outHeight, vault.stage == .movedOut {
                marks[height] = ("out", .yours, "Yours")
            }
            let late = isLate(vault.sentAt, vault.expectedWait)
            let time = dueBy(vault.sentAt, vault.expectedWait)
            switch vault.stage {
            case .movingIn:
                lead = ("in", .waiting(fill: 0), "Into vault", vault.sentAt, vault.expectedWait, vault.amount)
                title = "Moving in"
                detail = late ? Self.lateDetail(newest: newest)
                    : time.map { "Protected by about \($0)." } ?? "Protected once it is in a block."
            case .protected:
                title = "Protected"
                let count = vault.inHeight.flatMap { depth($0) }
                scene = .guarding(blocks: count ?? 0)
                if let height = vault.inHeight, let count, count > 0 {
                    detail = "Locked by hashes since block \(Self.height(height)), \(Self.blocksText(count)) ago. Only your 12 words can open it."
                } else if let height = vault.inHeight {
                    detail = "Locked by hashes in block \(Self.height(height)). Only your 12 words can open it."
                } else {
                    detail = "Locked by hashes. Only your 12 words can open it."
                }
            case .searching:
                lead = ("out", .searching, "Opening", nil, nil, nil)
                title = "Searching"
                var tries = vault.tries > 0 ? "\(vault.tries.millionsText.capitalizedFirst) tries so far" : ""
                if vault.expectedTries > 0 {
                    let average = VaultExplainer.triesText(vault.expectedTries).replacingOccurrences(of: "about ", with: "")
                    tries += tries.isEmpty ? "About \(average) tries on average" : ", about \(average) on average"
                }
                detail = (tries.isEmpty ? "" : tries + ". ") + "Keep felt open."
            case .sending:
                // Found and kept, being handed to the network: not on its way
                // until the server has it, so no time is promised yet.
                lead = ("out", .waiting(fill: 0), "Out of vault", nil, nil, vault.amount)
                title = "Sending"
                detail = "Handing the vault's spend to the network. Nothing has left your iPhone until it does."
            case .movingOut:
                lead = ("out", .waiting(fill: 0), "Out of vault", vault.sentAt, vault.expectedWait, vault.amount)
                title = "Moving out"
                detail = late ? Self.lateDetail(newest: newest)
                    : time.map { "Back in your wallet by about \($0)." } ?? "Back in your wallet once it is in a block."
            case .movedOut:
                title = "Back in your wallet"
                if let height = vault.outHeight, hasLeft(height, at: nil) {
                    scene = .checked
                    detail = "Settled in block \(Self.height(height)). This vault is used up."
                } else if let height = vault.outHeight {
                    detail = "In block \(Self.height(height)). This vault is used up."
                } else {
                    detail = "This vault is used up. felt makes a new one next time."
                }
            }
        }

        // The chain: the newest blocks, with any block of ours the server has
        // not listed yet put in its place, so ours never waits on that list.
        var chain = blocks
        for height in marks.keys.sorted() where !chain.contains(where: { $0.height == height }) {
            if height > (newest?.height ?? 0) { chain.insert(ChainBlock(height: height, time: now), at: 0) }
        }
        chain.sort { $0.height > $1.height }

        var items: [Item] = []
        if let lead {
            var kind = lead.kind
            if case .waiting = lead.kind {
                kind = .waiting(fill: lead.sentAt.map {
                    Self.fill(sentAt: $0, expected: lead.expected, now: now, blockInterval: blockInterval)
                } ?? 0)
            }
            let when = due(lead.sentAt, lead.expected)
            let state = kind == .searching ? "searching" : "not in a block yet"
            items.append(Item(
                id: lead.id, kind: kind, top: lead.top, bottom: when,
                bottomIsCaution: isLate(lead.sentAt, lead.expected),
                mark: lead.amount.map(Self.compactAmount),
                spoken: ([lead.top, state, when].filter { !$0.isEmpty }).joined(separator: ", ")
            ))
        }
        for block in chain.prefix(lead == nil ? 4 : 3) {
            let ago = Self.ago(block.time, now: now)
            if let mark = marks[block.height] {
                items.append(Item(
                    id: mark.id, kind: mark.kind, top: mark.top, bottom: ago,
                    spoken: "\(mark.top), block \(Self.height(block.height)), \(ago)"
                ))
            } else {
                items.append(Item(
                    id: "h\(block.height)", kind: .mined, top: Self.height(block.height), bottom: ago,
                    spoken: "Block \(Self.height(block.height)), \(ago)"
                ))
            }
        }

        self.scene = scene
        self.items = items
        self.leads = lead != nil
        self.title = title
        self.detail = detail
    }

    // MARK: - Words

    /// Heights and counts group their digits with a comma, as amounts do.
    private static let grouped: NumberFormatter = {
        let formatter = NumberFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.numberStyle = .decimal
        formatter.groupingSeparator = ","
        formatter.decimalSeparator = "."
        formatter.usesGroupingSeparator = true
        formatter.maximumFractionDigits = 2
        return formatter
    }()

    static func number(_ value: Double) -> String {
        grouped.string(from: NSNumber(value: value)) ?? String(value)
    }

    static func height(_ height: UInt32) -> String {
        number(Double(height))
    }

    /// An amount small enough for a block's face: in full up to 99,999, then
    /// "250k", "1.25M", "10M". The exact amount is the large one above the card.
    static func compactAmount(_ sats: UInt64) -> String {
        func short(_ value: Double) -> String {
            let places = value < 10 ? 2 : (value < 100 ? 1 : 0)
            let factor = pow(10, Double(places))
            return number((value * factor).rounded(.down) / factor)
        }
        let value = Double(sats)
        if sats < 100_000 { return number(value) }
        if sats < 1_000_000 { return short(value / 1_000) + "k" }
        if sats < 1_000_000_000 { return short(value / 1_000_000) + "M" }
        return short(value / 1_000_000_000) + "B"
    }

    /// "1 block", "12 blocks".
    static func blocksText(_ count: Int) -> String {
        count == 1 ? "1 block" : "\(number(Double(count))) blocks"
    }

    /// "6 Dec, 21:12"; "12 Jan 2009, 04:30" in another year, which would
    /// otherwise read as this one.
    static func settledDate(_ date: Date, now: Date = Date()) -> String {
        let sameYear = Calendar.current.isDate(date, equalTo: now, toGranularity: .year)
        return sameYear
            ? date.formatted(.dateTime.day().month(.abbreviated).hour().minute())
            : date.formatted(.dateTime.day().month(.abbreviated).year().hour().minute())
    }

    /// "just now", "4 min ago", "2 h ago", "3 d ago", then the date: a
    /// server that has not answered for days, or Regtest's genesis block from
    /// 2011, never reads "312 h ago".
    static func ago(_ time: Date, now: Date) -> String {
        let rawMinutes = now.timeIntervalSince(time) / 60
        guard rawMinutes.isFinite else {
            return time.formatted(.dateTime.day().month(.abbreviated).year())
        }
        if rawMinutes < 1 { return "just now" }
        if rawMinutes >= Double(30 * 24 * 60) {
            return time.formatted(.dateTime.day().month(.abbreviated).year())
        }
        let minutes = Int(rawMinutes)
        if minutes < 90 { return "\(minutes) min ago" }
        if minutes < 48 * 60 { return "\(minutes / 60) h ago" }
        return "\(minutes / (24 * 60)) d ago"
    }

    /// "16 min late", "2 h late", "3 d late": the steps of `ago`, so a
    /// payment stuck for days never reads "71 h late".
    static func lateText(minutes: Int) -> String {
        if minutes < 90 { return "\(minutes) min late" }
        if minutes < 48 * 60 { return "\(minutes / 60) h late" }
        return "\(minutes / (24 * 60)) d late"
    }

    /// Whole minutes past due, once a payment is late: past due and its
    /// grace, and, when the newest blocks are known, the block it was due in
    /// has come without it. Blocks come at random, ten minutes apart only on
    /// average, so the clock alone never calls a payment late while no block
    /// has come to leave it out: until one does, it is "due now".
    ///
    /// The blocks due are its wait in blocks of `blockInterval`. When every known
    /// block came after it was sent, more may have come than the list holds,
    /// so the clock decides; with no blocks known at all, likewise.
    static func minutesLate(
        sentAt: Date, expected: TimeInterval?, now: Date, blocks: [ChainBlock],
        blockInterval: TimeInterval = MempoolHistogram.blockInterval
    ) -> Int? {
        guard let expected, expected.isFinite, expected >= 0 else { return nil }
        let over = now.timeIntervalSince(sentAt) - expected
        guard over.isFinite, over >= lateGrace else { return nil }
        let since = blocks.filter { $0.time > sentAt }.count
        let rawDue = (expected / blockInterval).rounded()
        let due = rawDue.isFinite && rawDue < Double(Int.max) ? max(1, Int(rawDue)) : Int.max
        if since < due, since < blocks.count { return nil }
        let rawMinutes = over / 60
        guard rawMinutes.isFinite else { return nil }
        return rawMinutes >= Double(Int.max) ? Int.max : Int(rawMinutes)
    }

    static func fill(
        sentAt: Date, expected: TimeInterval?, now: Date,
        blockInterval: TimeInterval = assumedWait
    ) -> Double {
        let elapsed = max(0, now.timeIntervalSince(sentAt))
        guard elapsed.isFinite else { return 1 }
        guard let expected, expected.isFinite, expected > 0 else {
            return min(unknownFillCeiling, elapsed / blockInterval * unknownFillCeiling)
        }
        return min(1, elapsed / expected)
    }

    /// "in 6 min", "in 3 h", "due now" once its time has passed with no
    /// block to leave it out, or nothing when no one knows.
    static func dueText(sentAt: Date, expected: TimeInterval?, now: Date) -> String {
        guard let expected, expected.isFinite, expected >= 0 else { return "" }
        let left = expected - now.timeIntervalSince(sentAt)
        guard left.isFinite else { return "" }
        if left <= 0 { return "due now" }
        let rawMinutes = (left / 60).rounded(.up)
        guard rawMinutes.isFinite, rawMinutes <= Double(365 * 24 * 60) else { return "in >1 y" }
        let minutes = max(1, Int(rawMinutes))
        return minutes < 90 ? "in \(minutes) min" : "in \(Int((Double(minutes) / 60).rounded())) h"
    }

    private static func lateDetail(newest: ChainBlock?) -> String {
        (newest.map { "Not in block \(height($0.height)). " } ?? "")
            + "Fees went up after it was sent, so it goes through once they come back down."
    }

    /// " 2 blocks have come since."
    private static func since(_ height: UInt32, in blocks: [ChainBlock]) -> String {
        guard let newest = blocks.first, newest.height > height else { return "" }
        let count = Int(newest.height - height)
        return count == 1 ? " 1 block has come since." : " \(count) blocks have come since."
    }
}

private extension String {
    var capitalizedFirst: String { prefix(1).uppercased() + dropFirst() }
}

extension UInt64 {
    /// "3.1 billion", "3.2 million", "640 thousand".
    var millionsText: String {
        let posix = Locale(identifier: "en_US_POSIX")
        if self >= 1_000_000_000 {
            return "\(String(format: "%.1f", locale: posix, Double(self) / 1_000_000_000)) billion"
        }
        return self >= 1_000_000
            ? "\(String(format: "%.1f", locale: posix, Double(self) / 1_000_000)) million"
            : "\(BlockConfirmation.number(Double(self / 1_000))) thousand"
    }
}
