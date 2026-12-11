package com.swedishfrenchpress.felt.ui.vault

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import com.swedishfrenchpress.felt.Core.Vault.VaultManager
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Keeps the phone awake while the Bitcoin vault's search runs, wherever the
 * person is in the app: on the vault's other tab, on Home, anywhere (iOS
 * `VaultManager` turns off the idle timer for the whole search). The search
 * stops when the phone sleeps. Put once, at the app's root.
 */
@Composable
fun KeepAwakeWhileVaultSearches(vaultManager: VaultManager) {
    // Only whether it searches: the search's progress, many times a second,
    // recomposes nothing here.
    val searching by remember(vaultManager) {
        vaultManager.state.map { it.isSearching }.distinctUntilChanged()
    }.collectAsState(initial = vaultManager.state.value.isSearching)
    KeepScreenOn(enabled = searching)
}

/** Keeps the phone awake while [enabled], and lets it sleep again after. */
@Composable
private fun KeepScreenOn(enabled: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, enabled) {
        if (enabled) view.keepScreenOn = true
        onDispose { if (enabled) view.keepScreenOn = false }
    }
}
