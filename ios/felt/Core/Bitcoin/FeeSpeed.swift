import Foundation

/// How soon a payment should confirm. Each speed is a confirmation target the
/// server estimates a fee rate for; the user only ever sees the resulting fee
/// as an amount.
enum FeeSpeed: String, CaseIterable, Identifiable, Sendable {
    case fast
    case normal
    case slow

    var id: String { rawValue }

    var title: String {
        switch self {
        case .fast: "Fast"
        case .normal: "Normal"
        case .slow: "Slow"
        }
    }

    var detail: String {
        switch self {
        case .fast: "About 10 minutes"
        case .normal: "About 1 hour"
        case .slow: "About 1 day"
        }
    }

    /// The confirmation target, in blocks.
    var targetBlocks: UInt16 {
        switch self {
        case .fast: 1
        case .normal: 6
        case .slow: 144
        }
    }

    /// What a local Regtest uses when its server has no estimate to give.
    /// Never used on Bitcoin or Signet, where the wallet does not guess a fee.
    var regtestFallbackSatPerVb: Double {
        switch self {
        case .fast: 5
        case .normal: 2
        case .slow: 1
        }
    }
}

/// A fee rate for each speed, in sat/vB.
struct FeeRates: Equatable, Sendable {
    /// The lowest rate the wallet will ever use.
    static let floorSatPerVb: Double = 1

    let fast: Double
    let normal: Double
    let slow: Double

    subscript(speed: FeeSpeed) -> Double {
        switch speed {
        case .fast: fast
        case .normal: normal
        case .slow: slow
        }
    }

    /// The rate BDK takes, in sat per 1000 weight units (1 sat/vB is 250),
    /// rounded up so a fractional estimate is never paid short.
    func satPerKwu(_ speed: FeeSpeed) -> UInt64 {
        Self.satPerKwu(self[speed])
    }

    static func satPerKwu(_ satPerVb: Double) -> UInt64 {
        UInt64((max(satPerVb, floorSatPerVb) * 250).rounded(.up))
    }

    /// Picks each speed's rate from the server's estimates (confirmation target
    /// in blocks to sat/vB). A target the server left out takes the closest
    /// faster target's rate, or failing that the closest slower one. Every rate
    /// is held to the 1 sat/vB floor.
    ///
    /// With no usable estimates the wallet has nothing to go on and returns
    /// nil, so the review can say so; only a local Regtest falls back to fixed
    /// rates, because its server never has estimates.
    static func select(from estimates: [UInt16: Double], network: BitcoinNetwork) -> FeeRates? {
        let usable = estimates.filter { $0.value.isFinite && $0.value > 0 }

        func rate(for speed: FeeSpeed) -> Double? {
            let target = speed.targetBlocks
            if let exact = usable[target] { return max(exact, floorSatPerVb) }
            let faster = usable.keys.filter { $0 < target }.max()
            let slower = usable.keys.filter { $0 > target }.min()
            if let key = faster ?? slower, let value = usable[key] {
                return max(value, floorSatPerVb)
            }
            return network == .regtest ? speed.regtestFallbackSatPerVb : nil
        }

        guard let fast = rate(for: .fast), let normal = rate(for: .normal),
              let slow = rate(for: .slow) else { return nil }
        return FeeRates(fast: fast, normal: normal, slow: slow)
    }
}
