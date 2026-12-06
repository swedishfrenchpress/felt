import XCTest
@testable import VaultKit

/// Judged test 5: the model refuses bad spends. Each test starts from a good
/// spend VaultKit found, changes one thing, and expects a refusal.
final class RefusalTests: XCTestCase {
    private struct Good {
        let test: SpendTests.Case
        let raw: [UInt8]
        let witness: [[UInt8]]
        var script: [UInt8] { Array(test.vault.scriptPubKey) }
    }

    private static var cached: Good?

    private func good() async throws -> Good {
        if let cached = Self.cached { return cached }
        let test = try SpendTests.makeCase(level: .level64, seed: 41)
        let spend = try await test.vault.spend(funding: test.funding, to: .address(testDestination), fee: 2_200)
        let raw = Array(spend.rawTransaction)
        let good = Good(test: test, raw: raw, witness: try ParsedTransaction(raw).inputs[0].witness)
        Self.cached = good
        return good
    }

    /// Where the items of a position sit in the witness: T, A, the opening, B, the index; the tag below T when pinned.
    private func itemsOf(position: Int, layout: LockLayout) -> (tag: Int?, short: Int, keyA: Int, opening: Int, keyB: Int, index: Int) {
        var at = 1
        for later in stride(from: layout.positions - 1, to: position, by: -1) { at += later < layout.pins ? 6 : 5 }
        let tag: Int? = position < layout.pins ? at : nil
        if tag != nil { at += 1 }
        return (tag, at, at + 1, at + 2, at + 3, at + 4)
    }

    private func refusal(_ good: Good, witness: [[UInt8]]) throws -> ScriptModel.Refusal? {
        ScriptModel.check(transaction: try replacingWitness(good.raw, with: witness), fundingScript: good.script, amount: good.test.funding.amount).failure
    }

    private func assertReleaseCheckRefuses(_ good: Good, _ raw: [UInt8], _ message: String) {
        XCTAssertThrowsError(try good.test.vault.check(rawTransaction: Data(raw), funding: good.test.funding, destination: .address(testDestination), fee: 2_200), message) {
            guard case .checkFailed = $0 as? VaultError else { return XCTFail("\(message): \($0)") }
        }
    }

    func testTheGoodSpendPasses() async throws {
        let good = try await good()
        XCTAssertNil(try refusal(good, witness: good.witness))
        XCTAssertNoThrow(try good.test.vault.check(rawTransaction: Data(good.raw), funding: good.test.funding, destination: .address(testDestination), fee: 2_200))
    }

    func testAChangedAmountIsRefused() async throws {
        let good = try await good()
        for delta in [UInt64(1), 2, 1_000] {
            let changed = try payingLess(good.raw, by: delta)
            let refusal = try XCTUnwrap(ScriptModel.check(transaction: changed, fundingScript: good.script, amount: 50_000).failure)
            XCTAssertEqual(refusal.offset, 1_818, "the first signature check of the first position")
            assertReleaseCheckRefuses(good, changed, "paying \(delta) less")
        }
        // The same bytes against a coin of another amount.
        XCTAssertNotNil(ScriptModel.check(transaction: good.raw, fundingScript: good.script, amount: 50_001).failure)
    }

    func testAChangedDestinationIsRefused() async throws {
        let good = try await good()
        let parsed = try ParsedTransaction(good.raw)
        var otherScript = parsed.outputs[0].script
        otherScript[otherScript.count - 1] ^= 1
        let moved = SpendTransaction(outpoint: parsed.inputs[0].outpoint, sequence: parsed.inputs[0].sequence,
                                     outputValue: parsed.outputs[0].value, outputScript: otherScript, locktime: parsed.locktime).serialized(witness: good.witness)
        let refusal = try XCTUnwrap(ScriptModel.check(transaction: moved, fundingScript: good.script, amount: 50_000).failure)
        XCTAssertEqual(refusal.offset, 1_818)
        assertReleaseCheckRefuses(good, moved, "another destination")

        // A changed nonce is another transaction too.
        let later = SpendTransaction(outpoint: parsed.inputs[0].outpoint, sequence: parsed.inputs[0].sequence,
                                     outputValue: parsed.outputs[0].value, outputScript: parsed.outputs[0].script, locktime: parsed.locktime + 1).serialized(witness: good.witness)
        XCTAssertNotNil(ScriptModel.check(transaction: later, fundingScript: good.script, amount: 50_000).failure)
    }

