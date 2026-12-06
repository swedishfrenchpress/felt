package com.swedishfrenchpress.felt.vaultkit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom

/**
 * The app's part of the derivation: the 32 bytes of a vault from the
 * wallet's 12 words. The vectors were made with a third implementation,
 * Python's hmac and hashlib (fixtures/entropy-reference.py), and the first
 * ten were also made with the iPhone app's own call (CryptoKit's HKDF).
 */
class VaultEntropyTest {
    private val a = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
    private val b = "legal winner thank year wave sausage worth useful legal winner thank yellow"
    private val c = "zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo wrong"

    @Test
    fun theSameWordsGiveTheSameBytesForever() {
        val vectors = listOf(
            Triple(a, VaultNetwork.BITCOIN to 0, "25bad1e091111ceac4fc7ce6aa958f8c58ad3b9133b9dd99acd029ab787f5612"),
            Triple(a, VaultNetwork.BITCOIN to 1, "17743c0776a45f13a239ba73fd820777263ca1548ea03c5973a9462bc1aad4f8"),
            Triple(a, VaultNetwork.SIGNET to 0, "2ef0d37107a89d0a9fe99bb6f8b17c91882d940190ad739743f45658134f2b8d"),
            Triple(a, VaultNetwork.REGTEST to 0, "242ea5b677552203b190b27b9ab4a8dd0f113ca034996a69edfdea513ca4c404"),
            Triple(a, VaultNetwork.REGTEST to 7, "d584e1e222a4bc9c28a93d43c190fa617770ba6508fac3adf151ad186c0760cc"),
            Triple(b, VaultNetwork.BITCOIN to 0, "ae83ca99e4f5bfa7dc2f3145e9b76a055606de10445fb27077c08e2c4f3a8338"),
            Triple(b, VaultNetwork.SIGNET to 2, "6050feda192742c3516f2e070041dd52659101df3f18eada1144f00460b7a95b"),
            Triple(b, VaultNetwork.REGTEST to 10, "a67afeea62deb2a2bb1716b08a40bf5f93348cb6628a6f6c8e8200d7ff3003fb"),
            Triple(c, VaultNetwork.BITCOIN to 0, "ff0d75d31abe42e9f74ae26d5c7e2932e5ce1063f7ec1c0cd0f3bb9a842112af"),
            Triple(c, VaultNetwork.BITCOIN to 123_456, "12745d1cff011a35f836bf73f28bfa2fb42a7c2cc75f25ed9ffed71765e66e3b"),
        )
        for ((words, where, expected) in vectors) {
            val (network, index) = where
            assertEquals("${network.id}/$index", expected, VaultEntropy.fromWords(words, network, index).toHex())
        }
    }

    @Test
    fun thePhraseIsNormalizedAsTheIPhoneAppNormalizesIt() {
        val typed = "  Abandon ABANDON abandon abandon\tabandon abandon abandon abandon abandon abandon abandon\n about "
        assertEquals(a, VaultEntropy.normalize(typed))
        assertEquals(a, VaultEntropy.normalize(a))
        assertEquals("", VaultEntropy.normalize("  \n "))
        assertEquals(
            "25bad1e091111ceac4fc7ce6aa958f8c58ad3b9133b9dd99acd029ab787f5612",
            VaultEntropy.fromWords(typed, VaultNetwork.BITCOIN, 0).toHex(),
        )
    }

    @Test
    fun everyPartOfTheRequestChangesTheBytes() {
        val seen = HashSet<String>()
        for (words in listOf(a, b, c)) {
            for (network in VaultNetwork.entries) {
                for (index in listOf(0, 1, 2, 10, 11)) {
                    val entropy = VaultEntropy.fromWords(words, network, index)
                    assertEquals(32, entropy.size)
                    assertTrue(seen.add(entropy.toHex()))
                }
            }
        }
        assertEquals(45, seen.size)
        assertNotEquals(VaultEntropy.fromWords(a, VaultNetwork.BITCOIN, 1).toHex(), VaultEntropy.fromWords(a, VaultNetwork.BITCOIN, 10).toHex())
        try {
            VaultEntropy.fromWords(a, VaultNetwork.BITCOIN, -1)
            org.junit.Assert.fail("vaults are numbered from 0")
        } catch (expected: IllegalArgumentException) {
        }
        assertEquals(VaultNetwork.SIGNET, VaultNetwork.of("signet"))
        assertNull(VaultNetwork.of("testnet"))
    }

    /**
     * The words to the address: the whole way a wallet's first vault is made.
     * The iPhone engine pins the same three addresses for the same three
     * entropies (KotlinFixtureTests.swift), so the two cannot drift apart.
     */
    @Test
    fun theWordsGiveTheVault() {
        val expected = mapOf(
            VaultNetwork.BITCOIN to "bc1qv6n68t9au20hnln76mnkp3rrwqe0vvz4n0awglq0vrlygqf3qglqvz5s8d",
            VaultNetwork.SIGNET to "tb1q2v7rskh46qjzwwgfqn8pmrcx7nhlr6padumvfc5rtmjg5vn5emhsprc575",
            VaultNetwork.REGTEST to "bcrt1qkd6c62unecsm5q7xxzsan8f9cgyzcup7wpxzpnffmn50lgqslglsn7dag9",
        )
        for ((network, address) in expected) {
            val vault = Vault(VaultEntropy.fromWords(a, network, 0), VaultLevel.LEVEL_72, network)
            println("the vault of the test words on ${network.id}: ${vault.address}")
            assertEquals(network.id, address, vault.address)
        }
    }

    /** The third implementation, run again on phrases nobody chose. */
    @Test
    fun theThirdImplementationAgrees() {
        External.requirePython()
        val random = SecureRandom()
        val alphabet = "abcdefghijklmnopqrstuvwxyz"
        External.withScratchFolder { folder ->
            val script = Fixtures.copyTo("entropy-reference.py", folder)
            repeat(12) {
                val words = (0 until 12).joinToString(" ") { (0 until 3 + random.nextInt(6)).map { alphabet[random.nextInt(26)] }.joinToString("") }
                val network = VaultNetwork.entries[random.nextInt(3)]
                val index = random.nextInt(1_000)
                val output = External.run(listOf("python3", "-B", script.path, words, network.id, index.toString()))
                assertEquals(output.error, 0, output.status)
                assertEquals("$words ${network.id}/$index", output.out.trim(), VaultEntropy.fromWords(words, network, index).toHex())
            }
        }
    }
}
