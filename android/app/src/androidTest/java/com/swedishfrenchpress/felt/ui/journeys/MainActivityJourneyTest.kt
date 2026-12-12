package com.swedishfrenchpress.felt.ui.journeys

import android.content.ClipboardManager
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.hasNoClickAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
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

    /**
     * The words someone writes down are the wallet's words: Back then Create,
     * or the screen rebuilt as a light/dark switch rebuilds it, shows the same
     * twelve, and the wallet sealed has them.
     */
    @Test
    fun theSeedWordsStayTheSameThroughOnboarding() {
        // A second Create that made a new seed would get the second one.
        val app = launch(FixtureMode.EmptyWallet) { engine ->
            engine.mnemonicsToGenerate += "legal winner thank year wave sausage worth useful legal winner thank yellow"
            engine.mnemonicsToGenerate += "letter advice cage absurd amount doctor acoustic avoid letter advice cage above"
        }

        robot.awaitTag(UiTestTags.OnboardingRoot)
            .tapTag(UiTestTags.CreateWallet)
        val written = robot.shownSeedWords()
        assertEquals("legal winner thank year wave sausage worth useful legal winner thank yellow", written.joinToString(" "))

        robot.tapDescription("Back")
            .tapTag(UiTestTags.CreateWallet)
        assertEquals("Back, then Create, shows the same words", written, robot.shownSeedWords())

        app.scenario.recreate()
        assertEquals("a rebuilt screen shows the same words", written, robot.shownSeedWords())

        robot.awaitEnabledTag(UiTestTags.SeedSaved)
            .tapTag(UiTestTags.SeedSaved)
            .awaitTag("onboarding-hold-to-seal")
        compose.onNodeWithTag("onboarding-hold-to-seal", useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.OnClick)
        robot.awaitEnabledTag(UiTestTags.OpenRestoredWallet)
            .tapTag(UiTestTags.OpenRestoredWallet)
            .awaitTag(UiTestTags.WalletScreen)
        assertEquals("the wallet sealed has the words written down", written.joinToString(" "), app.engine.mnemonic)
    }

    @Test
    fun copySeedPhraseCtaAppearsAfterShowAllAndCopiesToClipboard() {
        val expectedPhrase = "legal winner thank year wave sausage worth useful legal winner thank yellow"
        launch(FixtureMode.EmptyWallet) { engine ->
            engine.mnemonicsToGenerate += expectedPhrase
        }

        robot.awaitTag(UiTestTags.OnboardingRoot)
            .tapTag(UiTestTags.CreateWallet)
            .awaitText("Your seed phrase", substring = true)

        compose.onAllNodesWithTag(UiTestTags.CopySeedPhrase).assertCountEquals(0)

        robot.showAllSeedWords()
            .awaitEnabledTag(UiTestTags.CopySeedPhrase)
            .awaitText("Copy Seed Phrase")
            .tapTag(UiTestTags.CopySeedPhrase)
            .awaitText("Copied seed phrase")

        compose.runOnIdle {
            val clipboard = InstrumentationRegistry.getInstrumentation().targetContext
                .getSystemService(ClipboardManager::class.java)
            val clip = clipboard?.primaryClip
            assertEquals(expectedPhrase, clip?.getItemAt(0)?.text?.toString())
            assertTrue(
                clip?.description?.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true,
            )
        }

        robot.tapTag("onboarding-seed-toggle-all")
        compose.waitUntil(5_000L) {
            compose.onAllNodesWithTag(UiTestTags.CopySeedPhrase).fetchSemanticsNodes().isEmpty()
        }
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
            .awaitText("Wallet restored")
            .awaitText("Your bitcoin is back.")
            .awaitDescription("21,000 sats")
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
            .awaitText("Wallet restored")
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
            .awaitText("Couldn't reach the server")
            .assertTagDoesNotExist(UiTestTags.OpenRestoredWallet)
        assertEquals(0, app.engine.fullScanCount)
        // The wallet is installed but onboarding is not over until it has looked.
        assertTrue(app.container.walletManager.state.value.needsOnboarding)

        compose.runOnIdle { app.engine.serverReachable = true }
        robot.tapText("Try Again")
            .awaitText("Wallet restored")
            .tapTag(UiTestTags.OpenRestoredWallet)
            .awaitTag(UiTestTags.WalletScreen)
        assertEquals(1, app.engine.fullScanCount)
    }

    /** iOS offers Back beside Try Again: the words are still there to check. */
    @Test
    fun restoreThatCannotReachTheServerCanGoBackToTheWords() {
        val app = launch(FixtureMode.EmptyWallet) { it.serverReachable = false }

        robot.awaitTag(UiTestTags.OnboardingRoot)
            .tapText("Restore Wallet")
            .tapText("Use Seed Phrase")
            .enterSeedPhrase(FakeWalletEngine.TEST_MNEMONIC)
            .tapText("Continue")
            .awaitText("Try Again")
            .tapDescription("Back")
            .awaitText("Enter your 12 words")

        compose.runOnIdle { app.engine.serverReachable = true }
        robot.tapText("Continue")
            .awaitText("Wallet restored")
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
            // Nothing to spend: the empty block stands in for the window, and
            // with nothing to send no address is asked for.
            .awaitTag(UiTestTags.SendEmptyState)
        compose.onAllNodesWithTag(UiTestTags.SendContinue, useUnmergedTree = true).assertCountEquals(0)
        compose.onAllNodesWithTag(UiTestTags.SendEnterAddress, useUnmergedTree = true).assertCountEquals(0)
        robot.tapTab(Routes.HOME)
            .awaitTag(UiTestTags.WalletScreen)
            .tapTab(Routes.SEND)
            .awaitTag(UiTestTags.SendEmptyState)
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
    fun bitcoinLinkWithoutAmountTurnsTheSendTabToTheAmount() {
        launch(FixtureMode.FundedWithHistory, deepLink = "bitcoin:${AppTestFixture.RecipientAddress}")

        robot.awaitTag(UiTestTags.SendScreen)
            // Handed in from outside, the address is not held: the page is
            // the amount at once, with nothing over it.
            .awaitTag(UiTestTags.SendContinue)
            .awaitDescription("Recipient ${AppTestFixture.RecipientAddress}")
            .assertTagDoesNotExist(UiTestTags.SendSheet)
        // The recipient is read, not pressed: Back is the one way back.
        compose.onNodeWithTag(UiTestTags.SendRecipient, useUnmergedTree = true).assert(hasNoClickAction())
        robot.tapTag(UiTestTags.SendBack)
            .awaitTag(UiTestTags.SendEnterAddress)
            .assertTagDoesNotExist(UiTestTags.SendRecipient)
    }

    @Test
    fun bitcoinLinkWithAnAmountTurnsTheSendTabToTheReview() {
        launch(
            FixtureMode.FundedWithHistory,
            deepLink = "bitcoin:${AppTestFixture.RecipientAddress}?amount=0.00012",
        )

        robot.awaitTag(UiTestTags.SendPaymentSubmit)
            .awaitText("Send ₿12,000")
            .awaitTag(UiTestTags.SendFeeSpeeds)
            // The review shows what is still to decide: no total, no fee row.
            .assertTextDoesNotExist("Total")
            .assertTagDoesNotExist(UiTestTags.SendSheet)
            // Back from it is the keypad, with the link's amount on it.
            .tapTag(UiTestTags.SendBack)
            .awaitTag(UiTestTags.SendContinue)
            .awaitDescription("Send amount: 12,000 sats")
    }

    @Test
    fun bitcoinLinkForAnotherNetworkIsRefusedWithAReason() {
        val signetAddress = FakeAddresses.receive(BitcoinNetwork.Signet, 7)
        launch(FixtureMode.FundedWithHistory, deepLink = "bitcoin:$signetAddress")

        robot.awaitText("This address is for a test network. This wallet is on Bitcoin mainnet.")
            .assertTagDoesNotExist(UiTestTags.SendSheet)
            .assertTagDoesNotExist(UiTestTags.SendRecipient)
    }

    /** There is one scanner, the Send tab's block: Scan on the Wallet tab goes there. */
    @Test
    fun walletScanGoesToTheSendTabsBlock() {
        launch(FixtureMode.FundedWithHistory)

        robot.awaitTag(UiTestTags.WalletScreen)
            .tapTag(UiTestTags.WalletScan)
            .awaitTag(UiTestTags.SendScreen)
            .awaitTag(UiTestTags.SendWindow)
            .awaitTag(UiTestTags.SendPaste)
            .awaitTag(UiTestTags.SendEnterAddress)
            .awaitText("Scan a code or paste an address")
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
