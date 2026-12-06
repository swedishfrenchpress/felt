import CVaultSolver
import XCTest
@testable import VaultKit

/// Writes the fixtures the Android engine (android/vaultkit) is tested against:
/// requests and the spends this package finds for them. The Kotlin engine has
/// to return the same transaction bytes for the same request.
///
///     VAULTKIT_KOTLIN_FIXTURES=/path/to/swift-spends.json swift test --filter KotlinFixtureTests
///
/// Not a test of this package: it runs only when the variable is set. The
/// vaults are made from fixed test entropy and never hold anything.
final class KotlinFixtureTests: XCTestCase {
    private struct Request {
        let name: String
        let level: VaultLevel
        let network: VaultNetwork
        let seed: UInt8
        /// Nil: the coin is read from a made-up funding transaction. Otherwise the output number of a made-up id.
        let vout: UInt32?
        let amount: UInt64
        let destination: VaultDestination
        let fee: UInt64
        var minimumFeeRate: Double = 1
        /// List the hits in front of the spend that may not be published. Slow: one nonce after another.
        var listRejected = false
    }

    private static let p2wpkh = Data([0x00, 0x14] + [UInt8](repeating: 0x5a, count: 20))

    private static let requests: [Request] = [
        Request(name: "64 regtest, coin from the funding transaction, to a P2WPKH address", level: .level64, network: .regtest, seed: 101, vout: nil,
                amount: 50_000, destination: .address(testDestination), fee: 2_200, listRejected: true),
        Request(name: "64 bitcoin, coin by id, to a P2TR address", level: .level64, network: .bitcoin, seed: 102, vout: 3,
                amount: 1_234_567, destination: .address("bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqzk5jj0"), fee: 5_000, listRejected: true),
        Request(name: "64 signet, to a P2WSH address, the lowest fee", level: .level64, network: .signet, seed: 103, vout: nil,
                amount: 20_000, destination: .address("tb1qrp33g0q5c5txsp9arysrx4k6zdkfs4nce4xj0gdcccefvpysxf3q0sl5k7"), fee: 1_073, listRejected: true),
        Request(name: "64 regtest, to a P2PKH address", level: .level64, network: .regtest, seed: 104, vout: nil,
                amount: 100_000, destination: .address("mipcBbFg9gMiCh81Kj8tqqdgoZub1ZJRfn"), fee: 3_000),
        Request(name: "64 bitcoin, the largest amount, to a P2SH address", level: .level64, network: .bitcoin, seed: 105, vout: 0,
                amount: 2_100_000_000_000_000, destination: .address("3J98t1WpEZ73CNmQviecrnyiWrnqRhWNLy"), fee: 10_000),
        Request(name: "64 regtest, to a script, a fee rate below one", level: .level64, network: .regtest, seed: 106, vout: 70_000,
                amount: 50_000, destination: .scriptPubKey(p2wpkh), fee: 300, minimumFeeRate: 0.25),
        Request(name: "72 regtest, coin from the funding transaction", level: .level72, network: .regtest, seed: 111, vout: nil,
                amount: 50_000, destination: .address(testDestination), fee: 2_200),
        Request(name: "72 bitcoin, coin by id", level: .level72, network: .bitcoin, seed: 112, vout: 1,
                amount: 250_000, destination: .address("bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4"), fee: 4_000),
        Request(name: "72 signet", level: .level72, network: .signet, seed: 113, vout: nil,
                amount: 75_000, destination: .address("tb1qrp33g0q5c5txsp9arysrx4k6zdkfs4nce4xj0gdcccefvpysxf3q0sl5k7"), fee: 2_500),
        Request(name: "72 regtest, second", level: .level72, network: .regtest, seed: 114, vout: nil,
                amount: 60_000, destination: .address(testDestination), fee: 2_400),
        Request(name: "72 regtest, third", level: .level72, network: .regtest, seed: 115, vout: 2,
                amount: 61_000, destination: .address(testDestination), fee: 2_400),
        Request(name: "72 regtest, fourth", level: .level72, network: .regtest, seed: 116, vout: nil,
                amount: 62_000, destination: .address(testDestination), fee: 2_400),
        Request(name: "80 regtest", level: .level80, network: .regtest, seed: 121, vout: nil,
                amount: 50_000, destination: .address(testDestination), fee: 2_200),
    ]

