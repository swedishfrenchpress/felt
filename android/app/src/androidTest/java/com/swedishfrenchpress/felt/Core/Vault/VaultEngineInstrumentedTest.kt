package com.swedishfrenchpress.felt.Core.Vault

import android.os.Build
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import com.swedishfrenchpress.felt.vaultkit.Vault
import com.swedishfrenchpress.felt.vaultkit.VaultDestination
import com.swedishfrenchpress.felt.vaultkit.VaultEntropy
import com.swedishfrenchpress.felt.vaultkit.VaultFunding
import com.swedishfrenchpress.felt.vaultkit.VaultLevel
import com.swedishfrenchpress.felt.vaultkit.VaultNetwork
import com.swedishfrenchpress.felt.vaultkit.VaultSpend
import com.swedishfrenchpress.felt.vaultkit.VaultSpendOptions

/**
 * The vault's engine on Android itself. Its own tests run on a computer's
 * JVM (`android/vaultkit`); these hold it to the same pinned answers on the
 * Android runtime, with the native code the app packs: the curve library for
 * phones and the search kernel built by the NDK.
 *
 * The answers are the iPhone engine's, from the engine's own fixture file
 * (`android/vaultkit/src/test/resources/fixtures/swift-spends.json`), which
 * the test APK carries as an asset. Nothing here needs a network.
 */
@RunWith(AndroidJUnit4::class)
class VaultEngineInstrumentedTest {
    @After
    fun backToTheBestKernel() {
        System.clearProperty(KERNEL_PROPERTY)
    }

    /** The 12 words give the pinned 32 bytes: the same on Android as on iPhone and in Python. */
    @Test
    fun thePinnedWordsGiveThePinnedBytes() {
        val abandon = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
        val legal = "legal winner thank year wave sausage worth useful legal winner thank yellow"
        val zoo = "zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo wrong"
        val vectors = listOf(
            Triple(abandon, VaultNetwork.BITCOIN to 0, "25bad1e091111ceac4fc7ce6aa958f8c58ad3b9133b9dd99acd029ab787f5612"),
            Triple(abandon, VaultNetwork.BITCOIN to 1, "17743c0776a45f13a239ba73fd820777263ca1548ea03c5973a9462bc1aad4f8"),
            Triple(abandon, VaultNetwork.SIGNET to 0, "2ef0d37107a89d0a9fe99bb6f8b17c91882d940190ad739743f45658134f2b8d"),
            Triple(abandon, VaultNetwork.REGTEST to 0, "242ea5b677552203b190b27b9ab4a8dd0f113ca034996a69edfdea513ca4c404"),
            Triple(abandon, VaultNetwork.REGTEST to 7, "d584e1e222a4bc9c28a93d43c190fa617770ba6508fac3adf151ad186c0760cc"),
            Triple(legal, VaultNetwork.BITCOIN to 0, "ae83ca99e4f5bfa7dc2f3145e9b76a055606de10445fb27077c08e2c4f3a8338"),
            Triple(legal, VaultNetwork.SIGNET to 2, "6050feda192742c3516f2e070041dd52659101df3f18eada1144f00460b7a95b"),
            Triple(legal, VaultNetwork.REGTEST to 10, "a67afeea62deb2a2bb1716b08a40bf5f93348cb6628a6f6c8e8200d7ff3003fb"),
            Triple(zoo, VaultNetwork.BITCOIN to 0, "ff0d75d31abe42e9f74ae26d5c7e2932e5ce1063f7ec1c0cd0f3bb9a842112af"),
            Triple(zoo, VaultNetwork.BITCOIN to 123_456, "12745d1cff011a35f836bf73f28bfa2fb42a7c2cc75f25ed9ffed71765e66e3b"),
        )
        for ((words, where, expected) in vectors) {
            val (network, index) = where
            assertEquals("${network.id}/$index", expected, VaultEntropy.fromWords(words, network, index).toHex())
        }
        // However the words were typed.
        assertEquals(
            "25bad1e091111ceac4fc7ce6aa958f8c58ad3b9133b9dd99acd029ab787f5612",
            VaultEntropy.fromWords("  Abandon ABANDON abandon abandon\tabandon abandon abandon abandon abandon abandon abandon\n about ", VaultNetwork.BITCOIN, 0).toHex(),
        )
    }

