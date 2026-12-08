package com.swedishfrenchpress.felt.Core.Vault

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import com.swedishfrenchpress.felt.Core.DataStorePreferenceStore

/** Where the vault's 32-byte root entropy comes from. Fixed once the vault is funded. */
@Serializable
enum class VaultKeySource {
    /** Derived deterministically from this wallet's 12 words. */
    Phone,

    /** Derived on a USB-C Trezor via SLIP-0011 CipherKeyValue; no secrets rest on the phone. */
    Trezor,
}

/**
 * What has to outlive the app for the vault in use: which vault it is, and,
 * once moving back has begun, exactly what its one spend is. Nothing else
 * about a vault is kept: its secrets come from the wallet's 12 words or a
 * connected Trezor, and what it holds from the wallet's own transactions.
 */
@Serializable
data class VaultRecord(
    /** The phone-key vault's number, counted from 0. Each vault is used once. */
    val index: Int = 0,
    /** Where the vault's one spend pays: an address of this wallet. */
    val destination: String? = null,
    /** What the vault's one spend pays in fees, in sat. It can never be raised. */
    val fee: Long? = null,
    /** The spend itself, once found. These bytes are sent, and never made again. */
    val spendHex: String? = null,
    /** Security level in bits (72 or 80). Null in earlier records means the default. */
    val levelBits: Int? = null,
    /** Encoded VaultSearchCheckpoint for a paused search. */
    val checkpoint: String? = null,
    /** Seconds spent searching before the last pause. */
    val elapsedBeforePause: Double? = null,
    /** Chosen key source for the next empty vault (or the active Trezor vault). */
    val keySource: VaultKeySource = VaultKeySource.Phone,
    /** Sequential number for Trezor-locked vaults (`m/10016'/<coin>'/<trezorIndex>'`). */
    val trezorIndex: Int = 0,
    /** Public watch-only address for a prepared or funded Trezor vault. */
    val trezorAddress: String? = null,
    /** Public P2WSH scriptPubKey hex (`OP_0 <32B>`) for watch-only tracking without the Trezor. */
    val trezorScriptPubKeyHex: String? = null,
    /** Security level bits the prepared [trezorAddress] was derived for. */
    val trezorLevelBits: Int? = null,
    /** Friendly name of the Trezor that created the vault (e.g. "Trezor Safe 3"). */
    val trezorDeviceName: String? = null,
    /** Cached virtual size of the vault's spend transaction for watch-only fee estimates. */
    val trezorSpendVirtualSize: Int? = null,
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
}

class VaultStore(
    context: Context,
    storeName: String = "vault_store",
) : VaultRecordStore {
    private val store = DataStorePreferenceStore(context.applicationContext, storeName)

    override fun load(key: String): String? = store.string(key)

    override fun save(key: String, value: String) = store.putString(key, value)
}
