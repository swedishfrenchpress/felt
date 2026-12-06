import Foundation

/// The Script instructions the lock uses, by their byte.
enum Op {
    static let pushData1: UInt8 = 0x4c
    static let pushData2: UInt8 = 0x4d
    static let pushData4: UInt8 = 0x4e
    static let one: UInt8 = 0x51        // OP_1; OP_n is 0x50 + n up to OP_16
    static let sixteen: UInt8 = 0x60
    static let twoDrop: UInt8 = 0x6d
    static let over: UInt8 = 0x78
    static let pick: UInt8 = 0x79
    static let roll: UInt8 = 0x7a
    static let size: UInt8 = 0x82
    static let equalVerify: UInt8 = 0x88
    static let add: UInt8 = 0x93
    static let ripemd160: UInt8 = 0xa6
    static let hash160: UInt8 = 0xa9
    static let codeSeparator: UInt8 = 0xab
    static let checkSig: UInt8 = 0xac
    static let checkSigVerify: UInt8 = 0xad
}

enum Script {
    /// A number as Script stores it: least significant byte first, no
    /// unneeded bytes, the top bit of the last byte for the sign. Zero is empty.
    static func number(_ value: Int) -> [UInt8] {
        precondition(value >= 0, "the lock only uses numbers from zero up")
        var bytes: [UInt8] = []
        var rest = value
        while rest > 0 {
            bytes.append(UInt8(rest & 0xff))
            rest >>= 8
        }
        if let last = bytes.last, last & 0x80 != 0 { bytes.append(0) }
        return bytes
    }

    /// The instruction that puts a number on the stack in the shortest way.
    static func pushNumber(_ value: Int) -> [UInt8] {
        if value == 0 { return [0x00] }
        if value <= 16 { return [0x50 + UInt8(value)] }
        return push(number(value))
    }

    /// The instruction that puts these bytes on the stack.
    static func push(_ data: [UInt8]) -> [UInt8] {
        switch data.count {
        case 0...75: return [UInt8(data.count)] + data
        case 76...255: return [Op.pushData1, UInt8(data.count)] + data
        default:
            precondition(data.count <= 520, "larger than Script allows on the stack")
            return [Op.pushData2, UInt8(data.count & 0xff), UInt8(data.count >> 8)] + data
        }
    }

    /// One step of a script: where it starts, its instruction byte, and the data it pushes, if any.
    struct Step {
        let offset: Int
        let opcode: UInt8
        let data: [UInt8]?
        /// The offset of the next instruction.
        let next: Int
    }

    /// Reads the instruction at `offset`. Nil when a push runs past the end.
    static func step(_ script: [UInt8], at offset: Int) -> Step? {
        guard offset < script.count else { return nil }
        let opcode = script[offset]
        var at = offset + 1
        var length: Int?
        switch opcode {
        case 0x00...0x4b:
            length = Int(opcode)
        case Op.pushData1:
            guard at + 1 <= script.count else { return nil }
            length = Int(script[at]); at += 1
        case Op.pushData2:
            guard at + 2 <= script.count else { return nil }
            length = Int(script[at]) | Int(script[at + 1]) << 8; at += 2
        case Op.pushData4:
            guard at + 4 <= script.count else { return nil }
            length = Int(script[at]) | Int(script[at + 1]) << 8 | Int(script[at + 2]) << 16 | Int(script[at + 3]) << 24; at += 4
        default:
            length = nil
        }
        guard let length else { return Step(offset: offset, opcode: opcode, data: nil, next: at) }
        guard at + length <= script.count else { return nil }
        return Step(offset: offset, opcode: opcode, data: Array(script[at..<(at + length)]), next: at + length)
    }

    /// The offsets just past each OP_CODESEPARATOR, in order. A signature
    /// checked after the k-th separator signs the script from offset k on.
    static func offsetsAfterCodeSeparators(_ script: [UInt8]) -> [Int]? {
        var offsets: [Int] = []
        var at = 0
        while at < script.count {
            guard let step = step(script, at: at) else { return nil }
            if step.data == nil, step.opcode == Op.codeSeparator { offsets.append(step.next) }
            at = step.next
        }
        return offsets
    }
}

/// The shape of a lock: how many commitments, positions and pins, and the
/// exact length in bytes of the short signature T at each position.
struct LockLayout: Equatable, Sendable {
    /// N: the commitments the script holds.
    let commitments: Int
    /// h: the positions a spend has to fill.
    let positions: Int
    /// c: how many of the first positions are pinned.
    let pins: Int
    /// D for each position.
    let lengths: [Int]

