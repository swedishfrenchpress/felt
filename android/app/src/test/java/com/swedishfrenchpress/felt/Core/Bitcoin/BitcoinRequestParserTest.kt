package com.swedishfrenchpress.felt.Core.Bitcoin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
        // With nothing on chain to pay, it is a Lightning invoice, and said to be one.
        assertEquals(BitcoinRequestParse.Lightning, parse("bitcoin:?lightning=lnbc1pvjluezpp5qqqsyqcyq5rq"))
        assertEquals(BitcoinRequestParse.NotBitcoin, parse("bitcoin:?label=nothing"))
    }

    @Test
    fun anUnknownRequiredParameterIsRejectedAsUnsupported() {
        assertEquals(BitcoinRequestParse.Unsupported, parse("bitcoin:$address?req-somethingnew=1"))
        assertEquals(BitcoinRequestParse.Unsupported, parse("bitcoin:$address?amount=0.001&REQ-other=x"))
        assertEquals(BitcoinRequestParse.Unsupported, parse("bitcoin:$address?%72eq-future=1"))
        assertEquals(BitcoinRequestCopy.Unsupported, parse("bitcoin:$address?req-x=1").message)
    }

    @Test
    fun duplicateAmountsAndPercentEncodedAmountsFollowStrictRules() {
        assertEquals(BitcoinRequestParse.Unsupported, parse("bitcoin:$address?amount=0.001&amount=0.002"))
        assertEquals(BitcoinRequestParse.Unsupported, parse("bitcoin:$address?amount=0.001&%61mount=0.002"))
        assertEquals(100_000L, valid("bitcoin:$address?%61mount=0.001").amountSats)
    }

    @Test
    fun anAmountThatCannotBeReadIsRejectedRatherThanDropped() {
        assertEquals(BitcoinRequestParse.Unsupported, parse("bitcoin:$address?amount=0.000000001"))
        assertEquals(BitcoinRequestParse.Unsupported, parse("bitcoin:$address?amount=-1"))
        assertEquals(BitcoinRequestParse.Unsupported, parse("bitcoin:$address?amount=1e3"))
        assertEquals(BitcoinRequestParse.Unsupported, parse("bitcoin:$address?amount="))
        assertEquals(BitcoinRequestParse.Unsupported, parse("bitcoin:$address?amount=21000001"))
    }

    /**
     * Signet and SHRINCSnet spell their addresses alike, but only SHRINCSnet
     * knows Pay-to-Merkle-Root. On Signet such an address is refused:
     * nothing there guards coins sent to it.
     */
    @Test
    fun signetRefusesAShrincsnetAddress() {
        val payToMerkleRoot = "tb1zwqxwmd4mdh8mzercf5zgz9krrmvm6xapdlp3lufxnk9txfez2wsqqkv4ss"
        assertEquals(wrong(AddressNetwork.Shrincsnet, BitcoinNetwork.Signet), parse(payToMerkleRoot, BitcoinNetwork.Signet))
        assertEquals(
            "This address is for SHRINCSnet. This wallet is on Signet.",
            wrong(AddressNetwork.Shrincsnet, BitcoinNetwork.Signet).message,
        )
        assertEquals(wrong(AddressNetwork.Shrincsnet, BitcoinNetwork.Bitcoin), parse(payToMerkleRoot))
        assertEquals(BitcoinRequest(payToMerkleRoot), valid(payToMerkleRoot, BitcoinNetwork.Shrincsnet))
        // An ordinary test address is still Signet's, and SHRINCSnet pays it too.
        assertEquals(BitcoinRequest(signetAddress), valid(signetAddress, BitcoinNetwork.Signet))
        assertEquals(BitcoinRequest(signetAddress), valid(signetAddress, BitcoinNetwork.Shrincsnet))
        assertEquals(wrong(AddressNetwork.Mainnet, BitcoinNetwork.Shrincsnet), parse(address, BitcoinNetwork.Shrincsnet))
    }

    @Test
    fun anAddressForAnotherNetworkIsRejected() {
        assertEquals(wrong(AddressNetwork.Test, BitcoinNetwork.Bitcoin), parse(signetAddress))
        assertEquals(wrong(AddressNetwork.Test, BitcoinNetwork.Bitcoin), parse("bitcoin:$signetAddress?amount=0.001"))
        assertEquals(wrong(AddressNetwork.Mainnet, BitcoinNetwork.Signet), parse(address, BitcoinNetwork.Signet))
        assertEquals(wrong(AddressNetwork.Mainnet, BitcoinNetwork.Regtest), parse(address, BitcoinNetwork.Regtest))
        assertEquals(wrong(AddressNetwork.Test, BitcoinNetwork.Regtest), parse(signetAddress, BitcoinNetwork.Regtest))
        assertEquals(BitcoinRequest(signetAddress), valid(signetAddress, BitcoinNetwork.Signet))
        // The older spellings tell their network by their first character.
        assertEquals(wrong(AddressNetwork.Mainnet, BitcoinNetwork.Signet), parse("1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa", BitcoinNetwork.Signet))
        assertEquals(wrong(AddressNetwork.Mainnet, BitcoinNetwork.Signet), parse("3J98t1WpEZ73CNmQviecrnyiWrnqRhWNLy", BitcoinNetwork.Signet))
        assertEquals(wrong(AddressNetwork.Test, BitcoinNetwork.Bitcoin), parse("mipcBbFg9gMiCh81Kj8tqqdgoZub1ZJRfn"))
    }

    /** Another network's address is refused before a request's parameters are looked at. */
    @Test
    fun anotherNetworksRequestIsNamedForItsNetwork() {
        assertEquals(wrong(AddressNetwork.Test, BitcoinNetwork.Bitcoin), parse("bitcoin:$signetAddress?req-x=1"))
    }

    /**
     * A Lightning invoice is a real way to be paid, so it is named, not
     * called junk. A Lightning address is spelled as an email address is, so
     * it is left as not an address.
     */
    @Test
    fun aLightningInvoiceIsNamed() {
        val lightning = listOf(
            "lnbc2500u1pvjluezpp5qqqsyqcyq5rqwzqfqqqsyqcyq5rqwzqfqqqsyqcyq5rqwzqfqypq",
            "LNBC2500U1PVJLUEZPP5QQQSYQCYQ5RQWZQFQQQSYQCYQ5RQWZQFQQQSYQCYQ5RQWZQFQYPQ",
            "lntb20m1pvjluezpp5qqqsyqcyq5rqwzqfqqqsyqcyq5rqwzqfqqqsyqcyq5rqwzqfqypq",
            "lightning:lnbc2500u1pvjluez",
            "lnurl1dp68gurn8ghj7um9wfmxjcm99e3k7mf0v9cxj0m385ekvcenxc6r2c35xvukxefcv5mkvv34x5ekzd3ev56nyd3hxqurzepexejxxepnxscrvwfnv9nxzcn9xq6xyefhvgcxxcmyxymnserxfq5fns",
        )
        lightning.forEach { assertEquals(it, BitcoinRequestParse.Lightning, parse(it)) }
        assertEquals("four letters are not an invoice", BitcoinRequestParse.NotBitcoin, parse("lnbc"))
        assertEquals(BitcoinRequestParse.NotBitcoin, parse("satoshi@example.com"))
        assertTrue(BitcoinRequestParse.Lightning.isFinishedEntry)
        assertTrue(wrong(AddressNetwork.Mainnet, BitcoinNetwork.Signet).isFinishedEntry)
        assertFalse(BitcoinRequestParse.NotBitcoin.isFinishedEntry)
    }

    /** The words in `docs/product/copy-guidance.md`, Refusals say what they were given. */
    @Test
    fun theRefusalsAreTheSpecifiedWords() {
        assertEquals("Not a Bitcoin address", BitcoinRequestParse.NotBitcoin.message)
        assertEquals(
            "This is for Lightning. felt sends to Bitcoin addresses only.",
            BitcoinRequestParse.Lightning.message,
        )
        assertEquals(
            "This address is for Bitcoin mainnet. This wallet is on Signet.",
            wrong(AddressNetwork.Mainnet, BitcoinNetwork.Signet).message,
        )
        assertEquals(
            "This address is for a test network. This wallet is on Bitcoin mainnet.",
            wrong(AddressNetwork.Test, BitcoinNetwork.Bitcoin).message,
        )
        assertEquals(
            "This address is for Regtest. This wallet is on Signet.",
            wrong(AddressNetwork.Regtest, BitcoinNetwork.Signet).message,
        )
        assertEquals(
            "This address is for a different Bitcoin network",
            wrong(null, BitcoinNetwork.Bitcoin).message,
        )
        // What a scan of a real signet address says on a Bitcoin wallet.
        assertEquals(
            "This address is for a test network. This wallet is on Bitcoin mainnet.",
            parse(signetAddress).message,
        )
    }

    private fun wrong(address: AddressNetwork?, wallet: BitcoinNetwork) =
        BitcoinRequestParse.WrongNetwork(address = address, wallet = wallet)

    @Test
    fun anythingElseIsNotABitcoinAddress() {
        val others = listOf(
            "",
            "hello",
            "cashuAeyJ0b2tlbiI6W3sibWludCI6Imh0dHBzOi8v",
            "https://example.com/?amount=1",
            "user@example.com",
            // One character off: the checksum no longer holds.
            "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyv",
            "bitcoin:",
            "bitcoin:notanaddress?amount=1",
        )
        others.forEach { assertEquals(it, BitcoinRequestParse.NotBitcoin, parse(it)) }
        assertEquals("Not a Bitcoin address", parse("hello").message)
    }
}
