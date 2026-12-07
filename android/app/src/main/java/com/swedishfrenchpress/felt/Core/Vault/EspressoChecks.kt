package com.swedishfrenchpress.felt.Core.Vault

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.Protocols.StorageKeys
import com.swedishfrenchpress.felt.Core.WalletCache

/**
 * What Espresso's list says about this wallet's vaults, for the vault screen
 * and for the receipts of the payments into and out of a vault.
 *
 * Espresso can only check a vault once its bitcoin moves back out: a vault's
 * lock is written out on the chain only when it is spent, so until then no
 * one can inspect it, Espresso included. So the list is downloaded only
 * while a vault's spend is in a block and not yet found in it, and only
 * while someone is looking at that vault or its receipt. Once found, the
 * result is kept on the phone and never downloaded again.
 *
 * Bitcoin's main network only: Espresso lists nothing else.
 *
 * The same as `EspressoChecks` in the iPhone app, which is the specification.
 * Called from the main thread, as the iPhone's is from its main actor.
 */
class EspressoChecks(
    private val store: EspressoStore,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val load: EspressoLoader = EspressoLoader.Http,
    /** Where the list, about a megabyte of JSON, is read: off the main thread. */
    private val decodeContext: CoroutineContext = Dispatchers.Default,
) {
    /** What a vault's spend or the payment into it shows. */
    sealed interface State {
        /** The spend is on its way and not in a block yet. */
        data object WaitingForBlock : State

        /** The spend is in a block and has not been compared with the list yet. */
        data object Looking : State

        /**
         * The spend is in a block and was not in the list it was compared with.
         * [lookedAtMillis]: when that copy of the list was read.
         * [scannedPast]: the list had read past its block.
         * [unreachable]: the last try to read the list failed.
         */
        data class NotListed(val lookedAtMillis: Long?, val scannedPast: Boolean, val unreachable: Boolean) : State

        data class Checked(val check: EspressoCheck) : State
    }

    /** One vault of this wallet, from the payment in to the spend out. */
    @Serializable
    data class Vault(
        val funding: String,
        val spend: String,
        val spendConfirmed: Boolean,
        val spendHeight: Long? = null,
        val check: EspressoCheck? = null,
    )

    /** Everything the screens read, published as one value. */
    data class Snapshot(
        /** This wallet's vaults with a spend. Empty off the main network. */
        val vaults: List<Vault> = emptyList(),
        val isLooking: Boolean = false,
        /** When the list was last asked for, whatever came of it. */
        val lookedAtMillis: Long? = null,
        val unreachable: Boolean = false,
        /**
         * For each spend, when the copy of the list it was last compared with
         * was read. A spend is never said to be missing from a list nobody
         * compared it with.
         */
        val comparedAtMillis: Map<String, Long> = emptyMap(),
        /** Spends the list was read past without holding them. */
        val scannedPast: Set<String> = emptySet(),
    ) {
        /**
         * What a transaction of this wallet shows, or null for one that is not
         * a vault's, and for the payment into a vault Espresso cannot see yet.
         */
        fun state(transaction: String): State? {
            val vault = vaults.firstOrNull { it.spend == transaction }
            if (vault != null) {
                vault.check?.let { return State.Checked(it) }
                if (!vault.spendConfirmed) return State.WaitingForBlock
                val compared = comparedAtMillis[transaction]
                    // Never compared: still looking, unless the list could not be had.
                    ?: return if (unreachable && !isLooking) {
                        State.NotListed(lookedAtMillis, scannedPast = false, unreachable = true)
                    } else {
                        State.Looking
                    }
                return State.NotListed(compared, scannedPast = transaction in scannedPast, unreachable = unreachable)
            }
            // The payment in shows the check only once Espresso has it: before
            // the spend, there is nothing of the vault for anyone to check.
            return vaults.firstOrNull { it.funding == transaction }?.check?.let { State.Checked(it) }
        }

        /** True while some vault's spend is in a block and not yet found. */
        val hasSomethingToLookUp: Boolean
            get() = vaults.any { it.check == null && it.spendConfirmed }

        /** True while a spend in a block has never been compared with the list. */
        internal val hasUncomparedSpend: Boolean
            get() = vaults.any { it.check == null && it.spendConfirmed && comparedAtMillis[it.spend] == null }
    }

    private val mutable = MutableStateFlow(Snapshot())

    /** What the screens draw from. */
    val snapshot: StateFlow<Snapshot> = mutable.asStateFlow()

    private var owner: String? = null

    /** Changes with each wallet, so a read started for one wallet never touches another's. */
    private var generation = 0

    /**
     * The list's version tag and its contents from the last read: an
     * unchanged list is not downloaded again, and is still compared with a
     * spend that came into a block since.
     */
    private var etag: String? = null
    private var lastIndex: EspressoIndex? = null

    /** What a transaction of this wallet shows now. See [Snapshot.state]. */
    fun state(transaction: String): State? = mutable.value.state(transaction)

    val isLooking: Boolean get() = mutable.value.isLooking

    val hasSomethingToLookUp: Boolean get() = mutable.value.hasSomethingToLookUp

    // region Whose vaults

    /**
     * Follows one wallet on one network: [owner] tells one wallet's records
     * from another's. Anything but Bitcoin's main network has nothing here.
     */
    fun use(owner: String?, network: BitcoinNetwork) {
        val next = if (network == BitcoinNetwork.Bitcoin) owner else null
        if (next == this.owner) return
        this.owner = next
        generation += 1
        etag = null
        lastIndex = null
        mutable.value = Snapshot(vaults = next?.let(::read) ?: emptyList())
    }

    /** True while a wallet on Bitcoin's main network is followed. */
    val isFollowing: Boolean get() = owner != null

    /** A vault whose bitcoin has moved, or is moving, back out. */
    fun watch(funding: String, spend: String, spendConfirmed: Boolean, spendHeight: Long?) {
        if (owner == null) return
        val vaults = mutable.value.vaults
        val index = vaults.indexOfFirst { it.spend == spend }
        val next = if (index >= 0) {
            val known = vaults[index]
            val vault = known.copy(
                funding = funding,
                spendConfirmed = spendConfirmed,
                spendHeight = spendHeight ?: known.spendHeight,
            )
            if (vault == known) return
            vaults.toMutableList().also { it[index] = vault }
        } else {
            vaults + Vault(funding = funding, spend = spend, spendConfirmed = spendConfirmed, spendHeight = spendHeight)
        }
        mutable.update { it.copy(vaults = next) }
        save()
    }

    // endregion

    // region Reading the list

    /**
     * Reads Espresso's list for any vault spend not found in it yet. At most
     * once a minute, unless [force] (Look again) or a spend has never been
     * compared with it. An unchanged list is not downloaded again.
     */
    suspend fun lookUp(force: Boolean = false) {
        val current = mutable.value
        if (owner == null || !current.hasSomethingToLookUp || current.isLooking) return
        val lookedAt = current.lookedAtMillis
        if (!force && !current.hasUncomparedSpend && lookedAt != null && nowMillis() - lookedAt < INTERVAL_MS) return
        val turn = generation
        mutable.update { it.copy(isLooking = true) }
        try {
            val request = EspressoRequest(
                url = EspressoIndex.URL,
                ifNoneMatch = etag?.takeIf { lastIndex != null },
            )
            val response = load.load(request)
            // The wallet may have changed while the list was downloading.
            if (generation != turn) return
            val kept = lastIndex
            if (response.status == 304 && kept != null) {
                mutable.update { it.copy(lookedAtMillis = nowMillis(), unreachable = false) }
                apply(kept, readAtMillis = nowMillis())
                return
            }
            if (response.status != 200 || response.body.size > EspressoIndex.MAXIMUM_BYTES) {
                mutable.update { it.copy(lookedAtMillis = nowMillis(), unreachable = true) }
                return
            }
            // About a megabyte of JSON: read off the main thread.
            val index = withContext(decodeContext) { EspressoIndex.decode(response.body) }
            if (generation != turn) return
            etag = response.etag
            lastIndex = index
            mutable.update { it.copy(lookedAtMillis = nowMillis(), unreachable = false) }
            apply(index, readAtMillis = nowMillis())
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            if (generation != turn) return
            mutable.update { it.copy(lookedAtMillis = nowMillis(), unreachable = true) }
        } finally {
            if (generation == turn) mutable.update { it.copy(isLooking = false) }
        }
    }

    /** Takes what the list says about each vault spend in a block not yet found in it. */
    fun apply(index: EspressoIndex, readAtMillis: Long) {
        var changed = false
        val snapshot = mutable.value
        val vaults = snapshot.vaults.toMutableList()
        val compared = snapshot.comparedAtMillis.toMutableMap()
        val past = snapshot.scannedPast.toMutableSet()
        vaults.forEachIndexed { position, vault ->
            if (vault.check != null || !vault.spendConfirmed) return@forEachIndexed
            compared[vault.spend] = readAtMillis
            when (val outcome = index.outcome(vault.spend, vault.funding, vault.spendHeight)) {
                is EspressoOutcome.Listed -> {
                    vaults[position] = vault.copy(check = outcome.check)
                    past -= vault.spend
                    changed = true
                }
                is EspressoOutcome.NotListed ->
                    if (outcome.scannedPast) past += vault.spend else past -= vault.spend
            }
        }
        mutable.update { it.copy(vaults = vaults, comparedAtMillis = compared, scannedPast = past) }
        if (changed) save()
    }

    // endregion

    // region Kept on the phone

    private fun read(owner: String): List<Vault> {
        val text = store.read(key(owner)) ?: return emptyList()
        return runCatching { json.decodeFromString(ListSerializer(Vault.serializer()), text) }.getOrDefault(emptyList())
    }

    private fun save() {
        val owner = owner ?: return
        store.write(key(owner), json.encodeToString(ListSerializer(Vault.serializer()), mutable.value.vaults))
    }

    // endregion

    companion object {
        /**
         * Reads at most this often, unless asked again by hand or a spend has
         * never been compared with the list.
         */
        const val INTERVAL_MS: Long = 60_000L

        /** Under the wallet's own prefix, so deleting the wallet deletes it. */
        fun key(owner: String): String = StorageKeys.walletDataPrefix + "espresso.v1." + owner

        private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    }
}

