package com.swedishfrenchpress.felt.Core.Services

import com.swedishfrenchpress.felt.Core.WalletManager

/**
 * Compatibility anchor for Swift `TokenService.swift`.
 *
 * Android keeps ecash send/receive, fee preview, spendability checks, P2PK
 * signing-key lookup, and key-usage marking in `WalletManager`/`SettingsManager`.
 */
typealias TokenService = WalletManager
