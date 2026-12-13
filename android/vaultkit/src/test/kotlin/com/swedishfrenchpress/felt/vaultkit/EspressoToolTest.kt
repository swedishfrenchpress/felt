package com.swedishfrenchpress.felt.vaultkit

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Tests against Espresso's tools themselves, used from the outside. They are
 * skipped when the tools are not installed (PQSB_HOME, default ~/Documents/GitHub/PQSB).
 */
class EspressoToolTest {
    /**
     * Judged test 1, live: fresh lock files from their tool at each level on
     * each network; the Kotlin engine given the same secrets builds the
     * identical script and address.
     */
    @Test
    fun sameBytesAsFreshLocksFromTheirTool() {
        val tools = External.pqsbTools()
        var compared = 0
        External.withScratchFolder { folder ->
            for (level in VaultLevel.entries) {
                for (network in listOf("regtest", "main", "signet")) {
                    val file = File(folder, "lock-${level.bits}-$network.json")
                    val made = External.run(
                        listOf("python3", "-B", "-m", "qsb2", "p2wsh", "new", file.path, "--network", network, "--level", level.bits.toString()),
                        directory = tools,
                    )
                    assertEquals(made.error, 0, made.status)

                    val text = file.readText()
                    val vault = vaultFromLockFile(text)
                    val what = "level ${level.bits} on $network"
                    assertEquals("$what: script", Json.parseToJsonElement(text).jsonObject.string("script"), vault.script.toHex())
                    assertEquals(level, vault.level)
                    assertEquals(network, vault.network.lockFileName)
                    // Their tool prints the address to fund.
                    assertTrue("$what: ${vault.address} is not in: ${made.out}", made.out.contains(vault.address))
                    // And the engine writes their file back with the same secrets and script.
                    val again = vaultFromLockFile(String(vault.exportLockFile(), Charsets.UTF_8))
                    assertEquals(vault.address, again.address)
                    assertEquals(vault.scalars, again.scalars)
                    compared += 1
                }
            }
        }
        assertEquals(VaultNetwork.entries.size * VaultLevel.entries.size, compared)
        println("the same script and address as $compared fresh locks from Espresso's tool")
    }

    /**
     * Judged test 6, the way out: a vault made by the Kotlin engine from
     * entropy is exported in their lock-file format, spent by their
     * `p2wsh spend`, and the result is accepted by Bitcoin Core's consensus library.
     */
    @Test
    fun theirToolSpendsAVaultKitVault() {
        val tools = External.pqsbTools()
        External.verifier()
        for ((level, seed) in listOf(VaultLevel.LEVEL_64 to 31, VaultLevel.LEVEL_64 to 32)) {
            val test = Case.make(level, seed)
            External.withScratchFolder { folder ->
                val lockFile = File(folder, "LOCK.json").also { it.writeBytes(test.vault.exportLockFile()) }
                val fundingFile = File(folder, "FUND.hex").also { it.writeText(test.fundingTransaction.toHex()) }

                val spent = External.run(
                    listOf(
                        "python3", "-B", "-m", "qsb2", "p2wsh", "spend", lockFile.path,
                        "--outpoint", "${test.funding.txid}:${test.funding.vout}", "--amount", "${test.funding.amount}",
                        "--to", TEST_DESTINATION, "--fee", "2200", "--funding", fundingFile.path,
                    ),
                    directory = tools,
                )
                assertEquals(spent.out + spent.error, 0, spent.status)

                val raw = hex(File(folder, "LOCK.spend.hex").readText().filter { !it.isWhitespace() })
                val script = test.vault.scriptPubKey
                assertTrue("level ${level.bits}", External.consensusAccepts(raw, script, test.funding.amount))
                assertFalse(External.consensusAccepts(payingLess(raw), script, test.funding.amount))

                // The engine's own check agrees: it is a spend of this vault to this destination, leaving 120 arrangements.
                test.vault.check(raw, test.funding, test.destination, 2_200uL)
                val parsed = ParsedTransaction.parse(raw)
                println("their tool spent a Kotlin vault of level ${level.bits}: ${parsed.txid}, accepted by Bitcoin Core's consensus library and by the engine's own check")
            }
        }
    }
}
