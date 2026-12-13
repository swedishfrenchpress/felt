import XCTest
@testable import VaultKit

/// The derivation of a vault's secrets from its entropy must never change:
/// people's coins sit at the addresses it gives. These vectors pin it.
final class DerivationTests: XCTestCase {
    /// SHA-256 over every secret of a vault, in order: the scalars, then the ordinary key.
    private func fingerprint(_ vault: Vault) -> String {
        Hash.sha256(vault.scalars.flatMap(\.bigEndianBytes) + vault.ordinarySecretKey).hex
    }

    private static let counting = Data(0..<32)                       // 00 01 02 ... 1f
    private static let ones = Data(repeating: 0xff, count: 32)

    /// Entropy, network, level, the vault's address, and the fingerprint of its secrets.
    private static let vectors: [(Data, VaultNetwork, VaultLevel, String, String)] = [
        (counting, .bitcoin, .level64, "bc1qdq6chya2ka8txn620surqu5zqrqu8m4qj3r7rfhhsvs88wucqzys5adf5q", "abdd385fd505f24dd5fe3f13c846c961bcaebdcc6dd241a4fba29c800f3a4c25"),
        (counting, .bitcoin, .level80, "bc1qg4u5skttw796qnhct2ht75fxqnc79r7zaj8mus0p3wu9963l64tqr65u8h", "f30e7618a1267e01831c21b831b738edc0df9c211051dc21c86d9270644108ca"),
        (counting, .signet, .level64, "tb1qxvdgeeceatkvp823s2j55nhak6hjy908c69ae9rpm9qn5smeydysxz7kl0", "9bbb0df17d6e53625b7c94c0d0c27b03eab3bc3eed6e33bcdfd2953b47649e2d"),
        (counting, .signet, .level80, "tb1q0vnsms2rtjpr2eg3pdj9zm5ctludllpru4yufq6m7922x9chnumqc854s5", "4637a175fb0e7c8b84c27930c2b6dd7b8a23db3f402fbb0ca24dfdb109c1cb8c"),
        (counting, .regtest, .level64, "bcrt1qnvdft5j8yxn2jlad7z9f6gywh2smjj88j0afxlhtvhke0vkg864q0r9ve4", "328e6473c21f10c8f7588a4b09c268041a62cfcf4d25a0b5b225db6bc13f1b18"),
        (counting, .regtest, .level80, "bcrt1q78g2znq2zuatxugna0v3w9prwycn0yfjl6z4y6cf0y2a0y87hu8szjr5ry", "2c735e2afa91f2e1cc3c527fd05c1cb929ad1ed10535ac906ad348bbf1fadf5c"),
        (ones, .bitcoin, .level64, "bc1qxd62wfeffyyzfemsers629q9w746y7n0r7eg5shju6yxrtgddv2qlp29vf", "23c338f467824440b5a74f005ba9eec5af7a32f4ba2532bd45f497d0d44fb967"),
        (ones, .bitcoin, .level80, "bc1q73s2mmfsdng3eeddafycf64nc8mnvh24gawmx0fv8cpsrj05fl3qc7ld4j", "1b4b337b92f19c5241678aa44d8249376665dcc987f00e0d1f2774d11a1746d7"),
        (ones, .signet, .level64, "tb1q447ms97el8zchwextzm4x0yfwx56tmgqgg9szylpdyka003shz0se579je", "85fe7b918aebceee9b4abd52b380241a3490a39f0fbe6cc5c9bf2fd2bf198967"),
        (ones, .signet, .level80, "tb1qqw7vy9pweqq8dv8ufr4nw6k3qhpy7hp0gsd3h7u9wtz8a8j4tm9syteqqk", "e6fd6cbcbd3276300c861e5a52573e0fb724b77de0cd72a6e8e180fc23d94d64"),
        (ones, .regtest, .level64, "bcrt1qm68d58676z2jvn8sy2gpch7608ef755jjntnl26ycud7p3tj99wss8g8tv", "0c52669d41fed683b1282300cca720f5aff727de5de933fc57351d7e7064911d"),
        (ones, .regtest, .level80, "bcrt1q9r55t3hzezwqhfhgmv5cfuyyh6vksp2kxuf0qxwm37zrwx4u08nqa6ec9c", "72ce0e019e084644cfdceac5f30c609c96ba0c17aac8e9ec9101546e1c254a56"),
    ]

