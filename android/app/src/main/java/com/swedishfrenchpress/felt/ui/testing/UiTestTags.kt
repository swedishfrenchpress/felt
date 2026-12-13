package com.swedishfrenchpress.felt.ui.testing

/**
 * Stable identifiers for app-level UI journeys and for driving the app from
 * the command line.
 *
 * Tests should prefer visible text and accessibility semantics. These tags are
 * reserved for screen roots and controls whose meaning is otherwise ambiguous.
 */
object UiTestTags {
    const val AppRoot = "felt.app"

    const val OnboardingRoot = "felt.onboarding"
    const val CreateWallet = "felt.onboarding.create"
    const val RetryWalletStartup = "felt.onboarding.startup.retry"
    const val RevealSeed = "felt.onboarding.seed.reveal"
    const val SeedPhrase = "felt.onboarding.seed.phrase"
    const val HiddenSeedPhrase = "felt.onboarding.seed.hidden"
    const val AcknowledgeSeed = "felt.onboarding.seed.acknowledge"
    const val SeedSaved = "felt.onboarding.seed.saved"
    const val CopySeedPhrase = "felt.onboarding.seed.copy"
    const val OpenRestoredWallet = "felt.onboarding.restore.open"
    const val OnboardingField = "felt.onboarding.field"
    const val SeedWordField = "felt.restore.seed.word"
    const val SeedWordRail = "felt.restore.seed.rail"
    const val SeedWordReview = "felt.restore.seed.review"
    const val SeedPaste = "felt.restore.seed.paste"

    const val WalletScreen = "felt.screen.wallet"
    const val WalletSettings = "felt.wallet.settings"
    const val WalletScan = "felt.wallet.scan"
    const val WalletViewAll = "felt.wallet.view-all"
    const val WalletOutOfDate = "felt.wallet.out-of-date"
    const val WalletScanningActivity = "felt.wallet.scanning-activity"
    /** A saved wallet that could not be opened, said on Home (iOS `wallet-error-notice`). */
    const val WalletErrorNotice = "felt.wallet.error-notice"
    const val WalletRetryStartup = "felt.wallet.startup.retry"

    const val WalletVaultRow = "felt.wallet.vault"

    const val VaultScreen = "felt.screen.vault"
    const val VaultIntro = "felt.vault.intro"
    const val VaultMoveIn = "felt.vault.move-in"
    const val VaultNote = "felt.vault.note"
    const val VaultLine = "felt.vault.line"
    const val VaultTransactionId = "felt.vault.transaction-id"
    const val VaultExplorer = "felt.vault.explorer"
    const val VaultExplainer = "felt.vault.explainer"
    const val VaultPublicList = "felt.vault.public-list"
    const val VaultNotice = "felt.vault.notice"
    const val VaultMoveOut = "felt.vault.move-out"
    const val VaultCancel = "felt.vault.cancel"
    const val VaultDone = "felt.vault.done"
    const val VaultSearch = "felt.vault.search"
    const val VaultSearchExplainer = "felt.vault.search.explainer"

    const val ReceiveScreen = "felt.screen.receive"
    const val ReceiveNewAddress = "felt.receive.new-address"
    const val ReceiveAddress = "felt.receive.address"
    const val ReceivePayment = "felt.receive.payment"
    const val ReceiveFaucet = "felt.receive.faucet"
    const val ReceiveFaucetError = "felt.receive.faucet-error"
    const val ReceiveFaucetFallbackSheet = "felt.sheet.receive-faucet-fallback"
    const val ReceiveFaucetFallbackRetry = "felt.receive.faucet-fallback.retry"
    const val ReceiveFaucetStatusLink = "felt.receive.faucet-status"

    const val SendScreen = "felt.screen.send"
    const val SendWindow = "felt.send.window"
    const val SendHint = "felt.send.hint"
    const val SendRefusal = "felt.send.refusal"
    const val SendPaste = "felt.send.paste"
    const val SendEnterAddress = "felt.send.enter-address"
    const val SendBack = "felt.send.back"
    const val SendRecipient = "felt.send.recipient"
    const val SendAmount = "felt.send.amount"
    const val SendMax = "felt.send.max"
    const val SendContinue = "felt.send.continue"
    const val SendEmptyState = "felt.send.empty-state"
    const val SendSheet = "felt.sheet.send"
    const val SendDestination = "felt.send.destination"
    const val SendFeeSpeeds = "felt.send.fee-speeds"
    const val SendFeesRetry = "felt.send.fees.retry"
    const val SendPaymentSubmit = "felt.send.payment.submit"
    const val SendStatus = "felt.send.status"
    const val SendDone = "felt.send.done"
    const val SendViewHistory = "felt.send.view-history"
    const val SendRetry = "felt.send.retry"

    const val HistoryScreen = "felt.screen.history"
    const val HistorySearch = "felt.history.search"
    const val TransactionReceiptSheet = "felt.sheet.transaction-receipt"

    const val SettingsScreen = "felt.screen.settings"
    const val SettingsList = "felt.settings.list"
    const val SettingsTheme = "felt.settings.theme"
    const val SettingsThemeScreen = "felt.screen.settings.theme"
    const val SettingsThemePreview = "felt.settings.theme.preview"
    const val SettingsThemeAppearance = "felt.settings.theme.appearance"
    const val BitcoinSymbolToggle = "felt.settings.bitcoin-symbol"
    const val SettingsServer = "felt.settings.server"
    const val SettingsNetwork = "felt.settings.network"
    const val SettingsAppIcon = "felt.settings.app-icon"
    const val SettingsNotifications = "felt.settings.notifications"
    const val SettingsAppLock = "felt.settings.app-lock"
    const val SettingsRescan = "felt.settings.rescan"
    const val RescanScreen = "felt.screen.settings.rescan"
    const val ServerSaved = "felt.server.saved"
    const val SettingsCheckForUpdates = "felt.settings.check-for-updates"
    const val SettingsAutoUpdateToggle = "felt.settings.auto-update"
    const val AppUpdateSheet = "felt.sheet.app-update"
    const val ServerScreen = "felt.screen.server"
    const val ServerUrl = "felt.server.url"
    const val ServerSave = "felt.server.save"
    const val ServerUseDefault = "felt.server.use-default"
    const val ServerPublicServers = "felt.server.public-servers"
    const val ServerInfoButton = "felt.server.info"
    const val ServerInfoSheet = "felt.sheet.server-info"
    const val SettingsDonate = "felt.settings.donate"
    const val DonateScreen = "felt.screen.settings.donate"
    const val DonateQr = "felt.donate.qr"
    const val DonateCopy = "felt.donate.copy"
    const val DonateDownloadQr = "felt.donate.download-qr"
    const val DonateAddress = "felt.donate.address"
    const val DonateFiat = "felt.donate.fiat"

    fun donateCoin(id: String): String = "felt.donate.coin.$id"

    /** A bottom-bar tab, by its route: `felt.tab.receive`, `felt.tab.home`, `felt.tab.send`. */
    fun tab(route: String): String = "felt.tab.$route"

    /** One of the review's three speeds, by its name: `felt.send.fee-speed.fast`. */
    fun sendFeeSpeed(name: String): String = "felt.send.fee-speed.${name.lowercase()}"

    fun seedSuggestion(index: Int): String = "felt.restore.seed.suggestion.$index"

    fun themeOption(id: String): String = "felt.settings.theme.$id"

    fun transactionRow(id: String): String = "felt.history.${id.hashCode().toUInt().toString(16)}"
}