    init(commitments: Int, positions: Int, pins: Int, lengths: [Int]) {
        precondition(lengths.count == positions && pins <= positions)
        precondition((commitments - positions - pins) >= 0 && (commitments - positions - pins) % 2 == 0,
                     "the commitments left over are dropped two at a time")
        precondition(lengths.allSatisfy { (ShortSignature.smallestLength...ShortSignature.largestLength).contains($0) })
        self.commitments = commitments
        self.positions = positions
        self.pins = pins
        self.lengths = lengths
    }

    /// The commitments left in the pool after a spend, which the script drops.
    var leftOver: Int { commitments - positions - pins }

    /// What a spend's witness holds in front of the script: the ordinary
    /// signature, five items for each position, and a tag for each pin.
    var witnessItemsBeforeScript: Int { 5 * positions + pins + 1 }

    /// How many orders of a spend's openings the script accepts at the least: (h - c)!.
    var fewestArrangements: Int { (1...max(1, positions - pins)).reduce(1, *) }
}

/// The short signature T = (r, t) of a position.
enum ShortSignature {
    /// 30 len 02 15 r(21 bytes) 02 len ... 01: 28 bytes around the bytes of t.
    static let overhead = 28
    static let smallestLength = overhead + 1
    static let largestLength = overhead + 31

    /// The values of t whose signature has exactly `length` bytes, both ends
    /// included: t then takes exactly length - 28 bytes as a DER integer.
    static func range(length: Int) -> ClosedRange<U256> {
        let bytes = length - overhead
        precondition((1...31).contains(bytes))
        let high = U256.powerOfTwo(8 * bytes - 1) - .one
        let low = bytes == 1 ? U256.one : U256.powerOfTwo(8 * (bytes - 1) - 1)
        return low...high
    }

    /// L, the largest t that fits in `length` bytes.
    static func limit(length: Int) -> U256 {
        range(length: length).upperBound
    }
}

/// Builds the witness script of a lock.
enum LockScript {
    /// - Parameters:
    ///   - commitments: the N commitments in pool order: the first is the one
    ///     an index of 0 picks, so it is pushed last and ends up on top.
    ///   - ordinaryKey: the 33-byte key of the final OP_CHECKSIG.
    static func build(layout: LockLayout, commitments: [[UInt8]], ordinaryKey: [UInt8]) -> [UInt8] {
        precondition(commitments.count == layout.commitments && commitments.allSatisfy { $0.count == 20 })
        precondition(ordinaryKey.count == 33)
        let n = layout.commitments
        let c = layout.pins
        var script: [UInt8] = []

        for commitment in commitments.reversed() {
            script += Script.push(commitment)
        }

        // The selections. A position fetches its index, takes the commitment
        // at that place out of the pool, and checks its opening against it.
        // The i-th pinned position then uses the index once more: it takes out
        // the commitment now i - 1 places below, which has to be opened by its tag.
        for position in 1...layout.positions {
            if position <= c {
                let i = position
                script += Script.pushNumber(n + 2 * i - 2) + [Op.pick, Op.roll]
                script += Script.pushNumber(n + 2 * i) + [Op.pick, Op.hash160, Op.equalVerify]
                script += Script.pushNumber(n + 2 * i - 3) + [Op.roll]
                if i > 1 { script += Script.pushNumber(i - 1) + [Op.add] }
                script += [Op.roll]
                script += Script.pushNumber(n + 2 * i + 1) + [Op.roll, Op.ripemd160, Op.equalVerify]
            } else {
                script += Script.pushNumber(n + 3 * position - c - 3) + [Op.roll, Op.roll]
                script += Script.pushNumber(n + 3 * position - c - 2) + [Op.pick, Op.hash160, Op.equalVerify]
            }
        }

        script += [UInt8](repeating: Op.twoDrop, count: layout.leftOver / 2)

        // One block for each position: the opening under A, T under B, then,
        // past the separator and so at the next digest, the opening under B
        // and T under A. T has to have its exact length.
        for length in layout.lengths {
            script += [Op.over] + Script.pushNumber(3) + [Op.pick, Op.checkSigVerify]
            script += Script.pushNumber(3) + [Op.pick, Op.size] + Script.pushNumber(length) + [Op.equalVerify]
            script += [Op.over, Op.checkSigVerify, Op.codeSeparator, Op.checkSigVerify, Op.checkSigVerify]
        }

        script += Script.push(ordinaryKey) + [Op.checkSig]
        return script
    }

    /// The scriptPubKey of a witness script's P2WSH output: OP_0 and the script's SHA-256.
    static func scriptPubKey(witnessScript: [UInt8]) -> [UInt8] {
        [0x00, 0x20] + Hash.sha256(witnessScript)
    }
}
