import Foundation

/// Bitcoin addresses: SegWit ones (BIP 173 and BIP 350) to make and to read,
/// and the older base58 ones to read, so a vault can pay any wallet.
enum Address {
    private static let bech32Characters = Array("qpzry9x8gf2tvdw0s3jn54khce6mua7l".utf8)
    private static let base58Characters = Array("123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz".utf8)
    private static let bech32Constant: UInt32 = 1
    private static let bech32mConstant: UInt32 = 0x2bc8_30a3

    // MARK: SegWit addresses

    private static func polymod(_ values: [UInt8]) -> UInt32 {
        let generators: [UInt32] = [0x3b6a_57b2, 0x2650_8e6d, 0x1ea1_19fa, 0x3d42_33dd, 0x2a14_62b3]
        var checksum: UInt32 = 1
        for value in values {
            let top = checksum >> 25
            checksum = (checksum & 0x1ff_ffff) << 5 ^ UInt32(value)
            for (i, generator) in generators.enumerated() where (top >> UInt32(i)) & 1 == 1 {
                checksum ^= generator
            }
        }
        return checksum
    }

    private static func expand(_ prefix: String) -> [UInt8] {
        let bytes = Array(prefix.utf8)
        return bytes.map { $0 >> 5 } + [0] + bytes.map { $0 & 31 }
    }

    /// Regroups bits, for example 8-bit bytes into 5-bit values.
    private static func regroup(_ data: [UInt8], from: Int, to: Int, pad: Bool) -> [UInt8]? {
        var accumulator = 0
        var bits = 0
        var out: [UInt8] = []
        let maximum = (1 << to) - 1
        for value in data {
            guard Int(value) >> from == 0 else { return nil }
            accumulator = (accumulator << from) | Int(value)
            bits += from
            while bits >= to {
                bits -= to
                out.append(UInt8((accumulator >> bits) & maximum))
            }
        }
        if pad {
            if bits > 0 { out.append(UInt8((accumulator << (to - bits)) & maximum)) }
        } else if bits >= from || (accumulator << (to - bits)) & maximum != 0 {
            return nil
        }
        return out
    }

    /// The address of a witness program: bech32 for version 0, bech32m from version 1.
    static func segwit(prefix: String, version: UInt8, program: [UInt8]) -> String {
        precondition(version <= 16)
        let data = [version] + regroup(program, from: 8, to: 5, pad: true)!
        let constant = version == 0 ? bech32Constant : bech32mConstant
        let mod = polymod(expand(prefix) + data + [0, 0, 0, 0, 0, 0]) ^ constant
        let checksum = (0..<6).map { UInt8((mod >> UInt32(5 * (5 - $0))) & 31) }
        let text = (data + checksum).map { bech32Characters[Int($0)] }
        return prefix + "1" + String(decoding: text, as: UTF8.self)
    }

    /// Reads a SegWit address. Nil when it is not one, or its checksum, case,
    /// length or version rules do not hold.
    static func decodeSegwit(_ address: String) -> (prefix: String, version: UInt8, program: [UInt8])? {
        let characters = Array(address.utf8)
        guard characters.count <= 90, characters.allSatisfy({ $0 >= 33 && $0 <= 126 }) else { return nil }
        let hasLower = characters.contains { $0 >= UInt8(ascii: "a") && $0 <= UInt8(ascii: "z") }
        let hasUpper = characters.contains { $0 >= UInt8(ascii: "A") && $0 <= UInt8(ascii: "Z") }
        guard !(hasLower && hasUpper) else { return nil }
        let lower = characters.map { ($0 >= UInt8(ascii: "A") && $0 <= UInt8(ascii: "Z")) ? $0 + 32 : $0 }
        guard let separator = lower.lastIndex(of: UInt8(ascii: "1")), separator >= 1, separator + 7 <= lower.count else { return nil }
        let prefix = String(decoding: lower[..<separator], as: UTF8.self)
        var data: [UInt8] = []
        for character in lower[(separator + 1)...] {
            guard let index = bech32Characters.firstIndex(of: character) else { return nil }
            data.append(UInt8(index))
        }
        let checksum = polymod(expand(prefix) + data)
        let payload = Array(data.dropLast(6))
        guard let version = payload.first, version <= 16 else { return nil }
        guard checksum == (version == 0 ? bech32Constant : bech32mConstant) else { return nil }
        guard let program = regroup(Array(payload.dropFirst()), from: 5, to: 8, pad: false) else { return nil }
        guard (2...40).contains(program.count) else { return nil }
        if version == 0, program.count != 20, program.count != 32 { return nil }
        return (prefix, version, program)
    }

