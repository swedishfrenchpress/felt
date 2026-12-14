import CVaultSolver
import Foundation

/// Everything about one spend that does not change during the search: the
/// vault, the coin, where it pays and the fee. It can build the transaction
/// for any nonce, say whether that transaction is a spend, and prepare the
/// search kernel's job.
///
/// The nonce is the locktime first and then the input's sequence number, as
/// docs/p2wsh.md of the PQSB repository says. Nonces have an order: number n
/// is sequence index n / 2^29 and locktime 500,000,000 + n mod 2^29. The
/// search returns the first nonce in that order that is a spend, so the same
/// vault, coin, destination and fee always give the same transaction.
struct SpendPlan: Sendable {
    let vault: Vault
    let funding: VaultFunding
    let destination: [UInt8]
    let fee: UInt64
    let minimumFeeRate: Double
    let outputValue: UInt64
    /// The script each of the h + 1 digests signs: the whole script, then
    /// what follows each OP_CODESEPARATOR.
    let scriptCodes: [[UInt8]]
    /// For each position, the values of t whose T has the position's exact length.
    let ranges: [ClosedRange<U256>]

    init(vault: Vault, funding: VaultFunding, destination: VaultDestination, fee: UInt64, options: VaultSpendOptions) throws {
        let script: [UInt8]
        switch destination {
        case .address(let address): script = try Address.scriptPubKey(for: address, network: vault.network)
        case .scriptPubKey(let data): script = Array(data)
        }
        guard let kind = OutputKind(scriptPubKey: script) else { throw VaultError.destinationNotStandard }
        guard script != Array(vault.scriptPubKey) else { throw VaultError.destinationIsTheVault }
        guard fee < funding.amount else { throw VaultError.feeExceedsAmount }
        let value = funding.amount - fee
        guard value >= kind.dustLimit else { throw VaultError.paymentTooSmall(minimum: kind.dustLimit) }

        guard let separators = Script.offsetsAfterCodeSeparators(vault.script), separators.count == vault.layout.positions else {
            throw VaultError.checkFailed("the script does not have one separator for each position")
        }

        self.vault = vault
        self.funding = funding
        self.destination = script
        self.fee = fee
        self.minimumFeeRate = options.minimumFeeRate
        self.outputValue = value
        self.scriptCodes = [vault.script] + separators.map { Array(vault.script[$0...]) }
        self.ranges = vault.layout.lengths.map { ShortSignature.range(length: $0) }

        guard options.minimumFeeRate.isFinite, options.minimumFeeRate >= 0 else {
            throw VaultError.checkFailed("minimum fee rate is not valid")
        }
        let rawMinimumFee = (options.minimumFeeRate * Double(largestVirtualSize)).rounded(.up)
        guard rawMinimumFee.isFinite, rawMinimumFee >= 0, rawMinimumFee < Double(UInt64.max) else {
            throw VaultError.feeExceedsAmount
        }
        let minimumFee = UInt64(rawMinimumFee)
        guard fee >= minimumFee else { throw VaultError.feeTooLow(minimum: minimumFee) }
    }

    /// What a checkpoint is tied to: the vault's script, the coin, the
    /// destination and the fee. All of it is public once the vault is spent.
    var requestFingerprint: Data {
        var bytes = Array("VaultKit checkpoint v1".utf8)
        bytes += Hash.sha256(vault.script)
        bytes += funding.outpoint.serialized + Wire.uint64(funding.amount)
        bytes += Wire.slice(destination) + Wire.uint64(fee)
        return Data(Hash.sha256(bytes))
    }

    // MARK: Nonces

    /// How many nonces there are: 2^31 sequence numbers of 2^29 locktimes each.
    static let nonceCount: UInt64 = (1 << 31) * UInt64(SpendTransaction.locktimeCount)

    static func sequence(index: UInt32) -> UInt32 {
        SpendTransaction.sequenceFlag | index
    }

