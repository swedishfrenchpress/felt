import XCTest
@testable import VaultKit

final class PoolRuleTests: XCTestCase {
    func testPicksOfAnExampleWorkedByHand() {
        // Eight commitments, three positions, the first pinned.
        let layout = LockLayout(commitments: 8, positions: 3, pins: 1, lengths: [59, 59, 59])
        // Position 1 opens entry 2: place 2. The pool is then 0 1 3 4 5 6 7, and
        // its pin takes what is now at place 2: entry 3. Left: 0 1 4 5 6 7.
        // Position 2 opens entry 5: place 3. Position 3 opens entry 0: place 0.
        XCTAssertEqual(PoolRule.picks(layout: layout, entries: [2, 5, 0]), PoolRule.Picks(indexes: [2, 3, 0], pinned: [3]))
        // The pin of position 1 takes entry 3, so no later position can open it.
        XCTAssertNil(PoolRule.picks(layout: layout, entries: [2, 3, 0]))
        // The last entry has nothing below it for a pin.
        XCTAssertNil(PoolRule.picks(layout: layout, entries: [7, 1, 0]))
        // An entry cannot be opened twice.
        XCTAssertNil(PoolRule.picks(layout: layout, entries: [2, 2, 0]))
    }

    func testTheWaysToFillTheLockAreAsTheDocumentsCount() {
        // W = 78 x 75 x 72 x 69 x 71 x 70 x 69 x 68 x 67, about 2^55.33 (the paper, section 6.4).
        let layout = VaultLevel.level80.layout
        var ways = 1.0
        for position in 1...layout.positions {
            ways *= Double(position <= layout.pins ? layout.commitments - 3 * position + 2 : layout.commitments - layout.pins - position + 1)
        }
        XCTAssertEqual(ways, 78 * 75 * 72 * 69 * 71 * 70 * 69 * 68 * 67)
        XCTAssertEqual(log2(ways), 55.33, accuracy: 0.005)
    }

    func testExpectedTriesAndBoundsAreTheDocumentsFigures() {
        XCTAssertEqual(log2(VaultLevel.level64.expectedTries), 15.79, accuracy: 0.01)
        XCTAssertEqual(log2(VaultLevel.level72.expectedTries), 23.79, accuracy: 0.01)
        XCTAssertEqual(log2(VaultLevel.level80.expectedTries), 31.79, accuracy: 0.01)
        XCTAssertEqual(VaultLevel.level64.forgeryBits, 64.09, accuracy: 0.005)
        XCTAssertEqual(VaultLevel.level72.forgeryBits, 72.09, accuracy: 0.005)
        XCTAssertEqual(VaultLevel.level80.forgeryBits, 80.09, accuracy: 0.005)
        XCTAssertEqual(VaultLevel.level80.layout.fewestArrangements, 120)
        XCTAssertEqual(VaultLevel.level80.layout.witnessItemsBeforeScript, 50)
    }

    /// A simple generator with a fixed seed, so a failure can be repeated.
    struct Generator: RandomNumberGenerator {
        var state: UInt64
        mutating func next() -> UInt64 {
            state = state &* 6364136223846793005 &+ 1442695040888963407
            var z = state
            z = (z ^ (z >> 30)) &* 0xBF58476D1CE4E5B9
            z = (z ^ (z >> 27)) &* 0x94D049BB133111EB
            return z ^ (z >> 31)
        }
    }

