package com.swedishfrenchpress.felt.Core.Vault

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import com.swedishfrenchpress.felt.Core.DataStorePreferenceStore

/**
 * What has to outlive the app for the vault in use: which vault it is, and,
 * once moving back has begun, exactly what its one spend is. Nothing else
 * about a vault is kept: its secrets come from the wallet's 12 words, and
 * what it holds from the wallet's own transactions.
 */
@Serializable
data class VaultRecord(
    /** The vault's number, counted from 0. Each vault is used once. */
    val index: Int = 0,
    /** Where the vault's one spend pays: an address of this wallet. */
    val destination: String? = null,
    /** What the vault's one spend pays in fees, in sat. It can never be raised. */
    val fee: Long? = null,
    /** The spend itself, once found. These bytes are sent, and never made again. */
    val spendHex: String? = null,
    /** Transaction ID of [spendHex], persisted so broadcast retries know the move immediately. */
    val spendId: String? = null,
    /** Encoded VaultSearchCheckpoint for a paused search. */
    val checkpoint: String? = null,
    /** Seconds spent searching before the last pause. */
    val elapsedBeforePause: Double? = null,
) {
    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        /** What [encode] wrote. Null for text that is not a record. */
        fun decode(text: String): VaultRecord? = runCatching { json.decodeFromString(serializer(), text) }.getOrNull()
    }
}

/**
 * Where the vault's records are kept, one for each wallet and network.
 *
 * They are deliberately not part of the wallet's cache, which is wiped when
 * a wallet is deleted: the same words installed again on this phone must find
 * the same record, so that a spend already found is sent as it is and never
 * made a second time with another fee or address.
 */
interface VaultRecordStore {
    fun load(key: String): String?

    /** On disk before this returns: a found spend is saved before it is sent. */
    fun save(key: String, value: String)

    /** Removes all stored vault records and trips (called on Delete Wallet). */
    fun clearAll()
}

class VaultStore(
    context: Context,
    storeName: String = "vault_store",
) : VaultRecordStore {
    private val store = DataStorePreferenceStore(context.applicationContext, storeName)

    override fun load(key: String): String? = store.string(key)

    override fun save(key: String, value: String) = store.putString(key, value)

    override fun clearAll() {
        store.removeKeys(store.keys())
    }
}
