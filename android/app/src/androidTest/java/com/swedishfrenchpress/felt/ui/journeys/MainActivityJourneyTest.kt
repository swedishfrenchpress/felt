package com.swedishfrenchpress.felt.ui.journeys

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.test.Compatibility
import com.swedishfrenchpress.felt.test.UiFailureArtifactsRule
import com.swedishfrenchpress.felt.test.WalletJourneyRobot
import com.swedishfrenchpress.felt.test.fixtures.AppTestFixture
import com.swedishfrenchpress.felt.test.fixtures.FixtureMode
import com.swedishfrenchpress.felt.test.fixtures.LaunchedFixture
import com.swedishfrenchpress.felt.testing.FakeAddresses
import com.swedishfrenchpress.felt.testing.FakeWalletEngine
import com.swedishfrenchpress.felt.ui.home.HOME_NEWEST_BLOCKS_TAG
import com.swedishfrenchpress.felt.ui.navigation.Routes
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * App-level behavior tests. Every assertion is made against MainActivity's
 * production navigation and Compose tree.
 */
@RunWith(AndroidJUnit4::class)
class MainActivityJourneyTest {
    @get:Rule(order = 0)
    val compose = createEmptyComposeRule()

    @get:Rule(order = 1)
    val failureArtifacts = UiFailureArtifactsRule(compose) { launched?.close() }

    private val robot by lazy { WalletJourneyRobot(compose) }
    private var launched: LaunchedFixture? = null

    @Test
    fun createWalletRevealAndAcknowledgeSeedReachWallet() {
        val app = launch(FixtureMode.EmptyWallet)

        robot.completeCreateWallet()
            .awaitTag(HOME_NEWEST_BLOCKS_TAG)
        // A new wallet has no history to look for, so it never scans.
        assertEquals(0, app.engine.fullScanCount)
        assertFalse(app.container.walletManager.state.value.needsOnboarding)
    }

    @Test
    fun restoreFromOnboardingShowsWhatItFoundThenOpensTheWallet() {
        val app = launch(FixtureMode.EmptyWallet) { engine ->
            engine.chainAtNextScan = { receive(amountSats = 21_000, index = 0, confirmed = true) }
        }

        robot.awaitTag(UiTestTags.OnboardingRoot)
            .tapText("Restore Wallet")
            .tapText("Use Seed Phrase")
            .enterSeedPhrase(FakeWalletEngine.TEST_MNEMONIC)
            .tapText("Continue")
            .awaitText("Wallet restored.")
            .awaitText("Your wallet is ready.")
            .awaitDescription("Balance: 21,000 sats")
        assertEquals(1, app.engine.fullScanCount)
        assertEquals(FakeWalletEngine.TEST_MNEMONIC, app.engine.mnemonic)
        // Onboarding is not over until the wallet is opened.
        assertTrue(app.container.walletManager.state.value.needsOnboarding)

        robot.tapTag(UiTestTags.OpenRestoredWallet)
            .awaitTag(UiTestTags.WalletScreen)
            .awaitDescription("Balance: 21,000 sats")
            .awaitText("Bitcoin received")
        assertFalse(app.container.walletManager.state.value.needsOnboarding)
    }

    @Test
    fun restoreOfASeedThatWasNeverPaidSaysSo() {
        launch(FixtureMode.EmptyWallet)

        robot.awaitTag(UiTestTags.OnboardingRoot)
            .tapText("Restore Wallet")
            .tapText("Use Seed Phrase")
            .enterSeedPhrase(FakeWalletEngine.TEST_MNEMONIC)
            .tapText("Continue")
            .awaitText("Wallet restored.")
            .awaitText("No bitcoin found for this seed phrase.")
            .tapTag(UiTestTags.OpenRestoredWallet)
            .awaitTag(UiTestTags.WalletScreen)
            .awaitTag(HOME_NEWEST_BLOCKS_TAG)
    }

