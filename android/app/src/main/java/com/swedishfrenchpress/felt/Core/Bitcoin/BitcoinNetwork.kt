package com.swedishfrenchpress.felt.Core.Bitcoin

/**
 * The chains felt can hold a wallet on: [Bitcoin] until another is chosen in
 * Settings, which every build offers (PRODUCT.md, Networks).
 */
enum class BitcoinNetwork(
    /** Stable id for settings, file names and launch arguments. */
    val id: String,
    val displayName: String,
    /** The Esplora server asked about this network's addresses by default. */
    val defaultServerUrl: String,
    /** mempool.space for this network; null where no public explorer exists. */
    val explorerBaseUrl: String?,
) {
    Bitcoin(
        id = "bitcoin",
        displayName = "Bitcoin",
        defaultServerUrl = "https://mempool.space/api",
        explorerBaseUrl = "https://mempool.space",
    ),
    Signet(
        id = "signet",
        displayName = "Signet",
        defaultServerUrl = "https://mempool.space/signet/api",
        explorerBaseUrl = "https://mempool.space/signet",
    ),
    Regtest(
        id = "regtest",
        displayName = "Regtest",
        // The host machine's port 3000, as an Android emulator reaches it.
        defaultServerUrl = "http://10.0.2.2:3000",
        explorerBaseUrl = null,
    );

    /** A transaction's page in the block explorer. */
    fun transactionUrl(txid: String): String? = explorerBaseUrl?.let { "$it/tx/$txid" }

    companion object {
        fun fromId(id: String?): BitcoinNetwork? =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) }
    }
}
