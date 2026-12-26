package com.swedishfrenchpress.felt.Core.Bitcoin

import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import java.io.File
import java.nio.file.Files
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The wallet on SHRINCSnet (iOS `ShrincsWalletTests`): its keys come from the
 * words, its payments are ordinary payments, and it keeps what only this
 * phone knows between looks at the chain. What needs the Rust core itself is
 * in `ShrincsWalletInstrumentedTest`.
 */
class ShrincsWalletTest {
    private val directory: File = Files.createTempDirectory("felt-shrincs").toFile()

    @After
    fun tearDown() {
        directory.deleteRecursively()
    }

    private val json = Json { ignoreUnknownKeys = true }

    private fun facts(text: String): ShrincsFacts = json.decodeFromString(ShrincsFacts.serializer(), text)

    private fun sync(balance: Long, vararg transactions: String): ShrincsSync = json.decodeFromString(
        ShrincsSync.serializer(),
        """{"address":"$MY_ADDRESS","balance":$balance,"transactions":[${transactions.joinToString(",")}],
           "signing":$STATELESS}""",
    )

    private fun signed(text: String): ShrincsSigned = json.decodeFromString(ShrincsSigned.serializer(), text)

    private fun backend(address: String = MY_ADDRESS, cache: File? = null) = ShrincsBackend(
        account = ShrincsKeys.account(MNEMONIC, File(directory, "shrincs-state")),
        address = address,
        signing = ShrincsSigning.Stateless,
        cacheFile = cache,
    )

    private fun rows(snapshot: WalletSnapshot) = snapshot.transactions.map { TransactionMapping.walletTransaction(it) }

    /**
     * The words make the same key as on the iPhone: HKDF-SHA256 of the
     * words, salt "felt shrincsnet account v1", info "shrincs", 48 bytes.
     * The value was worked out apart from this code.
     */
    @Test
    fun theWordsMakeTheIPhonesKey() {
        val account = ShrincsKeys.account(MNEMONIC, directory)
        assertEquals(
            "3f6863676acd0fbff77451924bf9f110eefc10a8f332e419c7ee95d70ad8a4187775c0cd86d181990927cf8592c99f7e",
            account.shrincsSeed.toHex(),
        )
    }

    /**
     * A phone that cannot load the core's library gets an ordinary error,
     * every time, so making a wallet goes on and SHRINCSnet opens to an
     * error. These tests run without the library, as such a phone would.
     */
    @Test
    fun aCoreThatCannotLoadIsAnOrdinaryError() {
        repeat(2) {
            try {
                callCore("""{"op":"describe"}""")
                fail("Expected a ShrincsException")
            } catch (expected: ShrincsException) {
                assertTrue(expected.message.orEmpty().contains("could not be loaded"))
            }
        }
    }

    /** RFC 5869's first SHA-256 test case. */
    @Test
    fun hkdfFollowsTheRfc() {
        val okm = ShrincsKeys.hkdfSha256(
            inputKey = ByteArray(22) { 0x0b },
            salt = "000102030405060708090a0b0c".hexToBytes(),
            info = "f0f1f2f3f4f5f6f7f8f9".hexToBytes(),
            length = 42,
        )
        assertEquals(
            "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865",
            okm.toHex(),
        )
    }

    /** The core is asked in its own words: snake_case keys, the seeds in hex, and the counters' folder. */
    @Test
    fun theCoreIsAskedAsTheIPhoneAsksIt() {
        var asked = ""
        val account = ShrincsAccount(ByteArray(48) { 7 }, directory) { request ->
            asked = request
            """{"ok":{"plans":[{"psbt":"cHNidP8","txid":"ab","fee":300,"amount":1000,"outputs":2},{"error":"insufficient_funds"}]}}"""
        }
        val plans = account.plan("tb1zme", sats = null, satPerVb = listOf(1.0, 2.0), server = "https://s/api", avoid = listOf("aa:1"))
        val request = Json.parseToJsonElement(asked).jsonObject
        assertEquals("plan", request.getValue("op").jsonPrimitive.content)
        assertEquals("07".repeat(48), request.getValue("shrincs_seed").jsonPrimitive.content)
        assertEquals(directory.path, request.getValue("state_dir").jsonPrimitive.content)
        assertEquals("true", request.getValue("all").jsonPrimitive.content)
        assertEquals(2, request.getValue("sat_per_vb").jsonArray.size)
        assertEquals("aa:1", request.getValue("avoid").jsonArray.first().jsonPrimitive.content)
        assertEquals(300L, plans.first().fee)
        assertEquals("insufficient_funds", plans[1].error)

        val refusing = ShrincsAccount(ByteArray(48), directory) { """{"error":"no coins"}""" }
        try {
            refusing.describe()
            fail("Expected the core's refusal")
        } catch (refusal: ShrincsException) {
            assertEquals("no coins", refusal.message)
        }
    }

