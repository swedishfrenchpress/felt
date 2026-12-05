package com.swedishfrenchpress.felt.ui.send

import com.swedishfrenchpress.felt.Core.AmountDisplayPrimary
import com.swedishfrenchpress.felt.Core.BitcoinAmountEntry
import com.swedishfrenchpress.felt.Core.BitcoinAmountEntryContext
import com.swedishfrenchpress.felt.Core.UnitAmountEntry

internal enum class SendAmountValidation {
    Empty,
    InsufficientBalance,
    Valid,
}

/**
 * Conversion boundary for the Send tab's keypad. The keypad keeps a
 * unit-native raw string (whole satoshis, or fiat with cents), while the
 * wallet always receives the satoshi value it stands for.
 */
internal object SendAmountEntry {
    const val InsufficientBalanceNote = "Not enough bitcoin"

    fun context(preferredPrimary: String, btcPrice: Double): BitcoinAmountEntryContext =
        BitcoinAmountEntry.context(preferredPrimary, btcPrice)

    fun amountSats(raw: String, context: BitcoinAmountEntryContext): Long =
        BitcoinAmountEntry.amountSats(raw, context)

    /**
     * Fiat cents cannot represent every satoshi amount exactly. Pick the
     * closest keypad value that never exceeds [amountSats], so an amount
     * filled in by Max or by a request is never shown as more than it is.
     */
    fun rawNotExceeding(amountSats: Long, context: BitcoinAmountEntryContext): String {
        var raw = BitcoinAmountEntry.rawForSats(amountSats, context)
        if (context.primary != AmountDisplayPrimary.Fiat) return raw
        var cents = UnitAmountEntry.baseUnits(raw, FIAT_DECIMALS)
        while (cents > 0L && amountSats(raw, context) > amountSats) {
            cents -= 1L
            raw = UnitAmountEntry.entryString(cents, FIAT_DECIMALS)
        }
        return raw
    }

    fun convert(
        raw: String,
        from: BitcoinAmountEntryContext,
        to: BitcoinAmountEntryContext,
    ): String = BitcoinAmountEntry.convert(raw, from, to)

    /** Continue is offered for an amount above zero and within the spendable balance. */
    fun validation(amountSats: Long, balanceSats: Long): SendAmountValidation =
        when {
            amountSats <= 0L -> SendAmountValidation.Empty
            amountSats > balanceSats -> SendAmountValidation.InsufficientBalance
            else -> SendAmountValidation.Valid
        }

    private const val FIAT_DECIMALS = 2
}
