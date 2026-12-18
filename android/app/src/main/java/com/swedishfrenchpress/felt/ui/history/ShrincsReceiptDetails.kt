package com.swedishfrenchpress.felt.ui.history

import com.swedishfrenchpress.felt.Core.Bitcoin.ShrincsSpend
import com.swedishfrenchpress.felt.Core.Bitcoin.ShrincsTransactionDetails
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * On SHRINCSnet, a payment is an ordinary payment: the one thing that sets
 * it apart is how its coins are locked and signed. The receipt says that in
 * one quiet row, and keeps the rest under Checked by SHRINCSnet's
 * Statistics for nerds (iOS `ShrincsReceipt`).
 */
internal object ShrincsReceipt {
    /** The receipt's one row, as label and value: what SHRINCS did in this payment, if anything. */
    fun row(transaction: WalletTransaction, details: ShrincsTransactionDetails?): Pair<String, String>? {
        details ?: return null
        if (details.spends.any { it.leaf == "pqc" }) return "Signed with" to "SHRINCS"
        if (details.spends.any { it.leaf == "ecc" }) return "Signed with" to "P-521"
        if (details.paysShrincsAddress && transaction.type == TransactionType.Incoming) return "Locked by" to "SHRINCS"
        return null
    }

    /**
     * The size of an ordinary Taproot key-path payment with the same inputs
     * and outputs: 10.5 vB of frame, 57.5 for each input, 43 for each output.
     */
    fun taprootSize(inputs: Int, outputs: Int): Int =
        (10.5 + 57.5 * max(inputs, 1) + 43.0 * max(outputs, 1)).roundToInt()

    /**
     * "Compact (stateful)" or "Stateless", with which compact signature when
     * it is known: "Compact, 1 of 65". The signature's own leaf says which;
     * the counter this phone kept is the fallback.
     */
    fun signatureKind(spend: ShrincsSpend, counter: Long? = null): String {
        if (spend.kind != "stateful") return "Stateless"
        val number = compactNumber(spend, counter) ?: return "Compact (stateful)"
        return "Compact, $number of 65"
    }

    /** Which of the key's 65 compact signatures a spend was, if known. */
    fun compactNumber(spend: ShrincsSpend, counter: Long? = null): Int? {
        if (spend.kind != "stateful") return null
        return spend.compactNumber ?: counter?.let { it.toInt() + 1 }
    }

    /** The leaf a spend went through, by name and version. */
    fun leafName(leaf: String): String = when (leaf) {
        "pqc" -> "SHRINCS (0xc2)"
        "ecc" -> "P-521 (0xc4)"
        else -> leaf
    }

    /** "1.6×", to one decimal. */
    fun times(size: Long, over: Int): String {
        if (over <= 0) return ""
        val ratio = size.toDouble() / over.toDouble()
        return String.format(Locale.getDefault(), "%.1f", ratio) + "×"
    }
}
