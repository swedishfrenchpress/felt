package com.swedishfrenchpress.felt.vaultkit

import kotlin.math.abs

/**
 * A model of what Bitcoin does with a vault's spend: it runs the witness
 * script, instruction by instruction, on the witness of a transaction read
 * back from its bytes, with real hashes and real ECDSA verification, and it
 * applies the limits under which nodes relay a P2WSH spend.
 *
 * It knows only the instructions the lock is made of. Anything else is
 * refused, so it can say "no" to a transaction Bitcoin would accept, but it
 * is written to never say "yes" to one Bitcoin or a relaying node refuses.
 * It is stricter than consensus where relay is stricter: low s, compressed
 * keys, minimal numbers and pushes, only SIGHASH_ALL.
 */
internal object ScriptModel {
    /** Why a spend was refused, and at which byte of the script. */
    data class Refusal(val reason: String, val offset: Int?) {
        val description: String
            get() = if (offset != null) "$reason at byte $offset of the script" else reason
    }

    private class Refused(val refusal: Refusal) : Exception(refusal.description)

    private fun refuse(reason: String, offset: Int? = null): Nothing = throw Refused(Refusal(reason, offset))

    // Consensus limits.
    const val MAX_SCRIPT_SIZE = 10_000
    const val MAX_STACK_ITEM_SIZE = 520
    const val MAX_COUNTED_OPERATIONS = 201
    const val MAX_STACK_DEPTH = 1_000

    // Relay limits for a P2WSH spend (Bitcoin Core's policy).
    const val MAX_RELAYED_SCRIPT_SIZE = 3_600
    const val MAX_RELAYED_WITNESS_ITEMS = 100
    const val MAX_RELAYED_WITNESS_ITEM_SIZE = 80
    const val MAX_RELAYED_WEIGHT = 400_000

    /**
     * Checks input `input` of a raw transaction against the output it spends.
     * Returns null when the model accepts it, and why not otherwise.
     *
     * @param fundingScript the scriptPubKey of the output being spent.
     * @param amount that output's amount, which SegWit signatures commit to.
     * @param signaturesAlwaysPass for tests of the selection logic only: every
     *   signature check passes without looking at its arguments.
     */
    fun check(
        transaction: ByteArray,
        input: Int = 0,
        fundingScript: ByteArray,
        amount: ULong,
        signaturesAlwaysPass: Boolean = false,
    ): Refusal? =
        try {
            run(transaction, input, fundingScript, amount, signaturesAlwaysPass)
            null
        } catch (refused: Refused) {
            refused.refusal
        } catch (e: ParsedTransaction.ParseError) {
            Refusal("the transaction could not be read", null)
        }

