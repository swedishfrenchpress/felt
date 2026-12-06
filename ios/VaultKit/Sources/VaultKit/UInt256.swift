import Foundation

/// An unsigned 256-bit integer, as four 64-bit limbs.
///
/// Only what the vault needs: comparison, addition and subtraction with carry,
/// a product and a quotient by a small number, and conversion to and from
/// big-endian bytes. Arithmetic modulo the secp256k1 group order is in
/// `Scalar` below. None of it is constant time; see the README on why that is
/// acceptable here.
struct U256: Equatable, Hashable, Comparable, Sendable {
    /// Least significant limb first.
    var l0: UInt64
    var l1: UInt64
    var l2: UInt64
    var l3: UInt64

    static let zero = U256(0)
    static let one = U256(1)

    init(_ value: UInt64) {
        l0 = value; l1 = 0; l2 = 0; l3 = 0
    }

    init(l0: UInt64, l1: UInt64, l2: UInt64, l3: UInt64) {
        self.l0 = l0; self.l1 = l1; self.l2 = l2; self.l3 = l3
    }

    /// From up to 32 big-endian bytes. Returns nil for more than 32.
    init?(bigEndian bytes: some Collection<UInt8>) {
        guard bytes.count <= 32 else { return nil }
        var limbs: [UInt64] = [0, 0, 0, 0]
        var index = 0
        for byte in bytes.reversed() {
            limbs[index / 8] |= UInt64(byte) << UInt64(8 * (index % 8))
            index += 1
        }
        l0 = limbs[0]; l1 = limbs[1]; l2 = limbs[2]; l3 = limbs[3]
    }

    /// From exactly 64 hexadecimal digits.
    init?(hex: String) {
        guard hex.utf8.count == 64, let bytes = [UInt8](hex: hex) else { return nil }
        self.init(bigEndian: bytes)
    }

    /// 2 to the power `exponent`, for 0 ..< 256.
    static func powerOfTwo(_ exponent: Int) -> U256 {
        precondition((0..<256).contains(exponent))
        var limbs: [UInt64] = [0, 0, 0, 0]
        limbs[exponent / 64] = 1 << UInt64(exponent % 64)
        return U256(l0: limbs[0], l1: limbs[1], l2: limbs[2], l3: limbs[3])
    }

    var isZero: Bool { l0 == 0 && l1 == 0 && l2 == 0 && l3 == 0 }

    /// The 32 bytes, most significant first.
    var bigEndianBytes: [UInt8] {
        var out = [UInt8](repeating: 0, count: 32)
        let limbs = [l3, l2, l1, l0]
        for (i, limb) in limbs.enumerated() {
            for j in 0..<8 {
                out[8 * i + j] = UInt8(truncatingIfNeeded: limb >> UInt64(56 - 8 * j))
            }
        }
        return out
    }

    /// The bytes with leading zero bytes removed. Zero is the empty array.
    var minimalBigEndianBytes: [UInt8] {
        Array(bigEndianBytes.drop(while: { $0 == 0 }))
    }

    var hex: String { bigEndianBytes.hex }

    /// The number of bits needed to write the value: 0 for zero.
    var bitLength: Int {
        if l3 != 0 { return 256 - l3.leadingZeroBitCount }
        if l2 != 0 { return 192 - l2.leadingZeroBitCount }
        if l1 != 0 { return 128 - l1.leadingZeroBitCount }
        return 64 - l0.leadingZeroBitCount
    }

    static func < (a: U256, b: U256) -> Bool {
        if a.l3 != b.l3 { return a.l3 < b.l3 }
        if a.l2 != b.l2 { return a.l2 < b.l2 }
        if a.l1 != b.l1 { return a.l1 < b.l1 }
        return a.l0 < b.l0
    }

    func addingReportingOverflow(_ other: U256) -> (value: U256, overflow: Bool) {
        let (r0, c0) = l0.addingReportingOverflow(other.l0)
        let (r1, c1) = Self.add(l1, other.l1, carry: c0)
        let (r2, c2) = Self.add(l2, other.l2, carry: c1)
        let (r3, c3) = Self.add(l3, other.l3, carry: c2)
        return (U256(l0: r0, l1: r1, l2: r2, l3: r3), c3)
    }

    func subtractingReportingOverflow(_ other: U256) -> (value: U256, overflow: Bool) {
        let (r0, b0) = l0.subtractingReportingOverflow(other.l0)
        let (r1, b1) = Self.subtract(l1, other.l1, borrow: b0)
        let (r2, b2) = Self.subtract(l2, other.l2, borrow: b1)
        let (r3, b3) = Self.subtract(l3, other.l3, borrow: b2)
        return (U256(l0: r0, l1: r1, l2: r2, l3: r3), b3)
    }

    /// Addition that must not overflow.
    static func + (a: U256, b: U256) -> U256 {
        let (value, overflow) = a.addingReportingOverflow(b)
        precondition(!overflow, "U256 addition overflowed")
        return value
    }

    /// Subtraction that must not go below zero.
    static func - (a: U256, b: U256) -> U256 {
        let (value, overflow) = a.subtractingReportingOverflow(b)
        precondition(!overflow, "U256 subtraction went below zero")
        return value
    }

    /// The product with a small number. Must fit in 256 bits.
    func multiplied(by small: UInt64) -> U256 {
        var carry: UInt64 = 0
        var out: [UInt64] = []
        for limb in [l0, l1, l2, l3] {
            let (high, low) = limb.multipliedFullWidth(by: small)
            let (sum, overflow) = low.addingReportingOverflow(carry)
            out.append(sum)
            carry = high + (overflow ? 1 : 0)
        }
        precondition(carry == 0, "U256 product overflowed")
        return U256(l0: out[0], l1: out[1], l2: out[2], l3: out[3])
    }

