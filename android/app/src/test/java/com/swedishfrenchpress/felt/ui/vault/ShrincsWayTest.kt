package com.swedishfrenchpress.felt.ui.vault

import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultSnapshot
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultState
import com.swedishfrenchpress.felt.Core.Vault.VaultWay
import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction
import org.junit.Assert.assertEquals
import org.junit.Test

/** What the empty Liquid vault offers, as on the iPhone: the faucet on testnet, the wallet's own bitcoin on mainnet. */
class ShrincsWayTest {
    private val testnet = ShrincsVaultSnapshot(ShrincsVaultState.testnetSample.copy(stage = ShrincsVaultState.Stage.Empty))
    private val mainnet = ShrincsVaultSnapshot(ShrincsVaultState.mainnetSample.copy(stage = ShrincsVaultState.Stage.Empty))
    private val arriving = WalletTransaction("in", 50_000, TransactionType.Incoming, 0, TransactionStatus.Pending)

    @Test
    fun liquidTestnetAlwaysOffersMovingIn() {
        assertEquals(VaultWay.MoveIn, shrincsWay(testnet, balanceSats = 0, transactions = emptyList()))
    }

    @Test
    fun mainnetMovesInFromTheWalletsOwnBitcoin() {
        assertEquals(VaultWay.MoveIn, shrincsWay(mainnet, balanceSats = 30_000, transactions = emptyList()))
        assertEquals(VaultWay.Receive, shrincsWay(mainnet, balanceSats = 29_999, transactions = emptyList()))
        assertEquals(VaultWay.Waiting(VaultWay.WAITING_NOTE), shrincsWay(mainnet, balanceSats = 0, transactions = listOf(arriving)))
    }
}
