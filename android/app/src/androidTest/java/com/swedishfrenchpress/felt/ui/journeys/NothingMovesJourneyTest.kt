package com.swedishfrenchpress.felt.ui.journeys

import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swedishfrenchpress.felt.test.UiFailureArtifactsRule
import com.swedishfrenchpress.felt.test.WalletJourneyRobot
import com.swedishfrenchpress.felt.test.fixtures.AppTestFixture
import com.swedishfrenchpress.felt.test.fixtures.FixtureMode
import com.swedishfrenchpress.felt.test.fixtures.LaunchedFixture
import com.swedishfrenchpress.felt.ui.navigation.Routes
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * PRODUCT.md, "Nothing moves unless you moved it": a message that arrives
 * after a screen is drawn takes a line that was kept for it, and a label
 * that changes does not push what is beside it. Each test reads where
 * something sits, lets the answer land, and reads it again.
 */
@RunWith(AndroidJUnit4::class)
class NothingMovesJourneyTest {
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
    fun aServerThatCannotBeReachedIsSaidUnderTheBalanceAndMovesNoPayment() {
        val app = launch()
        // The first payment's title and the link under the last one: if the
        // list were pushed down, both would move.
        val firstRow = robot.boundsOfText("Receiving Bitcoin")
        val before = robot.boundsOfTag(UiTestTags.WalletViewAll)

        compose.runOnIdle { app.engine.serverReachable = false }
        app.sync()
        // One short line where the fiat value sits; TalkBack gets the whole thought.
        robot.awaitText("Couldn't reach the server")
            .awaitDescription("Couldn't reach the server. Your balance may be out of date.")
            .awaitTag(UiTestTags.WalletOutOfDate)
        assertEquals(firstRow, robot.boundsOfText("Receiving Bitcoin"))
        assertEquals(before, robot.boundsOfTag(UiTestTags.WalletViewAll))
        // The last known balance stays on screen.
        robot.awaitDescription("Balance: 50,000 sats")

        compose.runOnIdle { app.engine.serverReachable = true }
        app.sync()
        robot.assertTagDoesNotExist(UiTestTags.WalletOutOfDate)
        assertEquals(firstRow, robot.boundsOfText("Receiving Bitcoin"))
        assertEquals(before, robot.boundsOfTag(UiTestTags.WalletViewAll))
    }

    @Test
    fun aRefusedAddressDoesNotMoveTheFieldOrScan() {
        launch()
        robot.tapTab(Routes.SEND)
            .tapKeys("2500")
            .tapTag(UiTestTags.SendContinue)
            .typeIntoTag(UiTestTags.SendDestination, "hello")
        val field = robot.boundsOfTag(UiTestTags.SendDestination)
        val scan = robot.boundsOfTag(UiTestTags.SendToScan)

        compose.onNodeWithTag(UiTestTags.SendDestination, useUnmergedTree = true).performImeAction()
        robot.awaitText("Not a Bitcoin address")
        assertEquals(field, robot.boundsOfTag(UiTestTags.SendDestination))
        assertEquals(scan, robot.boundsOfTag(UiTestTags.SendToScan))
    }

    @Test
    fun aRefusedServerDoesNotMoveSaveOrUseDefault() {
        val app = launch()
        robot.tapDescription("Settings")
            .tapTag(UiTestTags.SettingsServer)
            .awaitTag(UiTestTags.ServerScreen)
            .replaceTextInTag(UiTestTags.ServerUrl, "https://nobody.example.com/api")
        val save = robot.boundsOfTag(UiTestTags.ServerSave)
        val useDefault = robot.boundsOfTag(UiTestTags.ServerUseDefault)

        compose.runOnIdle { app.engine.serverReachable = false }
        robot.tapTag(UiTestTags.ServerSave)
            .awaitText("Couldn't connect to this server")
        assertEquals(save, robot.boundsOfTag(UiTestTags.ServerSave))
        assertEquals(useDefault, robot.boundsOfTag(UiTestTags.ServerUseDefault))
    }

    @Test
    fun usingMaxDoesNotMoveTheAvailableBalance() {
        launch()
        robot.tapTab(Routes.SEND).awaitTag(UiTestTags.SendScreen)
        val balance = robot.boundsOfText("available", substring = true)
        val max = robot.boundsOfText("Max")

        robot.tapTag(UiTestTags.SendMax).awaitText("Using Max")
        assertEquals(balance, robot.boundsOfText("available", substring = true))
        // The longer label starts where the short one did and runs on to the right.
        val usingMax = robot.boundsOfText("Using Max")
        assertEquals(max.left, usingMax.left, 1f)
        assertEquals(max.top, usingMax.top, 1f)
        assertTrue(usingMax.right > max.right)

        robot.tapKeys("1").awaitText("Max")
        assertEquals(balance, robot.boundsOfText("available", substring = true))
        assertEquals(max, robot.boundsOfText("Max"))
    }
}
