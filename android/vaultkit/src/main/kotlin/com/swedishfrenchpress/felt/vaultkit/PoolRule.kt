package com.swedishfrenchpress.felt.vaultkit

/**
 * How positions and pins take commitments out of the pool, and how many
 * orders of a spend's openings the script would accept.
 *
 * The pool is the list of commitments still in the script's hands, in stack
 * order: place 0 is the top. An entry is named by the place it starts at, 0
 * to N - 1, which is also its index in the vault's list of secrets.
 *
 * - Every position gives an index and takes the commitment at that place.
 * - The i-th pinned position (i from 1) then takes one more: the commitment
 *   that is now i - 1 places below the place it just emptied. That one has
 *   to be opened by its tag, SHA-256 of its opening, not by the opening.
 */
internal object PoolRule {
    data class Picks(
        /** For each position, the index its witness gives. */
        val indexes: List<Int>,
        /** For each pinned position, the entry its pin takes. */
        val pinned: List<Int>,
    )

    /**
     * The indexes and pins of a spend that opens `entries[p]` at position p,
     * or null when the pool rule cannot be met: an entry is needed twice, a
     * pin has nothing at its place, or a pin takes an entry a later position needs.
     */
    fun picks(layout: LockLayout, entries: List<Int>): Picks? {
        if (entries.size != layout.positions || entries.toSet().size != entries.size) return null
        val pool = (0 until layout.commitments).toMutableList()
        val indexes = ArrayList<Int>()
        val pinned = ArrayList<Int>()
        for ((position, entry) in entries.withIndex()) {
            val place = pool.indexOf(entry)
            if (place < 0) return null
            pool.removeAt(place)
            indexes.add(place)
            if (position < layout.pins) {
                val pinPlace = place + position
                if (pinPlace >= pool.size) return null
                pinned.add(pool.removeAt(pinPlace))
            }
        }
        return Picks(indexes, pinned)
    }

    /**
     * The number of orders in which the openings of a published spend could
     * be placed at the positions and still pass the script, for someone who
     * holds those openings and the spend's tags and nothing else.
     *
     * Such a forger needs all h openings at the h positions, so the only
     * tags it can show at pins are the spend's own. The positions without a
     * pin take the openings in any order: (h - c)! orders. That is
     * multiplied by the number of ways to choose and order c of the openings
     * for the pinned positions so that each pin lands on one of the spend's
     * tagged entries. The spend's own order is one such way, so the count is
     * at least (h - c)!; a spend is published only when it is exactly that.
     */
    fun arrangements(layout: LockLayout, opened: List<Int>, tagged: List<Int>): Int {
        require(opened.size == layout.positions && tagged.size == layout.pins)
        val tags = tagged.toSet()

        fun ways(position: Int, pool: List<Int>, left: List<Int>): Int {
            if (position == layout.pins) return 1
            var total = 0
            for ((i, entry) in left.withIndex()) {
                val place = pool.indexOf(entry)
                if (place < 0) continue
                val next = pool.toMutableList()
                next.removeAt(place)
                val pinPlace = place + position
                if (pinPlace >= next.size || next[pinPlace] !in tags) continue
                next.removeAt(pinPlace)
                val rest = left.toMutableList()
                rest.removeAt(i)
                total += ways(position + 1, next, rest)
            }
            return total
        }

        return layout.fewestArrangements * ways(0, (0 until layout.commitments).toList(), opened)
    }
}
