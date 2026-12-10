package com.swedishfrenchpress.felt.Core

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * Switches the home screen launcher icon to match the chosen [AppTheme] via the
 * manifest's `<activity-alias>` components (`LauncherBlocks` and `LauncherTulip`).
 *
 * The active alias is enabled before the previous one is disabled so the launcher
 * always sees an enabled entry, and [PackageManager.DONT_KILL_APP] keeps the
 * Settings screen open while the home screen refreshes in the background.
 *
 * Android closes a task whose launch entry is turned off, so the aliases
 * open LauncherActivity, which hands off to MainActivity in a task of its
 * own. felt's task never starts from an alias, and switching leaves it open.
 * Recents shows MainActivity's own icon, the plain felt one, in every theme.
 */
object AppIconSwitcher {
    private const val ALIAS_BLOCKS = "com.swedishfrenchpress.felt.App.LauncherBlocks"
    private const val ALIAS_TULIP = "com.swedishfrenchpress.felt.App.LauncherTulip"

    fun apply(context: Context, theme: AppTheme) {
        runCatching {
            val pm = context.packageManager
            val desired = ComponentName(context, theme.aliasClassName())
            val others = AppTheme.entries
                .filter { it != theme }
                .map { ComponentName(context, it.aliasClassName()) }

            if (pm.getComponentEnabledSetting(desired) != PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                pm.setComponentEnabledSetting(
                    desired,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP,
                )
            }
            for (other in others) {
                if (pm.getComponentEnabledSetting(other) != PackageManager.COMPONENT_ENABLED_STATE_DISABLED) {
                    pm.setComponentEnabledSetting(
                        other,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP,
                    )
                }
            }
        }
    }

    private fun AppTheme.aliasClassName(): String = when (this) {
        AppTheme.Blocks -> ALIAS_BLOCKS
        AppTheme.Tulip -> ALIAS_TULIP
    }
}
