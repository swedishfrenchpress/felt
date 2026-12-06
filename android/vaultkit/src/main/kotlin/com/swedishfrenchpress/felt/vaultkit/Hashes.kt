package com.swedishfrenchpress.felt.vaultkit

import java.security.MessageDigest

/** The hash functions Bitcoin Script uses, and the two built on them that make a vault's secrets. */
internal object Hash {
    fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    /** SHA-256 twice: transaction ids and signature digests. */
    fun sha256d(bytes: ByteArray): ByteArray = sha256(sha256(bytes))

    fun ripemd160(bytes: ByteArray): ByteArray = Ripemd160.hash(bytes)

    /** RIPEMD-160 of SHA-256: what OP_HASH160 computes, and what a commitment is. */
    fun hash160(bytes: ByteArray): ByteArray = ripemd160(sha256(bytes))

    /** HMAC-SHA256 (RFC 2104), written out so that it is the same on every device. */
    fun hmacSha256(key: ByteArray, message: ByteArray): ByteArray {
        val block = ByteArray(64)
        val shortKey = if (key.size > 64) sha256(key) else key
        System.arraycopy(shortKey, 0, block, 0, shortKey.size)
        val inner = ByteArray(64) { (block[it].toInt() xor 0x36).toByte() }
        val outer = ByteArray(64) { (block[it].toInt() xor 0x5c).toByte() }
        return sha256(outer + sha256(inner + message))
    }

    /** HKDF-Extract with SHA-256 (RFC 5869). */
    fun hkdfExtract(salt: ByteArray, inputKeyMaterial: ByteArray): ByteArray = hmacSha256(salt, inputKeyMaterial)

    /** HKDF-Expand with SHA-256 (RFC 5869). */
    fun hkdfExpand(pseudoRandomKey: ByteArray, info: ByteArray, length: Int): ByteArray {
        require(length in 1..(255 * 32))
        var out = ByteArray(0)
        var previous = ByteArray(0)
        var counter = 1
        while (out.size < length) {
            previous = hmacSha256(pseudoRandomKey, previous + info + byteArrayOf(counter.toByte()))
            out += previous
            counter++
        }
        return out.copyOf(length)
    }
}

/**
 * RIPEMD-160, written from the specification by Dobbertin, Bosselaers and
 * Preneel (1996). Android's and the JVM's own providers do not have it.
 * Checked against the specification's test vectors and against the
 * commitments of a mainnet spend.
 */
internal object Ripemd160 {
    private val leftWord = intArrayOf(
        0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15,
        7, 4, 13, 1, 10, 6, 15, 3, 12, 0, 9, 5, 2, 14, 11, 8,
        3, 10, 14, 4, 9, 15, 8, 1, 2, 7, 0, 6, 13, 11, 5, 12,
        1, 9, 11, 10, 0, 8, 12, 4, 13, 3, 7, 15, 14, 5, 6, 2,
        4, 0, 5, 9, 7, 12, 2, 10, 14, 1, 3, 8, 11, 6, 15, 13,
    )
    private val rightWord = intArrayOf(
        5, 14, 7, 0, 9, 2, 11, 4, 13, 6, 15, 8, 1, 10, 3, 12,
        6, 11, 3, 7, 0, 13, 5, 10, 14, 15, 8, 12, 4, 9, 1, 2,
        15, 5, 1, 3, 7, 14, 6, 9, 11, 8, 12, 2, 10, 0, 4, 13,
        8, 6, 4, 1, 3, 11, 15, 0, 5, 12, 2, 13, 9, 7, 10, 14,
        12, 15, 10, 4, 1, 5, 8, 7, 6, 2, 13, 14, 0, 3, 9, 11,
    )
    private val leftShift = intArrayOf(
        11, 14, 15, 12, 5, 8, 7, 9, 11, 13, 14, 15, 6, 7, 9, 8,
        7, 6, 8, 13, 11, 9, 7, 15, 7, 12, 15, 9, 11, 7, 13, 12,
        11, 13, 6, 7, 14, 9, 13, 15, 14, 8, 13, 6, 5, 12, 7, 5,
        11, 12, 14, 15, 14, 15, 9, 8, 9, 14, 5, 6, 8, 6, 5, 12,
        9, 15, 5, 11, 6, 8, 13, 12, 5, 12, 13, 14, 11, 8, 5, 6,
    )
    private val rightShift = intArrayOf(
        8, 9, 9, 11, 13, 15, 15, 5, 7, 7, 8, 11, 14, 14, 12, 6,
        9, 13, 15, 7, 12, 8, 9, 11, 7, 7, 12, 7, 6, 15, 13, 11,
        9, 7, 15, 11, 8, 6, 6, 14, 12, 13, 5, 14, 13, 13, 7, 5,
        15, 5, 8, 11, 14, 14, 6, 14, 6, 9, 12, 9, 12, 5, 15, 8,
        8, 5, 12, 9, 12, 5, 14, 6, 8, 13, 6, 5, 15, 13, 11, 11,
    )
    private val leftConstant = intArrayOf(0x00000000, 0x5A827999, 0x6ED9EBA1, 0x8F1BBCDC.toInt(), 0xA953FD4E.toInt())
    private val rightConstant = intArrayOf(0x50A28BE6, 0x5C4DD124, 0x6D703EF3, 0x7A6D76E9, 0x00000000)

