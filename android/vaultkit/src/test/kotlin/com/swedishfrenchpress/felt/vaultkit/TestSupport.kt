package com.swedishfrenchpress.felt.vaultkit

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.fail
import org.junit.Assume
import java.io.File
import java.math.BigInteger
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/**
 * Skips the test, and says why where the person running the tests sees it,
 * unless the condition holds.
 */
fun skipUnless(message: String, condition: Boolean) {
    if (!condition) println(message)
    Assume.assumeTrue(message, condition)
}

/** A fixed regtest address to pay in tests: BIP 173's example key hash. */
const val TEST_DESTINATION = "bcrt1qw508d6qejxtdg4y5r3zarvary0c5xw7kygt080"

/** The same test entropy as the iPhone engine's tests: byte i is 7 i + seed. */
fun testEntropy(seed: Int): ByteArray = ByteArray(32) { (it * 7 + seed).toByte() }

fun hex(text: String): ByteArray = hexToBytes(text) ?: throw IllegalArgumentException("not hex: $text")

/** A made-up transaction with one output paying `script`: all a test needs to "fund" a vault offline. */
fun fabricatedFunding(script: ByteArray, amount: ULong, salt: Int = 0): ByteArray = bytesOf(
    Wire.uint32(2u), 0x01,
    ByteArray(32) { (it + salt).toByte() }, Wire.uint32(0u), 0x00, Wire.uint32(0xffff_ffffu),
    0x01, Wire.uint64(amount), Wire.slice(script), Wire.uint32(0u),
)

/** A copy of a raw one-output transaction that pays `delta` satoshis less. */
fun payingLess(raw: ByteArray, delta: ULong = 1uL): ByteArray {
    val parsed = ParsedTransaction.parse(raw)
    require(parsed.outputs.size == 1)
    val old = Wire.uint64(parsed.outputs[0].value) + Wire.slice(parsed.outputs[0].script)
    val new = Wire.uint64(parsed.outputs[0].value - delta) + Wire.slice(parsed.outputs[0].script)
    // The serialized output appears once, right after the input.
    val at = (0..(raw.size - old.size)).first { raw.copyOfRange(it, it + old.size).contentEquals(old) }
    val copy = raw.copyOf()
    System.arraycopy(new, 0, copy, at, new.size)
    return copy
}

/** A copy of a raw transaction with input 0's witness replaced. */
fun replacingWitness(raw: ByteArray, witness: List<ByteArray>): ByteArray {
    val parsed = ParsedTransaction.parse(raw)
    require(parsed.inputs.size == 1 && parsed.outputs.size == 1)
    return SpendTransaction(
        parsed.inputs[0].outPoint, parsed.inputs[0].sequence, parsed.outputs[0].value, parsed.outputs[0].script, parsed.locktime,
    ).serialized(witness)
}

/** A vault made from test entropy, funded by a made-up transaction, with a plan to spend it. */
internal class Case(val vault: Vault, val fundingTransaction: ByteArray, val funding: VaultFunding, val plan: SpendPlan) {
    val destination: VaultDestination get() = VaultDestination.Address(TEST_DESTINATION)

    companion object {
        fun make(level: VaultLevel, seed: Int = 1, amount: ULong = 50_000uL, fee: ULong = 2_200uL): Case {
            val vault = Vault(testEntropy(seed), level, VaultNetwork.REGTEST)
            val transaction = fabricatedFunding(vault.scriptPubKey, amount, salt = seed)
            val funding = VaultFunding.fromTransaction(transaction, vault)
            val plan = SpendPlan(vault, funding, VaultDestination.Address(TEST_DESTINATION), fee, VaultSpendOptions())
            return Case(vault, transaction, funding, plan)
        }
    }
}

/** Runs a block that has to throw a VaultError of one kind, and hands the error back. */
inline fun <reified E : VaultError> expectError(what: String = "", block: () -> Unit): E {
    try {
        block()
    } catch (error: VaultError) {
        if (error is E) return error
        throw AssertionError("$what: expected ${E::class.simpleName}, got ${error::class.simpleName}: ${error.message}")
    }
    fail("$what: expected ${E::class.simpleName}, but nothing was refused")
    throw IllegalStateException()
}

/** The files in src/test/resources/fixtures. */
object Fixtures {
    fun text(name: String): String {
        val stream = Fixtures::class.java.getResourceAsStream("/fixtures/$name") ?: throw IllegalStateException("no fixture $name")
        return stream.use { String(it.readBytes(), Charsets.UTF_8) }
    }

    fun hexFile(name: String): ByteArray = hex(text(name).filter { !it.isWhitespace() })

    fun json(name: String): JsonArray = Json.parseToJsonElement(text(name)).jsonArray

