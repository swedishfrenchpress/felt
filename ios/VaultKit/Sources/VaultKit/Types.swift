import Foundation

/// The Bitcoin network a vault lives on.
public enum VaultNetwork: String, Sendable, Codable, CaseIterable {
    case bitcoin
    case signet
    case regtest

    /// The human-readable part of a SegWit address.
    var addressPrefix: String {
        switch self {
        case .bitcoin: return "bc"
        case .signet: return "tb"
        case .regtest: return "bcrt"
        }
    }

    /// The version bytes of base58 addresses: pay to key hash, pay to script hash.
    var base58Versions: (keyHash: UInt8, scriptHash: UInt8) {
        switch self {
        case .bitcoin: return (0x00, 0x05)
        case .signet, .regtest: return (0x6f, 0xc4)
        }
    }

    /// One byte for the derivation of a vault's secrets. Never renumber.
    var derivationByte: UInt8 {
        switch self {
        case .bitcoin: return 0
        case .signet: return 1
        case .regtest: return 2
        }
    }

    /// The name Espresso's lock files use.
    var lockFileName: String {
        switch self {
        case .bitcoin: return "main"
        case .signet: return "signet"
        case .regtest: return "regtest"
        }
    }

    init?(lockFileName: String) {
        switch lockFileName {
        case "main": self = .bitcoin
        case "signet": self = .signet
        case "regtest": self = .regtest
        default: return nil
        }
    }
}

/// How hard a vault is to forge, and how long its spend takes to find.
///
/// A level is named for the forger's bound in bits: someone who has seen the
/// vault's one spend succeeds with a chance of at most 2^-level for each
/// transaction they try (2^-64.09, 2^-72.09, 2^-80.09). All three levels have
/// the same script layout: 79 commitments, 9 positions, 4 of them pinned.
/// They differ only in the length of the first position's short signature:
/// each byte less is 8 bits more for the forger and 8 bits more work for us.
public enum VaultLevel: Int, Sendable, Codable, CaseIterable {
    case level64 = 64
    case level72 = 72
    case level80 = 80

    /// The fraction of solutions that leave a forger the fewest arrangements,
    /// 120, and may be published. Espresso measured it by sampling (0.952 for
    /// this layout, docs/pins.md); VaultKit's tests sample it again.
    static let keptFraction = 0.952

    var layout: LockLayout {
        let first: Int
        switch self {
        case .level64: first = 58
        case .level72: first = 57
        case .level80: first = 56
        }
        return LockLayout(commitments: 79, positions: 9, pins: 4, lengths: [first] + [Int](repeating: 59, count: 8))
    }

    /// The level whose layout this is, if any.
    init?(layout: LockLayout) {
        guard let level = VaultLevel.allCases.first(where: { $0.layout == layout }) else { return nil }
        self = level
    }

    /// The transactions the search tries on average before it finds the
    /// spend: about 57,000 at level 64, 14.5 million at 72, 3.7 billion at 80
    /// (2^15.79, 2^23.79, 2^31.79). The real number varies a lot from one
    /// search to the next: about one search in twenty needs three times this.
    public var expectedTries: Double {
        1 / (VaultLevel.keptFraction * layout.chancePerTry)
    }

    /// The forger's bound for one try, in bits: 64.09, 72.09 or 80.09.
    public var forgeryBits: Double {
        layout.forgeryBits
    }
}

extension LockLayout {
    /// The chance that one transaction fills every position, before the rule
    /// on arrangements: W times the product of each position's chance.
    ///
    /// A scalar passes a position when |d ± s| has exactly the position's
    /// number of bytes; that is 4 (L_b - L_(b-1)) of the q values of d, with
    /// L_b = 2^(8b-1) - 1. W counts the ways to fill the positions: a pinned
    /// position i can take any commitment left that has i more below it.
    var chancePerTry: Double {
        var log2 = 0.0
        for length in lengths {
            let bytes = Double(length - ShortSignature.overhead)
            // log2(4 (2^(8b-1) - 2^(8b-9)) / 2^256); q is 2^256 to within one part in 2^127.
            log2 += 2 + (8 * bytes - 1) + Foundation.log2(1 - 1 / 256.0) - 256
        }
        for position in 1...positions {
            let ways = position <= pins ? commitments - 3 * position + 2 : commitments - pins - position + 1
            log2 += Foundation.log2(Double(ways))
        }
        return pow(2, log2)
    }

