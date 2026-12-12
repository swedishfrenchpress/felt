package com.swedishfrenchpress.felt.Core

import com.swedishfrenchpress.felt.Core.Bitcoin.TransactionMapping
import com.swedishfrenchpress.felt.Models.WalletTransaction

/** Recent activity: the latest transactions, pending ones included. */
internal fun recentPaymentTransactions(
    transactions: List<WalletTransaction>,
    limit: Int,
): List<WalletTransaction> = transactions
    .asSequence()
    // Recent is a keyed lazy list; a repeated id there is a launch-time crash.
    .distinctBy { it.id }
    .sortedWith(TransactionMapping.newestFirst)
    .take(limit.coerceAtLeast(0))
    .toList()
