package com.swedishfrenchpress.felt.ui.journeys

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.Bitcoin.SendFailure
import com.swedishfrenchpress.felt.Core.Bitcoin.SendOutcome
import com.swedishfrenchpress.felt.test.Compatibility
import com.swedishfrenchpress.felt.test.UiFailureArtifactsRule
import com.swedishfrenchpress.felt.test.WalletJourneyRobot
import com.swedishfrenchpress.felt.test.fixtures.AppTestFixture
import com.swedishfrenchpress.felt.test.fixtures.FixtureMode
import com.swedishfrenchpress.felt.test.fixtures.LaunchedFixture
import com.swedishfrenchpress.felt.testing.FakeAddresses
import com.swedishfrenchpress.felt.testing.FakeWalletEngine
import com.swedishfrenchpress.felt.ui.navigation.Routes
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Sending, from the address to the result, against a wallet of 50,000 sats.
 * The in-memory chain charges 1,128 sats at the normal speed, 2,820 at the
 * fast one and 141 at the slow one.
 */
@RunWith(AndroidJUnit4::class)
class SendJourneyTest {
    @get:Rule(order = 0)
    val compose = createEmptyComposeRule()

    @get:Rule(order = 1)
    val failureArtifacts = UiFailureArtifactsRule(compose) { launched?.close() }

    private val robot by lazy { WalletJourneyRobot(compose) }
    private var launched: LaunchedFixture? = null

    @Test
    @Compatibility
    fun addressThenAmountThenReviewSendsOnceAndReturnsToTheWallet() {
        val app = review(amountKeys = "2500")

        robot.awaitText("Send ₿2,500")
            // Each speed says what it adds; there is no total and no fee row.
            .awaitText("₿1,128")
            .assertTextDoesNotExist("Total")
            .assertTextDoesNotExist("Network fee")
            .tapTag(UiTestTags.SendPaymentSubmit)
            .awaitText("Bitcoin sent")
            // The fee and the total belong on the result, after the payment.
            .awaitText("Network fee")
            .awaitText("₿3,628")
            .tapTag(UiTestTags.SendDone)
            .awaitTag(UiTestTags.WalletScreen)
            .awaitDescription("Balance: 46,372 sats")
        assertEquals(1, app.engine.broadcastCount)
        assertEquals(46_372L, app.container.walletManager.state.value.balance)

        // Done cleared the Send tab: nothing is left to send by accident.
        robot.tapTab(Routes.SEND).awaitTag(UiTestTags.SendScreen)
            .awaitTag(UiTestTags.SendEnterAddress)
            .assertTagDoesNotExist(UiTestTags.SendRecipient)
    }

    @Test
    fun noAmountIsAskedForBeforeTheAddress() {
        launch()

        robot.tapTab(Routes.SEND)
            .awaitTag(UiTestTags.SendWindow)
            .awaitTag(UiTestTags.SendPaste)
            .awaitTag(UiTestTags.SendEnterAddress)
            .assertTagDoesNotExist(UiTestTags.SendContinue)
            .assertTagDoesNotExist(UiTestTags.SendMax)
            .assertDescriptionDoesNotExist("5")
    }

    @Test
    fun maxSendsEverythingLessItsFee() {
        val app = launch()

        robot.tapTab(Routes.SEND)
            .enterAddress(AppTestFixture.RecipientAddress)
            .tapTag(UiTestTags.SendMax)
            // The capsule names what the fee took, and the amount is what is left.
            .awaitState(UiTestTags.SendMax, "less ₿1,128 fee")
            .awaitDescription("Send amount: 48,872 sats")
            .tapTag(UiTestTags.SendContinue)
            .awaitText("Send ₿48,872")
            .awaitEnabledTag(UiTestTags.SendPaymentSubmit)
            .tapTag(UiTestTags.SendPaymentSubmit)
            .awaitText("Bitcoin sent")
            // The fee comes out of the amount, so the total is the whole balance.
            .awaitText("₿50,000")
            .tapTag(UiTestTags.SendDone)
            .awaitDescription("Balance: 0 sats")
        assertEquals(1, app.engine.broadcastCount)
    }

    @Test
    fun maxIsASwitchAndADigitStartsANewAmount() {
        launch()

        robot.tapTab(Routes.SEND)
            .enterAddress(AppTestFixture.RecipientAddress)
            .tapTag(UiTestTags.SendMax)
            .awaitState(UiTestTags.SendMax, "fee")
            // A second tap turns it off and clears the amount.
            .tapTag(UiTestTags.SendMax)
            .awaitState(UiTestTags.SendMax, "fee", present = false)
            .awaitDescription("Send amount: 0 sats")
            // On again, a digit is the whole new amount, not one added to the balance.
            .tapTag(UiTestTags.SendMax)
            .awaitState(UiTestTags.SendMax, "fee")
            .tapKeys("7")
            .awaitDescription("Send amount: 7 sats")
            .awaitState(UiTestTags.SendMax, "fee", present = false)
            // And Delete with Max on turns it off.
            .tapTag(UiTestTags.SendMax)
            .awaitState(UiTestTags.SendMax, "fee")
            .tapDescription("Delete. Long press to clear.")
            .awaitState(UiTestTags.SendMax, "fee", present = false)
            .awaitDescription("Send amount: 0 sats")
    }

