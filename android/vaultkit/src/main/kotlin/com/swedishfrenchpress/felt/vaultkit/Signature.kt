package com.swedishfrenchpress.felt.vaultkit

import java.math.BigInteger

/** ECDSA signatures as Bitcoin Script reads them: DER, then one byte for the hash type. */
internal object SignatureEncoding {
    /** SIGHASH_ALL: the signature covers every input and output. */
    const val HASH_TYPE_ALL = 0x01

    class Parsed(val r: BigInteger, val s: BigInteger, val hashType: Int)

    /**
     * The bytes of a positive DER integer: no leading zeros, and one zero
     * byte in front when the top bit would otherwise mark it negative.
     */
    fun integerPayload(value: BigInteger): ByteArray {
        var bytes = value.toMinimalBytes()
        if (bytes.isEmpty()) bytes = byteArrayOf(0)
        if (bytes.u(0) and 0x80 != 0) bytes = byteArrayOf(0) + bytes
        return bytes
    }

    /** 30 len 02 len r 02 len s, then the hash type. */
    fun encode(r: BigInteger, s: BigInteger, hashType: Int = HASH_TYPE_ALL): ByteArray {
        val rBytes = integerPayload(r)
        val sBytes = integerPayload(s)
        return bytesOf(0x30, 4 + rBytes.size + sBytes.size, 0x02, rBytes.size, rBytes, 0x02, sBytes.size, sBytes, hashType)
    }

    /**
     * Reads a signature with the strict rules every node applies (BIP 66),
     * and requires r and s to fit in 32 bytes. Null when it is not well formed.
     */
    fun parse(bytes: ByteArray): Parsed? {
        val size = bytes.size
        if (size < 9 || size > 73) return null
        if (bytes.u(0) != 0x30 || bytes.u(1) != size - 3) return null
        val lengthR = bytes.u(3)
        if (5 + lengthR >= size) return null
        val lengthS = bytes.u(5 + lengthR)
        if (lengthR + lengthS + 7 != size) return null
        if (bytes.u(2) != 0x02 || lengthR == 0 || bytes.u(4) and 0x80 != 0) return null
        if (lengthR > 1 && bytes.u(4) == 0 && bytes.u(5) and 0x80 == 0) return null
        if (bytes.u(lengthR + 4) != 0x02 || lengthS == 0 || bytes.u(lengthR + 6) and 0x80 != 0) return null
        if (lengthS > 1 && bytes.u(lengthR + 6) == 0 && bytes.u(lengthR + 7) and 0x80 == 0) return null

        val r = unsigned(bytes.copyOfRange(4, 4 + lengthR))
        val s = unsigned(bytes.copyOfRange(lengthR + 6, lengthR + 6 + lengthS))
        if (r.bitLength() > 256 || s.bitLength() > 256) return null
        return Parsed(r, s, bytes.u(size - 1))
    }
}