    private fun run(raw: ByteArray, index: Int, fundingScript: ByteArray, amount: ULong, signaturesAlwaysPass: Boolean) {
        val transaction = ParsedTransaction.parse(raw)
        if (transaction.weight > MAX_RELAYED_WEIGHT) refuse("the transaction is too heavy to relay")
        if (transaction.version != 1u && transaction.version != 2u) refuse("the transaction version is not relayed")
        if (index !in transaction.inputs.indices) refuse("there is no such input")
        val input = transaction.inputs[index]

        if (!(fundingScript.size == 34 && fundingScript.u(0) == 0x00 && fundingScript.u(1) == 0x20)) {
            refuse("the output spent is not a P2WSH output")
        }
        if (input.scriptSig.isNotEmpty()) refuse("a P2WSH input must have an empty scriptSig")
        val script = input.witness.lastOrNull() ?: refuse("the witness is empty")
        if (!Hash.sha256(script).contentEquals(fundingScript.copyOfRange(2, 34))) {
            refuse("the witness script does not hash to the output's program")
        }
        if (script.size > MAX_RELAYED_SCRIPT_SIZE || script.size > MAX_SCRIPT_SIZE) refuse("the witness script is too large to relay")
        val stack = ArrayList<ByteArray>(input.witness.subList(0, input.witness.size - 1))
        if (stack.size > MAX_RELAYED_WITNESS_ITEMS) refuse("too many witness items to relay")
        if (stack.any { it.size > MAX_RELAYED_WITNESS_ITEM_SIZE }) refuse("a witness item is too large to relay")

        var codeStart = 0       // signatures sign the script from the last OP_CODESEPARATOR on
        var counted = 0
        var at = 0

        fun pop(offset: Int): ByteArray {
            if (stack.isEmpty()) refuse("the stack is empty", offset)
            return stack.removeAt(stack.size - 1)
        }

        while (at < script.size) {
            val step = Script.step(script, at) ?: refuse("a push runs past the end of the script", at)
            val offset = step.offset
            at = step.next

            val data = step.data
            if (data != null) {
                if (data.size > MAX_STACK_ITEM_SIZE) refuse("a push is too large", offset)
                val shortest = Script.push(data).contentEquals(script.copyOfRange(offset, step.next)) &&
                    !(data.size == 1 && data.u(0) in 1..16) && !(data.size == 1 && data.u(0) == 0x81)
                if (!shortest) refuse("a push is not in its shortest form", offset)
                stack.add(data)
            } else {
                val opcode = step.opcode
                if (opcode > Op.SIXTEEN) {
                    counted += 1
                    if (counted > MAX_COUNTED_OPERATIONS) refuse("more than 201 operations", offset)
                }
                when (opcode) {
                    in Op.ONE..Op.SIXTEEN -> stack.add(byteArrayOf((opcode - 0x50).toByte()))

                    Op.PICK, Op.ROLL -> {
                        val depth = number(pop(offset), offset)
                        if (depth < 0 || depth >= stack.size) refuse("a depth reaches past the stack", offset)
                        val position = stack.size - 1 - depth.toInt()
                        if (opcode == Op.PICK) stack.add(stack[position]) else stack.add(stack.removeAt(position))
                    }

                    Op.ADD -> {
                        val b = number(pop(offset), offset)
                        val a = number(pop(offset), offset)
                        stack.add(encode(a + b))
                    }

                    Op.HASH160 -> stack.add(Hash.hash160(pop(offset)))

                    Op.RIPEMD160 -> stack.add(Hash.ripemd160(pop(offset)))

                    Op.EQUAL_VERIFY -> {
                        val b = pop(offset)
                        val a = pop(offset)
                        if (!a.contentEquals(b)) refuse("OP_EQUALVERIFY: the two items differ", offset)
                    }

                    Op.TWO_DROP -> {
                        pop(offset)
                        pop(offset)
                    }

                    Op.OVER -> {
                        if (stack.size < 2) refuse("the stack is too short", offset)
                        stack.add(stack[stack.size - 2])
                    }

                    Op.SIZE -> {
                        if (stack.isEmpty()) refuse("the stack is empty", offset)
                        stack.add(encode(stack[stack.size - 1].size.toLong()))
                    }

                    Op.CODE_SEPARATOR -> codeStart = step.next

                    Op.CHECK_SIG, Op.CHECK_SIG_VERIFY -> {
                        val key = pop(offset)
                        val signature = pop(offset)
                        val name = if (opcode == Op.CHECK_SIG) "OP_CHECKSIG" else "OP_CHECKSIGVERIFY"
                        if (!signaturesAlwaysPass) {
                            if (!Curve.isValidCompressedKey(key)) refuse("$name: the key is not a compressed public key", offset)
                            val parsed = SignatureEncoding.parse(signature)
                                ?: refuse("$name: the signature is not strictly encoded", offset)
                            if (parsed.hashType != SignatureEncoding.HASH_TYPE_ALL) refuse("$name: the signature is not SIGHASH_ALL", offset)
                            if (parsed.s > Scalar.half) refuse("$name: the signature has a high s", offset)
                            val digest = transaction.signatureDigest(index, script.copyOfRange(codeStart, script.size), amount)
                            if (!Curve.verify(parsed.r, parsed.s, digest, key)) refuse("$name: the signature does not verify", offset)
                        }
                        if (opcode == Op.CHECK_SIG) stack.add(byteArrayOf(1))
                    }

                    else -> refuse("instruction 0x${byteArrayOf(opcode.toByte()).toHex()} is not part of the lock", offset)
                }
            }
            if (stack.size > MAX_STACK_DEPTH) refuse("the stack is too deep", offset)
            if (stack.any { it.size > MAX_STACK_ITEM_SIZE }) refuse("a stack item is too large", offset)
        }

        if (stack.size != 1) refuse("the script leaves ${stack.size} items on the stack, not one")
        if (!isTrue(stack[0])) refuse("the script ends with false")
    }

    /** A stack item read as a number: at most four bytes, shortest form. */
    private fun number(bytes: ByteArray, offset: Int): Long {
        if (bytes.size > 4) refuse("a number is longer than four bytes", offset)
        if (bytes.isEmpty()) return 0
        val last = bytes.u(bytes.size - 1)
        if (last and 0x7f == 0 && (bytes.size == 1 || bytes.u(bytes.size - 2) and 0x80 == 0)) {
            refuse("a number is not in its shortest form", offset)
        }
        var value = 0L
        for (i in bytes.indices) value = value or (bytes.u(i).toLong() shl (8 * i))
        if (last and 0x80 != 0) {
            value = value and (0x80L shl (8 * (bytes.size - 1))).inv()
            value = -value
        }
        return value
    }

    private fun encode(value: Long): ByteArray {
        if (value == 0L) return ByteArray(0)
        val bytes = ArrayList<Int>()
        var rest = abs(value)
        while (rest > 0) {
            bytes.add((rest and 0xff).toInt())
            rest = rest ushr 8
        }
        if (bytes[bytes.size - 1] and 0x80 != 0) {
            bytes.add(if (value < 0) 0x80 else 0x00)
        } else if (value < 0) {
            bytes[bytes.size - 1] = bytes[bytes.size - 1] or 0x80
        }
        return ByteArray(bytes.size) { bytes[it].toByte() }
    }

    private fun isTrue(item: ByteArray): Boolean {
        for (i in item.indices) {
            if (item.u(i) != 0) return !(i == item.size - 1 && item.u(i) == 0x80)
        }
        return false
    }
}
