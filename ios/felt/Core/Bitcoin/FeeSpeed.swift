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

    /// How long a payment at this speed usually waits on a network with
    /// ten-minute blocks.
    var detail: String { detail(blockInterval: 600) }

    /// How long a payment at this speed usually waits: its target in blocks,
    /// at the network's block time. "About 10 minutes" on Bitcoin, "About 3
    /// minutes" on SHRINCSnet.
    func detail(blockInterval: TimeInterval) -> String {
        "About " + Self.duration(Double(targetBlocks) * blockInterval)
    }

    static func duration(_ seconds: TimeInterval) -> String {
        let minutes = Int((seconds / 60).rounded())
        if minutes < 60 { return minutes == 1 ? "1 minute" : "\(minutes) minutes" }
        let hours = Int((seconds / 3600).rounded())
        if hours < 24 { return hours == 1 ? "1 hour" : "\(hours) hours" }
        let days = Int((seconds / 86_400).rounded())
        return days == 1 ? "1 day" : "\(days) days"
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
    /// Upper sanity bound on sat/vB rates for Bitcoin mainnet and Regtest so an
    /// abnormal server response cannot quote absurd fees or overflow integer casts.
    static let maxSatPerVb: Double = 5_000

    let fast: Double
    let normal: Double
    let slow: Double

    /// How long a payment at `feeRate` sat/vB usually waits for its block,
    /// by its speed alone: its speed's target in blocks at `blockInterval`,
    /// so about ten minutes at the fast rate, an hour at the normal one, a
    /// day below that, with ten-minute blocks. Each is the speed's outside
    /// bound, so this is the fallback when the mempool cannot be read.
    static func usualWait(feeRate: Double, rates: FeeRates, blockInterval: TimeInterval = 600) -> TimeInterval {
        let speed: FeeSpeed = feeRate >= rates.fast ? .fast : (feeRate >= rates.normal ? .normal : .slow)
        return Double(speed.targetBlocks) * blockInterval
    }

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
        guard satPerVb.isFinite else { return UInt64(floorSatPerVb * 250) }
        let clamped = min(max(satPerVb, floorSatPerVb), maxSatPerVb)
        return UInt64((clamped * 250).rounded(.up))
    }

    /// Picks each speed's rate from the server's estimates (confirmation target
    /// in blocks to sat/vB). A target the server left out takes the closest
    /// faster target's rate, or failing that the closest slower one. Every rate
    /// is held to the 1 sat/vB floor, and a faster speed never pays less than
    /// a slower one, whatever the server's numbers say.
    ///
    /// With no usable estimates the wallet has nothing to go on and returns
    /// nil, so the review can say so; only a local Regtest falls back to fixed
    /// rates, because its server never has estimates.
    static func select(from estimates: [UInt16: Double], network: BitcoinNetwork) -> FeeRates? {
        let usable = estimates.filter { $0.key > 0 && $0.value.isFinite && $0.value > 0 }

        func rate(for speed: FeeSpeed) -> Double? {
            guard !usable.isEmpty else {
                return network == .regtest ? speed.regtestFallbackSatPerVb : nil
            }
            let target = speed.targetBlocks
            if let exact = usable[target] { return exact }
            let faster = usable.keys.filter { $0 < target }.max()
            let slower = usable.keys.filter { $0 > target }.min()
            return (faster ?? slower).flatMap { usable[$0] }
        }

        guard let fastRate = rate(for: .fast), let normalRate = rate(for: .normal),
              let slowRate = rate(for: .slow) else { return nil }
        let ceiling = network.isSignet ? signetCeilingSatPerVb : maxSatPerVb
        let slow = max(min(slowRate, ceiling), floorSatPerVb)
        let normal = max(min(normalRate, ceiling), slow)
        let fast = max(min(fastRate, ceiling), normal)
        return FeeRates(fast: fast, normal: normal, slow: slow)
    }

    /// The most the wallet pays per virtual byte on Signet, whatever a server
    /// says. Signet's blocks have room to spare, but a few of its payments pay
    /// thousands of sat/vB, and a server's estimator can follow them: in
    /// December 2026 blockstream.info answered about 2,000 sat/vB, which
    /// priced a vault's move-back at over 2 million sat. 5 sat/vB keeps a
    /// move-back of the smallest vault (10,000 sat) worth doing.
    static let signetCeilingSatPerVb: Double = 5

    /// Reads Esplora's `GET /fee-estimates`: `{"1": 12.5, "6": 4.2, "144": 1.0, ...}`.
    static func decodeEsploraEstimates(_ data: Data) throws -> [UInt16: Double] {
        let raw = try JSONDecoder().decode([String: Double].self, from: data)
        var estimates: [UInt16: Double] = [:]
        for (key, rate) in raw {
            if let target = UInt16(key), target > 0, rate.isFinite, rate > 0 {
                estimates[target] = rate
            }
        }
        return estimates
    }

    /// Reads mempool.space's `GET /v1/fees/precise`, mapping its named speeds
    /// to the same confirmation targets its Esplora-compatible route uses.
    static func decodeMempoolPrecise(_ data: Data) throws -> [UInt16: Double] {
        struct Body: Decodable {
            let fastestFee: Double?
            let halfHourFee: Double?
            let hourFee: Double?
            let economyFee: Double?
            let minimumFee: Double?
        }
        let body = try JSONDecoder().decode(Body.self, from: data)
        let pairs: [(UInt16, Double?)] = [
            (1, body.fastestFee),
            (3, body.halfHourFee),
            (6, body.hourFee),
            (144, body.economyFee),
            (1008, body.minimumFee),
        ]
        var estimates: [UInt16: Double] = [:]
        for (target, rate) in pairs {
            if let rate, rate.isFinite, rate > 0 {
                estimates[target] = rate
            }
        }
        return estimates
    }
}

