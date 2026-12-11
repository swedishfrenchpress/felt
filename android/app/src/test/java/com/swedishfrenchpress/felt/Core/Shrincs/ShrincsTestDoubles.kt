package com.swedishfrenchpress.felt.Core.Shrincs

import android.content.SharedPreferences
import com.swedishfrenchpress.felt.Models.Chain.ChainBlock

// Liquid, SideSwap, the signer and the phone's storage, answered in memory
// for the Liquid vault's tests: nothing here signs for real, reaches a
// network or opens an order with SideSwap.

/** Liquid, in memory. */
internal class FakeChain : LiquidChain {
    val utxos = HashMap<String, List<LiquidEsplora.Utxo>>()
    val history = HashMap<String, List<LiquidEsplora.AddressTx>>()
    val heights = HashMap<String, Int>()
    val broadcasts = mutableListOf<String>()
    var refuseBroadcast = false

    /** Blockstream cannot be reached: the vault's coins cannot be read. */
    var unreachable = false

    override suspend fun utxos(address: String, network: LiquidNetwork): List<LiquidEsplora.Utxo> {
        if (unreachable) throw LiquidEsplora.EsploraException("offline")
        return utxos[address].orEmpty()
    }
    override suspend fun addressTransactions(address: String, network: LiquidNetwork) = history[address].orEmpty()
    override suspend fun recentBlocks(network: LiquidNetwork) = emptyList<ChainBlock>()
    override suspend fun transactionHex(txid: String, network: LiquidNetwork) = "hex-of-$txid"
    /** The spends Blockstream was asked about, in order. */
    val jsonAsked = mutableListOf<String>()

    override suspend fun transactionJson(txid: String, network: LiquidNetwork): String {
        jsonAsked += txid
        throw LiquidEsplora.EsploraException("offline")
    }
    override suspend fun confirmedHeight(txid: String, network: LiquidNetwork) = heights[txid]
    override suspend fun broadcast(rawHex: String, network: LiquidNetwork): String {
        if (refuseBroadcast) throw LiquidEsplora.EsploraException("Broadcast refused: test")
        broadcasts += rawHex
        return "txid-of-$rawHex"
    }
    override suspend fun requestFaucet(address: String): String = error("No faucet on mainnet")
}

/** SideSwap, answering from a script. */
internal class FakeSideSwap : SideSwapApi {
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
internal class FakeCore(private val staging: String, private val lookup: String, private val vault: String) : ShrincsCore {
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

/** The phone's storage, in memory. */
internal class MemoryPrefs : SharedPreferences {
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