    func transaction(sequenceIndex: UInt32, locktime: UInt32) -> SpendTransaction {
        SpendTransaction(outpoint: funding.outpoint, sequence: Self.sequence(index: sequenceIndex),
                         outputValue: outputValue, outputScript: destination, locktime: locktime)
    }

    /// The largest size a spend of this plan can have, in virtual bytes. Used
    /// for the fee check before the search; the spend found is this size or a
    /// byte or two of witness smaller.
    var largestVirtualSize: Int {
        let layout = vault.layout
        var witness = 1 + (1 + 73)                              // the item count; the ordinary signature
        for length in layout.lengths {
            witness += (1 + length) + (1 + 33) + (1 + 60) + (1 + 33) + (1 + 1)   // T, A, the opening, B, the index
        }
        witness += layout.pins * (1 + 32)                        // the tags
        witness += Wire.count(vault.script.count).count + vault.script.count
        let base = transaction(sequenceIndex: 0, locktime: 0).base.count
        let weight = 4 * base + 2 + witness
        return (weight + 3) / 4
    }

    // MARK: The reference: one nonce, from scratch

    /// The h + 1 signature digests of the transaction with this nonce, as numbers.
    func digests(sequenceIndex: UInt32, locktime: UInt32) -> [[UInt8]] {
        let transaction = transaction(sequenceIndex: sequenceIndex, locktime: locktime)
        return scriptCodes.map { Hash.sha256d(transaction.signaturePreimage(scriptCode: $0, amount: funding.amount)) }
    }

    /// An opening that passes a position.
    struct Fit: Equatable {
        /// Which entry of the pool.
        let entry: Int
        /// e of the paper: -1 when d is near s, +1 when d is near -s.
        let sign: Int
        /// t = |d + e s|, the second number of the short signature.
        let t: U256
    }

    /// The entry that passes a position whose digests are `before` (in front
    /// of the position's OP_CODESEPARATOR) and `after` it, if any.
    ///
    /// d = 2 (after - before) mod q. An entry with scalar s passes when
    /// |d - s| or |d + s|, taken between -(q-1)/2 and (q-1)/2, is a t whose
    /// short signature has exactly the position's length.
    func fit(position: Int, before: [UInt8], after: [UInt8]) -> Fit? {
        let z1 = Scalar.reduce(U256(bigEndian: before)!)
        let z0 = Scalar.reduce(U256(bigEndian: after)!)
        let difference = Scalar.subtract(z0, z1)
        let d = Scalar.add(difference, difference)
        let range = ranges[position]
        for (entry, s) in vault.scalars.enumerated() {
            let near = Scalar.magnitude(Scalar.subtract(d, s))
            if range.contains(near) { return Fit(entry: entry, sign: -1, t: near) }
            let far = Scalar.magnitude(Scalar.add(d, s))
            if range.contains(far) { return Fit(entry: entry, sign: 1, t: far) }
        }
        return nil
    }

    /// Why a nonce whose positions all have an opening is still not published.
    enum Rejection: Equatable {
        /// A position has no opening. The search kernel never reports such a nonce.
        case noOpening(position: Int)
        /// Two positions need the same entry.
        case entryNeededTwice
        /// A pin has nothing at its place, or takes an entry a later position needs.
        case pinsCannotBeMet
        /// The spend would leave a forger more than the fewest arrangements.
        case tooManyArrangements(Int)
        /// A key came out as the point at infinity. Chance about 2^-250.
        case noSuchKey
    }

    enum Outcome: Equatable {
        case spend(VaultSpend)
        case rejected(Rejection)
    }

