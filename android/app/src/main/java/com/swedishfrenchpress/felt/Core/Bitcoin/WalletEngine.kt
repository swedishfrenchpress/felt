package com.swedishfrenchpress.felt.Core.Bitcoin

import com.swedishfrenchpress.felt.Models.Chain.ChainBlock
import kotlinx.serialization.Serializable

/**
 * The wallet underneath the app: one BIP84 wallet on one network, one SQLite
 * store and one Esplora server. Everything the app knows about the chain
 * comes through here, in types of its own, so nothing above this file
 * touches the Bitcoin Dev Kit.
 *
 * Every call runs off the main thread. Calls on the wallet and its store
 * never run two at a time, and neither do conversations with the server,
 * which take turns in the order they were asked for. Every applied update is
 * persisted before the call returns (PRODUCT.md, Wallet rules).
 *
 * The wallet is never held while the server is waited on: [close],
 * [deleteStoredWallets], [open], [snapshot] and [revealNextReceiveAddress]
 * answer at once whatever the server is doing. A call that was waiting for
 * the server when its wallet was closed ends there with
 * [WalletClosedException], and the answer it was owed is dropped: never
 * applied, never written.
 */
interface WalletEngine {
    /** A new 12-word seed phrase. */
    suspend fun generateMnemonic(): String

    /** Whether [mnemonic] is a valid BIP39 phrase, checksum included. */
    suspend fun isValidMnemonic(mnemonic: String): Boolean

    /**
     * Opens the wallet for [mnemonic] on [network], creating it when there is
     * none. A stored file that does not belong to this seed or network is
     * deleted and replaced, and the result says so.
     */
    suspend fun open(mnemonic: String, network: BitcoinNetwork, serverUrl: String): WalletOpenResult

    /** Closes the wallet and its store. Never waits for the server. */
    suspend fun close()

    /**
     * Removes the stored wallet of every network. The wallet must be closed.
     * On SHRINCSnet's side, its SHRINCS counters go too, so nothing named
     * after the wallet's key stays on the phone. Words restored later sign
     * the stateless way, which is always safe.
     */
    suspend fun deleteStoredWallets()

    /**
     * New words were just made in this app: their SHRINCS key has never
     * signed anywhere, so it may start counting, for compact signatures on
     * SHRINCSnet. Called once, at creation, on every network: the key is the
     * same whichever network the wallet is on when it first spends there.
     * Never for words restored or entered from elsewhere.
     */
    suspend fun registerFreshSeed(mnemonic: String) {}

    /** Points the open wallet at another Esplora server. */
    suspend fun setServer(serverUrl: String)

    /**
     * Whether an Esplora server answers at [serverUrl] and is on the open
     * wallet's own chain: its first block must be the one the wallet knows.
     * A server for another network (a Signet server offered to a Bitcoin
     * wallet) would feed the wallet a chain it cannot connect to its own, so
     * it is refused like one that does not answer.
     */
    suspend fun canReachServer(serverUrl: String): Boolean

    suspend fun snapshot(): WalletSnapshot

    /**
     * A scan of every address, with a stop gap of 20: a restore's, and
     * Settings' Rescan wallet. What it finds is not news, so nothing in it is
     * announced.
     */
    suspend fun fullScan(): WalletSyncResult

    /** A sync of the addresses the wallet has revealed so far. */
    suspend fun sync(): WalletSyncResult

    /** A sync of one receive address only, for the Receive tab's poll. */
    suspend fun syncReceiveAddress(index: Int): WalletSyncResult

    /**
     * Reveals the next receive address. Null while 20 or more revealed
     * addresses are unused, so the wallet never runs past the gap a restore
     * scans.
     */
    suspend fun revealNextReceiveAddress(): ReceiveAddress?

    /**
     * Reserves a receive address for a vault move-back and marks it used so
     * Receive never hands it out. Reveals a fresh address while fewer than 20
     * revealed addresses are unused; otherwise claims the lowest unused one so
     * the wallet stays inside the gap a restore scans.
     */
    suspend fun reserveReceiveAddress(): ReceiveAddress

    /**
     * Marks an external address as used in memory so Receive does not hand it
     * out (for a vault move-back destination kept across an app restart before
     * its spend is broadcast).
     */
    suspend fun markReceiveAddressUsed(address: String)

    /**
     * The newest blocks on the server's chain, newest first: their heights
     * and times, for the block confirmation card and Home's empty state.
     * Nothing in the question is about this wallet. Takes its turn with the
     * server like every other call; throws when the server does not answer.
     */
    suspend fun recentBlocks(): List<ChainBlock>

    /**
     * The payments waiting for a block, by fee rate, from the server's
     * mempool. Nothing in the question is about this wallet.
     */
    suspend fun mempoolHistogram(): MempoolHistogram

    /** The server's fee estimates as rates per speed; null when it has none. */
    suspend fun feeRates(serverUrl: String? = null): FeeRates?

