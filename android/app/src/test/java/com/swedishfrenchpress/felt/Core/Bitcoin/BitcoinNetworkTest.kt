package com.swedishfrenchpress.felt.Core.Bitcoin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The servers each network asks, and offers by name (PRODUCT.md, Settings, Server). */
class BitcoinNetworkTest {
    @Test
    fun bitcoinAsksBlockstreamFirstAndMempoolSpaceWhenItDoesNotAnswer() {
        assertEquals("https://blockstream.info/api", BitcoinNetwork.Bitcoin.defaultServerUrl)
        assertEquals("https://mempool.space/api", BitcoinNetwork.Bitcoin.backupServerUrl)
    }

    @Test
    fun signetAsksBlockstreamFirstAndRegtestHasNoBackup() {
        assertEquals("https://blockstream.info/signet/api", BitcoinNetwork.Signet.defaultServerUrl)
        assertEquals("https://mempool.space/signet/api", BitcoinNetwork.Signet.backupServerUrl)
        assertEquals("http://10.0.2.2:3000", BitcoinNetwork.Regtest.defaultServerUrl)
        assertNull(BitcoinNetwork.Regtest.backupServerUrl)
    }

    /** The Server screen's menu: the default first, then its backup, each by name. */
    @Test
    fun thePublicServersAreOfferedByNameWithTheDefaultFirst() {
        assertEquals(
            listOf(
                PublicServer("blockstream.info", "https://blockstream.info/api"),
                PublicServer("mempool.space", "https://mempool.space/api"),
            ),
            BitcoinNetwork.Bitcoin.publicServers,
        )
        assertEquals(
            listOf(
                PublicServer("blockstream.info", "https://blockstream.info/signet/api"),
                PublicServer("mempool.space", "https://mempool.space/signet/api"),
            ),
            BitcoinNetwork.Signet.publicServers,
        )
        // A local Regtest has no public server, so the screen shows no menu.
        assertEquals(emptyList<PublicServer>(), BitcoinNetwork.Regtest.publicServers)
    }

    @Test
    fun theExplorerStaysMempoolSpaceWhateverServerIsAsked() {
        assertEquals("https://mempool.space", BitcoinNetwork.Bitcoin.explorerBaseUrl)
        assertEquals("https://mempool.space/signet", BitcoinNetwork.Signet.explorerBaseUrl)
        assertNull(BitcoinNetwork.Regtest.explorerBaseUrl)
    }

    /** SHRINCSnet's own explorer is its only server, with no backup. */
    @Test
    fun shrincsnetAsksItsOwnServerOnly() {
        assertEquals("https://mempool.shrincsnet.com/api", BitcoinNetwork.Shrincsnet.defaultServerUrl)
        assertNull(BitcoinNetwork.Shrincsnet.backupServerUrl)
        assertEquals(
            listOf(PublicServer("mempool.shrincsnet.com", "https://mempool.shrincsnet.com/api")),
            BitcoinNetwork.Shrincsnet.publicServers,
        )
    }

    /**
     * SHRINCSnet is a signet: Signet's addresses and coin type, its own
     * store and explorer, its own server only, and no vault.
     */
    @Test
    fun shrincsnetIsASignetOfItsOwn() {
        val network = BitcoinNetwork.Shrincsnet
        assertTrue(network.isSignet)
        assertTrue(BitcoinNetwork.Signet.isSignet)
        assertFalse(BitcoinNetwork.Bitcoin.isSignet)
        assertFalse(BitcoinNetwork.Regtest.isSignet)
        assertEquals("shrincsnet", network.id)
        assertEquals("SHRINCSnet", network.displayName)
        assertEquals("https://mempool.shrincsnet.com/tx/ab", network.transactionUrl("ab"))
        assertFalse(network.hasVault)
        assertFalse(network.allowsCustomServer)
        assertTrue(BitcoinNetwork.Signet.hasVault)
        assertTrue(BitcoinNetwork.Signet.allowsCustomServer)
        assertEquals(150_000L, network.blockIntervalMillis)
        assertEquals(600_000L, BitcoinNetwork.Signet.blockIntervalMillis)
    }

    /** Bitcoin, Signet and SHRINCSnet are offered in every build; Regtest only in a debug build. */
    @Test
    fun shrincsnetIsOfferedInEveryBuild() {
        assertEquals(
            listOf(BitcoinNetwork.Bitcoin, BitcoinNetwork.Signet, BitcoinNetwork.Shrincsnet),
            BitcoinNetwork.available(offersRegtest = false),
        )
        assertEquals(
            listOf(BitcoinNetwork.Bitcoin, BitcoinNetwork.Signet, BitcoinNetwork.Shrincsnet, BitcoinNetwork.Regtest),
            BitcoinNetwork.available(offersRegtest = true),
        )
    }
}
