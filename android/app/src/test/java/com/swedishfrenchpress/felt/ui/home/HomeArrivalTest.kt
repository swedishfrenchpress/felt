package com.swedishfrenchpress.felt.ui.home

import com.swedishfrenchpress.felt.Core.WalletState
import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.util.Locale

class HomeArrivalLedgerTest {
    // Amounts are grouped the way the phone's region groups them; these
    // cases are written for an American phone, whatever the test machine is.
    private val phoneLocale = Locale.getDefault()

    @Before
    fun americanPhone() = Locale.setDefault(Locale.US)

    @After
    fun restorePhone() = Locale.setDefault(phoneLocale)

    private val base = snapshot(listOf("old" to true), sats = 1_000)
    private val landed = snapshot(listOf("new" to true, "old" to true), sats = 3_500)
    private val paid = HomeReceipt(2_500)

    @Test
    fun `home mirrors the wallet until the first load`() {
        val ledger = HomeArrivalLedger(HomePresence.OnScreen)
        ledger.update(base, loaded = false)
        assertNull(ledger.shown)

        ledger.update(landed, loaded = true)
        assertEquals("the first load is shown as is", landed, ledger.shown)
        assertFalse(ledger.hasPendingBeat)
        assertNull(ledger.takeBeat())
    }

    @Test
    fun `wallet reset returns home to mirroring`() {
        val ledger = loaded(HomePresence.OnScreen)
        ledger.update(snapshot(emptyList(), sats = 0), loaded = false)
        assertNull(ledger.shown)
        assertFalse(ledger.hasPendingBeat)
    }

    @Test
    fun `on-screen receipt waits for its row then plays one beat`() {
        val ledger = loaded(HomePresence.OnScreen)
        assertEquals("on screen, the haptic waits for the beat", emptyList<HomeReceipt>(), ledger.receive(paid))

        // The receipt can land before the balance and the row.
        assertNull(ledger.takeBeat())
        ledger.update(snapshot(listOf("old" to true), sats = 3_500), loaded = true)
        assertNull("the balance alone doesn't play", ledger.takeBeat())

        ledger.update(landed, loaded = true)
        assertEquals(HomeBeat(landed, 2_500L, listOf(paid)), ledger.takeBeat())
        assertEquals(landed, ledger.shown)
        assertFalse(ledger.hasPendingBeat)
    }

    @Test
    fun `a payment already listed as pending waits for its row to confirm`() {
        // On chain a payment's row is there from the moment the network sees
        // it; the receipt comes when it gets its first block.
        val seen = snapshot(listOf("new" to true, "old" to true), sats = 1_000, pending = setOf("new"))
        val ledger = HomeArrivalLedger(HomePresence.OnScreen).apply { update(seen, loaded = true) }

        ledger.receive(paid)
        assertTrue("the pending row is not the row it waits for", ledger.isAwaitingRow)
        assertNull(ledger.takeBeat())

        ledger.update(landed, loaded = true)
        assertFalse(ledger.isAwaitingRow)
        assertEquals(HomeBeat(landed, 2_500L, listOf(paid)), ledger.takeBeat())
    }

    @Test
    fun `a pending payment appearing is a row change with no plus N`() {
        val ledger = loaded(HomePresence.OnScreen)
        val seen = snapshot(listOf("new" to true, "old" to true), sats = 1_000, pending = setOf("new"))
        ledger.update(seen, loaded = true)
        assertEquals(HomeBeat(seen, 0L, emptyList()), ledger.takeBeat())
    }

    @Test
    fun `late row confirms first and carries plus N when it lands`() {
        val ledger = loaded(HomePresence.OnScreen)
        ledger.receive(paid)
        assertTrue(ledger.isAwaitingRow)
        assertEquals(listOf(paid), ledger.takeOverdueConfirmations())
        assertNull("+N never shows under a balance that hasn't moved", ledger.takeBeat())

        ledger.update(landed, loaded = true)
        assertEquals(HomeBeat(landed, 2_500L, emptyList()), ledger.takeBeat())
    }

    @Test
    fun `row that never comes stops blocking later changes`() {
        val ledger = loaded(HomePresence.OnScreen)
        ledger.receive(paid)
        ledger.takeOverdueConfirmations()
        ledger.stopAwaitingRow()
        assertFalse(ledger.isAwaitingRow)
        assertNull("nothing moved, and the +N was dropped", ledger.takeBeat())

        val rolled = snapshot(listOf("old" to true), sats = 3_500)
        ledger.update(rolled, loaded = true)
        assertEquals(HomeBeat(rolled, 0L, emptyList()), ledger.takeBeat())
    }

