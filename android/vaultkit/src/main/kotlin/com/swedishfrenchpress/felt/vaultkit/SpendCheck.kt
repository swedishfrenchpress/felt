package com.swedishfrenchpress.felt.vaultkit

/**
 * The last gate before a spend leaves VaultKit. It starts from the finished
 * bytes and the plan, and trusts nothing the builder worked out on the way.
 *
 * A spend that is refused here is never returned. That matters because a
 * broadcast that fails has still shown the vault's nine openings to whoever
 * received it.
 */
internal object SpendCheck {
    data class Passed(val txid: String, val weight: Int, val virtualSize: Int, val arrangements: Int)

    /**
     * What a spend's witness says about the pool: which entry each position
     * opens, the index it gives, and which entry each pin's tag belongs to.
     */
    data class Reading(
        val opened: List<Int>,
        val indexes: List<Int>,
        val tagged: List<Int>,
        val shortSignatureLengths: List<Int>,
    )

    fun check(raw: ByteArray, plan: SpendPlan): Passed {
        val vault = plan.vault
        val layout = vault.layout
        fun refuse(reason: String): Nothing = throw VaultError.CheckFailed(reason)

        // 1. The script, run on the witness, with the relay limits.
        ScriptModel.check(transaction = raw, fundingScript = vault.scriptPubKey, amount = plan.funding.amount)?.let {
            refuse(it.description)
        }

        // 2. It is the transaction that was asked for, and nothing else.
        val transaction = try {
            ParsedTransaction.parse(raw)
        } catch (e: ParsedTransaction.ParseError) {
            refuse("the transaction could not be read")
        }
        if (transaction.version != SpendTransaction.VERSION) refuse("the version is not 2")
        if (transaction.inputs.size != 1 || transaction.inputs[0].outPoint != plan.funding.outPoint) {
            refuse("it does not spend exactly the vault's coin")
        }
        if (transaction.inputs[0].sequence and SpendTransaction.SEQUENCE_FLAG == 0u) {
            refuse("the sequence number would set a relative time lock")
        }
        if (transaction.outputs.size != 1 || !transaction.outputs[0].script.contentEquals(plan.destination)) {
            refuse("it does not pay only the destination")
        }
        if (plan.fee >= plan.funding.amount || transaction.outputs[0].value != plan.funding.amount - plan.fee) {
            refuse("it does not pay the amount less the fee")
        }
        val lastLocktime = SpendTransaction.FIRST_LOCKTIME + (SpendTransaction.LOCKTIME_COUNT - 1u)
        if (transaction.locktime !in SpendTransaction.FIRST_LOCKTIME..lastLocktime) {
            refuse("the locktime is not one of the past times the search uses")
        }
        if (plan.fee < plan.options.minimumFee(transaction.virtualSize)) refuse("the fee is below the lowest rate accepted")

        // 3. The witness is the vault's script and has the layout's shape.
        val witness = transaction.inputs[0].witness
        if (witness.isEmpty() || !witness[witness.size - 1].contentEquals(vault.script)) refuse("the witness script is not the vault's")
        val reading = read(witness, layout, vault.commitments)
            ?: refuse("the witness does not have the lock's shape, or opens something that is not in the vault")
        if (reading.shortSignatureLengths != layout.lengths) refuse("a short signature does not have its exact length")

        // 4. The pool rule, and the rule on what may be published: the spend
        //    leaves a forger the fewest arrangements there can be.
        val picks = PoolRule.picks(layout, reading.opened)
        if (picks == null || picks.indexes != reading.indexes || picks.pinned != reading.tagged) {
            refuse("the indexes and tags do not follow the pool rule")
        }
        val arrangements = PoolRule.arrangements(layout, opened = reading.opened, tagged = reading.tagged)
        if (arrangements != layout.fewestArrangements) {
            refuse("the spend would leave $arrangements arrangements, more than ${layout.fewestArrangements}")
        }

        return Passed(transaction.txid, transaction.weight, transaction.virtualSize, arrangements)
    }

    /**
     * Walks a witness in the lock's layout. Bottom first: the ordinary
     * signature, then for the last position down to the first its tag (if
     * pinned), T, A, the opening, B and the index, then the script.
     */
    fun read(witness: List<ByteArray>, layout: LockLayout, commitments: List<ByteArray>): Reading? {
        if (witness.size != layout.witnessItemsBeforeScript + 1) return null

        fun entryOf(commitment: ByteArray): Int = commitments.indexOfFirst { it.contentEquals(commitment) }

        class Item(val opened: Int, val index: Int, val tagged: Int?, val length: Int)

        var at = 1
        val byPosition = ArrayList<Item>()
        for (position in layout.positions - 1 downTo 0) {
            var tagged: Int? = null
            if (position < layout.pins) {
                val entry = entryOf(Hash.ripemd160(witness[at]))
                if (entry < 0) return null
                tagged = entry
                at += 1
            }
            val short = witness[at]
            val opening = witness[at + 2]
            val indexItem = witness[at + 4]
            at += 5
            val entry = entryOf(Hash.hash160(opening))
            if (entry < 0) return null
            // An index is a script number from 0 to 127 in its shortest form: nothing, or one byte from 1 to 127.
            if (indexItem.size > 1) return null
            val index = if (indexItem.isEmpty()) 0 else indexItem.u(0)
            if (indexItem.size == 1 && (index == 0 || index >= 0x80)) return null
            byPosition.add(Item(entry, index, tagged, short.size))
        }
        val ordered = byPosition.reversed()
        return Reading(
            opened = ordered.map { it.opened },
            indexes = ordered.map { it.index },
            tagged = ordered.mapNotNull { it.tagged },
            shortSignatureLengths = ordered.map { it.length },
        )
    }
}
