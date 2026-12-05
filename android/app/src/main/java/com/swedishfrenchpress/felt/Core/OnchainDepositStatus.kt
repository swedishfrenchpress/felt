package com.swedishfrenchpress.felt.Core

/**
 * Where a payment to the address on the Receive tab stands, once the network
 * has seen it. The tab draws it in the QR code's place.
 */
sealed interface OnchainDepositStatus {
    val amount: Long

    /** Seen, and waiting for its first block. The balance does not count it yet. */
    data class Pending(override val amount: Long) : OnchainDepositStatus

    /** In a block, and in the balance. */
    data class Received(override val amount: Long) : OnchainDepositStatus

    /** The quiet line under the amount. */
    val progressLine: String
        get() = when (this) {
            is Pending -> "Pending"
            is Received -> "Received"
        }

    /** The wallet is still waiting on something. */
    val showsProgress: Boolean
        get() = this is Pending

    /** The page's title while this shows. */
    val title: String
        get() = when (this) {
            is Pending -> "Receiving Bitcoin"
            is Received -> "Bitcoin received"
        }
}
