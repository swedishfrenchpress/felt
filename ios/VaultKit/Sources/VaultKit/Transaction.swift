import Foundation

/// Little-endian numbers and Bitcoin's variable-length counts.
enum Wire {
    static func uint32(_ value: UInt32) -> [UInt8] {
        (0..<4).map { UInt8(truncatingIfNeeded: value >> UInt32(8 * $0)) }
    }

    static func uint64(_ value: UInt64) -> [UInt8] {
        (0..<8).map { UInt8(truncatingIfNeeded: value >> UInt64(8 * $0)) }
    }

    static func count(_ value: Int) -> [UInt8] {
        precondition(value >= 0)
        switch value {
        case 0..<0xfd: return [UInt8(value)]
        case 0xfd...0xffff: return [0xfd, UInt8(value & 0xff), UInt8(value >> 8)]
        default:
            precondition(value <= 0xffff_ffff)
            return [0xfe] + uint32(UInt32(value))
        }
    }

    /// Bytes with their length in front.
    static func slice(_ bytes: [UInt8]) -> [UInt8] {
        count(bytes.count) + bytes
    }
}

/// The output a transaction input spends: the funding transaction's hash as
/// it is serialized (the reverse of the id explorers show), and the output's number.
struct OutPoint: Equatable, Sendable {
    let hash: [UInt8]
    let index: UInt32

    var serialized: [UInt8] { hash + Wire.uint32(index) }
}

/// The transaction that spends a vault: one input, one output, version 2.
/// The search varies only `locktime` and `sequence`.
struct SpendTransaction: Equatable, Sendable {
    static let version: UInt32 = 2

    /// The first locktime the search uses. From 500,000,000 a locktime is a
    /// Unix time; these are all in the past (1985 to 2002), so the
    /// transaction is final at once.
    static let firstLocktime: UInt32 = 500_000_000
    /// How many locktimes are tried for each sequence number: 2^29.
    static let locktimeCount: UInt32 = 1 << 29
    /// Set in every sequence number: with bit 31 the number sets no relative time lock (BIP 68).
    static let sequenceFlag: UInt32 = 1 << 31

    let outpoint: OutPoint
    let sequence: UInt32
    let outputValue: UInt64
    let outputScript: [UInt8]
    let locktime: UInt32

    var outputSerialized: [UInt8] {
        Wire.uint64(outputValue) + Wire.slice(outputScript)
    }

    /// The transaction without its witness: what its id is the hash of.
    var base: [UInt8] {
        Wire.uint32(Self.version) + [0x01] + outpoint.serialized + [0x00] + Wire.uint32(sequence)
            + [0x01] + outputSerialized + Wire.uint32(locktime)
    }

    func serialized(witness: [[UInt8]]) -> [UInt8] {
        var out = Wire.uint32(Self.version) + [0x00, 0x01]
        out += [0x01] + outpoint.serialized + [0x00] + Wire.uint32(sequence)
        out += [0x01] + outputSerialized
        out += Wire.count(witness.count)
        for item in witness { out += Wire.slice(item) }
        out += Wire.uint32(locktime)
        return out
    }

    /// What a signature of this transaction's input signs (BIP 143), for
    /// SIGHASH_ALL: the digest is the double SHA-256 of these bytes. Its last
    /// eight bytes are the locktime and the hash type.
    func signaturePreimage(scriptCode: [UInt8], amount: UInt64) -> [UInt8] {
        var out = Wire.uint32(Self.version)
        out += Hash.sha256d(outpoint.serialized)             // hashPrevouts
        out += Hash.sha256d(Wire.uint32(sequence))           // hashSequence
        out += outpoint.serialized
        out += Wire.slice(scriptCode)
        out += Wire.uint64(amount)
        out += Wire.uint32(sequence)
        out += Hash.sha256d(outputSerialized)                // hashOutputs
        out += Wire.uint32(locktime)
        out += Wire.uint32(UInt32(SignatureEncoding.hashTypeAll))
        return out
    }
}

/// Any transaction, read back from its bytes. The check of a finished spend
/// starts here, from the bytes that would be broadcast, not from the values
/// the builder had in hand.
struct ParsedTransaction: Equatable, Sendable {
    struct Input: Equatable, Sendable {
        let outpoint: OutPoint
        let scriptSig: [UInt8]
        let sequence: UInt32
        var witness: [[UInt8]]
    }

