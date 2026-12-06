package com.swedishfrenchpress.felt.vaultkit

/**
 * Bitcoin addresses: SegWit ones (BIP 173 and BIP 350) to make and to read,
 * and the older base58 ones to read, so a vault can pay any wallet.
 */
internal object Address {
    private const val BECH32_CHARACTERS = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"
    private const val BASE58_CHARACTERS = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
    private const val BECH32_CONSTANT = 1
    private const val BECH32M_CONSTANT = 0x2bc830a3

    class Segwit(val prefix: String, val version: Int, val program: ByteArray)
    class Base58(val version: Int, val hash: ByteArray)

    // SegWit addresses. Values here are small numbers (five bits or eight), kept in IntArrays.

    private fun polymod(values: IntArray): Int {
        val generators = intArrayOf(0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3)
        var checksum = 1
        for (value in values) {
            val top = checksum ushr 25
            checksum = ((checksum and 0x1ffffff) shl 5) xor value
            for (i in 0 until 5) {
                if ((top ushr i) and 1 == 1) checksum = checksum xor generators[i]
            }
        }
        return checksum
    }

    private fun expand(prefix: String): IntArray {
        val characters = prefix.map { it.code }
        return (characters.map { it ushr 5 } + listOf(0) + characters.map { it and 31 }).toIntArray()
    }

    /** Regroups bits, for example 8-bit bytes into 5-bit values. */
    private fun regroup(data: IntArray, from: Int, to: Int, pad: Boolean): IntArray? {
        var accumulator = 0
        var bits = 0
        val out = ArrayList<Int>()
        val maximum = (1 shl to) - 1
        for (value in data) {
            if (value < 0 || value ushr from != 0) return null
            // Only the lowest bits matter from here on; dropping the rest keeps the number small.
            accumulator = ((accumulator shl from) or value) and 0xffff
            bits += from
            while (bits >= to) {
                bits -= to
                out.add((accumulator ushr bits) and maximum)
            }
        }
        if (pad) {
            if (bits > 0) out.add((accumulator shl (to - bits)) and maximum)
        } else if (bits >= from || (accumulator shl (to - bits)) and maximum != 0) {
            return null
        }
        return out.toIntArray()
    }

    /** The address of a witness program: bech32 for version 0, bech32m from version 1. */
    fun segwit(prefix: String, version: Int, program: ByteArray): String {
        require(version in 0..16)
        val programValues = IntArray(program.size) { program.u(it) }
        val data = intArrayOf(version) + regroup(programValues, from = 8, to = 5, pad = true)!!
        val constant = if (version == 0) BECH32_CONSTANT else BECH32M_CONSTANT
        val mod = polymod(expand(prefix) + data + IntArray(6)) xor constant
        val checksum = IntArray(6) { (mod ushr (5 * (5 - it))) and 31 }
        val text = (data + checksum).map { BECH32_CHARACTERS[it] }.joinToString("")
        return prefix + "1" + text
    }

    /**
     * Reads a SegWit address. Null when it is not one, or its checksum, case,
     * length or version rules do not hold.
     */
    fun decodeSegwit(address: String): Segwit? {
        if (address.length > 90 || !address.all { it.code in 33..126 }) return null
        val hasLower = address.any { it in 'a'..'z' }
        val hasUpper = address.any { it in 'A'..'Z' }
        if (hasLower && hasUpper) return null
        val lower = address.map { if (it in 'A'..'Z') it + 32 else it }.joinToString("")
        val separator = lower.lastIndexOf('1')
        if (separator < 1 || separator + 7 > lower.length) return null
        val prefix = lower.substring(0, separator)
        val data = IntArray(lower.length - separator - 1)
        for (i in data.indices) {
            val index = BECH32_CHARACTERS.indexOf(lower[separator + 1 + i])
            if (index < 0) return null
            data[i] = index
        }
        val checksum = polymod(expand(prefix) + data)
        val payload = data.copyOfRange(0, data.size - 6)
        if (payload.isEmpty()) return null
        val version = payload[0]
        if (version > 16) return null
        if (checksum != (if (version == 0) BECH32_CONSTANT else BECH32M_CONSTANT)) return null
        val program = regroup(payload.copyOfRange(1, payload.size), from = 5, to = 8, pad = false) ?: return null
        if (program.size !in 2..40) return null
        if (version == 0 && program.size != 20 && program.size != 32) return null
        return Segwit(prefix, version, ByteArray(program.size) { program[it].toByte() })
    }

