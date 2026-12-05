package com.swedishfrenchpress.felt.Core

/**
 * What the home balance shows: bitcoin, the fiat conversion, or nothing at
 * all (private mode).
 */
enum class HomeBalanceStep { Unit, Fiat, Hidden }

/** The two stored settings a [HomeBalanceStep] lands on. */
data class HomeBalanceSettings(val primary: AmountDisplayPrimary, val hidden: Boolean)

/**
 * The home balance tap cycle (port of iOS HomeBalanceCycle): bitcoin, fiat,
 * private, bitcoin, skipping fiat when there is no fiat line.
 *
 * Private is its own setting rather than a third [AmountDisplayPrimary]: that
 * enum also drives payment entry, and [AmountDisplayPrimary.fromRaw] rewrites
 * any value it doesn't know to fiat.
 */
object HomeBalanceCycle {
    const val HiddenLabel = "Balance hidden"

    /**
     * Derived from the *effective* primary, not the stored preference, so a
     * price that disappears while fiat is primary falls back to bitcoin and
     * the next tap goes to private.
     */
    fun current(
        isHidden: Boolean,
        effectivePrimary: AmountDisplayPrimary,
    ): HomeBalanceStep = when {
        isHidden -> HomeBalanceStep.Hidden
        effectivePrimary == AmountDisplayPrimary.Fiat -> HomeBalanceStep.Fiat
        else -> HomeBalanceStep.Unit
    }

    fun next(after: HomeBalanceStep, hasFiat: Boolean): HomeBalanceStep = when (after) {
        HomeBalanceStep.Unit -> if (hasFiat) HomeBalanceStep.Fiat else HomeBalanceStep.Hidden
        HomeBalanceStep.Fiat -> HomeBalanceStep.Hidden
        HomeBalanceStep.Hidden -> HomeBalanceStep.Unit
    }

    /** Whether the display has a fiat side to cycle through. */
    fun hasFiat(display: AmountDisplayText): Boolean =
        display.effectivePrimary == AmountDisplayPrimary.Fiat || display.secondary != null

    /**
     * Entering private keeps the stored primary untouched; leaving it always
     * lands on bitcoin.
     */
    fun settings(step: HomeBalanceStep, keeping: AmountDisplayPrimary): HomeBalanceSettings = when (step) {
        HomeBalanceStep.Unit -> HomeBalanceSettings(AmountDisplayPrimary.Sats, hidden = false)
        HomeBalanceStep.Fiat -> HomeBalanceSettings(AmountDisplayPrimary.Fiat, hidden = false)
        HomeBalanceStep.Hidden -> HomeBalanceSettings(keeping, hidden = true)
    }

    /**
     * What a tap does next, in words, for TalkBack ("hide balance", "make
     * $0.50 primary", "show balance in sats"). Lowercase, as on iOS; callers
     * capitalize it for a click label.
     */
    fun actionPhrase(next: HomeBalanceStep, fiatText: String?): String = when (next) {
        HomeBalanceStep.Hidden -> "hide balance"
        HomeBalanceStep.Fiat -> "make ${fiatText.orEmpty()} primary"
        HomeBalanceStep.Unit -> "show balance in sats"
    }
}