    /** A copy of a fixture as a file, for a program outside the JVM. */
    fun copyTo(name: String, folder: File): File {
        val file = File(folder, name)
        file.writeText(text(name))
        return file
    }
}

fun JsonObject.string(key: String): String = getValue(key).jsonPrimitive.content
fun JsonObject.stringOrNull(key: String): String? = get(key)?.jsonPrimitive?.content
fun JsonObject.int(key: String): Int = getValue(key).jsonPrimitive.int
fun JsonObject.long(key: String): Long = getValue(key).jsonPrimitive.long
fun JsonObject.strings(key: String): List<String> = getValue(key).jsonArray.map { it.jsonPrimitive.content }
fun JsonObject.ints(key: String): List<Int> = getValue(key).jsonArray.map { it.jsonPrimitive.int }

/**
 * Reads a lock file of Espresso's tools, of one of the three levels VaultKit
 * builds. Only the tests need this: the app makes vaults from entropy.
 */
internal fun vaultFromLockFile(text: String): Vault {
    val lock = Json.parseToJsonElement(text).jsonObject
    require(lock.string("lock") == "p2wsh-pins") { "it is not a lock with pins" }
    val network = VaultNetwork.ofLockFileName(lock.string("network")) ?: throw IllegalArgumentException("its network is not one VaultKit knows")
    val limits = lock.ints("limits")
    val pins = lock.int("pins")
    val scalars = lock.strings("scalars").map { unsignedFromHex64(it) ?: throw IllegalArgumentException("a scalar is not 64 hex digits") }
    val key = hex(lock.string("key"))
    val layout = LockLayout(commitments = scalars.size, positions = limits.size, pins = pins, lengths = limits)
    val level = VaultLevel.of(layout) ?: throw IllegalArgumentException("its level is not 64, 72 or 80")
    val vault = Vault(scalars, key, layout, level, network)
    require(vault.script.toHex() == lock.string("script")) { "its script is not the one its secrets give" }
    return vault
}

/** One lock made and spent by Espresso's tool (fixtures/espresso-vectors.json). */
internal class EspressoVector(private val json: JsonObject) {
    val level: Int get() = json.int("level")
    val address: String get() = json.string("address")
    val lock: JsonObject get() = json.getValue("lock").jsonObject
    val funding: ByteArray get() = hex(json.string("funding"))
    val fundingTxid: String get() = json.string("funding_txid")
    val amount: ULong get() = json.long("amount").toULong()
    val to: String get() = json.string("to")
    val fee: ULong get() = json.long("fee").toULong()
    val spend: ByteArray get() = hex(json.string("spend"))

    /** The same lock rebuilt by VaultKit from the file's secrets. */
    fun vault(): Vault {
        val limits = lock.ints("limits")
        val scalars = lock.strings("scalars").map { unsignedFromHex64(it)!! }
        val layout = LockLayout(commitments = scalars.size, positions = limits.size, pins = lock.int("pins"), lengths = limits)
        return Vault(scalars, hex(lock.string("key")), layout, VaultLevel.of(level)!!, VaultNetwork.ofLockFileName(lock.string("network"))!!)
    }

    companion object {
        fun all(): List<EspressoVector> = Fixtures.json("espresso-vectors.json").map { EspressoVector(it.jsonObject) }
    }
}

/** A request and the spend the iPhone engine found for it (fixtures/swift-spends.json). */
internal class SwiftSpend(val json: JsonObject) {
    val name: String get() = json.string("name")
    val level: VaultLevel get() = VaultLevel.of(json.int("level"))!!
    val network: VaultNetwork get() = VaultNetwork.of(json.string("network"))!!
    val entropy: ByteArray get() = hex(json.string("entropy"))
    val amount: ULong get() = json.long("amount").toULong()
    val fee: ULong get() = json.long("fee").toULong()
    val tries: ULong get() = json.long("tries").toULong()
    val spend: ByteArray get() = hex(json.string("spend"))
    val locktime: UInt get() = json.long("locktime").toUInt()
    val sequence: UInt get() = json.long("sequence").toUInt()
    val options: VaultSpendOptions get() = VaultSpendOptions(minimumFeeRate = json.getValue("minimumFeeRate").jsonPrimitive.content.toDouble())

    val vault: Vault by lazy { Vault(entropy, level, network) }

    val funding: VaultFunding by lazy {
        val transaction = json.stringOrNull("fundingTransaction")
        val funding = if (transaction != null) {
            VaultFunding.fromTransaction(hex(transaction), vault)
        } else {
            VaultFunding.of(json.string("fundingTxid"), json.long("fundingVout").toUInt(), amount)
        }
        check(funding.txid == json.string("fundingTxid") && funding.vout == json.long("fundingVout").toUInt() && funding.amount == amount)
        funding
    }