    /** A vault made here from pinned bytes has the address the iPhone engine gives it, at every level. */
    @Test
    fun aVaultFromPinnedBytesHasTheIPhoneEnginesAddress() {
        val fixtures = Fixture.all()
        assertEquals(13, fixtures.size)
        for (fixture in fixtures) {
            val vault = fixture.vault()
            assertEquals(fixture.name, fixture.address, vault.address)
            assertEquals(fixture.name, 1_985, vault.witnessScript.size)
            assertEquals(fixture.name, fixture.spendVirtualSize, vault.spendVirtualSize(fixture.destination))
        }
        assertEquals(setOf(64, 72, 80), fixtures.map { it.level.bits }.toSet())
    }

    /** The native kernel is packed, loads, and the processor can run it. Skipped where it cannot. */
    @Test
    fun theNativeKernelIsThere() {
        assumeTrue("This processor has no SHA-256 instructions, or the library is not packed for it.", Vault.usesHardwareSha256)
        System.setProperty(KERNEL_PROPERTY, "kotlin")
        assertFalse("The property keeps the search on the Kotlin kernel", Vault.usesHardwareSha256)
    }

    /** Level 64 searched in full on the kernel written in Kotlin: the iPhone engine's bytes. */
    @Test
    fun level64SearchesOnTheKotlinKernelGiveTheIPhoneEnginesSpends() {
        System.setProperty(KERNEL_PROPERTY, "kotlin")
        assertFalse(Vault.usesHardwareSha256)
        val searched = searchEvery(Fixture.all().filter { it.level == VaultLevel.LEVEL_64 })
        assertEquals(6, searched)
    }

    /** Level 64 searched in full on the native kernel: the iPhone engine's bytes. */
    @Test
    fun level64SearchesOnTheNativeKernelGiveTheIPhoneEnginesSpends() {
        assumeTrue("No native kernel on this device.", Vault.usesHardwareSha256)
        val searched = searchEvery(Fixture.all().filter { it.level == VaultLevel.LEVEL_64 })
        assertEquals(6, searched)
    }

    /** Level 72, the app's level, searched in full on the native kernel: 114 million tries in all. */
    @Test
    fun level72SearchesOnTheNativeKernelGiveTheIPhoneEnginesSpends() {
        assumeTrue("No native kernel on this device.", Vault.usesHardwareSha256)
        val searched = searchEvery(Fixture.all().filter { it.level == VaultLevel.LEVEL_72 })
        assertEquals(6, searched)
    }

    /** Level 72 on the Kotlin kernel, for the two fixtures whose spend lies nearest: 5.6 million tries. */
    @Test
    fun level72SearchesOnTheKotlinKernelGiveTheIPhoneEnginesSpends() {
        System.setProperty(KERNEL_PROPERTY, "kotlin")
        val nearest = Fixture.all().filter { it.level == VaultLevel.LEVEL_72 }.sortedBy { it.tries }.take(2)
        assertTrue(nearest.all { it.tries < 4_000_000uL })
        assertEquals(2, searchEvery(nearest))
    }

    /**
     * Not a test of correctness: tries a second on this device, on each
     * kernel, written to the log under the tag VaultEngine. Runs only when
     * asked: `-e vaultSpeed 1`.
     */
    @Test
    fun speedOfBothKernels() {
        assumeTrue(
            "Speed is measured only with -e vaultSpeed 1.",
            InstrumentationRegistry.getArguments().getString("vaultSpeed") == "1",
        )
        val cores = Runtime.getRuntime().availableProcessors()
        Log.i(TAG, "SPEED device: ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.SUPPORTED_ABIS.first()}, $cores cores")
        for (kernel in listOf("kotlin", "native")) {
            if (kernel == "kotlin") System.setProperty(KERNEL_PROPERTY, "kotlin") else System.clearProperty(KERNEL_PROPERTY)
            if (kernel == "native" && !Vault.usesHardwareSha256) {
                Log.i(TAG, "SPEED native kernel: not on this device")
                continue
            }
            // Lets the runtime compile the loop before anything is timed.
            Vault.measureSearchSpeed(seconds = 3.0)
            for (threads in listOf(1, cores).distinct()) {
                val runs = (0 until 3).map { Vault.measureSearchSpeed(seconds = 4.0, threads = threads) }
                Log.i(
                    TAG,
                    "SPEED $kernel kernel, $threads thread(s): " +
                        runs.joinToString(", ") { String.format(Locale.ROOT, "%.3f", it / 1e6) } +
                        " million tries a second (three runs of 4 s)",
                )
            }
        }
    }

