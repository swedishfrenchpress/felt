package com.swedishfrenchpress.felt.vaultkit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.security.SecureRandom

/**
 * The derivation of a vault's secrets from its entropy must never change,
 * and must be the iPhone engine's: people's coins sit at the addresses it
 * gives, and the same 12 words have to open the same vault on either phone.
 * The vectors are the ones that pin the iPhone engine (DerivationTests.swift).
 */
class DerivationTest {
    /** SHA-256 over every secret of a vault, in order: the scalars, then the ordinary key. */
    private fun fingerprint(vault: Vault): String {
        val everything = ByteWriter()
        for (scalar in vault.scalars) everything.bytes(scalar.toBytes32())
        everything.bytes(vault.ordinarySecretKey)
        return Hash.sha256(everything.toByteArray()).toHex()
    }

    private val counting = ByteArray(32) { it.toByte() }                // 00 01 02 ... 1f
    private val ones = ByteArray(32) { 0xff.toByte() }

    private class Vector(val entropy: ByteArray, val network: VaultNetwork, val level: VaultLevel, val address: String, val secrets: String)

    /** Entropy, network, level, the vault's address, and the fingerprint of its secrets. */
    private val vectors = listOf(
        Vector(counting, VaultNetwork.BITCOIN, VaultLevel.LEVEL_64, "bc1qdq6chya2ka8txn620surqu5zqrqu8m4qj3r7rfhhsvs88wucqzys5adf5q", "abdd385fd505f24dd5fe3f13c846c961bcaebdcc6dd241a4fba29c800f3a4c25"),
        Vector(counting, VaultNetwork.BITCOIN, VaultLevel.LEVEL_72, "bc1q49lgsep6cq9z3w56myy5vyt4n6jzw7p9uk033hepkv957gud625qh4pgu3", "d7595d63d4e81f5e42c9af161b45f4e541ff059a03e2cb4535d122118f6dcf2d"),
        Vector(counting, VaultNetwork.BITCOIN, VaultLevel.LEVEL_80, "bc1qg4u5skttw796qnhct2ht75fxqnc79r7zaj8mus0p3wu9963l64tqr65u8h", "f30e7618a1267e01831c21b831b738edc0df9c211051dc21c86d9270644108ca"),
        Vector(counting, VaultNetwork.SIGNET, VaultLevel.LEVEL_64, "tb1qxvdgeeceatkvp823s2j55nhak6hjy908c69ae9rpm9qn5smeydysxz7kl0", "9bbb0df17d6e53625b7c94c0d0c27b03eab3bc3eed6e33bcdfd2953b47649e2d"),
        Vector(counting, VaultNetwork.SIGNET, VaultLevel.LEVEL_72, "tb1q984kva6ukf3yp29edrq3e8vypk055amw4dvtyl726hznpxmcsh4swyyss3", "05b37058ebbd71cec9d005cc8b33801851328ace27ed7437ae3c69ec2e82e158"),
        Vector(counting, VaultNetwork.SIGNET, VaultLevel.LEVEL_80, "tb1q0vnsms2rtjpr2eg3pdj9zm5ctludllpru4yufq6m7922x9chnumqc854s5", "4637a175fb0e7c8b84c27930c2b6dd7b8a23db3f402fbb0ca24dfdb109c1cb8c"),
        Vector(counting, VaultNetwork.REGTEST, VaultLevel.LEVEL_64, "bcrt1qnvdft5j8yxn2jlad7z9f6gywh2smjj88j0afxlhtvhke0vkg864q0r9ve4", "328e6473c21f10c8f7588a4b09c268041a62cfcf4d25a0b5b225db6bc13f1b18"),
        Vector(counting, VaultNetwork.REGTEST, VaultLevel.LEVEL_72, "bcrt1qall8yrzqkrgmjr9xyj3ja9j4ycwrz8p5sn5gej45qz6ats6vl04s4ukgua", "1953f9243e898fc95b0273c7f7d7019a4fe776e89c10c090d0fe69598b8410a2"),
        Vector(counting, VaultNetwork.REGTEST, VaultLevel.LEVEL_80, "bcrt1q78g2znq2zuatxugna0v3w9prwycn0yfjl6z4y6cf0y2a0y87hu8szjr5ry", "2c735e2afa91f2e1cc3c527fd05c1cb929ad1ed10535ac906ad348bbf1fadf5c"),
        Vector(ones, VaultNetwork.BITCOIN, VaultLevel.LEVEL_64, "bc1qxd62wfeffyyzfemsers629q9w746y7n0r7eg5shju6yxrtgddv2qlp29vf", "23c338f467824440b5a74f005ba9eec5af7a32f4ba2532bd45f497d0d44fb967"),
        Vector(ones, VaultNetwork.BITCOIN, VaultLevel.LEVEL_72, "bc1qm40d9l8572kru2vntpwuyymmmu6lyug4qmkxadt4zmhdmcqaqfhq4c7yg8", "1f3546465d1172a7d3f0e576a85212a9e2f2c0e87822d13c54af47decce03165"),
        Vector(ones, VaultNetwork.BITCOIN, VaultLevel.LEVEL_80, "bc1q73s2mmfsdng3eeddafycf64nc8mnvh24gawmx0fv8cpsrj05fl3qc7ld4j", "1b4b337b92f19c5241678aa44d8249376665dcc987f00e0d1f2774d11a1746d7"),
        Vector(ones, VaultNetwork.SIGNET, VaultLevel.LEVEL_64, "tb1q447ms97el8zchwextzm4x0yfwx56tmgqgg9szylpdyka003shz0se579je", "85fe7b918aebceee9b4abd52b380241a3490a39f0fbe6cc5c9bf2fd2bf198967"),
        Vector(ones, VaultNetwork.SIGNET, VaultLevel.LEVEL_72, "tb1qh68glsj8hja8lwaxtd32nggd99jtvx7nn7fcsd88kdlje06l6p7sews7f9", "9da1574d067b69a27a95d06fd4b1c0d50db1f1c5deb4179085df4cb4f83fd5bf"),
        Vector(ones, VaultNetwork.SIGNET, VaultLevel.LEVEL_80, "tb1qqw7vy9pweqq8dv8ufr4nw6k3qhpy7hp0gsd3h7u9wtz8a8j4tm9syteqqk", "e6fd6cbcbd3276300c861e5a52573e0fb724b77de0cd72a6e8e180fc23d94d64"),
        Vector(ones, VaultNetwork.REGTEST, VaultLevel.LEVEL_64, "bcrt1qm68d58676z2jvn8sy2gpch7608ef755jjntnl26ycud7p3tj99wss8g8tv", "0c52669d41fed683b1282300cca720f5aff727de5de933fc57351d7e7064911d"),
        Vector(ones, VaultNetwork.REGTEST, VaultLevel.LEVEL_72, "bcrt1qy6dkg2lwq3aypfh6tw6jx3ymxsvst6pdtjkfefyal9y5t942n7ws3msp6a", "c4e17a1b5d9a064b8850d7fc76f7674e92f1ddc619b90aefbfb340596d9f210b"),
        Vector(ones, VaultNetwork.REGTEST, VaultLevel.LEVEL_80, "bcrt1q9r55t3hzezwqhfhgmv5cfuyyh6vksp2kxuf0qxwm37zrwx4u08nqa6ec9c", "72ce0e019e084644cfdceac5f30c609c96ba0c17aac8e9ec9101546e1c254a56"),
    )

