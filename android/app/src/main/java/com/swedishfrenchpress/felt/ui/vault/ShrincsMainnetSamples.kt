package com.swedishfrenchpress.felt.ui.vault

import androidx.compose.runtime.Composable
import com.swedishfrenchpress.felt.Core.SampleActivity
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsMoveTimeline
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsPath
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsSendProgress
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultSnapshot
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultState
import com.swedishfrenchpress.felt.Core.Shrincs.SideSwapClient
import com.swedishfrenchpress.felt.Core.Vault.VaultWay

/**
 * The Liquid vault on Bitcoin's main network, made up for the catalogue and
 * the screenshot previews: SideSwap's orders and the move's timeline as a
 * real move would leave them. Nothing is asked of SideSwap or Liquid.
 */
internal object ShrincsMainnetSamples {
    private const val PEG_IN_ADDRESS = "bc1qsideswappegin7x3k0w5u2m8c9r4t6y1h3j5l7n9p2s4v6x8z0q"
    private const val PEG_OUT_ADDRESS = "lq1qqsideswappegout2k4m6p8r0t2v4x6z8b1d3f5h7j9l1n3q5s7u9w"
    private const val WALLET_ADDRESS = "bc1qk22h05n5y69jze40e8m8sventx4kqec7y9gtq568aezfzqqmvkzqjdvp9f"

    /** One state of the vault, with the way the empty vault offers. */
    class Sample(val vault: ShrincsVaultSnapshot, val way: VaultWay = VaultWay.MoveIn)

    /**
     * Empty: nothing in the wallet either, so Receive bitcoin. One: bitcoin
     * on its way in through SideSwap. Demo: in the vault. Huge: sent back,
     * waiting for its Liquid block. Worst: in a Liquid block with SideSwap's
     * payout past its usual time.
     */
    fun sample(data: SampleActivity, now: Long = System.currentTimeMillis()): Sample {
        val base = ShrincsVaultState.mainnetSample.copy(spendTxid = null, confirmedHeight = null)
        val path = ShrincsPath.Stateful(1)
        return when (data) {
            SampleActivity.Empty -> Sample(
                ShrincsVaultSnapshot(state = base.copy(stage = ShrincsVaultState.Stage.Empty, amountSats = 0)),
                way = VaultWay.Receive,
            )
            SampleActivity.One -> Sample(
                ShrincsVaultSnapshot(
                    state = base.copy(stage = ShrincsVaultState.Stage.Funding, amountSats = 40_000),
                    fundingStatusText = "Confirming on Bitcoin (1/2)",
                    activePegIn = pegIn(now),
                    movingSinceMillis = now - 6 * 60_000,
                ),
            )
            SampleActivity.Demo -> Sample(ShrincsVaultSnapshot(state = base.copy(stage = ShrincsVaultState.Stage.Protected)))
            SampleActivity.Huge -> {
                val timeline = ShrincsMoveTimeline.sample(finished = false, swap = true, now = now)
                Sample(
                    ShrincsVaultSnapshot(
                        state = base.copy(stage = ShrincsVaultState.Stage.Confirming(path), nextLeaf = 2, spendTxid = timeline.txid),
                        moveTimeline = timeline,
                        movingSats = base.amountSats - base.feeSats,
                        activePegOut = pegOut(timeline, now),
                        pegOutStatusText = "Confirming on Liquid (0/2)",
                        sendProgress = ShrincsSendProgress(count = 3, stepStartedAt = timeline.sentAt, swap = true),
                    ),
                )
            }
            SampleActivity.Worst -> {
                val timeline = ShrincsMoveTimeline.lateSample(now = now)
                Sample(
                    ShrincsVaultSnapshot(
                        state = base.copy(
                            stage = ShrincsVaultState.Stage.Confirming(path),
                            nextLeaf = 2,
                            spendTxid = timeline.txid,
                            confirmedHeight = timeline.blockHeight,
                        ),
                        moveTimeline = timeline,
                        movingSats = base.amountSats - base.feeSats,
                        activePegOut = pegOut(timeline, now),
                        pegOutStatusText = "Sending back to your wallet",
                        sendProgress = ShrincsSendProgress(count = 3, step = 2, stepStartedAt = timeline.sideSwapBlocksAt, swap = true),
                    ),
                )
            }
        }
    }

    /** SideSwap's payout has landed: the bitcoin is back in the wallet. */
    fun backInTheWallet(now: Long = System.currentTimeMillis()): ShrincsVaultSnapshot {
        val timeline = ShrincsMoveTimeline.sample(swap = true, now = now)
        val state = ShrincsVaultState.mainnetSample.copy(
            stage = ShrincsVaultState.Stage.Confirmed(ShrincsPath.Stateful(1)),
            nextLeaf = 2,
            spendTxid = timeline.txid,
            confirmedHeight = timeline.blockHeight,
            btcPayoutTxid = timeline.payoutTxid,
            btcPayoutSats = 46_100,
        )
        return ShrincsVaultSnapshot(state = state, moveTimeline = timeline, movingSats = state.amountSats - state.feeSats)
    }

    /** Timelines through SideSwap: running, finished, late and refused. */
    fun timelines(now: Long = System.currentTimeMillis()): List<ShrincsSamples.TimelineSample> = listOf(
        ShrincsSamples.TimelineSample(ShrincsMoveTimeline.sample(finished = false, swap = true, now = now), live = true),
        ShrincsSamples.TimelineSample(ShrincsMoveTimeline.lateSample(now = now), live = true),
        ShrincsSamples.TimelineSample(ShrincsMoveTimeline.lateSample(failed = true, now = now), live = false),
        ShrincsSamples.TimelineSample(ShrincsMoveTimeline.sample(swap = true, now = now), live = false),
    )

    private fun pegIn(now: Long) = SideSwapClient.PegOrder(
        orderId = ShrincsMoveTimeline.SAMPLE_ORDER_ID,
        pegAddress = PEG_IN_ADDRESS,
        receiveAddress = "lq1qqstaging",
        isPegIn = true,
        createdAtMillis = now - 8 * 60_000,
        expectedAmountSats = 40_000,
    )

    private fun pegOut(timeline: ShrincsMoveTimeline, now: Long) = SideSwapClient.PegOrder(
        orderId = timeline.sideSwapOrderId ?: ShrincsMoveTimeline.SAMPLE_ORDER_ID,
        pegAddress = PEG_OUT_ADDRESS,
        receiveAddress = WALLET_ADDRESS,
        isPegIn = false,
        createdAtMillis = minOf(timeline.broadcastStartedAt, now),
        spendTxid = timeline.txid,
        expectedAmountSats = ShrincsVaultState.mainnetSample.amountSats - ShrincsVaultState.MAINNET_FEE_SATS,
    )
}

/** The Liquid vault's screen on a made-up mainnet state: every button does nothing. */
@Composable
internal fun ShrincsMainnetSampleView(sample: ShrincsMainnetSamples.Sample, useBitcoinSymbol: Boolean = false, onClose: () -> Unit = {}) {
    ShrincsVaultView(
        vault = sample.vault,
        useBitcoinSymbol = useBitcoinSymbol,
        onClose = onClose,
        onMoveIn = {},
        way = sample.way,
        onSign = {},
        onCancel = {},
        onDone = {},
        onCopyTransactionId = {},
        onOpenLink = {},
    )
}
