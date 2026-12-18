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
        assertEquals("the appearance follows the phone by default", AppAppearance.System, defaults.appearance)
        assertEquals("the theme is Blocks by default", AppTheme.Blocks, defaults.theme)
        assertEquals(BitcoinNetwork.Bitcoin, defaults.network)
        assertEquals("https://blockstream.info/api", defaults.serverUrl)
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
    fun theAppThemeIsKeptAndAnUnknownStoredValueFallsBackToBlocks() {
        val store = MemorySettings()
        val manager = SettingsManager(store)

        manager.setTheme(AppTheme.Tulip)
        assertEquals(AppTheme.Tulip, manager.state.value.theme)
        assertEquals("tulip", store.theme)
        assertEquals(AppTheme.Tulip, SettingsManager(store).state.value.theme)

        store.theme = "neon"
        assertEquals(AppTheme.Blocks, SettingsManager(store).state.value.theme)
    }

    /**
     * The network choice is not a debug feature: there is nothing to switch
     * it on with, so a release build has it too (PRODUCT.md, Networks). Here
     * the build is a debug one, which offers Regtest as well.
     */
    @Test
    fun everyBuildCanSwitchNetworkAndEachHasItsOwnDefaultServer() {
        val store = MemorySettings()
        val manager = SettingsManager(store, offersRegtest = true)
        assertEquals(BitcoinNetwork.Bitcoin, manager.state.value.network)
        assertEquals("https://blockstream.info/api", manager.state.value.serverUrl)

        manager.setNetwork(BitcoinNetwork.Signet)
        assertEquals(BitcoinNetwork.Signet, manager.state.value.network)
        assertEquals("https://blockstream.info/signet/api", manager.state.value.serverUrl)
        assertEquals("signet", store.networkId)

        manager.setNetwork(BitcoinNetwork.Regtest)
        assertEquals("http://10.0.2.2:3000", manager.state.value.serverUrl)
    }

    @Test
    fun theChosenNetworkIsReadBackAtTheNextLaunchAndAnUnknownOneIsBitcoin() {
        val store = MemorySettings()
        SettingsManager(store, offersRegtest = true).setNetwork(BitcoinNetwork.Regtest)

        val nextLaunch = SettingsManager(store, offersRegtest = true)
        assertEquals(BitcoinNetwork.Regtest, nextLaunch.state.value.network)
        assertEquals("http://10.0.2.2:3000", nextLaunch.state.value.serverUrl)

        store.networkId = "testnet9"
        assertEquals(BitcoinNetwork.Bitcoin, SettingsManager(store).state.value.network)
        store.networkId = null
        assertEquals(BitcoinNetwork.Bitcoin, SettingsManager(store).state.value.network)
    }

    /**
     * PRODUCT.md, Networks: Regtest's server runs on a developer's computer,
     * so only a debug build offers it, on a phone too, since `adb reverse`
     * lets a phone reach that computer. A release build never offers it, and
     * a wallet left on it opens on Bitcoin.
     */
    @Test
    fun onlyADebugBuildOffersRegtestAndAReleaseReadsAWalletLeftOnItAsBitcoin() {
        val store = MemorySettings()
        val debug = SettingsManager(store, offersRegtest = true)
        assertEquals(
            listOf(BitcoinNetwork.Bitcoin, BitcoinNetwork.Signet, BitcoinNetwork.Shrincsnet, BitcoinNetwork.Regtest),
            debug.availableNetworks,
        )
        debug.setNetwork(BitcoinNetwork.Regtest)

        val release = SettingsManager(store, offersRegtest = false)
        // SHRINCSnet is in every build, as Signet is.
        assertEquals(
            listOf(BitcoinNetwork.Bitcoin, BitcoinNetwork.Signet, BitcoinNetwork.Shrincsnet),
            release.availableNetworks,
        )
        assertEquals(BitcoinNetwork.Bitcoin, release.state.value.network)
        assertEquals("https://blockstream.info/api", release.state.value.serverUrl)

        // Leaving it says so once, and the setting is Bitcoin from then on.
        assertTrue(release.leaveNetworkNotOffered())
        assertEquals("bitcoin", store.networkId)
        assertFalse(release.leaveNetworkNotOffered())

        // Signet is in every build, and is never left.
        release.setNetwork(BitcoinNetwork.Signet)
        assertFalse(release.leaveNetworkNotOffered())
        assertEquals(BitcoinNetwork.Signet, SettingsManager(store, offersRegtest = false).state.value.network)
    }

    /**
     * SHRINCSnet always uses its own server, whatever was saved for it: a
     * Signet server shares its first block, so felt could not tell the two
     * apart.
     */
    @Test
    fun shrincsnetIgnoresASavedServer() {
        val store = MemorySettings()
        val manager = SettingsManager(store, offersRegtest = false)
        manager.setNetwork(BitcoinNetwork.Shrincsnet)
        store.setServerUrl(BitcoinNetwork.Shrincsnet, "https://blockstream.info/signet/api")
        val nextLaunch = SettingsManager(store, offersRegtest = false)
        assertEquals(BitcoinNetwork.Shrincsnet, nextLaunch.state.value.network)
        assertEquals("https://mempool.shrincsnet.com/api", nextLaunch.state.value.serverUrl)
        assertTrue(nextLaunch.state.value.usesDefaultServer)
    }

    @Test
    fun aCustomServerIsKeptPerNetworkAndUseDefaultRestoresIt() {
        val manager = SettingsManager(MemorySettings())
        manager.setServerUrl(" https://esplora.example.com/api/ ")
        assertEquals("https://esplora.example.com/api", manager.state.value.serverUrl)
        assertFalse(manager.state.value.usesDefaultServer)

        // Another network does not inherit it.
        manager.setNetwork(BitcoinNetwork.Signet)
        assertTrue(manager.state.value.usesDefaultServer)
        manager.setNetwork(BitcoinNetwork.Bitcoin)
        assertEquals("https://esplora.example.com/api", manager.state.value.serverUrl)

        manager.setServerUrl(null)
        assertEquals("https://blockstream.info/api", manager.state.value.serverUrl)
        assertTrue(manager.state.value.usesDefaultServer)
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

    @Test
    fun appIconStaysIndependentOfThemeAndMigratesLegacyNightAndTulip() {
        // Fresh install: switching theme to Tulip never hijacks the Default app icon.
        val freshStore = MemorySettings()
        val fresh = SettingsManager(freshStore)
        assertEquals(AppIconChoice.Standard, fresh.state.value.appIcon)
        fresh.setTheme(AppTheme.Tulip)
        assertEquals(AppIconChoice.Standard, fresh.state.value.appIcon)

        // Pre-redesign Tulip wallet (theme == "tulip", appIcon unset): keeps Tulip once,
        // and stays Tulip even if theme changes back to Blocks.
        val legacyTulipStore = MemorySettings().apply {
            theme = AppTheme.Tulip.rawValue
            appIcon = null
        }
        val legacyTulip = SettingsManager(legacyTulipStore)
        assertEquals(AppIconChoice.Tulip, legacyTulip.state.value.appIcon)
        legacyTulip.setTheme(AppTheme.Blocks)
        assertEquals(AppIconChoice.Tulip, legacyTulip.state.value.appIcon)

        // Retired "night" raw value migrates cleanly to Goth.
        val legacyNightStore = MemorySettings().apply { appIcon = "night" }
        val legacyNight = SettingsManager(legacyNightStore)
        assertEquals(AppIconChoice.Goth, legacyNight.state.value.appIcon)
        assertEquals("goth", legacyNightStore.appIcon)
    }
}
