import Foundation

/// Espresso Systems' public list of vault payments on Bitcoin's main network:
/// every PQSB payment into a vault and every spend out of one, each spend
/// checked again by their own tools. felt reads it as a second opinion that
/// does not come from this app.
///
/// One static file, about a megabyte, rebuilt about once a block by
/// Espresso's scanner (`python3 -m qsb2 scan`, in their repository under
/// `pqai-btc-everything/implementation-app/docs/explorer.md`). Downloading the
/// whole of it says nothing about which vault is ours.
struct EspressoIndex: Decodable, Equatable, Sendable {
    /// Where Espresso publishes it. Bitcoin's main network only.
    static let url = URL(string: "https://quantum.espressosys.com/index.json")!
    /// Their page for one transaction: the list opens straight on it.
    static func pageURL(txid: String) -> URL? {
        URL(string: "https://quantum.espressosys.com/#\(txid)")
    }
    /// More than this is not their list.
    static let maximumBytes = 32 * 1024 * 1024

    struct Tip: Codable, Equatable, Sendable {
        var height: UInt32
        var hash: String?
    }

    var version: Int
    var chain: String
    /// When it was last written, in Unix time.
    var updated: TimeInterval?
    var startHeight: UInt32?
    var tip: Tip?
    var entries: [EspressoEntry]
    /// Spends seen before their block, when Espresso's scanner looks there.
    var mempool: [EspressoEntry]

    private enum CodingKeys: String, CodingKey {
        case version, chain, updated, tip, entries, mempool
        case startHeight = "start_height"
    }

    init(version: Int, chain: String, updated: TimeInterval?, startHeight: UInt32?, tip: Tip?,
         entries: [EspressoEntry], mempool: [EspressoEntry] = []) {
        self.version = version
        self.chain = chain
        self.updated = updated
        self.startHeight = startHeight
        self.tip = tip
        self.entries = entries
        self.mempool = mempool
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        version = try c.decode(Int.self, forKey: .version)
        chain = try c.decode(String.self, forKey: .chain)
        updated = try c.decodeIfPresent(TimeInterval.self, forKey: .updated)
        startHeight = try c.decodeIfPresent(UInt32.self, forKey: .startHeight)
        tip = try c.decodeIfPresent(Tip.self, forKey: .tip)
        // One entry Espresso writes in a shape felt does not know never
        // costs the rest of the list.
        entries = try c.decode([Lenient].self, forKey: .entries).compactMap(\.entry)
        mempool = (try? c.decodeIfPresent([Lenient].self, forKey: .mempool))?.compactMap(\.entry) ?? []
    }

    private struct Lenient: Decodable {
        let entry: EspressoEntry?
        init(from decoder: Decoder) throws { entry = try? EspressoEntry(from: decoder) }
    }

    static func decode(_ data: Data) throws -> EspressoIndex {
        try JSONDecoder().decode(EspressoIndex.self, from: data)
    }

    /// What the list says about one vault: its spend and the payment into it.
    /// Only a spend Espresso lists at its block counts. One still in their
    /// mempool list has no block, miner or every check yet, and what is kept
    /// is never read again.
    func outcome(spend: String, funding: String, spendHeight: UInt32?) -> EspressoOutcome {
        guard chain == "main" else { return .notListed(scannedPast: false) }
        guard let spendEntry = entries.first(where: { $0.kind == "spend" && $0.txid == spend }) else {
            // The list has read past the spend's block and still holds nothing
            // for it: Espresso did not take it for a vault spend.
            let past = spendHeight.map { height in (tip?.height ?? 0) >= height } ?? false
            return .notListed(scannedPast: past)
        }
        let fundingEntry = entries.first { $0.kind == "funding" && $0.txid == funding }
        return .listed(EspressoCheck(spend: spendEntry, funding: fundingEntry, list: listFacts))
    }

