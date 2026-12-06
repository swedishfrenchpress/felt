package com.swedishfrenchpress.felt.ui.send

import com.swedishfrenchpress.felt.Core.AmountDisplayPrimary
import com.swedishfrenchpress.felt.Core.BitcoinAmountEntryContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SendAmountEntryTest {
    private val fiat = BitcoinAmountEntryContext(
        primary = AmountDisplayPrimary.Fiat,
        btcPrice = 50_000.0,
    )
    private val sats = BitcoinAmountEntryContext(
        primary = AmountDisplayPrimary.Sats,
        btcPrice = 50_000.0,
    )

    @Test
    fun savedFiatPrimaryConvertsKeypadCentsToSats() {
        assertEquals(25_000L, SendAmountEntry.amountSats("12.50", fiat))
        assertEquals(25_000L, SendAmountEntry.amountSats("25000", sats))
    }

    @Test
    fun fiatEntryFallsBackToSatsWithoutAUsablePrice() {
        assertEquals(AmountDisplayPrimary.Sats, SendAmountEntry.context("fiat", btcPrice = 0.0).primary)
        assertEquals(AmountDisplayPrimary.Sats, SendAmountEntry.context("fiat", btcPrice = Double.NaN).primary)
    }

    @Test
    fun continueNeedsAnAmountAboveZeroAndWithinTheSpendableBalance() {
        assertEquals(
            SendAmountValidation.Empty,
            SendAmountEntry.validation(SendAmountEntry.amountSats("", fiat), balanceSats = 25_000L),
        )
        assertEquals(
            SendAmountValidation.Valid,
            SendAmountEntry.validation(SendAmountEntry.amountSats("12.50", fiat), balanceSats = 25_000L),
        )
        assertEquals(
            SendAmountValidation.InsufficientBalance,
            SendAmountEntry.validation(SendAmountEntry.amountSats("12.51", fiat), balanceSats = 25_000L),
        )
        assertEquals("Not enough bitcoin", SendAmountEntry.InsufficientBalanceNote)

        // An over-long raw can only arrive pre-seeded; it clamps to the largest
        // amount the entry grammar can express rather than parse-failing to 0.
        assertEquals(
            SendAmountEntry.amountSats("9999999999999999.99", fiat),
            SendAmountEntry.amountSats("999999999999999999999999.99", fiat),
        )
        // And an amount of money worth more satoshis than can be counted is
        // still more than the balance, not nothing.
        assertEquals(
            SendAmountValidation.InsufficientBalance,
            SendAmountEntry.validation(
                SendAmountEntry.amountSats("9999999999999999.99", fiat),
                balanceSats = 25_000L,
            ),
        )
    }

    @Test
    fun maxShowsTheWholeBalanceHoweverLarge() {
        // Every bitcoin there will ever be, in satoshis: sixteen digits.
        val everything = 2_099_999_997_690_000L
        val raw = SendAmountEntry.rawNotExceeding(everything, sats)
        assertEquals("2099999997690000", raw)
        assertEquals(everything, SendAmountEntry.amountSats(raw, sats))
        assertEquals(SendAmountValidation.Valid, SendAmountEntry.validation(everything, everything))

        // In fiat it is the closest amount of money that is not more.
        val inFiat = SendAmountEntry.rawNotExceeding(everything, fiat)
        assertTrue(inFiat.isNotEmpty())
        assertTrue(SendAmountEntry.amountSats(inFiat, fiat) <= everything)
    }

    @Test
    fun anAmountFilledInFiatNeverShowsMoreThanItIs() {
        val balance = 12_350L
        val raw = SendAmountEntry.rawNotExceeding(balance, fiat)
        val shownSats = SendAmountEntry.amountSats(raw, fiat)
        assertEquals("6.17", raw)
        assertEquals(12_340L, shownSats)
        assertTrue(shownSats <= balance)
        assertTrue(SendAmountEntry.amountSats("6.18", fiat) > balance)
    }

    @Test
    fun anAmountFilledInSatsIsExact() {
        assertEquals("12350", SendAmountEntry.rawNotExceeding(12_350L, sats))
        assertEquals(12_350L, SendAmountEntry.amountSats(SendAmountEntry.rawNotExceeding(12_350L, sats), sats))
        assertEquals("", SendAmountEntry.rawNotExceeding(0L, sats))
    }

    @Test
    fun flippingBetweenBitcoinAndFiatKeepsTheAmount() {
        assertEquals("12.50", SendAmountEntry.convert("25000", from = sats, to = fiat))
        assertEquals("25000", SendAmountEntry.convert("12.50", from = fiat, to = sats))
        assertEquals("", SendAmountEntry.convert("", from = sats, to = fiat))
    }
}
