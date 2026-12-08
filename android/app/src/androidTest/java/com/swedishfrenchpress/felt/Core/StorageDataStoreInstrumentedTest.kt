package com.swedishfrenchpress.felt.Core

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.Platform.AndroidSecureStorage
import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StorageDataStoreInstrumentedTest {
    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun removePrefixClearsOnlyTheKeysUnderIt() {
        val store = DataStorePreferenceStore(context, uniqueStoreName("prefix_removal"))
        store.putString("wallet.text", "value")
        store.putBoolean("wallet.flag", true)
        store.putLong("wallet.long", 2L)
        store.putString("settings.text", "kept")

        store.removePrefix(listOf("wallet."))

        assertNull(store.string("wallet.text"))
        assertFalse(store.boolean("wallet.flag", false))
        assertEquals(0L, store.long("wallet.long", 0L))
        assertEquals("kept", store.string("settings.text"))
    }

    @Test
    fun settingsReadSnapshotIsStableAndReleasedAfterFailure() {
        val store = DataStorePreferenceStore(context, uniqueStoreName("read_snapshot"))
        store.putString("value", "before")
        runCatching {
            store.withReadSnapshot {
                store.putString("value", "after")
                assertEquals("before", store.string("value"))
                store.withReadSnapshot { assertEquals("before", store.string("value")) }
                error("leave the snapshot")
            }
        }
        assertEquals("after", store.string("value"))
    }

    @Test
    fun walletStoreKeepsItsCacheAcrossReloadAndClearsItWithTheWallet() {
        val storeName = uniqueStoreName("wallet_store")
        val transaction = WalletTransaction(
            id = "ab".repeat(32),
            amount = 21_000,
            type = TransactionType.Incoming,
            dateEpochMillis = 1_750_000_000_000,
            status = TransactionStatus.Pending,
            address = "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu",
        )
        val store = WalletStore(context, storeName)
        store.balance = 42_000
        store.saveTransactions(listOf(transaction))
        store.saveFirstSeen(mapOf(transaction.id to 1_750_000_000_000))
        store.pendingFullScanNetworks = setOf("signet", "bitcoin")

        val reloaded = WalletStore(context, storeName)
        assertEquals(42_000L, reloaded.balance)
        assertEquals(listOf(transaction), reloaded.loadTransactions())
        assertEquals(mapOf(transaction.id to 1_750_000_000_000), reloaded.loadFirstSeen())
        assertEquals(setOf("bitcoin", "signet"), reloaded.pendingFullScanNetworks)

        reloaded.removeAllWalletData()

        val cleared = WalletStore(context, storeName)
        assertEquals(0L, cleared.balance)
        assertTrue(cleared.loadTransactions().isEmpty())
        assertTrue(cleared.loadFirstSeen().isEmpty())
        assertTrue(cleared.pendingFullScanNetworks.isEmpty())
    }

    @Test
    fun settingsStoreKeepsOneServerPerNetwork() {
        val storeName = uniqueStoreName("settings_store")
        val store = SettingsStore(context, storeName)
        assertNull(store.networkId)
        assertNull(store.serverUrl(BitcoinNetwork.Bitcoin))

        store.networkId = BitcoinNetwork.Signet.id
        store.setServerUrl(BitcoinNetwork.Signet, "https://signet.example.com/api")

        val reloaded = SettingsStore(context, storeName)
        assertEquals("signet", reloaded.networkId)
        assertEquals("https://signet.example.com/api", reloaded.serverUrl(BitcoinNetwork.Signet))
        // A custom server belongs to the network it was set on.
        assertNull(reloaded.serverUrl(BitcoinNetwork.Bitcoin))
        assertNull(reloaded.serverUrl(BitcoinNetwork.Regtest))

        reloaded.setServerUrl(BitcoinNetwork.Signet, null)
        assertNull(SettingsStore(context, storeName).serverUrl(BitcoinNetwork.Signet))
    }

    @Test
    fun displayPreferencesPersistAcrossReload() {
        val storeName = uniqueStoreName("settings_store")
        val store = SettingsStore(context, storeName)
        assertFalse(store.useBitcoinSymbol)
        assertFalse(store.hideBalances)
        assertFalse(store.showFiatBalance)
        assertEquals("system", store.appearance)
        assertEquals("blocks", store.theme)

        store.useBitcoinSymbol = true
        store.appearance = "light"
        store.theme = "tulip"
        store.hideBalances = true
        store.showFiatBalance = true
        store.bitcoinPriceCurrency = "EUR"

        val reloaded = SettingsStore(context, storeName)
        assertTrue(reloaded.useBitcoinSymbol)
        assertTrue(reloaded.hideBalances)
        assertTrue(reloaded.showFiatBalance)
        assertEquals("EUR", reloaded.bitcoinPriceCurrency)
        assertEquals("light", reloaded.appearance)
        assertEquals("tulip", reloaded.theme)
    }

    @Test
    fun priceCacheIsKeptPerCurrency() {
        val store = SettingsStore(context, uniqueStoreName("settings_store"))

        store.setCachedPrice(100_000.0, "USD")
        store.setCachedPriceDate(1_234L, "USD")

        assertEquals(100_000.0, store.cachedPrice("usd") ?: 0.0, 0.0)
        assertEquals(1_234L, store.cachedPriceDate("USD"))
        assertNull(store.cachedPrice("EUR"))
        assertNull(store.cachedPriceDate("EUR"))
    }

    @Test
    fun androidSecureStorageDeletesStoredSecrets() {
        val storage = AndroidSecureStorage(context)
        val key = "instrumented.secret.${UUID.randomUUID()}"

        storage.saveString(key, "secret-value")

        assertEquals("secret-value", storage.loadString(key))

        storage.delete(key)

        assertFalse(storage.contains(key))
        assertNull(storage.loadString(key))
    }

    private fun uniqueStoreName(prefix: String): String = "$prefix.${UUID.randomUUID()}"
}