    private fun searchEvery(fixtures: List<Fixture>): Int {
        for (fixture in fixtures) {
            val vault = fixture.vault()
            val started = System.nanoTime()
            val spend = vault.spend(fixture.funding(vault), fixture.destination, fixture.fee, fixture.options)
            val seconds = (System.nanoTime() - started) / 1e9
            Log.i(
                TAG,
                "SEARCH ${fixture.name}: ${spend.tries} tries in ${String.format(Locale.ROOT, "%.2f", seconds)} s " +
                    "on the ${if (Vault.usesHardwareSha256) "native" else "kotlin"} kernel",
            )
            fixture.assertIs(spend)
            // The engine's own check of the finished bytes, asked for again.
            vault.check(spend.rawTransaction, fixture.funding(vault), fixture.destination, fixture.fee, fixture.options)
        }
        return fixtures.size
    }

    /** One request and the spend the iPhone engine found for it. */
    private class Fixture(private val json: JsonObject) {
        val name: String get() = string("name")
        val level: VaultLevel get() = checkNotNull(VaultLevel.of(long("level").toInt()))
        val network: VaultNetwork get() = checkNotNull(VaultNetwork.of(string("network")))
        val address: String get() = string("address")
        val fee: ULong get() = long("fee").toULong()
        val tries: ULong get() = long("tries").toULong()
        val spendVirtualSize: Int get() = long("spendVirtualSize").toInt()
        val options: VaultSpendOptions
            get() = VaultSpendOptions(minimumFeeRate = json.getValue("minimumFeeRate").jsonPrimitive.content.toDouble())
        val destination: VaultDestination
            get() = stringOrNull("toAddress")?.let { VaultDestination.Address(it) }
                ?: VaultDestination.ScriptPubKey(string("toScript").hexToBytes())

        fun vault(): Vault = Vault(string("entropy").hexToBytes(), level, network)

        fun funding(vault: Vault): VaultFunding {
            val transaction = stringOrNull("fundingTransaction")
            val funding = if (transaction != null) {
                VaultFunding.fromTransaction(transaction.hexToBytes(), vault)
            } else {
                VaultFunding.of(string("fundingTxid"), long("fundingVout").toUInt(), long("amount").toULong())
            }
            assertEquals(name, string("fundingTxid"), funding.txid)
            assertEquals(name, long("amount").toULong(), funding.amount)
            return funding
        }

        fun assertIs(spend: VaultSpend) {
            assertEquals("$name: the transaction", string("spend"), spend.rawTransactionHex)
            assertEquals("$name: the id", string("txid"), spend.txid)
            assertEquals("$name: the try", tries, spend.tries)
            assertEquals("$name: the locktime", long("locktime").toUInt(), spend.locktime)
            assertEquals("$name: the sequence number", long("sequence").toUInt(), spend.sequence)
            assertEquals("$name: the virtual size", long("virtualSize").toInt(), spend.virtualSize)
            assertEquals("$name: the amount paid", long("amountPaid").toULong(), spend.amountPaid)
            assertEquals("$name: the fee", fee, spend.fee)
            assertEquals("$name: the arrangements", 120, spend.arrangements)
        }

        private fun string(key: String): String = json.getValue(key).jsonPrimitive.content
        private fun stringOrNull(key: String): String? = json[key]?.jsonPrimitive?.content
        private fun long(key: String): Long = json.getValue(key).jsonPrimitive.long

        companion object {
            fun all(): List<Fixture> {
                // The test APK's own assets, not the app's.
                val text = InstrumentationRegistry.getInstrumentation().context.assets
                    .open("fixtures/swift-spends.json").bufferedReader().use { it.readText() }
                return Json.parseToJsonElement(text).jsonArray.map { Fixture(it.jsonObject) }
            }
        }
    }

    private companion object {
        const val TAG = "VaultEngine"

        /** The engine's switch that keeps the search on its Kotlin kernel. */
        const val KERNEL_PROPERTY = "vaultkit.kernel"

        fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

        fun String.hexToBytes(): ByteArray {
            require(length % 2 == 0) { "not hex" }
            return ByteArray(length / 2) { substring(2 * it, 2 * it + 2).toInt(16).toByte() }
        }
    }
}
