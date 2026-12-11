package com.swedishfrenchpress.felt.Core

import com.swedishfrenchpress.felt.Models.WalletTransaction

enum class HistoryFilter(val label: String) {
    All("All transactions"),
    Pending("Pending only"),
    Completed("Completed only"),
}

/** One dated group of History: "Today", "Yesterday", and so on. */
data class HistorySection(
    val title: String,
    val transactions: List<WalletTransaction>,
)
