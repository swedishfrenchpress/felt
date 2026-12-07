package com.swedishfrenchpress.felt.Core.Vault

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.Protocols.StorageKeys

private const val SPEND_ID = "4b1f09c2e7a35d6810f2c4b9a7e06d13c58b2f7a9e41d0c63b85f27e19ad04c7"
private const val FUNDING_ID = "c81d3a5f02b9e47c6d10a83f5e27b94c1d06f8a2e53b7c90d41e6a28f7b3c05e"

/**
 * A list shaped like Espresso's `index.json`, holding one vault: its payment
 * in and its spend, plus another vault's spend and an entry felt cannot read.
 * The same as the iPhone app's `EspressoChecksTests`.
 */
private fun indexJson(
    spendOk: Boolean = true,
    relay: Boolean = true,
    tip: Long = 979_065,
    includeOurs: Boolean = true,
    chain: String = "main",
): ByteArray {
    val ours = """
      {"id":"x","txid":"$FUNDING_ID","kind":"funding","n":0,"height":978925,"fee":312,"value":50000,
       "spent_by":{"txid":"$SPEND_ID","input":0,"height":978931},"derived":true,"details":{},
       "checks":{"script_hash":true},"ok":true},
      {"id":"y","txid":"$SPEND_ID","kind":"spend","n":0,"mode":"segwit","layout":"p2wsh-pins","level":72,
       "D":[57,59,59,59,59,59,59,59,59],"forgery_bits":72.09,"height":978931,"miner":{"tag":"/f2pool/m","pool":"F2Pool"},
       "fee":2120,"vsize":1060,"fee_rate":2.0,"value":50000,"out_value":47880,
       "funding":{"txid":"$FUNDING_ID","vout":0,"height":978925},
       "checks":{"script_hash":true,"relay":$relay,"model":true,"consensus":true,"rebuilt":true,"arrangements":true,"t_lengths":true},
       "ok":$spendOk,"details":{"witness_items":51,"witness_bytes":3854,"model":"accepted","arrangements":120,"cutoff":120,
       "forgery_bits_spend":72.09,"t_lengths":[57,59,59,59,59,59,59,59,59],"something_new":[1,2]}},
    """
    val json = """
    {"version":1,"chain":"$chain","updated":1796590735,"start_height":978243,
     "tip":{"height":$tip,"hash":"00"},
     "entries":[
      ${if (includeOurs) ours else ""}
      {"id":"z","txid":"aaaa","kind":"spend","checks":{"consensus":true},"ok":true},
      {"id":"broken","kind":"spend"}
     ],
     "mempool":[],"layouts":{}}
    """
    return json.toByteArray()
}

class EspressoIndexTest {
    @Test
    fun `reads the list and skips an entry it cannot read`() {
        val index = EspressoIndex.decode(indexJson())
        assertEquals(1, index.version)
        assertEquals("main", index.chain)
        assertEquals(979_065L, index.tip?.height)
        assertEquals(listOf(FUNDING_ID, SPEND_ID, "aaaa"), index.entries.map { it.txid })
    }

    @Test
    fun `finds the spend and the payment into the vault`() {
        val index = EspressoIndex.decode(indexJson())
        val check = (index.outcome(SPEND_ID, FUNDING_ID, 978_931) as? EspressoOutcome.Listed)?.check
            ?: return fail("expected the spend to be listed")
        assertTrue(check.passed)
        assertEquals(72, check.spend.level)
        assertEquals(listOf(57, 59, 59, 59, 59, 59, 59, 59, 59), check.spend.lengths)
        assertEquals("F2Pool", check.spend.miner?.pool)
        assertEquals(FUNDING_ID, check.funding?.txid)
        assertEquals(true, check.funding?.derived)
        assertEquals(3, check.list.entryCount)
        assertEquals(
            listOf("consensus", "relay", "model", "rebuilt", "script_hash", "arrangements", "t_lengths"),
            check.namedChecks.map { it.id },
        )
    }

    @Test
    fun `a failed check is never shown as passed`() {
        val failedCheck = EspressoIndex.decode(indexJson(spendOk = true, relay = false))
        val one = (failedCheck.outcome(SPEND_ID, FUNDING_ID, null) as? EspressoOutcome.Listed)?.check
            ?: return fail("expected listed")
        assertFalse(one.passed)
        assertEquals(false, one.namedChecks.first { it.id == "relay" }.passed)

        val failedVerdict = EspressoIndex.decode(indexJson(spendOk = false))
        val two = (failedVerdict.outcome(SPEND_ID, FUNDING_ID, null) as? EspressoOutcome.Listed)?.check
            ?: return fail("expected listed")
        assertFalse(two.passed)
    }

    @Test
    fun `not listed says whether the list has read past the spend's block`() {
        val behind = EspressoIndex.decode(indexJson(tip = 978_930, includeOurs = false))
        assertEquals(EspressoOutcome.NotListed(scannedPast = false), behind.outcome(SPEND_ID, FUNDING_ID, 978_931))

        val past = EspressoIndex.decode(indexJson(tip = 978_931, includeOurs = false))
        assertEquals(EspressoOutcome.NotListed(scannedPast = true), past.outcome(SPEND_ID, FUNDING_ID, 978_931))
    }