    /**
     * The chain's facts map onto rows the same way as every felt wallet's:
     * a payment in reads "received", a spend of ours "sent" for what the
     * other side got.
     */
    @Test
    fun transactionsAreOrdinaryPayments() {
        val incoming = facts(
            """{"txid":"aa","sent":0,"received":50000,"fee":165,"height":4018,"confirmed_at":1797357738,"first_seen":null,
             "outputs":[{"value":4999949835,"address":"tb1qx","ours":false},{"value":50000,"address":"tb1zme","ours":true}],
             "vsize":165,"spends":[]}""",
        )
        val row = TransactionMapping.walletTransaction(ShrincsBackend.chainTransaction(incoming))
        assertEquals(TransactionType.Incoming, row.type)
        assertEquals(50_000L, row.amount)
        assertEquals(TransactionStatus.Completed, row.status)
        assertEquals(4018L, row.confirmedHeight)
        assertEquals("tb1zme", row.address)

        val spend = facts(
            """{"txid":"bb","sent":50000,"received":0,"fee":243,"height":null,"confirmed_at":null,"first_seen":1797359900,
             "outputs":[{"value":49757,"address":"tb1qwallet","ours":false}],
             "vsize":243,"spends":[{"leaf":"pqc","signature_bytes":549,"kind":"stateful"}]}""",
        )
        val sent = TransactionMapping.walletTransaction(ShrincsBackend.chainTransaction(spend))
        assertEquals(TransactionType.Outgoing, sent.type)
        assertEquals(49_757L, sent.amount)
        assertEquals(243L, sent.fee)
        assertEquals(TransactionStatus.Pending, sent.status)
        assertEquals(1_797_359_900_000L, sent.dateEpochMillis)
    }

    @Test
    fun aSpendKnowsWhichCompactSignatureItWas() {
        assertEquals(1, ShrincsSpend("pqc", 549, "stateful", leafDepth = 1, leafIndex = 1).compactNumber)
        assertEquals(30, ShrincsSpend("pqc", 1_016, "stateful", leafDepth = 30, leafIndex = 1).compactNumber)
        // The 65th is the left-hand leaf at the bottom; the 64th, its sibling.
        assertEquals(65, ShrincsSpend("pqc", 1_564, "stateful", leafDepth = 64, leafIndex = 0).compactNumber)
        assertEquals(64, ShrincsSpend("pqc", 1_564, "stateful", leafDepth = 64, leafIndex = 1).compactNumber)
        assertNull(ShrincsSpend("pqc", 5_778, "stateless").compactNumber)
    }

    /**
     * The wallet has one address, so a payment to it and its change look
     * the same on the chain. Only the fee leaves the balance, and the row
     * keeps the amount that was asked for.
     */
    @Test
    fun aPaymentToYourselfOnlyCostsItsFee() {
        val backend = backend()
        backend.apply(sync(100_000))
        val signed = signed(
            """{"txid":"cc","hex":"00","inputs":["aa:1"],"fee":500,"vsize":300,"signatures":["stateless"],
             "signature_bytes":[5778],"counters":[],"signing":$STATELESS}""",
        )
        backend.admit(signed, PreparedSend(id = 1, address = MY_ADDRESS, amountSats = 1_000, feeSats = 500), outputs = 2)

        var snapshot = backend.snapshot()
        assertEquals(99_500L, snapshot.balanceSats)
        var row = rows(snapshot).single()
        assertEquals(1_000L, row.amount)
        assertTrue(row.isSelfTransfer)

        // A look that does not list it yet keeps it, and still takes only the fee.
        backend.apply(sync(100_000))
        assertEquals(99_500L, backend.snapshot().balanceSats)

        // Listed: both outputs are the wallet's. The row still says 1,000.
        val listed = """{"txid":"cc","sent":100000,"received":99500,"fee":500,"height":null,"confirmed_at":null,"first_seen":1797360500,
            "outputs":[{"value":1000,"address":"tb1zme","ours":true},{"value":98500,"address":"tb1zme","ours":true}],
            "vsize":300,"spends":[{"leaf":"pqc","signature_bytes":5778,"kind":"stateless"}]}"""
        backend.apply(sync(99_500, listed))
        snapshot = backend.snapshot()
        assertEquals(99_500L, snapshot.balanceSats)
        row = rows(snapshot).single()
        assertEquals(1_000L, row.amount)
        assertEquals(500L, row.fee)
        assertTrue(row.isSelfTransfer)
    }

