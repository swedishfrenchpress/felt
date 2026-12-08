package com.swedishfrenchpress.felt.Core.Bitcoin

import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AddressUseTest {
    private fun answer(chain: Int, mempool: Int): String =
        """{"address":"bc1qexample","chain_stats":{"funded_txo_count":$chain,"funded_txo_sum":0,""" +
            """"spent_txo_count":0,"spent_txo_sum":0,"tx_count":$chain},"mempool_stats":{"funded_txo_count":$mempool,""" +
            """"funded_txo_sum":0,"spent_txo_count":0,"spent_txo_sum":0,"tx_count":$mempool}}"""

    @Test
    fun anAddressNobodyPaidIsUnused() {
        assertFalse(AddressUse.decodeEsplora(answer(chain = 0, mempool = 0)))
    }

    @Test
    fun aPaymentInABlockOrStillWaitingForOneMakesItUsed() {
        assertTrue(AddressUse.decodeEsplora(answer(chain = 1, mempool = 0)))
        assertTrue(AddressUse.decodeEsplora(answer(chain = 0, mempool = 1)))
        assertTrue(AddressUse.decodeEsplora(answer(chain = 2, mempool = 3)))
    }

    @Test
    fun anAnswerThatCannotBeReadIsNeverTakenForUnused() {
        val unreadable = listOf(
            "",
            "<html>Too many requests</html>",
            "{}",
            """{"error":"not found"}""",
            // One of the two counts is missing.
            """{"chain_stats":{"tx_count":0}}""",
            """{"mempool_stats":{"tx_count":0}}""",
            """{"chain_stats":{},"mempool_stats":{"tx_count":0}}""",
            """{"chain_stats":{"tx_count":null},"mempool_stats":{"tx_count":0}}""",
            """{"chain_stats":{"tx_count":-1},"mempool_stats":{"tx_count":0}}""",
            "[]",
        )
        for (text in unreadable) {
            assertThrows("Read as an answer: $text", Exception::class.java) { AddressUse.decodeEsplora(text) }
        }
    }
}
