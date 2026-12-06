import Foundation
import XCTest
@testable import VaultKit

/// One lock made and spent by Espresso's tool (Fixtures/espresso-vectors.json).
struct EspressoVector: Decodable {
    struct Lock: Decodable {
        let network: String
        let limits: [Int]
        let pins: Int
        let scalars: [String]
        let key: String
        let script: String
    }

    let level: Int
    let address: String
    let lock: Lock
    let funding: String
    let funding_txid: String
    let amount: UInt64
    let to: String
    let fee: UInt64
    let spend: String

    /// The same lock rebuilt by VaultKit from the file's secrets.
    func vault() throws -> Vault {
        let layout = LockLayout(commitments: lock.scalars.count, positions: lock.limits.count, pins: lock.pins, lengths: lock.limits)
        return try Vault(scalars: lock.scalars.map { U256(hex: $0)! }, ordinaryKey: [UInt8](hex: lock.key)!, layout: layout,
                         level: VaultLevel(rawValue: level)!, network: VaultNetwork(lockFileName: lock.network)!)
    }
}

enum Fixtures {
    static func url(_ name: String) -> URL {
        Bundle.module.url(forResource: "Fixtures", withExtension: nil)!.appendingPathComponent(name)
    }

    static func hex(_ name: String) throws -> [UInt8] {
        let text = try String(contentsOf: url(name), encoding: .utf8)
        return [UInt8](hex: text.filter { !$0.isWhitespace })!
    }

    static func espressoVectors() throws -> [EspressoVector] {
        try JSONDecoder().decode([EspressoVector].self, from: Data(contentsOf: url("espresso-vectors.json")))
    }
}

/// A made-up transaction with one output paying `script`: all a test needs to "fund" a vault offline.
func fabricatedFunding(paying script: [UInt8], amount: UInt64, salt: UInt8 = 0) -> [UInt8] {
    var tx = Wire.uint32(2) + [0x01]
    tx += (0..<32).map { UInt8($0) &+ salt } + Wire.uint32(0) + [0x00] + Wire.uint32(0xffff_ffff)
    tx += [0x01] + Wire.uint64(amount) + Wire.slice(script) + Wire.uint32(0)
    return tx
}

/// A copy of a raw one-output transaction that pays `delta` satoshis less.
func payingLess(_ raw: [UInt8], by delta: UInt64 = 1) throws -> [UInt8] {
    let parsed = try ParsedTransaction(raw)
    precondition(parsed.outputs.count == 1)
    let old = Wire.uint64(parsed.outputs[0].value) + Wire.slice(parsed.outputs[0].script)
    let new = Wire.uint64(parsed.outputs[0].value - delta) + Wire.slice(parsed.outputs[0].script)
    var copy = raw
    // The serialized output appears once, right after the input.
    let at = (0...(raw.count - old.count)).first { Array(raw[$0..<($0 + old.count)]) == old }!
    copy.replaceSubrange(at..<(at + old.count), with: new)
    return copy
}

/// A copy of a raw transaction with input 0's witness replaced.
func replacingWitness(_ raw: [UInt8], with witness: [[UInt8]]) throws -> [UInt8] {
    let parsed = try ParsedTransaction(raw)
    precondition(parsed.inputs.count == 1 && parsed.outputs.count == 1)
    let transaction = SpendTransaction(outpoint: parsed.inputs[0].outpoint, sequence: parsed.inputs[0].sequence,
                                       outputValue: parsed.outputs[0].value, outputScript: parsed.outputs[0].script, locktime: parsed.locktime)
    return transaction.serialized(witness: witness)
}

/// A fixed regtest address to pay in tests: BIP 173's example key hash.
let testDestination = "bcrt1qw508d6qejxtdg4y5r3zarvary0c5xw7kygt080"

func testEntropy(_ seed: UInt8) -> Data {
    Data((0..<32).map { UInt8($0) &* 7 &+ seed })
}
