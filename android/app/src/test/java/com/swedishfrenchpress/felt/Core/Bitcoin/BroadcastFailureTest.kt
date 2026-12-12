package com.swedishfrenchpress.felt.Core.Bitcoin

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * What a failed broadcast call says about a payment (PRODUCT.md, Sending).
 * Only a clear refusal is a failure; anything else leaves the outcome unknown.
 */
class BroadcastFailureTest {
    @Test
    fun aClientErrorAnswerIsTheServerRefusingThePayment() {
        assertEquals(
            BroadcastFailure.Rejected,
            BroadcastFailure.of(400, "sendrawtransaction RPC error: bad-txns-inputs-missingorspent"),
        )
        assertEquals(BroadcastFailure.Rejected, BroadcastFailure.of(422, "min relay fee not met"))
        assertEquals(BroadcastFailure.Rejected, BroadcastFailure.of(400, null))
    }

    @Test
    fun aRefusalThatSaysTheServerHasItAlreadyIsAPaymentSent() {
        listOf(
            "sendrawtransaction RPC error: Transaction already in block chain",
            "sendrawtransaction RPC error: txn-already-in-mempool",
            "sendrawtransaction RPC error: TXN-ALREADY-KNOWN",
            "Transaction already known",
        ).forEach { message ->
            assertEquals(message, BroadcastFailure.AlreadyKnown, BroadcastFailure.of(400, message))
        }
    }

    @Test
    fun anythingElseSaysNothingAboutWhetherItArrived() {
        // No answer at all: a timeout or a dropped connection.
        assertEquals(BroadcastFailure.Unknown, BroadcastFailure.of(null, null))
        // A gateway in front of a server that may have taken it.
        assertEquals(BroadcastFailure.Unknown, BroadcastFailure.of(502, "Bad Gateway"))
        assertEquals(BroadcastFailure.Unknown, BroadcastFailure.of(504, "txn-already-known"))
        assertEquals(BroadcastFailure.Unknown, BroadcastFailure.of(301, "Moved"))
        // Ambiguous timeout and rate-limit responses must never encourage re-broadcasting.
        assertEquals(BroadcastFailure.Unknown, BroadcastFailure.of(408, "Request Timeout"))
        assertEquals(BroadcastFailure.Unknown, BroadcastFailure.of(429, "Too Many Requests"))
    }
}
