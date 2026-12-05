package com.swedishfrenchpress.felt.Core.Bitcoin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** BIP21 as PRODUCT.md's wallet rules state it. */
class BitcoinRequestParserTest {
    private val address = "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"
    private val signetAddress = "tb1q6rz28mcfaxtmd6v789l9rrlrusdprr9pqcpvkl"

    private fun parse(input: String, network: BitcoinNetwork = BitcoinNetwork.Bitcoin) =
        BitcoinRequestParser.parse(input, network)

    private fun valid(input: String, network: BitcoinNetwork = BitcoinNetwork.Bitcoin): BitcoinRequest =
        (parse(input, network) as BitcoinRequestParse.Valid).request

    @Test
    fun aPlainAddressIsARequestWithNoAmount() {
        assertEquals(BitcoinRequest(address), valid(address))
        assertEquals(BitcoinRequest(address), valid("  $address\n"))
        assertEquals(BitcoinRequest(address), valid("bitcoin:$address"))
    }

    @Test
    fun amountIsWholeBitcoinWithUpToEightDecimals() {
        assertEquals(100_000L, valid("bitcoin:$address?amount=0.001").amountSats)
        assertEquals(1L, valid("bitcoin:$address?amount=0.00000001").amountSats)
        assertEquals(150_000_000L, valid("bitcoin:$address?amount=1.5").amountSats)
        assertEquals(2_100_000_000_000_000L, valid("bitcoin:$address?amount=21000000").amountSats)
        // An amount of nothing is no amount.
        assertNull(valid("bitcoin:$address?amount=0").amountSats)
    }

    @Test
    fun theSchemeIsCaseInsensitive() {
        assertEquals(
            BitcoinRequest(address, 100_000L),
            valid("BITCOIN:BC1QCR8TE4KR609GCAWUTMRZA0J4XV80JY8Z306FYU?AMOUNT=0.001"),
        )
        assertEquals(BitcoinRequest(address), valid("Bitcoin:$address"))
    }

    @Test
    fun labelAndMessageAreIgnored() {
        assertEquals(
            BitcoinRequest(address, 50_000L),
            valid("bitcoin:$address?label=Coffee%20shop&amount=0.0005&message=Thanks%21"),
        )
    }

    @Test
    fun aLightningParameterIsIgnoredAndTheOnchainAddressIsUsed() {
        assertEquals(
            BitcoinRequest(address, 100_000L),
            valid("bitcoin:$address?amount=0.001&lightning=lnbc1pvjluezpp5qqqsyqcyq5rqwzqfqqqsyqcyq5rqwzqf"),
        )
        // With nothing on chain to pay, it is not a Bitcoin address.
        assertEquals(BitcoinRequestParse.NotBitcoin, parse("bitcoin:?lightning=lnbc1pvjluezpp5qqqsyqcyq5rq"))
    }

    @Test
    fun anUnknownRequiredParameterIsRejectedAsUnsupported() {
        assertEquals(BitcoinRequestParse.Unsupported, parse("bitcoin:$address?req-somethingnew=1"))
        assertEquals(BitcoinRequestParse.Unsupported, parse("bitcoin:$address?amount=0.001&REQ-other=x"))
        assertEquals(BitcoinRequestCopy.Unsupported, parse("bitcoin:$address?req-x=1").message)
    }

    @Test
    fun anAmountThatCannotBeReadIsRejectedRatherThanDropped() {
        assertEquals(BitcoinRequestParse.Unsupported, parse("bitcoin:$address?amount=0.000000001"))
        assertEquals(BitcoinRequestParse.Unsupported, parse("bitcoin:$address?amount=-1"))
        assertEquals(BitcoinRequestParse.Unsupported, parse("bitcoin:$address?amount=1e3"))
        assertEquals(BitcoinRequestParse.Unsupported, parse("bitcoin:$address?amount="))
        assertEquals(BitcoinRequestParse.Unsupported, parse("bitcoin:$address?amount=21000001"))
    }

    @Test
    fun anAddressForAnotherNetworkIsRejected() {
        assertEquals(BitcoinRequestParse.WrongNetwork, parse(signetAddress))
        assertEquals(BitcoinRequestParse.WrongNetwork, parse("bitcoin:$signetAddress?amount=0.001"))
        assertEquals(BitcoinRequestParse.WrongNetwork, parse(address, BitcoinNetwork.Signet))
        assertEquals(BitcoinRequestParse.WrongNetwork, parse(address, BitcoinNetwork.Regtest))
        assertEquals(BitcoinRequestParse.WrongNetwork, parse(signetAddress, BitcoinNetwork.Regtest))
        assertEquals(BitcoinRequest(signetAddress), valid(signetAddress, BitcoinNetwork.Signet))
        assertEquals("This address is for a different Bitcoin network", parse(signetAddress).message)
    }

    @Test
    fun anythingElseIsNotABitcoinAddress() {
        val others = listOf(
            "",
            "hello",
            "lnbc1pvjluezpp5qqqsyqcyq5rqwzqfqqqsyqcyq5rqwzqfqqqsyqcyq5rqwzqfqypq",
            "cashuAeyJ0b2tlbiI6W3sibWludCI6Imh0dHBzOi8v",
            "https://example.com/?amount=1",
            "lightning:$address",
            "user@example.com",
            "bitcoin:",
            "bitcoin:notanaddress?amount=1",
        )
        others.forEach { assertEquals(it, BitcoinRequestParse.NotBitcoin, parse(it)) }
        assertEquals("Not a Bitcoin address", parse("hello").message)
    }

    @Test
    fun aRequestForAnAmountIsWrittenTheWayItIsRead() {
        assertEquals(address, BitcoinRequestParser.uri(address, null))
        assertEquals("bitcoin:$address?amount=0.001", BitcoinRequestParser.uri(address, 100_000L))
        assertEquals("bitcoin:$address?amount=0.00000001", BitcoinRequestParser.uri(address, 1L))
        assertEquals("bitcoin:$address?amount=2", BitcoinRequestParser.uri(address, 200_000_000L))
        val written = BitcoinRequestParser.uri(address, 123_456_789L)
        assertEquals(BitcoinRequest(address, 123_456_789L), valid(written))
    }
}
