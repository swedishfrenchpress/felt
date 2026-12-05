package com.swedishfrenchpress.felt.Core

/**
 * An incoming payment got its first confirmation, so it is now part of the
 * balance. Home plays its arrival from this, never from a balance change.
 */
data class ReceivedPaymentEvent(
    /** Satoshis. */
    val amount: Long,
)
