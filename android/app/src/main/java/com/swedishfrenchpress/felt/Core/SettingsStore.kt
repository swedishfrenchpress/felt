package com.swedishfrenchpress.felt.Core

import android.content.Context
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.Protocols.StorageKeys
import com.swedishfrenchpress.felt.Core.Update.AppUpdateSettingsStore

/**
 * Where settings are kept. An interface so the wallet's rules can be tested
 * without Android's storage behind them.
 */
interface SettingsPersistence : PriceSettingsStore, AppUpdateSettingsStore {
    var useBitcoinSymbol: Boolean
    var amountDisplayPrimary: String
    var homeBalancePrimary: String

    /** Private mode for the home balance and the History list. */
    var hideBalances: Boolean

    /** Appearance: light, dark, or system, as [AppAppearance.rawValue]. */
    var appearance: String

    /** Theme: how the app draws its pictures, as [AppTheme.rawValue]. */
    var theme: String
    var appLockEnabled: Boolean
    /** With App Lock on, also ask before a payment is sent. Off until chosen. */
    var lockBeforeSending: Boolean
    /** Whether felt posts its notifications. On by default; Android has the last word. */
    var notificationsEnabled: Boolean
    /** The chosen launcher icon, or null before one was chosen. */
    var appIcon: String?
    var onboardingCompleted: Boolean
    var walletRestoreIncomplete: Boolean

    /** The stored network id; null until one is chosen in Settings. */
    var networkId: String?

    /** The custom Esplora server for [network]; null means its default. */
    fun serverUrl(network: BitcoinNetwork): String?
    fun setServerUrl(network: BitcoinNetwork, url: String?)

    /** Runs [block] against one consistent read of the store. */
    fun <T> withReadSnapshot(block: () -> T): T = block()
}

class SettingsStore(
    context: Context,
    storeName: String = "settings_store",
) : SettingsPersistence {
    private val store = DataStorePreferenceStore(context.applicationContext, storeName)

    override fun <T> withReadSnapshot(block: () -> T): T = store.withReadSnapshot(block)

    override var useBitcoinSymbol: Boolean
        get() = store.boolean(StorageKeys.settingsUseBitcoinSymbol, false)
        set(value) = store.putBoolean(StorageKeys.settingsUseBitcoinSymbol, value)

    override var showFiatBalance: Boolean
        get() = store.boolean(StorageKeys.settingsShowFiatBalance, false)
        set(value) = store.putBoolean(StorageKeys.settingsShowFiatBalance, value)

    override var bitcoinPriceCurrency: String
        get() = store.string(StorageKeys.settingsBitcoinPriceCurrency) ?: "USD"
        set(value) = store.putString(StorageKeys.settingsBitcoinPriceCurrency, value)

    override var amountDisplayPrimary: String
        get() = store.string(StorageKeys.settingsAmountDisplayPrimary) ?: "fiat"
        set(value) = store.putString(StorageKeys.settingsAmountDisplayPrimary, value)

    override var homeBalancePrimary: String
        get() = store.string(StorageKeys.settingsHomeBalancePrimary) ?: "sats"
        set(value) = store.putString(StorageKeys.settingsHomeBalancePrimary, value)

    override var hideBalances: Boolean
        get() = store.boolean(StorageKeys.settingsHideBalances, false)
        set(value) = store.putBoolean(StorageKeys.settingsHideBalances, value)

    override var appearance: String
        get() = store.string(StorageKeys.settingsAppearance) ?: AppAppearance.System.rawValue
        set(value) = store.putString(StorageKeys.settingsAppearance, value)

    override var theme: String
        get() = store.string(StorageKeys.settingsTheme) ?: AppTheme.Blocks.rawValue
        set(value) = store.putString(StorageKeys.settingsTheme, value)

    override var appLockEnabled: Boolean
        get() = store.boolean(StorageKeys.settingsAppLockEnabled, false)
        set(value) = store.putBoolean(StorageKeys.settingsAppLockEnabled, value)

    override var lockBeforeSending: Boolean
        get() = store.boolean(StorageKeys.settingsLockBeforeSending, false)
        set(value) = store.putBoolean(StorageKeys.settingsLockBeforeSending, value)

    override var notificationsEnabled: Boolean
        get() = store.boolean(StorageKeys.settingsNotificationsEnabled, true)
        set(value) = store.putBoolean(StorageKeys.settingsNotificationsEnabled, value)

    override var appIcon: String?
        get() = store.string(StorageKeys.settingsAppIcon)
        set(value) = store.putString(StorageKeys.settingsAppIcon, value)

    override var onboardingCompleted: Boolean
        get() = store.boolean(StorageKeys.onboardingCompleted, false)
        set(value) = store.putBoolean(StorageKeys.onboardingCompleted, value)

    override var walletRestoreIncomplete: Boolean
        get() = store.boolean(StorageKeys.walletRestoreIncomplete, false)
        set(value) = store.putBoolean(StorageKeys.walletRestoreIncomplete, value)

    override var networkId: String?
        get() = store.string(StorageKeys.settingsNetwork)
        set(value) = store.putString(StorageKeys.settingsNetwork, value)

    override fun serverUrl(network: BitcoinNetwork): String? =
        store.string(StorageKeys.settingsServerUrl(network))

    override fun setServerUrl(network: BitcoinNetwork, url: String?) =
        store.putString(StorageKeys.settingsServerUrl(network), url)

    override var priceEnabled: Boolean
        get() = store.boolean(StorageKeys.priceEnabled, showFiatBalance)
        set(value) = store.putBoolean(StorageKeys.priceEnabled, value)

    override var priceCurrencyCode: String
        get() = store.string(StorageKeys.priceCurrencyCode) ?: bitcoinPriceCurrency
        set(value) = store.putString(StorageKeys.priceCurrencyCode, value.uppercase())

    override fun cachedPrice(currency: String): Double? =
        store.string(StorageKeys.priceCachedBTC(currency))?.toDoubleOrNull()

    override fun setCachedPrice(price: Double, currency: String) {
        store.putString(StorageKeys.priceCachedBTC(currency), price.toString())
    }

    override fun cachedPriceDate(currency: String): Long? =
        store.long(StorageKeys.priceCachedBTCDate(currency), Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE }

    override fun setCachedPriceDate(epochMillis: Long, currency: String) {
        store.putLong(StorageKeys.priceCachedBTCDate(currency), epochMillis)
    }

    override var autoUpdateCheckEnabled: Boolean
        get() = store.boolean(StorageKeys.updateAutoCheckEnabled, true)
        set(value) = store.putBoolean(StorageKeys.updateAutoCheckEnabled, value)

    override var lastUpdateCheckEpochMillis: Long?
        get() = store.long(StorageKeys.updateLastCheckedAt, Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE }
        set(value) {
            if (value == null) store.remove(StorageKeys.updateLastCheckedAt)
            else store.putLong(StorageKeys.updateLastCheckedAt, value)
        }

    override var dismissedUpdateVersionCode: Int?
        get() = store.long(StorageKeys.updateDismissedVersionCode, Long.MIN_VALUE)
            .takeIf { it != Long.MIN_VALUE }
            ?.toInt()
        set(value) {
            if (value == null) store.remove(StorageKeys.updateDismissedVersionCode)
            else store.putLong(StorageKeys.updateDismissedVersionCode, value.toLong())
        }
}
