package com.swedishfrenchpress.felt.vaultkit

import java.math.BigInteger

/** The Script instructions the lock uses, by their byte. */
internal object Op {
    const val PUSH_DATA_1 = 0x4c
    const val PUSH_DATA_2 = 0x4d
    const val PUSH_DATA_4 = 0x4e
    const val ONE = 0x51        // OP_1; OP_n is 0x50 + n up to OP_16
    const val SIXTEEN = 0x60
    const val TWO_DROP = 0x6d
    const val OVER = 0x78
    const val PICK = 0x79
    const val ROLL = 0x7a
    const val SIZE = 0x82
    const val EQUAL_VERIFY = 0x88
    const val ADD = 0x93
    const val RIPEMD160 = 0xa6
    const val HASH160 = 0xa9
    const val CODE_SEPARATOR = 0xab
    const val CHECK_SIG = 0xac
    const val CHECK_SIG_VERIFY = 0xad
}

internal object Script {
    /**
     * A number as Script stores it: least significant byte first, no
     * unneeded bytes, the top bit of the last byte for the sign. Zero is empty.
     */
    fun number(value: Int): ByteArray {
        require(value >= 0) { "the lock only uses numbers from zero up" }
        val writer = ByteWriter()
        var rest = value
        var last = 0
        while (rest > 0) {
            last = rest and 0xff
            writer.byte(last)
            rest = rest ushr 8
        }
        if (last and 0x80 != 0) writer.byte(0)
        return writer.toByteArray()
    }

    /** The instruction that puts a number on the stack in the shortest way. */
    fun pushNumber(value: Int): ByteArray {
        if (value == 0) return byteArrayOf(0x00)
        if (value <= 16) return bytesOf(0x50 + value)
        return push(number(value))
    }

    /** The instruction that puts these bytes on the stack. */
    fun push(data: ByteArray): ByteArray = when {
        data.size <= 75 -> bytesOf(data.size, data)
        data.size <= 255 -> bytesOf(Op.PUSH_DATA_1, data.size, data)
        else -> {
            require(data.size <= 520) { "larger than Script allows on the stack" }
            bytesOf(Op.PUSH_DATA_2, data.size and 0xff, data.size ushr 8, data)
        }
    }

    /** One step of a script: where it starts, its instruction byte, and the data it pushes, if any. */
    class Step(
        val offset: Int,
        val opcode: Int,
        val data: ByteArray?,
        /** The offset of the next instruction. */
        val next: Int,
    )

    /** Reads the instruction at `offset`. Null when a push runs past the end. */
    fun step(script: ByteArray, offset: Int): Step? {
        if (offset < 0 || offset >= script.size) return null
        val opcode = script.u(offset)
        var at = offset + 1
        val length: Long
        when {
            opcode <= 0x4b -> length = opcode.toLong()
            opcode == Op.PUSH_DATA_1 -> {
                if (at + 1 > script.size) return null
                length = script.u(at).toLong(); at += 1
            }
            opcode == Op.PUSH_DATA_2 -> {
                if (at + 2 > script.size) return null
                length = (script.u(at) or (script.u(at + 1) shl 8)).toLong(); at += 2
            }
            opcode == Op.PUSH_DATA_4 -> {
                if (at + 4 > script.size) return null
                length = script.u(at).toLong() or (script.u(at + 1).toLong() shl 8) or
                    (script.u(at + 2).toLong() shl 16) or (script.u(at + 3).toLong() shl 24)
                at += 4
            }
            else -> return Step(offset, opcode, null, at)
        }
        if (at + length > script.size) return null
        val end = at + length.toInt()
        return Step(offset, opcode, script.copyOfRange(at, end), end)
    }

    /**
     * The offsets just past each OP_CODESEPARATOR, in order. A signature
     * checked after the k-th separator signs the script from offset k on.
     */
    fun offsetsAfterCodeSeparators(script: ByteArray): List<Int>? {
        val offsets = ArrayList<Int>()
        var at = 0
        while (at < script.size) {
            val step = step(script, at) ?: return null
            if (step.data == null && step.opcode == Op.CODE_SEPARATOR) offsets.add(step.next)
            at = step.next
        }
        return offsets
    }
}

/**
 * The shape of a lock: how many commitments, positions and pins, and the
 * exact length in bytes of the short signature T at each position.
 */