    /**
     * Builds, without signing, the transaction [draft] describes at each
     * speed, so the review can show the exact fee of each. Replaces whatever
     * was prepared before.
     */
    suspend fun prepareSend(draft: SendDraft, rates: FeeRates): Map<FeeSpeed, SendPreparation>

    /** Signs and broadcasts once. See [SendOutcome] for what can come back. */
    suspend fun send(prepared: PreparedSend, fallbackServerUrl: String? = null): SendOutcome

    /**
     * The coin this wallet paid to a script outside it (a vault), from the
     * wallet's own record of its transactions, and the transaction that has
     * spent that coin since, if the wallet has seen one. The vault's spend
     * pays this wallet, so the wallet sees it like any payment in. Null when
     * the wallet knows of no payment to [script].
     */
    suspend fun coinPaying(script: ByteArray): ScriptCoin?

    /**
     * Every P2WSH coin in the wallet's known transactions, keyed by its
     * lowercase hex 34-byte `scriptPubKey`, along with the transaction that
     * spent it if the wallet has seen one. Used by vault discovery so scanning
     * past a gap reads the wallet's history in one pass.
     */
    suspend fun p2wshCoins(): Map<String, ScriptCoin>

    /**
     * The size in virtual bytes of a transaction the wallet knows, to work
     * out what it paid for each of them. Null for one it does not know.
     */
    suspend fun virtualSize(txid: String): Long?

    /**
     * Hands the server a transaction made outside the wallet: a vault's
     * spend. It pays this wallet, so once the server has it, it is taken into
     * the wallet's records as a payment on its way in. Sending the same
     * transaction again is harmless: a server that already has it says so,
     * and that counts as sent. See [RawBroadcastOutcome].
     */
    suspend fun broadcastRaw(
        transaction: ByteArray,
        expectedNetwork: BitcoinNetwork? = null,
        fallbackServerUrl: String? = null,
    ): RawBroadcastOutcome
}

/**
 * The wallet was closed, deleted or replaced while a call was waiting for its
 * turn or for the server. Whatever the server says now belongs to no wallet:
 * the engine drops it, and the caller shows nothing for it.
 */
class WalletClosedException : IllegalStateException("The wallet is not open.")

data class WalletOpenResult(
    /** The stored wallet did not match this seed or network, and was replaced. */
    val replacedStoredWallet: Boolean,
    /**
     * A new, empty store was made: there was none for this network, or the
     * one there was replaced. Unless the seed is brand new, its coins are
     * found only by a full scan (iOS `Opened.createdStore`).
     */
    val createdStore: Boolean,
)

data class ReceiveAddress(
    /** Position on the external keychain, `m/84'/coin'/0'/0/index`. */
    val index: Int,
    val address: String,
)

data class WalletSnapshot(
    /**
     * What can be spent now: confirmed coins plus our own unconfirmed change.
     * An incoming payment is not in here until its first confirmation.
     */
    val balanceSats: Long,
    val transactions: List<ChainTransaction>,
    /** The next unused receive address: the lowest one nobody has paid. */
    val receiveAddress: ReceiveAddress,
    val canRevealReceiveAddress: Boolean,
    /**
     * Every revealed receive address nobody has paid yet, lowest first, so
     * the wallet can tell whether the one "Use new address" gave is still
     * unpaid.
     */
    val unusedReceiveAddresses: List<ReceiveAddress>,
    /**
     * On SHRINCSnet: the address, the signing counter, and what SHRINCS put
     * into each transaction. Null on every other network.
     */
    val shrincs: ShrincsWalletDetails? = null,
)

data class WalletSyncResult(
    val snapshot: WalletSnapshot,
    /** Incoming payments this update confirmed, for the home arrival. */
    val confirmedReceipts: List<ConfirmedReceipt>,
)

data class ConfirmedReceipt(val txid: String, val amountSats: Long)

/** Who an output pays, as far as this wallet can tell. */
@Serializable
enum class OutputOwner {
    /** One of our receive addresses. */
    Receive,

    /** One of our change addresses. */
    Change,

    /** Somebody else. */
    Other,
}

@Serializable
data class ChainOutput(
    val valueSats: Long,
    /** Null for an output with no address form, such as OP_RETURN. */
    val address: String?,
    val owner: OutputOwner,
    /** The receive keychain index, for an output that is [OutputOwner.Receive]. */
    val receiveIndex: Int? = null,
)

/** One transaction as the wallet engine sees it. */
@Serializable
data class ChainTransaction(
    val txid: String,
    /** The total of our coins this transaction spends. */
    val sentSats: Long,
    /** The total it pays to our addresses, change included. */
    val receivedSats: Long,
    /** Null when the inputs are not ours and the fee cannot be known. */
    val feeSats: Long?,
    val isConfirmed: Boolean,
    /** The time of its block, once it is in one. */
    val confirmationTimeSeconds: Long?,
    /** The height of its block, once it is in one. */
    val confirmationHeight: Long? = null,
    /** When it was last seen waiting in the mempool. */
    val lastSeenSeconds: Long?,
    val outputs: List<ChainOutput>,
)