    @Test
    fun `only Bitcoin's main network counts`() {
        val other = EspressoIndex.decode(indexJson(chain = "regtest"))
        assertEquals(EspressoOutcome.NotListed(scannedPast = false), other.outcome(SPEND_ID, FUNDING_ID, 978_931))
    }

    @Test
    fun `a spend only in Espresso's unmined list is not taken`() {
        val json = """
        {"version":1,"chain":"main","tip":{"height":978931},"entries":[],
         "mempool":[{"txid":"$SPEND_ID","kind":"spend","checks":{"consensus":true},"ok":true}]}
        """
        val index = EspressoIndex.decode(json)
        assertEquals(1, index.mempool.size)
        assertEquals(EspressoOutcome.NotListed(scannedPast = true), index.outcome(SPEND_ID, FUNDING_ID, 978_931))
    }

    @Test
    fun `checks felt cannot read are never shown as passed`() {
        val json = """
        {"version":1,"chain":"main","entries":[
         {"txid":"$SPEND_ID","kind":"spend","checks":[{"name":"consensus","ok":true}],"ok":true}]}
        """
        val index = EspressoIndex.decode(json)
        val check = (index.outcome(SPEND_ID, FUNDING_ID, null) as? EspressoOutcome.Listed)?.check
            ?: return fail("expected listed")
        assertEquals(EspressoCheck.Verdict.Unreadable, check.verdict)
        assertFalse(check.passed)
    }

    @Test
    fun `refuses something that is not the list`() {
        val refused = runCatching { EspressoIndex.decode("<html>") }.isFailure
        assertTrue(refused)
    }

    @Test
    fun `the explorer link opens on the transaction`() {
        assertEquals("https://quantum.espressosys.com/#$SPEND_ID", EspressoIndex.pageUrl(SPEND_ID))
    }
}

class EspressoChecksTest {
    /** Kept in memory, as the wallet's store would keep it. */
    private class MemoryStore : EspressoStore {
        val values = mutableMapOf<String, String>()
        override fun read(key: String): String? = values[key]
        override fun write(key: String, value: String) {
            values[key] = value
        }
    }

    /** Answers each request with the next of `answers`, and counts them. */
    private class Server(answers: List<Triple<Int, ByteArray, String?>>) : EspressoLoader {
        private val answers = answers.toMutableList()
        val requests = mutableListOf<EspressoRequest>()

        override suspend fun load(request: EspressoRequest): EspressoResponse {
            requests += request
            if (answers.isEmpty()) throw IOException("Not connected to the internet")
            val (status, body, etag) = answers.removeAt(0)
            return EspressoResponse(status, body, etag)
        }
    }

    private val store = MemoryStore()

    private fun checks(server: EspressoLoader, clock: () -> Long = System::currentTimeMillis) =
        EspressoChecks(store = store, nowMillis = clock, load = server, decodeContext = Dispatchers.Unconfined)

