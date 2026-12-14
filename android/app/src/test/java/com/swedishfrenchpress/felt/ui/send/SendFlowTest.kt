package com.swedishfrenchpress.felt.ui.send

import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinRequest
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinRequestCopy
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinRequestParse
import com.swedishfrenchpress.felt.Core.Bitcoin.FeeRates
import com.swedishfrenchpress.felt.Core.Bitcoin.FeeSpeed
import com.swedishfrenchpress.felt.Core.Bitcoin.PreparedSend
import com.swedishfrenchpress.felt.Core.Bitcoin.SendAmount
import com.swedishfrenchpress.felt.Core.Bitcoin.SendDraft
import com.swedishfrenchpress.felt.Core.Bitcoin.SendFailure
import com.swedishfrenchpress.felt.Core.Bitcoin.SendOutcome
import com.swedishfrenchpress.felt.Core.Bitcoin.SendPreparation
import com.swedishfrenchpress.felt.Core.Bitcoin.SendProblem
import com.swedishfrenchpress.felt.Core.Bitcoin.WalletClosedException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Send tab's steps and their rules (iOS `SendFlowTests`): the address
 * first, one screen back at a time, Max as a switch, a Send that a double tap
 * cannot reach, and the fee and total kept for the result.
 */
class SendFlowTest {
    private val address = "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq"
    private val balance = 184_250L
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private var clock = 1_000_000L
    private val wallet = TestWallet()

    @After
    fun stop() = scope.cancel()

    private fun flow(readHoldMillis: Long = Long.MAX_VALUE / 2, commitGuardMillis: Long = 0) =
        SendFlow(
            scope = scope,
            wallet = wallet,
            now = { clock },
            readHoldMillis = readHoldMillis,
            commitGuardMillis = commitGuardMillis,
        )

    private fun plain() = BitcoinRequest(address)
    private fun link(sats: Long) = BitcoinRequest(address, sats)

    @Test
    fun itStartsAtTheWindowWithNothingToSend() {
        val flow = flow()
        assertEquals(SendFlow.Step.Landing, flow.step)
        assertNull(flow.destination)
        assertFalse(flow.isPaying)
        assertFalse(flow.canGoBack)
    }

    @Test
    fun anAddressHandedInFromOutsideGoesStraightToTheAmount() {
        val flow = flow()
        flow.take(plain(), holding = false)
        assertEquals(SendFlow.Step.Amount, flow.step)
        assertEquals(address, flow.destination?.address)
        assertTrue(flow.isPaying)
        assertTrue(flow.canGoBack)
    }

    @Test
    fun anAddressReadOnTheTabIsHeldUnderItsCodeFirst() {
        val flow = flow()
        flow.take(plain(), holding = true)
        assertEquals("the address shows whole for a beat before the page turns", SendFlow.Step.Reading, flow.step)
        assertFalse(flow.isPaying)
        assertFalse(flow.canGoBack)
    }

    @Test
    fun theHoldTurnsThePageByItself() = runBlocking {
        val flow = flow(readHoldMillis = 50)
        flow.take(plain(), holding = true)
        delay(400)
        assertEquals(SendFlow.Step.Amount, flow.step)
    }

    @Test
    fun aTapDuringTheHoldTurnsThePageAtOnce() {
        val flow = flow()
        flow.take(plain(), holding = true)
        flow.finishReading()
        assertEquals("the hold is there to be seen, not to be waited out", SendFlow.Step.Amount, flow.step)
        assertTrue(flow.canGoBack)
    }

    @Test
    fun endingTheHoldOfALinkThatNamesItsAmountLandsOnTheReview() {
        val flow = flow()
        flow.take(link(25_000), holding = true)
        flow.finishReading()
        assertEquals(SendFlow.Step.Review, flow.step)
    }

    @Test
    fun endingTheHoldDoesNothingAnywhereElse() {
        val flow = flow()
        flow.finishReading()
        assertEquals(SendFlow.Step.Landing, flow.step)
        flow.take(plain(), holding = false)
        flow.type("21000")
        flow.continueToReview()
        flow.finishReading()
        assertEquals("only a held address has a hold to end", SendFlow.Step.Review, flow.step)
    }

