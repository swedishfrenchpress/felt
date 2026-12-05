package com.swedishfrenchpress.felt.Core

import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.BitcoinAddressValidator.AddressFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BitcoinAddressValidatorTest {
    @Test
    fun acceptsBase58MainnetAndTestnetAddresses() {
        assertTrue(BitcoinAddressValidator.isValidAddress("1BoatSLRHtKNngkdXEeobR76b53LETtpyT"))
        assertTrue(BitcoinAddressValidator.isValidAddress("3J98t1WpEZ73CNmQviecrnyiWrnqRhWNLy"))
        assertTrue(BitcoinAddressValidator.isValidAddress("mipcBbFg9gMiCh81Kj8tqqdgoZub1ZJRfn"))
        assertTrue(BitcoinAddressValidator.isValidAddress("2NBFNJTktNa7GZusGbDbGKRZTxdK9VVez3n"))
    }

    @Test
    fun acceptsBech32AndBech32mAddresses() {
        assertTrue(BitcoinAddressValidator.isValidAddress("bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4"))
        assertTrue(BitcoinAddressValidator.isValidAddress("tb1qrp33g0q5c5txsp9arysrx4k6zdkfs4nce4xj0gdcccefvpysxf3q0sl5k7"))
        assertTrue(BitcoinAddressValidator.isValidAddress("bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqzk5jj0"))
    }

    @Test
    fun rejectsInvalidOrAmbiguousAddresses() {
        assertFalse(BitcoinAddressValidator.isValidAddress("user@example.com"))
        assertFalse(BitcoinAddressValidator.isValidAddress("bc1QW508d6qejxtdg4y5r3zarvary0c5xw7kygt080"))
        assertFalse(BitcoinAddressValidator.isValidAddress("bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kygt080"))
        assertFalse(BitcoinAddressValidator.isValidAddress("1BoatSLRHtKNngkdXEeobR76b53LETtpy0"))
        assertFalse(BitcoinAddressValidator.isValidAddress("ltc1qw508d6qejxtdg4y5r3zarvary0c5xw7kygt080"))
        assertFalse(BitcoinAddressValidator.isValidAddress(""))
        assertFalse(BitcoinAddressValidator.isValidAddress("bc1qw508d6qejxtdg4y5r3zarvary 0c5xw7kv8f3t4"))
    }

    @Test
    fun saysWhichNetworksAnAddressBelongsTo() {
        assertEquals(AddressFamily.Mainnet, BitcoinAddressValidator.family("bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"))
        assertEquals(AddressFamily.Mainnet, BitcoinAddressValidator.family("3J98t1WpEZ73CNmQviecrnyiWrnqRhWNLy"))
        assertEquals(AddressFamily.TestBech32, BitcoinAddressValidator.family("tb1q6rz28mcfaxtmd6v789l9rrlrusdprr9pqcpvkl"))
        assertEquals(AddressFamily.TestBase58, BitcoinAddressValidator.family("mipcBbFg9gMiCh81Kj8tqqdgoZub1ZJRfn"))
        assertNull(BitcoinAddressValidator.family("lnbc1pvjluezpp5qqqsyqcyq5rqwzqfqqqsyqcyq5rqwzqfqqqsyqcyq5rqwzqfqypq"))
    }

    @Test
    fun anAddressIsOnlyValidOnItsOwnNetwork() {
        val mainnet = "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"
        assertTrue(BitcoinAddressValidator.isValidAddress(mainnet, BitcoinNetwork.Bitcoin))
        assertFalse(BitcoinAddressValidator.isValidAddress(mainnet, BitcoinNetwork.Signet))
        assertFalse(BitcoinAddressValidator.isValidAddress(mainnet, BitcoinNetwork.Regtest))

        val signet = "tb1q6rz28mcfaxtmd6v789l9rrlrusdprr9pqcpvkl"
        assertTrue(BitcoinAddressValidator.isValidAddress(signet, BitcoinNetwork.Signet))
        assertFalse(BitcoinAddressValidator.isValidAddress(signet, BitcoinNetwork.Bitcoin))
        assertFalse(BitcoinAddressValidator.isValidAddress(signet, BitcoinNetwork.Regtest))

        // The legacy test forms are shared by every network that is not mainnet.
        val legacyTest = "mipcBbFg9gMiCh81Kj8tqqdgoZub1ZJRfn"
        assertTrue(BitcoinAddressValidator.isValidAddress(legacyTest, BitcoinNetwork.Signet))
        assertTrue(BitcoinAddressValidator.isValidAddress(legacyTest, BitcoinNetwork.Regtest))
        assertFalse(BitcoinAddressValidator.isValidAddress(legacyTest, BitcoinNetwork.Bitcoin))
    }

    @Test
    fun aSegwitAddressFromAQrCodeIsStoredInLowerCase() {
        assertEquals(
            "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu",
            BitcoinAddressValidator.normalized("BC1QCR8TE4KR609GCAWUTMRZA0J4XV80JY8Z306FYU"),
        )
        // Base58 is case-sensitive and stays as it is.
        assertEquals(
            "1BoatSLRHtKNngkdXEeobR76b53LETtpyT",
            BitcoinAddressValidator.normalized(" 1BoatSLRHtKNngkdXEeobR76b53LETtpyT "),
        )
    }
}
