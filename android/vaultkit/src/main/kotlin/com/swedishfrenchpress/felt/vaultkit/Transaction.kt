package com.swedishfrenchpress.felt.vaultkit

/** Little-endian numbers and Bitcoin's variable-length counts. */
internal object Wire {
    fun uint32(value: UInt): ByteArray = ByteArray(4) { (value shr (8 * it)).toByte() }

    fun uint64(value: ULong): ByteArray = ByteArray(8) { (value shr (8 * it)).toByte() }

    /** The same number with its most significant byte first, as the derivation writes its counters. */
    fun uint32BigEndian(value: UInt): ByteArray = uint32(value).reversedArray()

    fun count(value: Int): ByteArray {
        require(value >= 0)
        return when {
            value < 0xfd -> bytesOf(value)
            value <= 0xffff -> bytesOf(0xfd, value and 0xff, value ushr 8)
            else -> bytesOf(0xfe, uint32(value.toUInt()))
        }
    }

    /** Bytes with their length in front. */
    fun slice(bytes: ByteArray): ByteArray = count(bytes.size) + bytes
}

/**
 * The output a transaction input spends: the funding transaction's hash as
 * it is serialized (the reverse of the id explorers show), and the output's number.
 */
internal class OutPoint(hash: ByteArray, val index: UInt) {
    val hash: ByteArray = hash.copyOf()

    init {
        require(hash.size == 32)
    }

    val serialized: ByteArray get() = hash + Wire.uint32(index)

    override fun equals(other: Any?): Boolean = other is OutPoint && other.hash.contentEquals(hash) && other.index == index
    override fun hashCode(): Int = hash.contentHashCode() * 31 + index.hashCode()
}

/**
 * The transaction that spends a vault: one input, one output, version 2.
 * The search varies only `locktime` and `sequence`.
 */
internal class SpendTransaction(
    val outPoint: OutPoint,
    val sequence: UInt,
    val outputValue: ULong,
    val outputScript: ByteArray,
    val locktime: UInt,
) {
    val outputSerialized: ByteArray
        get() = Wire.uint64(outputValue) + Wire.slice(outputScript)

    /** The transaction without its witness: what its id is the hash of. */
    val base: ByteArray
        get() = bytesOf(
            Wire.uint32(VERSION), 0x01, outPoint.serialized, 0x00, Wire.uint32(sequence),
            0x01, outputSerialized, Wire.uint32(locktime),
        )

    fun serialized(witness: List<ByteArray>): ByteArray {
        val out = ByteWriter()
        out.bytes(Wire.uint32(VERSION)).byte(0x00).byte(0x01)
        out.byte(0x01).bytes(outPoint.serialized).byte(0x00).bytes(Wire.uint32(sequence))
        out.byte(0x01).bytes(outputSerialized)
        out.bytes(Wire.count(witness.size))
        for (item in witness) out.bytes(Wire.slice(item))
        out.bytes(Wire.uint32(locktime))
        return out.toByteArray()
    }

    /**
     * What a signature of this transaction's input signs (BIP 143), for
     * SIGHASH_ALL: the digest is the double SHA-256 of these bytes. Its last
     * eight bytes are the locktime and the hash type.
     */
    fun signaturePreimage(scriptCode: ByteArray, amount: ULong): ByteArray = bytesOf(
        Wire.uint32(VERSION),
        Hash.sha256d(outPoint.serialized),               // hashPrevouts
        Hash.sha256d(Wire.uint32(sequence)),             // hashSequence
        outPoint.serialized,
        Wire.slice(scriptCode),
        Wire.uint64(amount),
        Wire.uint32(sequence),
        Hash.sha256d(outputSerialized),                  // hashOutputs
        Wire.uint32(locktime),
        Wire.uint32(SignatureEncoding.HASH_TYPE_ALL.toUInt()),
    )

    companion object {
        const val VERSION: UInt = 2u

        /**
         * The first locktime the search uses. From 500,000,000 a locktime is a
         * Unix time; these are all in the past (1985 to 2002), so the
         * transaction is final at once.
         */
        const val FIRST_LOCKTIME: UInt = 500_000_000u

        /** How many locktimes are tried for each sequence number: 2^29. */
        const val LOCKTIME_COUNT: UInt = 536_870_912u

        /** Set in every sequence number: with bit 31 the number sets no relative time lock (BIP 68). */
        const val SEQUENCE_FLAG: UInt = 0x8000_0000u
    }
}

/**
 * Any transaction, read back from its bytes. The check of a finished spend
 * starts here, from the bytes that would be broadcast, not from the values
 * the builder had in hand.
 */
