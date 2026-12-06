import XCTest
@testable import VaultKit

/// The lock with pins that was funded and spent on Bitcoin's main network on
/// 3 December 2026 (level 88; block 978,542). Both transactions are public.
/// Nothing secret is used: the script and the witness are read from the spend.
final class MainnetSpendTests: XCTestCase {
    private func transactions() throws -> (funding: ParsedTransaction, spend: [UInt8], parsed: ParsedTransaction) {
        let spend = try Fixtures.hex("mainnet-pins-88-spend.hex")
        return (try ParsedTransaction(try Fixtures.hex("mainnet-pins-88-funding.hex")), spend, try ParsedTransaction(spend))
    }

    private let layout = LockLayout(commitments: 79, positions: 9, pins: 4, lengths: [55] + [Int](repeating: 59, count: 8))

    func testTransactionsAreTheOnesOnChain() throws {
        let (funding, _, spend) = try transactions()
        XCTAssertEqual(funding.txid, "0f48e4ae9a71dc1848fe33c69057a09d33b640bb22e38e91bcf74565cc14266a")
        XCTAssertEqual(spend.txid, "fa160ab0659890d7d6945f63fd84448b074f1592d476b4fed931254778cd57b4")
        XCTAssertEqual(spend.inputs[0].outpoint.index, 11)
        XCTAssertEqual(funding.outputs[11].value, 31_614)
        XCTAssertEqual(spend.virtualSize, 1_060)
        XCTAssertEqual(spend.weight, 4_238)
        XCTAssertEqual(spend.locktime, 873_553_473)
        XCTAssertEqual(spend.inputs[0].sequence, SpendTransaction.sequenceFlag | 1_118)
    }

    func testScriptIsRebuiltByteForByteFromItsCommitmentsAndKey() throws {
        let (funding, _, spend) = try transactions()
        let script = try XCTUnwrap(spend.inputs[0].witness.last)
        XCTAssertEqual(script.count, 1_985)
        // The script begins with 79 pushes of 20 bytes, the last pushed being the pool's top.
        let pushed = (0..<79).map { Array(script[(21 * $0 + 1)..<(21 * $0 + 21)]) }
        let key = Array(script[(script.count - 34)..<(script.count - 1)])
        let rebuilt = LockScript.build(layout: layout, commitments: pushed.reversed(), ordinaryKey: key)
        XCTAssertEqual(rebuilt, script)
        XCTAssertEqual(LockScript.scriptPubKey(witnessScript: rebuilt), funding.outputs[11].script)
        // The address that was funded, and back again.
        let address = Address.segwit(prefix: "bc", version: 0, program: Hash.sha256(rebuilt))
        XCTAssertEqual(address, "bc1qjs40f8gv37q8g6mypwynyye993csfg5mzry6unvsztevw0vm0efqykyvvr")
        XCTAssertEqual(try Address.scriptPubKey(for: address, network: .bitcoin), funding.outputs[11].script)
    }

    func testModelAcceptsItAndRefusesOneSatoshiLess() throws {
        let (funding, raw, _) = try transactions()
        let output = funding.outputs[11]
        XCTAssertNoThrow(try ScriptModel.check(transaction: raw, fundingScript: output.script, amount: output.value).get())

        let refusal = try XCTUnwrap(ScriptModel.check(transaction: try payingLess(raw), fundingScript: output.script, amount: output.value).failure)
        XCTAssertEqual(refusal.offset, 1_818)
    }

    func testEachPositionOpensWhatItsIndexPicksAndLeaves120Arrangements() throws {
        let (_, _, spend) = try transactions()
        let witness = spend.inputs[0].witness
        let script = try XCTUnwrap(witness.last)
        let commitments = Array((0..<79).map { Array(script[(21 * $0 + 1)..<(21 * $0 + 21)]) }.reversed())

        let reading = try XCTUnwrap(SpendCheck.read(witness: witness, layout: layout, commitments: commitments))
        XCTAssertEqual(reading.shortSignatureLengths, layout.lengths)
        let picks = try XCTUnwrap(PoolRule.picks(layout: layout, entries: reading.opened))
        XCTAssertEqual(picks.indexes, reading.indexes)
        XCTAssertEqual(picks.pinned, reading.tagged)
        XCTAssertEqual(PoolRule.arrangements(layout: layout, opened: reading.opened, tagged: reading.tagged), 120)
    }
}
