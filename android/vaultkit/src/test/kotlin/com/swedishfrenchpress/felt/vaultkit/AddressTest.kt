package com.swedishfrenchpress.felt.vaultkit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.security.SecureRandom

/**
 * A spend pays the script the engine reads out of an address, so reading
 * addresses has to be exact. Beyond the examples of the standards
 * (PrimitivesTest), the reader is held here against a writer that shares
 * nothing with it: the one in felt's dev/pqsb/read-spend.py, in Python.
 */
class AddressTest {
    private val random = SecureRandom()

    private fun bytes(count: Int) = ByteArray(count).also { random.nextBytes(it) }

    /** Scripts of the five kinds nodes relay to, and the name read-spend.py has for each network. */
    private fun scripts(): List<ByteArray> = listOf(
        bytesOf(0x76, 0xa9, 0x14, bytes(20), 0x88, 0xac),
        bytesOf(0xa9, 0x14, bytes(20), 0x87),
        bytesOf(0x00, 0x14, bytes(20)),
        bytesOf(0x00, 0x20, bytes(32)),
        bytesOf(0x51, 0x20, bytes(32)),
    )

    private val theirName = mapOf(VaultNetwork.BITCOIN to "main", VaultNetwork.SIGNET to "test", VaultNetwork.REGTEST to "regtest")

    @Test
    fun addressesWrittenByAnotherProgramAreReadBackToTheSameScript() {
        val reader = External.spendReader()
        val cases = ArrayList<Pair<VaultNetwork, ByteArray>>()
        for (network in VaultNetwork.entries) {
            repeat(8) { for (script in scripts()) cases.add(network to script) }
            // Hashes that begin with zero bytes: base58 writes each as a 1.
            cases.add(network to bytesOf(0x76, 0xa9, 0x14, ByteArray(3), bytes(17), 0x88, 0xac))
            cases.add(network to bytesOf(0xa9, 0x14, ByteArray(20), 0x87))
        }
        External.withScratchFolder { folder ->
            val program = File(folder, "addresses.py")
            program.writeText(
                """
                import importlib.util, sys
                spec = importlib.util.spec_from_file_location('reader', sys.argv[1])
                reader = importlib.util.module_from_spec(spec)
                spec.loader.exec_module(reader)
                for line in sys.stdin.read().split():
                    network, script = line.split(':')
                    print(reader.address_of(bytes.fromhex(script), network))
                """.trimIndent(),
            )
            val input = cases.joinToString("\n") { (network, script) -> "${theirName[network]}:${script.toHex()}" }
            val output = External.run(listOf("python3", "-B", program.path, reader.path), input = input)
            assertEquals(output.error, 0, output.status)
            val addresses = output.out.trim().split("\n")
            assertEquals(cases.size, addresses.size)

            for ((i, case) in cases.withIndex()) {
                val (network, script) = case
                val address = addresses[i]
                assertEquals("$address on ${network.id}", script.toHex(), Address.scriptPubKey(address, network).toHex())
                assertNotNull(OutputKind.of(Address.scriptPubKey(address, network)))
                // One character changed is never another address.
                val at = address.length - 1 - random.nextInt(6)
                val other = if (address[at] == 'q') 'p' else 'q'
                val damaged = address.substring(0, at) + other + address.substring(at + 1)
                try {
                    val read = Address.scriptPubKey(damaged, network)
                    throw AssertionError("$damaged was read as ${read.toHex()}")
                } catch (expected: VaultError) {
                }
                // An address of another network is refused. Signet and regtest share their base58 addresses.
                for (elsewhere in VaultNetwork.entries.filter { it != network }) {
                    val base58 = Address.decodeSegwit(address) == null
                    if (base58 && network != VaultNetwork.BITCOIN && elsewhere != VaultNetwork.BITCOIN) continue
                    expectError<VaultError.AddressOnAnotherNetwork>("$address on ${elsewhere.id}") { Address.scriptPubKey(address, elsewhere) }
                }
            }
            println("${cases.size} addresses written by read-spend.py are read back to the script they were written from")
        }
    }

    @Test
    fun whatIsNotAnAddressIsRefused() {
        for (text in listOf("", " ", "bc1", "bc1q", "1", "hello", "bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4 ", " bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4")) {
            expectError<VaultError.AddressNotUnderstood>("\"$text\"") { Address.scriptPubKey(text, VaultNetwork.BITCOIN) }
        }
        // A witness program of a version nodes do not relay to yet is an address, but not a destination.
        val future = Address.segwit("bc", 2, bytes(32))
        assertNull(OutputKind.of(Address.scriptPubKey(future, VaultNetwork.BITCOIN)))
        val vault = Vault(testEntropy(81), VaultLevel.LEVEL_64, VaultNetwork.BITCOIN)
        val funding = VaultFunding.of("ab".repeat(32), 0u, 50_000uL)
        expectError<VaultError.DestinationNotStandard> { vault.spend(funding, VaultDestination.Address(future), 2_200uL) }
    }
}
