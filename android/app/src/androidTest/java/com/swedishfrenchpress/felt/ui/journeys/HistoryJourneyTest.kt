package com.swedishfrenchpress.felt.ui.journeys

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swedishfrenchpress.felt.Core.TransactionDisplay
import com.swedishfrenchpress.felt.test.Compatibility
import com.swedishfrenchpress.felt.test.UiFailureArtifactsRule
import com.swedishfrenchpress.felt.test.WalletJourneyRobot
import com.swedishfrenchpress.felt.test.fixtures.AppTestFixture
import com.swedishfrenchpress.felt.test.fixtures.FixtureMode
import com.swedishfrenchpress.felt.test.fixtures.LaunchedFixture
import com.swedishfrenchpress.felt.ui.blocks.BLOCK_CONFIRMATION_TAG
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Wallet tab's recent activity, History and a transaction's detail, on a
 * wallet with one confirmed payment in, one confirmed payment out and one
 * payment still on its way.
 */
@RunWith(AndroidJUnit4::class)
class HistoryJourneyTest {
    @get:Rule(order = 0)
    val compose = createEmptyComposeRule()

    @get:Rule(order = 1)
    val failureArtifacts = UiFailureArtifactsRule(compose) { launched?.close() }

    private val robot by lazy { WalletJourneyRobot(compose) }
    private var launched: LaunchedFixture? = null

    @Test
    @Compatibility
    fun walletShowsRecentActivityAndViewAllOpensHistory() {
        val app = launch()

        robot.awaitDescription("Balance: 50,000 sats")
            // Section headers are set in capitals.
            .awaitText("RECENT ACTIVITY")
            .awaitText("Bitcoin received")
            .awaitText("Bitcoin sent")
            .awaitText("Receiving Bitcoin")
            .tapTag(UiTestTags.WalletViewAll)
            .awaitTag(UiTestTags.HistoryScreen)
            .awaitTag(UiTestTags.transactionRow(app.history.receivedTxid))
            .awaitTag(UiTestTags.transactionRow(app.history.sentTxid))
            .awaitTag(UiTestTags.transactionRow(app.history.pendingTxid))
            .tapDescription("Back")
            .awaitTag(UiTestTags.WalletScreen)
    }

    @Test
    fun historyFiltersByStatusAndSearchesByAddress() {
        val app = history()

        pickFilter("Pending only")
        robot.awaitTag(UiTestTags.transactionRow(app.history.pendingTxid))
            .assertTagDoesNotExist(UiTestTags.transactionRow(app.history.sentTxid))
        pickFilter("Completed only")
        robot.awaitTag(UiTestTags.transactionRow(app.history.sentTxid))
            .assertTagDoesNotExist(UiTestTags.transactionRow(app.history.pendingTxid))
        pickFilter("All transactions")
        robot.tapDescription("Search history")
            .typeIntoTag(UiTestTags.HistorySearch, AppTestFixture.RecipientAddress.takeLast(8))
            .awaitTag(UiTestTags.transactionRow(app.history.sentTxid))
            .assertTagDoesNotExist(UiTestTags.transactionRow(app.history.receivedTxid))
            .replaceTextInTag(UiTestTags.HistorySearch, "no such payment")
            .awaitText("No Results")
    }

    @Test
    fun sentPaymentDetailShowsStatusFeeAddressAndTransactionId() {
        val app = history()

        robot.tapTag(UiTestTags.transactionRow(app.history.sentTxid))
            .awaitTag(UiTestTags.TransactionReceiptSheet)
        receipt("Bitcoin sent")
        // Status and Date are the block card's: its stage, and when it settled.
        receiptCard("Settled")
        receipt("Network fee")
        receipt("₿500")
        receipt("Address")
        receipt(TransactionDisplay.middleTruncated(AppTestFixture.RecipientAddress))
        receipt("Transaction ID")
        receipt(TransactionDisplay.middleTruncated(app.history.sentTxid))
        receipt("View transaction in block explorer")
        robot.pressSystemBack()
            .assertTagDoesNotExist(UiTestTags.TransactionReceiptSheet)
            .awaitTag(UiTestTags.HistoryScreen)
    }

    @Test
    fun receivedPaymentDetailHasNoFeeAndNamesItsOwnAddress() {
        val app = history()

        robot.tapTag(UiTestTags.transactionRow(app.history.receivedTxid))
            .awaitTag(UiTestTags.TransactionReceiptSheet)
        receipt("Bitcoin received")
        receiptCard("Settled")
        receipt(TransactionDisplay.middleTruncated(app.engine.address(0)))
        // The sender paid the fee; it is not this wallet's to report.
        robot.assertTextDoesNotExist("Network fee")
    }

    @Test
    fun openDetailTurnsFromPendingToConfirmedInPlace() {
        val app = history()

        robot.tapTag(UiTestTags.transactionRow(app.history.pendingTxid))
            .awaitTag(UiTestTags.TransactionReceiptSheet)
        receipt("Receiving Bitcoin")
        receiptCard("Pending")

        app.engine.confirm(app.history.pendingTxid)
        app.sync()
        receipt("Bitcoin received")
        receiptCard("Settled")
        robot.assertTextDoesNotExist("Pending")
    }

    @Test
    fun confirmedPaymentReachesTheBalanceOnTheWalletTab() {
        val app = launch()
        robot.awaitDescription("Balance: 50,000 sats")
            .awaitText("Receiving Bitcoin")

        // Waiting in the mempool it is a row only. Its first block makes it money.
        app.engine.confirm(app.history.pendingTxid)
        app.sync()
        robot.awaitDescription("Balance: 52,100 sats")
            .assertTextDoesNotExist("Receiving Bitcoin")
        assertEquals(52_100L, app.container.walletManager.state.value.balance)
    }

    /** Picks from the filter menu. Its items carry a selected state; a row that says "Pending" does not. */
    private fun pickFilter(label: String) {
        robot.tapDescription("Filter transactions")
        val item = hasText(label) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)
        compose.waitUntil(WalletJourneyRobot.DefaultTimeout) {
            compose.onAllNodes(item).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNode(item).performClick()
    }

    /** A line of the open transaction detail. */
    private fun receipt(text: String) {
        val matcher = hasText(text) and hasAnyAncestor(hasTestTag(UiTestTags.TransactionReceiptSheet))
        compose.waitUntil(WalletJourneyRobot.DefaultTimeout) {
            compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    /** The block confirmation card on the receipt, one element whose words start with [title]. */
    private fun receiptCard(title: String) {
        val matcher = hasTestTag(BLOCK_CONFIRMATION_TAG) and
            hasContentDescription("$title.", substring = true) and
            hasAnyAncestor(hasTestTag(UiTestTags.TransactionReceiptSheet))
        compose.waitUntil(WalletJourneyRobot.DefaultTimeout) {
            compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun history(): LaunchedFixture = launch().also {
        robot.tapTag(UiTestTags.WalletViewAll).awaitTag(UiTestTags.HistoryScreen)
    }

    private fun launch(): LaunchedFixture =
        AppTestFixture.launch(FixtureMode.FundedWithHistory).also {
            launched = it
            robot.awaitTag(UiTestTags.WalletScreen)
        }
}
