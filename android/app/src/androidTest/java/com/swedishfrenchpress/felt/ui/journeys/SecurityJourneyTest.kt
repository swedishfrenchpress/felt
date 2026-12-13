package com.swedishfrenchpress.felt.ui.journeys

import android.content.ClipboardManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.swedishfrenchpress.felt.test.UiFailureArtifactsRule
import com.swedishfrenchpress.felt.test.WalletJourneyRobot
import com.swedishfrenchpress.felt.test.fixtures.*
import com.swedishfrenchpress.felt.testing.FakeWalletEngine
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real app security screens with only the OS authentication response replaced. */
@RunWith(AndroidJUnit4::class)
class SecurityJourneyTest {
    @get:Rule(order = 0) val compose = createEmptyComposeRule()
    @get:Rule(order = 1) val artifacts = UiFailureArtifactsRule(compose) { fixture?.close() }
    private val robot by lazy { WalletJourneyRobot(compose) }
    private var fixture: LaunchedFixture? = null
    private var allowAuthentication = false
    private val challenges = mutableListOf<String>()

    private fun settings(): LaunchedFixture = AppTestFixture.launch(
        FixtureMode.Seeded,
        authenticate = { reason -> challenges += reason; allowAuthentication },
    ).also {
        fixture = it
        robot.awaitTag(UiTestTags.WalletScreen).tapDescription("Settings").awaitTag(UiTestTags.SettingsScreen)
    }

    @Test fun rejectedAppLockEnablementStaysOffThenSuccessfulRetryPersists() {
        val app = settings()
        robot.tapText("App Lock")
        // App Lock opens a sheet; its switch is the one tagged in it.
        val toggle = compose.onNodeWithTag("app-lock-toggle", useUnmergedTree = true)
        toggle.performClick()
        robot.awaitText("App Lock is still off. Try turning it on again.")
        toggle.assertIsOff()
        assertFalse(app.container.settingsManager.state.value.appLockEnabled)
        compose.runOnIdle { allowAuthentication = true }
        toggle.performClick()
        compose.waitUntil { app.container.settingsManager.state.value.appLockEnabled }
        toggle.assertIsOn()
        robot.awaitText("Before sending")
        app.scenario.recreate()
        robot.tapText("App Lock")
        compose.onNodeWithTag("app-lock-toggle", useUnmergedTree = true).assertIsOn()
        assertTrue(challenges.contains("Confirm to enable App Lock"))
    }

    @Test fun seedRevealRequiresAuthenticationEvenWithAppLockOff() {
        val app = settings()
        assertFalse(app.container.settingsManager.state.value.appLockEnabled)
        robot.tapText("Backup & Restore").tapText("Backup seed phrase").awaitText("Reveal Recovery Phrase")
            .tapText("Reveal Recovery Phrase")
        compose.waitUntil { challenges.isNotEmpty() }
        robot.assertTextDoesNotExist("Copy Recovery Phrase")
        compose.runOnIdle { allowAuthentication = true }
        robot.tapText("Reveal Recovery Phrase").awaitText("Copy Recovery Phrase")
        assertTrue(challenges.contains("Reveal your seed phrase"))
        val challengesBeforeCopy = challenges.size
        robot.tapText("Copy Recovery Phrase").awaitText("Copied recovery phrase")
        assertEquals(
            "Copying an already-revealed phrase must not prompt for authentication again",
            challengesBeforeCopy,
            challenges.size,
        )
        compose.runOnIdle {
            val clipboard = InstrumentationRegistry.getInstrumentation().targetContext
                .getSystemService(ClipboardManager::class.java)
            val clip = clipboard?.primaryClip
            assertEquals(FakeWalletEngine.TEST_MNEMONIC, clip?.getItemAt(0)?.text?.toString())
            assertTrue(
                clip?.description?.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true,
            )
        }
        robot.pressSystemBack().tapText("Backup seed phrase").awaitText("Reveal Recovery Phrase")
        robot.assertTextDoesNotExist("Copy Recovery Phrase")
    }

    @Test fun cancellingRestorePreservesExistingWalletAndReturnsToSettings() {
        fixture = AppTestFixture.launch(FixtureMode.FundedWithHistory)
        val app = fixture!!
        robot.awaitTag(UiTestTags.WalletScreen).tapDescription("Settings")
            .tapText("Backup & Restore").tapText("Restore").awaitText("Restore Wallet")
        // The seed field opens with the keyboard up; a first back press
        // only puts the keyboard away, as on any Android screen.
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        robot.pressSystemBack().awaitText("Backup seed phrase")
        assertEquals(AppTestFixture.FundedBalance, app.container.walletManager.state.value.balance)
        assertEquals(3, app.container.walletManager.state.value.transactions.size)
        assertEquals(1, app.engine.openCount)
        robot.tapDescription("Back").awaitTag(UiTestTags.SettingsScreen)
    }

