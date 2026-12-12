package com.swedishfrenchpress.felt.Core.Bitcoin

import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.WalletManager
import com.swedishfrenchpress.felt.testing.FakeWalletEngine
import com.swedishfrenchpress.felt.testing.MemorySecureStorage
import com.swedishfrenchpress.felt.testing.MemorySettings
import com.swedishfrenchpress.felt.testing.MemoryWalletCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerUrlPolicyTest {

    @Test
    fun httpsUrlsAreAllowedAndNormalizedOnAllNetworks() {
        for (network in BitcoinNetwork.entries) {
            val result = ServerUrlPolicy.validate("  https://esplora.example.com:50001/api///  ", network)
            assertEquals(
                ServerUrlValidation.Allowed("https://esplora.example.com:50001/api", isLocalHttp = false),
                result,
            )
            assertFalse(ServerUrlPolicy.allowsPlainHttp("https://esplora.example.com/api", network))
            assertFalse(ServerUrlPolicy.isLocalHttp("https://esplora.example.com/api", network))
        }
    }

    @Test
    fun publicHttpIsRefusedOnBitcoinAndSignet() {
        val publicUrls = listOf(
            "http://blockstream.info/api",
            "http://mempool.space/api",
            "http://8.8.8.8:3000",
            "http://172.15.0.1:3000",
            "http://172.32.0.1:3000",
            "http://100.63.255.255:3000",
            "http://100.128.0.1:3000",
            "http://[2001:4860:4860::8888]:3000",
            "http://[::ffff:8.8.8.8]:3000",
            "http://0177.0.0.1:3000",
            "http://local:3000",
            "http://notlocal.com:3000",
        )
        for (network in listOf(BitcoinNetwork.Bitcoin, BitcoinNetwork.Signet)) {
            for (url in publicUrls) {
                assertEquals(url, ServerUrlValidation.RequiresHttps, ServerUrlPolicy.validate(url, network))
                assertFalse(url, ServerUrlPolicy.allowsPlainHttp(url, network))
                assertFalse(url, ServerUrlPolicy.isLocalHttp(url, network))
            }
        }
    }

    @Test
    fun localAndPrivateHttpHostsAreAllowedOnBitcoinAndSignet() {
        val localUrls = listOf(
            "http://localhost:3000",
            "http://esplora.localhost:3000",
            "http://umbrel.local:3002/api",
            "http://127.0.0.1:3000",
            "http://10.0.2.2:3000",
            "http://172.16.0.1:3000",
            "http://172.31.255.254:3000",
            "http://192.168.1.50:3002",
            "http://100.64.0.1:3000",
            "http://100.127.255.254:3000",
            "http://[::1]:3000",
            "http://[fd7a:115c:a1e0::1]:3000",
            "http://[::ffff:192.168.1.10]:3000",
        )
        for (network in listOf(BitcoinNetwork.Bitcoin, BitcoinNetwork.Signet)) {
            for (url in localUrls) {
                val result = ServerUrlPolicy.validate(url, network)
                assertEquals(url, ServerUrlValidation.Allowed(url, isLocalHttp = true), result)
                assertTrue(url, ServerUrlPolicy.allowsPlainHttp(url, network))
                assertTrue(url, ServerUrlPolicy.isLocalHttp(url, network))
            }
        }
    }

    @Test
    fun regtestAllowsPlainHttpWithoutLocalWarning() {
        assertEquals(
            ServerUrlValidation.Allowed("http://regtest.example.com:3000", isLocalHttp = false),
            ServerUrlPolicy.validate("http://regtest.example.com:3000", BitcoinNetwork.Regtest),
        )
        assertTrue(ServerUrlPolicy.allowsPlainHttp("http://regtest.example.com:3000", BitcoinNetwork.Regtest))
        assertFalse(ServerUrlPolicy.isLocalHttp("http://127.0.0.1:3000", BitcoinNetwork.Regtest))
    }

    @Test
    fun malformedAndUnsupportedUrlsAreInvalid() {
        val invalidUrls = listOf(
            "",
            "   ",
            "ftp://esplora.example.com",
            "javascript:alert(1)",
            "https://user:pass@esplora.example.com/api",
            "https://esplora.example.com/api?foo=bar",
            "https://esplora.example.com/api#section",
            "https://",
            "not a url at all",
        )
        for (url in invalidUrls) {
            assertEquals(url, ServerUrlValidation.Invalid, ServerUrlPolicy.validate(url, BitcoinNetwork.Bitcoin))
            assertFalse(url, ServerUrlPolicy.allowsPlainHttp(url, BitcoinNetwork.Bitcoin))
        }
    }

    @Test
    fun settingsManagerFallsBackToDefaultWhenPersistedCustomUrlViolatesPolicy() {
        val store = MemorySettings()
        store.setServerUrl(BitcoinNetwork.Bitcoin, "http://public.example.com/api")
        val settings = SettingsManager(store, offersRegtest = true)

        assertEquals(BitcoinNetwork.Bitcoin.defaultServerUrl, settings.state.value.serverUrl)
        assertTrue(settings.state.value.usesDefaultServer)

        // Local HTTP custom servers are preserved.
        store.setServerUrl(BitcoinNetwork.Bitcoin, "http://192.168.1.40:3002/api")
        val localSettings = SettingsManager(store, offersRegtest = true)
        assertEquals("http://192.168.1.40:3002/api", localSettings.state.value.serverUrl)
        assertFalse(localSettings.state.value.usesDefaultServer)
    }

    @Test
    fun walletManagerUpdateServerRefusesPublicHttpWithoutProbingEngine() = runBlocking {
        val engine = FakeWalletEngine()
        val settings = SettingsManager(MemorySettings(), offersRegtest = true)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val wallet = WalletManager(
                secureStorage = MemorySecureStorage(),
                walletStore = MemoryWalletCache(),
                settingsManager = settings,
                engine = engine,
                syncsAutomatically = false,
                scope = scope,
            )
            wallet.initialize()
            wallet.initializeNewWalletForOnboarding(FakeWalletEngine.TEST_MNEMONIC)
            wallet.completeOnboarding()
            engine.serversAsked.clear()

            assertEquals(
                WalletManager.ServerUpdateResult.RequiresHttps,
                wallet.updateServer("http://public.example.com/api"),
            )
            assertTrue("public http must not even be probed", engine.serversAsked.isEmpty())
            assertEquals(BitcoinNetwork.Bitcoin.defaultServerUrl, settings.state.value.serverUrl)

            assertEquals(
                WalletManager.ServerUpdateResult.Saved,
                wallet.updateServer("http://192.168.1.40:3002/api/"),
            )
            assertEquals("http://192.168.1.40:3002/api", settings.state.value.serverUrl)
            assertEquals("http://192.168.1.40:3002/api", engine.serverUrl)
        } finally {
            scope.cancel()
        }
    }
}
