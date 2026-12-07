package com.swedishfrenchpress.felt.Core

import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.Chain.ChainBlock
import com.swedishfrenchpress.felt.Models.WalletTransaction

/**
 * A made-up balance and history a debug build can be launched with, so the
 * screens can be looked at without any coins:
 * `am start -n <package>/.App.MainActivity --es felt.sampleActivity worst`.
 *
 * [Demo] is the kind data the screens were built against. The others are for
 * trying to break them: [Worst] is the largest and most awkward values a real
 * wallet can hold, [Empty] and [One] are a wallet with nothing and with a
 * single satoshi, and [Huge] is fifteen hundred payments.
 *
 * The wallet underneath is untouched. It is not synced while made-up data is
 * showing, nothing made up is saved, and stopping the app brings the real
 * balance and history back.
 */
enum class SampleActivity(val id: String) {
    Demo("demo"),
    Worst("worst"),
    Empty("empty"),
    One("one"),
    Huge("huge");

    companion object {
        fun fromId(id: String?): SampleActivity? {
            val wanted = id?.trim()?.lowercase() ?: return null
            if (wanted == "1") return Demo
            return entries.firstOrNull { it.id == wanted }
        }
    }
}

/** What a [SampleActivity] puts on screen. */
data class SampleWallet(
    val balanceSats: Long,
    val transactions: List<WalletTransaction>,
)

object SampleActivityData {
    /**
     * Every bitcoin there will ever be, in satoshis: the largest amount any
     * screen can be asked to show.
     */
    const val ALL_THE_BITCOIN = 2_099_999_997_690_000L

    private const val ADDRESS = "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"
    private const val TXID = "4a5e1e4baab89f3a32518a88c31bc87f618f76673e2cc77ab2127b7afdeda33b"

    /** The longest kind of address a wallet pays: Taproot, 62 characters. */
    internal const val TAPROOT_ADDRESS = "bc1p5cyxnuxmeuwuvkwfem96lqzszd02n6xdcjrs20cac6yqjjwudpxqkedrcr"
    private const val LEGACY_ADDRESS = "1BoatSLRHtKNngkdXEeobR76b53LETtpyT"
    private const val SCRIPT_ADDRESS = "3J98t1WpEZ73CNmQviecrnyiWrnqRhWNLy"

    /** 9 January 2009, the day of Bitcoin's second block. */
    internal const val FIRST_WEEK_OF_BITCOIN_MILLIS = 1_231_469_665_000L

    private const val SECOND = 1_000L
    private const val DAY = 86_400L * SECOND

    /** The newest blocks of a made-up chain, newest first: the tip four minutes ago. */
    fun blocks(nowMillis: Long, tip: Long = SAMPLE_TIP): List<ChainBlock> =
        listOf(4, 15, 23, 31, 40, 52).mapIndexed { index, minutes ->
            ChainBlock(tip - index, nowMillis - minutes * 60_000L)
        }

    /** The newest block in the samples. */
    const val SAMPLE_TIP = 978_929L

    fun wallet(sample: SampleActivity, nowMillis: Long): SampleWallet = when (sample) {
        SampleActivity.Demo -> SampleWallet(125_000L, demoRows(nowMillis))
        SampleActivity.Worst -> SampleWallet(ALL_THE_BITCOIN, worstRows(nowMillis))
        SampleActivity.Empty -> SampleWallet(0L, emptyList())
        SampleActivity.One -> SampleWallet(1L, listOf(oneSatoshi(nowMillis)))
        SampleActivity.Huge -> SampleWallet(123_456_789L, hugeRows(nowMillis))
    }.let { wallet -> wallet.copy(transactions = wallet.transactions.map { inBlock(it, nowMillis) }) }

    /**
     * A confirmed row's block on the made-up chain: one block for every ten
     * minutes since it was seen, counted back from the tip.
     */
    private fun inBlock(row: WalletTransaction, nowMillis: Long): WalletTransaction {
        if (row.isPending) return row
        val blocksAgo = ((nowMillis - row.dateEpochMillis) / (10 * 60_000L)).coerceAtLeast(0L)
        return row.copy(
            confirmedHeight = (SAMPLE_TIP - blocksAgo).coerceAtLeast(0L),
            confirmedAtMillis = row.dateEpochMillis,
        )
    }