    val destination: VaultDestination
        get() = json.stringOrNull("toAddress")?.let { VaultDestination.Address(it) } ?: VaultDestination.ScriptPubKey(hex(json.string("toScript")))

    val plan: SpendPlan by lazy { SpendPlan(vault, funding, destination, fee, options) }

    companion object {
        fun all(): List<SwiftSpend> = Fixtures.json("swift-spends.json").map { SwiftSpend(it.jsonObject) }
    }
}

/**
 * The things outside this folder that some tests compare against. Each test
 * that needs one is skipped, with a message, when it is not there.
 */
object External {
    class Output(val status: Int, val out: String, val error: String)

    /** Runs a program and waits for it. */
    fun run(arguments: List<String>, directory: File? = null, input: String? = null, timeoutSeconds: Long = 1_800): Output {
        val builder = ProcessBuilder(arguments)
        if (directory != null) builder.directory(directory)
        val process = builder.start()
        val out = StringBuilder()
        val error = StringBuilder()
        val readOut = Thread { out.append(String(process.inputStream.readBytes(), Charsets.UTF_8)) }
        val readError = Thread { error.append(String(process.errorStream.readBytes(), Charsets.UTF_8)) }
        readOut.start()
        readError.start()
        process.outputStream.use { stream -> if (input != null) stream.write(input.toByteArray(Charsets.UTF_8)) }
        if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            throw IllegalStateException("${arguments.first()} did not end within $timeoutSeconds seconds")
        }
        readOut.join()
        readError.join()
        return Output(process.exitValue(), out.toString(), error.toString())
    }

    /** Skips the test when there is no python3. */
    fun requirePython() {
        val found = try {
            run(listOf("python3", "-B", "--version")).status == 0
        } catch (e: Exception) {
            false
        }
        skipUnless("SKIPPED: python3 is not installed, so this comparison was not run.", found)
    }

    /** Espresso's PQSB repository: \$PQSB_HOME, or ~/Documents/GitHub/PQSB. */
    val pqsbHome: File
        get() {
            val home = System.getenv("PQSB_HOME")
            if (!home.isNullOrEmpty()) return File(home)
            return File(System.getProperty("user.home"), "Documents/GitHub/PQSB")
        }

    /** The folder their `python3 -m qsb2` runs from. Skips the test when it is not there. */
    fun pqsbTools(): File {
        val app = File(pqsbHome, "pqai-btc-everything/implementation-app")
        skipUnless(
            "SKIPPED: Espresso's PQSB tools were not found. Clone and build them, and set PQSB_HOME to their folder.",
            File(app, "qsb2/__main__.py").isFile,
        )
        requirePython()
        return app
    }

    /** Their small binary that runs Bitcoin Core's consensus library on one input. Skips the test when it is not built. */
    fun verifier(): File {
        val binary = File(pqsbHome, "pqai-btc-everything/implementation-app/verifier/target/release/qsb_verify")
        skipUnless(
            "SKIPPED: Bitcoin Core's consensus library is not built: run `cargo build --release` in the verifier folder of the PQSB tools (PQSB_HOME).",
            binary.canExecute(),
        )
        return binary
    }

    /** True or false from Bitcoin Core's consensus library for input 0 of a spend. */
    fun consensusAccepts(spend: ByteArray, fundingScript: ByteArray, amount: ULong): Boolean {
        val output = run(listOf(verifier().path), input = "${fundingScript.toHex()} $amount ${spend.toHex()} 0\n")
        val answer = output.out.trim()
        check(answer == "1" || answer == "0") { "The verifier gave no answer: ${output.error}" }
        return answer == "1"
    }

    /** felt's own reader of a vault spend, dev/pqsb/read-spend.py of the repository this folder is in. */
    fun spendReader(): File {
        val repository = System.getProperty("vaultkit.repository") ?: ""
        val reader = File(repository, "dev/pqsb/read-spend.py")
        skipUnless("SKIPPED: dev/pqsb/read-spend.py was not found two folders above this library.", reader.isFile)
        requirePython()
        return reader
    }

    /** A folder for one test's files, removed afterwards. */
    fun <T> withScratchFolder(body: (File) -> T): T {
        val folder = Files.createTempDirectory("vaultkit-test-").toFile()
        try {
            return body(folder)
        } finally {
            folder.deleteRecursively()
        }
    }
}

/** A number from its limbs, least significant first: to compare the kernel's numbers with the plain ones. */
fun fromLimbs(limbs: LongArray, offset: Int = 0): BigInteger {
    var value = BigInteger.ZERO
    for (i in 3 downTo 0) {
        value = value.shiftLeft(64).or(BigInteger(java.lang.Long.toUnsignedString(limbs[offset + i])))
    }
    return value
}
