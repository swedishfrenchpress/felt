package com.swedishfrenchpress.felt.Core

import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.Bitcoin.ReceiveAddress
import com.swedishfrenchpress.felt.Core.Bitcoin.ShrincsWalletDetails
import com.swedishfrenchpress.felt.Models.Chain.ChainBlock
import com.swedishfrenchpress.felt.Models.WalletTransaction

/**
 * Sanitized startup failure shown before a wallet runtime is available.
 *
 * Startup errors can originate in the wallet engine, secure storage, or
 * SQLite. Keep the implementation detail out of UI state and always pair the
 * explanation with an action the welcome screen can perform.
 */
data class WalletStartupFailure(
    val message: String,
    val recoveryActionLabel: String = "Try Again",
)

internal fun walletStartupFailure(hasStoredWallet: Boolean): WalletStartupFailure =
    if (hasStoredWallet) {
        WalletStartupFailure(
            message = "The saved wallet couldn't be opened. Try again. " +
                "If this keeps happening, restore it from your seed phrase.",
        )
    } else {
        WalletStartupFailure(
            message = "The wallet couldn't start. Try again in a moment.",
        )
    }

data class WalletState(
    /**
     * Satoshis that can be spent: confirmed coins plus our own unconfirmed
     * change. An incoming payment is not in here until it confirms.
     */
    val balance: Long = 0,
    val isInitialized: Boolean = false,
    /** True once the encrypted seed and the wallet's local store are ready. */
    val isRuntimeReady: Boolean = false,
    val needsOnboarding: Boolean = true,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val startupFailure: WalletStartupFailure? = null,
    val transactions: List<WalletTransaction> = emptyList(),
    val transactionUpdateVersion: Long = 0,
    val network: BitcoinNetwork = BitcoinNetwork.Bitcoin,
    /** The next unused receive address; null until the wallet is open. */
    val receiveAddress: ReceiveAddress? = null,
    /** False while 20 or more revealed addresses are unused. */
    val canUseNewAddress: Boolean = false,
    /**
     * The last sync could not reach the server, so the balance and history
     * on screen may be out of date.
     */
    val isOutOfDate: Boolean = false,
    /**
     * True while an initial full scan (first visit to a network or an
     * unfinished restore) is running on an empty local store.
     */
    val isScanningHistory: Boolean = false,
    /**
     * The newest blocks on the server's chain, newest first, for the block
     * confirmation card and Home's empty state. Asked for after each sync;
     * the last ones known stay when the server does not answer.
     */
    val recentBlocks: List<ChainBlock> = emptyList(),
    /** Whether this wallet has accepted the mainnet experimental-vault disclaimer. */
    val vaultDisclaimerAccepted: Boolean = false,
    /**
     * On SHRINCSnet: the SHRINCS address, its signing counter, and what
     * SHRINCS put into each transaction, for receipts' details.
     */
    val shrincs: ShrincsWalletDetails? = null,
) {
    /** Something is waiting for its first block, so the wallet syncs more often. */
    val hasUnconfirmed: Boolean
        get() = transactions.any { it.isPending }

    /** True before the first mainnet move into the vault on this wallet. */
    val requiresVaultDisclaimer: Boolean
        get() = network == BitcoinNetwork.Bitcoin && !vaultDisclaimerAccepted
}