    @Test
    fun restoreThatCannotReachTheServerOffersTryAgain() {
        val app = launch(FixtureMode.EmptyWallet) { it.serverReachable = false }

        robot.awaitTag(UiTestTags.OnboardingRoot)
            .tapText("Restore Wallet")
            .tapText("Use Seed Phrase")
            .enterSeedPhrase(FakeWalletEngine.TEST_MNEMONIC)
            .tapText("Continue")
            .awaitText("Looking for your bitcoin")
            .awaitText("Couldn't reach the server", substring = true)
            .assertTagDoesNotExist(UiTestTags.OpenRestoredWallet)
        assertEquals(0, app.engine.fullScanCount)
        // The wallet is installed but onboarding is not over until it has looked.
        assertTrue(app.container.walletManager.state.value.needsOnboarding)

        compose.runOnIdle { app.engine.serverReachable = true }
        robot.tapText("Try Again")
            .awaitText("Wallet restored.")
            .tapTag(UiTestTags.OpenRestoredWallet)
            .awaitTag(UiTestTags.WalletScreen)
        assertEquals(1, app.engine.fullScanCount)
    }

    @Test
    @Compatibility
    fun bottomBarOpensOnWalletAndReachesReceiveAndSend() {
        val app = launch(FixtureMode.Seeded)

        robot.awaitTag(UiTestTags.WalletScreen)
            .awaitTag(HOME_NEWEST_BLOCKS_TAG)
            .tapTab(Routes.RECEIVE)
            .awaitTag(UiTestTags.ReceiveScreen)
            .awaitText("Share")
            .tapTab(Routes.SEND)
            .awaitTag(UiTestTags.SendScreen)
            // Nothing to spend: the empty block stands where the keypad would.
            .awaitTag(UiTestTags.SendEmptyState)
            .tapTag(UiTestTags.SendEnterAmount)
            .awaitText("Continue")
            .tapTab(Routes.HOME)
            .awaitTag(UiTestTags.WalletScreen)
        // Leaving with nothing typed puts the empty state back, and with
        // nothing entered there is nothing to continue with.
        robot.tapTab(Routes.SEND)
            .awaitTag(UiTestTags.SendEmptyState)
            .tapTag(UiTestTags.SendEnterAmount)
            .awaitText("Continue")
        compose.onNodeWithTag(UiTestTags.SendContinue, useUnmergedTree = true).assertIsNotEnabled()
        assertEquals(0, app.engine.broadcastCount)
    }

    @Test
    fun settingsSubscreenRoundTripReturnsToTheWalletTab() {
        launch(FixtureMode.Seeded)

        robot.awaitTag(UiTestTags.WalletScreen)
            .tapDescription("Settings")
            .awaitTag(UiTestTags.SettingsScreen)
            .tapText("Backup & Restore")
            .awaitText("Backup seed phrase")
            .tapDescription("Back")
            .awaitTag(UiTestTags.SettingsScreen)
            .tapDescription("Back")
            .awaitTag(UiTestTags.WalletScreen)
    }

    @Test
    fun settingsPersistAcrossActivityRecreationAndDeleteCanCancel() {
        val fixture = launch(FixtureMode.Seeded)
        val initialUseBitcoinSymbol =
            fixture.container.settingsManager.state.value.useBitcoinSymbol

        robot.awaitTag(UiTestTags.WalletScreen)
            .tapDescription("Settings")
            .awaitTag(UiTestTags.SettingsScreen)
            .tapTag(UiTestTags.BitcoinSymbolToggle)
        compose.waitUntil(WalletJourneyRobot.DefaultTimeout) {
            fixture.container.settingsManager.state.value.useBitcoinSymbol != initialUseBitcoinSymbol
        }
        fixture.scenario.recreate()
        robot.awaitTag(UiTestTags.SettingsScreen)
            .scrollToText(UiTestTags.SettingsList, "Delete Wallet")
            .tapText("Delete Wallet")
            .awaitText("Delete wallet?")
            .tapText("Cancel")
            .awaitTag(UiTestTags.SettingsScreen)
        assertEquals(
            !initialUseBitcoinSymbol,
            fixture.container.settingsManager.state.value.useBitcoinSymbol,
        )
        // Cancel left the wallet where it was.
        assertTrue(fixture.engine.isOpen)
        assertFalse(fixture.container.walletManager.state.value.needsOnboarding)
    }

