package com.swedishfrenchpress.felt.Core.Shrincs

import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Liquid vault's payments as Home and History list them, read from
 * Blockstream's list of the vault address's transactions (iOS
 * `applyAddressHistory`), and the receipt's rail built from Blockstream's
 * record.
 */
class ShrincsActivityTest {
    private val vault = "tex1pyphlnkuzm23uf6aam2fl3qu0hwqf4a7nrnpd9ma78qp8ntc2rzxsy5s0a3"
    private val faucet = ShrincsVaultState.FAUCET_RETURN_ADDRESS

    private fun status(height: Int?) = LiquidEsplora.TxStatus(
        confirmed = height != null,
        blockHeight = height,
        blockTime = height?.let { 1_700_000_000L + it },
    )

    private val deposit = LiquidEsplora.AddressTx(
        txid = "deposit",
        vout = listOf(
            LiquidEsplora.AddressTx.Vout(address = "tlq1someoneschange", value = 900_000),
            LiquidEsplora.AddressTx.Vout(address = vault, value = 100_000),
            LiquidEsplora.AddressTx.Vout(type = "fee", value = 250),
        ),
        status = status(2_738_388),
    )

    private val spend = LiquidEsplora.AddressTx(
        txid = "spend",
        fee = 5_000,
        vin = listOf(
            LiquidEsplora.AddressTx.Vin(txid = "deposit", vout = 1, prevout = LiquidEsplora.AddressTx.Prevout(address = vault, value = 100_000)),
        ),
        vout = listOf(
            LiquidEsplora.AddressTx.Vout(address = faucet, value = 95_000),
            LiquidEsplora.AddressTx.Vout(type = "fee", value = 5_000),
        ),
        status = status(null),
    )

    private fun read(
        vararg txs: LiquidEsplora.AddressTx,
        unblinded: Map<String, Long> = emptyMap(),
        awaitingPayout: String? = null,
    ) = ShrincsActivity.read(txs.toList(), vault, unblinded, defaultFee = 5_000, awaitingPayoutTxid = awaitingPayout) { 1_800_000_000_000L }

    private val spendInABlock = spend.copy(status = status(2_738_389))

    private fun ShrincsActivity.row(id: String) = transactions.single { it.id == id }

    @Test
    fun aDepositAndItsSpendAreListedNewestFirst() {
        val activity = read(deposit, spend)
        assertEquals(listOf("spend", "deposit"), activity.transactions.map { it.id })

        val out = activity.transactions.first()
        assertEquals(TransactionType.Outgoing, out.type)
        assertTrue("a spend reads as sent to yourself, as on the iPhone", out.isSelfTransfer)
        assertEquals(95_000L, out.amount)
        assertEquals(5_000L, out.fee)
        assertEquals(faucet, out.address)
        assertEquals(TransactionStatus.Pending, out.status)
        assertEquals("not yet in a block: the time it was first seen", 1_800_000_000_000L, out.dateEpochMillis)

        val into = activity.transactions.last()
        assertEquals(TransactionType.Incoming, into.type)
        assertFalse(into.isSelfTransfer)
        assertEquals("only what reached the vault", 100_000L, into.amount)
        assertEquals(vault, into.address)
        assertEquals(TransactionStatus.Completed, into.status)
        assertEquals(2_738_388L, into.confirmedHeight)
        assertEquals((1_700_000_000L + 2_738_388) * 1_000, into.confirmedAtMillis)

        assertEquals(setOf("spend"), activity.spendTxids)
        assertEquals(mapOf("deposit" to "spend"), activity.fundingToSpend)
    }

    @Test
    fun aMoveOutStaysPendingInItsBlockUntilSideSwapPaysItOut() {
        // Liquid has its block, but the bitcoin is still with SideSwap.
        val withSideSwap = read(deposit, spendInABlock, awaitingPayout = "spend")
        assertEquals(TransactionStatus.Pending, withSideSwap.row("spend").status)
        assertTrue(withSideSwap.row("spend").isPending)
        // The block is still the spend's own: the receipt's card shows it.
        assertEquals(2_738_389L, withSideSwap.row("spend").confirmedHeight)
        // Only the move SideSwap owes waits; the deposit it spent is settled.
        assertEquals(TransactionStatus.Completed, withSideSwap.row("deposit").status)
        // Not in a block yet: pending either way.
        assertEquals(TransactionStatus.Pending, read(deposit, spend, awaitingPayout = "spend").row("spend").status)
    }