    struct Output: Equatable, Sendable {
        let value: UInt64
        let script: [UInt8]
    }

    enum ParseError: Error { case endsEarly, bytesLeftOver, tooLarge }

    let version: UInt32
    var inputs: [Input]
    let outputs: [Output]
    let locktime: UInt32
    /// The serialization without witness data.
    let base: [UInt8]
    let totalSize: Int

    var txid: String { Array(Hash.sha256d(base).reversed()).hex }
    var weight: Int { base.count * 3 + totalSize }
    var virtualSize: Int { (weight + 3) / 4 }

    init(_ raw: [UInt8]) throws {
        var at = 0
        func take(_ n: Int) throws -> ArraySlice<UInt8> {
            guard n >= 0, at + n <= raw.count else { throw ParseError.endsEarly }
            defer { at += n }
            return raw[at..<(at + n)]
        }
        func number(_ n: Int) throws -> UInt64 {
            try take(n).reversed().reduce(UInt64(0)) { $0 << 8 | UInt64($1) }
        }
        func count() throws -> Int {
            let first = try number(1)
            let value: UInt64
            switch first {
            case 0xfd: value = try number(2)
            case 0xfe: value = try number(4)
            case 0xff: value = try number(8)
            default: value = first
            }
            guard value <= 4_000_000 else { throw ParseError.tooLarge }
            return Int(value)
        }

        let versionBytes = Array(try take(4))
        let segwit = raw.count >= 6 && raw[4] == 0x00 && raw[5] == 0x01
        if segwit { _ = try take(2) }
        let bodyStart = at

        var inputs: [Input] = []
        for _ in 0..<(try count()) {
            let hash = Array(try take(32))
            let index = UInt32(try number(4))
            let scriptSig = Array(try take(try count()))
            let sequence = UInt32(try number(4))
            inputs.append(Input(outpoint: OutPoint(hash: hash, index: index), scriptSig: scriptSig, sequence: sequence, witness: []))
        }
        var outputs: [Output] = []
        for _ in 0..<(try count()) {
            let value = try number(8)
            outputs.append(Output(value: value, script: Array(try take(try count()))))
        }
        let bodyEnd = at
        if segwit {
            for i in inputs.indices {
                var items: [[UInt8]] = []
                for _ in 0..<(try count()) { items.append(Array(try take(try count()))) }
                inputs[i].witness = items
            }
        }
        let locktimeBytes = Array(try take(4))
        guard at == raw.count else { throw ParseError.bytesLeftOver }

        self.version = versionBytes.reversed().reduce(UInt32(0)) { $0 << 8 | UInt32($1) }
        self.inputs = inputs
        self.outputs = outputs
        self.locktime = locktimeBytes.reversed().reduce(UInt32(0)) { $0 << 8 | UInt32($1) }
        self.base = versionBytes + Array(raw[bodyStart..<bodyEnd]) + locktimeBytes
        self.totalSize = raw.count
    }

    /// The BIP 143 digest a SIGHASH_ALL signature of one input signs. Written
    /// for any number of inputs and outputs, apart from `SpendTransaction`'s.
    func signatureDigest(input index: Int, scriptCode: [UInt8], amount: UInt64) -> [UInt8] {
        var prevouts: [UInt8] = []
        var sequences: [UInt8] = []
        for input in inputs {
            prevouts += input.outpoint.serialized
            sequences += Wire.uint32(input.sequence)
        }
        var outs: [UInt8] = []
        for output in outputs {
            outs += Wire.uint64(output.value) + Wire.slice(output.script)
        }
        var preimage = Wire.uint32(version)
        preimage += Hash.sha256d(prevouts)
        preimage += Hash.sha256d(sequences)
        preimage += inputs[index].outpoint.serialized
        preimage += Wire.slice(scriptCode)
        preimage += Wire.uint64(amount)
        preimage += Wire.uint32(inputs[index].sequence)
        preimage += Hash.sha256d(outs)
        preimage += Wire.uint32(locktime)
        preimage += Wire.uint32(UInt32(SignatureEncoding.hashTypeAll))
        return Hash.sha256d(preimage)
    }
}