    private fun mix(round: Int, x: Int, y: Int, z: Int): Int = when (round) {
        0 -> x xor y xor z
        1 -> (x and y) or (x.inv() and z)
        2 -> (x or y.inv()) xor z
        3 -> (x and z) or (y and z.inv())
        else -> x xor (y or z.inv())
    }

    fun hash(message: ByteArray): ByteArray {
        val h = intArrayOf(0x67452301, 0xEFCDAB89.toInt(), 0x98BADCFE.toInt(), 0x10325476, 0xC3D2E1F0.toInt())

        // Padding: a one bit, zeros, then the length in bits as 64 bits, least significant byte first.
        var paddedSize = message.size + 1
        while (paddedSize % 64 != 56) paddedSize++
        val padded = message.copyOf(paddedSize + 8)
        padded[message.size] = 0x80.toByte()
        val bitLength = message.size.toLong() * 8
        for (i in 0 until 8) padded[paddedSize + i] = (bitLength ushr (8 * i)).toByte()

        val x = IntArray(16)
        var block = 0
        while (block < padded.size) {
            for (i in 0 until 16) {
                val at = block + 4 * i
                x[i] = padded.u(at) or (padded.u(at + 1) shl 8) or (padded.u(at + 2) shl 16) or (padded.u(at + 3) shl 24)
            }
            var al = h[0]; var bl = h[1]; var cl = h[2]; var dl = h[3]; var el = h[4]
            var ar = h[0]; var br = h[1]; var cr = h[2]; var dr = h[3]; var er = h[4]
            for (j in 0 until 80) {
                val round = j / 16
                var t = (al + mix(round, bl, cl, dl) + x[leftWord[j]] + leftConstant[round]).rotateLeft(leftShift[j]) + el
                al = el; el = dl; dl = cl.rotateLeft(10); cl = bl; bl = t
                t = (ar + mix(4 - round, br, cr, dr) + x[rightWord[j]] + rightConstant[round]).rotateLeft(rightShift[j]) + er
                ar = er; er = dr; dr = cr.rotateLeft(10); cr = br; br = t
            }
            val t = h[1] + cl + dr
            h[1] = h[2] + dl + er
            h[2] = h[3] + el + ar
            h[3] = h[4] + al + br
            h[4] = h[0] + bl + cr
            h[0] = t
            block += 64
        }

        val out = ByteArray(20)
        for (i in 0 until 5) {
            for (j in 0 until 4) out[4 * i + j] = (h[i] ushr (8 * j)).toByte()
        }
        return out
    }
}

