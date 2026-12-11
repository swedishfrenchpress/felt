package com.swedishfrenchpress.felt.Core.Vault

import com.swedishfrenchpress.felt.Models.Chain.BlockConfirmation
import com.swedishfrenchpress.felt.Models.WalletTransaction
import com.swedishfrenchpress.felt.vaultkit.VaultLevel
import java.util.UUID

/**
 * What the quantum vault is doing, as the screens draw it.
 *
 * One vault at a time, and each is used once: everything moves in together
 * and out together. felt makes a new vault for the next time.
 */
data class VaultStatus(
    val stage: Stage,
    /** Set while the vault waits on a block. */
    val payment: Payment? = null,
    /** The transaction that opened the vault, once there is one. */
    val spendId: String? = null,
    /** What the vault holds, in sat. */
    val amount: Long,
    /**
     * What moving out costs, in sat. The vault's spend is about seven times
     * the size of an ordinary payment.
     */
    val fee: Long,
    val address: String,
    /** The vault's PQSB security level, fixed when the vault was funded. */
    val level: VaultLevel = VaultLevel.LEVEL_72,
    /**
     * The tries the search for the vault's spend takes on average, and the
     * odds against someone else reusing its secrets, as a power of two.
     */
    val expectedTries: Double = 0.0,
    val forgeryBits: Double = 0.0,
    /** Tries already searched and saved in a checkpoint for a paused unlock. */
    val pausedTries: Long? = null,
    /** The height of the block that took the bitcoin in, once there is one. */
    val inHeight: Long? = null,
    /** The height of the block that took the vault's spend, once there is one. */
    val outHeight: Long? = null,
) {
    sealed interface Stage {
        /** The payment in is sent and waiting for a block. */
        data object MovingIn : Stage

        /** The payment in is in a block: the bitcoin sits behind the vault's script. */
        data object Protected : Stage

        /** The phone is looking for the one transaction that opens the vault. */
        data class Opening(val tries: Long) : Stage

        /**
         * The spend is found and kept, and is being handed to the network.
         * Not yet on its way: it may never leave the phone.
         */
        data object Sending : Stage

        /** The vault's spend is sent and waiting for a block. */
        data object MovingOut : Stage

        /** The spend is in a block and the bitcoin is back in the wallet. */
        data object MovedOut : Stage
    }

    /**
     * The payment the vault is waiting on a block for: the one moving bitcoin
     * in, or the vault's own spend moving it back.
     */
    data class Payment(
        /** Its transaction ID. */
        val id: String,
        val sentAtMillis: Long,
        /** What it paid in network fees, in sat. Zero when not known. */
        val fee: Long,
        /**
         * How long a payment at that fee usually waits for its block, when
         * it can be told from the fees others are paying.
         */
        val usualWaitMillis: Long? = null,
    )

    /** What comes back to the wallet. */
    val received: Long
        get() = if (amount > fee) amount - fee else 0L

    /** The vault's own journey: moved in, protected, moved out. */
    val lifeStop: Int
        get() = when (stage) {
            Stage.MovingIn -> 0
            Stage.Protected -> 1
            is Stage.Opening, Stage.Sending, Stage.MovingOut -> 2
            Stage.MovedOut -> 3
        }

    /** The vault as the block confirmation card tells it. */
    val confirmationStory: BlockConfirmation.Story.Vault
        get() {
            var tries = 0L
            val stage = when (val stage = stage) {
                Stage.MovingIn -> BlockConfirmation.VaultStage.MovingIn
                Stage.Protected -> BlockConfirmation.VaultStage.Protected
                is Stage.Opening -> {
                    tries = stage.tries
                    BlockConfirmation.VaultStage.Searching
                }
                Stage.Sending -> BlockConfirmation.VaultStage.Sending
                Stage.MovingOut -> BlockConfirmation.VaultStage.MovingOut
                Stage.MovedOut -> BlockConfirmation.VaultStage.MovedOut
            }
            return BlockConfirmation.Story.Vault(
                stage = stage,
                sentAtMillis = payment?.sentAtMillis,
                expectedWaitMillis = payment?.usualWaitMillis,
                inHeight = inHeight,
                outHeight = outHeight,
                tries = tries,
                expectedTries = expectedTries,
                amount = if (this.stage == Stage.MovingOut || this.stage == Stage.Sending) received else amount,
            )
        }
}

/**
 * The search for the vault's spend as its screen draws it: the pieces each
 * search thread has gone through, one thread for each of the phone's cores,
 * and the thread that found the spend once it is in hand.
 */