    /**
     * A payment just sent may not be listed by the server yet. The coins it
     * spent are named to the next plan, so a second payment is never built
     * from them, until the server lists the first.
     */
    @Test
    fun coinsJustSpentAreLeftAloneUntilTheServerListsThem() {
        val backend = backend()
        backend.apply(sync(100_000))
        val signed = signed(
            """{"txid":"dd","hex":"00","inputs":["aa:1","bb:0"],"fee":500,"vsize":300,"signatures":["stateless","stateless"],
             "signature_bytes":[5778,5778],"counters":[],"signing":$STATELESS}""",
        )
        val now = System.currentTimeMillis()
        backend.admit(signed, PreparedSend(id = 2, address = "tb1qother", amountSats = 1_000, feeSats = 500), nowMillis = now)
        assertEquals(listOf("aa:1", "bb:0"), backend.coinsToAvoid(now))
        assertEquals(emptyList<String>(), backend.coinsToAvoid(now + ShrincsBackend.SENT_GRACE_MILLIS + 1))
        // Until it is listed, the payment and its fee are out of the balance.
        assertEquals(98_500L, backend.snapshot().balanceSats)
        assertEquals(1_000L, rows(backend.snapshot()).single().amount)

        val listed = """{"txid":"dd","sent":100000,"received":98500,"fee":500,"height":null,"confirmed_at":null,"first_seen":1797360500,
            "outputs":[{"value":1000,"address":"tb1qother","ours":false},{"value":98500,"address":"tb1zme","ours":true}],
            "vsize":300,"spends":[]}"""
        backend.apply(sync(98_500, listed), now)
        assertEquals(emptyList<String>(), backend.coinsToAvoid(now))
        val row = rows(backend.snapshot()).single()
        assertEquals(1_000L, row.amount)
        assertEquals("tb1qother", row.address)
    }

    /** What SHRINCS put into a payment this phone signed is kept, and the chain's word wins once read. */
    @Test
    fun aSignedPaymentKeepsItsCounters() {
        val backend = backend()
        backend.apply(sync(100_000))
        val signed = signed(
            """{"txid":"ee","hex":"00","inputs":["aa:1"],"fee":300,"vsize":290,"signatures":["stateful"],
             "signature_bytes":[549],"counters":[0],
             "signing":{"kind":"stateful","used":1,"stateful_left":64,"next_signature_bytes":565}}""",
        )
        backend.admit(signed, PreparedSend(id = 3, address = "tb1qother", amountSats = 1_000, feeSats = 300), outputs = 2)
        var details = backend.snapshot().shrincs!!.transactions.getValue("ee")
        assertEquals(listOf(0L), details.counters)
        assertEquals("stateful", details.spends.single().kind)
        assertEquals(64L, backend.snapshot().shrincs!!.signing.statefulLeft)

        val listed = """{"txid":"ee","sent":100000,"received":98700,"fee":300,"height":4100,"confirmed_at":1797360600,"first_seen":null,
            "outputs":[{"value":1000,"address":"tb1qother","ours":false},{"value":98700,"address":"tb1zme","ours":true}],
            "vsize":290,"spends":[{"leaf":"pqc","signature_bytes":549,"kind":"stateful","leaf_depth":1,"leaf_index":1}]}"""
        backend.apply(sync(98_700, listed))
        details = backend.snapshot().shrincs!!.transactions.getValue("ee")
        assertEquals(listOf(0L), details.counters)
        assertEquals(1, details.spends.single().compactNumber)
        assertTrue(details.paysShrincsAddress)
    }

    /** A payment in that a look finds in a block is told once, for the home arrival. */
    @Test
    fun aPaymentInIsAnnouncedOnceItIsInABlock() {
        val backend = backend()
        val waiting = """{"txid":"ff","sent":0,"received":100000,"fee":null,"height":null,"confirmed_at":null,"first_seen":1797359900,
            "outputs":[{"value":100000,"address":"tb1zme","ours":true}],"vsize":165,"spends":[]}"""
        assertEquals(emptyList<ConfirmedReceipt>(), backend.apply(sync(0, waiting)))
        val landed = """{"txid":"ff","sent":0,"received":100000,"fee":null,"height":4050,"confirmed_at":1797360600,"first_seen":null,
            "outputs":[{"value":100000,"address":"tb1zme","ours":true}],"vsize":165,"spends":[]}"""
        assertEquals(listOf(ConfirmedReceipt("ff", 100_000)), backend.apply(sync(100_000, landed)))
        assertEquals(emptyList<ConfirmedReceipt>(), backend.apply(sync(100_000, landed)))
    }