internal class ParsedTransaction private constructor(
    val version: UInt,
    val inputs: List<Input>,
    val outputs: List<Output>,
    val locktime: UInt,
    /** The serialization without witness data. */
    val base: ByteArray,
    val totalSize: Int,
) {
    class Input(val outPoint: OutPoint, val scriptSig: ByteArray, val sequence: UInt, val witness: List<ByteArray>)

    class Output(val value: ULong, val script: ByteArray)

    class ParseError(message: String) : Exception(message)

    val txid: String get() = Hash.sha256d(base).reversedArray().toHex()
    val weight: Int get() = base.size * 3 + totalSize
    val virtualSize: Int get() = (weight + 3) / 4

    /**
     * The BIP 143 digest a SIGHASH_ALL signature of one input signs. Written
     * for any number of inputs and outputs, apart from `SpendTransaction`'s.
     */
    fun signatureDigest(input: Int, scriptCode: ByteArray, amount: ULong): ByteArray {
        val prevouts = ByteWriter()
        val sequences = ByteWriter()
        for (each in inputs) {
            prevouts.bytes(each.outPoint.serialized)
            sequences.bytes(Wire.uint32(each.sequence))
        }
        val outs = ByteWriter()
        for (output in outputs) {
            outs.bytes(Wire.uint64(output.value)).bytes(Wire.slice(output.script))
        }
        val preimage = bytesOf(
            Wire.uint32(version),
            Hash.sha256d(prevouts.toByteArray()),
            Hash.sha256d(sequences.toByteArray()),
            inputs[input].outPoint.serialized,
            Wire.slice(scriptCode),
            Wire.uint64(amount),
            Wire.uint32(inputs[input].sequence),
            Hash.sha256d(outs.toByteArray()),
            Wire.uint32(locktime),
            Wire.uint32(SignatureEncoding.HASH_TYPE_ALL.toUInt()),
        )
        return Hash.sha256d(preimage)
    }

    companion object {
        /** Reads a transaction. Throws `ParseError` when the bytes are not exactly one transaction. */
        fun parse(raw: ByteArray): ParsedTransaction {
            var at = 0

            fun take(n: Int): ByteArray {
                if (n < 0 || n > raw.size - at) throw ParseError("the transaction ends early")
                val piece = raw.copyOfRange(at, at + n)
                at += n
                return piece
            }

            /** A little-endian number of n bytes. */
            fun number(n: Int): ULong {
                var value = 0uL
                for (byte in take(n).reversedArray()) value = (value shl 8) or (byte.toULong() and 0xffuL)
                return value
            }

            fun count(): Int {
                val first = number(1)
                val value = when (first) {
                    0xfduL -> number(2)
                    0xfeuL -> number(4)
                    0xffuL -> number(8)
                    else -> first
                }
                if (value > 4_000_000uL) throw ParseError("a count is too large")
                return value.toInt()
            }

            val versionBytes = take(4)
            val segwit = raw.size >= 6 && raw.u(4) == 0x00 && raw.u(5) == 0x01
            if (segwit) take(2)
            val bodyStart = at

            class Body(val outPoint: OutPoint, val scriptSig: ByteArray, val sequence: UInt)

            val bodies = ArrayList<Body>()
            repeat(count()) {
                val hash = take(32)
                val index = number(4).toUInt()
                val scriptSig = take(count())
                val sequence = number(4).toUInt()
                bodies.add(Body(OutPoint(hash, index), scriptSig, sequence))
            }
            val outputs = ArrayList<Output>()
            repeat(count()) {
                val value = number(8)
                outputs.add(Output(value, take(count())))
            }
            val bodyEnd = at
            val witnesses = ArrayList<List<ByteArray>>()
            for (body in bodies) {
                val items = ArrayList<ByteArray>()
                if (segwit) {
                    repeat(count()) { items.add(take(count())) }
                }
                witnesses.add(items)
            }
            val locktimeBytes = take(4)
            if (at != raw.size) throw ParseError("there are bytes left over after the transaction")

            fun littleEndian(bytes: ByteArray): UInt {
                var value = 0u
                for (byte in bytes.reversedArray()) value = (value shl 8) or (byte.toUInt() and 0xffu)
                return value
            }

            return ParsedTransaction(
                version = littleEndian(versionBytes),
                inputs = bodies.mapIndexed { i, body -> Input(body.outPoint, body.scriptSig, body.sequence, witnesses[i]) },
                outputs = outputs,
                locktime = littleEndian(locktimeBytes),
                base = versionBytes + raw.copyOfRange(bodyStart, bodyEnd) + locktimeBytes,
                totalSize = raw.size,
            )
        }
    }
}