    /// Decides one nonce from scratch, with no help from the search kernel:
    /// digests, openings, the pool rule, the count of arrangements, keys,
    /// witness and transaction, and then the check of the finished bytes.
    /// Throws only if a finished spend fails that check, which is a bug.
    func evaluate(sequenceIndex: UInt32, locktime: UInt32) throws -> Outcome {
        let layout = vault.layout
        let digests = digests(sequenceIndex: sequenceIndex, locktime: locktime)

        var fits: [Fit] = []
        for position in 0..<layout.positions {
            guard let fit = fit(position: position, before: digests[position], after: digests[position + 1]) else {
                return .rejected(.noOpening(position: position))
            }
            fits.append(fit)
        }
        let entries = fits.map(\.entry)
        guard Set(entries).count == entries.count else { return .rejected(.entryNeededTwice) }
        guard let picks = PoolRule.picks(layout: layout, entries: entries) else { return .rejected(.pinsCannotBeMet) }
        let arrangements = PoolRule.arrangements(layout: layout, opened: entries, tagged: picks.pinned)
        guard arrangements == layout.fewestArrangements else { return .rejected(.tooManyArrangements(arrangements)) }

        // The keys. A = (e s R - z1 G) / r is the key the opening (r, s)
        // verifies under at z1 when its point is taken to be e R, and
        // B = (-e s R - z0 G) / r the same at z0 with the point -e R.
        var groups: [[[UInt8]]] = []
        for (position, fit) in fits.enumerated() {
            let s = vault.scalars[fit.entry]
            let parity = fit.sign == 1 ? FixedPoint.yParity : 1 - FixedPoint.yParity
            guard let keyA = Curve.recover(r: FixedPoint.r, s: s, digest: digests[position], yParity: parity),
                  let keyB = Curve.recover(r: FixedPoint.r, s: s, digest: digests[position + 1], yParity: 1 - parity) else {
                return .rejected(.noSuchKey)
            }
            let short = SignatureEncoding.encode(r: FixedPoint.r, s: fit.t)
            var group: [[UInt8]] = []
            if position < layout.pins {
                group.append(Hash.sha256(vault.openings[picks.pinned[position]]))   // the pin's tag, below the group
            }
            group += [short, keyA, vault.openings[fit.entry], keyB, Script.number(picks.indexes[position])]
            groups.append(group)
        }

        guard let ordinary = Curve.sign(digest: digests[layout.positions], secretKey: vault.ordinarySecretKey) else {
            throw VaultError.checkFailed("the ordinary signature could not be made")
        }

        // Bottom of the stack first: the ordinary signature, then the groups
        // of the last position down to the first, then the script.
        var witness: [[UInt8]] = [SignatureEncoding.encode(r: ordinary.r, s: ordinary.s)]
        for group in groups.reversed() { witness += group }
        witness.append(vault.script)

        let transaction = transaction(sequenceIndex: sequenceIndex, locktime: locktime)
        let raw = transaction.serialized(witness: witness)

        let checked = try SpendCheck.check(raw: raw, plan: self)
        let ordinal = UInt64(sequenceIndex) * UInt64(SpendTransaction.locktimeCount) + UInt64(locktime - SpendTransaction.firstLocktime)
        return .spend(VaultSpend(
            rawTransaction: Data(raw), txid: checked.txid, virtualSize: checked.virtualSize, weight: checked.weight,
            fee: fee, amountPaid: outputValue, locktime: locktime, sequence: transaction.sequence,
            tries: ordinal + 1, arrangements: checked.arrangements))
    }

    // MARK: The search kernel's job

    /// The windows' centres in ascending order: each scalar s and q - s.
    var centres: [U256] {
        (vault.scalars + vault.scalars.map { Scalar.negate($0) }).sorted()
    }