    /// The vaults of the entropies the apps derive from the test words "abandon ... about" for their
    /// first vault on each network. The Android engine's tests pin the same addresses
    /// (VaultEntropyTest), so the way from the words to the address cannot drift apart between the two.
    func testTheVaultsOfTheTestWords() throws {
        let vectors: [(String, VaultNetwork, String)] = [
            ("25bad1e091111ceac4fc7ce6aa958f8c58ad3b9133b9dd99acd029ab787f5612", .bitcoin, "bc1qv6n68t9au20hnln76mnkp3rrwqe0vvz4n0awglq0vrlygqf3qglqvz5s8d"),
            ("2ef0d37107a89d0a9fe99bb6f8b17c91882d940190ad739743f45658134f2b8d", .signet, "tb1q2v7rskh46qjzwwgfqn8pmrcx7nhlr6padumvfc5rtmjg5vn5emhsprc575"),
            ("242ea5b677552203b190b27b9ab4a8dd0f113ca034996a69edfdea513ca4c404", .regtest, "bcrt1qkd6c62unecsm5q7xxzsan8f9cgyzcup7wpxzpnffmn50lgqslglsn7dag9"),
        ]
        for (entropy, network, address) in vectors {
            let vault = try Vault(entropy: Data([UInt8](hex: entropy)!), level: .level72, network: network)
            XCTAssertEqual(vault.address, address, "\(network)")
        }
    }

    func testWriteSpendFixtures() async throws {
        guard let path = ProcessInfo.processInfo.environment["VAULTKIT_KOTLIN_FIXTURES"], !path.isEmpty else {
            throw XCTSkip("Fixtures for the Android engine are written only when VAULTKIT_KOTLIN_FIXTURES names a file.")
        }
        var out: [[String: Any]] = []
        for request in Self.requests {
            let entropy = testEntropy(request.seed)
            let vault = try Vault(entropy: entropy, level: request.level, network: request.network)

            var item: [String: Any] = [
                "name": request.name,
                "level": request.level.rawValue,
                "network": request.network.rawValue,
                "entropy": Array(entropy).hex,
                "amount": request.amount,
                "fee": request.fee,
                "minimumFeeRate": request.minimumFeeRate,
                "address": vault.address,
                "scriptSHA256": Hash.sha256(vault.script).hex,
                "lockFileSHA256": Hash.sha256(Array(vault.exportLockFile())).hex,
            ]

            let funding: VaultFunding
            if let vout = request.vout {
                let txid = Hash.sha256(Array("felt fixture \(request.seed)".utf8)).hex
                funding = try VaultFunding(txid: txid, vout: vout, amount: request.amount)
            } else {
                let transaction = fabricatedFunding(paying: Array(vault.scriptPubKey), amount: request.amount, salt: request.seed)
                funding = try VaultFunding(transaction: Data(transaction), payingTo: vault)
                item["fundingTransaction"] = transaction.hex
            }
            item["fundingTxid"] = funding.txid
            item["fundingVout"] = funding.vout

            switch request.destination {
            case .address(let address): item["toAddress"] = address
            case .scriptPubKey(let script): item["toScript"] = Array(script).hex
            }

            let options = VaultSpendOptions(minimumFeeRate: request.minimumFeeRate)
            let plan = try SpendPlan(vault: vault, funding: funding, destination: request.destination, fee: request.fee, options: options)
            item["requestFingerprint"] = Array(plan.requestFingerprint).hex
            item["spendVirtualSize"] = try vault.spendVirtualSize(to: request.destination)
            item["largestVirtualSize"] = plan.largestVirtualSize
            // The ten digests at two nonces, to find a difference early.
            item["digestsAtFirstNonce"] = plan.digests(sequenceIndex: 0, locktime: SpendTransaction.firstLocktime).map(\.hex)
            item["digestsAtAnotherNonce"] = plan.digests(sequenceIndex: 77_777, locktime: 873_553_473).map(\.hex)

            let started = Date()
            let spend = try await vault.spend(funding: funding, to: request.destination, fee: request.fee, options: options)
            item["spend"] = spend.rawTransactionHex
            item["txid"] = spend.txid
            item["locktime"] = spend.locktime
            item["sequence"] = spend.sequence
            item["tries"] = spend.tries
            item["virtualSize"] = spend.virtualSize
            item["weight"] = spend.weight
            item["amountPaid"] = spend.amountPaid
            print(String(format: "fixture: %@: try %llu in %.1f s", request.name, spend.tries, Date().timeIntervalSince(started)))

            if request.listRejected {
                // Every hit in front of the spend, one nonce after another, with why it may not be published.
                var rejected: [[String: Any]] = []
                for nonce in 0..<(spend.tries - 1) {
                    let outcome = try plan.evaluate(sequenceIndex: UInt32(nonce / UInt64(SpendTransaction.locktimeCount)),
                                                    locktime: SpendTransaction.firstLocktime + UInt32(nonce % UInt64(SpendTransaction.locktimeCount)))
                    switch outcome {
                    case .spend: XCTFail("the search passed over a spend at nonce \(nonce)")
                    case .rejected(.noOpening): break
                    case .rejected(.entryNeededTwice): rejected.append(["nonce": nonce, "why": "entryNeededTwice"])
                    case .rejected(.pinsCannotBeMet): rejected.append(["nonce": nonce, "why": "pinsCannotBeMet"])
                    case .rejected(.tooManyArrangements(let count)): rejected.append(["nonce": nonce, "why": "tooManyArrangements", "arrangements": count])
                    case .rejected(.noSuchKey): rejected.append(["nonce": nonce, "why": "noSuchKey"])
                    }
                }
                item["rejectedBefore"] = rejected
            }
            out.append(item)
        }
        let data = try JSONSerialization.data(withJSONObject: out, options: [.prettyPrinted, .sortedKeys, .withoutEscapingSlashes])
        try data.write(to: URL(fileURLWithPath: path))
    }

