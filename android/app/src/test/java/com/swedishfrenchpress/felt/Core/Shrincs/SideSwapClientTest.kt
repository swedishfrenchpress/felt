package com.swedishfrenchpress.felt.Core.Shrincs

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * SideSwap's JSON-RPC, over a transport that answers with recorded or
 * hand-written messages. Nothing here reaches SideSwap.
 */
class SideSwapClientTest {
    /** Answers each request with [replies], in turn, as the socket would deliver them; keeps what was asked. */
    private class Recorded(private vararg val replies: String) : SideSwapTransport {
        val requests = mutableListOf<String>()

        override suspend fun exchange(request: String, accept: (String) -> Boolean): String {
            requests += request
            return replies.firstOrNull(accept) ?: throw IllegalStateException("No answer to $request")
        }
    }

    private fun params(request: String) = Json.parseToJsonElement(request).jsonObject["params"]!!.jsonObject

    private fun method(request: String) = Json.parseToJsonElement(request).jsonObject["method"]!!.jsonPrimitive.content

    /** SideSwap's own answer to `server_status`, read once from its public API on 2026-12-11. */
    private val recordedServerStatus = """
        {"id":1,"method":"server_status","result":{"bitcoin_fee_rates":[{"blocks":2,"value":1.0},{"blocks":4,"value":1.0},
        {"blocks":6,"value":1.0},{"blocks":12,"value":1.0},{"blocks":24,"value":1.0}],"elements_fee_rate":0.1,
        "min_peg_in_amount":10000,"min_peg_out_amount":25000,"min_submit_amount":2000,"peg_out_bitcoin_tx_vsize":141,
        "policy_asset":"6f0279e9ed041c3d710a9f57d0c02928416460c4b722ae3457a11eec381c526d","price_band":0.101,
        "server_fee_percent_peg_in":0.1,"server_fee_percent_peg_out":0.1,"upload_url":"https://api.sideswap.io/json-rpc"}}
    """.trimIndent()

    @Test
    fun readsSideSwapsOwnServerStatus() = runBlocking {
        val transport = Recorded(recordedServerStatus)
        val status = SideSwapClient(transport).serverStatus()
        assertEquals(10_000L, status.minPegInAmount)
        assertEquals(25_000L, status.minPegOutAmount)
        assertEquals(0.1, status.serverFeePercentPegOut, 1e-9)
        assertEquals(0.1, status.elementsFeeRate, 1e-9)
        val request = Json.parseToJsonElement(transport.requests.single()).jsonObject
        assertEquals("server_status", request["method"]!!.jsonPrimitive.content)
        assertEquals(1, request["id"]!!.jsonPrimitive.int)
        assertEquals("null", request["params"].toString())
    }

    @Test
    fun aPegInAsksForBitcoinIntoTheStagingAddress() = runBlocking {
        val transport = Recorded("""{"id":1,"result":{"order_id":"order-in","peg_addr":"bc1qpegin","created_at":1800000000000}}""")
        val order = SideSwapClient(transport).createPegIn("lq1qqstaging")
        assertEquals("peg", method(transport.requests.single()))
        val sent = params(transport.requests.single())
        assertTrue(sent["peg_in"]!!.jsonPrimitive.boolean)
        assertEquals("lq1qqstaging", sent["recv_addr"]!!.jsonPrimitive.content)
        assertNull("A peg-in names no blocks", sent["blocks"])
        assertEquals(SideSwapClient.PegOrder("order-in", "bc1qpegin", "lq1qqstaging", isPegIn = true, createdAtMillis = 1_800_000_000_000), order)
    }

    @Test
    fun aPegOutAsksForBitcoinBackToTheWalletAfterTwoBlocks() = runBlocking {
        val transport = Recorded("""{"id":1,"result":{"order_id":"order-out","peg_addr":"lq1qqpegout"}}""")
        val order = SideSwapClient(transport).createPegOut("bc1qwallet")
        val sent = params(transport.requests.single())
        assertFalse(sent["peg_in"]!!.jsonPrimitive.boolean)
        assertEquals("bc1qwallet", sent["recv_addr"]!!.jsonPrimitive.content)
        assertEquals(2, sent["blocks"]!!.jsonPrimitive.int)
        assertEquals("lq1qqpegout", order.pegAddress)
        assertEquals("bc1qwallet", order.receiveAddress)
        assertFalse(order.isPegIn)
        // No time from SideSwap: the order dates from now.
        assertTrue(System.currentTimeMillis() - order.createdAtMillis < 60_000)
    }