    /// The first term of the forger's bound, in bits: the arrangements a
    /// published spend leaves, times each position's chance 4 L / q. The
    /// second term of the bound is more than 2^20 times smaller.
    var forgeryBits: Double {
        var log2 = Foundation.log2(Double(fewestArrangements))
        for length in lengths {
            log2 += Double(8 * (length - ShortSignature.overhead) + 1 - 256)
        }
        return -log2
    }
}

/// The coin in the vault: the output that paid the vault's address.
public struct VaultFunding: Sendable, Equatable {
    /// The funding transaction's id, as explorers show it.
    public let txid: String
    /// Which of its outputs pays the vault.
    public let vout: UInt32
    /// The amount of that output in satoshis.
    public let amount: UInt64

    /// From the raw funding transaction. Prefer this: the id and the amount
    /// are read from the transaction itself, so they cannot be wrong.
    ///
    /// A spend built for a wrong amount is refused by every node, and the node
    /// it was sent to has by then seen the vault's nine openings.
    public init(transaction: Data, payingTo vault: Vault) throws {
        let parsed: ParsedTransaction
        do {
            parsed = try ParsedTransaction(Array(transaction))
        } catch {
            throw VaultError.fundingNotUnderstood
        }
        let target = Array(vault.scriptPubKey)
        let paying = parsed.outputs.indices.filter { parsed.outputs[$0].script == target }
        guard let first = paying.first else { throw VaultError.fundingDoesNotPayTheVault }
        guard paying.count == 1 else { throw VaultError.fundingPaysTheVaultTwice }
        self.txid = parsed.txid
        self.vout = UInt32(first)
        self.amount = parsed.outputs[first].value
    }

    /// From an outpoint and an amount you already trust, for example your own
    /// node's answer. The amount must be exactly the output's amount.
    public init(txid: String, vout: UInt32, amount: UInt64) throws {
        guard let bytes = [UInt8](hex: txid), bytes.count == 32 else { throw VaultError.fundingNotUnderstood }
        self.txid = bytes.hex
        self.vout = vout
        self.amount = amount
    }

    var outpoint: OutPoint {
        OutPoint(hash: [UInt8](hex: txid)!.reversed(), index: vout)
    }
}

/// Where a vault's spend pays.
public enum VaultDestination: Sendable, Equatable {
    /// A Bitcoin address on the vault's network.
    case address(String)
    /// A scriptPubKey of a kind every node relays: P2PKH, P2SH, P2WPKH, P2WSH or P2TR.
    case scriptPubKey(Data)
}

/// Where a search has got to, so that it can be taken up again later: after
/// the app was suspended or closed, say. Every progress report carries one.
/// Store the latest next to the request it belongs to, and hand it back in
/// `VaultSpendOptions.resumeFrom`.
///
/// A search that resumes finds the same transaction as one that runs in one
/// go: the checkpoint only says which transactions were already tried in
/// vain. It is tied to its request (vault, coin, destination and fee); given
/// to any other request it is ignored, and that search starts from the beginning.
public struct VaultSearchCheckpoint: Sendable, Equatable, Hashable, Codable {
    /// The first transactions of the search order, this many, hold no spend.
    public let tries: UInt64
    /// A fingerprint of the request the checkpoint belongs to. It holds no secret.
    public let request: Data
}

/// Choices for a spend that have sensible defaults.
public struct VaultSpendOptions: Sendable, Equatable {
    /// The lowest fee rate accepted, in satoshis per virtual byte. Nodes
    /// commonly refuse to relay below 1. A spend that is refused has still
    /// shown the vault's openings to the node it was sent to.
    public var minimumFeeRate: Double
    /// How many threads search. Nil uses every core.
    public var threads: Int?
    /// A checkpoint of an earlier search for the same request, to go on from.
    public var resumeFrom: VaultSearchCheckpoint?

    public init(minimumFeeRate: Double = 1, threads: Int? = nil, resumeFrom: VaultSearchCheckpoint? = nil) {
        self.minimumFeeRate = minimumFeeRate
        self.threads = threads
        self.resumeFrom = resumeFrom
    }
}

/// How a running search is doing.
public struct VaultSearchProgress: Sendable, Equatable {
    /// Transactions tried so far in this run, on all threads together.
    public let tries: UInt64
    /// The average number a search of this level needs. Not a limit.
    public let expectedTries: Double
    /// Seconds since this run started.
    public let elapsed: TimeInterval
    /// Transactions that were tried before this run, when it resumed from a
    /// checkpoint; otherwise zero. `resumedFrom + tries` is the whole search so far.
    public let resumedFrom: UInt64
    /// Where to take the search up again if this run is cut short.
    public let checkpoint: VaultSearchCheckpoint
    /// The pieces of 2^18 tries each search thread has gone through in vain in
    /// this run, by thread number: one thread for each core.
    public let piecesByThread: [Int]
    /// The thread that found the spend, once one has. A piece other threads
    /// had started before it may still turn up an earlier spend, which then wins.
    public let foundBy: Int?

