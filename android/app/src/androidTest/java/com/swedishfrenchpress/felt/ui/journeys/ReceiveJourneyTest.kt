package com.swedishfrenchpress.felt.ui.journeys

import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swedishfrenchpress.felt.test.Compatibility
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

/** The Receive tab: an address ready to be paid, and a payment arriving at it. */
@RunWith(AndroidJUnit4::class)
class ReceiveJourneyTest {
    @get:Rule(order = 0)
    val compose = createEmptyComposeRule()

    @get:Rule(order = 1)
    val failureArtifacts = UiFailureArtifactsRule(compose) { launched?.close() }

    private val robot by lazy { WalletJourneyRobot(compose) }
    private var launched: LaunchedFixture? = null

    @Test
    @Compatibility
    fun receiveShowsTheNextUnusedAddressAndUseNewAddressMovesOn() {
        val app = receive(FixtureMode.Seeded)

        robot.awaitDescription(shown(app.engine.address(0)))
            .awaitText("Copy")
            .awaitText("Share")
            // One button in the top corner, named for what it does.
            .awaitDescription("Use new address")
            .tapTag(UiTestTags.ReceiveNewAddress)
            .awaitDescription(shown(app.engine.address(1)))
            .assertDescriptionDoesNotExist(shown(app.engine.address(0)))
    }

    @Test
    fun copySaysCopiedInPlaceAndTheWholeAddressIsOneTapTarget() {
        val app = receive(FixtureMode.Seeded)

        robot.tapText("Copy")
            .awaitText("Copied")
            // The label goes back by itself.
            .awaitText("Copy", timeoutMillis = 6_000)
            // The address is one control: tapping it copies too.
            .tapTag(UiTestTags.ReceiveAddress)
            .awaitDescription(shown(app.engine.address(0)))
    }

    @Test
    fun anAddressThatHasBeenPaidIsNotOfferedAgain() {
        // The funded wallet was paid at its first two addresses.
        val app = receive(FixtureMode.FundedWithHistory)

        robot.awaitDescription(shown(app.engine.address(2)))
    }

    @Test
    fun useNewAddressStopsAtTwentyUnusedAddresses() {
        val app = receive(FixtureMode.Seeded)

        repeat(19) { step ->
            robot.tapTag(UiTestTags.ReceiveNewAddress)
                .awaitDescription(shown(app.engine.address(step + 1)))
        }
        robot.assertTagIsNotEnabled(UiTestTags.ReceiveNewAddress)
    }

    @Test
    fun requestAmountPutsTheAmountOnThePageAndCanBeCleared() {
        receive(FixtureMode.Seeded)

        robot.tapText("Request amount")
            .tapKeys("1500")
            .tapText("Done")
            .awaitDescription("Requested amount: 1,500 sats")
            // Done on an empty keypad takes the amount away again.
            .tapText("Request amount")
            .tapDescription("Delete. Long press to clear.")
            .tapDescription("Delete. Long press to clear.")
            .tapDescription("Delete. Long press to clear.")
            .tapDescription("Delete. Long press to clear.")
            .tapText("Done")
            .awaitTag(UiTestTags.ReceiveAddress)
            .assertTextDoesNotExist("1,500", substring = true)
    }

    @Test
    fun paymentSeenOnTheReceiveTabTakesOverThePageUntilDone() {
        val app = receive(FixtureMode.Seeded)
        val wallet = app.container.walletManager
        robot.awaitDescription(shown(app.engine.address(0)))

        // Seen in the mempool: the tab's own poll finds it, and it is not
        // money yet.
        val txid = app.engine.receive(amountSats = 4_200, index = 0)
        robot.awaitText("Receiving Bitcoin", timeoutMillis = PollTimeout)
            .awaitTag(UiTestTags.ReceivePayment)
            .awaitDescription("4,200 sats, pending")
            // The address it is arriving at stays under the amount.
            .awaitDescription(shown(app.engine.address(0)))
            // Done is the only way on from a payment.
            .assertTagDoesNotExist(UiTestTags.ReceiveNewAddress)
        assertTrue(0 in app.engine.addressSyncs)
        assertEquals(0L, wallet.state.value.balance)

        // In a block: the same page says so, and now the balance has it.
        app.engine.confirm(txid)
        robot.awaitText("Bitcoin received", timeoutMillis = PollTimeout)
            .awaitDescription("4,200 sats, received")
        assertEquals(4_200L, wallet.state.value.balance)

        // Done goes back to a code, for an address that has not been paid.
        robot.tapText("Done")
            .awaitText("Receive")
            .awaitDescription(shown(app.engine.address(1)))
            .assertTagDoesNotExist(UiTestTags.ReceivePayment)
            .awaitTag(UiTestTags.ReceiveNewAddress)
    }

    private fun receive(mode: FixtureMode): LaunchedFixture =
        AppTestFixture.launch(mode).also {
            launched = it
            robot.awaitTag(UiTestTags.WalletScreen)
                .tapTab(Routes.RECEIVE)
                .awaitTag(UiTestTags.ReceiveScreen)
        }

    /** The Receive tab writes the address whole, in groups; TalkBack reads it as one. */
    private fun shown(address: String) = "Bitcoin address, $address"

    private companion object {
        /** The tab asks about its address every ten seconds. */
        const val PollTimeout = 40_000L
    }
}
