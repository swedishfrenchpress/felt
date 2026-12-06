import Foundation

/// How positions and pins take commitments out of the pool, and how many
/// orders of a spend's openings the script would accept.
///
/// The pool is the list of commitments still in the script's hands, in stack
/// order: place 0 is the top. An entry is named by the place it starts at, 0
/// to N - 1, which is also its index in the vault's list of secrets.
///
/// - Every position gives an index and takes the commitment at that place.
/// - The i-th pinned position (i from 1) then takes one more: the commitment
///   that is now i - 1 places below the place it just emptied. That one has
///   to be opened by its tag, SHA-256 of its opening, not by the opening.
enum PoolRule {
    struct Picks: Equatable {
        /// For each position, the index its witness gives.
        let indexes: [Int]
        /// For each pinned position, the entry its pin takes.
        let pinned: [Int]
    }

    /// The indexes and pins of a spend that opens `entries[p]` at position p,
    /// or nil when the pool rule cannot be met: an entry is needed twice, a
    /// pin has nothing at its place, or a pin takes an entry a later position needs.
    static func picks(layout: LockLayout, entries: [Int]) -> Picks? {
        guard entries.count == layout.positions, Set(entries).count == entries.count else { return nil }
        var pool = Array(0..<layout.commitments)
        var indexes: [Int] = []
        var pinned: [Int] = []
        for (position, entry) in entries.enumerated() {
            guard let place = pool.firstIndex(of: entry) else { return nil }
            pool.remove(at: place)
            indexes.append(place)
            if position < layout.pins {
                let pinPlace = place + position
                guard pinPlace < pool.count else { return nil }
                pinned.append(pool.remove(at: pinPlace))
            }
        }
        return Picks(indexes: indexes, pinned: pinned)
    }

    /// The number of orders in which the openings of a published spend could
    /// be placed at the positions and still pass the script, for someone who
    /// holds those openings and the spend's tags and nothing else.
    ///
    /// Such a forger needs all h openings at the h positions, so the only
    /// tags it can show at pins are the spend's own. The positions without a
    /// pin take the openings in any order: (h - c)! orders. That is
    /// multiplied by the number of ways to choose and order c of the openings
    /// for the pinned positions so that each pin lands on one of the spend's
    /// tagged entries. The spend's own order is one such way, so the count is
    /// at least (h - c)!; a spend is published only when it is exactly that.
    static func arrangements(layout: LockLayout, opened: [Int], tagged: [Int]) -> Int {
        precondition(opened.count == layout.positions && tagged.count == layout.pins)
        let tags = Set(tagged)

        func ways(position: Int, pool: [Int], left: [Int]) -> Int {
            if position == layout.pins { return 1 }
            var total = 0
            for (i, entry) in left.enumerated() {
                guard let place = pool.firstIndex(of: entry) else { continue }
                var next = pool
                next.remove(at: place)
                let pinPlace = place + position
                guard pinPlace < next.count, tags.contains(next[pinPlace]) else { continue }
                next.remove(at: pinPlace)
                var rest = left
                rest.remove(at: i)
                total += ways(position: position + 1, pool: next, left: rest)
            }
            return total
        }

        return layout.fewestArrangements * ways(position: 0, pool: Array(0..<layout.commitments), left: opened)
    }
}
