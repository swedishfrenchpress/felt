import CryptoKit
import CVaultSolver
import XCTest
@testable import VaultKit

final class PrimitivesTests: XCTestCase {
    func testRIPEMD160MatchesItsSpecification() {
        // The test vectors of the RIPEMD-160 specification.
        let vectors: [(String, String)] = [
            ("", "9c1185a5c5e9fc54612808977ee8f548b2258d31"),
            ("a", "0bdc9d2d256b3ee9daae347be6f4dc835a467ffe"),
            ("abc", "8eb208f7e05d987a9b044a8e98c6b087f15a0bfc"),
            ("message digest", "5d0689ef49d2fae572b881b123a85ffa21595f36"),
            ("abcdefghijklmnopqrstuvwxyz", "f71c27109c692c1b56bbdceb5b9d2865b3708dbc"),
            ("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq", "12a053384a9c0c88e405a06c27dcf49ada62eb2b"),
            ("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789", "b0e20b6e3116640286ed3a87a5713079b21f5189"),
            (String(repeating: "1234567890", count: 8), "9b752e45573d4b39f4dbd3323cab82bf63326bfb"),
        ]
        for (message, digest) in vectors {
            XCTAssertEqual(RIPEMD160.hash(Array(message.utf8)).hex, digest, message)
        }
        XCTAssertEqual(RIPEMD160.hash([UInt8](repeating: UInt8(ascii: "a"), count: 1_000_000)).hex, "52783243c1697bdbe16d37f97f68f08325dc1528")
    }

    func testSHA256CoreMatchesCryptoKit() {
        var generator = SystemRandomNumberGenerator()
        for blocks in [1, 2, 3, 7, 33] {
            let data = (0..<(64 * blocks)).map { _ in UInt8.random(in: .min ... .max, using: &generator) }
            // Hash the blocks, then one block of padding, and compare with a whole SHA-256.
            var padding = [UInt8](repeating: 0, count: 64)
            padding[0] = 0x80
            let bits = UInt64(data.count) * 8
            for i in 0..<8 { padding[56 + i] = UInt8(truncatingIfNeeded: bits >> UInt64(56 - 8 * i)) }
            let expected = Array(SHA256.hash(data: data))

            for portable in [false, true] {
                var state = [UInt32](repeating: 0, count: 8)
                vk_sha256_start(&state)
                if portable {
                    vk_sha256_blocks_portable(&state, data, blocks)
                    vk_sha256_blocks_portable(&state, padding, 1)
                } else {
                    vk_sha256_blocks(&state, data, blocks)
                    vk_sha256_blocks(&state, padding, 1)
                }
                let digest = state.flatMap { word in (0..<4).map { UInt8(truncatingIfNeeded: word >> UInt32(24 - 8 * $0)) } }
                XCTAssertEqual(digest, expected, "blocks \(blocks), portable \(portable)")
            }
        }
    }

    func testThisMachineUsesTheSHA256Instructions() throws {
        #if arch(arm64)
        XCTAssertTrue(Vault.usesHardwareSHA256)
        #else
        throw XCTSkip("Not an ARM machine: the portable SHA-256 is the only one here.")
        #endif
    }

    func testFixedPointIsTheKnownShortR() {
        XCTAssertEqual(FixedPoint.r.minimalBigEndianBytes.hex, "3b78ce563f89a0ed9414f5aa28ad0d96d6795f9c63")
        XCTAssertEqual(SignatureEncoding.integerPayload(FixedPoint.r).count, 21)
        // kappa is one half: 2 kappa = 1 mod q.
        XCTAssertEqual(Scalar.add(FixedPoint.kappa, FixedPoint.kappa), .one)
    }

