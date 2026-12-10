package com.swedishfrenchpress.felt.Core.Vault

import com.swedishfrenchpress.felt.Core.HistoryFilter
import com.swedishfrenchpress.felt.Core.TransactionDisplay
import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction
import com.swedishfrenchpress.felt.ui.history.filteredHistory
import com.swedishfrenchpress.felt.vaultkit.VaultLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which of the wallet's payments are moves into and out of its vault, and how
 * they read (iOS `VaultMoveTests`, DESIGN.md, Vault moves).
 */
class VaultMoveTest {
    private val vaultAddress = "bc1qxy2kgdygjrsqtzq2n0yrf2493p83kkfjhx0wlh"
    private val usedVault = "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq"
    private val stranger = "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"

    private fun payment(
        id: String,
        type: TransactionType,
        address: String?,
        status: TransactionStatus = TransactionStatus.Completed,
        amount: Long = 20_000L,
        selfTransfer: Boolean = false,
    ) = WalletTransaction(
        id = id, amount = amount, type = type, dateEpochMillis = 1_000L, status = status,
        address = address, isSelfTransfer = selfTransfer,
    )

    private val trip = VaultTrip(fundingId = "in", spendId = "out", held = 20_000L, levelBits = 80)

    @Test
    fun aTripIsIndexedByBothItsHalves() {
        val moves = VaultMove.index(listOf(trip, VaultTrip("only-in", null, 5_000L, 72)))
        assertEquals(VaultMove.Into(trip), moves["in"])
        assertEquals(VaultMove.OutOf(trip), moves["out"])
        assertTrue(moves["only-in"] is VaultMove.Into)
        assertEquals(3, moves.size)
        assertEquals("out", moves.getValue("in").otherId)
        assertEquals("in", moves.getValue("out").otherId)
        assertNull("a vault not yet moved back has no other half", moves.getValue("only-in").otherId)
    }

    @Test
    fun aTripLearnsItsSpendLaterAndNothingChangedIsNull() {
        val moveIn = VaultTrip("in", null, 20_000L, 72)
        val first = VaultMove.noting(moveIn, emptyList())
        assertEquals(listOf(moveIn), first)
        assertNull("the same trip again changes nothing", VaultMove.noting(moveIn, first!!))

        val withSpend = VaultMove.noting(moveIn.copy(spendId = "out"), first)
        assertEquals(listOf(moveIn.copy(spendId = "out")), withSpend)
        // A later look that does not know the spend does not forget it.
        assertNull(VaultMove.noting(moveIn, withSpend!!))
    }

    @Test
    fun tripsAreKeptAsTextAndReadBack() {
        val trips = listOf(trip, VaultTrip("a", null, 1L, 64))
        assertEquals(trips, VaultTrip.decode(VaultTrip.encode(trips)))
        assertEquals(emptyList<VaultTrip>(), VaultTrip.decode(null))
        assertEquals(emptyList<VaultTrip>(), VaultTrip.decode("not a list"))
        assertEquals(VaultLevel.LEVEL_80, trip.level)
    }

    @Test
    fun aKeptTripNamesBothHalvesWhateverTheirDirection() {
        val state = VaultState(moves = VaultMove.index(listOf(trip)))
        assertEquals(VaultMove.Into(trip), state.move(payment("in", TransactionType.Outgoing, vaultAddress)))
        // The move back arrives in the wallet like a payment received; it is not one.
        assertEquals(VaultMove.OutOf(trip), state.move(payment("out", TransactionType.Incoming, "bc1q9h7garjwz6lsyjc2h8y5cvgq0nh9tmk0q4d3sp")))
        assertTrue(state.isMove("out"))
        assertFalse(state.isMove("someone"))
    }

    @Test
    fun aPaymentToAVaultIsAMoveInTheMomentItIsSent() {
        val state = VaultState(
            address = vaultAddress,
            usedAddresses = setOf(usedVault),
            selectedLevel = VaultLevel.LEVEL_80,
        )
        val sent = state.move(payment("new", TransactionType.Outgoing, vaultAddress, TransactionStatus.Pending, amount = 30_000L))
        assertEquals(VaultMove.Into(VaultTrip("new", null, 30_000L, 80)), sent)
        assertTrue(state.move(payment("old", TransactionType.Outgoing, usedVault)) is VaultMove.Into)

        assertNull("a payment to someone else", state.move(payment("x", TransactionType.Outgoing, stranger)))
        assertNull("a payment received at the vault's address is no move", state.move(payment("y", TransactionType.Incoming, vaultAddress)))
        assertNull("a payment to itself", state.move(payment("z", TransactionType.Outgoing, vaultAddress, selfTransfer = true)))
        assertNull("no address", state.move(payment("w", TransactionType.Outgoing, null)))
    }

    @Test
    fun aMoveIsTitledAsOneAndNeverAsSentOrReceived() {
        val pending = TransactionStatus.Pending
        assertEquals("Moving into vault", TransactionDisplay.title(payment("in", TransactionType.Outgoing, vaultAddress, pending), VaultMove.Into(trip)))
        assertEquals("Moved into vault", TransactionDisplay.title(payment("in", TransactionType.Outgoing, vaultAddress), VaultMove.Into(trip)))
        assertEquals("Moving out of vault", TransactionDisplay.title(payment("out", TransactionType.Incoming, null, pending), VaultMove.OutOf(trip)))
        assertEquals("Moved out of vault", TransactionDisplay.title(payment("out", TransactionType.Incoming, null), VaultMove.OutOf(trip)))
        assertEquals("Bitcoin received", TransactionDisplay.title(payment("p", TransactionType.Incoming, null), null))
    }

    @Test
    fun searchingForTheVaultFindsItsMoves() {
        val state = VaultState(moves = VaultMove.index(listOf(trip)))
        val rows = listOf(
            payment("in", TransactionType.Outgoing, vaultAddress),
            payment("out", TransactionType.Incoming, "bc1q9h7garjwz6lsyjc2h8y5cvgq0nh9tmk0q4d3sp", amount = 18_000L),
            payment("other", TransactionType.Outgoing, stranger, amount = 7_000L),
        )
        fun search(query: String) = filteredHistory(rows, HistoryFilter.All, query, state::move).map { it.id }.toSet()

        assertEquals(setOf("in", "out"), search("vault"))
        assertEquals(setOf("in", "out"), search("Quantum"))
        assertEquals(setOf("in"), search("moved into"))
        assertEquals(setOf("out"), search("out of vault"))
        // Without the vault's knowledge nothing is a move.
        assertEquals(emptySet<String>(), filteredHistory(rows, HistoryFilter.All, "vault").map { it.id }.toSet())
    }

    @Test
    fun historysFiltersReadAsOnTheIPhone() {
        assertEquals(
            listOf("All transactions", "Pending only", "Completed only"),
            HistoryFilter.entries.map { it.label },
        )
    }
}
