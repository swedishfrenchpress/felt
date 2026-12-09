import Foundation

/// The explorer's one source of chance: SplitMix64, seeded, so a seed, a
/// step count and a starting page name a walk that can be walked again.
struct ExplorerPRNG {
    private var state: UInt64

    init(seed: UInt64) { state = seed == 0 ? 0x9E37_79B9_7F4A_7C15 : seed }

    mutating func nextUInt64() -> UInt64 {
        state &+= 0x9E37_79B9_7F4A_7C15
        var z = state
        z = (z ^ (z >> 30)) &* 0xBF58_476D_1CE4_E5B9
        z = (z ^ (z >> 27)) &* 0x94D0_49BB_1331_11EB
        return z ^ (z >> 31)
    }

    mutating func nextDouble() -> Double { Double(nextUInt64() >> 11) / Double(1 << 53) }

    mutating func chance(_ p: Double) -> Bool { nextDouble() < p }

    mutating func int(in range: ClosedRange<Int>) -> Int {
        range.lowerBound + Int(nextUInt64() % UInt64(range.count))
    }

    /// One of `items`, each as likely as its weight.
    mutating func pick<T>(_ items: [T], weights: [Double]) -> T? {
        guard !items.isEmpty, items.count == weights.count else { return nil }
        var roll = nextDouble() * weights.reduce(0, +)
        for (item, weight) in zip(items, weights) {
            roll -= weight
            if roll <= 0 { return item }
        }
        return items.last
    }
}