    /** The hold's own timer is cancelled with it: back at the window before it would have run out, the page must not turn by itself. */
    @Test
    fun aHoldEndedEarlyDoesNotTurnThePageASecondTime() = runBlocking {
        val flow = flow(readHoldMillis = 100)
        flow.take(plain(), holding = true)
        flow.finishReading()
        flow.back()
        assertEquals(SendFlow.Step.Landing, flow.step)
        delay(400)
        assertEquals(SendFlow.Step.Landing, flow.step)
    }

    @Test
    fun aLinkThatNamesItsAmountLandsOnTheReview() {
        val flow = flow()
        flow.take(link(25_000), holding = false)
        assertEquals("one screen is next, and for a link it is the review", SendFlow.Step.Review, flow.step)
        assertEquals(25_000L, flow.enteredSats(balance))
        assertFalse(flow.isUsingMax)
        assertEquals(SendAmount.Exact(25_000), wallet.drafts.last().amount)
    }

    @Test
    fun backGoesOneScreenAtATime() {
        val flow = flow()
        flow.take(link(25_000), holding = false)
        assertFalse(flow.back())
        assertEquals("from the review, back is the keypad", SendFlow.Step.Amount, flow.step)
        assertEquals("with the amount as it was", 25_000L, flow.enteredSats(balance))
        assertFalse(flow.back())
        assertEquals("and from the keypad, the window", SendFlow.Step.Landing, flow.step)
        assertNull(flow.destination)
    }

    @Test
    fun backFromVaultMoveInReturnsToTheVaultAndClearsTheTab() {
        val flow = flow()
        flow.take(plain(), holding = false, returningToVault = true)
        assertEquals(SendFlow.Step.Amount, flow.step)
        assertTrue(flow.returnsToVault)
        flow.type("25000")
        flow.continueToReview()
        assertEquals(SendFlow.Step.Review, flow.step)

        assertFalse("from the review, back still goes to the keypad first", flow.back())
        assertEquals(SendFlow.Step.Amount, flow.step)
        assertTrue(flow.returnsToVault)

        assertTrue("from the keypad, back returns to the vault", flow.back())
        assertEquals(SendFlow.Step.Landing, flow.step)
        assertNull(flow.destination)
        assertEquals(0L, flow.enteredSats(balance))
        assertFalse(flow.returnsToVault)
    }

    @Test
    fun anotherRequestClearsReturningToVault() {
        val flow = flow()
        flow.take(plain(), holding = false, returningToVault = true)
        assertTrue(flow.returnsToVault)
        flow.take(plain(), holding = false)
        assertFalse(flow.returnsToVault)
        assertFalse("a normal request returns to the window, not the vault", flow.back())
        assertEquals(SendFlow.Step.Landing, flow.step)
    }

    @Test
    fun changingTheRecipientKeepsTheAmount() {
        val flow = flow()
        flow.take(plain(), holding = false)
        flow.type("21000")
        flow.changeRecipient()
        assertEquals(SendFlow.Step.Landing, flow.step)
        assertNull(flow.destination)
        flow.take(plain(), holding = false)
        assertEquals("the amount typed waits for the next address", 21_000L, flow.enteredSats(balance))
    }

    @Test
    fun continueOnlyWorksFromTheKeypad() {
        val flow = flow()
        flow.continueToReview()
        assertEquals(SendFlow.Step.Landing, flow.step)
        flow.take(plain(), holding = false)
        flow.type("21000")
        flow.continueToReview()
        assertEquals(SendFlow.Step.Review, flow.step)
        assertEquals(SendAmount.Exact(21_000), wallet.drafts.last().amount)
    }

