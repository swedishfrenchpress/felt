package com.swedishfrenchpress.felt.vaultkit

import java.math.BigInteger

/**
 * Everything about one spend that does not change during the search: the
 * vault, the coin, where it pays and the fee. It can build the transaction
 * for any nonce, say whether that transaction is a spend, and prepare the
 * search kernel's job.
 *
 * The nonce is the locktime first and then the input's sequence number, as
 * docs/p2wsh.md of the PQSB repository says. Nonces have an order: number n
 * is sequence index n / 2^29 and locktime 500,000,000 + n mod 2^29. The
 * search returns the first nonce in that order that is a spend, so the same
 * vault, coin, destination and fee always give the same transaction, on
 * Android and on iPhone.
 */
internal class SpendPlan(
    val vault: Vault,
    val funding: VaultFunding,
    destination: VaultDestination,
    val fee: ULong,
    val options: VaultSpendOptions,
) {
    /** The scriptPubKey the spend pays. */
    val destination: ByteArray
    val outputValue: ULong

    /**
     * The script each of the h + 1 digests signs: the whole script, then
     * what follows each OP_CODESEPARATOR.
     */
    val scriptCodes: List<ByteArray>

    /** For each position, the values of t whose T has the position's exact length. */
    val ranges: List<ClosedRange<BigInteger>>

    init {
        val script = when (destination) {
            is VaultDestination.Address -> Address.scriptPubKey(destination.address, vault.network)
            is VaultDestination.ScriptPubKey -> destination.script
        }
        val kind = OutputKind.of(script) ?: throw VaultError.DestinationNotStandard()
        if (script.contentEquals(vault.scriptPubKey)) throw VaultError.DestinationIsTheVault()
        if (fee >= funding.amount) throw VaultError.FeeExceedsAmount()
        val value = funding.amount - fee
        if (value < kind.dustLimit) throw VaultError.PaymentTooSmall(kind.dustLimit)

        val separators = Script.offsetsAfterCodeSeparators(vault.script)
        if (separators == null || separators.size != vault.layout.positions) {
            throw VaultError.CheckFailed("the script does not have one separator for each position")
        }

        this.destination = script
        this.outputValue = value
        this.scriptCodes = listOf(vault.script) + separators.map { vault.script.copyOfRange(it, vault.script.size) }
        this.ranges = vault.layout.lengths.map { ShortSignature.range(it) }

        val minimumFee = options.minimumFee(largestVirtualSize)
        if (fee < minimumFee) throw VaultError.FeeTooLow(minimumFee)
    }

    /**
     * What a checkpoint is tied to: the vault's script, the coin, the
     * destination and the fee. All of it is public once the vault is spent.
     */
    val requestFingerprint: ByteArray
        get() = Hash.sha256(
            bytesOf(
                "VaultKit checkpoint v1".toByteArray(Charsets.US_ASCII),
                Hash.sha256(vault.script),
                funding.outPoint.serialized, Wire.uint64(funding.amount),
                Wire.slice(destination), Wire.uint64(fee),
            ),
        )

    // Nonces

    fun transaction(sequenceIndex: UInt, locktime: UInt): SpendTransaction =
        SpendTransaction(funding.outPoint, sequence(sequenceIndex), outputValue, destination, locktime)

    /**
     * The largest size a spend of this plan can have, in virtual bytes. Used
     * for the fee check before the search; the spend found is this size or a
     * byte or two of witness smaller.
     */
    val largestVirtualSize: Int
        get() {
            val layout = vault.layout
            var witness = 1 + (1 + 73)                              // the item count; the ordinary signature
            for (length in layout.lengths) {
                witness += (1 + length) + (1 + 33) + (1 + 60) + (1 + 33) + (1 + 1)   // T, A, the opening, B, the index
            }
            witness += layout.pins * (1 + 32)                        // the tags
            witness += Wire.count(vault.script.size).size + vault.script.size
            val base = transaction(0u, 0u).base.size
            val weight = 4 * base + 2 + witness
            return (weight + 3) / 4
        }

    // The reference: one nonce, from scratch

    /** The h + 1 signature digests of the transaction with this nonce. */
    fun digests(sequenceIndex: UInt, locktime: UInt): List<ByteArray> {
        val transaction = transaction(sequenceIndex, locktime)
        return scriptCodes.map { Hash.sha256d(transaction.signaturePreimage(it, funding.amount)) }
    }

    /** An opening that passes a position. */
    data class Fit(
        /** Which entry of the pool. */
        val entry: Int,
        /** e of the paper: -1 when d is near s, +1 when d is near -s. */
        val sign: Int,
        /** t = |d + e s|, the second number of the short signature. */
        val t: BigInteger,
    )

    /**
     * The entry that passes a position whose digests are `before` (in front
     * of the position's OP_CODESEPARATOR) and `after` it, if any.
     *
     * d = 2 (after - before) mod q. An entry with scalar s passes when
     * |d - s| or |d + s|, taken between -(q-1)/2 and (q-1)/2, is a t whose
     * short signature has exactly the position's length.
     */
    fun fit(position: Int, before: ByteArray, after: ByteArray): Fit? {
        val z1 = Scalar.reduce(unsigned(before))
        val z0 = Scalar.reduce(unsigned(after))
        val difference = Scalar.subtract(z0, z1)
        val d = Scalar.add(difference, difference)
        val range = ranges[position]
        for ((entry, s) in vault.scalars.withIndex()) {
            val near = Scalar.magnitude(Scalar.subtract(d, s))
            if (near in range) return Fit(entry, -1, near)
            val far = Scalar.magnitude(Scalar.add(d, s))
            if (far in range) return Fit(entry, 1, far)
        }
        return null
    }

    /** Why a nonce whose positions all have an opening is still not published. */
    sealed class Rejection {
        /** A position has no opening. The search kernel never reports such a nonce. */
        data class NoOpening(val position: Int) : Rejection()

        /** Two positions need the same entry. */
        data object EntryNeededTwice : Rejection()

        /** A pin has nothing at its place, or takes an entry a later position needs. */
        data object PinsCannotBeMet : Rejection()

        /** The spend would leave a forger more than the fewest arrangements. */
        data class TooManyArrangements(val count: Int) : Rejection()

        /** A key came out as the point at infinity. Chance about 2^-250. */
        data object NoSuchKey : Rejection()
    }

    sealed class Outcome {
        class Spend(val spend: VaultSpend) : Outcome()
        class Rejected(val why: Rejection) : Outcome()
    }

    /**
     * Decides one nonce from scratch, with no help from the search kernel:
     * digests, openings, the pool rule, the count of arrangements, keys,
     * witness and transaction, and then the check of the finished bytes.
     * Throws only if a finished spend fails that check, which is a bug.
     */
    fun evaluate(sequenceIndex: UInt, locktime: UInt): Outcome {
        require(sequenceIndex < SEQUENCE_COUNT)
        require(locktime >= SpendTransaction.FIRST_LOCKTIME && locktime - SpendTransaction.FIRST_LOCKTIME < SpendTransaction.LOCKTIME_COUNT)
        val layout = vault.layout
        val digests = digests(sequenceIndex, locktime)

        val fits = ArrayList<Fit>()
        for (position in 0 until layout.positions) {
            val fit = fit(position, before = digests[position], after = digests[position + 1])
                ?: return Outcome.Rejected(Rejection.NoOpening(position))
            fits.add(fit)
        }
        val entries = fits.map { it.entry }
        if (entries.toSet().size != entries.size) return Outcome.Rejected(Rejection.EntryNeededTwice)
        val picks = PoolRule.picks(layout, entries) ?: return Outcome.Rejected(Rejection.PinsCannotBeMet)
        val arrangements = PoolRule.arrangements(layout, opened = entries, tagged = picks.pinned)
        if (arrangements != layout.fewestArrangements) return Outcome.Rejected(Rejection.TooManyArrangements(arrangements))

        // The keys. A = (e s R - z1 G) / r is the key the opening (r, s)
        // verifies under at z1 when its point is taken to be e R, and
        // B = (-e s R - z0 G) / r the same at z0 with the point -e R.
        val groups = ArrayList<List<ByteArray>>()
        for ((position, fit) in fits.withIndex()) {
            val s = vault.scalars[fit.entry]
            val parity = if (fit.sign == 1) FixedPoint.yParity else 1 - FixedPoint.yParity
            val keyA = Curve.recover(FixedPoint.r, s, digests[position], parity)
            val keyB = Curve.recover(FixedPoint.r, s, digests[position + 1], 1 - parity)
            if (keyA == null || keyB == null) return Outcome.Rejected(Rejection.NoSuchKey)
            val short = SignatureEncoding.encode(FixedPoint.r, fit.t)
            val group = ArrayList<ByteArray>()
            if (position < layout.pins) {
                group.add(Hash.sha256(vault.openings[picks.pinned[position]]))   // the pin's tag, below the group
            }
            group.addAll(listOf(short, keyA, vault.openings[fit.entry], keyB, Script.number(picks.indexes[position])))
            groups.add(group)
        }

        val ordinary = Curve.sign(digests[layout.positions], vault.ordinarySecretKey)
            ?: throw VaultError.CheckFailed("the ordinary signature could not be made")

        // Bottom of the stack first: the ordinary signature, then the groups
        // of the last position down to the first, then the script.
        val witness = ArrayList<ByteArray>()
        witness.add(SignatureEncoding.encode(ordinary.first, ordinary.second))
        for (group in groups.reversed()) witness.addAll(group)
        witness.add(vault.script)

        val transaction = transaction(sequenceIndex, locktime)
        val raw = transaction.serialized(witness)

        val checked = SpendCheck.check(raw, this)
        val ordinal = sequenceIndex.toULong() * SpendTransaction.LOCKTIME_COUNT.toULong() +
            (locktime - SpendTransaction.FIRST_LOCKTIME).toULong()
        return Outcome.Spend(
            VaultSpend(
                rawTransaction = raw, txid = checked.txid, virtualSize = checked.virtualSize, weight = checked.weight,
                fee = fee, amountPaid = outputValue, locktime = locktime, sequence = transaction.sequence,
                tries = ordinal + 1uL, arrangements = checked.arrangements,
            ),
        )
    }

    // The search kernel's job

    /** The windows' centres in ascending order: each scalar s and q - s. */
    val centres: List<BigInteger>
        get() = (vault.scalars + vault.scalars.map { Scalar.negate(it) }).sorted()

    /** What the kernel needs to know about the vault. It holds every secret scalar: wipe it after use. */
    fun kernelTable(): KernelTable {
        val layout = vault.layout
        val centres = centres
        val limbs = LongArray(4 * centres.size)
        for ((i, centre) in centres.withIndex()) KernelTable.putLimbs(centre, limbs, 4 * i)

        val low = LongArray(4 * layout.positions)
        val high = LongArray(4 * layout.positions)
        for ((i, range) in ranges.withIndex()) {
            KernelTable.putLimbs(range.start, low, 4 * i)
            KernelTable.putLimbs(range.endInclusive, high, 4 * i)
        }

        // The first position's filter: mark every slice of the number line,
        // by its top bits, that a window of the first position reaches into.
        val filter = ByteArray(KernelTable.FILTER_SIZE)
        val shift = 256 - KernelTable.FILTER_BITS
        val reach = ranges[0].endInclusive
        for (centre in centres) {
            // The setup rule keeps every window inside 0 until q, so neither end wraps.
            val first = (centre - reach).shiftRight(shift).intValueExact()
            val last = (centre + reach).shiftRight(shift).intValueExact()
            check(first >= 0 && last < KernelTable.FILTER_SIZE)
            for (slice in first..last) filter[slice] = 1
        }
        return KernelTable(layout.positions, centres.size, limbs, low, high, filter)
    }

    /**
     * The h + 1 digests of one sequence number, hashed up to the block that
     * holds the locktime.
     */
    fun digestJobs(sequenceIndex: UInt): Array<DigestJob> {
        val transaction = transaction(sequenceIndex, 0u)
        return Array(scriptCodes.size) { index ->
            val preimage = transaction.signaturePreimage(scriptCodes[index], funding.amount)
            val lockAt = preimage.size - 8
            val cut = (lockAt / 64) * 64

            val mid = Sha256Core.initial.copyOf()
            Sha256Core.blocks(mid, preimage, cut / 64)

            // The rest, padded as SHA-256 pads: a one bit, zeros, and the
            // whole length in bits as 64 bits, most significant byte first.
            val rest = preimage.size - cut
            var paddedSize = rest + 1
            while (paddedSize % 64 != 56) paddedSize++
            paddedSize += 8
            check(paddedSize == 64 || paddedSize == 128)
            val tail = ByteArray(paddedSize)
            System.arraycopy(preimage, cut, tail, 0, rest)
            tail[rest] = 0x80.toByte()
            val bits = preimage.size.toLong() * 8
            for (i in 0 until 8) tail[paddedSize - 8 + i] = (bits ushr (56 - 8 * i)).toByte()

            val words = IntArray(32)
            for (i in 0 until paddedSize / 4) {
                words[i] = (tail.u(4 * i) shl 24) or (tail.u(4 * i + 1) shl 16) or (tail.u(4 * i + 2) shl 8) or tail.u(4 * i + 3)
            }
            DigestJob(mid, words, paddedSize / 64, lockAt - cut)
        }
    }

    companion object {
        /** How many sequence numbers the search uses: 2^31. */
        const val SEQUENCE_COUNT: UInt = 0x8000_0000u

        /** How many nonces there are: 2^31 sequence numbers of 2^29 locktimes each. */
        val NONCE_COUNT: ULong = SEQUENCE_COUNT.toULong() * SpendTransaction.LOCKTIME_COUNT.toULong()

        fun sequence(index: UInt): UInt = SpendTransaction.SEQUENCE_FLAG or index
    }
}
