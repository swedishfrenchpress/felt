package com.swedishfrenchpress.felt.ui.journeys

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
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
import androidx.test.espresso.Espresso
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasClickAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Sending, from the amount on the Send tab to the result, against a wallet
 * of 50,000 sats. The in-memory chain charges 1,128 sats at the normal
 * speed, 2,820 at the fast one and 141 at the slow one.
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
    fun amountThenAddressThenReviewSendsOnceAndReturnsToTheWallet() {
        val app = review(amountKeys = "2500")

        robot.awaitText("Send ₿2,500")
            // The fee row shows the fee itself, as on iOS; the speed is in its sheet.
            .awaitText("₿1,128")
            .awaitText("₿3,628")
            .tapTag(UiTestTags.SendPaymentSubmit)
            .awaitText("Bitcoin sent")
            .tapText("Done")
            .awaitTag(UiTestTags.WalletScreen)
            .awaitDescription("Balance: 46,372 sats")
        assertEquals(1, app.engine.broadcastCount)
        assertEquals(46_372L, app.container.walletManager.state.value.balance)

        // Done cleared the Send tab: nothing is left to send by accident.
        robot.tapTab(Routes.SEND).awaitTag(UiTestTags.SendScreen)
            .assertTagDoesNotExist(UiTestTags.SendRecipient)
        compose.onNodeWithTag(UiTestTags.SendContinue, useUnmergedTree = true).assertIsNotEnabled()
    }

    @Test
    fun maxSendsEverythingLessItsFee() {
        val app = launch()

        robot.tapTab(Routes.SEND)
            .tapTag(UiTestTags.SendMax)
            .awaitText("Using Max")
            .tapTag(UiTestTags.SendContinue)
            .typeIntoTag(UiTestTags.SendDestination, AppTestFixture.RecipientAddress)
            .awaitText("Send ₿48,872")
            // The fee comes out of the amount, so the total is the whole balance.
            .awaitText("₿50,000")
            .tapTag(UiTestTags.SendPaymentSubmit)
            .awaitText("Bitcoin sent")
            .tapText("Done")
            .awaitDescription("Balance: 0 sats")
        assertEquals(1, app.engine.broadcastCount)
    }

    @Test
    fun feeSpeedChangesTheFeeAndTheTotal() {
        val app = review(amountKeys = "2500")

        robot.awaitText("₿1,128")
            .tapTag(UiTestTags.SendNetworkFee)
            .awaitTag(UiTestTags.SendFeeSpeeds)
            .awaitText("About 10 minutes")
            .awaitText("About 1 hour")
            .awaitText("About 1 day")
            .tapText("Fast")
            .assertTagDoesNotExist(UiTestTags.SendFeeSpeeds)
            .awaitText("₿2,820")
            .awaitText("₿5,320")
            // The amount is the recipient's: only the fee and the total moved.
            .awaitText("Send ₿2,500")
            .tapTag(UiTestTags.SendPaymentSubmit)
            .awaitText("Bitcoin sent")
        assertEquals(2_820L, app.engine.transactions.last().feeSats)
        assertEquals(1, app.engine.broadcastCount)
    }

    @Test
    fun feesThatCannotBeLoadedOfferTryAgainAndNeverGuess() {
        val app = launch { it.feeRates = null }

        robot.tapTab(Routes.SEND)
            .tapKeys("2500")
            .tapTag(UiTestTags.SendContinue)
            .typeIntoTag(UiTestTags.SendDestination, AppTestFixture.RecipientAddress)
            .awaitText("Couldn't load network fees")
            .assertTagDoesNotExist(UiTestTags.SendPaymentSubmit)

        compose.runOnIdle { app.engine.feeRates = FakeWalletEngine().feeRates }
        robot.tapText("Try Again")
            .awaitTag(UiTestTags.SendPaymentSubmit)
            .awaitText("₿1,128")
        assertEquals(0, app.engine.broadcastCount)
    }

    @Test
    fun amountAboveTheBalanceCannotContinue() {
        launch()

        robot.tapTab(Routes.SEND)
            .tapKeys("60000")
            .awaitText("Not enough bitcoin")
        compose.onNodeWithTag(UiTestTags.SendContinue, useUnmergedTree = true).assertIsNotEnabled()
    }

    @Test
    fun amountTheFeeDoesNotFitAsksForAnotherAmount() {
        val app = review(amountKeys = "49900", awaitSubmit = false)

        robot.awaitText("Not enough bitcoin to cover the network fee")
            .assertTagDoesNotExist(UiTestTags.SendPaymentSubmit)
        // As on iOS, Send stays and cannot send; back closes the review.
        compose.onNode(
            hasText("Send") and hasClickAction() and hasAnyAncestor(hasTestTag(UiTestTags.SendSheet)),
        ).assertIsNotEnabled()
        Espresso.pressBack()
        robot.assertTagDoesNotExist(UiTestTags.SendSheet)
            // The Send tab still holds what was entered.
            .awaitTag(UiTestTags.SendScreen)
            .awaitTag(UiTestTags.SendRecipient)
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
        robot.tapText("Try Again")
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
            .assertTextDoesNotExist("Try Again")
            .tapButton("View in History")
            .awaitTag(UiTestTags.HistoryScreen)
            .awaitTag(UiTestTags.transactionRow(txid))
        assertEquals(1, app.engine.broadcastCount)
        // Its coins are spoken for until a sync settles what happened.
        assertEquals(46_372L, app.container.walletManager.state.value.balance)
    }

    @Test
    fun addressForAnotherNetworkIsRefusedOnTheSendToFace() {
        launch()

        robot.tapTab(Routes.SEND)
            .tapKeys("2500")
            .tapTag(UiTestTags.SendContinue)
            .awaitText("Send to")
            .typeIntoTag(UiTestTags.SendDestination, FakeAddresses.receive(BitcoinNetwork.Signet, 3))
            .awaitText("This address is for a different Bitcoin network")
            .assertTagDoesNotExist(UiTestTags.SendPaymentSubmit)
            .awaitText("Send to")
    }

    @Test
    fun backFromTheReviewReturnsToSendToAndStaysThere() {
        review(amountKeys = "2500")

        robot.tapDescription("Back")
            .awaitText("Send to")
            .awaitTag(UiTestTags.SendDestination)
        compose.onNodeWithTag(UiTestTags.SendDestination, useUnmergedTree = true)
            .assertTextContains(AppTestFixture.RecipientAddress)
        // The address left in the field must not send the sheet forward again.
        compose.mainClock.advanceTimeBy(2_000)
        robot.awaitText("Send to").assertTagDoesNotExist(UiTestTags.SendPaymentSubmit)
    }

    /** Enters an amount and the fixture's recipient, and waits on the review. */
    @Test
    fun aKeypadKeyAnswersTheInstantItIsTouched() {
        launch()
        robot.tapTab(Routes.SEND).awaitTag(UiTestTags.SendScreen)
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

    private fun review(
        amountKeys: String,
        awaitSubmit: Boolean = true,
        configure: (FakeWalletEngine) -> Unit = {},
    ): LaunchedFixture {
        val app = launch(configure)
        robot.tapTab(Routes.SEND)
            .tapKeys(amountKeys)
            .tapTag(UiTestTags.SendContinue)
            .awaitTag(UiTestTags.SendSheet)
            .typeIntoTag(UiTestTags.SendDestination, AppTestFixture.RecipientAddress)
        if (awaitSubmit) robot.awaitTag(UiTestTags.SendPaymentSubmit)
        return app
    }

    private fun launch(configure: (FakeWalletEngine) -> Unit = {}): LaunchedFixture =
        AppTestFixture.launch(FixtureMode.FundedWithHistory, configure = configure).also {
            launched = it
            robot.awaitTag(UiTestTags.WalletScreen)
        }
}