    @Test
    fun maxIsASwitch() {
        val flow = flow()
        flow.take(plain(), holding = false)
        flow.toggleMax(balance)
        assertTrue(flow.isUsingMax)
        assertEquals(balance, flow.enteredSats(balance))
        assertEquals(SendAmount.Max, flow.sendAmount(balance))
        // The fee comes out of Max, so the payment is built at once and the
        // amount says what is left.
        assertEquals(SendAmount.Max, wallet.drafts.last().amount)
        assertEquals(balance - 705, flow.maxAfterFee)
        flow.toggleMax(balance)
        assertFalse(flow.isUsingMax)
        assertEquals("turned off, Max clears the amount", 0L, flow.enteredSats(balance))
        assertNull(flow.maxAfterFee)
    }

    @Test
    fun whatMaxLeavesFollowsTheSpeed() {
        val flow = flow()
        flow.take(plain(), holding = false)
        flow.toggleMax(balance)
        flow.continueToReview()
        assertEquals("what Max already built is this review's payment too", 1, wallet.drafts.size)
        flow.choose(FeeSpeed.Fast)
        assertEquals(balance - 2_820, flow.maxAfterFee)
    }

    @Test
    fun typingTakesOverFromMaxAndFromALinksAmount() {
        val flow = flow()
        flow.take(plain(), holding = false)
        flow.toggleMax(balance)
        flow.type("5")
        assertFalse(flow.isUsingMax)
        assertEquals("a digit pressed while Max is on is the whole new amount", 5L, flow.enteredSats(balance))

        val linked = flow()
        linked.take(link(25_000), holding = false)
        linked.back()
        linked.type("7")
        assertNull(linked.requestedSats)
        assertEquals(7L, linked.enteredSats(balance))
    }

    @Test
    fun maxKeptFromAnEarlierAddressIsBuiltAgainForTheNext() {
        val flow = flow()
        flow.take(plain(), holding = false)
        flow.toggleMax(balance)
        flow.changeRecipient()
        val other = "bc1q6rz28mcfaxtmd6v789l9rrlrusdprr9pf2ghwm"
        flow.take(BitcoinRequest(other), holding = false)
        assertTrue(flow.isUsingMax)
        assertEquals(other, wallet.drafts.last().address)
        assertEquals(SendAmount.Max, wallet.drafts.last().amount)
    }

    @Test
    fun sendDoesNothingWithoutAPaymentBuilt() {
        wallet.rates = null
        val flow = flow()
        flow.take(link(25_000), holding = false)
        assertTrue(flow.feesUnavailable)
        flow.send()
        assertEquals("there is no payment to send until the fees have built one", SendFlow.Step.Review, flow.step)
        assertNull(flow.sent)
        assertEquals(0, wallet.sends)
    }

    @Test
    fun feesThatCouldNotBeLoadedAreAskedForAgainForTheSameAmount() {
        wallet.rates = null
        val flow = flow()
        flow.take(link(25_000), holding = false)
        assertTrue(flow.feesUnavailable)
        wallet.rates = TestWallet.Rates
        flow.loadFees()
        assertFalse(flow.feesUnavailable)
        assertEquals(SendAmount.Exact(25_000), wallet.drafts.last().amount)
        assertEquals(705L, flow.selectedSend?.feeSats)
    }

    @Test
    fun aDoubleTapOnContinueCannotPay() = runBlocking {
        val flow = flow(commitGuardMillis = 150)
        flow.take(plain(), holding = false)
        flow.type("25000")
        flow.continueToReview()
        assertFalse(flow.canCommit)
        flow.send()
        assertEquals("Send takes Continue's place, and waits before it listens", SendFlow.Step.Review, flow.step)
        assertEquals(0, wallet.sends)
        delay(500)
        assertTrue(flow.canCommit)
        flow.send()
        assertEquals(SendFlow.Step.Sent, flow.step)
        assertEquals(1, wallet.sends)
    }

    @Test
    fun sendWithMismatchedExpectedIdRefusesToBroadcast() {
        val flow = flow()
        flow.take(link(25_000), holding = false)
        val expected = requireNotNull(flow.selectedSend).id
        flow.send(expectedId = expected + 999L)
        assertEquals(SendFlow.Step.Review, flow.step)
        assertEquals(0, wallet.sends)

        flow.send(expectedId = expected)
        assertEquals(SendFlow.Step.Sent, flow.step)
        assertEquals(1, wallet.sends)
    }

