import XCTest
@testable import VaultKit

/// Judged test 1, from files in the repository: for locks made by Espresso's
/// tool at levels 64, 72 and 80, VaultKit given the same secrets builds the
/// identical script and address. Their spends of those locks then serve as
/// vectors for the model and for the way VaultKit builds a witness.
final class EspressoVectorTests: XCTestCase {
    func testSameScriptAndAddressAsTheirTool() throws {
        let vectors = try Fixtures.espressoVectors()
        XCTAssertEqual(vectors.map(\.level), [64, 72, 80])
        for vector in vectors {
            let vault = try vector.vault()
            XCTAssertEqual(vault.script.hex, vector.lock.script, "level \(vector.level): script")
            XCTAssertEqual(vault.address, vector.address, "level \(vector.level): address")
            XCTAssertEqual(vault.script.count, 1_985)
            XCTAssertEqual(vault.level.layout.lengths, vector.lock.limits)
        }
    }

    func testTheirLockFilesRoundTrip() throws {
        for vector in try Fixtures.espressoVectors() {
            let vault = try vector.vault()
            let again = try Vault(lockFile: vault.exportLockFile())
            XCTAssertEqual(again.script, vault.script)
            XCTAssertEqual(again.scalars, vault.scalars)
            XCTAssertEqual(again.ordinarySecretKey, vault.ordinarySecretKey)
            XCTAssertEqual(again.level, vault.level)
            XCTAssertEqual(again.network, .regtest)
        }
    }

    func testModelAcceptsTheirSpendsAndRefusesOneSatoshiLess() throws {
        for vector in try Fixtures.espressoVectors() {
            let vault = try vector.vault()
            let spend = [UInt8](hex: vector.spend)!
            let script = Array(vault.scriptPubKey)

            XCTAssertNoThrow(try ScriptModel.check(transaction: spend, fundingScript: script, amount: vector.amount).get(), "level \(vector.level)")

            let cheaper = try payingLess(spend)
            let refusal = try XCTUnwrap(ScriptModel.check(transaction: cheaper, fundingScript: script, amount: vector.amount).failure)
            // The first signature check of the first position: byte 1818, as their documents say.
            XCTAssertEqual(refusal.offset, 1_818)
            XCTAssertTrue(refusal.reason.contains("OP_CHECKSIGVERIFY"), refusal.reason)

            // The amount is part of what SegWit signatures sign.
            XCTAssertNotNil(ScriptModel.check(transaction: spend, fundingScript: script, amount: vector.amount + 1).failure)
        }
    }

    func testTheirSpendsPassTheReleaseCheck() throws {
        for vector in try Fixtures.espressoVectors() {
            let vault = try vector.vault()
            let funding = try VaultFunding(transaction: Data([UInt8](hex: vector.funding)!), payingTo: vault)
            XCTAssertEqual(funding.txid, vector.funding_txid)
            XCTAssertEqual(funding.amount, vector.amount)
            let plan = try SpendPlan(vault: vault, funding: funding, destination: .address(vector.to), fee: vector.fee, options: VaultSpendOptions())
            let passed = try SpendCheck.check(raw: [UInt8](hex: vector.spend)!, plan: plan)
            XCTAssertEqual(passed.arrangements, 120)
            // 1,060 virtual bytes, as their documents say; level 64's longer first signature tips it to 1,061.
            XCTAssertEqual(passed.virtualSize, vector.level == 64 ? 1_061 : 1_060)
            XCTAssertLessThanOrEqual(passed.virtualSize, plan.largestVirtualSize)
            XCTAssertGreaterThanOrEqual(passed.virtualSize, plan.largestVirtualSize - 1)
        }
    }

    /// At the nonce their solver found, VaultKit builds the same witness from
    /// scratch: the same openings, keys, short signatures, indexes and tags.
    func testSameWitnessAsTheirToolAtTheirNonce() throws {
        for vector in try Fixtures.espressoVectors() {
            let vault = try vector.vault()
            let theirs = try ParsedTransaction([UInt8](hex: vector.spend)!)
            let funding = try VaultFunding(transaction: Data([UInt8](hex: vector.funding)!), payingTo: vault)
            let plan = try SpendPlan(vault: vault, funding: funding, destination: .address(vector.to), fee: vector.fee, options: VaultSpendOptions())

            let sequenceIndex = theirs.inputs[0].sequence & ~SpendTransaction.sequenceFlag
            guard case .spend(let ours) = try plan.evaluate(sequenceIndex: sequenceIndex, locktime: theirs.locktime) else {
                return XCTFail("level \(vector.level): VaultKit does not find a spend at their nonce")
            }
            let mine = try ParsedTransaction(Array(ours.rawTransaction))
            XCTAssertEqual(mine.base, theirs.base, "the transaction without its witness")
            XCTAssertEqual(mine.txid, theirs.txid)
            // Everything but the ordinary signature, which each side is free to make its own way.
            XCTAssertEqual(mine.inputs[0].witness.dropFirst().map(\.hex), theirs.inputs[0].witness.dropFirst().map(\.hex), "level \(vector.level)")
        }
    }
}

extension Result {
    var failure: Failure? {
        if case .failure(let error) = self { return error }
        return nil
    }
}