    func testTheSameEntropyGivesTheSameVaultForever() throws {
        for (entropy, network, level, address, secrets) in Self.vectors {
            let vault = try Vault(entropy: entropy, level: level, network: network)
            XCTAssertEqual(vault.address, address, "\(network) level \(level.rawValue)")
            XCTAssertEqual(fingerprint(vault), secrets, "\(network) level \(level.rawValue)")
        }
    }

    /// One vault in the open: entropy 00 01 ... 1f, level 80, on Bitcoin.
    func testOneVaultInDetail() throws {
        let vault = try Vault(entropy: Self.counting, level: .level80, network: .bitcoin)
        XCTAssertEqual(vault.scalars.count, 79)
        XCTAssertEqual(vault.script.count, 1_985)
        XCTAssertEqual(vault.address, "bc1qg4u5skttw796qnhct2ht75fxqnc79r7zaj8mus0p3wu9963l64tqr65u8h")
        XCTAssertEqual(fingerprint(vault), "f30e7618a1267e01831c21b831b738edc0df9c211051dc21c86d9270644108ca")
        XCTAssertEqual(Array(vault.scriptPubKey), [0x00, 0x20] + Hash.sha256(vault.script))
    }

    /// The derivation written a second time, in Python with only its standard
    /// library (Fixtures/derivation-reference.py), gives the same secrets.
    func testASecondImplementationAgrees() throws {
        let script = Fixtures.url("derivation-reference.py")
        guard let probe = try? External.run(External.env, ["python3", "--version"]), probe.status == 0 else {
            throw XCTSkip("python3 is not installed: the second implementation of the derivation was not run.")
        }
        var generator = SystemRandomNumberGenerator()
        var cases: [(Data, VaultNetwork, VaultLevel)] = [(Self.counting, .bitcoin, .level80), (Self.ones, .regtest, .level80)]
        for _ in 0..<6 {
            let entropy = Data((0..<32).map { _ in UInt8.random(in: .min ... .max, using: &generator) })
            cases.append((entropy, VaultNetwork.allCases.randomElement()!, VaultLevel.allCases.randomElement()!))
        }
        for (entropy, network, level) in cases {
            let vault = try Vault(entropy: entropy, level: level, network: network)
            let output = try External.run(External.env, ["python3", script.path, Array(entropy).hex, network.rawValue, "\(level.rawValue)"])
            XCTAssertEqual(output.status, 0, output.error)
            let fields = output.out.split(separator: " ").map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            XCTAssertEqual(fields, [fingerprint(vault), vault.scalars[0].hex, vault.ordinarySecretKey.hex])
        }
    }