    @Test
    fun aSentPaymentKeepsItsFeeAndTotalForTheResult() {
        val flow = flow()
        flow.take(link(25_000), holding = false)
        flow.choose(FeeSpeed.Fast)
        flow.send()
        assertEquals(SendFlow.Step.Sent, flow.step)
        assertEquals("tx", flow.sentTxid)
        assertEquals(clock, flow.sentAtMillis)
        assertEquals(10 * 60_000L, flow.expectedWaitMillis)
        assertEquals(2_820L, flow.sent?.feeSats)
        assertEquals(27_820L, flow.sent?.totalSats)
        assertFalse("there is no going back from a payment that went", flow.canGoBack)
        flow.back()
        assertEquals(SendFlow.Step.Sent, flow.step)
    }

    @Test
    fun aWalletThatClosesWhileThePaymentIsBuiltSaysItIsNotReady() {
        wallet.closed = true
        val flow = flow()
        flow.take(link(25_000), holding = false)
        assertEquals(SendFlow.Step.Review, flow.step)
        assertNull("nothing can be sent", flow.selectedSend)
        assertEquals(
            SendPreparation.Failed(SendProblem.NotReady),
            flow.selected,
        )
        assertEquals("The wallet isn't ready yet. Try again in a moment.", SendProblem.NotReady.message)
    }

    @Test
    fun aWalletThatClosesWhileThePaymentIsSentEndsAsAFailure() {
        val flow = flow()
        flow.take(link(25_000), holding = false)
        wallet.closed = true
        flow.send()
        assertEquals(SendFlow.Step.Failed, flow.step)
        assertEquals("The wallet isn't ready yet. Try again in a moment.", flow.failureMessage)
    }

    @Test
    fun aRefusedPaymentCanBeTriedAgainWithANewlyBuiltOne() {
        wallet.outcome = SendOutcome.Failed(SendFailure.Rejected)
        val flow = flow()
        flow.take(link(25_000), holding = false)
        flow.send()
        assertEquals(SendFlow.Step.Failed, flow.step)
        assertEquals("The server didn't accept this payment. Nothing was sent.", flow.failureMessage)

        wallet.outcome = SendOutcome.Sent("tx")
        val builds = wallet.drafts.size
        flow.retry()
        assertEquals(SendFlow.Step.Review, flow.step)
        assertEquals("the payment built for the failed try is gone", builds + 1, wallet.drafts.size)
        assertEquals(SendAmount.Exact(25_000), wallet.drafts.last().amount)
        flow.send()
        assertEquals(SendFlow.Step.Sent, flow.step)
        assertEquals(2, wallet.sends)
    }

    @Test
    fun aPaymentWithAnUnknownOutcomeIsHeldAsUnconfirmed() {
        wallet.outcome = SendOutcome.Unconfirmed("tx")
        val flow = flow()
        flow.take(link(25_000), holding = false)
        flow.send()
        assertEquals(SendFlow.Step.Unconfirmed, flow.step)
        assertTrue(flow.hasCommitted)
        flow.retry()
        assertEquals("nothing to try again: History is where it resolves", SendFlow.Step.Unconfirmed, flow.step)
    }

    @Test
    fun anAddressHandedInWhileAPaymentGoesOutIsNotTaken() {
        wallet.outcome = null
        val flow = flow()
        flow.take(link(25_000), holding = false)
        flow.send()
        assertEquals(SendFlow.Step.Sending, flow.step)
        flow.take(BitcoinRequest("bc1q6rz28mcfaxtmd6v789l9rrlrusdprr9pf2ghwm"), holding = false)
        assertEquals(SendFlow.Step.Sending, flow.step)
        assertEquals(address, flow.destination?.address)
    }

    @Test
    fun resetClearsTheTabForTheNextPayment() {
        val flow = flow()
        flow.take(link(25_000), holding = false)
        flow.choose(FeeSpeed.Fast)
        flow.reset()
        assertEquals(SendFlow.Step.Landing, flow.step)
        assertNull(flow.destination)
        assertEquals(0L, flow.enteredSats(balance))
        assertEquals(FeeSpeed.Normal, flow.speed)
        assertNull(flow.refusal)
    }

