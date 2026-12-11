package com.swedishfrenchpress.felt.Core.Shrincs

import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import kotlin.coroutines.EmptyCoroutineContext

/**
 * The Liquid vault on Bitcoin's main network, end to end, with Liquid,
 * SideSwap, the signer and the wallet answered by fakes: nothing here signs
 * for real, reaches a network or opens an order with SideSwap.
 */
class ShrincsMainnetVaultTest {
    private val words = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
    private val vaultAddress = "ex1pvault"
    private val staging = "lq1qqstaging"
    private val stagingLookup = "ex1qstaging"

    /** The wallet: one address for SideSwap's payout, and what it sent. */
    private class FakeWallet : ShrincsWalletLink {
        val kept = mutableListOf<String>()
        var syncs = 0
        val payments = mutableListOf<WalletTransaction>()
        override suspend fun moveBackAddress() = "bc1qwallet"
        override suspend fun keepAddress(address: String) {
            kept += address
        }
        override suspend fun sync() {
            syncs++
        }
        override fun paymentTo(address: String) = payments.firstOrNull { it.address == address }
    }

    private val chain = FakeChain()
    private val sideSwap = FakeSideSwap()
    private val core = FakeCore(staging, stagingLookup, vaultAddress)
    private val wallet = FakeWallet()
    private val prefs = MemoryPrefs()

    private fun pegOutEntry(state: String, confs: Int = 0, payout: String? = null) = SideSwapClient.PegTxStatus(
        txHash = "txid-of-spend-raw",
        amount = 48_500,
        payout = payout?.let { 47_900L },
        payoutTxid = payout,
        txState = state,
        detectedConfs = confs,
        totalConfs = 2,
    )

