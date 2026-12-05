package com.swedishfrenchpress.felt.ui.history

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swedishfrenchpress.felt.Core.DateDisplay
import com.swedishfrenchpress.felt.test.UiFailureArtifactsRule
import com.swedishfrenchpress.felt.test.WalletJourneyRobot
import com.swedishfrenchpress.felt.test.fixtures.AppTestFixture
import com.swedishfrenchpress.felt.test.fixtures.FixtureMode
import com.swedishfrenchpress.felt.test.fixtures.LaunchedFixture
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZoneId

/**
 * Verifies on a real device that toggling [DateDisplay.systemUses24HourClock]
 * redraws the date of an open [TransactionReceiptSheet] live.
 */
@RunWith(AndroidJUnit4::class)
class ClockFormatLiveUpdateJourneyTest {
    @get:Rule(order = 0) val compose = createEmptyComposeRule()
    @get:Rule(order = 1) val artifacts = UiFailureArtifactsRule(compose) { launched?.close() }
    private var launched: LaunchedFixture? = null
    private val robot by lazy { WalletJourneyRobot(compose) }

    @Test
    fun togglingSystemClockUpdatesTheOpenTransactionDetailLive() {
        val previousClock = DateDisplay.systemUses24HourClock
        try {
            val fixture = AppTestFixture.launch(FixtureMode.FundedWithHistory).also { launched = it }
            robot.awaitTag(UiTestTags.WalletScreen)

            val zone = ZoneId.systemDefault()
            val date = fixture.container.walletManager.state.value.transactions
                .first { it.id == fixture.history.sentTxid }
                .dateEpochMillis
            val expected24 = DateDisplay(uses24HourClock = true, zone = zone).dateAndTime(date)
            val expected12 = DateDisplay(uses24HourClock = false, zone = zone).dateAndTime(date)
            assertNotEquals(expected24, expected12)

            compose.runOnIdle { DateDisplay.systemUses24HourClock = true }
            robot.tapTag(UiTestTags.WalletViewAll)
                .awaitTag(UiTestTags.HistoryScreen)
                .tapTag(UiTestTags.transactionRow(fixture.history.sentTxid))
                .awaitTag(UiTestTags.TransactionReceiptSheet)
            compose.onNodeWithText(expected24).performScrollTo().assertIsDisplayed()

            // Toggle to 12-hour while the detail stays open.
            compose.runOnIdle { DateDisplay.systemUses24HourClock = false }
            compose.waitForIdle()
            compose.onNodeWithText(expected12).performScrollTo().assertIsDisplayed()
        } finally {
            DateDisplay.systemUses24HourClock = previousClock
        }
    }
}
