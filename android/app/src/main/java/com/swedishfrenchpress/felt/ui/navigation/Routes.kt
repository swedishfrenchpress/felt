package com.swedishfrenchpress.felt.ui.navigation

/**
 * Compose Navigation routes.
 *
 * The three tab routes are bare strings used as `NavController` destinations
 * and tab keys. History, the vault and Settings are pushed over the Wallet tab.
 *
 * The Send sheet and the scanner are intentionally NOT routes: the sheet is a
 * modal bottom sheet (`ui.shell.WalletFlowSheetHost`) and the camera is a
 * shell overlay (`ui.shell.CashuApp`).
 */
object Routes {
    // Tabs
    const val RECEIVE = "receive"
    const val HOME = "home"
    const val SEND = "send"

    // Pushed from the Wallet tab
    const val HISTORY = "history"
    const val VAULT = "vault"

    // Wallet settings and sub-screens
    const val SETTINGS = "settings"
    const val SETTINGS_THEME = "settings/theme"
    const val SETTINGS_BACKUP_RESTORE = "settings/backup-restore"
    const val SETTINGS_RESTORE = "settings/backup-restore/restore"
    const val SETTINGS_APP_LOCK = "settings/app-lock"
    const val SETTINGS_SERVER = "settings/server"
    const val SETTINGS_LICENSES = "settings/licenses"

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
