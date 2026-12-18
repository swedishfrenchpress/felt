package com.swedishfrenchpress.felt.Core

import java.security.MessageDigest
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork

/**
 * Checks a Bitcoin address and says which networks it belongs to, without the
 * wallet engine, so typing, pasting and scanning can be judged at once. The
 * engine checks the address again before it builds a transaction.
 */
object BitcoinAddressValidator {
    /** The networks an address format is valid on. */
    enum class AddressFamily {
        /** `bc1…`, `1…`, `3…`. */
        Mainnet,

        /** `tb1…`: testnet and signet share it, and SHRINCSnet spells its own alike. */
        TestBech32,

        /**
         * `tb1z…`: a test network's Pay-to-Merkle-Root address, segwit
         * version 2. Only SHRINCSnet knows it: on Signet nothing guards such
         * an output, and coins sent to it could be taken by anyone.
         */
        TestPayToMerkleRoot,

        /** `bcrt1…`. */
        RegtestBech32,

        /** `m…`, `n…`, `2…`: testnet, signet and regtest share the legacy forms. */
        TestBase58;

        fun matches(network: BitcoinNetwork): Boolean = when (this) {
            Mainnet -> network == BitcoinNetwork.Bitcoin
            TestBech32 -> network.isSignet
            TestPayToMerkleRoot -> network == BitcoinNetwork.Shrincsnet
            RegtestBech32 -> network == BitcoinNetwork.Regtest
            TestBase58 -> network != BitcoinNetwork.Bitcoin
        }
    }

    private const val base58Alphabet = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
    private const val bech32Alphabet = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"
    private val bech32Generator = intArrayOf(0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3)
    private val base58Values = base58Alphabet.withIndex().associate { it.value to it.index }
    private val bech32Values = bech32Alphabet.withIndex().associate { it.value to it.index }

    fun isValidAddress(address: String): Boolean = family(address) != null

    fun isValidAddress(address: String, network: BitcoinNetwork): Boolean =
        family(address)?.matches(network) == true

    /** Null when [address] is not a Bitcoin address on any network. */
    fun family(address: String): AddressFamily? {
        val trimmed = address.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null
        return bech32Family(trimmed) ?: base58Family(trimmed)
    }

    /**
     * The address as the wallet stores and shows it: a SegWit address in
     * lower case (QR codes carry them in capitals), anything else untouched.
     */
    fun normalized(address: String): String {
        val trimmed = address.trim()
        return if (bech32Family(trimmed) != null) trimmed.lowercase() else trimmed
    }

    private fun base58Family(address: String): AddressFamily? {
        val decoded = decodeBase58(address) ?: return null
        if (decoded.size != 25) return null
        val payload = decoded.take(21).map { it.toByte() }.toByteArray()
        val checksum = decoded.takeLast(4)
        val secondHash = sha256(sha256(payload)).map { it.toInt().and(0xff) }
        if (secondHash.take(4) != checksum) return null
        return when (payload.first().toInt().and(0xff)) {
            0x00, 0x05 -> AddressFamily.Mainnet
            0x6f, 0xc4 -> AddressFamily.TestBase58
            else -> null
        }
    }

    private fun decodeBase58(address: String): List<Int>? {
        val bytes = mutableListOf<Int>()
        for (character in address) {
            val value = base58Values[character] ?: return null
            var carry = value
            for (index in bytes.indices.reversed()) {
                val total = bytes[index] * 58 + carry
                bytes[index] = total and 0xff
                carry = total shr 8
            }
            while (carry > 0) {
                bytes.add(0, carry and 0xff)
                carry = carry shr 8
            }
        }
        val leadingZeroes = address.takeWhile { it == '1' }.length
        return List(leadingZeroes) { 0 } + bytes
    }

    private fun bech32Family(address: String): AddressFamily? {
        if (address.any { it.code < 33 || it.code > 126 }) return null
        val hasLowercase = address.any { it.isLowerCase() }
        val hasUppercase = address.any { it.isUpperCase() }
        if (hasLowercase && hasUppercase) return null

        val lower = address.lowercase()
        val separator = lower.lastIndexOf('1')
        if (separator < 1) return null
        val hrp = lower.substring(0, separator)
        val family = when (hrp) {
            "bc" -> AddressFamily.Mainnet
            "tb" -> AddressFamily.TestBech32
            "bcrt" -> AddressFamily.RegtestBech32
            else -> return null
        }
        val dataPart = lower.substring(separator + 1)
        if (dataPart.length < 7) return null
        val dataValues = dataPart.map { bech32Values[it] ?: return null }
        val checksum = bech32Polymod(hrpExpand(hrp) + dataValues)
        val encodingIsBech32 = checksum == 1
        val encodingIsBech32m = checksum == 0x2bc830a3
        if (!encodingIsBech32 && !encodingIsBech32m) return null

        val witnessData = dataValues.dropLast(6)
        val version = witnessData.firstOrNull() ?: return null
        if (version > 16) return null
        val program = convertBits(witnessData.drop(1), fromBits = 5, toBits = 8) ?: return null
        if (program.size !in 2..40) return null
        val valid = if (version == 0) {
            encodingIsBech32 && (program.size == 20 || program.size == 32)
        } else {
            encodingIsBech32m
        }
        if (!valid) return null
        // Segwit version 2 on a test network: SHRINCSnet's Pay-to-Merkle-Root.
        return if (family == AddressFamily.TestBech32 && version == 2) AddressFamily.TestPayToMerkleRoot else family
    }

    private fun hrpExpand(hrp: String): List<Int> {
        val scalars = hrp.map { it.code }
        return scalars.map { it shr 5 } + listOf(0) + scalars.map { it and 31 }
    }

    private fun bech32Polymod(values: List<Int>): Int {
        var checksum = 1
        for (value in values) {
            val top = checksum shr 25
            checksum = ((checksum and 0x1ffffff) shl 5) xor value
            for (index in 0 until 5) {
                if (((top shr index) and 1) == 1) checksum = checksum xor bech32Generator[index]
            }
        }
        return checksum
    }

    /** Regroups 5-bit words into bytes; null when the padding is not zero. */
    private fun convertBits(data: List<Int>, fromBits: Int, toBits: Int): List<Int>? {
        var accumulator = 0
        var bits = 0
        val result = mutableListOf<Int>()
        val maxValue = (1 shl toBits) - 1
        val maxAccumulator = (1 shl (fromBits + toBits - 1)) - 1
        for (value in data) {
            if (value < 0 || (value shr fromBits) != 0) return null
            accumulator = ((accumulator shl fromBits) or value) and maxAccumulator
            bits += fromBits
            while (bits >= toBits) {
                bits -= toBits
                result += (accumulator shr bits) and maxValue
            }
        }
        if (bits >= fromBits || ((accumulator shl (toBits - bits)) and maxValue) != 0) return null
        return result
    }

    private fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)
}