    // Base58 addresses

    /** Reads a base58 address with its checksum: the version byte and the 20-byte hash. */
    fun decodeBase58(address: String): Base58? {
        if (address.isEmpty() || address.length > 50) return null
        val number = ArrayList<Int>()   // big-endian bytes of the value so far
        for (character in address) {
            val digit = BASE58_CHARACTERS.indexOf(character)
            if (digit < 0) return null
            var carry = digit
            for (i in number.indices.reversed()) {
                carry += number[i] * 58
                number[i] = carry and 0xff
                carry = carry ushr 8
            }
            while (carry > 0) {
                number.add(0, carry and 0xff)
                carry = carry ushr 8
            }
        }
        val leadingZeros = address.takeWhile { it == '1' }.length
        val raw = ByteArray(leadingZeros) + ByteArray(number.size) { number[it].toByte() }
        if (raw.size != 25) return null
        val body = raw.copyOfRange(0, 21)
        if (!Hash.sha256d(body).copyOfRange(0, 4).contentEquals(raw.copyOfRange(21, 25))) return null
        return Base58(body.u(0), body.copyOfRange(1, 21))
    }

    // Addresses and output scripts

    /** The scriptPubKey an address pays, checked to belong to the network. */
    fun scriptPubKey(address: String, network: VaultNetwork): ByteArray {
        decodeSegwit(address)?.let { segwit ->
            if (segwit.prefix != network.addressPrefix) throw VaultError.AddressOnAnotherNetwork()
            return bytesOf(if (segwit.version == 0) 0x00 else 0x50 + segwit.version, segwit.program.size, segwit.program)
        }
        decodeBase58(address)?.let { base58 ->
            if (base58.version == network.base58KeyHashVersion) return bytesOf(0x76, 0xa9, 0x14, base58.hash, 0x88, 0xac)
            if (base58.version == network.base58ScriptHashVersion) return bytesOf(0xa9, 0x14, base58.hash, 0x87)
            throw VaultError.AddressOnAnotherNetwork()
        }
        throw VaultError.AddressNotUnderstood()
    }
}

/** The kinds of output every node relays a payment to. */
internal enum class OutputKind(
    /**
     * The smallest amount nodes relay to this kind of output, in satoshis:
     * Bitcoin Core's dust rule at its default of 3 sat/vB.
     */
    val dustLimit: ULong,
) {
    KEY_HASH(546u),
    SCRIPT_HASH(540u),
    WITNESS_KEY_HASH(294u),
    WITNESS_SCRIPT_HASH(330u),
    TAPROOT(330u);

    companion object {
        fun of(s: ByteArray): OutputKind? = when {
            s.size == 25 && s.u(0) == 0x76 && s.u(1) == 0xa9 && s.u(2) == 0x14 && s.u(23) == 0x88 && s.u(24) == 0xac -> KEY_HASH
            s.size == 23 && s.u(0) == 0xa9 && s.u(1) == 0x14 && s.u(22) == 0x87 -> SCRIPT_HASH
            s.size == 22 && s.u(0) == 0x00 && s.u(1) == 0x14 -> WITNESS_KEY_HASH
            s.size == 34 && s.u(0) == 0x00 && s.u(1) == 0x20 -> WITNESS_SCRIPT_HASH
            s.size == 34 && s.u(0) == 0x51 && s.u(1) == 0x20 -> TAPROOT
            else -> null
        }
    }
}