    @Test
    fun `back-to-back receipts sum into one beat`() {
        val ledger = loaded(HomePresence.OnScreen)
        ledger.receive(HomeReceipt(1_000))
        ledger.receive(HomeReceipt(1_500))
        ledger.update(landed, loaded = true)
        val beat = ledger.takeBeat()
        assertEquals(2_500L, beat?.delta)
        assertEquals(2, beat?.confirmations?.size)
    }

    @Test
    fun `covered changes hold and replay when home returns`() {
        val ledger = loaded(HomePresence.Covered)
        ledger.update(landed, loaded = true)
        assertEquals("nothing moves under a cover", base, ledger.shown)
        assertFalse(ledger.hasPendingBeat)

        assertEquals("the haptic plays when the money lands", listOf(paid), ledger.receive(paid))

        assertEquals(emptyList<HomeReceipt>(), ledger.setPresence(HomePresence.OnScreen))
        assertEquals(
            "the replay shows +N and doesn't buzz twice",
            HomeBeat(landed, 2_500L, emptyList()),
            ledger.takeBeat(),
        )
    }

    @Test
    fun `a payment the Receive tab watched land is not replayed on home`() {
        val ledger = loaded(HomePresence.Covered)
        ledger.update(landed, loaded = true)
        val watched = HomeReceipt(2_500, homeOwned = false)
        assertEquals("Receive already buzzed for it", emptyList<HomeReceipt>(), ledger.receive(watched))

        ledger.setPresence(HomePresence.OnScreen)
        assertEquals(
            "the rows and balance move, with no +N",
            HomeBeat(landed, 0L, emptyList()),
            ledger.takeBeat(),
        )
    }

    @Test
    fun `a watched payment landing on screen plays its plus N without a second buzz`() {
        val ledger = loaded(HomePresence.OnScreen)
        val watched = HomeReceipt(2_500, homeOwned = false)
        assertEquals(emptyList<HomeReceipt>(), ledger.receive(watched))
        ledger.update(landed, loaded = true)
        assertEquals(HomeBeat(landed, 2_500L, emptyList()), ledger.takeBeat())
    }

    @Test
    fun `a vault move back is no row a receipt waits for`() {
        fun row(id: String) = WalletTransaction(
            id = id, amount = 2_500, type = TransactionType.Incoming, dateEpochMillis = 1L,
            status = TransactionStatus.Completed,
        )
        val wallet = WalletState(balance = 3_500, transactions = listOf(row("move-back"), row("old")))
        val rows = wallet.liveRecentRows()
        val moveBack = wallet.homeSnapshot(rows) { it.id == "move-back" }
        assertEquals(listOf(false, true), moveBack.rows.map { it.isIncoming })

        // The move back confirms in the same sync as a payment received.
        val ledger = HomeArrivalLedger(HomePresence.OnScreen).apply {
            update(snapshot(listOf("old" to true), sats = 1_000), loaded = true)
        }
        ledger.receive(paid)
        ledger.update(moveBack, loaded = true)
        assertTrue("still waiting for the received payment's row", ledger.isAwaitingRow)
    }

    @Test
    fun `send replays without plus N`() {
        val ledger = loaded(HomePresence.Covered)
        val sent = snapshot(listOf("send" to false, "old" to true), sats = 400)
        ledger.update(sent, loaded = true)
        ledger.setPresence(HomePresence.OnScreen)
        assertEquals(HomeBeat(sent, 0L, emptyList()), ledger.takeBeat())
    }

    @Test
    fun `replay drops plus N where the balance fell`() {
        val ledger = loaded(HomePresence.Covered)
        ledger.receive(HomeReceipt(13))
        // The receipt landed during a send of 14, so the balance fell by 1.
        val sentAndPaid = snapshot(listOf("send" to false, "paid" to true, "old" to true), sats = 999)
        ledger.update(sentAndPaid, loaded = true)
        ledger.setPresence(HomePresence.OnScreen)
        assertEquals(HomeBeat(sentAndPaid, 0L, emptyList()), ledger.takeBeat())
    }

    @Test
    fun `covering home before its beat confirms now and replays later`() {
        val ledger = loaded(HomePresence.OnScreen)
        ledger.receive(paid)
        assertEquals(listOf(paid), ledger.setPresence(HomePresence.Covered))

        ledger.update(landed, loaded = true)
        ledger.setPresence(HomePresence.OnScreen)
        assertEquals(HomeBeat(landed, 2_500L, emptyList()), ledger.takeBeat())
    }

