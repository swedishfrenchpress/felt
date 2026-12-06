package com.swedishfrenchpress.felt.vaultkit

import java.io.ByteArrayOutputStream
import java.math.BigInteger

// Numbers and bytes.
//
// Outside the search's inner loop a 256-bit number is a java.math.BigInteger
// that is never negative: the plain way, and easy to check. The inner loop
// (KotlinKernel) has its own arithmetic on 64-bit limbs, and the tests hold
// the two against each other. Neither is constant time; see the README.

/** The value of a byte as a number from 0 to 255. */
internal fun ByteArray.u(index: Int): Int = this[index].toInt() and 0xff

/** Lowercase hexadecimal. */
internal fun ByteArray.toHex(): String {
    val digits = "0123456789abcdef"
    val out = StringBuilder(size * 2)
    for (byte in this) {
        val value = byte.toInt() and 0xff
        out.append(digits[value ushr 4]).append(digits[value and 15])
    }
    return out.toString()
}

/** From hexadecimal digits. Null if the text has an odd length or a character that is not a digit. */
internal fun hexToBytes(hex: String): ByteArray? {
    if (hex.length % 2 != 0) return null
    fun value(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }
    val out = ByteArray(hex.length / 2)
    for (i in out.indices) {
        val high = value(hex[2 * i])
        val low = value(hex[2 * i + 1])
        if (high < 0 || low < 0) return null
        out[i] = ((high shl 4) or low).toByte()
    }
    return out
}

/** Bytes put together one piece after another. */
internal class ByteWriter {
    private val out = ByteArrayOutputStream()

    fun byte(value: Int): ByteWriter {
        require(value in 0..255) { "not a byte: $value" }
        out.write(value)
        return this
    }

    fun bytes(value: ByteArray): ByteWriter {
        out.write(value, 0, value.size)
        return this
    }

    fun toByteArray(): ByteArray = out.toByteArray()
}

/** The bytes given, in order: each argument is a ByteArray or a number from 0 to 255. */
internal fun bytesOf(vararg parts: Any): ByteArray {
    val writer = ByteWriter()
    for (part in parts) {
        when (part) {
            is ByteArray -> writer.bytes(part)
            is Int -> writer.byte(part)
            else -> throw IllegalArgumentException("neither bytes nor a byte")
        }
    }
    return writer.toByteArray()
}

/** A number from big-endian bytes. Never negative. */
internal fun unsigned(bytes: ByteArray): BigInteger = BigInteger(1, bytes)

/** From exactly 64 hexadecimal digits. */
internal fun unsignedFromHex64(hex: String): BigInteger? {
    if (hex.length != 64) return null
    return hexToBytes(hex)?.let { unsigned(it) }
}

/** The 32 bytes of a number below 2^256, most significant first. */
internal fun BigInteger.toBytes32(): ByteArray {
    require(signum() >= 0 && bitLength() <= 256) { "not a number of 256 bits" }
    val raw = toByteArray()   // two's complement: may carry one leading zero byte
    val out = ByteArray(32)
    val start = if (raw.size > 32) raw.size - 32 else 0
    val length = raw.size - start
    System.arraycopy(raw, start, out, 32 - length, length)
    return out
}

/** The bytes with leading zero bytes removed. Zero is the empty array. */
internal fun BigInteger.toMinimalBytes(): ByteArray {
    val all = toBytes32()
    var first = 0
    while (first < all.size && all[first].toInt() == 0) first++
    return all.copyOfRange(first, all.size)
}

/**
 * The number as an Int, which it has to fit. Written out because Android has
 * BigInteger's own exact conversion only from version 12.
 */
internal fun BigInteger.toIntChecked(): Int {
    check(signum() >= 0 && bitLength() <= 31) { "not a small number" }
    return toInt()
}

/** 64 hexadecimal digits. */
internal fun BigInteger.toHex64(): String = toBytes32().toHex()

internal fun powerOfTwo(exponent: Int): BigInteger {
    require(exponent in 0..255)
    return BigInteger.ONE.shiftLeft(exponent)
}

/** Arithmetic modulo q, the order of the secp256k1 group. */
internal object Scalar {
    /** q = FFFFFFFF FFFFFFFF FFFFFFFF FFFFFFFE BAAEDCE6 AF48A03B BFD25E8C D0364141 */
    val order: BigInteger = BigInteger("FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEBAAEDCE6AF48A03BBFD25E8CD0364141", 16)

    /** (q - 1) / 2, the largest "low" scalar. */
    val half: BigInteger = BigInteger("7FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF5D576E7357A4501DDFE92F46681B20A0", 16)

    /** A number below 2^256 brought below q. */
    fun reduce(value: BigInteger): BigInteger = if (value >= order) value - order else value

    /** a - b mod q, for a and b below q. */
    fun subtract(a: BigInteger, b: BigInteger): BigInteger {
        val difference = a - b
        return if (difference.signum() < 0) difference + order else difference
    }

    /** a + b mod q, for a and b below q. */
    fun add(a: BigInteger, b: BigInteger): BigInteger {
        val sum = a + b
        return if (sum >= order) sum - order else sum
    }

    /** -a mod q, for a below q. */
    fun negate(a: BigInteger): BigInteger = if (a.signum() == 0) a else order - a

    /** The smaller of a and q - a: the size of a taken as a number between -(q-1)/2 and (q-1)/2. */
    fun magnitude(a: BigInteger): BigInteger = if (a > half) order - a else a
}
