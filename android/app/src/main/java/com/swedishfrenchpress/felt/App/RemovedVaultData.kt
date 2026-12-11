package com.swedishfrenchpress.felt.App

import android.content.Context

/**
 * Clears what the removed Liquid vault left on the phone: its own settings
 * file (signing counters, swap orders, move timelines), the file that held
 * the move it was following, and which vault was on show (iOS
 * `RemovedVaultData`). None of it is secret, and nothing reads it any more.
 * Safe to run on every launch: once it is gone there is nothing to do.
 */
internal object RemovedVaultData {
    fun clear(context: Context) {
        context.deleteSharedPreferences("shrincs")
        context.deleteSharedPreferences("vault-moves")
        context.getSharedPreferences("felt.vault", Context.MODE_PRIVATE).edit()
            .remove("vault.selectedRail").apply()
    }
}