    func testU256Arithmetic() {
        let q = Scalar.order
        XCTAssertEqual(q.hex, "fffffffffffffffffffffffffffffffebaaedce6af48a03bbfd25e8cd0364141")
        XCTAssertEqual(Scalar.half.multiplied(by: 2) + .one, q)
        XCTAssertEqual(q.bitLength, 256)
        XCTAssertEqual(U256.powerOfTwo(247).bitLength, 248)
        XCTAssertEqual(U256(hex: q.hex), q)
        XCTAssertEqual(U256(bigEndian: [0x01, 0x00]), U256(256))
        XCTAssertEqual(U256(300).minimalBigEndianBytes, [0x01, 0x2c])
        XCTAssertEqual(U256.zero.minimalBigEndianBytes, [])

        let (quotient, remainder) = q.dividedBy(79)
        XCTAssertEqual(quotient.multiplied(by: 79) + U256(remainder), q)
        XCTAssertLessThan(remainder, 79)

        let a = U256(hex: "7fffffffffffffffffffffffffffffff5d576e7357a4501ddfe92f46681b20a0")!   // (q - 1) / 2
        XCTAssertEqual(a, Scalar.half)
        XCTAssertEqual(Scalar.add(a, a), q - .one)
        XCTAssertEqual(Scalar.add(q - .one, .one), .zero)
        XCTAssertEqual(Scalar.subtract(.zero, .one), q - .one)
        XCTAssertEqual(Scalar.negate(.one), q - .one)
        XCTAssertEqual(Scalar.magnitude(q - U256(5)), U256(5))
        XCTAssertEqual(Scalar.magnitude(a), a)
        XCTAssertEqual(Scalar.magnitude(a + .one), a)
        XCTAssertEqual(Scalar.reduce(q + U256(7)), U256(7))
        XCTAssertEqual(U256(hex: "00000000000000000000000000000000ffffffffffffffffffffffffffffffff")!.masked(toBits: 100).bitLength, 100)
        XCTAssertTrue(U256(1) < U256(l0: 0, l1: 1, l2: 0, l3: 0))
        XCTAssertTrue((U256(l0: .max, l1: .max, l2: .max, l3: .max).addingReportingOverflow(.one)).overflow)
    }

    func testSignatureEncoding() {
        let s = U256(hex: "445258a709ce1e0b15216a9bc386603f91d064e0dbb6453f33176d70b77a7523")!
        let opening = SignatureEncoding.encode(r: FixedPoint.r, s: s)
        XCTAssertEqual(opening.hex, "303902153b78ce563f89a0ed9414f5aa28ad0d96d6795f9c630220445258a709ce1e0b15216a9bc386603f91d064e0dbb6453f33176d70b77a752301")
        let parsed = SignatureEncoding.parse(opening)
        XCTAssertEqual(parsed?.r, FixedPoint.r)
        XCTAssertEqual(parsed?.s, s)
        XCTAssertEqual(parsed?.hashType, 1)

        // A top bit set needs a zero byte in front.
        XCTAssertEqual(SignatureEncoding.integerPayload(U256(0x80)), [0x00, 0x80])
        XCTAssertEqual(SignatureEncoding.integerPayload(U256(0x7f)), [0x7f])

        // The length of T is 28 bytes more than the bytes of t.
        for length in [29, 55, 56, 57, 58, 59] {
            let range = ShortSignature.range(length: length)
            XCTAssertEqual(SignatureEncoding.encode(r: FixedPoint.r, s: range.lowerBound).count, length)
            XCTAssertEqual(SignatureEncoding.encode(r: FixedPoint.r, s: range.upperBound).count, length)
            XCTAssertEqual(SignatureEncoding.encode(r: FixedPoint.r, s: range.upperBound + .one).count, length + 1)
            if length > 29 {
                XCTAssertEqual(SignatureEncoding.encode(r: FixedPoint.r, s: range.lowerBound - .one).count, length - 1)
            }
        }

        // Strict rules: a needless leading zero, a negative number, a wrong length.
        XCTAssertNil(SignatureEncoding.parse([UInt8](hex: "3008020200010202000101")!))
        XCTAssertNil(SignatureEncoding.parse([UInt8](hex: "30060201800201010101")!))
        XCTAssertNil(SignatureEncoding.parse([UInt8](hex: "300702010102010101")!))
        XCTAssertNotNil(SignatureEncoding.parse([UInt8](hex: "300602010102010101")!))
    }

    func testScriptNumbersAndPushes() {
        XCTAssertEqual(Script.number(0), [])
        XCTAssertEqual(Script.number(1), [1])
        XCTAssertEqual(Script.number(127), [0x7f])
        XCTAssertEqual(Script.number(128), [0x80, 0x00])
        XCTAssertEqual(Script.number(255), [0xff, 0x00])
        XCTAssertEqual(Script.number(256), [0x00, 0x01])
        XCTAssertEqual(Script.pushNumber(0), [0x00])
        XCTAssertEqual(Script.pushNumber(3), [0x53])
        XCTAssertEqual(Script.pushNumber(16), [0x60])
        XCTAssertEqual(Script.pushNumber(17), [0x01, 0x11])
        XCTAssertEqual(Script.pushNumber(79), [0x01, 0x4f])
        XCTAssertEqual(Script.push([UInt8](repeating: 7, count: 76)).prefix(2), [0x4c, 76])
    }