    @Test
    fun aMoveOutIsDoneOnceSideSwapHasPaidItOut() {
        // Paid out: nothing is awaited, so its block settles it.
        val paid = read(deposit, spendInABlock, awaitingPayout = null)
        assertEquals(TransactionStatus.Completed, paid.row("spend").status)
        // An order still open for some other spend leaves this one settled.
        assertEquals(TransactionStatus.Completed, read(deposit, spendInABlock, awaitingPayout = "another spend").row("spend").status)
    }

    @Test
    fun aTestnetMoveOutIsDoneAtItsBlockWithNoSideSwapToWaitFor() {
        // Liquid Testnet pays the faucet: there is no payout, so nothing is awaited.
        val testnet = read(deposit, spendInABlock)
        assertEquals(TransactionStatus.Completed, testnet.row("spend").status)
        assertEquals(TransactionStatus.Pending, read(deposit, spend).row("spend").status)
    }

    @Test
    fun aHiddenValueIsReadFromWhatThisPhoneUnblinded() {
        val blinded = deposit.copy(vout = deposit.vout.map { it.copy(value = null) })
        assertTrue("nothing it can read is no payment of the vault's", read(blinded).transactions.isEmpty())
        assertEquals(100_000L, read(blinded, unblinded = mapOf("deposit:1" to 100_000L)).transactions.single().amount)
    }

    @Test
    fun theReceiptKnowsWhichSpendBlockstreamChecks() {
        val snapshot = ShrincsVaultSnapshot(state = ShrincsVaultState.loadingInitial, activity = read(deposit, spend))
        assertTrue(snapshot.isShrincsTransaction("deposit"))
        assertTrue(snapshot.isShrincsTransaction("spend"))
        assertFalse(snapshot.isShrincsTransaction("a bitcoin payment"))
        assertEquals("spend", snapshot.blockstreamSpendTxid("spend"))
        assertEquals("the deposit's receipt checks the spend that took it out", "spend", snapshot.blockstreamSpendTxid("deposit"))
        val stillIn = ShrincsVaultSnapshot(state = ShrincsVaultState.loadingInitial, activity = read(deposit))
        assertNull("a deposit still in the vault has nothing to check", stillIn.blockstreamSpendTxid("deposit"))
    }

    @Test
    fun theWalletsPaymentsAndTheVaultsAreOneListNewestFirst() {
        fun row(id: String, at: Long) = WalletTransaction(id, 1, TransactionType.Incoming, at, TransactionStatus.Completed)
        val wallet = listOf(row("b", 3), row("a", 1))
        assertEquals(listOf("b", "liquid", "a"), wallet.withLiquidVault(listOf(row("liquid", 2), row("b", 3))).map { it.id })
        assertEquals(wallet, wallet.withLiquidVault(emptyList()))
    }

    @Test
    fun aReceiptsRailIsReadFromBlockstreamsRecordWithNoTimes() {
        val check = BlockstreamEsploraCheck.liveTestnetSample
        val record = ShrincsMoveTimeline.record(check.txid, check)
        assertTrue(record.readAfterwards)
        assertFalse("no total for a move felt did not watch", record.showsTotal)
        assertTrue(record.steps.none { record.showsTime(it) })
        assertEquals("Read from Blockstream's Liquid API", record.doneLine(ShrincsMoveTimeline.Kind.Seen))
        assertEquals(check.witnessChecks, record.witnessChecks)
        assertEquals(check.confirmed, record.isFinished)

        val unanswered = ShrincsMoveTimeline.record("spend", null)
        assertNull(unanswered.seenAt)
        assertEquals("Couldn't reach Blockstream", unanswered.runningLine(ShrincsMoveTimeline.Kind.Seen, 0L, null, blockstreamUnreachable = true))
    }
}