    @Test fun systemBackIsHeldOnceTheRestoreHasStartedAndWorksAgainAfterIt() {
        fixture = AppTestFixture.launch(FixtureMode.FundedWithHistory)
        val app = fixture!!
        // A server that does not answer keeps the restore on its scan.
        compose.runOnIdle { app.engine.serverReachable = false }
        robot.awaitTag(UiTestTags.WalletScreen).tapDescription("Settings")
            .tapText("Backup & Restore").tapText("Restore").awaitText("Restore Wallet")
            .enterSeedPhrase(FakeWalletEngine.TEST_MNEMONIC)
            .tapText("Next")
            .awaitText("Try Again")
        // The scan is forward-only: back, by button or gesture, stays put.
        robot.pressSystemBack().awaitText("Try Again")
        robot.assertTextDoesNotExist("Backup seed phrase")

        compose.runOnIdle { app.engine.serverReachable = true }
        robot.tapText("Try Again")
            .awaitText("Wallet restored")
            .tapText("Done")
            .awaitText("Backup seed phrase")
        // Past the restore, back is back again.
        robot.pressSystemBack().awaitTag(UiTestTags.SettingsScreen)
    }

    /**
     * Settings, Backup & Restore, Rescan wallet: the restore's full scan
     * without the words. A server that cannot be reached offers Try Again;
     * the search ends on the balance.
     */
    @Test fun rescanWalletLooksForTheBitcoinAgainWithoutTheWords() {
        fixture = AppTestFixture.launch(FixtureMode.FundedWithHistory)
        val app = fixture!!
        compose.runOnIdle { app.engine.serverReachable = false }
        robot.awaitTag(UiTestTags.WalletScreen).tapDescription("Settings")
            .tapText("Backup & Restore").tapText("Rescan wallet")
            .awaitTag(UiTestTags.RescanScreen)
            .awaitText("Try Again")
        assertEquals(0, app.engine.fullScanCount)

        compose.runOnIdle { app.engine.serverReachable = true }
        robot.tapText("Try Again")
            .awaitText("Rescan complete")
            .awaitText("Your balance is up to date.")
            .tapText("Done")
            .awaitText("Backup seed phrase")
        assertEquals(1, app.engine.fullScanCount)
        assertEquals(AppTestFixture.FundedBalance, app.container.walletManager.state.value.balance)
    }

    @Test fun restoringTheSameSeedLooksAgainWithoutReplacingTheWallet() {
        fixture = AppTestFixture.launch(FixtureMode.FundedWithHistory)
        val app = fixture!!
        val deletedBefore = app.engine.storedWalletsDeleted
        robot.awaitTag(UiTestTags.WalletScreen).tapDescription("Settings")
            .tapText("Backup & Restore").tapText("Restore").awaitText("Restore Wallet")
            .enterSeedPhrase(FakeWalletEngine.TEST_MNEMONIC)
            .tapText("Next")
            .awaitText("Wallet restored")
            .awaitText("Your wallet is ready.")
            .tapText("Done")
            .awaitText("Backup seed phrase")
        // Nothing to confirm and nothing deleted: the same wallet, scanned again.
        assertEquals(1, app.engine.fullScanCount)
        assertEquals(deletedBefore, app.engine.storedWalletsDeleted)
        assertEquals(AppTestFixture.FundedBalance, app.container.walletManager.state.value.balance)
    }

    @Test fun restoringAnotherSeedAsksBeforeReplacingTheWallet() {
        fixture = AppTestFixture.launch(FixtureMode.FundedWithHistory)
        val app = fixture!!
        val otherSeed = "zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo wrong"
        val deletedBefore = app.engine.storedWalletsDeleted
        robot.awaitTag(UiTestTags.WalletScreen).tapDescription("Settings")
            .tapText("Backup & Restore").tapText("Restore").awaitText("Restore Wallet")
            .enterSeedPhrase(otherSeed)
            .tapText("Next")
            .awaitText("Replace this wallet?")
            .tapText("Cancel")
        assertEquals(FakeWalletEngine.TEST_MNEMONIC, app.engine.mnemonic)
        assertEquals(AppTestFixture.FundedBalance, app.container.walletManager.state.value.balance)

        robot.tapText("Next")
            .awaitText("Replace this wallet?")
            .tapText("Replace")
            .awaitText("Wallet restored")
            .awaitText("No bitcoin found for this seed phrase.")
            .tapText("Done")
            .awaitText("Backup seed phrase")
        assertEquals(otherSeed, app.engine.mnemonic)
        assertEquals(deletedBefore + 1, app.engine.storedWalletsDeleted)
        assertEquals(1, app.engine.fullScanCount)
        // The other wallet has never been paid.
        assertEquals(0L, app.container.walletManager.state.value.balance)
        assertTrue(app.container.walletManager.state.value.transactions.isEmpty())
    }
}