    /// The quotient and remainder by a small number.
    func dividedBy(_ small: UInt64) -> (quotient: U256, remainder: UInt64) {
        precondition(small != 0)
        var remainder: UInt64 = 0
        var out: [UInt64] = []
        for limb in [l3, l2, l1, l0] {
            let (q, r) = small.dividingFullWidth((remainder, limb))
            out.append(q)
            remainder = r
        }
        return (U256(l0: out[3], l1: out[2], l2: out[1], l3: out[0]), remainder)
    }

    /// The value shifted left by one bit, and the bit that fell off the top.
    var doubled: (value: U256, overflow: Bool) {
        (U256(l0: l0 << 1, l1: (l1 << 1) | (l0 >> 63), l2: (l2 << 1) | (l1 >> 63), l3: (l3 << 1) | (l2 >> 63)), l3 >> 63 == 1)
    }

    /// Keeps only the lowest `bits` bits.
    func masked(toBits bits: Int) -> U256 {
        precondition((0...256).contains(bits))
        func mask(_ limb: UInt64, _ index: Int) -> UInt64 {
            let low = 64 * index
            if bits >= low + 64 { return limb }
            if bits <= low { return 0 }
            return limb & ((1 << UInt64(bits - low)) - 1)
        }
        return U256(l0: mask(l0, 0), l1: mask(l1, 1), l2: mask(l2, 2), l3: mask(l3, 3))
    }

    private static func add(_ a: UInt64, _ b: UInt64, carry: Bool) -> (UInt64, Bool) {
        let (s1, c1) = a.addingReportingOverflow(b)
        let (s2, c2) = s1.addingReportingOverflow(carry ? 1 : 0)
        return (s2, c1 || c2)
    }

    private static func subtract(_ a: UInt64, _ b: UInt64, borrow: Bool) -> (UInt64, Bool) {
        let (d1, b1) = a.subtractingReportingOverflow(b)
        let (d2, b2) = d1.subtractingReportingOverflow(borrow ? 1 : 0)
        return (d2, b1 || b2)
    }
}

/// Arithmetic modulo q, the order of the secp256k1 group.
enum Scalar {
    /// q = FFFFFFFF FFFFFFFF FFFFFFFF FFFFFFFE BAAEDCE6 AF48A03B BFD25E8C D0364141
    static let order = U256(l0: 0xBFD2_5E8C_D036_4141, l1: 0xBAAE_DCE6_AF48_A03B, l2: 0xFFFF_FFFF_FFFF_FFFE, l3: 0xFFFF_FFFF_FFFF_FFFF)

    /// (q - 1) / 2, the largest "low" scalar.
    static let half = U256(l0: 0xDFE9_2F46_681B_20A0, l1: 0x5D57_6E73_57A4_501D, l2: 0xFFFF_FFFF_FFFF_FFFF, l3: 0x7FFF_FFFF_FFFF_FFFF)

    /// A number below 2^256 brought below q. One subtraction is enough, since 2^256 < 2q.
    static func reduce(_ value: U256) -> U256 {
        value >= order ? value - order : value
    }

    /// a - b mod q, for a and b below q.
    static func subtract(_ a: U256, _ b: U256) -> U256 {
        let (difference, borrow) = a.subtractingReportingOverflow(b)
        return borrow ? difference.addingReportingOverflow(order).value : difference
    }

    /// a + b mod q, for a and b below q.
    static func add(_ a: U256, _ b: U256) -> U256 {
        let (sum, carry) = a.addingReportingOverflow(b)
        if carry || sum >= order { return sum.subtractingReportingOverflow(order).value }
        return sum
    }

    /// -a mod q, for a below q.
    static func negate(_ a: U256) -> U256 {
        a.isZero ? a : order - a
    }

    /// The smaller of a and q - a: the size of a taken as a number between -(q-1)/2 and (q-1)/2.
    static func magnitude(_ a: U256) -> U256 {
        a > half ? order - a : a
    }
}

extension Array where Element == UInt8 {
    /// From hexadecimal digits. Nil if the text has an odd length or a character that is not a digit.
    init?(hex: String) {
        let digits = Array<UInt8>(hex.utf8)
        guard digits.count % 2 == 0 else { return nil }
        func value(_ c: UInt8) -> UInt8? {
            switch c {
            case UInt8(ascii: "0")...UInt8(ascii: "9"): return c - UInt8(ascii: "0")
            case UInt8(ascii: "a")...UInt8(ascii: "f"): return c - UInt8(ascii: "a") + 10
            case UInt8(ascii: "A")...UInt8(ascii: "F"): return c - UInt8(ascii: "A") + 10
            default: return nil
            }
        }
        var out: [UInt8] = []
        out.reserveCapacity(digits.count / 2)
        var i = 0
        while i < digits.count {
            guard let high = value(digits[i]), let low = value(digits[i + 1]) else { return nil }
            out.append(high << 4 | low)
            i += 2
        }
        self = out
    }

    /// Lowercase hexadecimal.
    var hex: String {
        let table = Array("0123456789abcdef".utf8)
        var out = [UInt8]()
        out.reserveCapacity(count * 2)
        for byte in self {
            out.append(table[Int(byte >> 4)])
            out.append(table[Int(byte & 15)])
        }
        return String(decoding: out, as: UTF8.self)
    }
}