    /**
     * A wallet with nothing in it that has been looked at once is not a new
     * store, and a file kept for another address is not this wallet's.
     */
    @Test
    fun anEmptyWalletLookedAtOnceHasItsCache() {
        val file = ShrincsBackend.cacheFile(File(directory, "wallet-shrincsnet.sqlite3"))
        assertEquals("wallet-shrincsnet.shrincs.json", file.name)
        val first = backend(cache = file)
        assertFalse(first.hasCache)
        first.apply(sync(0))
        assertTrue(backend(cache = file).hasCache)
        assertFalse(backend(address = "tb1zother", cache = file).hasCache)
    }

    /** A wallet's counters go with it, so nothing named after its key stays on the phone. */
    @Test
    fun theCountersGoWithTheWallet() {
        val state = File(directory, "shrincs-state").apply { mkdirs() }
        File(state, "counter").writeText("1")
        ShrincsKeys.forgetCounters(state)
        assertFalse(state.exists())
    }

    // region What SHRINCSnet says

    /** SHRINCSnet's explorer says how each input was spent, and with which keys. */
    @Test
    fun theLookupReadsShrincsnetsAnswer() {
        val summary = """{"summary":{"txid":"afaa","status":{"confirmed":true,"block_height":4048,"block_time":1797362238},"hashstone":{"p2mr_outputs":2,"spends":{"p2mr_c2":2},"c2_key_types":["shrincs"]}}}"""
        val reading = ShrincsnetLookup.read(envelope(summary))!!
        assertEquals(4048L, reading.height)
        assertEquals(1_797_362_238L, reading.blockTimeSeconds)
        assertTrue(reading.spentThroughShrincs)
        assertEquals(2, reading.p2mrOutputs)
        assertEquals(listOf("p2mr_c2", "p2mr_c2"), reading.spends)

        val waiting = """{"summary":{"status":{"confirmed":false},"hashstone":{"p2mr_outputs":1,"spends":{"p2mr_c2":1},"c2_key_types":["p521"]}}}"""
        val unconfirmed = ShrincsnetLookup.read(envelope(waiting))!!
        assertNull(unconfirmed.height)
        assertFalse(unconfirmed.spentThroughShrincs)
        assertNull(ShrincsnetLookup.read("nonsense"))
    }

    /** A payment in, as the explorer reads it: nothing of ours was spent. */
    @Test
    fun theLookupReadsAPaymentIn() {
        val summary = """{"summary":{"status":{"confirmed":false},"hashstone":{"p2mr_outputs":1,"spends":{},"c2_key_types":[]}}}"""
        val reading = ShrincsnetLookup.read(envelope(summary))!!
        assertEquals(1, reading.p2mrOutputs)
        assertEquals(emptyList<String>(), reading.spends)
        assertFalse(reading.spentThroughShrincs)
    }

    /**
     * An answer whose reading is missing or renamed is no reading. It must
     * not count as zero outputs, which the receipt would show as a failure.
     */
    @Test
    fun anAnswerWithoutAReadingIsNotAFailedPayment() {
        val summary = """{"summary":{"status":{"confirmed":true,"block_height":247},"renamed":{"p2mr_outputs":1}}}"""
        assertNull(ShrincsnetLookup.read(envelope(summary)))
    }

    /** Readings kept under the network's earlier rules are let go, not shown as failures. */
    @Test
    fun readingsKeptUnderTheEarlierRulesAreLetGo() {
        val file = File(directory, "readings.json")
        file.parentFile?.mkdirs()
        file.writeText("""{"a":{"reading":{"height":4048,"p2mrOutputs":0},"readAtMillis":1}}""")
        assertNull(ShrincsnetReadingStore(file).reading("a"))
    }

    /** Only a reading that can no longer change is final: in a block, and, for a payment out, with its spend read. */
    @Test
    fun onlyAReadingThatCannotChangeIsFinal() {
        val unread = ShrincsnetReading(height = 4_048, spends = emptyList(), keyTypes = emptyList(), p2mrOutputs = 1)
        assertFalse(unread.isFinal(outgoing = true))
        assertTrue(unread.isFinal(outgoing = false))
        assertFalse(ShrincsnetReading(height = null, spends = listOf("p2mr_c2"), keyTypes = listOf("shrincs"), p2mrOutputs = 1).isFinal(outgoing = true))
        assertTrue(ShrincsnetReading(height = 4_048, spends = listOf("p2mr_c2"), keyTypes = listOf("shrincs"), p2mrOutputs = 1).isFinal(outgoing = true))
    }

