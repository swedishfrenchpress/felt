package com.swedishfrenchpress.felt.Core.Vault

import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction
import com.swedishfrenchpress.felt.vaultkit.VaultLevel
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * One use of a vault, as the wallet's payments show it: the payment that
 * moved bitcoin in, and the vault's spend that moved it back, once there is
 * one. Kept for every vault the wallet has used, so their payments read as
 * moves to and from the vault and never as payments with someone else
 * (iOS `VaultTrip`).
 */
@Serializable
data class VaultTrip(
    /** The payment into the vault. */
    val fundingId: String,
    /** The vault's spend, from the moment the phone found it. */
    val spendId: String? = null,
    /** What the vault held, in sat. */
    val held: Long,
    /** The vault's level in bits (80 in production; 64 in tests). */
    val levelBits: Int,
) {
    val level: VaultLevel get() = VaultLevel.of(levelBits) ?: VaultManager.LEVEL

    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        private val listSerializer = ListSerializer(serializer())

        fun encode(trips: List<VaultTrip>): String = json.encodeToString(listSerializer, trips)

        /** What [encode] wrote; empty for text that is not a list of trips. */
        fun decode(text: String?): List<VaultTrip> =
            text?.let { runCatching { json.decodeFromString(listSerializer, it) }.getOrNull() }.orEmpty()
    }
}

/**
 * Which half of a trip one of the wallet's payments is (iOS `VaultMove`).
 *
 * Neither half is a payment with anyone else, so neither is "received" or
 * "sent": the amount carries no sign and is never green, and a move back
 * plays no arrival (DESIGN.md, Vault moves).
 */
sealed interface VaultMove {
    val trip: VaultTrip

    /** Bitcoin moved from the wallet into the vault. */
    data class Into(override val trip: VaultTrip) : VaultMove

    /** The vault's spend, moving the bitcoin back to the wallet. */
    data class OutOf(override val trip: VaultTrip) : VaultMove

    val isInto: Boolean get() = this is Into

    /**
     * The other half's transaction ID: the spend for the move in, once there
     * is one, and the payment in for the move out.
     */
    val otherId: String?
        get() = when (this) {
            is Into -> trip.spendId
            is OutOf -> trip.fundingId
        }

    companion object {
        /** Every trip's two halves, by transaction ID. */
        fun index(trips: List<VaultTrip>): Map<String, VaultMove> = buildMap {
            for (trip in trips) {
                put(trip.fundingId, Into(trip))
                trip.spendId?.let { put(it, OutOf(trip)) }
            }
        }

        /**
         * The trips with this one merged in: a trip is known by its payment
         * in, and learns its spend later. Null when nothing changed.
         */
        fun noting(trip: VaultTrip, trips: List<VaultTrip>): List<VaultTrip>? {
            val at = trips.indexOfFirst { it.fundingId == trip.fundingId }
            if (at < 0) return trips + trip
            val kept = trips[at]
            val merged = kept.copy(
                spendId = trip.spendId ?: kept.spendId,
                held = trip.held,
                levelBits = trip.levelBits,
            )
            if (merged == kept) return null
            return trips.toMutableList().also { it[at] = merged }
        }
    }
}

/**
 * The vault move [transaction] is, if it is one. A payment to one of the
 * wallet's vaults counts even before its trip is kept: it is named the
 * moment it is sent (iOS `VaultManager.move(for:)`).
 */
fun VaultState.move(transaction: WalletTransaction): VaultMove? {
    moves[transaction.id]?.let { return it }
    val address = transaction.address ?: return null
    if (transaction.type != TransactionType.Outgoing || transaction.isSelfTransfer || !isNamedVault(address)) return null
    return VaultMove.Into(
        VaultTrip(
            fundingId = transaction.id,
            held = transaction.amount,
            levelBits = (status?.level ?: VaultManager.LEVEL).bits,
        ),
    )
}

/** True for a payment into or out of one of this wallet's vaults: never an arrival, whatever its direction. */
fun VaultState.isMove(txid: String): Boolean = txid in moves