    /// Tries per second in this run.
    public var triesPerSecond: Double {
        elapsed > 0 ? Double(tries) / elapsed : 0
    }
}

/// A vault's spend: found, assembled and checked.
public struct VaultSpend: Sendable, Equatable {
    /// The transaction, ready to broadcast.
    public let rawTransaction: Data
    /// Its id, as explorers show it.
    public let txid: String
    /// Its size for fee purposes, in virtual bytes.
    public let virtualSize: Int
    /// Its weight.
    public let weight: Int
    /// The fee it pays, in satoshis.
    public let fee: UInt64
    /// What it pays to the destination, in satoshis.
    public let amountPaid: UInt64
    /// The nonce the search settled on: the locktime, a time in the past.
    public let locktime: UInt32
    /// The other half of the nonce: the input's sequence number.
    public let sequence: UInt32
    /// Where in the search order the spend was found: the search tried this
    /// many transactions in order before and including this one. The same
    /// inputs always give the same number and the same transaction.
    public let tries: UInt64
    /// How many orders of this spend's openings the script would accept.
    /// Always the fewest possible, 120.
    public let arrangements: Int

    public var rawTransactionHex: String { Array(rawTransaction).hex }
}

public enum VaultError: Error, Equatable, Sendable {
    /// A vault is made from exactly 32 bytes of entropy.
    case entropyMustBe32Bytes
    /// The destination is not a Bitcoin address.
    case addressNotUnderstood
    /// The destination is an address of another network.
    case addressOnAnotherNetwork
    /// The destination script is not of a kind every node relays to.
    case destinationNotStandard
    /// The destination is the vault itself. A vault is used once.
    case destinationIsTheVault
    /// The funding transaction or its id could not be read.
    case fundingNotUnderstood
    /// No output of the funding transaction pays this vault.
    case fundingDoesNotPayTheVault
    /// More than one output pays this vault. A vault can only be spent once,
    /// so it can only release one of them.
    case fundingPaysTheVaultTwice
    /// The fee is as large as the amount, or larger.
    case feeExceedsAmount
    /// What is left after the fee is less than nodes relay. `minimum` is the least the payment may be.
    case paymentTooSmall(minimum: UInt64)
    /// The fee is below the lowest rate accepted. `minimum` is the least the fee may be.
    case feeTooLow(minimum: UInt64)
    /// Every nonce was tried. This does not happen in practice.
    case searchExhausted
    /// A spend failed VaultKit's own check and was not returned. This is a bug in VaultKit.
    case checkFailed(String)
    /// The lock file could not be read.
    case lockFileNotUnderstood(String)
    /// The secrets do not keep the rule that every opening stays apart from every other.
    case secretsBreakTheSetupRule
}

extension VaultError: LocalizedError {
    public var errorDescription: String? {
        switch self {
        case .entropyMustBe32Bytes: return "A vault is made from exactly 32 bytes of entropy."
        case .addressNotUnderstood: return "That is not a Bitcoin address."
        case .addressOnAnotherNetwork: return "That address belongs to another Bitcoin network."
        case .destinationNotStandard: return "Nodes do not relay payments to that kind of script."
        case .destinationIsTheVault: return "A vault cannot pay itself. It is used once."
        case .fundingNotUnderstood: return "The funding transaction could not be read."
        case .fundingDoesNotPayTheVault: return "That transaction does not pay this vault."
        case .fundingPaysTheVaultTwice: return "That transaction pays this vault more than once. A vault can only release one payment."
        case .feeExceedsAmount: return "The fee is as large as the amount in the vault."
        case .paymentTooSmall(let minimum): return "After the fee, less than \(minimum) sat is left, which nodes do not relay."
        case .feeTooLow(let minimum): return "The fee is too low to be relayed. It has to be at least \(minimum) sat."
        case .searchExhausted: return "No spend was found."
        case .checkFailed(let reason): return "The spend failed its check and was not returned: \(reason)"
        case .lockFileNotUnderstood(let reason): return "The lock file could not be read: \(reason)"
        case .secretsBreakTheSetupRule: return "These secrets do not make a sound vault."
        }
    }
}
