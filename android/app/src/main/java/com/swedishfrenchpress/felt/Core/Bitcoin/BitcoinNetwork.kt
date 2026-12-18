package com.swedishfrenchpress.felt.Core.Bitcoin

/**
 * The chains felt can hold a wallet on: [Bitcoin] until another is chosen in
 * Settings, or a test network whose coins are worth nothing: Signet,
 * SHRINCSnet or a local Regtest. Every build offers Signet and SHRINCSnet;
 * only a debug build offers [Regtest] (PRODUCT.md, Networks, and [available]).
 */
enum class BitcoinNetwork(
    /** Stable id for settings, file names and launch arguments. */
    val id: String,
    val displayName: String,
    /** The Esplora server asked about this network's addresses by default. */
    val defaultServerUrl: String,
    /**
     * Asked in the default server's place when that one does not answer, so
     * one company's bad evening does not leave the wallet blind. Only a
     * wallet on the default server uses it: a server someone chose for
     * themselves is never swapped for another. Null where there is none.
     */
    val backupServerUrl: String?,
    /** mempool.space for this network; null where no public explorer exists. */
    val explorerBaseUrl: String?,
) {
    Bitcoin(
        id = "bitcoin",
        displayName = "Bitcoin",
        // Blockstream's server first, here and on Signet: mempool.space
        // turns away a wallet that asks about many addresses at once, and
        // from some networks it is slow to connect to at all. It is the
        // backup instead. Measured on Signet in December 2026: of 40 address
        // lookups sent four at a time, mempool.space refused three, left
        // three unanswered and took 39 s; blockstream.info answered all 40
        // in 8 s.
        defaultServerUrl = "https://blockstream.info/api",
        backupServerUrl = "https://mempool.space/api",
        explorerBaseUrl = "https://mempool.space",
    ),
    Signet(
        id = "signet",
        displayName = "Signet",
        defaultServerUrl = "https://blockstream.info/signet/api",
        backupServerUrl = "https://mempool.space/signet/api",
        explorerBaseUrl = "https://mempool.space/signet",
    ),
    Regtest(
        id = "regtest",
        displayName = "Regtest",
        // The host machine's port 3000, as an Android emulator reaches it.
        defaultServerUrl = "http://10.0.2.2:3000",
        backupServerUrl = null,
        explorerBaseUrl = null,
    ),

    /**
     * A custom signet, run by a third party, where post-quantum soft-fork
     * proposals are live: P2MR outputs (`tb1z`) checked with SHRINCS
     * signatures. Its first block is Signet's, and its addresses are spelled
     * like Signet's. Its consensus code is unreviewed and the chain may be
     * reset. Its own explorer is its only server: it has no
     * `/fee-estimates`, so the wallet falls back to its `/v1/fees/precise`.
     */
    Shrincsnet(
        id = "shrincsnet",
        displayName = "SHRINCSnet",
        defaultServerUrl = "https://mempool.shrincsnet.com/api",
        backupServerUrl = null,
        explorerBaseUrl = "https://mempool.shrincsnet.com",
    );

    /**
     * A public signet: test coins, public servers and a faucet, and the
     * test-network mark in every top bar.
     */
    val isSignet: Boolean
        get() = this == Signet || this == Shrincsnet

    /** Whether felt's vault is offered. SHRINCSnet's coins are locked by SHRINCS instead, so it has no vault. */
    val hasVault: Boolean
        get() = this != Shrincsnet

    /**
     * About how often a block comes, on average, in milliseconds: ten
     * minutes, except on SHRINCSnet, whose signet is set to a block every two
     * and a half. Countdowns, fee speeds and late payments are all counted
     * in it.
     */
    val blockIntervalMillis: Long
        get() = if (this == Shrincsnet) 150_000L else 600_000L

    /**
     * Whether the Server screen is offered. SHRINCSnet has one server, its
     * own: Signet's servers share its first block, so felt could not tell a
     * wrong one by its answers, and no one else runs one.
     */
    val allowsCustomServer: Boolean
        get() = this != Shrincsnet

    /** A transaction's page in the block explorer. */
    fun transactionUrl(txid: String): String? = explorerBaseUrl?.let { "$it/tx/$txid" }

    /**
     * The public servers the Server screen offers by name: the default
     * first, then its backup. None where there is no public server, and on
     * SHRINCSnet only its own.
     */
    val publicServers: List<PublicServer>
        get() = listOfNotNull(defaultServerUrl, backupServerUrl)
            .takeIf { backupServerUrl != null || this == Shrincsnet }
            .orEmpty()
            .map { url -> PublicServer(name = url.substringAfter("://").substringBefore("/"), url = url) }

    companion object {
        fun fromId(id: String?): BitcoinNetwork? =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) }

        /**
         * The networks the Network setting offers. Bitcoin, Signet and
         * SHRINCSnet are in every build: felt is a wallet for developers and
         * the curious, who come to try SHRINCSnet. Regtest, whose server runs
         * on a developer's computer, is only in a debug build: on a phone as
         * well as the emulator, since `adb reverse` lets a phone reach the
         * computer's server.
         */
        fun available(offersRegtest: Boolean): List<BitcoinNetwork> {
            val networks = mutableListOf(Bitcoin, Signet, Shrincsnet)
            if (offersRegtest) networks += Regtest
            return networks
        }
    }
}

/** A public Esplora server, as the Server screen names it. */
data class PublicServer(val name: String, val url: String)
