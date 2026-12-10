package com.swedishfrenchpress.felt.Core

/**
 * An incoming payment got its first confirmation, so it is now part of the
 * balance. Home plays its arrival from this, never from a balance change.
 */
data class ReceivedPaymentEvent(
    /** Satoshis. */
    val amount: Long,
    /**
     * No other screen confirmed this payment, so Home owns its haptic and
     * spoken announcement, and replays its "+N" after a cover. A payment the
     * Receive tab watched land was confirmed there.
     */
    val homeOwned: Boolean = true,
)