    /** Judged test 1: the same script, address and secrets as the iPhone engine for its pinned vectors. */
    @Test
    fun theSameEntropyGivesTheSameVaultAsOnIPhone() {
        assertEquals(18, vectors.size)
        for (vector in vectors) {
            val vault = Vault(vector.entropy, vector.level, vector.network)
            val name = "${vector.network.id} level ${vector.level.bits}"
            assertEquals(name, vector.address, vault.address)
            assertEquals(name, vector.secrets, fingerprint(vault))
        }
    }

    /** One vault in the open: entropy 00 01 ... 1f, level 72, on Bitcoin. */
    @Test
    fun oneVaultInDetail() {
        val vault = Vault(counting, VaultLevel.LEVEL_72, VaultNetwork.BITCOIN)
        assertEquals(79, vault.scalars.size)
        assertEquals("34e1c2b5764e3b5c304962e6eb0823c4c2875c1026ec1e6e2ef6e610f085aab6", vault.scalars[0].toHex64())
        assertEquals("395cf82265d12e4392608a6f32fe16a07ee81361d4351da447308c9c9310ddb8", vault.scalars[1].toHex64())
        assertEquals("13073d81a1a2ca75f92d958fb5c101dfd61d1bbe6e261d38b79e8da37fb0590c", vault.scalars[78].toHex64())
        assertEquals("8873b773dbba11ca4cc8a223825d1bfda0555cf18ea483a712289a7a0e2dbc74", vault.ordinarySecretKey.toHex())
        assertEquals("032e9e0a5175f78e7d79596cd4c3dfcae59858b5a12abcd5427407bf0ee4a98462", vault.ordinaryPublicKey.toHex())
        assertEquals("cd4e4ef4b374da1260e9424dad702252fa066814", vault.commitments[0].toHex())
        assertEquals("a97e88643ac00a28ba9ad9094611759ea4277825e59f18df21b30b4f238dd2a8", Hash.sha256(vault.script).toHex())
        assertEquals(1_985, vault.script.size)
        assertEquals(1_985, vault.witnessScript.size)
        assertEquals("0020a97e88643ac00a28ba9ad9094611759ea4277825e59f18df21b30b4f238dd2a8", vault.scriptPubKey.toHex())
        assertEquals("bc1q49lgsep6cq9z3w56myy5vyt4n6jzw7p9uk033hepkv957gud625qh4pgu3", vault.address)
    }

