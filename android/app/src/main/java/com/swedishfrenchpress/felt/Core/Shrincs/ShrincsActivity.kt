package com.swedishfrenchpress.felt.Core.Shrincs

import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction

/**
 * The Liquid vault's payments as Home's Recent activity and History list
 * them: every deposit into the vault and every spend out of it, read from
 * Blockstream's list of the vault address's transactions (iOS
 * `ShrincsVaultController.applyAddressHistory`).
 */
data class ShrincsActivity(
    /** Newest first. */
    val transactions: List<WalletTransaction> = emptyList(),
    /** The vault's spends. */
    val spendTxids: Set<String> = emptySet(),
    /** The spend that took each payment in back out, by the payment in. */
    val fundingToSpend: Map<String, String> = emptyMap(),
) {
    companion object {
        /**
         * Reads [transactions], the vault address's history as Blockstream
         * gives it. A payment out of the vault is one of its spends, shown as
         * sent to yourself with what it paid out; a payment in shows what
         * reached the vault. A value Liquid hides is read from
         * [unblindedValues] by outpoint ("txid:vout"), when this phone has
         * unblinded it. [firstSeen] gives the time of a payment not yet in a
         * block, so it keeps one time from one look to the next.
         */
        fun read(
            transactions: List<LiquidEsplora.AddressTx>,
            vaultAddress: String,
            unblindedValues: Map<String, Long>,
            defaultFee: Long,
            firstSeen: (txid: String) -> Long,
        ): ShrincsActivity {
            val mapped = mutableListOf<WalletTransaction>()
            val spends = mutableSetOf<String>()
            val fundingToSpend = mutableMapOf<String, String>()
            for (tx in transactions) {
                val confirmedAt = tx.status.blockTime?.let { it * 1_000 }
                val date = confirmedAt ?: firstSeen(tx.txid)
                val status = if (tx.status.confirmed) TransactionStatus.Completed else TransactionStatus.Pending
                val height = tx.status.blockHeight?.toLong()
                val spending = tx.vin.filter { it.prevout?.address == vaultAddress }
                if (spending.isNotEmpty()) {
                    spends += tx.txid
                    spending.forEach { input -> input.txid?.let { fundingToSpend[it] = tx.txid } }
                    val spent = spending.sumOf { input ->
                        input.prevout?.value
                            ?: unblindedValues["${input.txid}:${input.vout}"]
                            ?: 0L
                    }
                    val fee = tx.fee ?: defaultFee
                    val destination = tx.vout.firstOrNull { it.type != "fee" && it.address != vaultAddress }?.address
                    mapped += WalletTransaction(
                        id = tx.txid,
                        amount = if (spent > fee) spent - fee else spent,
                        type = TransactionType.Outgoing,
                        dateEpochMillis = date,
                        status = status,
                        fee = fee,
                        address = destination,
                        isSelfTransfer = true,
                        confirmedHeight = height,
                        confirmedAtMillis = confirmedAt,
                    )
                } else {
                    val funded = tx.vout.withIndex().sumOf { (index, out) ->
                        if (out.address != vaultAddress) 0L else out.value ?: unblindedValues["${tx.txid}:$index"] ?: 0L
                    }
                    if (funded <= 0L) continue
                    mapped += WalletTransaction(
                        id = tx.txid,
                        amount = funded,
                        type = TransactionType.Incoming,
                        dateEpochMillis = date,
                        status = status,
                        address = vaultAddress,
                        confirmedHeight = height,
                        confirmedAtMillis = confirmedAt,
                    )
                }
            }
            return ShrincsActivity(
                transactions = mapped.sortedByDescending { it.dateEpochMillis },
                spendTxids = spends,
                fundingToSpend = fundingToSpend,
            )
        }
    }
}

/**
 * The wallet's payments with the Liquid vault's merged in, newest first, each
 * once (iOS `combinedTransactions`).
 */
fun List<WalletTransaction>.withLiquidVault(liquid: List<WalletTransaction>): List<WalletTransaction> =
    if (liquid.isEmpty()) this else (this + liquid).distinctBy { it.id }.sortedByDescending { it.dateEpochMillis }
