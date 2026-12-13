package com.swedishfrenchpress.felt.ui.navigation

import android.net.Uri

/**
 * Compose Navigation routes.
 *
 * The three tab routes are bare strings used as `NavController` destinations
 * and tab keys. History, transaction details, the vault and Settings are
 * pushed over the Wallet tab.
 *
 * A payment's steps are intentionally NOT routes: they are one page, the Send
 * tab, with Back between them (`ui.send.SendFlow`). The scanner is that tab's
 * block, and the field for typing an address is a modal bottom sheet over it
 * (`ui.shell.WalletFlowSheetHost`).
 */
object Routes {
    // Tabs
    const val RECEIVE = "receive"
    const val HOME = "home"
    const val SEND = "send"

    // Pushed from the Wallet tab
    const val HISTORY = "history"
    const val TRANSACTION_DETAIL = "transaction/{txId}"
    const val VAULT = "vault"

    fun transactionDetail(txId: String): String = "transaction/${Uri.encode(txId)}"

    // Wallet settings and sub-screens
    const val SETTINGS = "settings"
    const val SETTINGS_THEME = "settings/theme"
    const val SETTINGS_BACKUP_RESTORE = "settings/backup-restore"
    const val SETTINGS_RESTORE = "settings/backup-restore/restore"
    const val SETTINGS_RESCAN = "settings/backup-restore/rescan"
    const val SETTINGS_SERVER = "settings/server"
    const val SETTINGS_LICENSES = "settings/licenses"
    const val SETTINGS_DONATE = "settings/donate"

    /** Tabs in display order: Receive, Wallet, Send. */
    val TopTabs: List<TopTab> = listOf(
        TopTab.Receive,
        TopTab.Home,
        TopTab.Send,
    )
}

/** [label] is the tab's accessibility label; the bar shows icons only. */
enum class TopTab(val route: String, val label: String) {
    Receive(Routes.RECEIVE, "Receive"),
    Home(Routes.HOME, "Wallet"),
    Send(Routes.SEND, "Send"),
}
