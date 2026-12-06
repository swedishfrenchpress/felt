import Foundation

/// A model of what Bitcoin does with a vault's spend: it runs the witness
/// script, instruction by instruction, on the witness of a transaction read
/// back from its bytes, with real hashes and real ECDSA verification, and it
/// applies the limits under which nodes relay a P2WSH spend.
///
/// It knows only the instructions the lock is made of. Anything else is
/// refused, so it can say "no" to a transaction Bitcoin would accept, but it
/// is written to never say "yes" to one Bitcoin or a relaying node refuses.
/// It is stricter than consensus where relay is stricter: low s, compressed
/// keys, minimal numbers and pushes, only SIGHASH_ALL.
enum ScriptModel {
    /// Why a spend was refused, and at which byte of the script.
    struct Refusal: Error, Equatable, CustomStringConvertible {
        let reason: String
        let offset: Int?

        var description: String {
            offset.map { "\(reason) at byte \($0) of the script" } ?? reason
        }
    }

    // Consensus limits.
    static let maxScriptSize = 10_000
    static let maxStackItemSize = 520
    static let maxCountedOperations = 201
    static let maxStackDepth = 1_000
    // Relay limits for a P2WSH spend (Bitcoin Core's policy).
    static let maxRelayedScriptSize = 3_600
    static let maxRelayedWitnessItems = 100
    static let maxRelayedWitnessItemSize = 80
    static let maxRelayedWeight = 400_000

    /// Checks input `index` of a raw transaction against the output it spends.
    ///
    /// - Parameters:
    ///   - fundingScript: the scriptPubKey of the output being spent.
    ///   - amount: that output's amount, which SegWit signatures commit to.
    ///   - signaturesAlwaysPass: for tests of the selection logic only: every
    ///     signature check passes without looking at its arguments.
    static func check(transaction raw: [UInt8], input index: Int = 0, fundingScript: [UInt8], amount: UInt64,
                      signaturesAlwaysPass: Bool = false) -> Result<Void, Refusal> {
        do {
            try run(raw, index, fundingScript, amount, signaturesAlwaysPass)
            return .success(())
        } catch let refusal as Refusal {
            return .failure(refusal)
        } catch {
            return .failure(Refusal(reason: "the transaction could not be read", offset: nil))
        }
    }