    @Test
    fun aRefusalIsSaidAndNothingIsTaken() {
        val flow = flow()
        val parsed = flow.read("lnbc2500u1pvjluezpp5qqqsyqcyq5rqwzqfqqqsyqcyq5rqwzqfqqqsyqcyq5rqwzqfqypq")
        assertEquals(BitcoinRequestParse.Lightning, parsed)
        assertEquals(BitcoinRequestCopy.Lightning, flow.refusal)
        assertEquals(SendFlow.Step.Landing, flow.step)
        assertNull(flow.destination)
        // A good address clears it.
        flow.read(address)
        assertNull(flow.refusal)
        assertEquals(SendFlow.Step.Reading, flow.step)
    }

    @Test
    fun aRefusalGoesAwayByItself() = runBlocking {
        val flow = flow()
        flow.refuse(BitcoinRequestCopy.NotBitcoin)
        assertEquals(BitcoinRequestCopy.NotBitcoin, flow.refusal)
        delay(SendFlow.refusalHoldMillis(BitcoinRequestCopy.NotBitcoin) + 300)
        assertNull(flow.refusal)
    }

    /** A refusal that says more stays up longer, within limits. */
    @Test
    fun aLongerRefusalStaysLonger() {
        assertEquals(2_000L, SendFlow.refusalHoldMillis(BitcoinRequestCopy.NotBitcoin))
        val long = SendFlow.refusalHoldMillis(
            BitcoinRequestCopy.wrongNetwork(com.swedishfrenchpress.felt.Core.Bitcoin.AddressNetwork.Mainnet, BitcoinNetwork.Signet),
        )
        assertTrue(long > 3_000L)
        assertTrue(SendFlow.refusalHoldMillis("a".repeat(400)) <= 5_000L)
    }

    @Test
    fun theSameAddressAlwaysWearsTheSameMark() {
        val first = RecipientCode.mark(address)
        assertEquals(first, RecipientCode.mark(address))
        assertEquals(RecipientCode.MARK_SIDE * RecipientCode.MARK_SIDE, first.size)
        assertTrue(first != RecipientCode.mark("bc1q6rz28mcfaxtmd6v789l9rrlrusdprr9pf2ghwm"))
        // Three corners, each three cells by three.
        assertEquals(27, first.count { it == RecipientCode.MarkCell.Corner })
    }

    /** One address wears one mark on both phones: these are the iPhone's cells for the same addresses. */
    @Test
    fun theMarkIsTheIPhonesMark() {
        assertEquals(
            listOf(
                "CCC.#.CCC",
                "CCC.#.CCC",
                "CCC...CCC",
                ".........",
                "#...##.##",
                ".......##",
                "CCC.##..#",
                "CCC.###.#",
                "CCC.##.##",
            ),
            rows(address),
        )
        assertEquals(
            listOf(
                "CCC...CCC",
                "CCC.#.CCC",
                "CCC...CCC",
                "....#....",
                "......##.",
                ".......##",
                "CCC..#.#.",
                "CCC.#.###",
                "CCC.#..#.",
            ),
            rows("bc1q6rz28mcfaxtmd6v789l9rrlrusdprr9pf2ghwm"),
        )
    }

    @Test
    fun freshTakeWithoutChangeRecipientClearsStaleAmountAndMax() {
        val flow = flow()
        flow.take(plain(), holding = false)
        flow.toggleMax(balance)
        assertTrue(flow.isUsingMax)

        // An external handoff (deep link / vault move-in) without an amount clears stale Max.
        flow.take(BitcoinRequest("bc1q6rz28mcfaxtmd6v789l9rrlrusdprr9pf2ghwm"), holding = false)
        assertFalse(flow.isUsingMax)
        assertEquals("", flow.amountRaw)
        assertEquals(0L, flow.enteredSats(balance))
    }