    func testEveryVaultKeepsTheSetupRule() throws {
        var generator = SystemRandomNumberGenerator()
        let limit = ShortSignature.limit(length: 59)
        XCTAssertEqual(limit, U256.powerOfTwo(247) - .one)
        var cellsOfTheFirstScalar = Set<Int>()

        for round in 0..<60 {
            let entropy = Data((0..<32).map { _ in UInt8.random(in: .min ... .max, using: &generator) })
            let level = VaultLevel.allCases[round % VaultLevel.allCases.count]
            let vault = try Vault(entropy: entropy, level: level, network: .bitcoin)
            XCTAssertTrue(Derivation.keepsSetupRule(scalars: vault.scalars, layout: vault.layout))

            // Stated on its own: low s, above L, and every pair more than 2L apart, also across zero and q / 2.
            let sorted = vault.scalars.sorted()
            XCTAssertTrue(sorted.first! > limit)
            XCTAssertTrue(sorted.last! <= Scalar.half)
            for (a, b) in zip(sorted, sorted.dropFirst()) { XCTAssertTrue(b - a > limit + limit) }
            XCTAssertTrue(sorted.first! + sorted.first! > limit + limit)                          // +s and -s of the smallest
            XCTAssertTrue(Scalar.order - sorted.last! - sorted.last! > limit + limit)             // +s and -s of the largest

            // Each scalar in a cell of its own, with more than 2^200 values to itself.
            let cells = Derivation.Cells(layout: vault.layout)
            XCTAssertGreaterThan(cells.room.bitLength, 200)
            let cellOf = vault.scalars.map { Int(($0 - cells.low).dividedBy(1).quotient.dividedByWide(cells.width)) }
            XCTAssertEqual(Set(cellOf), Set(0..<79), "the cells are used once each")
            for (k, scalar) in vault.scalars.enumerated() {
                let floor = cells.floor(ofCell: cellOf[k])
                XCTAssertTrue(scalar >= floor && scalar - floor < cells.room)
            }
            cellsOfTheFirstScalar.insert(cellOf[0])

            // Every opening is a 60-byte signature with the fixed r and a low s; every commitment is its HASH160.
            XCTAssertTrue(vault.openings.allSatisfy { $0.count == 60 })
            XCTAssertEqual(Set(vault.commitments).count, 79)
        }
        // The order is secret: over 60 vaults the first scalar lands in many different cells.
        XCTAssertGreaterThan(cellsOfTheFirstScalar.count, 30)
    }

    func testLevelAndNetworkChangeEverySecret() throws {
        var seen = Set<U256>()
        var keys = Set<[UInt8]>()
        var addresses = Set<String>()
        for network in VaultNetwork.allCases {
            for level in VaultLevel.allCases {
                let vault = try Vault(entropy: Self.counting, level: level, network: network)
                for scalar in vault.scalars { XCTAssertTrue(seen.insert(scalar).inserted, "a scalar is shared between two vaults") }
                XCTAssertTrue(keys.insert(vault.ordinarySecretKey).inserted)
                XCTAssertTrue(addresses.insert(vault.address).inserted)
            }
        }
        XCTAssertEqual(seen.count, VaultNetwork.allCases.count * VaultLevel.allCases.count * 79)
        // One bit of entropy changes everything too.
        var other = Self.counting
        other[31] ^= 1
        let changed = try Vault(entropy: other, level: .level80, network: .bitcoin)
        XCTAssertTrue(changed.scalars.allSatisfy { !seen.contains($0) })
    }

    func testSecretsThatBreakTheSetupRuleAreRefused() throws {
        let vault = try Vault(entropy: Self.counting, level: .level80, network: .regtest)
        var scalars = vault.scalars
        // Two scalars within 2L of each other.
        scalars[5] = scalars[9] + U256(1_000)
        XCTAssertThrowsError(try Vault(scalars: scalars, ordinaryKey: vault.ordinarySecretKey, layout: vault.layout, level: .level80, network: .regtest)) {
            XCTAssertEqual($0 as? VaultError, .secretsBreakTheSetupRule)
        }
        // A scalar not above L, and one above (q - 1) / 2.
        scalars = vault.scalars
        scalars[0] = U256(12_345)
        XCTAssertThrowsError(try Vault(scalars: scalars, ordinaryKey: vault.ordinarySecretKey, layout: vault.layout, level: .level80, network: .regtest))
        scalars = vault.scalars
        scalars[0] = Scalar.half + U256(1)
        XCTAssertThrowsError(try Vault(scalars: scalars, ordinaryKey: vault.ordinarySecretKey, layout: vault.layout, level: .level80, network: .regtest))
        // An ordinary key that is no key.
        XCTAssertThrowsError(try Vault(scalars: vault.scalars, ordinaryKey: [UInt8](repeating: 0, count: 32), layout: vault.layout, level: .level80, network: .regtest))
    }
}

private extension U256 {
    /// floor(self / divisor) for a quotient that fits in an Int: by subtracting, which is enough for 79 cells.
    func dividedByWide(_ divisor: U256) -> UInt64 {
        var count: UInt64 = 0
        var rest = self
        while rest >= divisor {
            rest = rest - divisor
            count += 1
        }
        return count
    }
}