    /** Runs [body] with a mainnet vault opened on the fakes; its loops stop with the test. */
    private fun vault(body: suspend CoroutineScope.(ShrincsVaultController) -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job())
        val controller = ShrincsVaultController(
            prefs = prefs,
            scope = scope,
            signerContext = EmptyCoroutineContext,
            chain = chain,
            sideSwap = sideSwap,
            core = core,
            pause = { delay(1) },
        )
        controller.link(wallet)
        try {
            withTimeout(10_000) {
                controller.open(words, LiquidNetwork.Mainnet)
                body(controller)
            }
        } finally {
            scope.cancel()
        }
    }

    private val ShrincsVaultController.now get() = snapshot.value

    @Test
    fun aWalletOnBitcoinOpensTheVaultOnLiquidMainnet() = vault { vault ->
        val state = vault.now.state
        assertEquals(LiquidNetwork.Mainnet, state.network)
        assertEquals("Liquid", state.networkLabel)
        assertEquals(ShrincsVaultState.MAINNET_FEE_SATS, state.feeSats)
        assertEquals(staging, state.stagingAddress)
        assertEquals(ShrincsVaultState.Stage.Empty, state.stage)
        assertEquals(30_000L, vault.now.minimumMoveInSats)
    }

    @Test
    fun movingInAsksSideSwapForAPegInToTheStagingAddressOnce() = vault { vault ->
        val address = vault.prepareMainnetMoveInAddress()
        assertEquals("bc1qpegin1", address)
        assertEquals(listOf(staging), sideSwap.pegIns)
        // Asked again, the open order is used.
        assertEquals("bc1qpegin1", vault.prepareMainnetMoveInAddress())
        assertEquals(1, sideSwap.pegIns.size)
        // Kept on this phone, by vault and network.
        assertNotNull(prefs.values["shrincs.pegIn.mainnet.cmr"])

        // Send names it the vault and holds it to the minimum.
        val snapshot = vault.now
        assertTrue(snapshot.isPegInAddress("bc1qpegin1"))
        assertFalse(snapshot.isPegInAddress("bc1qsomeoneelse"))
        val format: (Long) -> String = { "$it sat" }
        assertEquals("The vault takes 30000 sat or more", snapshot.sendNote("bc1qpegin1", 20_000, format))
        assertNull(snapshot.sendNote("bc1qpegin1", 30_000, format))
        assertNull(snapshot.sendNote("bc1qsomeoneelse", 1_000, format))
        assertFalse(snapshot.allowsPayment("bc1qpegin1", 29_999))
        assertTrue(snapshot.allowsPayment("bc1qpegin1", 30_000))
        assertTrue(snapshot.allowsPayment("bc1qsomeoneelse", 1))
    }

    @Test
    fun theWalletsPaymentToSideSwapIsTheMoveInOnItsWay() = vault { vault ->
        vault.prepareMainnetMoveInAddress()
        wallet.payments += WalletTransaction(
            id = "btc-pay",
            amount = 40_000,
            type = TransactionType.Outgoing,
            dateEpochMillis = 2_000,
            status = TransactionStatus.Pending,
            address = "bc1qpegin1",
        )
        vault.refresh()
        assertEquals(ShrincsVaultState.Stage.Funding, vault.now.state.stage)
        assertEquals(40_000L, vault.now.state.amountSats)
        assertEquals("Confirming on Bitcoin (0/2)", vault.now.fundingStatusText)
        assertEquals(2_000L, vault.now.fundingStartedAtMillis)
        // A second move in waits for this one.
        assertEquals(ShrincsVaultSnapshot.ALREADY_HOLDS, vault.now.sendNote("bc1qpegin1", 40_000) { "$it" })

        // SideSwap's own word takes over once it has seen the payment.
        sideSwap.pegInAnswer = SideSwapClient.PegTxStatus("btc-pay", 40_000, txState = "Detected", detectedConfs = 1, totalConfs = 2)
        vault.refresh()
        assertEquals("Confirming on Bitcoin (1/2)", vault.now.fundingStatusText)
    }

    @Test
    fun lBtcAtTheStagingAddressIsSweptIntoTheVault() = vault { vault ->
        vault.prepareMainnetMoveInAddress()
        chain.utxos[stagingLookup] = listOf(LiquidEsplora.Utxo("peg-in-payout", 1, value = null))
        vault.refresh()
        assertEquals(listOf("sweep-raw"), chain.broadcasts)
        val state = vault.now.state
        assertEquals(ShrincsVaultState.Stage.Protected, state.stage)
        assertEquals(50_000L - ShrincsVaultState.STAGING_SWEEP_FEE_SATS, state.amountSats)
        assertEquals("txid-of-sweep-raw", state.utxo?.txid)
        // The peg-in has landed: its order is cleared.
        assertNull(vault.now.activePegIn)
        assertNull(prefs.values["shrincs.pegIn.mainnet.cmr"])
        // Swept once only.
        vault.refresh()
        assertEquals(1, chain.broadcasts.size)
    }

    @Test
    fun tooLittleToMoveBackIsRefusedBeforeAnythingIsAsked() = vault { vault ->
        chain.utxos[vaultAddress] = listOf(LiquidEsplora.Utxo("in", 0, value = 26_000))
        vault.refresh()
        vault.signAndMoveBack(reduceMotion = true)
        assertEquals(ShrincsVaultState.Stage.Protected, vault.now.state.stage)
        val grouped = { value: Long -> "%,d".format(Locale.getDefault(), value) }
        assertEquals(
            "Vault balance (${grouped(26_000)} sat) is below SideSwap's ${grouped(25_000)} sat peg-out minimum after fees.",
            vault.now.errorMessage,
        )
        assertTrue(sideSwap.pegOuts.isEmpty())
        assertTrue(core.spends.isEmpty())
    }

    @Test
    fun movingBackPaysSideSwapAndFollowsTheMoveUntilTheBitcoinIsBack() = vault { vault ->
        chain.utxos[vaultAddress] = listOf(LiquidEsplora.Utxo("in", 0, value = 50_000))
        vault.refresh()
        assertEquals(ShrincsVaultState.Stage.Protected, vault.now.state.stage)
        sideSwap.pegOutAnswers = ArrayDeque(
            listOf(pegOutEntry("Detected", confs = 1), pegOutEntry("Processing", confs = 2), pegOutEntry("Done", confs = 2, payout = "btc-payout")),
        )
        chain.heights["txid-of-spend-raw"] = 3_412_880

        vault.signAndMoveBack(reduceMotion = true)
        vault.snapshot.first { it.state.stage is ShrincsVaultState.Stage.Confirmed }
        // The wallet is asked to look for the payout as the move ends.
        while (wallet.syncs == 0) delay(1)
        val confirmed = vault.now

        // SideSwap was asked to pay the wallet's own address, and the vault's spend paid SideSwap.
        assertEquals(listOf("bc1qwallet"), sideSwap.pegOuts)
        assertEquals(listOf(1 to "lq1qqpegout"), core.spends)
        assertEquals(listOf("spend-raw"), chain.broadcasts)
        // The leaf is spent, and kept spent.
        assertEquals(2, confirmed.state.nextLeaf)
        assertEquals(2, prefs.values["shrincs.nextLeaf.mainnet.cmr"])
        // The bitcoin is back: the order is cleared and the wallet looks for it.
        assertEquals("btc-payout", confirmed.state.btcPayoutTxid)
        assertEquals(47_900L, confirmed.state.btcPayoutSats)
        assertNull(confirmed.activePegOut)
        assertNull(prefs.values["shrincs.pegOut.mainnet.cmr"])
        assertEquals(1, wallet.syncs)
        assertFalse(confirmed.hasOpenPegOut)
        // The timeline is the swap's, with its order and every step.
        val timeline = confirmed.moveTimeline!!
        assertTrue(timeline.swap)
        assertEquals("out-1", timeline.sideSwapOrderId)
        assertEquals(3_412_880, timeline.blockHeight)
        assertNotNull(timeline.sideSwapBlocksAt)
        assertEquals("btc-payout", timeline.payoutTxid)
        assertEquals(confirmed.moveTimeline, vault.timeline("txid-of-spend-raw"))
        // What moved back is what the amount shows until Done.
        assertEquals(50_000L - ShrincsVaultState.MAINNET_FEE_SATS, confirmed.shownSats)
    }

    @Test
    fun aMoveStillWithSideSwapIsFollowedAfterARestart() {
        // Sent before the app closed: the order kept with its spend.
        val order = SideSwapClient.PegOrder(
            orderId = "out-kept",
            pegAddress = "lq1qqpegout",
            receiveAddress = "bc1qwallet",
            isPegIn = false,
            createdAtMillis = System.currentTimeMillis() - 50 * 60_000L,
            spendTxid = "spend-kept",
            expectedAmountSats = 48_500,
        )
        prefs.values["shrincs.pegOut.mainnet.cmr"] = Json.encodeToString(SideSwapClient.PegOrder.serializer(), order)
        prefs.values["shrincs.nextLeaf.mainnet.cmr"] = 2
        chain.heights["spend-kept"] = 3_412_880
        sideSwap.pegOutAnswers = ArrayDeque(listOf(pegOutEntry("Processing", confs = 2)))
        vault { vault ->
            val snapshot = vault.now
            assertEquals(ShrincsVaultState.Stage.Confirming(ShrincsPath.Stateful(1)), snapshot.state.stage)
            assertEquals("spend-kept", snapshot.state.spendTxid)
            assertEquals(3_412_880, snapshot.state.confirmedHeight)
            assertEquals(48_500L, snapshot.shownSats)
            assertEquals("Sending back to your wallet", snapshot.pegOutStatusText)
            assertTrue(snapshot.sendProgress!!.isPayingOut)
            // Picked up partway, with the order the support asks for.
            val timeline = snapshot.moveTimeline!!
            assertNotNull(timeline.resumedAt)
            assertEquals("out-kept", timeline.sideSwapOrderId)
            assertEquals("out-kept", snapshot.sideSwapOrderId("spend-kept"))
            // SideSwap still owes the wallet: its address stays out of Receive.
            assertEquals(listOf("bc1qwallet"), wallet.kept)
            assertTrue(snapshot.hasOpenPegOut)
            assertTrue(vault.isWaitingOnNetwork)
        }
    }

    @Test
    fun aPullAsksBlockstreamAboutTheSentSpendAgain() {
        val order = SideSwapClient.PegOrder(
            orderId = "out-kept",
            pegAddress = "lq1qqpegout",
            receiveAddress = "bc1qwallet",
            isPegIn = false,
            createdAtMillis = System.currentTimeMillis() - 50 * 60_000L,
            spendTxid = "spend-kept",
            expectedAmountSats = 48_500,
        )
        prefs.values["shrincs.pegOut.mainnet.cmr"] = Json.encodeToString(SideSwapClient.PegOrder.serializer(), order)
        prefs.values["shrincs.nextLeaf.mainnet.cmr"] = 2
        sideSwap.pegOutAnswers = ArrayDeque(listOf(pegOutEntry("Processing", confs = 2)))
        vault { vault ->
            val asked = chain.jsonAsked.size
            vault.refreshBlockstreamCheck()
            // Asked once more, and the pull waited for the answer.
            assertEquals(asked + 1, chain.jsonAsked.size)
            assertEquals("spend-kept", chain.jsonAsked.last())
            assertTrue(vault.now.blockstreamUnreachable)
            assertFalse(vault.now.isLookingUpBlockstream)
        }
    }

    @Test
    fun aPullBeforeAnySpendAsksBlockstreamNothing() = vault { vault ->
        vault.refreshBlockstreamCheck()
        assertTrue(chain.jsonAsked.isEmpty())
    }

    @Test
    fun aNoFromSideSwapKeepsTheOrderOpenAndSaysSo() {
        val order = SideSwapClient.PegOrder("out-small", "lq1qqpegout", "bc1qwallet", isPegIn = false, createdAtMillis = 1_000, spendTxid = "spend-small")
        prefs.values["shrincs.pegOut.mainnet.cmr"] = Json.encodeToString(SideSwapClient.PegOrder.serializer(), order)
        sideSwap.pegOutAnswers = ArrayDeque(listOf(pegOutEntry(SideSwapPegs.NOT_PAID_STATE, confs = 2)))
        vault { vault ->
            val snapshot = vault.now
            assertTrue(snapshot.moveTimeline!!.sideSwapFailed)
            assertTrue(snapshot.state.stage is ShrincsVaultState.Stage.Confirming)
            assertEquals("Amount below minimum", snapshot.pegOutStatusText)
            // The order stays open: the vault keeps saying the bitcoin is with SideSwap.
            assertNotNull(prefs.values["shrincs.pegOut.mainnet.cmr"])
        }
    }

    @Test
    fun aSpendThatWasNotSentGivesUpItsOrderButNeverItsLeaf() = vault { vault ->
        chain.utxos[vaultAddress] = listOf(LiquidEsplora.Utxo("in", 0, value = 50_000))
        vault.refresh()
        chain.refuseBroadcast = true
        vault.signAndMoveBack(reduceMotion = true)
        val back = vault.snapshot.first { it.errorMessage != null }
        assertEquals("Broadcast refused: test", back.errorMessage)
        assertEquals(ShrincsVaultState.Stage.Protected, back.state.stage)
        // The order nothing paid is gone; the leaf that signed stays spent.
        assertNull(back.activePegOut)
        assertNull(prefs.values["shrincs.pegOut.mainnet.cmr"])
        assertEquals(2, back.state.nextLeaf)
        assertEquals(2, prefs.values["shrincs.nextLeaf.mainnet.cmr"])
    }
}