sealed interface SendAmount {
    data class Exact(val sats: Long) : SendAmount

    /** Everything spendable, less the fee. */
    data object Max : SendAmount
}

data class SendDraft(val address: String, val amount: SendAmount)

/** A transaction built and ready to sign. */
data class PreparedSend(
    /** Names the unsigned transaction the engine is holding. */
    val id: Long,
    val address: String,
    /** What the recipient gets. */
    val amountSats: Long,
    /** The exact fee of this transaction. */
    val feeSats: Long,
) {
    val totalSats: Long get() = amountSats + feeSats

    /**
     * True when the fee is unusually high relative to the amount being sent
     * (more than 10% of the payment and at least 5,000 sat) or in absolute
     * terms (100,000 sat or more), so Review surfaces a clear caution.
     */
    val hasUnusuallyHighFee: Boolean
        get() {
            if (feeSats <= 0L) return false
            if (feeSats >= 100_000L) return true
            if (amountSats <= 0L || feeSats < 5_000L) return false
            return feeSats > Long.MAX_VALUE / 10L || feeSats * 10L > amountSats
        }
}

sealed interface SendPreparation {
    data class Ready(val prepared: PreparedSend) : SendPreparation
    data class Failed(val reason: SendProblem) : SendPreparation
}

enum class SendProblem(val message: String) {
    InsufficientFunds("Not enough bitcoin to cover the network fee"),
    Dust("Amount is too small to send"),
    WrongNetwork(BitcoinRequestCopy.WrongNetwork),
    InvalidAddress(BitcoinRequestCopy.NotBitcoin),
    Other("Couldn't prepare this payment. Try again in a moment."),

    /** The wallet closed while the payment was being built (iOS `notInitialized`). */
    NotReady("The wallet isn't ready yet. Try again in a moment."),

    /**
     * On SHRINCSnet a payment is built from a look at the chain, so building
     * one can fail for want of the server (iOS `serverUnreachable`). Review
     * treats it as the fees not being there, and offers Try Again.
     */
    ServerUnreachable("Couldn't reach the server. Try again in a moment."),
}

sealed interface SendOutcome {
    /** The server took the transaction and the wallet now holds it. */
    data class Sent(val txid: String) : SendOutcome

    /** The server refused it, or it never left this phone. Nothing was spent. */
    data class Failed(val reason: SendFailure) : SendOutcome

    /**
     * The broadcast went out, nothing came back that says whether it
     * arrived, and the server did not show the transaction when asked. The
     * wallet holds it as pending so its coins cannot be spent a second time;
     * a later sync settles what happened.
     */
    data class Unconfirmed(val txid: String) : SendOutcome
}

/** A coin the wallet paid to a script that is not its own, such as a vault. */
data class ScriptCoin(
    val txid: String,
    val vout: Int,
    val amountSats: Long,
    /** The payment that made the coin is in a block. */
    val isConfirmed: Boolean,
    /** The transaction that spends the coin, once the wallet has seen one. */
    val spentBy: String? = null,
    val isSpendConfirmed: Boolean = false,
)

/** What became of a transaction made outside the wallet that was handed to the server. */
sealed interface RawBroadcastOutcome {
    /** The server has the transaction, and the wallet now holds it as a payment on its way in. */
    data class Sent(val txid: String) : RawBroadcastOutcome

    /** The server answered with a refusal, or the bytes are no transaction. Nothing was sent. */
    data object Rejected : RawBroadcastOutcome

    /**
     * Nothing came back that says whether it arrived, and the server did not
     * show the transaction when asked: it may never have left this phone.
     * Unlike a payment the wallet signed, it is not put into the wallet's
     * records. Nothing can be spent a second time by leaving it out, because
     * whoever made the transaction still has its bytes and sends the same
     * ones again; and if it did arrive, the next sync finds it, as it pays
     * this wallet.
     */
    data object Unknown : RawBroadcastOutcome
}

enum class SendFailure {
    /** The review went stale: the prepared transaction is gone. */
    Expired,
    Signing,

    /** The server answered the broadcast with a refusal. */
    Rejected,
}

/**
 * What a failed broadcast call says about the payment. Only a 4xx answer is
 * the server refusing the transaction. Anything else (no answer, a gateway
 * error) says nothing about whether it arrived.
 */
enum class BroadcastFailure {
    /** A refusal that says the server has the transaction already: sent. */
    AlreadyKnown,
    Rejected,
    Unknown;

    companion object {
        /** [status] and [message] are the server's HTTP answer, null when there was none. */
        fun of(status: Int?, message: String?): BroadcastFailure {
            if (status == null || status !in 400..499) return Unknown
            // Request Timeout (408) and Too Many Requests (429) do not prove
            // the transaction was rejected; check the server and hold as pending.
            if (status == 408 || status == 429) return Unknown
            val text = message.orEmpty().lowercase()
            val known = listOf("already in block chain", "already-in-mempool", "already-known", "already known")
            return if (known.any { it in text }) AlreadyKnown else Rejected
        }
    }
}