/** Where [EspressoChecks] keeps each wallet's vaults. */
interface EspressoStore {
    fun read(key: String): String?

    fun write(key: String, value: String)

    companion object {
        /** In the wallet's own store, whose data prefix a deleted wallet takes with it. */
        fun of(cache: WalletCache): EspressoStore = object : EspressoStore {
            override fun read(key: String): String? = cache.walletString(key)

            override fun write(key: String, value: String) = cache.putWalletString(key, value)
        }
    }
}

data class EspressoRequest(val url: String, val ifNoneMatch: String?)

class EspressoResponse(val status: Int, val body: ByteArray, val etag: String?)

/** Asks for Espresso's list. Tests answer with a fake; the app asks the network. */
fun interface EspressoLoader {
    suspend fun load(request: EspressoRequest): EspressoResponse

    companion object {
        /**
         * Downloads the list, giving up as soon as it is larger than the list
         * can be, before the rest of it is held in memory.
         */
        val Http = EspressoLoader { request ->
            runInterruptible(Dispatchers.IO) {
                val connection = URL(request.url).openConnection() as HttpURLConnection
                try {
                    connection.connectTimeout = 30_000
                    connection.readTimeout = 30_000
                    connection.useCaches = false
                    request.ifNoneMatch?.let { connection.setRequestProperty("If-None-Match", it) }
                    val status = connection.responseCode
                    val etag = connection.getHeaderField("ETag")
                    if (status != 200) return@runInterruptible EspressoResponse(status, ByteArray(0), etag)
                    val limit = EspressoIndex.MAXIMUM_BYTES
                    if (connection.contentLengthLong > limit) throw IOException("Larger than Espresso's list can be")
                    val out = ByteArrayOutputStream(connection.contentLengthLong.takeIf { it > 0 }?.toInt() ?: 1 shl 20)
                    connection.inputStream.use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            out.write(buffer, 0, read)
                            if (out.size() > limit) throw IOException("Larger than Espresso's list can be")
                        }
                    }
                    EspressoResponse(status, out.toByteArray(), etag)
                } finally {
                    connection.disconnect()
                }
            }
        }
    }
}