    func testSegwitAddresses() throws {
        // BIP 173 and BIP 350 examples.
        let keyHash = [UInt8](hex: "751e76e8199196d454941c45d1b3a323f1433bd6")!
        XCTAssertEqual(Address.segwit(prefix: "bc", version: 0, program: keyHash), "bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4")
        XCTAssertEqual(try Address.scriptPubKey(for: "BC1QW508D6QEJXTDG4Y5R3ZARVARY0C5XW7KV8F3T4", network: .bitcoin).hex, "0014751e76e8199196d454941c45d1b3a323f1433bd6")
        XCTAssertEqual(try Address.scriptPubKey(for: "tb1qrp33g0q5c5txsp9arysrx4k6zdkfs4nce4xj0gdcccefvpysxf3q0sl5k7", network: .signet).hex,
                       "00201863143c14c5166804bd19203356da136c985678cd4d27a1b8c6329604903262")
        XCTAssertEqual(try Address.scriptPubKey(for: "bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqzk5jj0", network: .bitcoin).hex,
                       "512079be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798")
        // A version 1 address with the old checksum, and a version 0 address with the new one: both refused.
        XCTAssertNil(Address.decodeSegwit("bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqh2y7hd"))
        XCTAssertNil(Address.decodeSegwit("bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kemeawh"))
        // Mixed case, a bad checksum, a wrong program length.
        XCTAssertNil(Address.decodeSegwit("bc1qW508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4"))
        XCTAssertNil(Address.decodeSegwit("bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t5"))
        XCTAssertNil(Address.decodeSegwit("bc1qr508d6qejxtdg4y5r3zarvaryv98gj9p"))

        XCTAssertThrowsError(try Address.scriptPubKey(for: "bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4", network: .regtest)) {
            XCTAssertEqual($0 as? VaultError, .addressOnAnotherNetwork)
        }
        XCTAssertThrowsError(try Address.scriptPubKey(for: "not an address", network: .bitcoin)) {
            XCTAssertEqual($0 as? VaultError, .addressNotUnderstood)
        }
    }

    func testBase58Addresses() throws {
        // The address of the genesis block's key, and a well-known P2SH example.
        XCTAssertEqual(try Address.scriptPubKey(for: "1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa", network: .bitcoin).hex,
                       "76a91462e907b15cbf27d5425399ebf6f0fb50ebb88f1888ac")
        XCTAssertEqual(try Address.scriptPubKey(for: "3J98t1WpEZ73CNmQviecrnyiWrnqRhWNLy", network: .bitcoin).hex,
                       "a914b472a266d0bd89c13706a4132ccfb16f7c3b9fcb87")
        XCTAssertEqual(try Address.scriptPubKey(for: "mipcBbFg9gMiCh81Kj8tqqdgoZub1ZJRfn", network: .regtest).hex,
                       "76a914243f1394f44554f4ce3fd68649c19adc483ce92488ac")
        XCTAssertThrowsError(try Address.scriptPubKey(for: "1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNb", network: .bitcoin))
        XCTAssertThrowsError(try Address.scriptPubKey(for: "1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa", network: .signet)) {
            XCTAssertEqual($0 as? VaultError, .addressOnAnotherNetwork)
        }
    }

    func testCurveSignsVerifiesAndRecovers() throws {
        let secret = [UInt8](repeating: 0x11, count: 32)
        let key = try XCTUnwrap(Curve.publicKey(secretKey: secret))
        let digest = Hash.sha256(Array("vault".utf8))
        let signature = try XCTUnwrap(Curve.sign(digest: digest, secretKey: secret))
        XCTAssertTrue(signature.s <= Scalar.half)
        XCTAssertTrue(Curve.verify(r: signature.r, s: signature.s, digest: digest, publicKey: key))
        XCTAssertFalse(Curve.verify(r: signature.r, s: signature.s, digest: Hash.sha256(digest), publicKey: key))
        // A high s is refused even though it is the same signature in mathematics.
        XCTAssertFalse(Curve.verify(r: signature.r, s: Scalar.negate(signature.s), digest: digest, publicKey: key))
        // One of the two recovered keys is the signer's.
        let recovered = [0, 1].compactMap { Curve.recover(r: signature.r, s: signature.s, digest: digest, yParity: Int32($0)) }
        XCTAssertTrue(recovered.contains(key))
        // The same signature again: signing is deterministic.
        XCTAssertEqual(try XCTUnwrap(Curve.sign(digest: digest, secretKey: secret)).r, signature.r)
        XCTAssertNil(Curve.publicKey(secretKey: [UInt8](repeating: 0, count: 32)))
        XCTAssertNil(Curve.publicKey(secretKey: Scalar.order.bigEndianBytes))
    }
}
