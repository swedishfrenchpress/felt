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
    const val ScannerRoot = "felt.scanner"

    const val OnboardingRoot = "felt.onboarding"
    const val CreateWallet = "felt.onboarding.create"
    const val RetryWalletStartup = "felt.onboarding.startup.retry"
    const val RevealSeed = "felt.onboarding.seed.reveal"
    const val SeedPhrase = "felt.onboarding.seed.phrase"
    const val HiddenSeedPhrase = "felt.onboarding.seed.hidden"
    const val AcknowledgeSeed = "felt.onboarding.seed.acknowledge"
    const val SeedSaved = "felt.onboarding.seed.saved"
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

    const val WalletVaultRow = "felt.wallet.vault"

    const val VaultScreen = "felt.screen.vault"
    const val VaultIntro = "felt.vault.intro"
    const val VaultMoveIn = "felt.vault.move-in"
    const val VaultReceive = "felt.vault.receive"
    const val VaultNote = "felt.vault.note"
    const val VaultLine = "felt.vault.line"
    const val VaultTracker = "felt.vault.tracker"
    const val VaultExpected = "felt.vault.expected"
    const val VaultTransactionId = "felt.vault.transaction-id"
    const val VaultExplorer = "felt.vault.explorer"
    const val VaultExplainer = "felt.vault.explainer"
    const val VaultPublicList = "felt.vault.public-list"
    const val VaultNotice = "felt.vault.notice"
    const val VaultMoveOut = "felt.vault.move-out"
    const val VaultCancel = "felt.vault.cancel"
    const val VaultDone = "felt.vault.done"
    const val VaultSearch = "felt.vault.search"
    const val VaultLevelPicker = "felt.vault.level-picker"
    const val VaultLevel72 = "felt.vault.level-72"
    const val VaultLevel80 = "felt.vault.level-80"
    const val VaultKeyPicker = "felt.vault.key-picker"
    const val VaultKeyPhone = "felt.vault.key-phone"
    const val VaultKeyTrezor = "felt.vault.key-trezor"
    const val VaultConnectTrezor = "felt.vault.connect-trezor"
    const val TrezorSheet = "felt.sheet.trezor"

    const val ReceiveScreen = "felt.screen.receive"
    const val ReceiveNewAddress = "felt.receive.new-address"
    const val ReceiveAddress = "felt.receive.address"
    const val ReceivePayment = "felt.receive.payment"

    const val SendScreen = "felt.screen.send"
    const val SendScan = "felt.send.scan"
    const val SendRecipient = "felt.send.recipient"
    const val SendMax = "felt.send.max"
    const val SendContinue = "felt.send.continue"
    const val SendEmptyState = "felt.send.empty-state"
    const val SendToScan = "felt.send.to-scan"
    const val SendSheet = "felt.sheet.send"
    const val SendDestination = "felt.send.destination"
    const val SendNetworkFee = "felt.send.network-fee"
    const val SendFeeSpeeds = "felt.send.fee-speeds"
    const val SendPaymentSubmit = "felt.send.payment.submit"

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
    const val ServerScreen = "felt.screen.server"
    const val ServerUrl = "felt.server.url"
    const val ServerSave = "felt.server.save"
    const val ServerUseDefault = "felt.server.use-default"
    const val ServerPublicServers = "felt.server.public-servers"

    /** A bottom-bar tab, by its route: `felt.tab.receive`, `felt.tab.home`, `felt.tab.send`. */
    fun tab(route: String): String = "felt.tab.$route"

    fun seedSuggestion(index: Int): String = "felt.restore.seed.suggestion.$index"

    fun themeOption(id: String): String = "felt.settings.theme.$id"

    fun transactionRow(id: String): String = "felt.history.${id.hashCode().toUInt().toString(16)}"
}