    /// Writes a second file for the Android engine's tests: for forty level 64 vaults, every transaction
    /// among the first 150,000 in which each position has an opening, and what this package decides
    /// about it: a spend, or why it may not be published. The Android engine has to find the same
    /// transactions and decide each the same way.
    ///
    ///     VAULTKIT_KOTLIN_HITS=/path/to/swift-hits.json swift test --filter KotlinFixtureTests
    func testWriteHitFixtures() throws {
        guard let path = ProcessInfo.processInfo.environment["VAULTKIT_KOTLIN_HITS"], !path.isEmpty else {
            throw XCTSkip("Fixtures for the Android engine are written only when VAULTKIT_KOTLIN_HITS names a file.")
        }
        let count: UInt32 = 150_000
        var out: [[String: Any]] = []
        var reasons: [String: Int] = [:]
        for seed in UInt8(130)..<UInt8(170) {
            let test = try SpendTests.makeCase(level: .level64, seed: seed)
            let table = UnsafeMutablePointer<vk_table>.allocate(capacity: 1)
            defer { table.deallocate() }
            test.plan.fill(table: table)
            let jobs = test.plan.digestJobs(sequenceIndex: 0)

            var hits: [[String: Any]] = []
            var offset: UInt32 = 0
            while offset < count {
                var hit = vk_hit()
                var tried: UInt64 = 0
                let outcome = vk_search(table, jobs, SpendTransaction.firstLocktime + offset, count - offset, nil, Int32(VK_AUTO), &hit, &tried)
                guard outcome == Int32(VK_FOUND) else { break }
                let nonce = offset + UInt32(tried) - 1
                XCTAssertEqual(hit.locktime, SpendTransaction.firstLocktime + nonce)
                var item: [String: Any] = ["nonce": nonce]
                switch try test.plan.evaluate(sequenceIndex: 0, locktime: hit.locktime) {
                case .spend(let spend):
                    item["what"] = "spend"
                    item["txid"] = spend.txid
                    item["sha256"] = Hash.sha256(Array(spend.rawTransaction)).hex
                case .rejected(.noOpening): XCTFail("the kernel reported a transaction with no opening")
                case .rejected(.entryNeededTwice): item["what"] = "entryNeededTwice"
                case .rejected(.pinsCannotBeMet): item["what"] = "pinsCannotBeMet"
                case .rejected(.tooManyArrangements(let arrangements)):
                    item["what"] = "tooManyArrangements"
                    item["arrangements"] = arrangements
                case .rejected(.noSuchKey): item["what"] = "noSuchKey"
                }
                reasons[item["what"] as! String, default: 0] += 1
                hits.append(item)
                offset += UInt32(tried)
            }
            vk_wipe(table, MemoryLayout<vk_table>.size)
            out.append(["seed": Int(seed), "nonces": count, "hits": hits])
        }
        print("hit fixtures: " + reasons.sorted { $0.key < $1.key }.map { "\($0.key): \($0.value)" }.joined(separator: ", "))
        let data = try JSONSerialization.data(withJSONObject: out, options: [.sortedKeys, .withoutEscapingSlashes])
        try data.write(to: URL(fileURLWithPath: path))
    }
}
