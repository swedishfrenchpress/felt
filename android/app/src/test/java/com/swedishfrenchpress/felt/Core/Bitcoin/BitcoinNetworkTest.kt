package com.swedishfrenchpress.felt.Core.Bitcoin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The servers each network asks, and offers by name (PRODUCT.md, Settings, Server). */
class BitcoinNetworkTest {
    @Test
    fun bitcoinAsksBlockstreamFirstAndMempoolSpaceWhenItDoesNotAnswer() {
        assertEquals("https://blockstream.info/api", BitcoinNetwork.Bitcoin.defaultServerUrl)
        assertEquals("https://mempool.space/api", BitcoinNetwork.Bitcoin.backupServerUrl)
    }

    @Test
    fun signetAsksMempoolSpaceFirstAndRegtestHasNoBackup() {
        assertEquals("https://mempool.space/signet/api", BitcoinNetwork.Signet.defaultServerUrl)
        assertEquals("https://blockstream.info/signet/api", BitcoinNetwork.Signet.backupServerUrl)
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
                PublicServer("mempool.space", "https://mempool.space/signet/api"),
                PublicServer("blockstream.info", "https://blockstream.info/signet/api"),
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
}