    /** One of each row the wallet can show. */
    private fun demoRows(now: Long): List<WalletTransaction> = listOf(
        WalletTransaction(
            id = TXID, amount = 50_000L, type = TransactionType.Incoming,
            dateEpochMillis = now - 120 * SECOND, status = TransactionStatus.Pending, address = ADDRESS,
        ),
        WalletTransaction(
            id = "a" + TXID.drop(1), amount = 12_400L, type = TransactionType.Outgoing,
            dateEpochMillis = now - 600 * SECOND, status = TransactionStatus.Pending, fee = 705L, address = ADDRESS,
        ),
        WalletTransaction(
            id = TXID.reversed(), amount = 87_400L, type = TransactionType.Incoming,
            dateEpochMillis = now - DAY, status = TransactionStatus.Completed, address = ADDRESS,
        ),
        WalletTransaction(
            id = "b" + TXID.drop(1), amount = 21_000L, type = TransactionType.Outgoing,
            dateEpochMillis = now - 2 * DAY, status = TransactionStatus.Completed, fee = 420L, address = ADDRESS,
        ),
        WalletTransaction(
            id = "c" + TXID.drop(1), amount = 30_000L, type = TransactionType.Outgoing,
            dateEpochMillis = now - 3 * DAY, status = TransactionStatus.Completed, fee = 282L, address = ADDRESS,
            isSelfTransfer = true,
        ),
    )

    /**
     * The awkward values a real wallet can hold: the largest amount there is,
     * a fee far larger than its payment, a single satoshi, the longest kind
     * of address, an address that is missing, a block dated ahead of the
     * clock and one from the first week of Bitcoin.
     */
    private fun worstRows(now: Long): List<WalletTransaction> = listOf(
        WalletTransaction(
            id = id(1), amount = ALL_THE_BITCOIN, type = TransactionType.Incoming,
            dateEpochMillis = now - 30 * SECOND, status = TransactionStatus.Pending, address = ADDRESS,
        ),
        // Dust sent at a fee hundreds of times its size.
        WalletTransaction(
            id = id(2), amount = 546L, type = TransactionType.Outgoing,
            dateEpochMillis = now - 90 * SECOND, status = TransactionStatus.Pending, fee = 250_000L,
            address = TAPROOT_ADDRESS,
        ),
        // A block's time can run up to two hours ahead of the clock.
        WalletTransaction(
            id = id(3), amount = 1L, type = TransactionType.Incoming,
            dateEpochMillis = now + 5_400 * SECOND, status = TransactionStatus.Completed, address = ADDRESS,
        ),
        // No fee recorded.
        WalletTransaction(
            id = id(4), amount = 1_234_567_890_123_456L, type = TransactionType.Outgoing,
            dateEpochMillis = now - DAY, status = TransactionStatus.Completed, fee = 0L,
            address = LEGACY_ADDRESS,
        ),
        WalletTransaction(
            id = id(5), amount = ALL_THE_BITCOIN - 1L, type = TransactionType.Outgoing,
            dateEpochMillis = now - 3 * DAY, status = TransactionStatus.Completed, fee = 99_999_999L,
            address = null, isSelfTransfer = true,
        ),
        WalletTransaction(
            id = id(6), amount = 5_000_000_000L, type = TransactionType.Incoming,
            dateEpochMillis = FIRST_WEEK_OF_BITCOIN_MILLIS, status = TransactionStatus.Completed,
            address = SCRIPT_ADDRESS,
        ),
    )

    private fun oneSatoshi(now: Long) = WalletTransaction(
        id = id(7), amount = 1L, type = TransactionType.Incoming,
        dateEpochMillis = now - 60 * SECOND, status = TransactionStatus.Completed, address = ADDRESS,
    )

    /** Fifteen hundred payments over five years. */
    private fun hugeRows(now: Long): List<WalletTransaction> = List(1_500) { index ->
        val outgoing = index % 3 == 0
        WalletTransaction(
            id = id(100 + index),
            amount = 1_000L + (index * 7_919L) % 9_000_000L,
            type = if (outgoing) TransactionType.Outgoing else TransactionType.Incoming,
            dateEpochMillis = now - index * 105_000L * SECOND,
            status = if (index < 2) TransactionStatus.Pending else TransactionStatus.Completed,
            fee = if (outgoing) 141L + index % 900 else 0L,
            address = ADDRESS,
        )
    }

    /** A transaction ID's worth of hexadecimal, different for every [seed]. */
    private fun id(seed: Int): String =
        "%08x".format((seed * 2_654_435_761L) and 0xffff_ffffL).repeat(8)
}
