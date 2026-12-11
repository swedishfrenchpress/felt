package com.swedishfrenchpress.felt.Core

import com.swedishfrenchpress.felt.Core.Vault.VaultMove
import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction

data class TransactionDetailField(
    val label: String,
    val value: String,
    // Full untruncated payload for tap-to-copy rows (the display `value` may be
    // middle-truncated); null = row is not copyable.
    val copyValue: String? = null,
)

/**
 * The words for a transaction, in one place, so a row and the receipt it
 * opens read identically (PRODUCT.md, History and transaction detail).
 */
object TransactionDisplay {
    const val PendingStatus = "Pending"
    const val ConfirmedStatus = "Confirmed"

    /** The receipt's row for a Liquid vault move out's SideSwap order. */
    const val SideSwapOrderLabel = "SideSwap order"

    fun title(transaction: WalletTransaction): String = when {
        transaction.isSelfTransfer -> "Sent to yourself"
        transaction.type == TransactionType.Outgoing -> "Bitcoin sent"
        // Not received until it is in a block, whatever the mempool says.
        transaction.isPending -> "Receiving Bitcoin"
        else -> "Bitcoin received"
    }

    /**
     * The title of a payment that may be a vault move. One source, so a row,
     * the receipt it opens and History's search read the same (iOS
     * `displayTitle(vaultMove:)`).
     */
    fun title(transaction: WalletTransaction, vaultMove: VaultMove?): String = when (vaultMove) {
        is VaultMove.Into -> if (transaction.isPending) "Moving into vault" else "Moved into vault"
        is VaultMove.OutOf -> if (transaction.isPending) "Moving out of vault" else "Moved out of vault"
        null -> title(transaction)
    }

    /**
     * The line under a row's title. A payment waiting for its first block
     * says so in place of its time.
     */
    fun rowSubtitle(transaction: WalletTransaction, relativeTime: String): String =
        if (transaction.isPending) PendingStatus else relativeTime

    fun statusText(transaction: WalletTransaction): String = when (transaction.status) {
        TransactionStatus.Pending -> PendingStatus
        TransactionStatus.Completed -> ConfirmedStatus
    }

    /**
     * The receipt's rows: status, date, the network fee of a payment this
     * wallet sent, then the address and the transaction ID in the fixed
     * 8…6 form, each copying its full value. A Liquid vault move out keeps
     * SideSwap's order with it, [sideSwapOrderId], last: SideSwap's support
     * asks for it, and the open order is cleared once paid out (iOS
     * `detailRows`).
     */
    fun detailFields(
        transaction: WalletTransaction,
        sideSwapOrderId: String? = null,
        formatFee: (Long) -> String,
    ): List<TransactionDetailField> =
        buildList {
            if (transaction.type == TransactionType.Outgoing && transaction.fee > 0) {
                add(TransactionDetailField("Network fee", formatFee(transaction.fee)))
            }
            transaction.address?.let {
                add(TransactionDetailField("Address", middleTruncated(it), copyValue = it))
            }
            add(TransactionDetailField("Transaction ID", middleTruncated(transaction.id), copyValue = transaction.id))
            sideSwapOrderId?.let {
                add(TransactionDetailField(SideSwapOrderLabel, middleTruncated(it), copyValue = it))
            }
        }

    /** What the toast says once a receipt's row is copied (iOS `copyConfirmationMessage`). */
    fun copyConfirmation(label: String): String = when (label) {
        "Address", "Vault address", "Your address" -> "Copied Bitcoin address"
        "Transaction ID" -> "Copied transaction ID"
        SideSwapOrderLabel -> "Copied SideSwap order ID"
        else -> "Copied ${label.lowercase()}"
    }

    /**
     * `prefix(8)…suffix(6)`, the one cut every address and transaction ID
     * gets; short strings pass through untouched.
     */
    fun middleTruncated(value: String): String =
        if (value.length > 16) "${value.take(8)}…${value.takeLast(6)}" else value
}