    @Test
    fun balanceChangedWhileUsingMaxDropsPreparedAndReloadsFees() {
        val flow = flow()
        flow.take(plain(), holding = false)
        flow.toggleMax(balance)
        val initialDraftCount = wallet.drafts.size

        // Same balance does not needlessly reload.
        flow.balanceChanged(balance)
        assertEquals(initialDraftCount, wallet.drafts.size)

        // A genuinely changed balance drops stale PSBTs and rebuilds Max.
        flow.balanceChanged(balance + 50_000L)
        assertEquals(initialDraftCount + 1, wallet.drafts.size)
        assertEquals(SendAmount.Max, wallet.drafts.last().amount)
    }

    @Test
    fun resetDuringInFlightSendIgnoresStaleOutcome() = runBlocking {
        val delayed = kotlinx.coroutines.CompletableDeferred<SendOutcome>()
        val deferredWallet = object : SendWallet by wallet {
            override suspend fun send(prepared: PreparedSend): SendOutcome = delayed.await()
        }
        val testScope = CoroutineScope(coroutineContext + kotlinx.coroutines.SupervisorJob(coroutineContext[kotlinx.coroutines.Job]))
        val flow = SendFlow(testScope, deferredWallet, readHoldMillis = 0L, commitGuardMillis = 0L)
        flow.take(link(25_000), holding = false)
        kotlinx.coroutines.yield()
        flow.send()
        assertEquals(SendFlow.Step.Sending, flow.step)

        flow.reset()
        assertEquals(SendFlow.Step.Landing, flow.step)

        delayed.complete(SendOutcome.Sent("stale-tx"))
        kotlinx.coroutines.yield()

        assertEquals(SendFlow.Step.Landing, flow.step)
        assertNull(flow.sentTxid)
        testScope.cancel()
    }

    @Test
    fun clearRequestedAmountClearsSubCentLink() {
        val flow = flow()
        flow.take(link(10), holding = false)
        flow.back()
        assertEquals(10L, flow.requestedSats)

        flow.clearRequestedAmount()
        assertNull(flow.requestedSats)
        assertEquals(0L, flow.enteredSats(balance))
    }

    private fun rows(address: String): List<String> =
        RecipientCode.mark(address).chunked(RecipientCode.MARK_SIDE).map { row ->
            row.joinToString("") {
                when (it) {
                    RecipientCode.MarkCell.Corner -> "C"
                    RecipientCode.MarkCell.On -> "#"
                    RecipientCode.MarkCell.Off -> "."
                }
            }
        }

    /** A wallet that answers at once: 2,820 sat at the fast speed, 705 at the normal one, 141 at the slow one. */
    private class TestWallet : SendWallet {
        var rates: FeeRates? = Rates
        var outcome: SendOutcome? = SendOutcome.Sent("tx")
        val drafts = mutableListOf<SendDraft>()
        var sends = 0

        /** The wallet was deleted or switched away: the engine throws. */
        var closed = false

        override val network = BitcoinNetwork.Bitcoin

        override suspend fun feeRates(): FeeRates? = rates

        override suspend fun prepareSend(draft: SendDraft, rates: FeeRates): Map<FeeSpeed, SendPreparation> {
            if (closed) throw WalletClosedException()
            drafts += draft
            return Fees.mapValues { (speed, fee) ->
                val amount = when (val wanted = draft.amount) {
                    is SendAmount.Exact -> wanted.sats
                    SendAmount.Max -> 184_250L - fee
                }
                SendPreparation.Ready(PreparedSend(speed.ordinal.toLong(), draft.address, amount, fee))
            }
        }

        override suspend fun send(prepared: PreparedSend): SendOutcome {
            if (closed) throw WalletClosedException()
            sends += 1
            return outcome ?: kotlinx.coroutines.awaitCancellation()
        }

        override suspend fun usualWaitMillis(txid: String, fee: Long, sentAtMillis: Long): Long = 10 * 60_000L

        companion object {
            val Rates = FeeRates(FeeSpeed.entries.associateWith { 250L })
            val Fees = mapOf(FeeSpeed.Fast to 2_820L, FeeSpeed.Normal to 705L, FeeSpeed.Slow to 141L)
        }
    }
}
