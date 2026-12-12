package com.swedishfrenchpress.felt.Core.Bitcoin

import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction

/**
 * Turns the wallet engine's view of a transaction into the row the app shows
 * (PRODUCT.md, History and transaction detail).
 */
object TransactionMapping {
    /**
     * [firstSeenMillis] is when this phone first saw the transaction, kept so
     * a payment keeps its place in the list when it confirms. A transaction
     * found already in a block is dated by that block.
     */
    fun walletTransaction(transaction: ChainTransaction, firstSeenMillis: Long? = null): WalletTransaction {
        val ours = transaction.outputs.filter { it.owner != OutputOwner.Other }
        val theirs = transaction.outputs.filter { it.owner == OutputOwner.Other }
        val received = ours.filter { it.owner == OutputOwner.Receive }
        val status = if (transaction.isConfirmed) TransactionStatus.Completed else TransactionStatus.Pending
        val date = firstSeenMillis
            ?: transaction.confirmationTimeSeconds?.times(1000)
            ?: transaction.lastSeenSeconds?.times(1000)
            ?: 0L
        // More came back than went in: somebody paid us in a transaction that
        // also spent one of our coins.
        val net = transaction.receivedSats - transaction.sentSats
        if (transaction.sentSats == 0L || net > 0L) {
            return WalletTransaction(
                id = transaction.txid,
                amount = if (transaction.sentSats == 0L) transaction.receivedSats else net,
                type = TransactionType.Incoming,
                dateEpochMillis = date,
                status = status,
                address = (received.firstOrNull() ?: ours.firstOrNull())?.address,
            ).inBlock(transaction)
        }
        val fee = transaction.feeSats
            ?: (transaction.sentSats - transaction.receivedSats - theirs.sumOf { it.valueSats }).coerceAtLeast(0L)
        if (theirs.isEmpty()) {
            // Every output is ours. The amount is what landed on a receive
            // address; change is not part of the payment.
            val paid = received.ifEmpty { ours }
            return WalletTransaction(
                id = transaction.txid,
                amount = paid.sumOf { it.valueSats },
                type = TransactionType.Outgoing,
                dateEpochMillis = date,
                status = status,
                fee = fee,
                address = paid.firstOrNull()?.address,
                isSelfTransfer = true,
            ).inBlock(transaction)
        }
        return WalletTransaction(
            id = transaction.txid,
            amount = (transaction.sentSats - transaction.receivedSats - fee).coerceAtLeast(0L),
            type = TransactionType.Outgoing,
            dateEpochMillis = date,
            status = status,
            fee = fee,
            address = theirs.firstOrNull { it.address != null }?.address,
        ).inBlock(transaction)
    }

    /** The block it is in, for the block confirmation card. */
    private fun WalletTransaction.inBlock(transaction: ChainTransaction): WalletTransaction =
        if (!transaction.isConfirmed) {
            this
        } else {
            copy(
                confirmedHeight = transaction.confirmationHeight,
                confirmedAtMillis = transaction.confirmationTimeSeconds?.times(1000),
            )
        }

    /**
     * Canonical newest-first order for Home and History.
     *
     * Pending transactions always sort above confirmed ones: a block's miner
     * timestamp can run ahead of the device clock, so ordering by date alone
     * would place a newly confirmed deposit above a pending spend made right
     * after it. Among confirmed transactions, block height orders different
     * blocks for the same reason; `dateEpochMillis` orders transactions in the
     * same block or pending together, with `id` as a stable tie-breaker.
     */
    val newestFirst: Comparator<WalletTransaction> =
        compareByDescending<WalletTransaction> { it.status == TransactionStatus.Pending }
            .thenByDescending { it.confirmedHeight ?: 0L }
            .thenByDescending { it.dateEpochMillis }
            .thenBy { it.id }

    /** History's order: newest first, and stable for transactions of one moment. */
    fun sorted(transactions: List<WalletTransaction>): List<WalletTransaction> =
        transactions.sortedWith(newestFirst)
}
