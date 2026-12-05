package com.swedishfrenchpress.felt.Core

/** The Theme setting: light, dark, or whatever the phone is set to. */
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
