import Foundation

/// What Home shows while the wallet has no activity: the next block, filling
/// as the minutes since the newest block pass, beside the three newest
/// blocks, and nothing else (DESIGN.md, "Empty states"). Worked out here from
/// plain values so it can be tested; `NewestBlocksStrip` draws it.
struct NewestBlocks: Equatable {
    /// One block in the strip.
    struct Item: Equatable, Identifiable {
        enum Kind: Equatable {
            /// The block being mined now. `fill` rises with the minutes since
            /// the newest block and stops at `fillCeiling`.
            case next(fill: Double)
            /// A block on the chain.
            case mined
            /// Nothing known yet, before the first answer from the server:
            /// the shape alone. The leading one is glass.
            case placeholder(leading: Bool)
        }

        /// The block's height, so the next block stays the same block once
        /// it is found and moves into the chain.
        let id: String
        let kind: Kind
        /// The height. Empty on a placeholder.
        let top: String
        /// When it was mined, or when the next one is likely. Empty on a placeholder.
        let bottom: String
    }

    let items: [Item]
    /// What a screen reader says for the whole strip.
    let spoken: String

    /// The next block and the three newest.
    static let slots = 4
    /// About how many minutes apart blocks come on the network. An average,
    /// never a promise.
    static func usualGap(_ network: BitcoinNetwork) -> Double {
        network.blockInterval / 60
    }
    /// The next block's liquid stops here, as a waiting block's does when no
    /// one knows when it is due: a full block would claim it is late.
    static let fillCeiling = BlockConfirmation.unknownFillCeiling

    init(blocks: [ChainBlock], network: BitcoinNetwork, now: Date, serverUnreachable: Bool = false) {
        let newest = Array(blocks.prefix(Self.slots - 1))
        guard let tip = newest.first else {
            items = (0..<Self.slots).map {
                Item(id: "p\($0)", kind: .placeholder(leading: $0 == 0), top: "", bottom: "")
            }
            spoken = serverUnreachable ? "Newest blocks unavailable." : "Newest blocks, loading."
            return
        }
        // A miner's clock can run a little ahead; that block is just in.
        let minutes = max(0, now.timeIntervalSince(tip.time) / 60)
        let nextHeight = tip.height &+ 1
        var list = [Item(
            id: "h\(nextHeight)",
            kind: .next(fill: Self.upcomingFill(minutesSinceNewest: minutes, network: network)),
            top: BlockConfirmation.height(nextHeight),
            bottom: Self.upcomingLabel(minutesSinceNewest: minutes, network: network)
        )]
        list += newest.map {
            Item(id: "h\($0.height)", kind: .mined, top: BlockConfirmation.height($0.height),
                 bottom: BlockConfirmation.ago($0.time, now: now))
        }
        while list.count < Self.slots {
            list.append(Item(id: "p\(list.count)", kind: .placeholder(leading: false), top: "", bottom: ""))
        }
        items = list

        let next = "Next block \(BlockConfirmation.height(nextHeight)), "
            + Self.upcomingSpoken(minutesSinceNewest: minutes, network: network)
        let mined = list.filter { $0.kind == .mined }.map { "Block \($0.top), \($0.bottom)" }
        spoken = ([next] + mined).joined(separator: ". ") + "."
    }

    // MARK: Blocks leaving

    /// A block that has left the strip, and the place it moves to on its way out.
    struct Departure: Equatable {
        let item: Item
        /// Past the last slot when the chain moves along: the block keeps the
        /// chain's pace and spacing, as if it were one more place along.
        /// Its own place when the chain did not simply move along.
        let slot: Int
    }

    /// The blocks in `old` that are not in `new`, each with where it goes.
    /// When every block that stays moves the same number of places right,
    /// the ones leaving move that far too; otherwise they fade where they
    /// are. Placeholders are not blocks and are left out: they fade in place.
    static func departures(from old: [Item], to new: [Item]) -> [Departure] {
        let newIndex = Dictionary(uniqueKeysWithValues: new.enumerated().map { ($1.id, $0) })
        let isBlock: (Item) -> Bool = { if case .placeholder = $0.kind { false } else { true } }
        let shifts = Set(old.enumerated().compactMap { index, item in
            isBlock(item) ? newIndex[item.id].map { $0 - index } : nil
        })
        let shift = shifts.count == 1 ? max(0, shifts.first ?? 0) : 0
        return old.enumerated().compactMap { index, item in
            guard isBlock(item), newIndex[item.id] == nil else { return nil }
            return Departure(item: item, slot: index + shift)
        }
    }

    // MARK: The next block

    /// "in ~7 min" for the network's usual gap after the newest block, then
    /// "soon" until a block is found. Never "late": blocks keep no timetable.
    /// On Regtest a block comes only when someone mines one: "next".
    static func upcomingLabel(minutesSinceNewest minutes: Double, network: BitcoinNetwork) -> String {
        guard network != .regtest else { return "next" }
        guard minutes.isFinite else { return "soon" }
        let left = usualGap(network) - max(0, minutes)
        return left >= 1 ? "in ~\(Int(left.rounded())) min" : "soon"
    }

    /// How full the next block is: rising over the usual gap to the ceiling,
    /// then still. Empty on Regtest, which has no usual gap.
    static func upcomingFill(minutesSinceNewest minutes: Double, network: BitcoinNetwork) -> Double {
        guard network != .regtest else { return 0 }
        guard minutes.isFinite else { return fillCeiling }
        return min(max(0, minutes) / usualGap(network), 1) * fillCeiling
    }

    private static func upcomingSpoken(minutesSinceNewest minutes: Double, network: BitcoinNetwork) -> String {
        guard network != .regtest else { return "when it is mined" }
        let left = usualGap(network) - max(0, minutes)
        guard left >= 1 else { return "soon" }
        let whole = Int(left.rounded())
        return "in about \(whole) \(whole == 1 ? "minute" : "minutes")"
    }
}
