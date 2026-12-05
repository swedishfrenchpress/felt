package com.swedishfrenchpress.felt.Core

import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.testing.MemorySettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsManagerTest {
    @Test
    fun defaults() {
        val defaults = SettingsState()
        assertEquals(AmountDisplayPrimary.Sats.rawValue, defaults.homeBalancePrimary)
        assertFalse("balances are shown by default", defaults.hideBalances)
        assertFalse(defaults.appLockEnabled)
        assertEquals("the theme follows the phone by default", AppAppearance.System, defaults.appearance)
        assertEquals(BitcoinNetwork.Bitcoin, defaults.network)
        assertEquals("https://mempool.space/api", defaults.serverUrl)
        assertTrue(defaults.usesDefaultServer)
    }

    @Test
    fun theThemeIsKeptAndAnUnknownStoredValueFollowsThePhone() {
        val store = MemorySettings()
        val manager = SettingsManager(store)

        manager.setAppearance(AppAppearance.Dark)
        assertEquals(AppAppearance.Dark, manager.state.value.appearance)
        assertEquals("dark", store.appearance)
        assertEquals(AppAppearance.Dark, SettingsManager(store).state.value.appearance)
        assertEquals(listOf(null, false, true), AppAppearance.entries.map { it.isDark })

        store.appearance = "sepia"
        assertEquals(AppAppearance.System, SettingsManager(store).state.value.appearance)
    }

    @Test
    fun aReleaseBuildIsAlwaysOnBitcoinWhateverWasStored() {
        val store = MemorySettings().apply { networkId = "regtest" }
        val release = SettingsManager(store, allowsNetworkChoice = false)
        assertEquals(BitcoinNetwork.Bitcoin, release.state.value.network)
        assertEquals("https://mempool.space/api", release.state.value.serverUrl)

        release.setNetwork(BitcoinNetwork.Signet)
        assertEquals(BitcoinNetwork.Bitcoin, release.state.value.network)
        assertEquals("regtest", store.networkId)
    }

    @Test
    fun aDebugBuildCanSwitchNetworkAndEachHasItsOwnDefaultServer() {
        val debug = SettingsManager(MemorySettings(), allowsNetworkChoice = true)
        assertEquals(BitcoinNetwork.Bitcoin, debug.state.value.network)

        debug.setNetwork(BitcoinNetwork.Signet)
        assertEquals(BitcoinNetwork.Signet, debug.state.value.network)
        assertEquals("https://mempool.space/signet/api", debug.state.value.serverUrl)

        debug.setNetwork(BitcoinNetwork.Regtest)
        assertEquals("http://10.0.2.2:3000", debug.state.value.serverUrl)
    }

    @Test
    fun aCustomServerIsKeptPerNetworkAndUseDefaultRestoresIt() {
        val debug = SettingsManager(MemorySettings(), allowsNetworkChoice = true)
        debug.setServerUrl(" https://esplora.example.com/api/ ")
        assertEquals("https://esplora.example.com/api", debug.state.value.serverUrl)
        assertFalse(debug.state.value.usesDefaultServer)

        // Another network does not inherit it.
        debug.setNetwork(BitcoinNetwork.Signet)
        assertTrue(debug.state.value.usesDefaultServer)
        debug.setNetwork(BitcoinNetwork.Bitcoin)
        assertEquals("https://esplora.example.com/api", debug.state.value.serverUrl)

        debug.setServerUrl(null)
        assertEquals("https://mempool.space/api", debug.state.value.serverUrl)
        assertTrue(debug.state.value.usesDefaultServer)
    }

    @Test
    fun theHomeBalanceCycleWritesPrimaryAndPrivateTogether() {
        val manager = SettingsManager(MemorySettings())
        manager.applyHomeBalanceStep(HomeBalanceStep.Fiat)
        assertEquals(AmountDisplayPrimary.Fiat.rawValue, manager.state.value.homeBalancePrimary)
        manager.applyHomeBalanceStep(HomeBalanceStep.Hidden)
        assertTrue(manager.state.value.hideBalances)
        assertEquals(AmountDisplayPrimary.Fiat.rawValue, manager.state.value.homeBalancePrimary)
        manager.applyHomeBalanceStep(HomeBalanceStep.Unit)
        assertFalse(manager.state.value.hideBalances)
        assertEquals(AmountDisplayPrimary.Sats.rawValue, manager.state.value.homeBalancePrimary)
    }
}
