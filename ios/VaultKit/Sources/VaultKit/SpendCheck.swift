import Foundation

/// The last gate before a spend leaves VaultKit. It starts from the finished
/// bytes and the plan, and trusts nothing the builder worked out on the way.
///
/// A spend that is refused here is never returned. That matters because a
/// broadcast that fails has still shown the vault's nine openings to whoever
/// received it.
enum SpendCheck {
    struct Passed: Equatable {
        let txid: String
        let weight: Int
        let virtualSize: Int
        let arrangements: Int
    }

    /// What a spend's witness says about the pool: which entry each position
    /// opens, the index it gives, and which entry each pin's tag belongs to.
    struct Reading: Equatable {
        var opened: [Int] = []
        var indexes: [Int] = []
        var tagged: [Int] = []
        var shortSignatureLengths: [Int] = []
    }

    static func check(raw: [UInt8], plan: SpendPlan) throws -> Passed {
        let vault = plan.vault
        let layout = vault.layout
        func refuse(_ reason: String) -> VaultError { .checkFailed(reason) }

        // 1. The script, run on the witness, with the relay limits.
        if case .failure(let refusal) = ScriptModel.check(transaction: raw, fundingScript: Array(vault.scriptPubKey), amount: plan.funding.amount) {
            throw refuse(refusal.description)
        }

        // 2. It is the transaction that was asked for, and nothing else.
        guard let transaction = try? ParsedTransaction(raw) else { throw refuse("the transaction could not be read") }
        guard transaction.version == SpendTransaction.version else { throw refuse("the version is not 2") }
        guard transaction.inputs.count == 1, transaction.inputs[0].outpoint == plan.funding.outpoint else {
            throw refuse("it does not spend exactly the vault's coin")
        }
        guard transaction.inputs[0].sequence & SpendTransaction.sequenceFlag != 0 else {
            throw refuse("the sequence number would set a relative time lock")
        }
        guard transaction.outputs.count == 1, transaction.outputs[0].script == plan.destination else {
            throw refuse("it does not pay only the destination")
        }
        guard transaction.outputs[0].value == plan.funding.amount - plan.fee else { throw refuse("it does not pay the amount less the fee") }
        let lastLocktime = SpendTransaction.firstLocktime + (SpendTransaction.locktimeCount - 1)
        guard (SpendTransaction.firstLocktime...lastLocktime).contains(transaction.locktime) else {
            throw refuse("the locktime is not one of the past times the search uses")
        }
        guard plan.minimumFeeRate.isFinite, plan.minimumFeeRate >= 0 else {
            throw refuse("the minimum fee rate is not valid")
        }
        let rawMinimumFee = (plan.minimumFeeRate * Double(transaction.virtualSize)).rounded(.up)
        guard rawMinimumFee.isFinite, rawMinimumFee >= 0, rawMinimumFee < Double(UInt64.max) else {
            throw refuse("the fee is below the lowest rate accepted")
        }
        let minimumFee = UInt64(rawMinimumFee)
        guard plan.fee >= minimumFee else { throw refuse("the fee is below the lowest rate accepted") }

        // 3. The witness is the vault's script and has the layout's shape.
        let witness = transaction.inputs[0].witness
        guard witness.last == vault.script else { throw refuse("the witness script is not the vault's") }
        guard let reading = read(witness: witness, layout: layout, commitments: vault.commitments) else {
            throw refuse("the witness does not have the lock's shape, or opens something that is not in the vault")
        }
        guard reading.shortSignatureLengths == layout.lengths else { throw refuse("a short signature does not have its exact length") }

        // 4. The pool rule, and the rule on what may be published: the spend
        //    leaves a forger the fewest arrangements there can be.
        guard let picks = PoolRule.picks(layout: layout, entries: reading.opened),
              picks.indexes == reading.indexes, picks.pinned == reading.tagged else {
            throw refuse("the indexes and tags do not follow the pool rule")
        }
        let arrangements = PoolRule.arrangements(layout: layout, opened: reading.opened, tagged: reading.tagged)
        guard arrangements == layout.fewestArrangements else {
            throw refuse("the spend would leave \(arrangements) arrangements, more than \(layout.fewestArrangements)")
        }

        return Passed(txid: transaction.txid, weight: transaction.weight, virtualSize: transaction.virtualSize, arrangements: arrangements)
    }

    /// Walks a witness in the lock's layout. Bottom first: the ordinary
    /// signature, then for the last position down to the first its tag (if
    /// pinned), T, A, the opening, B and the index, then the script.
    static func read(witness: [[UInt8]], layout: LockLayout, commitments: [[UInt8]]) -> Reading? {
        guard witness.count == layout.witnessItemsBeforeScript + 1 else { return nil }
        var reading = Reading()
        var at = 1
        var byPosition: [(opened: Int, index: Int, tagged: Int?, length: Int)] = []
        for position in stride(from: layout.positions - 1, through: 0, by: -1) {
            var tagged: Int?
            if position < layout.pins {
                guard let entry = commitments.firstIndex(of: Hash.ripemd160(witness[at])) else { return nil }
                tagged = entry
                at += 1
            }
            let short = witness[at]
            let opening = witness[at + 2]
            let indexItem = witness[at + 4]
            at += 5
            guard let entry = commitments.firstIndex(of: Hash.hash160(opening)) else { return nil }
            guard indexItem.count <= 1, indexItem != [0], (indexItem.first ?? 0) < 0x80 else { return nil }
            byPosition.append((entry, Int(indexItem.first ?? 0), tagged, short.count))
        }
        for item in byPosition.reversed() {
            reading.opened.append(item.opened)
            reading.indexes.append(item.index)
            reading.shortSignatureLengths.append(item.length)
            if let tagged = item.tagged { reading.tagged.append(tagged) }
        }
        return reading
    }
}
