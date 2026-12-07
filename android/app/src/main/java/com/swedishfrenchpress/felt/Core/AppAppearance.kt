package com.swedishfrenchpress.felt.Core

/**
 * How the app draws its pictures (Settings, Theme): the glass blocks felt has
 * always drawn, or the Tulip look (buds and blooms for every block and grid).
 */
enum class AppTheme(
    val rawValue: String,
    val title: String,
    /** One line under its name on the Theme page. */
    val summary: String,
) {
    Blocks(
        rawValue = "blocks",
        title = "Blocks",
        summary = "Glass blocks that fill as a payment waits, and the vault’s grid.",
    ),
    Tulip(
        rawValue = "tulip",
        title = "Tulip",
        summary = "Buds that bloom when your bitcoin lands, on a print of archive tulips.",
    );

    companion object {
        fun fromRaw(raw: String?): AppTheme = entries.firstOrNull { it.rawValue == raw } ?: Blocks
    }
}

/** Appearance: light, dark, or whatever the phone is set to. */
enum class AppAppearance(val rawValue: String, val title: String) {
    System("system", "System"),
    Light("light", "Light"),
    Dark("dark", "Dark");

    /** Null follows the phone. */
    val isDark: Boolean?
        get() = when (this) {
            System -> null
            Light -> false
            Dark -> true
        }

    companion object {
        fun fromRaw(raw: String?): AppAppearance = entries.firstOrNull { it.rawValue == raw } ?: System
    }
}
