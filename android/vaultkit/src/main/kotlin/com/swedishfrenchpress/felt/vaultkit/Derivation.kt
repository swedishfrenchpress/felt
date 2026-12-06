package com.swedishfrenchpress.felt.vaultkit

import java.math.BigInteger

/**
 * How a vault's secrets come from 32 bytes of entropy. Version 1.
 *
 * The same entropy, level and network give the same vault forever, and the
 * same vault as the iPhone engine gives: this derivation must never change.
 * A different scheme gets a new version and a new domain string, and this
 * one stays. `DerivationTest` pins it with the iPhone engine's vectors.
 *
 *     PRK          = HKDF-Extract(salt = "felt VaultKit v1", key = entropy)        (SHA-256)
 *     block(l,i,n) = HKDF-Expand(PRK, info, 32 bytes)
 *     info         = "felt VaultKit v1" || 00 || network || level || l || 00 || i || n
 *
 * with network one byte (0 bitcoin, 1 signet, 2 regtest), level one byte
 * (64, 72, 80), l an ASCII label, and i and n 32-bit big-endian numbers.
 * The level and the network are part of every block, so vaults of two levels
 * or two networks made from the same entropy share no secret.
 *
 * A uniform number below a bound is the first block(l, i, n), n = 0, 1, 2 ...,
 * that is below the bound once cut to the bound's number of bits.
 */
internal object Derivation {
    const val DOMAIN = "felt VaultKit v1"

    class Secrets(
        /** The N secret scalars, in the order of the vault's pool: the first is at place 0. */
        val scalars: List<BigInteger>,
        /** The secret key of the ordinary signature, 32 bytes. */
        val ordinaryKey: ByteArray,
    )

    /**
     * The numbers that lay the scalars out so that every window stays apart from every other.
     *
     * Cuts L < s <= (q - 1) / 2 - L - 1 into N cells of equal width.
     *
     * A scalar sits at least a margin away from both ends of its cell,
     * so two scalars of different cells are more than 2L apart. Every
     * scalar is above L and every sum of two is below q - 2L, so the
     * windows around +s and -s of all scalars are pairwise apart, also
     * across zero and across q / 2.
     */
    class Cells(layout: LockLayout) {
        /** L: the largest distance any position accepts. */
        val limit: BigInteger = ShortSignature.limit(layout.lengths.max())

        /** The margin kept at both ends of a cell: L + 1. */
        val margin: BigInteger = limit + BigInteger.ONE

        /** The lowest value of the lowest cell: L + 1. */
        val low: BigInteger = limit + BigInteger.ONE

        /** The width of a cell. */
        val width: BigInteger

        /** How many values a scalar has to itself inside its cell: width - 2 margin. */
        val room: BigInteger

        init {
            val high = Scalar.half - limit - BigInteger.ONE
            val span = high - low + BigInteger.ONE
            width = span / BigInteger.valueOf(layout.commitments.toLong())
            room = width - margin - margin
            check(room.bitLength() > 200) { "every scalar needs more than 2^200 values of its own" }
        }

        /** The lowest value a scalar of this cell may take. */
        fun floor(cell: Int): BigInteger = low + width * BigInteger.valueOf(cell.toLong()) + margin
    }

    fun derive(entropy: ByteArray, layout: LockLayout, level: VaultLevel, network: VaultNetwork): Secrets {
        require(entropy.size == 32)
        val domain = DOMAIN.toByteArray(Charsets.US_ASCII)
        val key = Hash.hkdfExtract(salt = domain, inputKeyMaterial = entropy)

        fun block(label: String, index: Int, attempt: Int): BigInteger {
            val info = bytesOf(
                domain, 0x00, network.derivationByte, level.bits,
                label.toByteArray(Charsets.US_ASCII), 0x00,
                Wire.uint32BigEndian(index.toUInt()),
                Wire.uint32BigEndian(attempt.toUInt()),
            )
            return unsigned(Hash.hkdfExpand(key, info, 32))
        }

        /** A uniform number in 0 until bound, by rejection: no value is favoured. */
        fun uniform(bound: BigInteger, label: String, index: Int): BigInteger {
            require(bound.signum() > 0)
            val bits = (bound - BigInteger.ONE).bitLength()
            val mask = BigInteger.ONE.shiftLeft(bits) - BigInteger.ONE
            var attempt = 0
            while (true) {
                val candidate = block(label, index, attempt).and(mask)
                if (candidate < bound) return candidate
                attempt += 1
            }
        }

        // The secret order: a uniform shuffle (Fisher-Yates) of the cells.
        val count = layout.commitments
        val cellOf = IntArray(count) { it }
        for (i in count - 1 downTo 1) {
            val j = uniform(BigInteger.valueOf((i + 1).toLong()), "order", i).intValueExact()
            val held = cellOf[i]
            cellOf[i] = cellOf[j]
            cellOf[j] = held
        }

        // Each scalar, uniform in the room of its cell.
        val cells = Cells(layout)
        val scalars = (0 until count).map { k ->
            cells.floor(cellOf[k]) + uniform(cells.room, "scalar", k)
        }

        // The ordinary key: the first block that is a valid secret key.
        var attempt = 0
        var ordinary = block("key", 0, attempt)
        while (ordinary.signum() == 0 || ordinary >= Scalar.order) {
            attempt += 1
            ordinary = block("key", 0, attempt)
        }

        return Secrets(scalars, ordinary.toBytes32())
    }

    /**
     * The rule every vault must keep, tested on every vault made or loaded:
     * each scalar s is above L and below q / 2 - L, and any two are more than
     * 2L apart. Then each of the 2N windows of half-width L around +s and -s
     * is apart from every other, and a position can have at most one opening.
     */
    fun keepsSetupRule(scalars: List<BigInteger>, layout: LockLayout): Boolean {
        if (scalars.size != layout.commitments || scalars.isEmpty()) return false
        if (scalars.any { it.signum() < 0 || it.bitLength() > 256 }) return false
        val limit = ShortSignature.limit(layout.lengths.max())
        val twice = limit + limit
        val sorted = scalars.sorted()
        if (!(sorted.first() > limit && sorted.last() < Scalar.half - limit)) return false
        for (i in 1 until sorted.size) {
            if (sorted[i] - sorted[i - 1] <= twice) return false
        }
        return true
    }
}
