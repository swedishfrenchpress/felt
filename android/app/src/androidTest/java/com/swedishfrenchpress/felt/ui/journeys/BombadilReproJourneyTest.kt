package com.swedishfrenchpress.felt.ui.journeys

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swedishfrenchpress.felt.test.UiFailureArtifactsRule
import com.swedishfrenchpress.felt.test.WalletJourneyRobot
import com.swedishfrenchpress.felt.test.fixtures.AppTestFixture
import com.swedishfrenchpress.felt.test.fixtures.FixtureMode
import com.swedishfrenchpress.felt.test.fixtures.LaunchedFixture
import com.swedishfrenchpress.felt.ui.navigation.Routes
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Deterministic regression tests shrunk from findings discovered by the
 * Bombadil-inspired Pixel 7a property explorer.
 */
@RunWith(AndroidJUnit4::class)
class BombadilReproJourneyTest {
    @get:Rule(order = 0)
    val compose = createEmptyComposeRule()

    @get:Rule(order = 1)
    val failureArtifacts = UiFailureArtifactsRule(compose) { launched?.close() }

    private val robot by lazy { WalletJourneyRobot(compose) }
    private var launched: LaunchedFixture? = null

    private fun launch(): LaunchedFixture =
        AppTestFixture.launch(FixtureMode.FundedWithHistory).also {
            launched = it
            robot.awaitTag(UiTestTags.WalletScreen)
        }

    @Test
    fun tappingWalletTabFromHistoryReturnsToWallet() {
        launch()

        robot.tapTag(UiTestTags.WalletViewAll)
            .awaitTag(UiTestTags.HistoryScreen)
            .tapTab(Routes.HOME)
            .awaitTag(UiTestTags.WalletScreen)
    }

    @Test
    fun tappingWalletTabFromSettingsAndVaultReturnsToWallet() {
        launch()

        // Settings -> Theme -> tap Wallet tab -> returns directly to Wallet root.
        robot.tapTag(UiTestTags.WalletSettings)
            .awaitTag(UiTestTags.SettingsScreen)
            .tapTag(UiTestTags.SettingsTheme)
            .awaitTag(UiTestTags.SettingsThemeScreen)
            .tapTab(Routes.HOME)
            .awaitTag(UiTestTags.WalletScreen)

        // Vault -> tap Wallet tab -> returns directly to Wallet root.
        robot.tapTag(UiTestTags.WalletVaultRow)
            .awaitTag(UiTestTags.VaultIntro)
            .tapTab(Routes.HOME)
            .awaitTag(UiTestTags.WalletScreen)
    }

    @Test
    fun tappingPinnedHeaderBackgroundDoesNotClickScrolledOutRow() {
        launch()

        // Scroll Home upward so rows move behind PinnedTop.
        compose.onNodeWithTag(UiTestTags.WalletScreen, useUnmergedTree = true).performTouchInput {
            swipeUp(startY = bottom * 0.75f, endY = top + 120f)
        }
        compose.waitForIdle()

        // Tap the empty header background midpoint between Settings and Scan QR.
        val settingsBounds = robot.boundsOfTag(UiTestTags.WalletSettings)
        val scanBounds = robot.boundsOfTag(UiTestTags.WalletScan)
        val midpoint = Offset(
            x = (settingsBounds.right + scanBounds.left) / 2f,
            y = (settingsBounds.top + settingsBounds.bottom) / 2f,
        )
        compose.onNodeWithTag(UiTestTags.WalletScreen, useUnmergedTree = true).performTouchInput {
            click(midpoint)
        }
        compose.waitForIdle()

        robot.assertTagDoesNotExist(UiTestTags.TransactionReceiptSheet)
            .awaitTag(UiTestTags.WalletScreen)
    }

    @Test
    fun historySearchAndFilterSurviveActivityRecreation() {
        val app = launch()

        robot.tapTag(UiTestTags.WalletViewAll)
            .awaitTag(UiTestTags.HistoryScreen)
            .tapDescription("Filter transactions")
            .tapText("Completed")
            .tapDescription("Search history")
            .typeIntoTag(UiTestTags.HistorySearch, "sent")

        app.scenario.recreate()
        compose.waitForIdle()

        robot.awaitTag(UiTestTags.HistoryScreen)
            .awaitTag(UiTestTags.HistorySearch)
        compose.onNodeWithTag(UiTestTags.HistorySearch, useUnmergedTree = true)
            .assertTextContains("sent")
    }

    @Test
    fun historyWhitespaceQueryShowsEmptyStateNotNoResults() {
        val app = launch()

        // Confirm the one pending transaction first so "Pending" in the filter
        // menu is unique and selecting it yields zero matching rows.
        app.engine.confirm(app.history.pendingTxid)
        app.sync()

        robot.tapTag(UiTestTags.WalletViewAll)
            .awaitTag(UiTestTags.HistoryScreen)
            .tapDescription("Filter transactions")
            .tapText("Pending")
            .awaitText("Nothing Here")
            .tapDescription("Search history")
            .typeIntoTag(UiTestTags.HistorySearch, "   ")
            .awaitText("Nothing Here")
            .assertTextDoesNotExist("No Results")
    }
}
