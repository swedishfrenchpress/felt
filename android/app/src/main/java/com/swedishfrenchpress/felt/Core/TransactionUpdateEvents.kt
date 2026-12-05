package com.swedishfrenchpress.felt.Core

import com.swedishfrenchpress.felt.Models.WalletTransaction

internal fun nextTransactionUpdateVersion(current: Long): Long =
    if (current == Long.MAX_VALUE) 1 else current + 1

/**
 * Applies a fresh transaction load to [WalletState]. Always increments
 * [WalletState.transactionUpdateVersion] on the initial load (when the version
 * is still `0`, so history readiness signals such as `HomeArrival` flip once)
 * and whenever `transactions` actually changed. Identical reloads keep the
 * version, so a sync that found nothing redraws nothing.
 */
internal fun WalletState.withLoadedTransactions(
    loadedTransactions: List<WalletTransaction>,
): WalletState {
    val changed = transactions != loadedTransactions
    if (transactionUpdateVersion != 0L && !changed) return this
    return copy(
        transactions = loadedTransactions,
        transactionUpdateVersion = nextTransactionUpdateVersion(transactionUpdateVersion),
    )
}