/**
 * The compression function of SHA-256 (FIPS 180-4), on words. The search
 * hashes from cached midstates, which the platform's SHA-256 cannot do, so
 * the function is written out here. A test holds it against the platform's.
 */
internal object Sha256Core {
    val initial = intArrayOf(
        0x6a09e667, 0xbb67ae85.toInt(), 0x3c6ef372, 0xa54ff53a.toInt(),
        0x510e527f, 0x9b05688c.toInt(), 0x1f83d9ab, 0x5be0cd19,
    )

    private val k = intArrayOf(
        0x428a2f98, 0x71374491, 0xb5c0fbcf.toInt(), 0xe9b5dba5.toInt(), 0x3956c25b, 0x59f111f1, 0x923f82a4.toInt(), 0xab1c5ed5.toInt(),
        0xd807aa98.toInt(), 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe.toInt(), 0x9bdc06a7.toInt(), 0xc19bf174.toInt(),
        0xe49b69c1.toInt(), 0xefbe4786.toInt(), 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
        0x983e5152.toInt(), 0xa831c66d.toInt(), 0xb00327c8.toInt(), 0xbf597fc7.toInt(), 0xc6e00bf3.toInt(), 0xd5a79147.toInt(), 0x06ca6351, 0x14292967,
        0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e.toInt(), 0x92722c85.toInt(),
        0xa2bfe8a1.toInt(), 0xa81a664b.toInt(), 0xc24b8b70.toInt(), 0xc76c51a3.toInt(), 0xd192e819.toInt(), 0xd6990624.toInt(), 0xf40e3585.toInt(), 0x106aa070,
        0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
        0x748f82ee, 0x78a5636f, 0x84c87814.toInt(), 0x8cc70208.toInt(), 0x90befffa.toInt(), 0xa4506ceb.toInt(), 0xbef9a3f7.toInt(), 0xc67178f2.toInt(),
    )

    /**
     * One block. `w` holds the block's sixteen big-endian words in its first
     * sixteen places and has room for sixty-four; the rest is scratch.
     * `state` is updated in place.
     */
    fun compress(state: IntArray, w: IntArray) {
        for (i in 16 until 64) {
            val w15 = w[i - 15]
            val w2 = w[i - 2]
            val s0 = w15.rotateRight(7) xor w15.rotateRight(18) xor (w15 ushr 3)
            val s1 = w2.rotateRight(17) xor w2.rotateRight(19) xor (w2 ushr 10)
            w[i] = w[i - 16] + s0 + w[i - 7] + s1
        }
        var a = state[0]; var b = state[1]; var c = state[2]; var d = state[3]
        var e = state[4]; var f = state[5]; var g = state[6]; var h = state[7]
        for (i in 0 until 64) {
            val t1 = h + (e.rotateRight(6) xor e.rotateRight(11) xor e.rotateRight(25)) + ((e and f) xor (e.inv() and g)) + k[i] + w[i]
            val t2 = (a.rotateRight(2) xor a.rotateRight(13) xor a.rotateRight(22)) + ((a and b) xor (a and c) xor (b and c))
            h = g; g = f; f = e; e = d + t1
            d = c; c = b; b = a; a = t1 + t2
        }
        state[0] += a; state[1] += b; state[2] += c; state[3] += d
        state[4] += e; state[5] += f; state[6] += g; state[7] += h
    }

    /** Runs the compression function over whole 64-byte blocks of `data`, in place on `state`. */
    fun blocks(state: IntArray, data: ByteArray, count: Int) {
        require(data.size >= 64 * count)
        val w = IntArray(64)
        for (block in 0 until count) {
            for (i in 0 until 16) {
                val at = 64 * block + 4 * i
                w[i] = (data.u(at) shl 24) or (data.u(at + 1) shl 16) or (data.u(at + 2) shl 8) or data.u(at + 3)
            }
            compress(state, w)
        }
    }
}
