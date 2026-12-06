import CryptoKit
import Foundation

/// How a vault's secrets come from 32 bytes of entropy. Version 1.
///
/// The same entropy, level and network give the same vault forever: this
/// derivation must never change. A different scheme gets a new version and a
/// new domain string, and this one stays. `DerivationTests` pins it with
/// vectors; README.md describes it in words.
///
///     PRK          = HKDF-Extract(salt = "felt VaultKit v1", key = entropy)        (SHA-256)
///     block(l,i,n) = HKDF-Expand(PRK, info, 32 bytes)
///     info         = "felt VaultKit v1" || 00 || network || level || l || 00 || i || n
///
/// with network one byte (0 bitcoin, 1 signet, 2 regtest), level one byte
/// (64, 72, 80), l an ASCII label, and i and n 32-bit big-endian numbers.
/// The level and the network are part of every block, so vaults of two levels
/// or two networks made from the same entropy share no secret.
///
/// A uniform number below a bound is the first block(l, i, n), n = 0, 1, 2 ...,
/// that is below the bound once cut to the bound's number of bits.
enum Derivation {
    static let domain = "felt VaultKit v1"

    struct Secrets {
        /// The N secret scalars, in the order of the vault's pool: the first is at place 0.
        let scalars: [U256]
        /// The secret key of the ordinary signature, 32 bytes.
        let ordinaryKey: [UInt8]
    }

    /// The numbers that lay the scalars out so that every window stays apart from every other.
    struct Cells {
        /// L: the largest distance any position accepts.
        let limit: U256
        /// The margin kept at both ends of a cell: L + 1.
        let margin: U256
        /// The lowest value of the lowest cell: L + 1.
        let low: U256
        /// The width of a cell.
        let width: U256
        /// How many values a scalar has to itself inside its cell: width - 2 margin.
        let room: U256

        /// Cuts L < s <= (q - 1) / 2 - L - 1 into N cells of equal width.
        ///
        /// A scalar sits at least a margin away from both ends of its cell,
        /// so two scalars of different cells are more than 2L apart. Every
        /// scalar is above L and every sum of two is below q - 2L, so the
        /// windows around +s and -s of all scalars are pairwise apart, also
        /// across zero and across q / 2.
        init(layout: LockLayout) {
            let limit = ShortSignature.limit(length: layout.lengths.max()!)
            let margin = limit + .one
            let low = limit + .one
            let high = Scalar.half - limit - .one
            let span = high - low + .one
            let width = span.dividedBy(UInt64(layout.commitments)).quotient
            self.limit = limit
            self.margin = margin
            self.low = low
            self.width = width
            self.room = width - margin - margin
            precondition(room.bitLength > 200, "every scalar needs more than 2^200 values of its own")
        }

        /// The lowest value a scalar of this cell may take.
        func floor(ofCell cell: Int) -> U256 {
            low + width.multiplied(by: UInt64(cell)) + margin
        }
    }

    static func derive(entropy: [UInt8], layout: LockLayout, level: VaultLevel, network: VaultNetwork) -> Secrets {
        precondition(entropy.count == 32)
        let key = HKDF<SHA256>.extract(inputKeyMaterial: SymmetricKey(data: entropy), salt: Data(domain.utf8))

        func block(_ label: String, _ index: Int, _ attempt: Int) -> U256 {
            var info = Array(domain.utf8) + [0x00, network.derivationByte, UInt8(level.rawValue)]
            info += Array(label.utf8) + [0x00]
            info += Wire.uint32(UInt32(index)).reversed()
            info += Wire.uint32(UInt32(attempt)).reversed()
            let out = HKDF<SHA256>.expand(pseudoRandomKey: key, info: Data(info), outputByteCount: 32)
            return out.withUnsafeBytes { U256(bigEndian: Array($0))! }
        }

        /// A uniform number in 0 ..< bound, by rejection: no value is favoured.
        func uniform(below bound: U256, _ label: String, _ index: Int) -> U256 {
            precondition(!bound.isZero)
            let bits = (bound - .one).bitLength
            var attempt = 0
            while true {
                let candidate = block(label, index, attempt).masked(toBits: bits)
                if candidate < bound { return candidate }
                attempt += 1
            }
        }

        // The secret order: a uniform shuffle (Fisher-Yates) of the cells.
        let count = layout.commitments
        var cellOf = Array(0..<count)
        for i in stride(from: count - 1, through: 1, by: -1) {
            let j = Int(uniform(below: U256(UInt64(i + 1)), "order", i).l0)
            cellOf.swapAt(i, j)
        }

        // Each scalar, uniform in the room of its cell.
        let cells = Cells(layout: layout)
        let scalars = (0..<count).map { k in
            cells.floor(ofCell: cellOf[k]) + uniform(below: cells.room, "scalar", k)
        }

        // The ordinary key: the first block that is a valid secret key.
        var attempt = 0
        var ordinary = block("key", 0, attempt)
        while ordinary.isZero || ordinary >= Scalar.order {
            attempt += 1
            ordinary = block("key", 0, attempt)
        }

        return Secrets(scalars: scalars, ordinaryKey: ordinary.bigEndianBytes)
    }

    /// The rule every vault must keep, tested on every vault made or loaded:
    /// each scalar s is above L and below q / 2 - L, and any two are more than
    /// 2L apart. Then each of the 2N windows of half-width L around +s and -s
    /// is apart from every other, and a position can have at most one opening.
    static func keepsSetupRule(scalars: [U256], layout: LockLayout) -> Bool {
        guard scalars.count == layout.commitments else { return false }
        let limit = ShortSignature.limit(length: layout.lengths.max()!)
        let twice = limit + limit
        let sorted = scalars.sorted()
        guard let lowest = sorted.first, let highest = sorted.last else { return false }
        guard lowest > limit, highest < Scalar.half - limit else { return false }
        for (a, b) in zip(sorted, sorted.dropFirst()) {
            guard b > a, b - a > twice else { return false }
        }
        return true
    }
}