data class VaultSearchBoard(
    /** One search, from the moment it starts: its screen opens on a new one. */
    val id: String = UUID.randomUUID().toString(),
    /** The vault's level: level 72 uses lanes, level 80 uses the two-tier board. */
    val level: VaultLevel = VaultLevel.LEVEL_72,
    /** Average tries for this level. */
    val expectedTries: Double = VaultLevel.LEVEL_72.expectedTries,
    /** Pieces gone through in vain in this run, by thread. */
    val lanes: List<Int>,
    /** Tries completed in this run. */
    val tries: Long = 0L,
    /** Tries already completed before this run (from a saved checkpoint). */
    val resumedFrom: Long = 0L,
    /** Seconds elapsed in this run. */
    val elapsedSeconds: Double = 0.0,
    /** Seconds elapsed in earlier runs before pausing. */
    val priorElapsedSeconds: Double = 0.0,
    /** Live measured speed in this run, in tries per second. */
    val triesPerSecond: Double = 0.0,
    /** The thread whose piece held the spend. Set only once the spend is found and checked. */
    val foundBy: Int? = null,
    /** Tries in one piece: 2^18 on the native kernel. */
    val pieceSize: Long = PIECE_SIZE,
) {
    val isFound: Boolean get() = foundBy != null
    val totalTries: Long get() = resumedFrom + tries
    val totalElapsedSeconds: Double get() = priorElapsedSeconds + elapsedSeconds

    companion object {
        /** Tries in one piece: VaultKit cuts the search into pieces of 2^18 on native. */
        const val PIECE_SIZE: Long = 1L shl 18

        /** A search about to start on every core. */
        fun starting(
            level: VaultLevel = VaultLevel.LEVEL_72,
            resumedFrom: Long = 0L,
            priorElapsedSeconds: Double = 0.0,
            threads: Int = Runtime.getRuntime().availableProcessors(),
        ): VaultSearchBoard = VaultSearchBoard(
            level = level,
            expectedTries = level.expectedTries,
            lanes = List(maxOf(1, threads)) { 0 },
            resumedFrom = resumedFrom,
            priorElapsedSeconds = priorElapsedSeconds,
        )
    }
}

/** The vault as the screens see it: what it holds, and what can be done with it. */
data class VaultState(
    /** Null while no bitcoin is in the vault. */
    val status: VaultStatus? = null,
    /** Strength chosen for the next empty vault. Fixed once funded. */
    val selectedLevel: VaultLevel = VaultLevel.LEVEL_72,
    /** Why the last attempt to move bitcoin back did not go through. */
    val errorMessage: String? = null,
    /**
     * Move back was tapped and the search has not started yet: the fees are
     * being decided, which may wait on the server. The button says so.
     */
    val isPreparingMoveBack: Boolean = false,
    /** The address of the wallet's current vault, once its words have given it. */
    val address: String? = null,
    /**
     * The wallet's transactions as they were when its records were read and
     * showed no payment into the current vault. Null until then: nothing is
     * known, and nothing may be paid in.
     */
    val emptyAt: List<WalletTransaction>? = null,
    /** What moving back would cost now, in sat, once the going fees are known. */
    val feeEstimate: Long? = null,
    /**
     * About what the payment that moves bitcoin in pays the network, at the
     * speed Send starts on. Null until the fee rates are known.
     */
    val moveInFee: Long? = null,
    /**
     * Addresses of this wallet's vaults that were seen used while the app
     * ran. A vault is used once: a payment still on its way to one of them
     * (typed before the wallet's history showed it used) is refused.
     */
    val usedAddresses: Set<String> = emptySet(),
    /**
     * The search for the vault's spend, core by core, while it runs and once
     * it has found the spend. Null when no search was run, or it was stopped.
     */
    val search: VaultSearchBoard? = null,
    /**
     * Every payment into or out of one of this wallet's vaults, by
     * transaction ID: the vault in use and every one used before it, found
     * again from the words after a restore. See [move].
     */
    val moves: Map<String, VaultMove> = emptyMap(),
) {
    /**
     * The least worth moving in: it has to be worth the fee of moving it
     * back, which is about seven ordinary payments' worth.
     */
    val minimumAmount: Long
        get() = maxOf(VaultManager.LEAST_AMOUNT, (feeEstimate ?: 0L) * 3)

    /**
     * What the wallet has to hold before it can move in: the least the vault
     * takes, and the fee of the payment that moves it in.
     */
    val amountNeededToMoveIn: Long
        get() = minimumAmount + (moveInFee ?: 0L)

    /**
     * The wallet's own records were read and show no payment into the
     * current vault. Until then nothing is known, and nothing may be paid in.
     */
    val isKnownEmpty: Boolean
        get() = emptyAt != null

    /**
     * The search for the vault's spend is running. The phone stops it when
     * it sleeps, so felt keeps the phone awake until the search ends,
     * wherever the person is in the app (iOS turns off the idle timer).
     */
    val isSearching: Boolean
        get() = status?.stage is VaultStatus.Stage.Opening && search?.isFound != true

    /**
     * The address to pay to move bitcoin in. Null while the vault holds
     * bitcoin: a vault takes one payment. Null too until the wallet's records
     * have been read and show the vault empty.
     */
    val addressForMovingIn: String?
        get() = address.takeIf { status == null && isKnownEmpty }

    /**
     * [addressForMovingIn], only while the wallet shows exactly the
     * [transactions] the vault was read empty from. Right after a restore
     * the wallet's history arrives a moment before the vault is read again
     * from it, and in that moment the vault on screen may be one the history
     * shows was used already. A used vault is never offered for a payment.
     */
    fun addressForMovingIn(transactions: List<WalletTransaction>): String? =
        addressForMovingIn.takeIf { emptyAt == transactions }

    /** True for the address of the wallet's current vault. */
    fun isVault(address: String): Boolean = this.address != null && this.address == address

    /** True for the current vault, or one seen used: either is named "Quantum vault" on screen. */
    fun isNamedVault(address: String): Boolean = isVault(address) || address in usedAddresses
}