    /// Fills in what the kernel needs to know about the vault.
    func fill(table: UnsafeMutablePointer<vk_table>) {
        let layout = vault.layout
        precondition(layout.positions <= Int(VK_MAX_POSITIONS) && 2 * layout.commitments <= Int(VK_MAX_WINDOWS))
        vk_wipe(table, MemoryLayout<vk_table>.size)
        table.pointee.positions = UInt32(layout.positions)
        table.pointee.windows = UInt32(2 * layout.commitments)

        let centres = centres
        withUnsafeMutablePointer(to: &table.pointee.centre) { pointer in
            pointer.withMemoryRebound(to: UInt64.self, capacity: 4 * Int(VK_MAX_WINDOWS)) { limbs in
                for (i, centre) in centres.enumerated() {
                    limbs[4 * i] = centre.l0; limbs[4 * i + 1] = centre.l1; limbs[4 * i + 2] = centre.l2; limbs[4 * i + 3] = centre.l3
                }
            }
        }
        withUnsafeMutablePointer(to: &table.pointee.range) { pointer in
            pointer.withMemoryRebound(to: UInt64.self, capacity: 8 * Int(VK_MAX_POSITIONS)) { limbs in
                for (i, range) in ranges.enumerated() {
                    let (low, high) = (range.lowerBound, range.upperBound)
                    limbs[8 * i] = low.l0; limbs[8 * i + 1] = low.l1; limbs[8 * i + 2] = low.l2; limbs[8 * i + 3] = low.l3
                    limbs[8 * i + 4] = high.l0; limbs[8 * i + 5] = high.l1; limbs[8 * i + 6] = high.l2; limbs[8 * i + 7] = high.l3
                }
            }
        }
        // The first position's filter: mark every slice of the number line,
        // by its top bits, that a window of the first position reaches into.
        let shift = UInt64(64 - VK_FILTER_BITS)
        let reach = ranges[0].upperBound
        withUnsafeMutablePointer(to: &table.pointee.filter) { pointer in
            pointer.withMemoryRebound(to: UInt8.self, capacity: Int(VK_FILTER_SIZE)) { filter in
                for centre in centres {
                    // The setup rule keeps every window inside 0 ..< q, so neither end wraps.
                    let low = (centre - reach).l3 >> shift
                    let high = (centre + reach).l3 >> shift
                    for slice in low...high { filter[Int(slice)] = 1 }
                }
            }
        }
    }

    /// The h + 1 digests of one sequence number, hashed up to the block that
    /// holds the locktime.
    func digestJobs(sequenceIndex: UInt32) -> [vk_digest] {
        let transaction = transaction(sequenceIndex: sequenceIndex, locktime: 0)
        return scriptCodes.map { scriptCode in
            let preimage = transaction.signaturePreimage(scriptCode: scriptCode, amount: funding.amount)
            let lockAt = preimage.count - 8
            let cut = (lockAt / 64) * 64

            var job = vk_digest()
            withUnsafeMutablePointer(to: &job.mid) { pointer in
                pointer.withMemoryRebound(to: UInt32.self, capacity: 8) { state in
                    vk_sha256_start(state)
                    vk_sha256_blocks(state, preimage, cut / 64)
                }
            }

            // The rest, padded as SHA-256 pads: a one bit, zeros, and the
            // whole length in bits as 64 bits, most significant byte first.
            var tail = Array(preimage[cut...])
            tail.append(0x80)
            while tail.count % 64 != 56 { tail.append(0) }
            let bits = UInt64(preimage.count) * 8
            for i in 0..<8 { tail.append(UInt8(truncatingIfNeeded: bits >> UInt64(56 - 8 * i))) }
            precondition(tail.count == 64 || tail.count == 128)

            withUnsafeMutablePointer(to: &job.tail) { pointer in
                pointer.withMemoryRebound(to: UInt32.self, capacity: 32) { words in
                    for i in 0..<32 { words[i] = 0 }
                    for i in 0..<(tail.count / 4) {
                        words[i] = UInt32(tail[4 * i]) << 24 | UInt32(tail[4 * i + 1]) << 16 | UInt32(tail[4 * i + 2]) << 8 | UInt32(tail[4 * i + 3])
                    }
                }
            }
            job.tail_blocks = UInt32(tail.count / 64)
            job.lock_offset = UInt32(lockAt - cut)
            return job
        }
    }
}
