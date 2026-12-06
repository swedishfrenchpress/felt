package com.swedishfrenchpress.felt.vaultkit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Judged test 3: a vault made by the Kotlin engine from entropy and spent by
 * the Kotlin engine is accepted by Bitcoin Core's consensus library, and
 * refused when it pays one satoshi less. The library is run through the
 * verifier of Espresso's PQSB tools, `qsb_verify`; the tests are skipped
 * when it is not built (PQSB_HOME, default ~/Documents/GitHub/PQSB).
 */
class ConsensusTest {
    @Test
    fun bitcoinCoreAcceptsOurSpendsAndRefusesOneSatoshiLess() {
        External.verifier()
        val cases = listOf(Case.make(VaultLevel.LEVEL_64, seed = 21), Case.make(VaultLevel.LEVEL_64, seed = 22), Case.make(VaultLevel.LEVEL_72, seed = 115))
        for (test in cases) {
            val spend = test.vault.spend(test.funding, test.destination, 2_200uL)
            val raw = spend.rawTransaction
            val script = test.vault.scriptPubKey
            val level = "level ${test.vault.level.bits}"

            assertTrue(level, External.consensusAccepts(raw, script, 50_000uL))
            assertFalse("$level: one satoshi less", External.consensusAccepts(payingLess(raw), script, 50_000uL))
            assertFalse("$level: another amount in the vault", External.consensusAccepts(raw, script, 50_001uL))
            println("Bitcoin Core's consensus library accepts the $level spend ${spend.txid}, found at try ${spend.tries}, and refuses it one satoshi less")
        }
    }

    /**
     * The spends pinned from the iPhone engine, which the Kotlin engine
     * returns byte for byte, are accepted too: all thirteen, on three
     * networks, to five kinds of address, at three levels.
     */
    @Test
    fun bitcoinCoreAcceptsEveryPinnedSpend() {
        External.verifier()
        var accepted = 0
        for (fixture in SwiftSpend.all()) {
            val script = fixture.vault.scriptPubKey
            assertTrue(fixture.name, External.consensusAccepts(fixture.spend, script, fixture.amount))
            assertFalse(fixture.name, External.consensusAccepts(payingLess(fixture.spend), script, fixture.amount))
            accepted += 1
        }
        assertEquals(13, accepted)
    }

    /**
     * The same through felt's own reader (dev/pqsb/read-spend.py), which
     * parses both transactions itself, checks where the spend pays, and runs
     * the consensus library on the spend and on the spend changed by one satoshi.
     */
    @Test
    fun feltsReaderPassesOurSpends() {
        val reader = External.spendReader()
        External.verifier()
        for (fixture in SwiftSpend.all().filter { it.name == "64 regtest, coin from the funding transaction, to a P2WPKH address" || it.name == "72 regtest, fourth" }) {
            // Found here, by this engine's own search.
            val spend = fixture.vault.spend(fixture.funding, fixture.destination, fixture.fee, fixture.options)
            External.withScratchFolder { folder ->
                val fundingFile = File(folder, "FUND.hex").also { it.writeText(fixture.json.string("fundingTransaction")) }
                val spendFile = File(folder, "SPEND.hex").also { it.writeText(spend.rawTransactionHex) }

                val output = External.run(listOf("python3", "-B", reader.path, fundingFile.path, spendFile.path, "--expect", TEST_DESTINATION, "--network", "regtest"))
                val text = output.out + output.error
                assertEquals(text, 0, output.status)
                assertTrue(text, output.out.contains("Every check passed"))
                assertTrue(text, output.out.contains("Bitcoin Core's consensus code accepts it"))
                assertTrue(text, output.out.contains("Changed to pay 1 sat less, the same unlocking data is refused"))
                assertTrue(text, output.out.contains(spend.txid))
                assertFalse(text, output.out.contains("NO "))

                // The reader refuses it when told to expect another address.
                val other = External.run(
                    listOf("python3", "-B", reader.path, fundingFile.path, spendFile.path, "--expect", "bcrt1qrp33g0q5c5txsp9arysrx4k6zdkfs4nce4xj0gdcccefvpysxf3qzf4jry", "--network", "regtest"),
                )
                assertNotEquals(0, other.status)

                // And one satoshi less, handed to the reader as if it were the spend, is refused as a whole.
                File(folder, "LESS.hex").writeText(payingLess(spend.rawTransaction).toHex())
                val less = External.run(listOf("python3", "-B", reader.path, fundingFile.path, File(folder, "LESS.hex").path, "--expect", TEST_DESTINATION, "--network", "regtest"))
                assertNotEquals(less.out, 0, less.status)
                assertTrue(less.out, less.out.contains("REFUSES"))
            }
            println("felt's reader and Bitcoin Core's consensus library pass the level ${fixture.level.bits} spend ${spend.txid}")
        }
    }
}