/// The payments waiting for a block, by fee rate: what decides which block a
/// payment gets into. Miners fill each block with the best-paying payments
/// first, so the space taken by those paying more than ours is the queue
/// ahead of it.
struct MempoolHistogram: Equatable, Sendable {
    /// A block holds about this much, in vB.
    static let blockVsize: Double = 1_000_000
    /// A block comes about this often on Bitcoin and Signet. A network's own
    /// is `BitcoinNetwork.blockInterval`.
    static let blockInterval: TimeInterval = 10 * 60

    /// Fee rate floor in sat/vB, highest first, and the vB of payments paying
    /// at least that floor and less than the floor above it (the first band
    /// has no ceiling). Esplora's `fee_histogram`.
    let bands: [(floor: Double, vsize: Double)]

    static func == (lhs: Self, rhs: Self) -> Bool {
        lhs.bands.map(\.floor) == rhs.bands.map(\.floor) && lhs.bands.map(\.vsize) == rhs.bands.map(\.vsize)
    }

    /// Reads Esplora's `GET /mempool`: `{"fee_histogram": [[rate, vsize], ...]}`.
    static func decodeEsplora(_ data: Data) throws -> MempoolHistogram {
        struct Body: Decodable { let fee_histogram: [[Double]] }
        let body = try JSONDecoder().decode(Body.self, from: data)
        let bands = body.fee_histogram
            .filter { $0.count == 2 && $0[0].isFinite && $0[1].isFinite && $0[1] >= 0 && $0[1] <= 1e15 }
            .map { (floor: $0[0], vsize: $0[1]) }
            .sorted { $0.floor > $1.floor }
        return MempoolHistogram(bands: bands)
    }

    /// Cap ETA calculations at 10,000 blocks (~70 days) so abnormal server
    /// histograms can never overflow `Int`.
    static let maxBlocksUntilMined = 10_000

    /// The vB paying more than `feeRate`. In the band that holds `feeRate`,
    /// the share above it is taken as spread evenly across the band.
    func vsizeAhead(of feeRate: Double) -> Double {
        var ahead = 0.0
        var ceiling: Double?
        for band in bands {
            if band.floor > feeRate {
                ahead += band.vsize
            } else {
                if let ceiling, ceiling > band.floor {
                    ahead += band.vsize * min(1, max(0, (ceiling - feeRate) / (ceiling - band.floor)))
                }
                break
            }
            ceiling = band.floor
        }
        return ahead
    }

    /// Which coming block a payment at `feeRate` gets into, if no
    /// better-paying payment arrives first: 1 for the next one.
    func blocksUntilMined(feeRate: Double) -> Int {
        let ahead = vsizeAhead(of: feeRate)
        guard ahead.isFinite, ahead >= 0 else { return Self.maxBlocksUntilMined }
        let blocks = ahead / Self.blockVsize
        guard blocks.isFinite, blocks < Double(Self.maxBlocksUntilMined) else {
            return Self.maxBlocksUntilMined
        }
        return Int(blocks) + 1
    }

    /// How long until that block, from now, at `blockInterval` a block.
    func usualWait(feeRate: Double, blockInterval: TimeInterval = Self.blockInterval) -> TimeInterval {
        Double(blocksUntilMined(feeRate: feeRate)) * blockInterval
    }
}
