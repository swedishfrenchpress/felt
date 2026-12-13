package com.swedishfrenchpress.felt.Core

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * The home screen icons offered in Settings, App Icon (iOS `AppIconChoice`).
 * The icon is its own choice, apart from the theme. System, Tulip and
 * Halftone follow the phone's dark setting; Paper and Goth hold one look
 * (Paper is warm graphite on cotton stock, Goth is dark gray on black).
 */
enum class AppIconChoice(val rawValue: String, val title: String, internal val aliasName: String) {
    Standard("standard", "System", "LauncherBlocks"),
    Paper("paper", "Paper", "LauncherPaper"),
    Goth("goth", "Goth", "LauncherGoth"),
    Tulip("tulip", "Tulip", "LauncherTulip"),
    Halftone("halftone", "Halftone", "LauncherHalftone");

    companion object {
        fun fromRaw(raw: String?): AppIconChoice? = when (raw) {
            "night" -> Goth
            else -> entries.firstOrNull { it.rawValue == raw }
        }
    }
}

/**
 * Switches the home screen launcher icon via the manifest's
 * `<activity-alias>` components, one per [AppIconChoice].
 *
 * The chosen alias is enabled before the others are disabled so the launcher
 * always sees an enabled entry, and [PackageManager.DONT_KILL_APP] keeps
 * Settings open while the home screen refreshes in the background.
 *
 * Android closes a task whose launch entry is turned off, so the aliases
 * open LauncherActivity, which hands off to MainActivity in a task of its
 * own. felt's task never starts from an alias, and switching leaves it open.
 * Recents shows MainActivity's own icon, the plain felt one, whichever icon
 * is chosen.
 */
object AppIconSwitcher {
    fun apply(context: Context, choice: AppIconChoice) {
        runCatching {
            val pm = context.packageManager
            val desired = choice.component(context)
            if (pm.getComponentEnabledSetting(desired) != PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                pm.setComponentEnabledSetting(
                    desired,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP,
                )
            }
            for (other in AppIconChoice.entries.filter { it != choice }) {
                val component = other.component(context)
                if (pm.getComponentEnabledSetting(component) != PackageManager.COMPONENT_ENABLED_STATE_DISABLED) {
                    pm.setComponentEnabledSetting(
                        component,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP,
                    )
                }
            }
        }
    }

    /**
     * If no launcher alias is enabled (for example after an update retires an
     * alias that was active), restores [fallback] so the app stays on the
     * home screen with the chosen icon. A no-op on normal launches.
     */
    fun ensureOneEnabled(context: Context, fallback: AppIconChoice = AppIconChoice.Standard) {
        runCatching {
            val pm = context.packageManager
            val anyEnabled = AppIconChoice.entries.any { choice ->
                when (pm.getComponentEnabledSetting(choice.component(context))) {
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
                    PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> choice == AppIconChoice.Standard
                    else -> false
                }
            }
            if (!anyEnabled) apply(context, fallback)
        }
    }

    private fun AppIconChoice.component(context: Context) =
        ComponentName(context, "com.swedishfrenchpress.felt.App.$aliasName")
}
