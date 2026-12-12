package com.swedishfrenchpress.felt.Core.Notifications

import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction
import kotlinx.serialization.Serializable

/**
 * The words of a payment's notification (iOS `PaymentNotificationText`).
 * One notification per payment: it says the payment is on its way, and is
 * replaced once the payment is in a block.
 */
object PaymentNotificationText {
    /** What the payment is, which picks its words. */
    @Serializable
    enum class Kind { Sent, Received, IntoVault, OutOfVault }

    enum class Stage {
        /** Seen on the network, waiting for a block. */
        OnItsWay,

        /** In a block. */
        Done,
    }

    data class Text(val title: String, val body: String)

    /**
     * The title and body. [amount] is null while balances are hidden: the
     * lock screen is seen by anyone holding the phone. [address] is where a
     * sent payment went, already cut short.
     */
    fun text(kind: Kind, stage: Stage, amount: String?, address: String?): Text = when (kind) {
        Kind.Sent -> when (stage) {
            Stage.OnItsWay -> Text("Payment on its way", "${sentPayment(amount, address)} is waiting for a block.")
            Stage.Done -> Text("Payment sent", "${sentPayment(amount, address)} is in a block.")
        }
        Kind.Received -> when (stage) {
            Stage.OnItsWay -> Text("Payment coming in", "${amount ?: "A payment"} is on its way to you.")
            Stage.Done -> Text("Payment received", "${amount ?: "A payment"} is in your balance.")
        }
        Kind.IntoVault -> when (stage) {
            Stage.OnItsWay -> Text("Moving into your vault", "${amount ?: "Your bitcoin"} is on its way into the quantum vault.")
            Stage.Done -> Text("Locked in your vault", "${amount ?: "Your bitcoin"} is behind the quantum vault's lock.")
        }
        Kind.OutOfVault -> when (stage) {
            Stage.OnItsWay -> Text("Moving out of your vault", "${amount ?: "Your bitcoin"} is on its way back to your wallet.")
            Stage.Done -> Text("Back in your wallet", "${amount ?: "Your bitcoin"} from the quantum vault is in your balance.")
        }
    }

    /** Omits the recipient address when balances are hidden. */
    fun visibleAddress(address: String?, hideBalances: Boolean): String? =
        if (hideBalances) null else address

    private fun sentPayment(amount: String?, address: String?): String =
        (amount ?: "Your payment") + (address?.let { " to $it" } ?: "")

    /** In a block, even before the server lists that block. */
    fun isInBlock(transaction: WalletTransaction): Boolean =
        transaction.status == TransactionStatus.Completed || transaction.confirmedHeight != null

    /** The payments a sync found coming in: new to the wallet and not our own. */
    fun arrivals(previous: List<WalletTransaction>, current: List<WalletTransaction>): List<WalletTransaction> {
        val known = previous.mapTo(HashSet()) { it.id }
        return current.filter { it.type == TransactionType.Incoming && !it.isSelfTransfer && it.id !in known }
    }
}
