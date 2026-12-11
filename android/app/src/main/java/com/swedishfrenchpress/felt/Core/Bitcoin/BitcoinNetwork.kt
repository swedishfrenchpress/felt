package com.swedishfrenchpress.felt.Core.Bitcoin

/**
 * The chains felt can hold a wallet on: [Bitcoin] until another is chosen in
 * Settings. Every build offers Signet; only a debug build offers [Regtest]
 * (PRODUCT.md, Networks, and [available]).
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
    );

    /** A transaction's page in the block explorer. */
    fun transactionUrl(txid: String): String? = explorerBaseUrl?.let { "$it/tx/$txid" }

    /**
     * The public servers the Server screen offers by name: the default
     * first, then its backup. None where there is no public server.
     */
    val publicServers: List<PublicServer>
        get() = listOfNotNull(defaultServerUrl, backupServerUrl)
            .takeIf { backupServerUrl != null }
            .orEmpty()
            .map { url -> PublicServer(name = url.substringAfter("://").substringBefore("/"), url = url) }

    companion object {
        fun fromId(id: String?): BitcoinNetwork? =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) }

        /**
         * The networks the Network setting offers. Bitcoin and Signet are in
         * every build. Regtest, whose server runs on a developer's computer,
         * is only in a debug build: on a phone as well as the emulator,
         * since `adb reverse` lets a phone reach the computer's server.
         */
        fun available(offersRegtest: Boolean): List<BitcoinNetwork> =
            if (offersRegtest) entries else entries - Regtest
    }
}

/** A public Esplora server, as the Server screen names it. */
data class PublicServer(val name: String, val url: String)