    /**
     * The derivation written a second time, in Python with only its standard
     * library (fixtures/derivation-reference.py, the iPhone engine's own
     * file), gives the same secrets, for entropy nobody chose.
     */
    @Test
    fun aSecondImplementationAgrees() {
        External.requirePython()
        val random = SecureRandom()
        val cases = ArrayList<Triple<ByteArray, VaultNetwork, VaultLevel>>()
        cases.add(Triple(counting, VaultNetwork.BITCOIN, VaultLevel.LEVEL_72))
        cases.add(Triple(ones, VaultNetwork.REGTEST, VaultLevel.LEVEL_80))
        repeat(10) {
            val entropy = ByteArray(32).also { random.nextBytes(it) }
            cases.add(Triple(entropy, VaultNetwork.entries[random.nextInt(3)], VaultLevel.entries[random.nextInt(3)]))
        }
        External.withScratchFolder { folder ->
            val script = Fixtures.copyTo("derivation-reference.py", folder)
            for ((entropy, network, level) in cases) {
                val vault = Vault(entropy, level, network)
                val output = External.run(listOf("python3", "-B", script.path, entropy.toHex(), network.id, level.bits.toString()))
                assertEquals(output.error, 0, output.status)
                val fields = output.out.trim().split(" ")
                assertEquals(listOf(fingerprint(vault), vault.scalars[0].toHex64(), vault.ordinarySecretKey.toHex()), fields)
            }
        }
    }