    private static func run(_ raw: [UInt8], _ index: Int, _ fundingScript: [UInt8], _ amount: UInt64, _ signaturesAlwaysPass: Bool) throws {
        let transaction = try ParsedTransaction(raw)
        guard transaction.weight <= maxRelayedWeight else { throw Refusal(reason: "the transaction is too heavy to relay", offset: nil) }
        guard transaction.version == 1 || transaction.version == 2 else { throw Refusal(reason: "the transaction version is not relayed", offset: nil) }
        guard transaction.inputs.indices.contains(index) else { throw Refusal(reason: "there is no such input", offset: nil) }
        let input = transaction.inputs[index]

        guard fundingScript.count == 34, fundingScript[0] == 0x00, fundingScript[1] == 0x20 else {
            throw Refusal(reason: "the output spent is not a P2WSH output", offset: nil)
        }
        guard input.scriptSig.isEmpty else { throw Refusal(reason: "a P2WSH input must have an empty scriptSig", offset: nil) }
        guard let script = input.witness.last else { throw Refusal(reason: "the witness is empty", offset: nil) }
        guard Hash.sha256(script) == Array(fundingScript[2...]) else {
            throw Refusal(reason: "the witness script does not hash to the output's program", offset: nil)
        }
        guard script.count <= maxRelayedScriptSize, script.count <= maxScriptSize else {
            throw Refusal(reason: "the witness script is too large to relay", offset: nil)
        }
        var stack = Array(input.witness.dropLast())
        guard stack.count <= maxRelayedWitnessItems else { throw Refusal(reason: "too many witness items to relay", offset: nil) }
        guard stack.allSatisfy({ $0.count <= maxRelayedWitnessItemSize }) else {
            throw Refusal(reason: "a witness item is too large to relay", offset: nil)
        }

        var codeStart = 0       // signatures sign the script from the last OP_CODESEPARATOR on
        var counted = 0
        var at = 0

        func pop(_ offset: Int) throws -> [UInt8] {
            guard let top = stack.popLast() else { throw Refusal(reason: "the stack is empty", offset: offset) }
            return top
        }

        while at < script.count {
            guard let step = Script.step(script, at: at) else { throw Refusal(reason: "a push runs past the end of the script", offset: at) }
            let offset = step.offset
            at = step.next

            if let data = step.data {
                guard data.count <= maxStackItemSize else { throw Refusal(reason: "a push is too large", offset: offset) }
                guard Script.push(data) == Array(script[offset..<step.next]), !(data.count == 1 && (1...16).contains(data[0])), data != [0x81] else {
                    throw Refusal(reason: "a push is not in its shortest form", offset: offset)
                }
                stack.append(data)
            } else {
                if step.opcode > Op.sixteen {
                    counted += 1
                    guard counted <= maxCountedOperations else { throw Refusal(reason: "more than 201 operations", offset: offset) }
                }
                switch step.opcode {
                case Op.one...Op.sixteen:
                    stack.append([step.opcode - 0x50])

                case Op.pick, Op.roll:
                    let depth = try number(try pop(offset), offset)
                    guard depth >= 0, depth < Int64(stack.count) else { throw Refusal(reason: "a depth reaches past the stack", offset: offset) }
                    let position = stack.count - 1 - Int(depth)
                    if step.opcode == Op.pick {
                        stack.append(stack[position])
                    } else {
                        stack.append(stack.remove(at: position))
                    }

                case Op.add:
                    let b = try number(try pop(offset), offset)
                    let a = try number(try pop(offset), offset)
                    stack.append(encode(a + b))

                case Op.hash160:
                    stack.append(Hash.hash160(try pop(offset)))

                case Op.ripemd160:
                    stack.append(Hash.ripemd160(try pop(offset)))

                case Op.equalVerify:
                    let b = try pop(offset)
                    let a = try pop(offset)
                    guard a == b else { throw Refusal(reason: "OP_EQUALVERIFY: the two items differ", offset: offset) }

                case Op.twoDrop:
                    _ = try pop(offset)
                    _ = try pop(offset)

                case Op.over:
                    guard stack.count >= 2 else { throw Refusal(reason: "the stack is too short", offset: offset) }
                    stack.append(stack[stack.count - 2])

                case Op.size:
                    guard let top = stack.last else { throw Refusal(reason: "the stack is empty", offset: offset) }
                    stack.append(encode(Int64(top.count)))

                case Op.codeSeparator:
                    codeStart = step.next

                case Op.checkSig, Op.checkSigVerify:
                    let key = try pop(offset)
                    let signature = try pop(offset)
                    let name = step.opcode == Op.checkSig ? "OP_CHECKSIG" : "OP_CHECKSIGVERIFY"
                    if !signaturesAlwaysPass {
                        guard Curve.isValidCompressedKey(key) else { throw Refusal(reason: "\(name): the key is not a compressed public key", offset: offset) }
                        guard let (r, s, hashType) = SignatureEncoding.parse(signature) else {
                            throw Refusal(reason: "\(name): the signature is not strictly encoded", offset: offset)
                        }
                        guard hashType == SignatureEncoding.hashTypeAll else { throw Refusal(reason: "\(name): the signature is not SIGHASH_ALL", offset: offset) }
                        guard s <= Scalar.half else { throw Refusal(reason: "\(name): the signature has a high s", offset: offset) }
                        let digest = transaction.signatureDigest(input: index, scriptCode: Array(script[codeStart...]), amount: amount)
                        guard Curve.verify(r: r, s: s, digest: digest, publicKey: key) else {
                            throw Refusal(reason: "\(name): the signature does not verify", offset: offset)
                        }
                    }
                    if step.opcode == Op.checkSig { stack.append([1]) }

                default:
                    throw Refusal(reason: "instruction 0x\([step.opcode].hex) is not part of the lock", offset: offset)
                }
            }
            guard stack.count <= maxStackDepth else { throw Refusal(reason: "the stack is too deep", offset: offset) }
            guard stack.allSatisfy({ $0.count <= maxStackItemSize }) else { throw Refusal(reason: "a stack item is too large", offset: offset) }
        }

        guard stack.count == 1 else { throw Refusal(reason: "the script leaves \(stack.count) items on the stack, not one", offset: nil) }
        guard isTrue(stack[0]) else { throw Refusal(reason: "the script ends with false", offset: nil) }
    }

    /// A stack item read as a number: at most four bytes, shortest form.
    private static func number(_ bytes: [UInt8], _ offset: Int) throws -> Int64 {
        guard bytes.count <= 4 else { throw Refusal(reason: "a number is longer than four bytes", offset: offset) }
        guard let last = bytes.last else { return 0 }
        if last & 0x7f == 0, bytes.count == 1 || bytes[bytes.count - 2] & 0x80 == 0 {
            throw Refusal(reason: "a number is not in its shortest form", offset: offset)
        }
        var value: Int64 = 0
        for (i, byte) in bytes.enumerated() { value |= Int64(byte) << Int64(8 * i) }
        if last & 0x80 != 0 {
            value &= ~(Int64(0x80) << Int64(8 * (bytes.count - 1)))
            value = -value
        }
        return value
    }

    private static func encode(_ value: Int64) -> [UInt8] {
        if value == 0 { return [] }
        var bytes: [UInt8] = []
        var rest = value.magnitude
        while rest > 0 {
            bytes.append(UInt8(rest & 0xff))
            rest >>= 8
        }
        if bytes[bytes.count - 1] & 0x80 != 0 {
            bytes.append(value < 0 ? 0x80 : 0x00)
        } else if value < 0 {
            bytes[bytes.count - 1] |= 0x80
        }
        return bytes
    }

    private static func isTrue(_ item: [UInt8]) -> Bool {
        for (i, byte) in item.enumerated() where byte != 0 {
            return !(i == item.count - 1 && byte == 0x80)
        }
        return false
    }
}