    @Test
    fun readsAnOrdersStatusAndItsPayout() = runBlocking {
        val transport = Recorded(
            """
            {"id":1,"result":{"order_id":"order-out","peg_in":false,"addr":"lq1qqpegout","addr_recv":"bc1qwallet",
            "created_at":1800000000000,"expires_at":1800086400000,"list":[{"tx_hash":"spend","vout":0,"amount":47000,
            "payout":46100,"payout_txid":"payout","tx_state":"Done","tx_state_code":3,"detected_confs":2,"total_confs":2,
            "created_at":1800000060000}]}}
            """.trimIndent(),
        )
        val status = SideSwapClient(transport).pegStatus("order-out", isPegIn = false)
        val sent = params(transport.requests.single())
        assertEquals("order-out", sent["order_id"]!!.jsonPrimitive.content)
        assertFalse(sent["peg_in"]!!.jsonPrimitive.boolean)
        assertEquals("bc1qwallet", status.receiveAddress)
        val entry = status.list.single()
        assertEquals("Done", entry.txState)
        assertEquals(46_100L, entry.payout)
        assertEquals("payout", entry.payoutTxid)
        assertEquals(2, entry.detectedConfs)
    }

    @Test
    fun anOrderSideSwapHasSeenNothingForHasAnEmptyList() = runBlocking {
        val transport = Recorded("""{"id":1,"result":{"order_id":"o","peg_in":true,"addr":"bc1qpegin","addr_recv":"lq1qq","list":[]}}""")
        assertTrue(SideSwapClient(transport).pegStatus("o", isPegIn = true).list.isEmpty())
    }

    @Test
    fun skipsMessagesThatAreNotTheAnswer() = runBlocking {
        val transport = Recorded(
            """{"method":"peg_status","params":{"order_id":"o"}}""",
            "not json at all",
            """{"id":7,"result":{}}""",
            """{"id":1,"result":{"order_id":"o","peg_addr":"bc1q"}}""",
        )
        assertEquals("bc1q", SideSwapClient(transport).createPegIn("lq1qq").pegAddress)
    }

    @Test
    fun saysSideSwapsErrorInItsOwnWords() = runBlocking {
        val transport = Recorded("""{"id":1,"error":{"code":-32000,"message":"invalid receive address"}}""")
        try {
            SideSwapClient(transport).createPegOut("nonsense")
            fail("SideSwap refused it")
        } catch (error: SideSwapClient.SideSwapException.Server) {
            assertEquals("SideSwap: invalid receive address", error.message)
        }
    }

    @Test
    fun anAnswerWithoutAResultIsUnexpected() = runBlocking {
        for (reply in listOf("""{"id":1}""", """{"id":1,"result":null}""", """{"id":1,"result":{"order_id":"o"}}""")) {
            try {
                SideSwapClient(Recorded(reply)).createPegIn("lq1qq")
                fail(reply)
            } catch (error: SideSwapClient.SideSwapException.InvalidResponse) {
                assertEquals("Unexpected response from SideSwap.", error.message)
            }
        }
    }

    @Test
    fun givesUpAfterItsTimeout() = runBlocking {
        val silent = SideSwapTransport { _, _ -> awaitCancellation() }
        try {
            SideSwapClient(silent, timeoutMillis = 50).serverStatus()
            fail("Nothing answered")
        } catch (error: SideSwapClient.SideSwapException.TimedOut) {
            assertEquals("SideSwap request timed out. Please try again.", error.message)
        }
    }

    @Test
    fun anOrderSurvivesBeingKept() {
        val order = SideSwapClient.PegOrder("o", "lq1qqpegout", "bc1qwallet", isPegIn = false, createdAtMillis = 5, spendTxid = "s", expectedAmountSats = 47_000)
        val json = Json.encodeToString(SideSwapClient.PegOrder.serializer(), order)
        assertEquals(order, Json.decodeFromString(SideSwapClient.PegOrder.serializer(), json))
        // An order kept before it was paid has neither.
        val unpaid = Json.decodeFromString(
            SideSwapClient.PegOrder.serializer(),
            """{"orderId":"o","pegAddress":"p","receiveAddress":"r","isPegIn":true,"createdAtMillis":1}""",
        )
        assertNull(unpaid.spendTxid)
        assertNull(unpaid.expectedAmountSats)
    }
}
