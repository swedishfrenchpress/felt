package com.swedishfrenchpress.felt.Core.Vault

import com.swedishfrenchpress.felt.Models.WalletTransaction

/** How the Send screens treat a payment into the vault. */
object VaultSendRule {
    /** What stands in for the vault's address wherever a recipient is shown. */
    const val RECIPIENT = "Quantum vault"

    const val ALREADY_HOLDS = "The vault already holds bitcoin"

    /** For an address of a vault the wallet's history shows was used. */
    const val ALREADY_USED = "This vault was used already"

    /**
     * What stops a payment into the vault, in words for the line under the
     * amount. A vault takes one payment, and it has to be worth the fee of
     * moving it back. Null when nothing stops it, and for any recipient that
     * is not the vault.
     */
    fun note(vault: VaultState, recipient: String?, amountSats: Long, formatSats: (Long) -> String): String? {
        if (recipient != null && recipient in vault.usedAddresses) return ALREADY_USED
        if (recipient == null || !vault.isVault(recipient)) return null
        if (vault.status != null) return ALREADY_HOLDS
        if (amountSats <= 0L || amountSats >= vault.minimumAmount) return null
        return "The vault takes ${formatSats(vault.minimumAmount)} or more"
    }

    /**
     * Whether [amountSats] may be paid to [recipient] as far as the vault is
     * concerned: always, to anyone else; into the vault only while it is
     * known to be empty from the wallet's [transactions] as they are now, and
     * only an amount worth moving back.
     */
    fun allows(
        vault: VaultState,
        recipient: String?,
        amountSats: Long,
        transactions: List<WalletTransaction>,
    ): Boolean {
        if (recipient != null && recipient in vault.usedAddresses) return false
        if (recipient == null || !vault.isVault(recipient)) return true
        return vault.addressForMovingIn(transactions) == recipient && amountSats >= vault.minimumAmount
    }
}

/**
 * What the wallet can do about an empty vault right now. The button always
 * does something: it is never shown switched off. Only moving in is the
 * screen's own action; receiving is offered quietly, since it belongs to the
 * wallet and has its own tab.
 */
sealed interface VaultWay {
    /** The wallet holds enough and the vault address is ready: move some in. */
    data object MoveIn : VaultWay

    /** The wallet holds enough, and the user picked Trezor: connect Trezor first to derive the watch-only address. */
    data object ConnectTrezor : VaultWay

    /** The wallet holds too little: receive bitcoin first. */
    data object Receive : VaultWay

    /** Bitcoin is on its way to the wallet: nothing to do but wait. */
    data class Waiting(val note: String) : VaultWay

    /** The wallet's records have not been read yet: nothing is offered. */
    data object Unknown : VaultWay

    companion object {
        const val WAITING_NOTE = "Your bitcoin is on its way. You can move it in once it is in a block."

        /**
         * The vault is filled from the wallet's own balance, so a wallet with
         * too little has to receive bitcoin first, and wait for it to be in a
         * block. Moving in is offered only for a vault read empty from the
         * wallet's [transactions] as they are now.
         */
        fun of(
            balanceSats: Long,
            transactions: List<WalletTransaction>,
            vault: VaultState,
            formatSats: (Long) -> String = { it.toString() },
        ): VaultWay = when {
            balanceSats >= vault.minimumAmount -> when {
                vault.addressForMovingIn(transactions) != null -> MoveIn
                vault.status == null &&
                    vault.selectedKeySource == VaultKeySource.Trezor &&
                    vault.emptyAt == transactions -> ConnectTrezor
                else -> Unknown
            }
            transactions.any { it.isPendingIncoming } -> Waiting(WAITING_NOTE)
            else -> Receive
        }

        /**
         * True while the vault's screen is waiting on the network (bitcoin
         * on its way to the wallet, into the vault or back out of it), so it
         * looks often and does not sit still for minutes.
         */
        fun isWaitingOnTheNetwork(balanceSats: Long, vault: VaultState): Boolean = when (vault.status?.stage) {
            VaultStatus.Stage.MovingIn, VaultStatus.Stage.MovingOut -> true
            VaultStatus.Stage.Protected, is VaultStatus.Stage.Opening, VaultStatus.Stage.Sending,
            VaultStatus.Stage.MovedOut -> false
            null -> balanceSats < vault.minimumAmount
        }
    }
}