    /// The count of arrangements is checked against the script itself on
    /// small pools: for a spend, every order of its openings is tried with
    /// every tag a forger could show (the spend's tags and the tags of the
    /// openings it holds), and the orders the script's selections accept are
    /// counted. Signature checks are switched off: this is about the picks.
    func testTheScriptAcceptsExactlyTheOrdersThePoolRuleCounts() throws {
        var generator = Generator(state: 2026)
        var spends = 0
        var withMoreThanTheFewest = 0
        for (commitments, positions, pins) in [(14, 4, 2), (12, 3, 1), (13, 4, 3), (16, 4, 2)] {
            let layout = LockLayout(commitments: commitments, positions: positions, pins: pins, lengths: [Int](repeating: 59, count: positions))
            let openings = (0..<commitments).map { [UInt8](repeating: UInt8($0 + 1), count: 12) }
            let commitmentsList = openings.map { Hash.hash160($0) }
            let key = try XCTUnwrap(Curve.publicKey(secretKey: [UInt8](repeating: 5, count: 32)))
            let script = LockScript.build(layout: layout, commitments: commitmentsList, ordinaryKey: key)
            let fundingScript = LockScript.scriptPubKey(witnessScript: script)

            /// The witness that places `order` at the positions and shows `tags` at the pins.
            func accepted(order: [Int], tags: [[UInt8]]) -> Bool {
                var pool = Array(0..<commitments)
                var groups: [[[UInt8]]] = []
                for (position, entry) in order.enumerated() {
                    guard let place = pool.firstIndex(of: entry) else { return false }
                    pool.remove(at: place)
                    var group: [[UInt8]] = []
                    if position < pins {
                        group.append(tags[position])
                        if place + position < pool.count { pool.remove(at: place + position) }
                    }
                    group += [[UInt8](repeating: 0x30, count: 59), [0x02], openings[entry], [0x03], Script.number(place)]
                    groups.append(group)
                }
                var witness: [[UInt8]] = [[0x01]]
                for group in groups.reversed() { witness += group }
                witness.append(script)
                let transaction = SpendTransaction(outpoint: OutPoint(hash: [UInt8](repeating: 9, count: 32), index: 0), sequence: SpendTransaction.sequenceFlag,
                                                   outputValue: 1_000, outputScript: [0x00, 0x14] + [UInt8](repeating: 1, count: 20), locktime: SpendTransaction.firstLocktime)
                let result = ScriptModel.check(transaction: transaction.serialized(witness: witness), fundingScript: fundingScript, amount: 2_000, signaturesAlwaysPass: true)
                if case .success = result { return true }
                return false
            }

            func permutations(_ items: [Int]) -> [[Int]] {
                if items.count <= 1 { return [items] }
                return items.indices.flatMap { i -> [[Int]] in
                    var rest = items
                    let first = rest.remove(at: i)
                    return permutations(rest).map { [first] + $0 }
                }
            }
            func choices(_ options: [[UInt8]], _ count: Int) -> [[[UInt8]]] {
                if count == 0 { return [[]] }
                return options.flatMap { option in choices(options, count - 1).map { [option] + $0 } }
            }

            var done = 0
            while done < 15 {
                let entries = Array(Array(0..<commitments).shuffled(using: &generator).prefix(positions))
                guard let picks = PoolRule.picks(layout: layout, entries: entries) else { continue }
                done += 1
                spends += 1

                let honestTags = picks.pinned.map { Hash.sha256(openings[$0]) }
                XCTAssertTrue(accepted(order: entries, tags: honestTags), "the spend's own order must pass")

                let knownTags = honestTags + entries.map { Hash.sha256(openings[$0]) }
                let tagChoices = choices(knownTags, pins)
                var acceptedOrders = 0
                for order in permutations(entries) where tagChoices.contains(where: { accepted(order: order, tags: $0) }) {
                    acceptedOrders += 1
                }
                let counted = PoolRule.arrangements(layout: layout, opened: entries, tagged: picks.pinned)
                XCTAssertEqual(acceptedOrders, counted, "pool of \(commitments), entries \(entries)")
                XCTAssertGreaterThanOrEqual(counted, layout.fewestArrangements)
                if counted > layout.fewestArrangements { withMoreThanTheFewest += 1 }
            }
        }
        XCTAssertEqual(spends, 60)
        // Small pools often leave more than the fewest; the test would say little if none did.
        XCTAssertGreaterThan(withMoreThanTheFewest, 5)
    }

    /// The fraction of the lock's solutions that leave exactly 120
    /// arrangements. Espresso's documents give 0.952 from their own sampling.
    func testAboutNineteenInTwentySolutionsLeave120Arrangements() {
        let layout = VaultLevel.level80.layout
        var generator = Generator(state: 79)
        var feasible = 0
        var kept = 0
        var drawn = 0
        var counts: [Int: Int] = [:]
        while feasible < 30_000 {
            drawn += 1
            let entries = Array(Array(0..<layout.commitments).shuffled(using: &generator).prefix(layout.positions))
            guard let picks = PoolRule.picks(layout: layout, entries: entries) else { continue }
            feasible += 1
            let arrangements = PoolRule.arrangements(layout: layout, opened: entries, tagged: picks.pinned)
            counts[arrangements, default: 0] += 1
            if arrangements == 120 { kept += 1 }
        }
        let fraction = Double(kept) / Double(feasible)
        XCTAssertEqual(fraction, VaultLevel.keptFraction, accuracy: 0.006, "kept \(kept) of \(feasible)")
        XCTAssertTrue(counts.keys.allSatisfy { $0 % 120 == 0 && $0 >= 120 })
        // The share of orders that meet the pool rule at all is W over 79 x 78 x ... x 71.
        let expected = (78.0 * 75 * 72 * 69 * 71 * 70 * 69 * 68 * 67) / (79.0 * 78 * 77 * 76 * 75 * 74 * 73 * 72 * 71)
        XCTAssertEqual(Double(feasible) / Double(drawn), expected, accuracy: 0.01)
        print("arrangements over \(feasible) solutions: " + counts.sorted { $0.key < $1.key }.map { "\($0.key): \($0.value)" }.joined(separator: ", ") + String(format: "; kept %.4f", fraction))
    }
}