    var listFacts: EspressoCheck.List {
        EspressoCheck.List(
            version: version, chain: chain, updated: updated.map { Date(timeIntervalSince1970: $0) },
            startHeight: startHeight, tipHeight: tip?.height, entryCount: entries.count
        )
    }
}

/// One payment into a vault, or one spend out of one, as Espresso lists it.
/// Every field but the transaction, its kind and the verdict may be missing.
struct EspressoEntry: Codable, Equatable, Sendable {
    struct Miner: Codable, Equatable, Sendable {
        var tag: String?
        var pool: String?
    }

    struct Outpoint: Codable, Equatable, Sendable {
        var txid: String
        var vout: UInt32?
        var input: UInt32?
        var height: UInt32?
    }

    struct Details: Codable, Equatable, Sendable {
        var witnessItems: Int?
        var witnessBytes: Int?
        var model: String?
        var arrangements: Int?
        var cutoff: Int?
        var forgeryBitsSpend: Double?
        var tLengths: [Int]?

        private enum CodingKeys: String, CodingKey {
            case model, arrangements, cutoff
            case witnessItems = "witness_items"
            case witnessBytes = "witness_bytes"
            case forgeryBitsSpend = "forgery_bits_spend"
            case tLengths = "t_lengths"
        }
    }

    var txid: String
    /// "funding" or "spend".
    var kind: String
    /// The input (a spend) or the output (a funding) that is the vault's.
    var n: UInt32?
    var mode: String?
    var layout: String?
    var level: Int?
    var lengths: [Int]?
    var forgeryBits: Double?
    var scriptBytes: Int?
    var scriptOps: Int?
    var scriptSHA256: String?
    var height: UInt32?
    var blockHash: String?
    var position: Int?
    var time: TimeInterval?
    var miner: Miner?
    var fee: UInt64?
    var vsize: Int?
    var feeRate: Double?
    var value: UInt64?
    var outValue: UInt64?
    var funding: Outpoint?
    var spentBy: Outpoint?
    var derived: Bool?
    var details: Details?
    /// Each check Espresso ran, by its own name, and whether it passed.
    var checks: [String: Bool]
    /// Espresso's verdict: every check passed.
    var ok: Bool

    private enum CodingKeys: String, CodingKey {
        case txid, kind, n, mode, layout, level, height, position, time, miner, fee, vsize, value,
             funding, derived, details, checks, ok
        case lengths = "D"
        case forgeryBits = "forgery_bits"
        case scriptBytes = "script_bytes"
        case scriptOps = "script_ops"
        case scriptSHA256 = "script_sha256"
        case blockHash = "block_hash"
        case feeRate = "fee_rate"
        case outValue = "out_value"
        case spentBy = "spent_by"
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        txid = try c.decode(String.self, forKey: .txid)
        kind = try c.decode(String.self, forKey: .kind)
        ok = try c.decode(Bool.self, forKey: .ok)
        checks = (try? c.decodeIfPresent([String: Bool].self, forKey: .checks)) ?? [:]
        n = try? c.decodeIfPresent(UInt32.self, forKey: .n)
        mode = try? c.decodeIfPresent(String.self, forKey: .mode)
        layout = try? c.decodeIfPresent(String.self, forKey: .layout)
        level = try? c.decodeIfPresent(Int.self, forKey: .level)
        lengths = try? c.decodeIfPresent([Int].self, forKey: .lengths)
        forgeryBits = try? c.decodeIfPresent(Double.self, forKey: .forgeryBits)
        scriptBytes = try? c.decodeIfPresent(Int.self, forKey: .scriptBytes)
        scriptOps = try? c.decodeIfPresent(Int.self, forKey: .scriptOps)
        scriptSHA256 = try? c.decodeIfPresent(String.self, forKey: .scriptSHA256)
        height = try? c.decodeIfPresent(UInt32.self, forKey: .height)
        blockHash = try? c.decodeIfPresent(String.self, forKey: .blockHash)
        position = try? c.decodeIfPresent(Int.self, forKey: .position)
        time = try? c.decodeIfPresent(TimeInterval.self, forKey: .time)
        miner = try? c.decodeIfPresent(Miner.self, forKey: .miner)
        fee = try? c.decodeIfPresent(UInt64.self, forKey: .fee)
        vsize = try? c.decodeIfPresent(Int.self, forKey: .vsize)
        feeRate = try? c.decodeIfPresent(Double.self, forKey: .feeRate)
        value = try? c.decodeIfPresent(UInt64.self, forKey: .value)
        outValue = try? c.decodeIfPresent(UInt64.self, forKey: .outValue)
        funding = try? c.decodeIfPresent(Outpoint.self, forKey: .funding)
        spentBy = try? c.decodeIfPresent(Outpoint.self, forKey: .spentBy)
        derived = try? c.decodeIfPresent(Bool.self, forKey: .derived)
        details = try? c.decodeIfPresent(Details.self, forKey: .details)
    }
}

