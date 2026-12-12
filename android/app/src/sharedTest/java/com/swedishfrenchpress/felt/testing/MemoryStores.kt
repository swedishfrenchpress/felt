package com.swedishfrenchpress.felt.testing

import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.Protocols.SecureStorage
import com.swedishfrenchpress.felt.Core.SettingsPersistence
import com.swedishfrenchpress.felt.Core.Vault.VaultRecord
import com.swedishfrenchpress.felt.Core.Vault.VaultRecordStore
import com.swedishfrenchpress.felt.Core.WalletCache
import com.swedishfrenchpress.felt.Models.WalletTransaction

/** The seed store, in memory. */
class MemorySecureStorage : SecureStorage {
    private val values = mutableMapOf<String, String>()

    override fun loadString(key: String): String? = values[key]

    override fun saveString(key: String, value: String) {
        values[key] = value
    }

    override fun delete(key: String) {
        values.remove(key)
    }

    override fun contains(key: String): Boolean = key in values
}

/** The wallet's cache, in memory. */
class MemoryWalletCache : WalletCache {
    override var balance: Long = 0L
    private var transactions = emptyList<WalletTransaction>()
    private var firstSeen = emptyMap<String, Long>()
    override var pendingFullScanNetworks: Set<String> = emptySet()
    override var vaultDisclaimerAccepted: Boolean = false
    private val pinnedReceiveIndices = mutableMapOf<String, Int>()

    override fun loadTransactions(): List<WalletTransaction> = transactions

    override fun saveTransactions(transactions: List<WalletTransaction>) {
        this.transactions = transactions
    }

    override fun loadFirstSeen(): Map<String, Long> = firstSeen

    override fun saveFirstSeen(firstSeen: Map<String, Long>) {
        this.firstSeen = firstSeen
    }

    override fun pinnedReceiveIndex(networkId: String): Int? = pinnedReceiveIndices[networkId]

    override fun setPinnedReceiveIndex(networkId: String, index: Int?) {
        if (index == null) pinnedReceiveIndices.remove(networkId) else pinnedReceiveIndices[networkId] = index
    }

    override fun removeAllWalletData() {
        balance = 0L
        transactions = emptyList()
        firstSeen = emptyMap()
        pendingFullScanNetworks = emptySet()
        vaultDisclaimerAccepted = false
        pinnedReceiveIndices.clear()
    }
}

/** The vault's records, in memory, with every write kept in order. */
class MemoryVaultStore : VaultRecordStore {
    private val values = mutableMapOf<String, String>()

    /** Every record written, oldest first. */
    val writes = mutableListOf<VaultRecord>()

    /**
     * The only record there is, or null. Tests use one wallet on one network.
     * The vault's trips, kept beside it, are not its record.
     */
    val record: VaultRecord?
        get() = values.filterKeys { it.startsWith("vault.v1.") }.values.singleOrNull()?.let(VaultRecord::decode)

    override fun load(key: String): String? = values[key]

    override fun save(key: String, value: String) {
        values[key] = value
        VaultRecord.decode(value)?.let { writes += it }
    }

    override fun clearAll() {
        values.clear()
    }
}

/** Settings, in memory, with the same defaults as the real store. */
class MemorySettings : SettingsPersistence {
    override var useBitcoinSymbol = true
    override var showFiatBalance = false
    override var bitcoinPriceCurrency = "USD"
    override var amountDisplayPrimary = "fiat"
    override var homeBalancePrimary = "sats"
    override var hideBalances = false
    override var appearance = "system"
    override var theme = "blocks"
    override var appLockEnabled = false
    override var lockBeforeSending = false
    override var notificationsEnabled = true
    override var appIcon: String? = null
    override var onboardingCompleted = false
    override var walletRestoreIncomplete = false
    override var networkId: String? = null
    override var priceEnabled = false
    override var priceCurrencyCode = "USD"
    override var autoUpdateCheckEnabled = true
    override var lastUpdateCheckEpochMillis: Long? = null
    override var dismissedUpdateVersionCode: Int? = null
    private val serverUrls = mutableMapOf<BitcoinNetwork, String>()
    private val prices = mutableMapOf<String, Double>()
    private val priceDates = mutableMapOf<String, Long>()

    override fun serverUrl(network: BitcoinNetwork): String? = serverUrls[network]

    override fun setServerUrl(network: BitcoinNetwork, url: String?) {
        if (url == null) serverUrls.remove(network) else serverUrls[network] = url
    }

    override fun cachedPrice(currency: String): Double? = prices[currency.uppercase()]

    override fun setCachedPrice(price: Double, currency: String) {
        prices[currency.uppercase()] = price
    }

    override fun cachedPriceDate(currency: String): Long? = priceDates[currency.uppercase()]

    override fun setCachedPriceDate(epochMillis: Long, currency: String) {
        priceDates[currency.uppercase()] = epochMillis
    }
}