    // MARK: Base58 addresses

    /// Reads a base58 address with its checksum: the version byte and the 20-byte hash.
    static func decodeBase58(_ address: String) -> (version: UInt8, hash: [UInt8])? {
        var number: [UInt8] = []   // big-endian bytes of the value so far
        let characters = Array(address.utf8)
        guard !characters.isEmpty, characters.count <= 50 else { return nil }
        for character in characters {
            guard let digit = base58Characters.firstIndex(of: character) else { return nil }
            var carry = digit
            for i in number.indices.reversed() {
                carry += Int(number[i]) * 58
                number[i] = UInt8(carry & 0xff)
                carry >>= 8
            }
            while carry > 0 {
                number.insert(UInt8(carry & 0xff), at: 0)
                carry >>= 8
            }
        }
        let leadingZeros = characters.prefix(while: { $0 == UInt8(ascii: "1") }).count
        let raw = [UInt8](repeating: 0, count: leadingZeros) + number
        guard raw.count == 25 else { return nil }
        let body = Array(raw[..<21])
        guard Array(Hash.sha256d(body)[..<4]) == Array(raw[21...]) else { return nil }
        return (body[0], Array(body[1...]))
    }

    // MARK: Addresses and output scripts

    /// The scriptPubKey an address pays, checked to belong to the network.
    static func scriptPubKey(for address: String, network: VaultNetwork) throws -> [UInt8] {
        if let (prefix, version, program) = decodeSegwit(address) {
            guard prefix == network.addressPrefix else { throw VaultError.addressOnAnotherNetwork }
            return [version == 0 ? 0x00 : 0x50 + version, UInt8(program.count)] + program
        }
        if let (version, hash) = decodeBase58(address) {
            let (keyHash, scriptHash) = network.base58Versions
            if version == keyHash { return [0x76, 0xa9, 0x14] + hash + [0x88, 0xac] }
            if version == scriptHash { return [0xa9, 0x14] + hash + [0x87] }
            throw VaultError.addressOnAnotherNetwork
        }
        throw VaultError.addressNotUnderstood
    }
}

/// The kinds of output every node relays a payment to.
enum OutputKind: Equatable {
    case keyHash, scriptHash, witnessKeyHash, witnessScriptHash, taproot

    init?(scriptPubKey s: [UInt8]) {
        if s.count == 25, s[0] == 0x76, s[1] == 0xa9, s[2] == 0x14, s[23] == 0x88, s[24] == 0xac {
            self = .keyHash
        } else if s.count == 23, s[0] == 0xa9, s[1] == 0x14, s[22] == 0x87 {
            self = .scriptHash
        } else if s.count == 22, s[0] == 0x00, s[1] == 0x14 {
            self = .witnessKeyHash
        } else if s.count == 34, s[0] == 0x00, s[1] == 0x20 {
            self = .witnessScriptHash
        } else if s.count == 34, s[0] == 0x51, s[1] == 0x20 {
            self = .taproot
        } else {
            return nil
        }
    }

    /// The smallest amount nodes relay to this kind of output, in satoshis:
    /// Bitcoin Core's dust rule at its default of 3 sat/vB.
    var dustLimit: UInt64 {
        switch self {
        case .keyHash: return 546
        case .scriptHash: return 540
        case .witnessKeyHash: return 294
        case .witnessScriptHash, .taproot: return 330
        }
    }
}
