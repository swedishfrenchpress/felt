package com.swedishfrenchpress.felt.Core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** The home balance tap cycle (iOS HomeBalanceCycle parity). */
class HomeBalanceTest {
    @Test
    fun withFiatTheCycleIsBitcoinFiatPrivate() {
        assertEquals(HomeBalanceStep.Fiat, HomeBalanceCycle.next(HomeBalanceStep.Unit, hasFiat = true))
        assertEquals(HomeBalanceStep.Hidden, HomeBalanceCycle.next(HomeBalanceStep.Fiat, hasFiat = true))
        assertEquals(HomeBalanceStep.Unit, HomeBalanceCycle.next(HomeBalanceStep.Hidden, hasFiat = true))
    }

    @Test
    fun withoutFiatTheCycleIsBitcoinAndPrivate() {
        assertEquals(HomeBalanceStep.Hidden, HomeBalanceCycle.next(HomeBalanceStep.Unit, hasFiat = false))
        assertEquals(HomeBalanceStep.Unit, HomeBalanceCycle.next(HomeBalanceStep.Hidden, hasFiat = false))
    }

    @Test
    fun currentStepFollowsWhatIsShownNotWhatIsStored() {
        // Hidden wins over any primary.
        assertEquals(
            HomeBalanceStep.Hidden,
            HomeBalanceCycle.current(isHidden = true, effectivePrimary = AmountDisplayPrimary.Fiat),
        )
        assertEquals(
            HomeBalanceStep.Fiat,
            HomeBalanceCycle.current(isHidden = false, effectivePrimary = AmountDisplayPrimary.Fiat),
        )

        // Stored fiat with no price: displayText falls back to sats, so the
        // step is bitcoin and the next tap goes to private.
        val noPrice = AmountFormatter(java.util.Locale.US).displayText(
            amountSats = 500,
            preferredPrimary = AmountDisplayPrimary.Fiat.rawValue,
            showFiat = true,
            btcPrice = null,
            currencyCode = "USD",
            useBitcoinSymbol = false,
        )
        val current = HomeBalanceCycle.current(isHidden = false, effectivePrimary = noPrice.effectivePrimary)
        assertEquals(HomeBalanceStep.Unit, current)
        assertFalse(HomeBalanceCycle.hasFiat(noPrice))
        assertEquals(HomeBalanceStep.Hidden, HomeBalanceCycle.next(current, HomeBalanceCycle.hasFiat(noPrice)))
    }

    @Test
    fun leavingPrivateLandsOnBitcoinAndEnteringKeepsThePrimary() {
        assertEquals(
            HomeBalanceSettings(AmountDisplayPrimary.Sats, hidden = false),
            HomeBalanceCycle.settings(HomeBalanceStep.Unit, keeping = AmountDisplayPrimary.Fiat),
        )
        assertEquals(
            HomeBalanceSettings(AmountDisplayPrimary.Fiat, hidden = false),
            HomeBalanceCycle.settings(HomeBalanceStep.Fiat, keeping = AmountDisplayPrimary.Sats),
        )
        assertEquals(
            HomeBalanceSettings(AmountDisplayPrimary.Fiat, hidden = true),
            HomeBalanceCycle.settings(HomeBalanceStep.Hidden, keeping = AmountDisplayPrimary.Fiat),
        )
    }

    @Test
    fun actionPhrasesNameTheNextState() {
        assertEquals("hide balance", HomeBalanceCycle.actionPhrase(HomeBalanceStep.Hidden, fiatText = null))
        assertEquals("make \$0.50 primary", HomeBalanceCycle.actionPhrase(HomeBalanceStep.Fiat, fiatText = "\$0.50"))
        assertEquals("show balance in sats", HomeBalanceCycle.actionPhrase(HomeBalanceStep.Unit, fiatText = null))
    }
}
