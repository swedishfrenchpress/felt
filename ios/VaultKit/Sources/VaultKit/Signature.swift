import Foundation

/// ECDSA signatures as Bitcoin Script reads them: DER, then one byte for the hash type.
enum SignatureEncoding {
    /// SIGHASH_ALL: the signature covers every input and output.
    static let hashTypeAll: UInt8 = 0x01

    /// The bytes of a positive DER integer: no leading zeros, and one zero
    /// byte in front when the top bit would otherwise mark it negative.
    static func integerPayload(_ value: U256) -> [UInt8] {
        var bytes = value.minimalBigEndianBytes
        if bytes.isEmpty { bytes = [0] }
        if bytes[0] & 0x80 != 0 { bytes.insert(0, at: 0) }
        return bytes
    }

    /// 30 len 02 len r 02 len s, then the hash type.
    static func encode(r: U256, s: U256, hashType: UInt8 = hashTypeAll) -> [UInt8] {
        let rBytes = integerPayload(r)
        let sBytes = integerPayload(s)
        var out: [UInt8] = [0x30, UInt8(4 + rBytes.count + sBytes.count), 0x02, UInt8(rBytes.count)]
        out += rBytes
        out += [0x02, UInt8(sBytes.count)]
        out += sBytes
        out.append(hashType)
        return out
    }

    /// Reads a signature with the strict rules every node applies (BIP 66),
    /// and requires r and s to fit in 32 bytes. Nil when it is not well formed.
    static func parse(_ bytes: [UInt8]) -> (r: U256, s: U256, hashType: UInt8)? {
        let size = bytes.count
        guard size >= 9, size <= 73 else { return nil }
        guard bytes[0] == 0x30, Int(bytes[1]) == size - 3 else { return nil }
        let lengthR = Int(bytes[3])
        guard 5 + lengthR < size else { return nil }
        let lengthS = Int(bytes[5 + lengthR])
        guard lengthR + lengthS + 7 == size else { return nil }
        guard bytes[2] == 0x02, lengthR != 0, bytes[4] & 0x80 == 0 else { return nil }
        if lengthR > 1, bytes[4] == 0, bytes[5] & 0x80 == 0 { return nil }
        guard bytes[lengthR + 4] == 0x02, lengthS != 0, bytes[lengthR + 6] & 0x80 == 0 else { return nil }
        if lengthS > 1, bytes[lengthR + 6] == 0, bytes[lengthR + 7] & 0x80 == 0 { return nil }

        let rBytes = bytes[4..<(4 + lengthR)].drop(while: { $0 == 0 })
        let sBytes = bytes[(lengthR + 6)..<(lengthR + 6 + lengthS)].drop(while: { $0 == 0 })
        guard let r = U256(bigEndian: rBytes), let s = U256(bigEndian: sBytes) else { return nil }
        return (r, s, bytes[size - 1])
    }
}
