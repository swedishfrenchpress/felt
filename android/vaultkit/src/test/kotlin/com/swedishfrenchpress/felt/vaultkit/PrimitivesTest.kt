package com.swedishfrenchpress.felt.vaultkit

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class PrimitivesTest {
    @Test
    fun ripemd160MatchesItsSpecification() {
        // The test vectors of the RIPEMD-160 specification.
        val vectors = listOf(
            "" to "9c1185a5c5e9fc54612808977ee8f548b2258d31",
            "a" to "0bdc9d2d256b3ee9daae347be6f4dc835a467ffe",
            "abc" to "8eb208f7e05d987a9b044a8e98c6b087f15a0bfc",
            "message digest" to "5d0689ef49d2fae572b881b123a85ffa21595f36",
            "abcdefghijklmnopqrstuvwxyz" to "f71c27109c692c1b56bbdceb5b9d2865b3708dbc",
            "abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq" to "12a053384a9c0c88e405a06c27dcf49ada62eb2b",
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789" to "b0e20b6e3116640286ed3a87a5713079b21f5189",
            "1234567890".repeat(8) to "9b752e45573d4b39f4dbd3323cab82bf63326bfb",
        )
        for ((message, digest) in vectors) {
            assertEquals(message, digest, Ripemd160.hash(message.toByteArray()).toHex())
        }
        assertEquals("52783243c1697bdbe16d37f97f68f08325dc1528", Ripemd160.hash(ByteArray(1_000_000) { 'a'.code.toByte() }).toHex())
    }

    @Test
    fun sha256CoreMatchesThePlatforms() {
        val random = SecureRandom()
        for (blocks in listOf(1, 2, 3, 7, 33)) {
            val data = ByteArray(64 * blocks).also { random.nextBytes(it) }
            // Hash the blocks, then one block of padding, and compare with a whole SHA-256.
            val padding = ByteArray(64)
            padding[0] = 0x80.toByte()
            val bits = data.size.toLong() * 8
            for (i in 0 until 8) padding[56 + i] = (bits ushr (56 - 8 * i)).toByte()
            val expected = MessageDigest.getInstance("SHA-256").digest(data)

            val state = Sha256Core.initial.copyOf()
            Sha256Core.blocks(state, data, blocks)
            Sha256Core.blocks(state, padding, 1)
            val digest = ByteArray(32) { (state[it / 4] ushr (24 - 8 * (it % 4))).toByte() }
            assertArrayEquals("blocks $blocks", expected, digest)
        }
        // The well-known digest of "abc", in one padded block.
        val abc = ByteArray(64)
        "abc".toByteArray().copyInto(abc)
        abc[3] = 0x80.toByte()
        abc[63] = 24
        val state = Sha256Core.initial.copyOf()
        Sha256Core.blocks(state, abc, 1)
        assertEquals("ba7816bf", Integer.toHexString(state[0]))
        assertEquals("f20015ad", Integer.toHexString(state[7]))
    }

    @Test
    fun hmacAndHkdfMatchTheirSpecifications() {
        // RFC 4231, test case 2.
        assertEquals(
            "5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843",
            Hash.hmacSha256("Jefe".toByteArray(), "what do ya want for nothing?".toByteArray()).toHex(),
        )
        // RFC 4231, test case 6: a key longer than a block.
        assertEquals(
            "60e431591ee0b67f0d8a26aacbf5b77f8e0bc6213728c5140546040f0ee37f54",
            Hash.hmacSha256(ByteArray(131) { 0xaa.toByte() }, "Test Using Larger Than Block-Size Key - Hash Key First".toByteArray()).toHex(),
        )
        // RFC 5869, test case 1.
        val key = Hash.hkdfExtract(salt = hex("000102030405060708090a0b0c"), inputKeyMaterial = ByteArray(22) { 0x0b })
        assertEquals("077709362c2e32df0ddc3f0dc47bba6390b6c73bb50f9c3122ec844ad7c2b3e5", key.toHex())
        assertEquals(
            "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865",
            Hash.hkdfExpand(key, hex("f0f1f2f3f4f5f6f7f8f9"), 42).toHex(),
        )
        // And the platform's own HMAC, on keys and messages of many lengths.
        val random = SecureRandom()
        for (round in 0 until 200) {
            val secret = ByteArray(1 + random.nextInt(150)).also { random.nextBytes(it) }
            val message = ByteArray(random.nextInt(300)).also { random.nextBytes(it) }
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(secret, "HmacSHA256"))
            assertArrayEquals(mac.doFinal(message), Hash.hmacSha256(secret, message))
        }
    }

    @Test
    fun fixedPointIsTheKnownShortR() {
        assertEquals("3b78ce563f89a0ed9414f5aa28ad0d96d6795f9c63", FixedPoint.r.toMinimalBytes().toHex())
        assertEquals(21, SignatureEncoding.integerPayload(FixedPoint.r).size)
        // kappa is one half: 2 kappa = 1 mod q.
        assertEquals(BigInteger.ONE, Scalar.add(FixedPoint.kappa, FixedPoint.kappa))
    }

    @Test
    fun numbersAndScalars() {
        val q = Scalar.order
        assertEquals("fffffffffffffffffffffffffffffffebaaedce6af48a03bbfd25e8cd0364141", q.toHex64())
        assertEquals(q, Scalar.half * BigInteger.TWO + BigInteger.ONE)
        assertEquals(256, q.bitLength())
        assertEquals(248, powerOfTwo(247).bitLength())
        assertEquals(q, unsignedFromHex64(q.toHex64()))
        assertNull(unsignedFromHex64("ff"))
        assertEquals(BigInteger.valueOf(256), unsigned(byteArrayOf(0x01, 0x00)))
        assertArrayEquals(byteArrayOf(0x01, 0x2c), BigInteger.valueOf(300).toMinimalBytes())
        assertArrayEquals(ByteArray(0), BigInteger.ZERO.toMinimalBytes())
        assertEquals(32, BigInteger.ONE.toBytes32().size)
        // A number with its top bit set keeps its 32 bytes: no sign byte creeps in.
        assertEquals("ff".repeat(32), (powerOfTwo(255) * BigInteger.TWO - BigInteger.ONE).toHex64())

        val a = unsignedFromHex64("7fffffffffffffffffffffffffffffff5d576e7357a4501ddfe92f46681b20a0")!!   // (q - 1) / 2
        assertEquals(Scalar.half, a)
        assertEquals(q - BigInteger.ONE, Scalar.add(a, a))
        assertEquals(BigInteger.ZERO, Scalar.add(q - BigInteger.ONE, BigInteger.ONE))
        assertEquals(q - BigInteger.ONE, Scalar.subtract(BigInteger.ZERO, BigInteger.ONE))
        assertEquals(q - BigInteger.ONE, Scalar.negate(BigInteger.ONE))
        assertEquals(BigInteger.ZERO, Scalar.negate(BigInteger.ZERO))
        assertEquals(BigInteger.valueOf(5), Scalar.magnitude(q - BigInteger.valueOf(5)))
        assertEquals(a, Scalar.magnitude(a))
        assertEquals(a, Scalar.magnitude(a + BigInteger.ONE))
        assertEquals(BigInteger.valueOf(7), Scalar.reduce(q + BigInteger.valueOf(7)))

        assertArrayEquals(byteArrayOf(0x00, 0xff.toByte(), 0x10), hexToBytes("00FF10"))
        assertNull(hexToBytes("abc"))
        assertNull(hexToBytes("zz"))
        assertEquals("00ff10", byteArrayOf(0x00, 0xff.toByte(), 0x10).toHex())
    }

    @Test
    fun signatureEncoding() {
        val s = unsignedFromHex64("445258a709ce1e0b15216a9bc386603f91d064e0dbb6453f33176d70b77a7523")!!
        val opening = SignatureEncoding.encode(FixedPoint.r, s)
        assertEquals(
            "303902153b78ce563f89a0ed9414f5aa28ad0d96d6795f9c630220445258a709ce1e0b15216a9bc386603f91d064e0dbb6453f33176d70b77a752301",
            opening.toHex(),
        )
        val parsed = SignatureEncoding.parse(opening)!!
        assertEquals(FixedPoint.r, parsed.r)
        assertEquals(s, parsed.s)
        assertEquals(1, parsed.hashType)

        // A top bit set needs a zero byte in front.
        assertArrayEquals(byteArrayOf(0x00, 0x80.toByte()), SignatureEncoding.integerPayload(BigInteger.valueOf(0x80)))
        assertArrayEquals(byteArrayOf(0x7f), SignatureEncoding.integerPayload(BigInteger.valueOf(0x7f)))

        // The length of T is 28 bytes more than the bytes of t.
        for (length in listOf(29, 55, 56, 57, 58, 59)) {
            val range = ShortSignature.range(length)
            assertEquals(length, SignatureEncoding.encode(FixedPoint.r, range.start).size)
            assertEquals(length, SignatureEncoding.encode(FixedPoint.r, range.endInclusive).size)
            assertEquals(length + 1, SignatureEncoding.encode(FixedPoint.r, range.endInclusive + BigInteger.ONE).size)
            if (length > 29) {
                assertEquals(length - 1, SignatureEncoding.encode(FixedPoint.r, range.start - BigInteger.ONE).size)
            }
        }

        // Strict rules: a needless leading zero, a negative number, a wrong length.
        assertNull(SignatureEncoding.parse(hex("3008020200010202000101")))
        assertNull(SignatureEncoding.parse(hex("30060201800201010101")))
        assertNull(SignatureEncoding.parse(hex("300702010102010101")))
        assertNotNull(SignatureEncoding.parse(hex("300602010102010101")))
    }

    @Test
    fun scriptNumbersAndPushes() {
        assertArrayEquals(ByteArray(0), Script.number(0))
        assertArrayEquals(byteArrayOf(1), Script.number(1))
        assertArrayEquals(byteArrayOf(0x7f), Script.number(127))
        assertArrayEquals(byteArrayOf(0x80.toByte(), 0x00), Script.number(128))
        assertArrayEquals(byteArrayOf(0xff.toByte(), 0x00), Script.number(255))
        assertArrayEquals(byteArrayOf(0x00, 0x01), Script.number(256))
        assertArrayEquals(byteArrayOf(0x00), Script.pushNumber(0))
        assertArrayEquals(byteArrayOf(0x53), Script.pushNumber(3))
        assertArrayEquals(byteArrayOf(0x60), Script.pushNumber(16))
        assertArrayEquals(byteArrayOf(0x01, 0x11), Script.pushNumber(17))
        assertArrayEquals(byteArrayOf(0x01, 0x4f), Script.pushNumber(79))
        assertArrayEquals(byteArrayOf(0x4c, 76), Script.push(ByteArray(76) { 7 }).copyOfRange(0, 2))
        assertArrayEquals(byteArrayOf(0x4d, 0x2c, 0x01), Script.push(ByteArray(300) { 7 }).copyOfRange(0, 3))
    }

    @Test
    fun segwitAddresses() {
        // BIP 173 and BIP 350 examples.
        val keyHash = hex("751e76e8199196d454941c45d1b3a323f1433bd6")
        assertEquals("bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4", Address.segwit("bc", 0, keyHash))
        assertEquals(
            "0014751e76e8199196d454941c45d1b3a323f1433bd6",
            Address.scriptPubKey("BC1QW508D6QEJXTDG4Y5R3ZARVARY0C5XW7KV8F3T4", VaultNetwork.BITCOIN).toHex(),
        )
        assertEquals(
            "00201863143c14c5166804bd19203356da136c985678cd4d27a1b8c6329604903262",
            Address.scriptPubKey("tb1qrp33g0q5c5txsp9arysrx4k6zdkfs4nce4xj0gdcccefvpysxf3q0sl5k7", VaultNetwork.SIGNET).toHex(),
        )
        assertEquals(
            "512079be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798",
            Address.scriptPubKey("bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqzk5jj0", VaultNetwork.BITCOIN).toHex(),
        )
        // A version 1 address with the old checksum, and a version 0 address with the new one: both refused.
        assertNull(Address.decodeSegwit("bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqh2y7hd"))
        assertNull(Address.decodeSegwit("bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kemeawh"))
        // Mixed case, a bad checksum, a wrong program length.
        assertNull(Address.decodeSegwit("bc1qW508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4"))
        assertNull(Address.decodeSegwit("bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t5"))
        assertNull(Address.decodeSegwit("bc1qr508d6qejxtdg4y5r3zarvaryv98gj9p"))
        // Nothing in front of the separator, nothing behind it, no separator.
        for (invalid in listOf("", "1", "bc1", "bc1gmk9yu", "bcqw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4")) {
            assertNull(invalid, Address.decodeSegwit(invalid))
        }

        expectError<VaultError.AddressOnAnotherNetwork> { Address.scriptPubKey("bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4", VaultNetwork.REGTEST) }
        expectError<VaultError.AddressNotUnderstood> { Address.scriptPubKey("not an address", VaultNetwork.BITCOIN) }

        // Made and read back, for programs of both lengths on every network.
        val random = SecureRandom()
        for (network in VaultNetwork.entries) {
            for (size in listOf(20, 32)) {
                val program = ByteArray(size).also { random.nextBytes(it) }
                val address = Address.segwit(network.addressPrefix, 0, program)
                assertEquals(bytesOf(0x00, size, program).toHex(), Address.scriptPubKey(address, network).toHex())
            }
        }
    }

    @Test
    fun base58Addresses() {
        // The address of the genesis block's key, and a well-known P2SH example.
        assertEquals(
            "76a91462e907b15cbf27d5425399ebf6f0fb50ebb88f1888ac",
            Address.scriptPubKey("1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa", VaultNetwork.BITCOIN).toHex(),
        )
        assertEquals(
            "a914b472a266d0bd89c13706a4132ccfb16f7c3b9fcb87",
            Address.scriptPubKey("3J98t1WpEZ73CNmQviecrnyiWrnqRhWNLy", VaultNetwork.BITCOIN).toHex(),
        )
        assertEquals(
            "76a914243f1394f44554f4ce3fd68649c19adc483ce92488ac",
            Address.scriptPubKey("mipcBbFg9gMiCh81Kj8tqqdgoZub1ZJRfn", VaultNetwork.REGTEST).toHex(),
        )
        expectError<VaultError.AddressNotUnderstood> { Address.scriptPubKey("1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNb", VaultNetwork.BITCOIN) }
        expectError<VaultError.AddressOnAnotherNetwork> { Address.scriptPubKey("1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa", VaultNetwork.SIGNET) }
    }

    @Test
    fun curveSignsVerifiesAndRecovers() {
        val secret = ByteArray(32) { 0x11 }
        val key = Curve.publicKey(secret)!!
        assertEquals(33, key.size)
        val digest = Hash.sha256("vault".toByteArray())
        val (r, s) = Curve.sign(digest, secret)!!
        assertTrue(s <= Scalar.half)
        assertTrue(Curve.verify(r, s, digest, key))
        assertFalse(Curve.verify(r, s, Hash.sha256(digest), key))
        // A high s is refused even though it is the same signature in mathematics.
        assertFalse(Curve.verify(r, Scalar.negate(s), digest, key))
        // One of the two recovered keys is the signer's.
        val recovered = listOf(0, 1).mapNotNull { Curve.recover(r, s, digest, it) }
        assertTrue(recovered.any { it.contentEquals(key) })
        // The same signature again: signing is deterministic.
        assertEquals(r, Curve.sign(digest, secret)!!.first)
        assertEquals(s, Curve.sign(digest, secret)!!.second)
        assertNull(Curve.publicKey(ByteArray(32)))
        assertNull(Curve.publicKey(Scalar.order.toBytes32()))
        assertNull(Curve.publicKey(ByteArray(31) { 1 }))

        assertTrue(Curve.isValidCompressedKey(key))
        assertFalse(Curve.isValidCompressedKey(key.copyOf(32)))
        assertFalse(Curve.isValidCompressedKey(bytesOf(0x04, key.copyOfRange(1, 33))))
        // x = 5 is not the first coordinate of any point of the curve.
        assertFalse(Curve.isValidCompressedKey(bytesOf(0x02, BigInteger.valueOf(5).toBytes32())))
        // Numbers the curve has no use for are refused, not passed on.
        assertFalse(Curve.verify(BigInteger.ZERO, s, digest, key))
        assertFalse(Curve.verify(r, BigInteger.ZERO, digest, key))
        assertFalse(Curve.verify(Scalar.order, s, digest, key))
        assertNull(Curve.recover(BigInteger.ZERO, s, digest, 0))
        assertNull(Curve.recover(r, s, digest, 2))
    }

    /** The library is the curve Bitcoin uses: the key of the number one is its generator. */
    @Test
    fun theKeyOfOneIsTheGenerator() {
        val one = BigInteger.ONE.toBytes32()
        assertEquals("0279be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798", Curve.publicKey(one)!!.toHex())
    }
}
