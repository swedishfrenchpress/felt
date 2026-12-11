package com.swedishfrenchpress.felt.ui.home

import com.swedishfrenchpress.felt.Core.WalletStartupFailure
import com.swedishfrenchpress.felt.Core.WalletState

/** What Home says about a wallet that is not open yet. */
internal sealed interface HomeWalletOpening {
    /** Still opening: "Preparing wallet…" under the balance. */
    data object Opening : HomeWalletOpening

    /**
     * The saved wallet could not be opened. Said in the list with Try Again,
     * as iOS says it on Home, and no longer "Preparing wallet…": nothing is
     * being prepared until the person tries again.
     */
    data class Failed(val failure: WalletStartupFailure) : HomeWalletOpening
}

/** Null once the wallet is open. */
internal val WalletState.homeWalletOpening: HomeWalletOpening?
    get() {
        if (isRuntimeReady) return null
        val failure = startupFailure ?: return HomeWalletOpening.Opening
        return HomeWalletOpening.Failed(failure)
    }