    func testSwappedOpeningsAreRefused() async throws {
        let good = try await good()
        let layout = good.test.vault.layout

        // The openings of two positions exchanged, everything else in place:
        // each no longer matches the commitment its index picks.
        for (a, b) in [(0, 1), (2, 6), (5, 6), (7, 8)] {
            var witness = good.witness
            witness.swapAt(itemsOf(position: a, layout: layout).opening, itemsOf(position: b, layout: layout).opening)
            let refusal = try XCTUnwrap(try refusal(good, witness: witness), "positions \(a) and \(b)")
            XCTAssertTrue(refusal.reason.contains("OP_EQUALVERIFY"), refusal.reason)
            XCTAssertLessThan(try XCTUnwrap(refusal.offset), 1_782, "refused in the selections")
        }

        // A forger's better try: two positions without a pin exchange their
        // openings and the indexes are put right, so the selections pass. This
        // is one of the 120 arrangements. The signature checks then refuse it,
        // because each opening only fits the digests of its own position.
        let reading = try XCTUnwrap(SpendCheck.read(witness: good.witness, layout: layout, commitments: good.test.vault.commitments))
        var entries = reading.opened
        entries.swapAt(5, 6)
        let picks = try XCTUnwrap(PoolRule.picks(layout: layout, entries: entries))
        XCTAssertEqual(picks.pinned, reading.tagged)
        var witness = good.witness
        witness.swapAt(itemsOf(position: 5, layout: layout).opening, itemsOf(position: 6, layout: layout).opening)
        for position in 0..<layout.positions {
            witness[itemsOf(position: position, layout: layout).index] = Script.number(picks.indexes[position])
        }
        let refusal = try XCTUnwrap(try self.refusal(good, witness: witness))
        XCTAssertTrue(refusal.reason.contains("OP_CHECKSIGVERIFY"), refusal.reason)
        XCTAssertGreaterThanOrEqual(try XCTUnwrap(refusal.offset), 1_815, "refused in the signature blocks")
    }

    func testAWrongTagIsRefused() async throws {
        let good = try await good()
        let layout = good.test.vault.layout
        let vault = good.test.vault
        let reading = try XCTUnwrap(SpendCheck.read(witness: good.witness, layout: layout, commitments: vault.commitments))

        for pin in 0..<layout.pins {
            let at = try XCTUnwrap(itemsOf(position: pin, layout: layout).tag)
            let candidates: [(String, [UInt8])] = [
                ("the tag of the position's own opening", Hash.sha256(vault.openings[reading.opened[pin]])),
                ("the tag of another pin", Hash.sha256(vault.openings[reading.tagged[(pin + 1) % layout.pins]])),
                ("the tag of an entry the spend never touched", Hash.sha256(vault.openings[(0..<79).first { !reading.opened.contains($0) && !reading.tagged.contains($0) }!])),
                ("the opening itself in place of its tag", vault.openings[reading.tagged[pin]]),
                ("one bit changed", { var t = good.witness[at]; t[0] ^= 1; return t }()),
            ]
            for (name, tag) in candidates {
                var witness = good.witness
                witness[at] = tag
                let refusal = try XCTUnwrap(try refusal(good, witness: witness), "pin \(pin): \(name)")
                XCTAssertTrue(refusal.reason.contains("OP_EQUALVERIFY"), "pin \(pin): \(name): \(refusal.reason)")
            }
        }
        // Two tags exchanged.
        var witness = good.witness
        witness.swapAt(try XCTUnwrap(itemsOf(position: 0, layout: layout).tag), try XCTUnwrap(itemsOf(position: 1, layout: layout).tag))
        XCTAssertNotNil(try refusal(good, witness: witness))
    }