    @Test
    fun everyVaultKeepsTheSetupRule() {
        val random = SecureRandom()
        val limit = ShortSignature.limit(59)
        assertEquals(powerOfTwo(247) - BigInteger.ONE, limit)
        val twice = limit + limit
        val cellsOfTheFirstScalar = HashSet<Int>()

        for (round in 0 until 60) {
            val entropy = ByteArray(32).also { random.nextBytes(it) }
            val level = VaultLevel.entries[round % 3]
            val vault = Vault(entropy, level, VaultNetwork.BITCOIN)
            assertTrue(Derivation.keepsSetupRule(vault.scalars, vault.layout))

            // Stated on its own: low s, above L, and every pair more than 2L apart, also across zero and q / 2.
            val sorted = vault.scalars.sorted()
            assertTrue(sorted.first() > limit)
            assertTrue(sorted.last() <= Scalar.half)
            for (i in 1 until sorted.size) assertTrue(sorted[i] - sorted[i - 1] > twice)
            assertTrue(sorted.first() + sorted.first() > twice)                          // +s and -s of the smallest
            assertTrue(Scalar.order - sorted.last() - sorted.last() > twice)             // +s and -s of the largest

            // Each scalar in a cell of its own, with more than 2^200 values to itself.
            val cells = Derivation.Cells(vault.layout)
            assertTrue(cells.room.bitLength() > 200)
            val cellOf = vault.scalars.map { ((it - cells.low) / cells.width).intValueExact() }
            assertEquals((0 until 79).toSet(), cellOf.toSet())
            for ((k, scalar) in vault.scalars.withIndex()) {
                val floor = cells.floor(cellOf[k])
                assertTrue(scalar >= floor && scalar - floor < cells.room)
            }
            cellsOfTheFirstScalar.add(cellOf[0])

            // Every opening is a 60-byte signature with the fixed r and a low s; every commitment is its HASH160.
            assertTrue(vault.openings.all { it.size == 60 })
            assertEquals(79, vault.commitments.map { it.toHex() }.toSet().size)
            for ((k, opening) in vault.openings.withIndex()) {
                assertEquals(Hash.hash160(opening).toHex(), vault.commitments[k].toHex())
            }
        }
        // The order is secret: over 60 vaults the first scalar lands in many different cells.
        assertTrue(cellsOfTheFirstScalar.size > 30)
    }

    @Test
    fun levelAndNetworkChangeEverySecret() {
        val seen = HashSet<BigInteger>()
        val keys = HashSet<String>()
        val addresses = HashSet<String>()
        for (network in VaultNetwork.entries) {
            for (level in VaultLevel.entries) {
                val vault = Vault(counting, level, network)
                for (scalar in vault.scalars) assertTrue("a scalar is shared between two vaults", seen.add(scalar))
                assertTrue(keys.add(vault.ordinarySecretKey.toHex()))
                assertTrue(addresses.add(vault.address))
            }
        }
        assertEquals(9 * 79, seen.size)
        // One bit of entropy changes everything too.
        val other = counting.copyOf()
        other[31] = (other[31].toInt() xor 1).toByte()
        val changed = Vault(other, VaultLevel.LEVEL_72, VaultNetwork.BITCOIN)
        assertTrue(changed.scalars.none { it in seen })
    }

    @Test
    fun secretsThatBreakTheSetupRuleAreRefused() {
        val vault = Vault(counting, VaultLevel.LEVEL_72, VaultNetwork.REGTEST)
        fun make(scalars: List<BigInteger>, key: ByteArray = vault.ordinarySecretKey) =
            Vault(scalars, key, vault.layout, VaultLevel.LEVEL_72, VaultNetwork.REGTEST)

        // The secrets as they are make the same vault again.
        assertEquals(vault.address, make(vault.scalars).address)

        // Two scalars within 2L of each other.
        var scalars = vault.scalars.toMutableList()
        scalars[5] = scalars[9] + BigInteger.valueOf(1_000)
        expectError<VaultError.SecretsBreakTheSetupRule> { make(scalars) }
        // A scalar not above L, and one above (q - 1) / 2.
        scalars = vault.scalars.toMutableList()
        scalars[0] = BigInteger.valueOf(12_345)
        expectError<VaultError.SecretsBreakTheSetupRule> { make(scalars) }
        scalars = vault.scalars.toMutableList()
        scalars[0] = Scalar.half + BigInteger.ONE
        expectError<VaultError.SecretsBreakTheSetupRule> { make(scalars) }
        // One scalar too few.
        expectError<VaultError.SecretsBreakTheSetupRule> { make(vault.scalars.dropLast(1)) }
        // An ordinary key that is no key.
        expectError<VaultError.SecretsBreakTheSetupRule> { make(vault.scalars, ByteArray(32)) }
        expectError<VaultError.SecretsBreakTheSetupRule> { make(vault.scalars, ByteArray(31) { 1 }) }
    }
}