    @Test
    fun `nothing off Bitcoin's main network`() = runBlocking {
        val server = Server(listOf(Triple(200, indexJson(), null)))
        val checks = checks(server)
        checks.use(owner = "w", network = BitcoinNetwork.Regtest)
        checks.watch(FUNDING_ID, SPEND_ID, spendConfirmed = true, spendHeight = 978_931)
        assertNull(checks.state(SPEND_ID))
        checks.lookUp()
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun `never downloads before the spend is in a block`() = runBlocking {
        val server = Server(listOf(Triple(200, indexJson(), null)))
        val checks = checks(server)
        checks.use(owner = "w", network = BitcoinNetwork.Bitcoin)
        checks.watch(FUNDING_ID, SPEND_ID, spendConfirmed = false, spendHeight = null)

        assertEquals(EspressoChecks.State.WaitingForBlock, checks.state(SPEND_ID))
        // The payment in shows nothing until Espresso has the vault.
        assertNull(checks.state(FUNDING_ID))
        checks.lookUp(force = true)
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun `finds the vault and shows it on both receipts without downloading again`() = runBlocking {
        val server = Server(listOf(Triple(200, indexJson(), "\"v1\"")))
        val checks = checks(server)
        checks.use(owner = "w", network = BitcoinNetwork.Bitcoin)
        checks.watch(FUNDING_ID, SPEND_ID, spendConfirmed = true, spendHeight = 978_931)
        assertEquals(EspressoChecks.State.Looking, checks.state(SPEND_ID))

        checks.lookUp()

        val checked = checks.state(SPEND_ID) as? EspressoChecks.State.Checked ?: return@runBlocking fail("expected checked")
        assertTrue(checked.check.passed)
        assertEquals(checked, checks.state(FUNDING_ID))
        assertFalse(checks.hasSomethingToLookUp)
        checks.lookUp(force = true)
        assertEquals(1, server.requests.size)

        // Kept on the phone for this wallet, under the wallet's own prefix.
        val again = checks(Server(emptyList()))
        again.use(owner = "w", network = BitcoinNetwork.Bitcoin)
        assertEquals(checked, again.state(SPEND_ID))
        assertTrue(store.values.keys.any { it.startsWith(StorageKeys.walletDataPrefix + "espresso.") })
        // Another wallet sees none of it.
        again.use(owner = "other", network = BitcoinNetwork.Bitcoin)
        assertNull(again.state(SPEND_ID))
    }

    @Test
    fun `not yet listed, then asked again with the list's version tag`() = runBlocking {
        var now = 1_800_000_000_000L
        val server = Server(
            listOf(
                Triple(200, indexJson(tip = 978_930, includeOurs = false), "\"v1\""),
                Triple(304, ByteArray(0), null),
                Triple(200, indexJson(), "\"v2\""),
            ),
        )
        val checks = checks(server) { now }
        checks.use(owner = "w", network = BitcoinNetwork.Bitcoin)
        checks.watch(FUNDING_ID, SPEND_ID, spendConfirmed = true, spendHeight = 978_931)

        checks.lookUp()
        assertEquals(
            EspressoChecks.State.NotListed(lookedAtMillis = now, scannedPast = false, unreachable = false),
            checks.state(SPEND_ID),
        )

        // Within a minute, only Look again reads it again.
        now += 30_000
        checks.lookUp()
        assertEquals(1, server.requests.size)
        checks.lookUp(force = true)
        assertEquals(2, server.requests.size)
        assertEquals("\"v1\"", server.requests[1].ifNoneMatch)

        now += 61_000
        checks.lookUp()
        if (checks.state(SPEND_ID) !is EspressoChecks.State.Checked) fail("expected checked")
    }

    @Test
    fun `a spend mined since the last read is compared at once even when the list is unchanged`() = runBlocking {
        var now = 1_800_000_000_000L
        val server = Server(listOf(Triple(200, indexJson(), "\"v1\""), Triple(304, ByteArray(0), null)))
        val checks = checks(server) { now }
        checks.use(owner = "w", network = BitcoinNetwork.Bitcoin)
        // Another vault, mined and not on the list; ours still on its way.
        checks.watch("f0", "bbbb", spendConfirmed = true, spendHeight = 978_900)
        checks.watch(FUNDING_ID, SPEND_ID, spendConfirmed = false, spendHeight = null)
        checks.lookUp()
        assertEquals(EspressoChecks.State.WaitingForBlock, checks.state(SPEND_ID))

        // Ours is mined 30 seconds later: never compared, so it is not said to
        // be missing from a list read before it was mined, and it is looked
        // up at once, though a minute has not passed.
        now += 30_000
        checks.watch(FUNDING_ID, SPEND_ID, spendConfirmed = true, spendHeight = 978_931)
        assertEquals(EspressoChecks.State.Looking, checks.state(SPEND_ID))
        checks.lookUp()

        assertEquals(2, server.requests.size)
        assertEquals("\"v1\"", server.requests[1].ifNoneMatch)
        if (checks.state(SPEND_ID) !is EspressoChecks.State.Checked) fail("expected checked from the kept list")
    }

    @Test
    fun `says when the list cannot be reached`() = runBlocking {
        val now = 1_800_000_000_000L
        val checks = checks(Server(emptyList())) { now }
        checks.use(owner = "w", network = BitcoinNetwork.Bitcoin)
        checks.watch(FUNDING_ID, SPEND_ID, spendConfirmed = true, spendHeight = 978_931)
        checks.lookUp()
        assertEquals(
            EspressoChecks.State.NotListed(lookedAtMillis = now, scannedPast = false, unreachable = true),
            checks.state(SPEND_ID),
        )
    }

    @Test
    fun `says when the list has read past the spend without it`() = runBlocking {
        val server = Server(listOf(Triple(200, indexJson(tip = 979_000, includeOurs = false), null)))
        val checks = checks(server)
        checks.use(owner = "w", network = BitcoinNetwork.Bitcoin)
        checks.watch(FUNDING_ID, SPEND_ID, spendConfirmed = true, spendHeight = 978_931)
        checks.lookUp()
        val state = checks.state(SPEND_ID) as? EspressoChecks.State.NotListed ?: return@runBlocking fail("expected not listed")
        assertTrue(state.scannedPast)
        assertFalse(state.unreachable)
    }

    @Test
    fun `an answer for a wallet no longer shown is dropped`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val checks = checks(
            EspressoLoader {
                // Held until the test has changed the wallet.
                gate.await()
                EspressoResponse(200, indexJson(), null)
            },
        )
        checks.use(owner = "w", network = BitcoinNetwork.Bitcoin)
        checks.watch(FUNDING_ID, SPEND_ID, spendConfirmed = true, spendHeight = 978_931)
        val lookup = async { checks.lookUp() }
        while (!checks.isLooking) yield()

        checks.use(owner = "other", network = BitcoinNetwork.Bitcoin)
        // The new wallet is not held up by the old wallet's read.
        assertFalse(checks.isLooking)
        gate.complete(Unit)
        lookup.await()

        assertNull(checks.state(SPEND_ID))
        checks.use(owner = "w", network = BitcoinNetwork.Bitcoin)
        assertEquals(EspressoChecks.State.Looking, checks.state(SPEND_ID))
    }
}