/// What Espresso's list said about one vault, kept on the phone once found.
struct EspressoCheck: Codable, Equatable, Sendable {
    struct List: Codable, Equatable, Sendable {
        var version: Int
        var chain: String
        var updated: Date?
        var startHeight: UInt32?
        var tipHeight: UInt32?
        var entryCount: Int
    }

    /// The spend that opened the vault: the transaction Espresso checked.
    var spend: EspressoEntry
    /// The payment into the vault, found by Espresso through the spend.
    var funding: EspressoEntry?
    /// The list as it was when the spend was found in it.
    var list: List

    enum Verdict: Equatable {
        /// Espresso's verdict is ok and every check it recorded passed.
        case passed
        /// Espresso's verdict is not ok, or a check did not pass.
        case failed
        /// Espresso's verdict is ok but felt could read none of its checks:
        /// never shown as passed on nothing.
        case unreadable
    }

    var verdict: Verdict {
        if !spend.ok || spend.checks.values.contains(false) { return .failed }
        return spend.checks.isEmpty ? .unreadable : .passed
    }

    /// Every check passed, by Espresso's own verdict, and there were checks.
    var passed: Bool { verdict == .passed }

    /// The checks Espresso runs on a SegWit vault spend, by their names in
    /// the list, in the order a person reads them, each in plain words.
    static let knownChecks: [(id: String, title: String, detail: String)] = [
        ("consensus", "Bitcoin's own rules", "Bitcoin Core's consensus library accepts the spend."),
        ("relay", "Passed on by the network", "Ordinary nodes relay it. No deal with a miner was needed."),
        ("model", "The vault's security model", "Espresso's model of the lock accepts how it was opened."),
        ("rebuilt", "Rebuilt from scratch", "Espresso built the lock again and got the same script."),
        ("script_hash", "Lock matches its address", "The script hashes to the vault's address."),
        ("arrangements", "Pins hold", "A forger is left no more orderings than the design allows."),
        ("t_lengths", "Signature lengths", "Each piece is the length the design expects."),
    ]

    /// The checks this spend got, in reading order. A check Espresso adds
    /// later is shown by its own name.
    var namedChecks: [(id: String, title: String, detail: String, passed: Bool)] {
        var named = Self.knownChecks.compactMap { known in
            spend.checks[known.id].map { (id: known.id, title: known.title, detail: known.detail, passed: $0) }
        }
        for (id, passed) in spend.checks.sorted(by: { $0.key < $1.key })
        where !Self.knownChecks.contains(where: { $0.id == id }) {
            named.append((id: id, title: id, detail: "A check Espresso runs.", passed: passed))
        }
        return named
    }
}

enum EspressoOutcome: Equatable {
    case listed(EspressoCheck)
    /// Not in the list. `scannedPast`: the list has read past the spend's block.
    case notListed(scannedPast: Bool)
}
