package com.swedishfrenchpress.felt.Core

import android.content.Context
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import com.swedishfrenchpress.felt.Core.Protocols.StorageKeys
import com.swedishfrenchpress.felt.Models.WalletTransaction

/**
 * What the app keeps about the wallet beside the wallet engine's own store:
 * the last balance and history it showed, and the bookkeeping a restore needs.
 * None of it is a source of truth for money; the chain is.
 */
interface WalletCache {
    var balance: Long
    fun loadTransactions(): List<WalletTransaction>
    fun saveTransactions(transactions: List<WalletTransaction>)
    fun loadFirstSeen(): Map<String, Long>
    fun saveFirstSeen(firstSeen: Map<String, Long>)

    /** Ids of the networks whose wallet still owes a full scan. */
    var pendingFullScanNetworks: Set<String>

    /**
     * The index of the receive address "Use new address" gave on the network
     * [networkId], which Receive shows until it is paid or replaced. Null
     * when there is none, and Receive shows the lowest unused address.
     */
    fun pinnedReceiveIndex(networkId: String): Int?
    fun setPinnedReceiveIndex(networkId: String, index: Int?)

    /** Whether this wallet has accepted the mainnet experimental-vault disclaimer. */
    var vaultDisclaimerAccepted: Boolean
        get() = false
        set(_) {}

    fun removeAllWalletData()

    /**
     * Text kept for the wallet under a key that starts with
     * [StorageKeys.walletDataPrefix], so [removeAllWalletData] takes it with
     * the wallet (Espresso's check of the wallet's vaults, say).
     */
    fun walletString(key: String): String? = null

    fun putWalletString(key: String, value: String) {}
}

class WalletStore(
    context: Context,
    storeName: String = "wallet_store",
) : WalletCache {
    private val store = DataStorePreferenceStore(context.applicationContext, storeName)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    override var balance: Long
        get() = store.long(StorageKeys.walletBalance, 0L)
        set(value) = store.putLong(StorageKeys.walletBalance, value)

    override fun loadTransactions(): List<WalletTransaction> {
        val raw = store.string(StorageKeys.walletTransactions) ?: return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer(WalletTransaction.serializer()), raw)
        }.getOrDefault(emptyList())
    }

    override fun saveTransactions(transactions: List<WalletTransaction>) {
        store.putString(
            StorageKeys.walletTransactions,
            json.encodeToString(ListSerializer(WalletTransaction.serializer()), transactions),
        )
    }

    override fun loadFirstSeen(): Map<String, Long> {
        val raw = store.string(StorageKeys.walletFirstSeen) ?: return emptyMap()
        return runCatching {
            json.decodeFromString(MapSerializer(String.serializer(), Long.serializer()), raw)
        }.getOrDefault(emptyMap())
    }

    override fun saveFirstSeen(firstSeen: Map<String, Long>) {
        store.putString(
            StorageKeys.walletFirstSeen,
            json.encodeToString(MapSerializer(String.serializer(), Long.serializer()), firstSeen),
        )
    }

    override var pendingFullScanNetworks: Set<String>
        get() {
            val raw = store.string(StorageKeys.walletPendingFullScan) ?: return emptySet()
            return runCatching {
                json.decodeFromString(ListSerializer(String.serializer()), raw).toSet()
            }.getOrDefault(emptySet())
        }
        set(value) = store.putString(
            StorageKeys.walletPendingFullScan,
            json.encodeToString(ListSerializer(String.serializer()), value.sorted()),
        )

    override fun pinnedReceiveIndex(networkId: String): Int? {
        val key = StorageKeys.walletPinnedReceiveIndex(networkId)
        return store.long(key, -1L).takeIf { it >= 0L }?.toInt()
    }

    override fun setPinnedReceiveIndex(networkId: String, index: Int?) {
        val key = StorageKeys.walletPinnedReceiveIndex(networkId)
        if (index == null) store.remove(key) else store.putLong(key, index.toLong())
    }

    override var vaultDisclaimerAccepted: Boolean
        get() = store.boolean(StorageKeys.walletVaultDisclaimerAccepted, false)
        set(value) = store.putBoolean(StorageKeys.walletVaultDisclaimerAccepted, value)

    override fun walletString(key: String): String? = store.string(key)

    override fun putWalletString(key: String, value: String) {
        require(key.startsWith(StorageKeys.walletDataPrefix)) { "Wallet data is kept under the wallet's prefix" }
        store.putString(key, value)
    }

    override fun removeAllWalletData() {
        store.removePrefix(listOf(StorageKeys.walletDataPrefix))
    }
}
