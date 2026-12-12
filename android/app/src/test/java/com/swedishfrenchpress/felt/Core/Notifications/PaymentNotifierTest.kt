package com.swedishfrenchpress.felt.Core.Notifications

import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.Notifications.PaymentNotificationText.Kind
import com.swedishfrenchpress.felt.Core.Notifications.PaymentNotificationText.Stage
import com.swedishfrenchpress.felt.Core.HomeBalanceStep
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction
import com.swedishfrenchpress.felt.testing.MemorySettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** One notification per payment, and its words (iOS `PaymentNotificationTextTests`). */
class PaymentNotifierTest {
    private val settingsStore = MemorySettings().apply { useBitcoinSymbol = true }
    private val settingsManager = SettingsManager(settingsStore)
    private val notes = mutableListOf<PaymentNotifier.Note>()
    private var clearedDelivered = 0
    private var clearedSchedule = 0
    private var onScreen = false
    private val store = object : PaymentNotifier.Store {
        var saved: Map<String, PaymentNotifier.Waiting> = emptyMap()
        override fun load() = saved
        override fun save(waiting: Map<String, PaymentNotifier.Waiting>) {
            saved = waiting
        }
    }

    private fun notifier() = PaymentNotifier(
        settings = settingsManager,
        store = store,
        deliver = { notes += it },
        isVaultAddress = { it == VAULT },
        isOnScreen = { onScreen },
        clearDelivered = { clearedDelivered += 1 },
        onCleared = { clearedSchedule += 1 },
    )

    private fun sats(amount: Long) = AmountFormatter().formatWalletSats(amount, useBitcoinSymbol = true)

    private fun transaction(
        id: String,
        type: TransactionType = TransactionType.Incoming,
        status: TransactionStatus = TransactionStatus.Pending,
        selfTransfer: Boolean = false,
    ) = WalletTransaction(
        id = id,
        amount = 1_000L,
        type = type,
        dateEpochMillis = 0L,
        status = status,
        isSelfTransfer = selfTransfer,
    )

    // region Words

    @Test
    fun sentSaysAmountAndAddress() {
        val waiting = PaymentNotificationText.text(Kind.Sent, Stage.OnItsWay, "₿48,200", "bc1qm4tz…r8xd2e")
        assertEquals("Payment on its way", waiting.title)
        assertEquals("₿48,200 to bc1qm4tz…r8xd2e is waiting for a block.", waiting.body)
        val done = PaymentNotificationText.text(Kind.Sent, Stage.Done, "₿48,200", "bc1qm4tz…r8xd2e")
        assertEquals("Payment sent", done.title)
        assertEquals("₿48,200 to bc1qm4tz…r8xd2e is in a block.", done.body)
    }

    @Test
    fun vaultMovesHaveTheirOwnWords() {
        assertEquals("Moving into your vault", PaymentNotificationText.text(Kind.IntoVault, Stage.OnItsWay, "₿5,000", null).title)
        assertEquals("Locked in your vault", PaymentNotificationText.text(Kind.IntoVault, Stage.Done, "₿5,000", null).title)
        assertEquals("Moving out of your vault", PaymentNotificationText.text(Kind.OutOfVault, Stage.OnItsWay, "₿5,000", null).title)
        assertEquals("Back in your wallet", PaymentNotificationText.text(Kind.OutOfVault, Stage.Done, "₿5,000", null).title)
    }

    @Test
    fun hiddenBalancesNameNoAmount() {
        assertEquals("Your payment to bc1qm4tz…r8xd2e is in a block.", PaymentNotificationText.text(Kind.Sent, Stage.Done, null, "bc1qm4tz…r8xd2e").body)
        assertEquals("Your payment is in a block.", PaymentNotificationText.text(Kind.Sent, Stage.Done, null, null).body)
        assertEquals("A payment is on its way to you.", PaymentNotificationText.text(Kind.Received, Stage.OnItsWay, null, null).body)
        assertEquals("Your bitcoin from the quantum vault is in your balance.", PaymentNotificationText.text(Kind.OutOfVault, Stage.Done, null, null).body)
    }

    @Test
    fun hiddenBalancesAlsoOmitRecipientAddressInDeliveredSentNotifications() {
        settingsManager.applyHomeBalanceStep(HomeBalanceStep.Hidden)
        val notifier = notifier()
        onScreen = false
        notifier.paymentSent("tx-hidden", 48_200L, "bc1qm4tzexampleaddressr8xd2e")
        assertEquals(
            PaymentNotifier.Note("tx-hidden", "Payment on its way", "Your payment is waiting for a block.", silent = false),
            notes.single(),
        )
        assertFalse(notes.single().body.contains("bc1q"))
        assertFalse(notes.single().body.contains("48,200"))

        val confirmed = transaction("tx-hidden", TransactionType.Outgoing, TransactionStatus.Completed)
        notifier.walletDidSync(emptyList(), listOf(confirmed), announcing = true, isOwnMove = { false })
        assertEquals(
            PaymentNotifier.Note("tx-hidden", "Payment sent", "Your payment is in a block.", silent = false),
            notes.last(),
        )
    }

    // endregion

    // region One notification per payment

