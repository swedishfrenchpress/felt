package com.swedishfrenchpress.felt.Core.Shrincs

import kotlin.math.max
import kotlin.math.min

/**
 * How far a sent spend has got: Liquid's blocks and, on mainnet, SideSwap's
 * payout, one step each (iOS `ShrincsSendProgress`). The ring over the
 * picture's words shows the step under way, filling on an estimate of the
 * usual wait until it is done.
 */
data class ShrincsSendProgress(
    /** Steps in all. */
    val count: Int = 1,
    /** The step under way, from 0. */
    val step: Int = 0,
    /** When the step under way began, in milliseconds since the epoch; null reads as when the ring appeared. */
    val stepStartedAt: Long? = null,
    /** The step's usual wait, in seconds. */
    val usualWait: Double = USUAL_BLOCK_WAIT,
    /** Mainnet: the spend goes on through SideSwap, and every step after the first block is the swap's. */
    val swap: Boolean = false,
) {
    /** Liquid blocks still to come before SideSwap pays out. */
    val blocksLeft: Int get() = max(count - 1 - step, 0)

    /** On the swap's last step: SideSwap is sending the bitcoin. */
    val isPayingOut: Boolean get() = swap && step >= count - 1

    companion object {
        /** A Liquid block comes about once a minute. */
        const val USUAL_BLOCK_WAIT = 60.0

        /** SideSwap sends the bitcoin a few minutes after the last block it waits for. */
        const val USUAL_PAYOUT_WAIT = 300.0
    }
}

/**
 * What SideSwap says about an order, in felt's words, and how often to ask
 * (iOS `ShrincsVaultController`'s SideSwap helpers).
 *
 * SideSwap's states (its API documentation, `peg_status`): Detected,
 * Processing, then Done with the payout's txid; or InsufficientAmount,
 * final, when the amount does not cover the network fee. There is no other
 * failed or refunded state. A failed order stays open, so the move keeps
 * saying where the bitcoin is and how to reach SideSwap.
 */
object SideSwapPegs {
    /** SideSwap's final state for an order it will not pay. */
    const val NOT_PAID_STATE = "InsufficientAmount"

    /** A peg-in, for the line under the amount while bitcoin moves in. */
    fun describePegIn(entry: SideSwapClient.PegTxStatus): String = when (entry.txState) {
        "Done" -> "Locked in the vault"
        "Processing" -> "Moving into the vault"
        NOT_PAID_STATE -> "Deposit below minimum"
        else -> confirmations(entry)?.let { "Confirming on Bitcoin ($it)" } ?: "On its way into the vault"
    }

    /** A peg-out, for what the vault says while SideSwap swaps it back. */
    fun describePegOut(entry: SideSwapClient.PegTxStatus): String = when (entry.txState) {
        "Done" -> "Back in your wallet"
        "Processing" -> "Sending back to your wallet"
        NOT_PAID_STATE -> "Amount below minimum"
        else -> confirmations(entry)?.let { "Returning to your wallet ($it)" } ?: "Confirming on Liquid"
    }

    private fun confirmations(entry: SideSwapClient.PegTxStatus): String? {
        val seen = entry.detectedConfs ?: return null
        val total = entry.totalConfs?.takeIf { it > 0 } ?: return null
        return "$seen/$total"
    }

    /**
     * How long to wait, in seconds, before asking about an open peg-out
     * again: every 5 seconds for the first five minutes after the spend,
     * while Liquid's blocks and a quick payout come; once a minute after
     * that; and every 15 minutes once SideSwap has said it will not pay, in
     * case its support sets it right.
     */
    fun pollIntervalSeconds(sinceSpendSeconds: Double, failed: Boolean): Long = when {
        failed -> 15 * 60L
        sinceSpendSeconds < 5 * 60 -> 5L
        else -> 60L
    }

    /** SideSwap has counted its Liquid blocks and is paying out, or has paid. */
    fun isPaying(entry: SideSwapClient.PegTxStatus): Boolean {
        val blocks = max(entry.totalConfs ?: 2, 1)
        return entry.txState == "Processing" || entry.txState == "Done" || (entry.detectedConfs ?: 0) >= blocks
    }

    /**
     * The ring's steps from SideSwap's word: it counts Liquid's blocks, then
     * pays out, one step each. A step starts its clock when it is first
     * seen, so the ring's estimate runs from there. The ring never goes back.
     */
    fun progress(
        current: ShrincsSendProgress,
        entry: SideSwapClient.PegTxStatus,
        spendStartedAt: Long?,
        now: Long,
    ): ShrincsSendProgress {
        val blocks = max(entry.totalConfs ?: 2, 1)
        val step = if (isPaying(entry)) blocks else min(max(entry.detectedConfs ?: 0, 0), blocks - 1)
        var next = current.copy(swap = true, count = blocks + 1)
        if (next.step != step || next.stepStartedAt == null) {
            val reached = max(step, next.step)
            next = next.copy(
                step = reached,
                stepStartedAt = if (reached == 0) (spendStartedAt ?: now) else now,
                usualWait = if (reached >= blocks) ShrincsSendProgress.USUAL_PAYOUT_WAIT else ShrincsSendProgress.USUAL_BLOCK_WAIT,
            )
        }
        return next
    }

    /** What SideSwap's word means for the move. */
    sealed interface Outcome {
        /** The bitcoin is back in the wallet. */
        data class PaidOut(val payoutTxid: String, val payoutSats: Long?) : Outcome

        /** SideSwap said it will not pay this order. */
        data object NotPaid : Outcome

        /** Still going. */
        data object Going : Outcome
    }

    fun outcome(entry: SideSwapClient.PegTxStatus): Outcome {
        val payout = entry.payoutTxid
        return when {
            !payout.isNullOrEmpty() -> Outcome.PaidOut(payout, entry.payout)
            entry.txState == NOT_PAID_STATE -> Outcome.NotPaid
            else -> Outcome.Going
        }
    }

    /** The timeline once SideSwap has counted its blocks and is paying, stamped [at]. */
    fun ShrincsMoveTimeline.notingPaying(entry: SideSwapClient.PegTxStatus, at: Long): ShrincsMoveTimeline {
        if (!isPaying(entry)) return this
        return copy(
            sideSwapBlocks = max(entry.totalConfs ?: 2, 1),
            sideSwapState = entry.txState,
            blockAt = blockAt ?: at,
            sideSwapBlocksAt = sideSwapBlocksAt ?: at,
        )
    }

    /** The timeline once SideSwap has paid [payoutTxid], stamped [at]. */
    fun ShrincsMoveTimeline.notingPayout(payoutTxid: String, at: Long): ShrincsMoveTimeline = copy(
        blockAt = blockAt ?: at,
        sideSwapBlocksAt = sideSwapBlocksAt ?: at,
        payoutAt = payoutAt ?: at,
        payoutTxid = payoutTxid,
    )

    /** The timeline once SideSwap has said it will not pay, stamped [at]. */
    fun ShrincsMoveTimeline.notingNotPaid(state: String, at: Long): ShrincsMoveTimeline = copy(
        blockAt = blockAt ?: at,
        sideSwapBlocksAt = sideSwapBlocksAt ?: at,
        sideSwapFailedAt = sideSwapFailedAt ?: at,
        sideSwapState = state,
    )
}
