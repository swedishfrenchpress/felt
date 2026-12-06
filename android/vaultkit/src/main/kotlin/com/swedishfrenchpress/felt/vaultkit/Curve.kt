package com.swedishfrenchpress.felt.vaultkit

import fr.acinq.secp256k1.Secp256k1
import java.math.BigInteger

/**
 * The four things the vault needs from the secp256k1 curve, done by
 * bitcoin-core/secp256k1 through ACINQ's secp256k1-kmp: verify a signature,
 * recover the key a signature verifies under, sign with an ordinary key, and
 * turn a secret key into its public key.
 */
internal object Curve {
    private fun compact(r: BigInteger, s: BigInteger): ByteArray? {
        if (r.signum() < 0 || s.signum() < 0 || r.bitLength() > 256 || s.bitLength() > 256) return null
        return r.toBytes32() + s.toBytes32()
    }

    /**
     * True when the signature (r, s) verifies for the 32-byte digest under a
     * 33-byte compressed public key. A signature with s above (q - 1) / 2 is
     * refused, as Bitcoin's relay rules refuse it.
     */
    fun verify(r: BigInteger, s: BigInteger, digest: ByteArray, publicKey: ByteArray): Boolean {
        if (digest.size != 32 || publicKey.size != 33) return false
        // Said here, not left to the library: a high s never passes, whatever a version of the wrapper does with one.
        if (s > Scalar.half) return false
        val signature = compact(r, s) ?: return false
        return try {
            Secp256k1.verify(signature, digest, publicKey)
        } catch (e: Exception) {
            false
        }
    }

    /**
     * The public key under which (r, s) verifies for the digest, taking the
     * signature's point to be the one with x = r and y of the given parity
     * (0 even, 1 odd). Null when there is no such key.
     *
     * This is r^-1 (s P - z G) for that point P: the keys A and B of a vault
     * position are exactly this, for the two points +R and -R.
     */
    fun recover(r: BigInteger, s: BigInteger, digest: ByteArray, yParity: Int): ByteArray? {
        if (digest.size != 32 || (yParity != 0 && yParity != 1)) return null
        val signature = compact(r, s) ?: return null
        return try {
            compressed(Secp256k1.ecdsaRecover(signature, digest, yParity))
        } catch (e: Exception) {
            null
        }
    }

    /** An ordinary ECDSA signature of the digest: deterministic (RFC 6979) and with low s. */
    fun sign(digest: ByteArray, secretKey: ByteArray): Pair<BigInteger, BigInteger>? {
        if (digest.size != 32 || secretKey.size != 32) return null
        return try {
            val signature = Secp256k1.sign(digest, secretKey)
            if (signature.size != 64) return null
            Pair(unsigned(signature.copyOfRange(0, 32)), unsigned(signature.copyOfRange(32, 64)))
        } catch (e: Exception) {
            null
        }
    }

    /** The 33-byte compressed public key of a secret key, or null if the key is zero or not below q. */
    fun publicKey(secretKey: ByteArray): ByteArray? {
        if (secretKey.size != 32) return null
        return try {
            if (!Secp256k1.secKeyVerify(secretKey)) return null
            compressed(Secp256k1.pubkeyCreate(secretKey))
        } catch (e: Exception) {
            null
        }
    }

    /** True for a 33-byte encoding of a point on the curve. */
    fun isValidCompressedKey(publicKey: ByteArray): Boolean {
        if (publicKey.size != 33 || (publicKey.u(0) != 2 && publicKey.u(0) != 3)) return false
        return try {
            Secp256k1.pubkeyParse(publicKey).size == 65
        } catch (e: Exception) {
            false
        }
    }

    private fun compressed(key: ByteArray): ByteArray? {
        val out = if (key.size == 33) key else Secp256k1.pubKeyCompress(key)
        return if (out.size == 33 && (out.u(0) == 2 || out.u(0) == 3)) out else null
    }
}

/** The public constants of the lock: the point R = G / 2 and its first coordinate r. */
internal object FixedPoint {
    /** kappa = 1/2 mod q = (q + 1) / 2. R = kappa G. */
    val kappa: BigInteger = Scalar.half + BigInteger.ONE

    private val key: ByteArray = Curve.publicKey(kappa.toBytes32())
        ?: throw IllegalStateException("secp256k1 could not compute G / 2")

    /**
     * r, the x coordinate of R: the 21 bytes 3b78ce563f89a0ed9414f5aa28ad0d96d6795f9c63.
     * A first number this short is what leaves room for the short signature T.
     * Computed by the library from kappa; a test pins it to the bytes above.
     */
    val r: BigInteger = unsigned(key.copyOfRange(1, 33))

    /** 0 when R has an even y, 1 when odd. */
    val yParity: Int = if (key.u(0) == 3) 1 else 0
}