    @Test
    fun theSpeedsAreChosenInPlace() {
        val app = review(amountKeys = "2500")

        robot.awaitText("₿1,128")
            .awaitText("About 10 minutes")
            .awaitText("About 1 hour")
            .awaitText("About 1 day")
            .tapTag(UiTestTags.sendFeeSpeed("Fast"))
            // Nothing opens: the choice moves, and the amount is the recipient's.
            .assertTagDoesNotExist(UiTestTags.SendSheet)
            .awaitText("Send ₿2,500")
            .tapTag(UiTestTags.SendPaymentSubmit)
            .awaitText("Bitcoin sent")
            .awaitText("₿2,820")
            .awaitText("₿5,320")
        assertEquals(2_820L, app.engine.transactions.last().feeSats)
        assertEquals(1, app.engine.broadcastCount)
    }

    @Test
    fun backGoesOneStepAtATimeAndKeepsTheAmountForAnotherRecipient() {
        val app = review(amountKeys = "2500")

        robot.tapTag(UiTestTags.SendBack)
            .awaitTag(UiTestTags.SendContinue)
            .awaitDescription("Send amount: 2,500 sats")
            .tapTag(UiTestTags.SendBack)
            .awaitTag(UiTestTags.SendEnterAddress)
            .assertTagDoesNotExist(UiTestTags.SendRecipient)
            // Another address: the amount typed waits for it.
            .enterAddress(FakeAddresses.receive(BitcoinNetwork.Bitcoin, 901))
            .awaitDescription("Send amount: 2,500 sats")
            .tapTag(UiTestTags.SendContinue)
            .awaitText("Send ₿2,500")
        assertEquals(0, app.engine.broadcastCount)
    }

    @Test
    fun theSystemBackGoesOneStepBackToo() {
        review(amountKeys = "2500")

        robot.pressSystemBack()
            .awaitTag(UiTestTags.SendContinue)
            .pressSystemBack()
            .awaitTag(UiTestTags.SendEnterAddress)
            .awaitTag(UiTestTags.SendScreen)
    }

    @Test
    fun feesThatCannotBeLoadedOfferTryAgainAndNeverGuess() {
        val app = launch { it.feeRates = null }

        robot.tapTab(Routes.SEND)
            .enterAddress(AppTestFixture.RecipientAddress)
            .tapKeys("2500")
            .tapTag(UiTestTags.SendContinue)
            .awaitText("Couldn't load network fees")
            .assertTagDoesNotExist(UiTestTags.SendPaymentSubmit)

        compose.runOnIdle { app.engine.feeRates = FakeWalletEngine().feeRates }
        robot.tapTag(UiTestTags.SendFeesRetry)
            .awaitTag(UiTestTags.SendPaymentSubmit)
            .awaitText("₿1,128")
        assertEquals(0, app.engine.broadcastCount)
    }

    @Test
    fun amountAboveTheBalanceCannotContinue() {
        launch()

        robot.tapTab(Routes.SEND)
            .enterAddress(AppTestFixture.RecipientAddress)
            .tapKeys("60000")
            .awaitText("Not enough bitcoin")
        compose.onNodeWithTag(UiTestTags.SendContinue, useUnmergedTree = true).assertIsNotEnabled()
    }

    @Test
    fun amountTheFeeDoesNotFitSaysSoAndCannotBeSent() {
        val app = review(amountKeys = "49900", awaitSubmit = false)

        robot.awaitText("Not enough bitcoin to cover the network fee")
            .assertTagIsNotEnabled(UiTestTags.SendPaymentSubmit)
            // Back is the keypad, with what was entered.
            .tapTag(UiTestTags.SendBack)
            .awaitTag(UiTestTags.SendContinue)
            .awaitDescription("Send amount: 49,900 sats")
        assertEquals(0, app.engine.broadcastCount)
    }

    @Test
    fun refusedPaymentSaysNothingWasSentAndCanBeTriedAgain() {
        val app = review(amountKeys = "2500") {
            it.nextSendOutcome = { SendOutcome.Failed(SendFailure.Rejected) }
        }

        robot.tapTag(UiTestTags.SendPaymentSubmit)
            .awaitText("Payment failed")
            .awaitText("The server didn't accept this payment. Nothing was sent.")
        assertEquals(50_000L, app.container.walletManager.state.value.balance)

        // Trying again builds a new transaction; the refused one is gone.
        robot.tapTag(UiTestTags.SendRetry)
            .awaitEnabledTag(UiTestTags.SendPaymentSubmit)
            .tapTag(UiTestTags.SendPaymentSubmit)
            .awaitText("Bitcoin sent")
        assertEquals(2, app.engine.broadcastCount)
        assertEquals(46_372L, app.container.walletManager.state.value.balance)
    }

