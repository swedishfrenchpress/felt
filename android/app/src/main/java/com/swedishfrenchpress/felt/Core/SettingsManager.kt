package com.swedishfrenchpress.felt.Core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.swedishfrenchpress.felt.BuildConfig
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.Bitcoin.ServerUrlPolicy
import com.swedishfrenchpress.felt.Core.Bitcoin.ServerUrlValidation

data class SettingsState(
    val useBitcoinSymbol: Boolean = false,
    val showFiatBalance: Boolean = false,
    val bitcoinPriceCurrency: String = "USD",
    val amountDisplayPrimary: String = "fiat",
    val homeBalancePrimary: String = "sats",
    val hideBalances: Boolean = false,
    val appearance: AppAppearance = AppAppearance.System,
    val theme: AppTheme = AppTheme.Blocks,
    val appLockEnabled: Boolean = false,
    /** With App Lock on, ask before a payment is sent. Vault moves never ask. */
    val lockBeforeSending: Boolean = false,
    /** Whether felt posts its notifications (Settings, Notifications). */
    val notificationsEnabled: Boolean = true,
    /** The home screen icon, chosen apart from the theme. */
    val appIcon: AppIconChoice = AppIconChoice.Standard,
    val network: BitcoinNetwork = BitcoinNetwork.Bitcoin,
    /** The Esplora server in use: the custom one, or the network's default. */
    val serverUrl: String = BitcoinNetwork.Bitcoin.defaultServerUrl,
    /** True while [serverUrl] is the network's default. */
    val usesDefaultServer: Boolean = true,
    /** Whether the app checks for new APK releases when opened. */
    val autoUpdateCheckEnabled: Boolean = true,
)

