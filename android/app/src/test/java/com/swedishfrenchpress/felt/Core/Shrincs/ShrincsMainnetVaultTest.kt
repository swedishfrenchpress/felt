package com.swedishfrenchpress.felt.Core.Shrincs

import android.content.SharedPreferences
import com.swedishfrenchpress.felt.Models.Chain.ChainBlock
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

    /** Liquid, in memory. */
    private class FakeChain : LiquidChain {
        val utxos = HashMap<String, List<LiquidEsplora.Utxo>>()
        val history = HashMap<String, List<LiquidEsplora.AddressTx>>()
        val heights = HashMap<String, Int>()
        val broadcasts = mutableListOf<String>()
        var refuseBroadcast = false

        override suspend fun utxos(address: String, network: LiquidNetwork) = utxos[address].orEmpty()
        override suspend fun addressTransactions(address: String, network: LiquidNetwork) = history[address].orEmpty()
        override suspend fun recentBlocks(network: LiquidNetwork) = emptyList<ChainBlock>()
        override suspend fun transactionHex(txid: String, network: LiquidNetwork) = "hex-of-$txid"
        override suspend fun transactionJson(txid: String, network: LiquidNetwork): String = throw LiquidEsplora.EsploraException("offline")
        override suspend fun confirmedHeight(txid: String, network: LiquidNetwork) = heights[txid]
        override suspend fun broadcast(rawHex: String, network: LiquidNetwork): String {
            if (refuseBroadcast) throw LiquidEsplora.EsploraException("Broadcast refused: test")
            broadcasts += rawHex
            return "txid-of-$rawHex"
        }
        override suspend fun requestFaucet(address: String): String = error("No faucet on mainnet")
    }

    /** SideSwap, answering from a script. */
    private class FakeSideSwap : SideSwapApi {
        val pegIns = mutableListOf<String>()
        val pegOuts = mutableListOf<String>()
        val statusAsked = mutableListOf<String>()
        var pegOutAnswers = ArrayDeque<SideSwapClient.PegTxStatus?>()
        var pegInAnswer: SideSwapClient.PegTxStatus? = null

        override suspend fun serverStatus() = SideSwapClient.ServerStatus(10_000, 25_000, 0.1, 0.1, 0.1)
        override suspend fun createPegIn(liquidReceiveAddress: String): SideSwapClient.PegOrder {
            pegIns += liquidReceiveAddress
            return SideSwapClient.PegOrder("in-${pegIns.size}", "bc1qpegin${pegIns.size}", liquidReceiveAddress, isPegIn = true, createdAtMillis = 1_000)
        }
        override suspend fun createPegOut(bitcoinReceiveAddress: String, blocks: Int): SideSwapClient.PegOrder {
            pegOuts += bitcoinReceiveAddress
            return SideSwapClient.PegOrder("out-${pegOuts.size}", "lq1qqpegout", bitcoinReceiveAddress, isPegIn = false, createdAtMillis = System.currentTimeMillis())
        }
        override suspend fun pegStatus(orderId: String, isPegIn: Boolean): SideSwapClient.PegStatus {
            statusAsked += orderId
            val entry = if (isPegIn) pegInAnswer else (if (pegOutAnswers.size > 1) pegOutAnswers.removeFirst() else pegOutAnswers.firstOrNull())
            return SideSwapClient.PegStatus(orderId, isPegIn, "addr", "recv", listOfNotNull(entry))
        }
    }

    /** The signer: what it was asked to pay, and a made-up spend. */
    private class FakeCore(private val staging: String, private val lookup: String, private val vault: String) : ShrincsCore {
        val spends = mutableListOf<Pair<Int, String>>()
        /** Each sweep: the coin's transaction hex, its output and the fee. */
        val sweeps = mutableListOf<Triple<String, Int, Long>>()
        /** Hidden amounts this phone's keys can read, by outpoint ("txid:vout"). */
        val hidden = HashMap<String, Long>()
        val unblinds = mutableListOf<String>()
        override val isAvailable = true
        override fun vaultInfo(seed: ByteArray, network: LiquidNetwork) =
            ShrincsVaultInfo("", "", "", "", cmr = "cmr", address = vault, stagingAddress = staging, stagingUnconfidentialAddress = lookup)
        override fun sweepStaging(seed: ByteArray, fundingTxHex: String, vout: Int, feeSats: Long, network: LiquidNetwork): ShrincsSweepResult {
            sweeps += Triple(fundingTxHex, vout, feeSats)
            return ShrincsSweepResult(txid = "sweep", rawHex = "sweep-raw", amountIn = 50_000, amountOut = 50_000 - feeSats, fee = feeSats, vsize = 1_364)
        }
        override fun unblindOutput(seed: ByteArray, txHex: String, vout: Int, network: LiquidNetwork): ShrincsUnblindResult {
            val outpoint = "${txHex.removePrefix("hex-of-")}:$vout"
            unblinds += outpoint
            return hidden[outpoint]?.let { ShrincsUnblindResult(value = it, isLbtc = true, confidential = true) }
                ?: ShrincsUnblindResult(value = 0, isLbtc = false, confidential = true)
        }
        override fun spend(
            seed: ByteArray,
            leafIndex: Int,
            fundingTxHex: String,
            vout: Int,
            destinationAddress: String,
            feeSats: Long,
            network: LiquidNetwork,
        ): ShrincsSpendResult {
            spends += leafIndex to destinationAddress
            return ShrincsSpendResult("spend", "spend-raw", 9_136, 36_544, 3_202, 6_000, 26_388_706, 38, List(64) { 1 })
        }
    }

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

    /** The phone's storage, in memory. */
    private class MemoryPrefs : SharedPreferences {
        val values = HashMap<String, Any?>()
        override fun getAll(): MutableMap<String, *> = values
        override fun getString(key: String, defValue: String?) = values[key] as? String ?: defValue
        override fun getStringSet(key: String, defValues: MutableSet<String>?) = defValues
        override fun getInt(key: String, defValue: Int) = values[key] as? Int ?: defValue
        override fun getLong(key: String, defValue: Long) = values[key] as? Long ?: defValue
        override fun getFloat(key: String, defValue: Float) = values[key] as? Float ?: defValue
        override fun getBoolean(key: String, defValue: Boolean) = values[key] as? Boolean ?: defValue
        override fun contains(key: String) = key in values
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            override fun putString(key: String, value: String?) = apply { values[key] = value }
            override fun putStringSet(key: String, values: MutableSet<String>?) = this
            override fun putInt(key: String, value: Int) = apply { values[key] = value }
            override fun putLong(key: String, value: Long) = apply { values[key] = value }
            override fun putFloat(key: String, value: Float) = apply { values[key] = value }
            override fun putBoolean(key: String, value: Boolean) = apply { values[key] = value }
            override fun remove(key: String) = apply { values.remove(key) }
            override fun clear() = apply { values.clear() }
            override fun commit() = true
            override fun apply() = Unit
        }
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
        // Its receipt keeps SideSwap's order after the open one is cleared.
        assertEquals("out-1", vault.receiptSideSwapOrderId("txid-of-spend-raw"))
    }

    @Test
    fun aMoveInsReceiptHasNoSideSwapOrder() = vault { vault ->
        // Moved in through SideSwap's peg-in and swept into the vault.
        vault.prepareMainnetMoveInAddress()
        chain.utxos[stagingLookup] = listOf(LiquidEsplora.Utxo("peg-in-payout", 1, value = null))
        vault.refresh()
        val sweep = vault.now.state.utxo!!.txid
        assertTrue(vault.now.isShrincsTransaction(sweep))
        // A move in keeps no timeline, so its receipt names no order, as on the iPhone.
        assertNull(vault.receiptSideSwapOrderId(sweep))
        // Nor does a payment that is not the vault's.
        assertNull(vault.receiptSideSwapOrderId("a bitcoin payment"))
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
    fun aMoveOutInItsLiquidBlockStaysPendingUntilSideSwapPays() {
        val order = SideSwapClient.PegOrder(
            orderId = "out-kept",
            pegAddress = "lq1qqpegout",
            receiveAddress = "bc1qwallet",
            isPegIn = false,
            createdAtMillis = System.currentTimeMillis() - 10 * 60_000L,
            spendTxid = "spend-kept",
            expectedAmountSats = 48_500,
        )
        prefs.values["shrincs.pegOut.mainnet.cmr"] = Json.encodeToString(SideSwapClient.PegOrder.serializer(), order)
        prefs.values["shrincs.nextLeaf.mainnet.cmr"] = 2
        chain.heights["spend-kept"] = 3_412_880
        val block = LiquidEsplora.TxStatus(confirmed = true, blockHeight = 3_412_880, blockTime = 1_765_000_000)
        chain.history[vaultAddress] = listOf(
            LiquidEsplora.AddressTx(
                txid = "spend-kept",
                fee = ShrincsVaultState.MAINNET_FEE_SATS,
                vin = listOf(
                    LiquidEsplora.AddressTx.Vin("deposit", 0, LiquidEsplora.AddressTx.Prevout(vaultAddress, 50_000)),
                ),
                vout = listOf(LiquidEsplora.AddressTx.Vout("lq1qqpegout", value = 48_500)),
                status = block,
            ),
            LiquidEsplora.AddressTx(
                txid = "deposit",
                vout = listOf(LiquidEsplora.AddressTx.Vout(vaultAddress, value = 50_000)),
                status = block.copy(blockHeight = 3_412_800),
            ),
        )
        sideSwap.pegOutAnswers = ArrayDeque(listOf(pegOutEntry("Processing", confs = 2)))
        vault { vault ->
            fun row() = vault.now.activity.transactions.single { it.id == "spend-kept" }
            // In Liquid's block, but SideSwap has not paid: still on its way.
            assertEquals(3_412_880L, row().confirmedHeight)
            assertEquals(TransactionStatus.Pending, row().status)
            assertEquals(TransactionStatus.Completed, vault.now.activity.transactions.single { it.id == "deposit" }.status)

            // SideSwap pays: the row is done as the move ends, with no further look at Liquid.
            sideSwap.pegOutAnswers = ArrayDeque(listOf(pegOutEntry("Done", confs = 2, payout = "btc-payout")))
            vault.snapshot.first { it.state.stage is ShrincsVaultState.Stage.Confirmed }
            assertEquals("btc-payout", vault.now.state.btcPayoutTxid)
            assertEquals(TransactionStatus.Completed, row().status)
        }
    }

    /** An older build's staging sweep, unconfirmed, with a hidden OP_RETURN balancer Liquid mainnet skips. */
    private fun stuckSweep(confirmed: Boolean = false, hiddenBalancer: Boolean = true) = LiquidEsplora.AddressTx(
        txid = "stuck-sweep",
        fee = 300,
        vin = listOf(LiquidEsplora.AddressTx.Vin("peg-in-payout", 1, LiquidEsplora.AddressTx.Prevout(stagingLookup, value = null))),
        vout = listOf(
            LiquidEsplora.AddressTx.Vout(vaultAddress, value = null),
            LiquidEsplora.AddressTx.Vout(type = "op_return", value = if (hiddenBalancer) null else 0),
            LiquidEsplora.AddressTx.Vout(type = "fee", value = 300),
        ),
        status = LiquidEsplora.TxStatus(confirmed = confirmed, blockHeight = if (confirmed) 3_412_700 else null),
    )

    @Test
    fun aStuckOlderStagingSweepIsReplacedAndTheMoveBuiltOnItCleared() {
        // A move out was sent from the stuck sweep's coin; SideSwap holds its order.
        val order = SideSwapClient.PegOrder(
            "out-stuck", "lq1qqpegout", "bc1qwallet", isPegIn = false, createdAtMillis = 1_000, spendTxid = "child-spend",
        )
        prefs.values["shrincs.pegOut.mainnet.cmr"] = Json.encodeToString(SideSwapClient.PegOrder.serializer(), order)
        prefs.values["shrincs.nextLeaf.mainnet.cmr"] = 2
        val childSpend = LiquidEsplora.AddressTx(
            txid = "child-spend",
            fee = ShrincsVaultState.MAINNET_FEE_SATS,
            vin = listOf(LiquidEsplora.AddressTx.Vin("stuck-sweep", 0, LiquidEsplora.AddressTx.Prevout(vaultAddress, value = null))),
            vout = listOf(LiquidEsplora.AddressTx.Vout("lq1qqpegout", value = 48_200)),
            status = LiquidEsplora.TxStatus(confirmed = false),
        )
        chain.history[stagingLookup] = listOf(stuckSweep())
        chain.history[vaultAddress] = listOf(childSpend, stuckSweep())
        vault { vault ->
            // Swept again from the same staging coin, paying more than the
            // stuck sweep and the spend on it together.
            val replacementFee = 300L + ShrincsVaultState.MAINNET_FEE_SATS + 300L
            assertEquals(listOf(Triple("hex-of-peg-in-payout", 1, replacementFee)), core.sweeps)
            assertEquals(listOf("sweep-raw"), chain.broadcasts)
            val state = vault.now.state
            assertEquals(ShrincsVaultState.Stage.Protected, state.stage)
            assertEquals(ShrincsVaultState.FundingUtxo("txid-of-sweep-raw", 0, 50_000 - replacementFee), state.utxo)
            assertEquals(50_000 - replacementFee, state.amountSats)
            // The spend left with the stuck sweep, and its order with it.
            assertNull(state.spendTxid)
            assertNull(vault.now.activePegOut)
            assertNull(prefs.values["shrincs.pegOut.mainnet.cmr"])
            assertNull(vault.now.sendProgress)
            // Its leaf signed once, so it stays spent.
            assertEquals(2, state.nextLeaf)
            assertNull(vault.now.errorMessage)

            // Replaced once only; the new coin's amount was kept from the sweep.
            chain.utxos[vaultAddress] = listOf(LiquidEsplora.Utxo("txid-of-sweep-raw", 0, value = null))
            vault.refresh()
            assertEquals(1, core.sweeps.size)
            assertEquals(ShrincsVaultState.Stage.Protected, vault.now.state.stage)
            assertEquals(50_000 - replacementFee, vault.now.state.amountSats)
            assertFalse("the kept amount needs no unblinding", "txid-of-sweep-raw:0" in core.unblinds)
        }
    }

    @Test
    fun aConfirmedSweepOrOneWithNoHiddenBalancerIsLeftAlone() {
        chain.history[stagingLookup] = listOf(stuckSweep(confirmed = true))
        vault { vault ->
            assertTrue(core.sweeps.isEmpty())
            chain.history[stagingLookup] = listOf(stuckSweep(hiddenBalancer = false))
            vault.refresh()
            assertTrue(core.sweeps.isEmpty())
            assertTrue(chain.broadcasts.isEmpty())
            assertNull(vault.now.errorMessage)
        }
    }

    @Test
    fun aStuckSweepThatCannotBeReplacedSaysSo() {
        chain.refuseBroadcast = true
        chain.history[stagingLookup] = listOf(stuckSweep())
        vault { vault ->
            assertEquals("Couldn't replace stuck sweep: Broadcast refused: test", vault.now.errorMessage)
            assertEquals(ShrincsVaultState.Stage.Empty, vault.now.state.stage)
        }
    }

    @Test
    fun hiddenAmountsInTheVaultsHistoryAreUnblindedBeforeItIsListed() {
        val block = LiquidEsplora.TxStatus(confirmed = true, blockHeight = 3_412_700, blockTime = 1_765_000_000)
        // A confidential sweep into the vault, and the spend that took it back
        // out; then another sweep, still in the vault.
        chain.history[vaultAddress] = listOf(
            LiquidEsplora.AddressTx(
                txid = "hidden-sweep-held",
                vout = listOf(LiquidEsplora.AddressTx.Vout(vaultAddress, value = null)),
                status = block.copy(blockHeight = 3_412_720),
            ),
            LiquidEsplora.AddressTx(
                txid = "spend-old",
                fee = ShrincsVaultState.MAINNET_FEE_SATS,
                vin = listOf(LiquidEsplora.AddressTx.Vin("hidden-sweep", 0, LiquidEsplora.AddressTx.Prevout(vaultAddress, value = null))),
                vout = listOf(LiquidEsplora.AddressTx.Vout("lq1qqpegout", value = 48_200)),
                status = block.copy(blockHeight = 3_412_710),
            ),
            LiquidEsplora.AddressTx(
                txid = "hidden-sweep",
                vout = listOf(
                    LiquidEsplora.AddressTx.Vout(vaultAddress, value = null),
                    LiquidEsplora.AddressTx.Vout(type = "fee", value = 300),
                ),
                status = block,
            ),
            // Someone else's hidden output: nothing this phone can read.
            LiquidEsplora.AddressTx(
                txid = "not-ours",
                vout = listOf(LiquidEsplora.AddressTx.Vout(vaultAddress, value = null)),
                status = block.copy(blockHeight = 3_412_690),
            ),
        )
        core.hidden["hidden-sweep:0"] = 49_700
        core.hidden["hidden-sweep-held:0"] = 31_000
        vault { vault ->
            val rows = vault.now.activity.transactions.associateBy { it.id }
            // The deposit is listed with what it put in, and the spend with what it paid out.
            assertEquals(49_700L, rows.getValue("hidden-sweep").amount)
            assertEquals(49_700L - ShrincsVaultState.MAINNET_FEE_SATS, rows.getValue("spend-old").amount)
            assertEquals(31_000L, rows.getValue("hidden-sweep-held").amount)
            assertFalse("a value it cannot read is no payment of the vault's", "not-ours" in rows)
            // Each value is unblinded once and kept.
            val asked = core.unblinds.count { it == "hidden-sweep:0" }
            vault.refresh()
            assertEquals(asked, core.unblinds.count { it == "hidden-sweep:0" })
        }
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