    @Test
    fun paymentWithAnUnknownOutcomeIsHeldAndPointsAtHistory() {
        val txid = "ab".repeat(32)
        val app = review(amountKeys = "2500") {
            it.nextSendOutcome = { SendOutcome.Unconfirmed(txid) }
        }

        robot.tapTag(UiTestTags.SendPaymentSubmit)
            .awaitText("Payment not confirmed")
            .awaitText("Couldn't confirm that this payment was sent. Look for it in History before sending again.")
            // No way to send it a second time from here.
            .assertTagDoesNotExist(UiTestTags.SendRetry)
            .tapTag(UiTestTags.SendViewHistory)
            .awaitTag(UiTestTags.HistoryScreen)
            .awaitTag(UiTestTags.transactionRow(txid))
        assertEquals(1, app.engine.broadcastCount)
        // Its coins are spoken for until a sync settles what happened.
        assertEquals(46_372L, app.container.walletManager.state.value.balance)
    }

    @Test
    fun anAddressForAnotherNetworkIsNamedForItsNetwork() {
        launch()

        robot.tapTab(Routes.SEND)
            .tapTag(UiTestTags.SendEnterAddress)
            .typeIntoTag(UiTestTags.SendDestination, FakeAddresses.receive(BitcoinNetwork.Signet, 3))
            // A finished entry is said without waiting for Done.
            .awaitText("This address is for a test network. This wallet is on Bitcoin mainnet.")
            .awaitTag(UiTestTags.SendSheet)
            .assertTagDoesNotExist(UiTestTags.SendContinue)
    }

    @Test
    fun aLightningInvoiceIsNamedAsOne() {
        launch()

        robot.tapTab(Routes.SEND)
            .tapTag(UiTestTags.SendEnterAddress)
            .typeIntoTag(UiTestTags.SendDestination, "lnbc2500u1pvjluezpp5qqqsyqcyq5rqwzqfqqqsyqcyq5rqwzqfqqqsyqcyq5rqwzqfqypq")
            .awaitText("This is for Lightning. felt sends to Bitcoin addresses only.")
            .awaitTag(UiTestTags.SendSheet)
    }

    @Test
    fun somethingThatIsNotAnAddressIsSaidOnlyWhenEnteredWhole() {
        launch()

        robot.tapTab(Routes.SEND)
            .tapTag(UiTestTags.SendEnterAddress)
            .typeIntoTag(UiTestTags.SendDestination, "bc1qnotfinished")
            // A paused keystroke is not a submit.
            .assertTextDoesNotExist("Not a Bitcoin address")
        compose.onNodeWithTag(UiTestTags.SendDestination, useUnmergedTree = true).performImeAction()
        robot.awaitText("Not a Bitcoin address")
    }

    @Test
    fun aKeypadKeyAnswersTheInstantItIsTouched() {
        launch()
        robot.tapTab(Routes.SEND).enterAddress(AppTestFixture.RecipientAddress)
        compose.waitForIdle()
        val key = compose.onNodeWithContentDescription("5", useUnmergedTree = true)
        val resting = key.captureToImage().brightness()

        // A page that scrolls holds every press back for a tenth of a second,
        // to see whether it starts a scroll. The Send page does not scroll,
        // so well inside that time the key is already dim under the finger.
        compose.mainClock.autoAdvance = false
        key.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(60)
        val pressed = key.captureToImage().brightness()
        key.performTouchInput { up() }
        compose.mainClock.autoAdvance = true

        // Measured as ink, a dim under way at 60 ms is a tenth or so off the
        // resting digit; a held-back press is none.
        assertTrue("resting $resting, pressed $pressed", pressed < resting * 0.95)
        // And the press typed its digit.
        robot.awaitDescription("Send amount: 5 sats")
    }

    /**
     * How much ink a picture holds: how far each pixel stands from the
     * background (its corner), summed. A dimmed digit holds less in light and
     * dark alike, where plain brightness goes up in one and down in the other.
     */
    private fun ImageBitmap.brightness(): Double {
        val pixels = toPixelMap()
        val background = pixels[0, 0].luminance()
        var total = 0.0
        for (y in 0 until pixels.height) {
            for (x in 0 until pixels.width) total += kotlin.math.abs(pixels[x, y].luminance() - background)
        }
        return total
    }

    /** Enters the fixture's recipient and an amount, and waits on the review. */
    private fun review(
        amountKeys: String,
        awaitSubmit: Boolean = true,
        configure: (FakeWalletEngine) -> Unit = {},
    ): LaunchedFixture {
        val app = launch(configure)
        robot.tapTab(Routes.SEND)
            .enterAddress(AppTestFixture.RecipientAddress)
            .tapKeys(amountKeys)
            .tapTag(UiTestTags.SendContinue)
            .awaitTag(UiTestTags.SendFeeSpeeds)
        if (awaitSubmit) robot.awaitEnabledTag(UiTestTags.SendPaymentSubmit)
        return app
    }

    private fun launch(configure: (FakeWalletEngine) -> Unit = {}): LaunchedFixture =
        AppTestFixture.launch(FixtureMode.FundedWithHistory, configure = configure).also {
            launched = it
            robot.awaitTag(UiTestTags.WalletScreen)
        }
}
