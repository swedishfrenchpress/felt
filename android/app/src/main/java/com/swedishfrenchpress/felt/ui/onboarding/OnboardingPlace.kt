package com.swedishfrenchpress.felt.ui.onboarding

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.ViewModel
import com.swedishfrenchpress.felt.ui.restore.SeedPhraseEntryState

/**
 * Where the person is in onboarding: the step, the seed tiles they have
 * looked at, and the words typed for a restore.
 *
 * It outlives the activity being rebuilt, which a switch between light and
 * dark mode does, so the switch leaves them on the same step with the same
 * words. It lives in memory only and is never put in saved instance state:
 * the seed words it holds must not reach a `Bundle`, which Android can write
 * to disk. After the process ends, onboarding starts on Welcome again, and
 * Create shows the words it saved (see `WalletManager.createWalletForOnboarding`).
 */
internal class OnboardingPlace : ViewModel() {
    private var step: MutableState<OnboardingStep>? = null

    /** The step on screen, starting at [initial] the first time onboarding shows. */
    fun step(initial: () -> OnboardingStep): MutableState<OnboardingStep> =
        step ?: mutableStateOf(initial()).also { step = it }

    /** Which of the twelve seed tiles have been opened, so Continue stays as it was. */
    val seenSeedIndices: MutableState<Set<Int>> = mutableStateOf(emptySet())

    /** The words typed for a restore so far. */
    val seedEntry = SeedPhraseEntryState()

    /**
     * Onboarding was passed: the next time it shows (after Delete Wallet),
     * it starts again from the beginning. Called once onboarding has left
     * the screen, so the wallet's curtain never uncovers a step changing.
     */
    fun reset() {
        step = null
        seenSeedIndices.value = emptySet()
        seedEntry.reset()
    }
}