class SettingsManager(
    private val settingsStore: SettingsPersistence,
    /** Whether this build offers Regtest: a debug build does, a release build never. */
    offersRegtest: Boolean = BuildConfig.DEBUG,
) {
    companion object {
        val supportedFiatCurrencies = listOf(
            "USD", "EUR", "AUD", "BRL", "CAD", "CHF", "CNY", "CZK", "DKK", "GBP",
            "HKD", "HUF", "ILS", "INR", "JPY", "KRW", "MXN", "NZD", "NOK", "PLN",
            "RUB", "SEK", "SGD", "THB", "TRY", "ZAR",
        )
    }

    /** The networks the Network setting offers in this build. */
    val availableNetworks: List<BitcoinNetwork> = BitcoinNetwork.available(offersRegtest)

    init {
        // Pin the initial app icon once so theme changes stay independent of
        // the home screen icon, while pre-redesign Tulip wallets and retired
        // "night" choices migrate cleanly.
        val rawIcon = settingsStore.appIcon
        if (rawIcon == null) {
            val initial = if (AppTheme.fromRaw(settingsStore.theme) == AppTheme.Tulip) {
                AppIconChoice.Tulip
            } else {
                AppIconChoice.Standard
            }
            settingsStore.appIcon = initial.rawValue
        } else if (rawIcon == "night") {
            settingsStore.appIcon = AppIconChoice.Goth.rawValue
        }
    }

    private val mutableState = MutableStateFlow(loadState())
    val state: StateFlow<SettingsState> = mutableState.asStateFlow()

    fun setUseBitcoinSymbol(value: Boolean) = update { settingsStore.useBitcoinSymbol = value }
    fun setShowFiatBalance(value: Boolean) = update {
        settingsStore.showFiatBalance = value
        settingsStore.priceEnabled = value
    }
    fun setAppearance(value: AppAppearance) = update { settingsStore.appearance = value.rawValue }
    fun setTheme(value: AppTheme) = update { settingsStore.theme = value.rawValue }
    fun setAppLockEnabled(value: Boolean) = update { settingsStore.appLockEnabled = value }
    fun setLockBeforeSending(value: Boolean) = update { settingsStore.lockBeforeSending = value }
    fun setNotificationsEnabled(value: Boolean) = update { settingsStore.notificationsEnabled = value }
    fun setAppIcon(value: AppIconChoice) = update { settingsStore.appIcon = value.rawValue }
    fun setAutoUpdateCheckEnabled(value: Boolean) = update { settingsStore.autoUpdateCheckEnabled = value }
    fun setBitcoinPriceCurrency(value: String) = update {
        val normalized = value.uppercase()
        if (normalized in supportedFiatCurrencies) {
            settingsStore.bitcoinPriceCurrency = normalized
            settingsStore.priceCurrencyCode = normalized
        }
    }
    fun setAmountDisplayPrimary(value: String) = update {
        settingsStore.amountDisplayPrimary = AmountDisplayPrimary.fromRaw(value).rawValue
    }
    /** Shared Home balance and history-row ordering; payment entry stays independent. */
    fun setHomeBalancePrimary(value: String) = update {
        settingsStore.homeBalancePrimary = AmountDisplayPrimary.fromRaw(value).rawValue
    }

    /**
     * Lands the home balance tap cycle on [step]. Primary and private mode are
     * written in one update, so leaving private never emits a fiat frame on
     * the way back to bitcoin.
     */
    fun applyHomeBalanceStep(step: HomeBalanceStep) = update {
        val target = HomeBalanceCycle.settings(
            step,
            keeping = AmountDisplayPrimary.fromRaw(settingsStore.homeBalancePrimary),
        )
        settingsStore.homeBalancePrimary = target.primary.rawValue
        settingsStore.hideBalances = target.hidden
    }

    /** Stores the network only; [WalletManager.setNetwork] reopens the wallet on it. */
    internal fun setNetwork(network: BitcoinNetwork) = update {
        settingsStore.networkId = network.id
    }

    /**
     * Moves a wallet left on a network this build does not offer (Regtest,
     * chosen in an older release) onto Bitcoin. True when it did: what was
     * cached for the wallet belongs to the network left behind.
     */
    internal fun leaveNetworkNotOffered(): Boolean {
        val stored = BitcoinNetwork.fromId(settingsStore.networkId) ?: return false
        if (stored in availableNetworks) return false
        setNetwork(BitcoinNetwork.Bitcoin)
        return true
    }

    /**
     * Stores the server for the current network only; null restores the
     * default. [WalletManager.setServer] checks it and points the wallet at it.
     */
    internal fun setServerUrl(url: String?) = update {
        settingsStore.setServerUrl(state.value.network, url?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() })
    }

    var onboardingCompleted: Boolean
        get() = settingsStore.onboardingCompleted
        set(value) {
            settingsStore.onboardingCompleted = value
        }

    var walletRestoreIncomplete: Boolean
        get() = settingsStore.walletRestoreIncomplete
        set(value) { settingsStore.walletRestoreIncomplete = value }

    private fun update(block: () -> Unit) {
        block()
        mutableState.value = loadState()
    }

    private fun loadState(): SettingsState = settingsStore.withReadSnapshot {
        // Bitcoin until another network is chosen, and in place of one this
        // build does not offer (PRODUCT.md, Networks).
        val network = BitcoinNetwork.fromId(settingsStore.networkId)
            ?.takeIf { it in availableNetworks }
            ?: BitcoinNetwork.Bitcoin
        // A server saved for SHRINCSnet is never used: its own is the only
        // one, since a Signet server shares its first block.
        val customServer = settingsStore.serverUrl(network)?.takeIf { network.allowsCustomServer }?.let { stored ->
            (ServerUrlPolicy.validate(stored, network) as? ServerUrlValidation.Allowed)?.normalized
        }
        SettingsState(
            useBitcoinSymbol = settingsStore.useBitcoinSymbol,
            showFiatBalance = settingsStore.showFiatBalance,
            bitcoinPriceCurrency = settingsStore.bitcoinPriceCurrency,
            amountDisplayPrimary = AmountDisplayPrimary.fromRaw(settingsStore.amountDisplayPrimary).rawValue,
            homeBalancePrimary = AmountDisplayPrimary.fromRaw(settingsStore.homeBalancePrimary).rawValue,
            hideBalances = settingsStore.hideBalances,
            appearance = AppAppearance.fromRaw(settingsStore.appearance),
            theme = AppTheme.fromRaw(settingsStore.theme),
            appLockEnabled = settingsStore.appLockEnabled,
            lockBeforeSending = settingsStore.lockBeforeSending,
            notificationsEnabled = settingsStore.notificationsEnabled,
            appIcon = AppIconChoice.fromRaw(settingsStore.appIcon) ?: AppIconChoice.Standard,
            network = network,
            serverUrl = customServer ?: network.defaultServerUrl,
            usesDefaultServer = customServer == null,
            autoUpdateCheckEnabled = settingsStore.autoUpdateCheckEnabled,
        )
    }
}
