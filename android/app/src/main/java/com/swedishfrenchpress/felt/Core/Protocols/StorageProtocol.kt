package com.swedishfrenchpress.felt.Core.Protocols

import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork

interface SecureStorage {
    fun loadString(key: String): String?
    fun saveString(key: String, value: String)
    fun delete(key: String)
    fun deletePrefix(prefix: String) = Unit
    fun contains(key: String): Boolean
}

fun SecureStorage.saveMnemonic(mnemonic: String) {
    saveString(StorageKeys.secureWalletMnemonic, mnemonic)
}

fun SecureStorage.loadMnemonic(): String? = loadString(StorageKeys.secureWalletMnemonic)

fun SecureStorage.deleteMnemonic() {
    delete(StorageKeys.secureWalletMnemonic)
}

fun SecureStorage.hasMnemonic(): Boolean = contains(StorageKeys.secureWalletMnemonic)

object StorageKeys {
    const val walletDataPrefix = "wallet."

    /** The last balance and history shown, so launch draws them at once. */
    const val walletBalance = "wallet.balance"
    const val walletTransactions = "wallet.transactions"

    /** When this phone first saw each unconfirmed transaction. */
    const val walletFirstSeen = "wallet.firstSeen"

    /** Networks whose wallet still owes a full scan (after a restore). */
    const val walletPendingFullScan = "wallet.pendingFullScan"

    /** A restore was started and its scan has not finished. */
    const val walletRestoreIncomplete = "wallet.restoreIncomplete"

    /** The receive address "Use new address" gave, by its index, kept per network until it is paid. */
    fun walletPinnedReceiveIndex(networkId: String) = "wallet.pinnedReceiveIndex.$networkId"

    /** Set once the user accepts the mainnet experimental-vault disclaimer for this wallet. */
    const val walletVaultDisclaimerAccepted = "wallet.vaultDisclaimerAccepted"

    const val settingsUseBitcoinSymbol = "settings.useBitcoinSymbol"
    const val settingsShowFiatBalance = "settings.showFiatBalance"
    const val settingsBitcoinPriceCurrency = "settings.bitcoinPriceCurrency"
    const val settingsAmountDisplayPrimary = "settings.amountDisplayPrimary"
    const val settingsHomeBalancePrimary = "settings.homeBalancePrimary"
    const val settingsHideBalances = "settings.hideBalances"
    const val settingsAppLockEnabled = "settings.appLockEnabled"
    const val settingsLockBeforeSending = "settings.lockBeforeSending"
    const val settingsNotificationsEnabled = "settings.notificationsEnabled"
    const val settingsAppIcon = "settings.appIcon"

    const val settingsAppearance = "settings.appearance"
    const val settingsTheme = "settings.theme"

    /** The network the wallet runs on. */
    const val settingsNetwork = "settings.network"

    /** A custom Esplora server, kept per network; absent means the default. */
    fun settingsServerUrl(network: BitcoinNetwork) = "settings.serverUrl.${network.id}"

    // Written `false` when a wallet is installed during first-launch
    // onboarding and `true` once onboarding is passed.
    const val onboardingCompleted = "onboarding.completed"

    const val priceEnabled = "price.enabled"
    const val priceCurrencyCode = "price.currencyCode"
    const val priceCachedBTC = "price.cachedBTC"
    const val priceCachedBTCDate = "price.cachedBTCDate"

    fun priceCachedBTC(currency: String) = "$priceCachedBTC.${currency.uppercase()}"
    fun priceCachedBTCDate(currency: String) = "$priceCachedBTCDate.${currency.uppercase()}"

    const val updateAutoCheckEnabled = "update.autoCheckEnabled"
    const val updateLastCheckedAt = "update.lastCheckedAt"
    const val updateDismissedVersionCode = "update.dismissedVersionCode"

    const val secureWalletMnemonic = "wallet_mnemonic"
}
