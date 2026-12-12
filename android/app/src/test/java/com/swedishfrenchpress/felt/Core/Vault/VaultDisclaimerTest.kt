package com.swedishfrenchpress.felt.Core.Vault

import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.WalletManager
import com.swedishfrenchpress.felt.Core.WalletState
import com.swedishfrenchpress.felt.testing.FakeWalletEngine
import com.swedishfrenchpress.felt.testing.MemorySecureStorage
import com.swedishfrenchpress.felt.testing.MemorySettings
import com.swedishfrenchpress.felt.testing.MemoryWalletCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultDisclaimerTest {
    private val engine = FakeWalletEngine()
    private val storage = MemorySecureStorage()
    private val cache = MemoryWalletCache()
    private val settingsStore = MemorySettings()
    private val settings = SettingsManager(settingsStore, offersRegtest = true)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun manager() = WalletManager(
        secureStorage = storage,
        walletStore = cache,
        settingsManager = settings,
        engine = engine,
        syncsAutomatically = false,
        allowsDebugLaunch = true,
        scope = scope,
    )

    @Test
    fun disclaimerAppliesToMainnetOnly() {
        assertTrue(WalletState(network = BitcoinNetwork.Bitcoin, vaultDisclaimerAccepted = false).requiresVaultDisclaimer)
        assertFalse(WalletState(network = BitcoinNetwork.Bitcoin, vaultDisclaimerAccepted = true).requiresVaultDisclaimer)
        assertFalse(WalletState(network = BitcoinNetwork.Signet, vaultDisclaimerAccepted = false).requiresVaultDisclaimer)
        assertFalse(WalletState(network = BitcoinNetwork.Signet, vaultDisclaimerAccepted = true).requiresVaultDisclaimer)
        assertFalse(WalletState(network = BitcoinNetwork.Regtest, vaultDisclaimerAccepted = false).requiresVaultDisclaimer)
    }

    @Test
    fun acceptancePersistsForWalletAndResetsOnDelete() = runBlocking {
        settings.setNetwork(BitcoinNetwork.Bitcoin)
        val first = manager()
        assertFalse(first.state.value.vaultDisclaimerAccepted)
        assertTrue(first.state.value.requiresVaultDisclaimer)

        first.acceptVaultDisclaimer()
        assertTrue(first.state.value.vaultDisclaimerAccepted)
        assertFalse(first.state.value.requiresVaultDisclaimer)
        assertTrue(cache.vaultDisclaimerAccepted)

        // A fresh manager reads the saved acknowledgement from the wallet store.
        val reloaded = manager()
        assertTrue(reloaded.state.value.vaultDisclaimerAccepted)
        assertFalse(reloaded.state.value.requiresVaultDisclaimer)

        // Deleting the wallet clears wallet.* storage and resets the disclaimer.
        reloaded.deleteWallet()
        assertFalse(cache.vaultDisclaimerAccepted)
        assertFalse(reloaded.state.value.vaultDisclaimerAccepted)
        assertTrue(reloaded.state.value.requiresVaultDisclaimer)
    }

    @Test
    fun signetSkipsDisclaimerWithoutWaivingMainnet() {
        settings.setNetwork(BitcoinNetwork.Signet)
        val signet = manager()
        assertFalse(signet.state.value.requiresVaultDisclaimer)

        settings.setNetwork(BitcoinNetwork.Bitcoin)
        val mainnet = manager()
        assertTrue(mainnet.state.value.requiresVaultDisclaimer)
    }
}