    @Test
    fun `history takes changes silently`() {
        val ledger = loaded(HomePresence.Covered)
        ledger.receive(paid)
        ledger.setPresence(HomePresence.SeenElsewhere)
        ledger.update(landed, loaded = true)
        assertEquals(landed, ledger.shown)
        assertEquals(listOf(paid), ledger.receive(paid))

        ledger.setPresence(HomePresence.Covered)
        ledger.setPresence(HomePresence.OnScreen)
        assertFalse("History already showed it arrive", ledger.hasPendingBeat)
        assertNull(ledger.takeBeat())
    }

    @Test
    fun `announcement sums the receipts`() {
        assertEquals("Received 2,500 sat", homeReceiptAnnouncement(listOf(paid), hideBalances = false))
        assertEquals(
            "Received 2,500 sat",
            homeReceiptAnnouncement(listOf(HomeReceipt(1_000), HomeReceipt(1_500)), hideBalances = false),
        )
    }

    @Test
    fun `hidden announcement confirms payment without amount`() {
        assertEquals("Payment received", homeReceiptAnnouncement(listOf(paid), hideBalances = true))
    }

    private fun loaded(presence: HomePresence) = HomeArrivalLedger(presence).apply {
        update(base, loaded = true)
    }
}

class HomeArrivalCoordinatorTest {
    @Test
    fun `pieces landing separately play as one beat`() = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job())
        val coordinator = HomeArrivalCoordinator(scope, quietMillis = 30, rowWaitMillis = 1_000, deltaMillis = 5_000)
        val confirmed = mutableListOf<List<HomeReceipt>>()
        coordinator.onConfirm = { confirmed += it }
        coordinator.setPresence(HomePresence.OnScreen)
        coordinator.update(snapshot(listOf("old" to true), sats = 1_000), emptyList(), loaded = true)

        // Receipt, then balance, then the row: the pieces may land apart.
        val paid = HomeReceipt(2_500)
        coordinator.receive(paid)
        coordinator.update(snapshot(listOf("old" to true), sats = 3_500), emptyList(), loaded = true)
        delay(80)
        assertTrue("the beat waits for the row", confirmed.isEmpty())
        assertEquals(1_000L, coordinator.shown?.balance)

        val landed = snapshot(listOf("new" to true, "old" to true), sats = 3_500)
        coordinator.update(landed, emptyList(), loaded = true)
        delay(120)
        assertEquals(landed, coordinator.shown)
        assertEquals(2_500L, coordinator.receivedDelta)
        assertEquals(listOf(listOf(paid)), confirmed)

        // A second receipt while "+N" shows adds to it.
        coordinator.receive(paid)
        coordinator.update(snapshot(listOf("new2" to true, "new" to true, "old" to true), sats = 6_000), emptyList(), loaded = true)
        delay(120)
        assertEquals(5_000L, coordinator.receivedDelta)

        coordinator.setPresence(HomePresence.Covered)
        assertNull("leaving Home clears the +N", coordinator.receivedDelta)
        scope.cancel()
    }

    @Test
    fun `late row confirms on time and beats when it lands`() = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job())
        val coordinator = HomeArrivalCoordinator(scope, quietMillis = 20, rowWaitMillis = 60, deltaMillis = 5_000)
        val confirmed = mutableListOf<List<HomeReceipt>>()
        coordinator.onConfirm = { confirmed += it }
        coordinator.setPresence(HomePresence.OnScreen)
        coordinator.update(snapshot(listOf("old" to true), sats = 1_000), emptyList(), loaded = true)

        val paid = HomeReceipt(2_500)
        coordinator.receive(paid)
        delay(250)
        assertEquals("the haptic doesn't wait on a late row", listOf(listOf(paid)), confirmed)
        assertNull(coordinator.receivedDelta)

        val landed = snapshot(listOf("new" to true, "old" to true), sats = 3_500)
        coordinator.update(landed, emptyList(), loaded = true)
        delay(150)
        assertEquals(landed, coordinator.shown)
        assertEquals(2_500L, coordinator.receivedDelta)
        assertEquals(1, confirmed.size)
        scope.cancel()
    }
}

private fun snapshot(
    rows: List<Pair<String, Boolean>>,
    sats: Long,
    pending: Set<String> = emptySet(),
) = HomeSnapshot(
    rows = rows.map { (id, incoming) -> HomeSnapshot.Row(id, incoming, isConfirmed = id !in pending) },
    balance = sats,
)