    @Test
    fun readingsInABlockAreKeptUntilTheWalletGoes() {
        val file = File(directory, "readings.json")
        val store = ShrincsnetReadingStore(file)
        store.keep(ShrincsnetReading(height = null, spends = emptyList(), keyTypes = emptyList(), p2mrOutputs = 1), "a")
        assertNull("a reading before its block can still change", store.reading("a"))
        val final = ShrincsnetReading(height = 4_048, blockTimeSeconds = 1_800_000_000, spends = listOf("p2mr_c2"), keyTypes = listOf("shrincs"), p2mrOutputs = 2)
        store.keep(final, "b", atMillis = 1_800_000_100_000)
        assertEquals(final, ShrincsnetReadingStore(file).reading("b")?.reading)
        assertEquals(1_800_000_100_000, ShrincsnetReadingStore(file).reading("b")?.readAtMillis)
        store.forget()
        assertNull(ShrincsnetReadingStore(file).reading("b"))
    }

    @Test
    fun theBroadcasterReadsTheNodesAnswers() {
        val accepted = """{"result":{"content":[{"type":"text","text":"{\n  \"txid\": \"ab\",\n  \"explorer\": \"x\"\n}"}]},"jsonrpc":"2.0","id":1}"""
        assertEquals(ShrincsnetBroadcaster.Answer.Accepted("ab"), ShrincsnetBroadcaster.read(accepted))

        val refused = """{"result":{"content":[{"type":"text","text":"explorer API 400: {\"error\":\"bad-txns\"}"}],"isError":true},"jsonrpc":"2.0","id":1}"""
        assertTrue(ShrincsnetBroadcaster.read(refused) is ShrincsnetBroadcaster.Answer.Rejected)

        val busy = """{"result":{"content":[{"type":"text","text":"explorer API 429: slow down"}],"isError":true},"jsonrpc":"2.0","id":1}"""
        assertEquals(ShrincsnetBroadcaster.Answer.Unknown, ShrincsnetBroadcaster.read(busy))
        assertEquals(ShrincsnetBroadcaster.Answer.Unknown, ShrincsnetBroadcaster.read("nonsense"))
    }

    /**
     * The node saying it already has a transaction is the node having it,
     * and an answer sent as a server-sent event reads as a plain one does.
     */
    @Test
    fun theBroadcasterTakesAlreadyHadAndEventAnswers() {
        val already = """{"result":{"content":[{"type":"text","text":"explorer API 400: sendrawtransaction RPC error: {\"code\":-27,\"message\":\"Transaction already in block chain\"}"}],"isError":true},"jsonrpc":"2.0","id":1}"""
        assertEquals(ShrincsnetBroadcaster.Answer.Accepted(null), ShrincsnetBroadcaster.read(already))
        val inMempool = """{"result":{"content":[{"type":"text","text":"explorer API 400: txn-already-in-mempool"}],"isError":true}}"""
        assertEquals(ShrincsnetBroadcaster.Answer.Accepted(null), ShrincsnetBroadcaster.read(inMempool))

        val plain = """{"result":{"content":[{"type":"text","text":"{\"txid\": \"ab\"}"}]},"jsonrpc":"2.0","id":1}"""
        val event = "event: message\ndata: $plain\n\n"
        assertEquals(ShrincsnetBroadcaster.Answer.Accepted("ab"), ShrincsnetBroadcaster.read(ShrincsnetHttp.jsonFromMcp(event)))
        assertEquals(plain, ShrincsnetHttp.jsonFromMcp(plain))
    }

    // endregion

    private fun envelope(text: String): String {
        val escaped = Json.encodeToString(kotlinx.serialization.json.JsonPrimitive.serializer(), kotlinx.serialization.json.JsonPrimitive(text))
        return """{"jsonrpc":"2.0","id":1,"result":{"content":[{"type":"text","text":$escaped}]}}"""
    }

    private companion object {
        const val MNEMONIC = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
        const val MY_ADDRESS = "tb1zme"
        const val STATELESS = """{"kind":"stateless","used":null,"stateful_left":0,"next_signature_bytes":5777}"""
    }
}