    @Test
    fun aSendIsToldAsThePersonLeavesThenReplacedInItsBlock() {
        val notifier = notifier()
        onScreen = true
        notifier.paymentSent("tx", 48_200L, "bc1qm4tzexampleaddressr8xd2e")
        assertTrue(notes.isEmpty())

        onScreen = false
        notifier.appDidLeave()
        assertEquals(PaymentNotifier.Note("tx", "Payment on its way", "${sats(48_200L)} to bc1qm4tz…r8xd2e is waiting for a block.", silent = false), notes.single())

        val sent = transaction("tx", TransactionType.Outgoing, TransactionStatus.Completed)
        notifier.walletDidSync(emptyList(), listOf(sent), announcing = true, isOwnMove = { false })
        assertEquals(PaymentNotifier.Note("tx", "Payment sent", "${sats(48_200L)} to bc1qm4tz…r8xd2e is in a block.", silent = false), notes.last())
        assertFalse(notifier.hasWaiting)
    }

    @Test
    fun aPaymentToTheVaultIsAMoveIn() {
        notifier().paymentSent("tx", 5_000L, VAULT)
        assertEquals("Moving into your vault", notes.single().title)
    }

    @Test
    fun aBlockWhileFeltIsOpenGoesQuietly() {
        val notifier = notifier()
        onScreen = true
        notifier.vaultMoveSent("tx", 5_000L)
        notifier.walletDidSync(emptyList(), listOf(transaction("tx", status = TransactionStatus.Completed)), announcing = true, isOwnMove = { true })
        assertEquals(PaymentNotifier.Note("tx", "Back in your wallet", "${sats(5_000L)} from the quantum vault is in your balance.", silent = true), notes.single())
    }

    @Test
    fun aNewPaymentComingInIsTold() {
        val notifier = notifier()
        val known = transaction("known")
        notifier.walletDidSync(
            previous = listOf(known),
            transactions = listOf(known, transaction("new"), transaction("own", selfTransfer = true), transaction("move"), transaction("sent", TransactionType.Outgoing)),
            announcing = true,
            isOwnMove = { it == "move" },
        )
        assertEquals(listOf(PaymentNotifier.Note("new", "Payment coming in", "${sats(1_000L)} is on its way to you.", silent = false)), notes)
    }

    @Test
    fun aRestoresHistoryIsNotNews() {
        notifier().walletDidSync(emptyList(), listOf(transaction("old")), announcing = false, isOwnMove = { false })
        assertTrue(notes.isEmpty())
    }

    @Test
    fun aPaymentThatNeverShowsIsForgottenAfterADay() {
        val notifier = notifier()
        notifier.paymentSent("tx", 1_000L, "bc1qexample", nowMillis = 0L)
        notifier.walletDidSync(emptyList(), emptyList(), announcing = true, isOwnMove = { false }, nowMillis = 60_000L)
        assertTrue("missing from a sync that raced the send", notifier.hasWaiting)
        notifier.walletDidSync(emptyList(), emptyList(), announcing = true, isOwnMove = { false }, nowMillis = 25 * 60 * 60 * 1000L)
        assertFalse(notifier.hasWaiting)
    }

    @Test
    fun aPaymentWaitedOnOutlivesTheProcess() {
        notifier().paymentSent("tx", 1_000L, "bc1qexample")
        assertTrue(notifier().hasWaiting)
    }

    @Test
    fun turningNotificationsOffStopsBackgroundWaitAndPrunesConfirmedWithoutStaleReplay() {
        val notifier = notifier()
        onScreen = true
        notifier.paymentSent("tx", 10_000L, "bc1qexample")
        assertTrue(notifier.hasWaiting)

        // Turning off in Settings stops background polling right away.
        settingsManager.setNotificationsEnabled(false)
        assertFalse(notifier.hasWaiting)

        // While off, confirmation drains the waiting entry silently.
        val confirmed = transaction("tx", TransactionType.Outgoing, TransactionStatus.Completed)
        notifier.walletDidSync(emptyList(), listOf(confirmed), announcing = true, isOwnMove = { false })
        assertTrue(notes.isEmpty())

        // Turning notifications back on later never replays stale "on its way" or "sent".
        settingsManager.setNotificationsEnabled(true)
        onScreen = false
        notifier.appDidLeave()
        notifier.walletDidSync(listOf(confirmed), listOf(confirmed), announcing = true, isOwnMove = { false })
        assertTrue(notes.isEmpty())
        assertFalse(notifier.hasWaiting)
    }

    @Test
    fun forgetAllClearsWaitingDeliveredNotificationsAndBackgroundSchedule() {
        val notifier = notifier()
        onScreen = true
        notifier.paymentSent("tx", 5_000L, "bc1qexample")
        assertTrue(notifier.hasWaiting)

        notifier.forgetAll()
        assertFalse(notifier.hasWaiting)
        assertEquals(1, clearedDelivered)
        assertEquals(1, clearedSchedule)
    }

    @Test
    fun switchingNetworksDoesNotAnnounceOrDropAnotherNetworksWaitingPayment() {
        val notifier = notifier()
        onScreen = true
        settingsManager.setNetwork(BitcoinNetwork.Signet)
        notifier.paymentSent("signet-tx", 5_000L, "tb1qexampleaddress0000")

        // Switch to Bitcoin before leaving the app: Signet's waiting payment stays quiet.
        settingsManager.setNetwork(BitcoinNetwork.Bitcoin)
        onScreen = false
        notifier.appDidLeave()
        assertTrue(notes.isEmpty())
        notifier.walletDidSync(emptyList(), emptyList(), announcing = true, isOwnMove = { false })
        assertTrue(notes.isEmpty())

        // Switching back to Signet lets it report normally.
        settingsManager.setNetwork(BitcoinNetwork.Signet)
        notifier.appDidLeave()
        assertEquals(1, notes.size)
        assertEquals("Payment on its way", notes.single().title)
    }

    // endregion

    private companion object {
        const val VAULT = "bc1qvault"
    }
}
