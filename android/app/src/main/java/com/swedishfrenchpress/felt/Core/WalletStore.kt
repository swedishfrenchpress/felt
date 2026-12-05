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
    fun removeAllWalletData()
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

    override fun removeAllWalletData() {
        store.removePrefix(listOf(StorageKeys.walletDataPrefix))
    }
}