    func testAWrongLengthIsRefused() async throws {
        let good = try await good()
        let layout = good.test.vault.layout
        // The blocks start at byte 1815; each is 15 bytes, and the length check is its tenth byte.
        for position in 0..<layout.positions {
            let at = itemsOf(position: position, layout: layout).short
            XCTAssertEqual(good.witness[at].count, layout.lengths[position])
            for change in ["a byte less", "a byte more"] {
                var witness = good.witness
                if change == "a byte less" { witness[at].removeLast() } else { witness[at].append(0x01) }
                let refusal = try XCTUnwrap(try refusal(good, witness: witness), "position \(position), \(change)")
                XCTAssertTrue(refusal.reason.contains("OP_EQUALVERIFY"), refusal.reason)
                XCTAssertEqual(refusal.offset, 1_815 + 15 * position + 9, "the length check of position \(position)")
            }
        }
        // A short signature of the right length but another t does not verify.
        var witness = good.witness
        let at = itemsOf(position: 3, layout: layout).short
        witness[at][witness[at].count - 2] ^= 1
        let refusal = try XCTUnwrap(try refusal(good, witness: witness))
        XCTAssertTrue(refusal.reason.contains("OP_CHECKSIGVERIFY"), refusal.reason)
    }

    func testOtherDamageIsRefused() async throws {
        let good = try await good()
        let layout = good.test.vault.layout

        // An index moved by one, at a pinned and at an unpinned position.
        for position in [1, 7] {
            var witness = good.witness
            let at = itemsOf(position: position, layout: layout).index
            let value = Int(witness[at].first ?? 0)
            witness[at] = Script.number(value == 0 ? 1 : value - 1)
            XCTAssertNotNil(try refusal(good, witness: witness), "index of position \(position)")
        }
        // The two keys of a position exchanged.
        var witness = good.witness
        witness.swapAt(itemsOf(position: 4, layout: layout).keyA, itemsOf(position: 4, layout: layout).keyB)
        XCTAssertNotNil(try refusal(good, witness: witness))
        // The ordinary signature of another transaction.
        witness = good.witness
        witness[0][10] ^= 1
        let last = try XCTUnwrap(try refusal(good, witness: witness))
        XCTAssertTrue(last.reason.contains("OP_CHECKSIG"), last.reason)
        // An item too many, and an item too few.
        XCTAssertNotNil(try refusal(good, witness: [[0x01]] + good.witness))
        XCTAssertNotNil(try refusal(good, witness: Array(good.witness.dropFirst())))
        // A witness item larger than nodes relay.
        witness = [[UInt8](repeating: 1, count: 81)] + good.witness
        XCTAssertEqual(try refusal(good, witness: witness)?.reason, "a witness item is too large to relay")
        // Another script.
        witness = good.witness
        witness[witness.count - 1][0] ^= 1
        XCTAssertEqual(try refusal(good, witness: witness)?.reason, "the witness script does not hash to the output's program")
        // Bytes left over, and a transaction cut short.
        XCTAssertNotNil(ScriptModel.check(transaction: good.raw + [0], fundingScript: good.script, amount: 50_000).failure)
        XCTAssertNotNil(ScriptModel.check(transaction: Array(good.raw.dropLast()), fundingScript: good.script, amount: 50_000).failure)
    }

    func testTheReleaseCheckRefusesAGoodSpendOfAnotherPlan() async throws {
        let good = try await good()
        let vault = good.test.vault
        // Checked against another fee, destination or coin, the same good bytes are refused.
        XCTAssertThrowsError(try vault.check(rawTransaction: Data(good.raw), funding: good.test.funding, destination: .address(testDestination), fee: 2_201))
        XCTAssertThrowsError(try vault.check(rawTransaction: Data(good.raw), funding: good.test.funding,
                                             destination: .address("bcrt1qrp33g0q5c5txsp9arysrx4k6zdkfs4nce4xj0gdcccefvpysxf3qzf4jry"), fee: 2_200))
        let otherCoin = try VaultFunding(txid: String(repeating: "ab", count: 32), vout: 0, amount: 50_000)
        XCTAssertThrowsError(try vault.check(rawTransaction: Data(good.raw), funding: otherCoin, destination: .address(testDestination), fee: 2_200))
        // And by another vault.
        let other = try Vault(entropy: testEntropy(99), level: .level64, network: .regtest)
        XCTAssertThrowsError(try other.check(rawTransaction: Data(good.raw), funding: good.test.funding, destination: .address(testDestination), fee: 2_200))
    }
}