internal data class LockLayout(
    /** N: the commitments the script holds. */
    val commitments: Int,
    /** h: the positions a spend has to fill. */
    val positions: Int,
    /** c: how many of the first positions are pinned. */
    val pins: Int,
    /** D for each position. */
    val lengths: List<Int>,
) {
    init {
        require(lengths.size == positions && pins in 0..positions)
        require(commitments - positions - pins >= 0 && (commitments - positions - pins) % 2 == 0) {
            "the commitments left over are dropped two at a time"
        }
        require(lengths.all { it in ShortSignature.SMALLEST_LENGTH..ShortSignature.LARGEST_LENGTH })
    }

    /** The commitments left in the pool after a spend, which the script drops. */
    val leftOver: Int get() = commitments - positions - pins

    /**
     * What a spend's witness holds in front of the script: the ordinary
     * signature, five items for each position, and a tag for each pin.
     */
    val witnessItemsBeforeScript: Int get() = 5 * positions + pins + 1

    /** How many orders of a spend's openings the script accepts at the least: (h - c)!. */
    val fewestArrangements: Int
        get() {
            var product = 1
            for (i in 1..maxOf(1, positions - pins)) product *= i
            return product
        }
}

/** The short signature T = (r, t) of a position. */
internal object ShortSignature {
    /** 30 len 02 15 r(21 bytes) 02 len ... 01: 28 bytes around the bytes of t. */
    const val OVERHEAD = 28
    const val SMALLEST_LENGTH = OVERHEAD + 1
    const val LARGEST_LENGTH = OVERHEAD + 31

    /**
     * The values of t whose signature has exactly `length` bytes, both ends
     * included: t then takes exactly length - 28 bytes as a DER integer.
     */
    fun range(length: Int): ClosedRange<BigInteger> {
        val bytes = length - OVERHEAD
        require(bytes in 1..31)
        val high = powerOfTwo(8 * bytes - 1) - BigInteger.ONE
        val low = if (bytes == 1) BigInteger.ONE else powerOfTwo(8 * (bytes - 1) - 1)
        return low..high
    }

    /** L, the largest t that fits in `length` bytes. */
    fun limit(length: Int): BigInteger = range(length).endInclusive
}

/** Builds the witness script of a lock. */
internal object LockScript {
    /**
     * @param commitments the N commitments in pool order: the first is the one
     *   an index of 0 picks, so it is pushed last and ends up on top.
     * @param ordinaryKey the 33-byte key of the final OP_CHECKSIG.
     */
    fun build(layout: LockLayout, commitments: List<ByteArray>, ordinaryKey: ByteArray): ByteArray {
        require(commitments.size == layout.commitments && commitments.all { it.size == 20 })
        require(ordinaryKey.size == 33)
        val n = layout.commitments
        val c = layout.pins
        val script = ByteWriter()

        for (commitment in commitments.reversed()) {
            script.bytes(Script.push(commitment))
        }

        // The selections. A position fetches its index, takes the commitment
        // at that place out of the pool, and checks its opening against it.
        // The i-th pinned position then uses the index once more: it takes out
        // the commitment now i - 1 places below, which has to be opened by its tag.
        for (position in 1..layout.positions) {
            if (position <= c) {
                val i = position
                script.bytes(Script.pushNumber(n + 2 * i - 2)).byte(Op.PICK).byte(Op.ROLL)
                script.bytes(Script.pushNumber(n + 2 * i)).byte(Op.PICK).byte(Op.HASH160).byte(Op.EQUAL_VERIFY)
                script.bytes(Script.pushNumber(n + 2 * i - 3)).byte(Op.ROLL)
                if (i > 1) script.bytes(Script.pushNumber(i - 1)).byte(Op.ADD)
                script.byte(Op.ROLL)
                script.bytes(Script.pushNumber(n + 2 * i + 1)).byte(Op.ROLL).byte(Op.RIPEMD160).byte(Op.EQUAL_VERIFY)
            } else {
                script.bytes(Script.pushNumber(n + 3 * position - c - 3)).byte(Op.ROLL).byte(Op.ROLL)
                script.bytes(Script.pushNumber(n + 3 * position - c - 2)).byte(Op.PICK).byte(Op.HASH160).byte(Op.EQUAL_VERIFY)
            }
        }

        repeat(layout.leftOver / 2) { script.byte(Op.TWO_DROP) }

        // One block for each position: the opening under A, T under B, then,
        // past the separator and so at the next digest, the opening under B
        // and T under A. T has to have its exact length.
        for (length in layout.lengths) {
            script.byte(Op.OVER).bytes(Script.pushNumber(3)).byte(Op.PICK).byte(Op.CHECK_SIG_VERIFY)
            script.bytes(Script.pushNumber(3)).byte(Op.PICK).byte(Op.SIZE).bytes(Script.pushNumber(length)).byte(Op.EQUAL_VERIFY)
            script.byte(Op.OVER).byte(Op.CHECK_SIG_VERIFY).byte(Op.CODE_SEPARATOR).byte(Op.CHECK_SIG_VERIFY).byte(Op.CHECK_SIG_VERIFY)
        }

        script.bytes(Script.push(ordinaryKey)).byte(Op.CHECK_SIG)
        return script.toByteArray()
    }

    /** The scriptPubKey of a witness script's P2WSH output: OP_0 and the script's SHA-256. */
    fun scriptPubKey(witnessScript: ByteArray): ByteArray = bytesOf(0x00, 0x20, Hash.sha256(witnessScript))
}
