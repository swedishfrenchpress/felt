package com.swedishfrenchpress.felt.Models

import kotlinx.serialization.Serializable

/**
 * One on-chain transaction as History, Recent activity and the receipt show
 * it. Built from the wallet engine's view of the transaction and cached, so
 * the lists are on screen before the wallet has opened.
 */
@Serializable
data class WalletTransaction(
    /** The transaction ID. */
    val id: String,
    /**
     * Satoshis that arrived, or that went to the recipient. The network fee
     * is in [fee], never in here.
     */
    val amount: Long,
    val type: TransactionType,
    val dateEpochMillis: Long,
    val status: TransactionStatus,
    /** The network fee this wallet paid; 0 for a payment it received. */
    val fee: Long = 0,
    /** Where the payment went, or the address of ours it arrived at. */
    val address: String? = null,
    /** Every output is ours: the wallet paid itself. */
    val isSelfTransfer: Boolean = false,
    /** The height of the block it is in; null while unconfirmed. */
    val confirmedHeight: Long? = null,
    /** The time of the block it is in; null while unconfirmed. */
    val confirmedAtMillis: Long? = null,
) {
    /** In the mempool and waiting for its first block. */
    val isPending: Boolean
        get() = status == TransactionStatus.Pending

    /** An incoming payment the balance does not count yet. */
    val isPendingIncoming: Boolean
        get() = isPending && type == TransactionType.Incoming
}

@Serializable
enum class TransactionType {
    Incoming,
    Outgoing,
}

@Serializable
enum class TransactionStatus {
    /** Not yet in a block. */
    Pending,

    /** In a block. */
    Completed,
}

/** The live copy of the row a receipt was opened from, while it still exists. */
internal fun List<WalletTransaction>.liveDetail(openId: String): WalletTransaction? =
    firstOrNull { it.id == openId }