    @Test
    fun bitcoinLinkWithoutAmountPinsItsAddressOnTheSendTab() {
        launch(FixtureMode.FundedWithHistory, deepLink = "bitcoin:${AppTestFixture.RecipientAddress}")

        robot.awaitTag(UiTestTags.SendScreen)
            .awaitTag(UiTestTags.SendRecipient)
            .awaitDescription("Recipient ${AppTestFixture.RecipientAddress}")
            // The address is set; what is missing is the amount.
            .assertTagDoesNotExist(UiTestTags.SendSheet)
            .tapDescription("Remove address")
            .assertTagDoesNotExist(UiTestTags.SendRecipient)
    }

    @Test
    fun bitcoinLinkWithAnAmountOpensTheReview() {
        launch(
            FixtureMode.FundedWithHistory,
            deepLink = "bitcoin:${AppTestFixture.RecipientAddress}?amount=0.00012",
        )

        robot.awaitTag(UiTestTags.SendSheet)
            .awaitTag(UiTestTags.SendPaymentSubmit)
            .awaitText("Send ₿12,000")
            .awaitText("Network fee")
            .awaitText("Total")
    }

    @Test
    fun bitcoinLinkForAnotherNetworkIsRefusedWithAReason() {
        val signetAddress = FakeAddresses.receive(BitcoinNetwork.Signet, 7)
        launch(FixtureMode.FundedWithHistory, deepLink = "bitcoin:$signetAddress")

        robot.awaitText("This address is for a different Bitcoin network")
            .assertTagDoesNotExist(UiTestTags.SendSheet)
            .assertTagDoesNotExist(UiTestTags.SendRecipient)
    }

    @Test
    fun scannerCanCloseAfterCameraPermissionDenyAndAllow() {
        launch(FixtureMode.Seeded)

        robot.awaitTag(UiTestTags.WalletScreen)
            .tapTag(UiTestTags.WalletScan)
            .awaitTag(UiTestTags.ScannerRoot)
            .awaitText("Scan QR Code")
            .awaitText("Camera Access Needed")
            .awaitDescription("Close")
            .tapDescription("Close")
            .awaitTag(UiTestTags.WalletScreen)
            .tapTag(UiTestTags.WalletScan)
            .awaitTag(UiTestTags.ScannerRoot)
            .awaitText("Scan QR Code")
            .awaitText("Camera Access Needed")
            .tapText("Allow Camera")
            .awaitText("Camera Ready")
            .awaitDescription("Close")
            .tapDescription("Close")
            .awaitTag(UiTestTags.WalletScreen)
    }

    @Test
    @Compatibility
    fun theThreeTabsAndHistoryPassAutomatedAccessibilityChecks() {
        compose.enableAccessibilityChecks()
        launch(FixtureMode.FundedWithHistory)

        robot.awaitTag(UiTestTags.WalletScreen)
            .tapTab(Routes.RECEIVE)
            .awaitTag(UiTestTags.ReceiveScreen)
            .tapTab(Routes.SEND)
            .awaitTag(UiTestTags.SendScreen)
            .tapTab(Routes.HOME)
            .awaitTag(UiTestTags.WalletScreen)
            // One final framework action on the last critical screen.
            .tapTag(UiTestTags.WalletViewAll)
            .awaitTag(UiTestTags.HistoryScreen)
    }

    private fun launch(
        mode: FixtureMode,
        deepLink: String? = null,
        configure: (FakeWalletEngine) -> Unit = {},
    ): LaunchedFixture = AppTestFixture.launch(mode, deepLink, configure = configure).also { launched = it }
}
