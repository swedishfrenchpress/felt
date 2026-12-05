package com.swedishfrenchpress.felt.ui.journeys

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swedishfrenchpress.felt.Core.AppAppearance
import com.swedishfrenchpress.felt.Core.SettingsStore
import com.swedishfrenchpress.felt.test.UiFailureArtifactsRule
import com.swedishfrenchpress.felt.test.WalletJourneyRobot
import com.swedishfrenchpress.felt.test.fixtures.AppTestFixture
import com.swedishfrenchpress.felt.test.fixtures.FixtureMode
import com.swedishfrenchpress.felt.test.fixtures.LaunchedFixture
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Production settings journeys; rates are injected at the service boundary. */
@RunWith(AndroidJUnit4::class)
class WalletPreferencesJourneyTest {
    @get:Rule(order = 0) val compose = createEmptyComposeRule()
    @get:Rule(order = 1) val artifacts = UiFailureArtifactsRule(compose) { fixture?.close() }
    private val robot by lazy { WalletJourneyRobot(compose) }
    private var fixture: LaunchedFixture? = null

    private fun settings(): LaunchedFixture = AppTestFixture.launch(FixtureMode.FundedWithHistory).also {
        fixture = it
        robot.awaitTag(UiTestTags.WalletScreen).tapDescription("Settings").awaitTag(UiTestTags.SettingsScreen)
    }

    @Test fun currencySelectionChangesRateAndPersistsWithoutChangingWalletFunds() {
        val app = settings()
        val originalBalance = app.container.walletManager.state.value.balance
        for ((code, rate) in listOf("EUR" to 80_000.0, "USD" to 100_000.0)) {
            robot.tapText("Currency").tapText(code).awaitTag(UiTestTags.SettingsScreen)
            compose.waitUntil { app.container.priceService.state.value.btcPrice == rate }
            assertEquals(code, app.container.settingsManager.state.value.bitcoinPriceCurrency)
            assertEquals(originalBalance, app.container.walletManager.state.value.balance)
            // A new store instance reads the persisted preference, not a ViewModel cache.
            val stored = SettingsStore(ApplicationProvider.getApplicationContext())
            assertTrue(stored.showFiatBalance)
            assertEquals(code, stored.bitcoinPriceCurrency)
            app.scenario.recreate()
            robot.awaitTag(UiTestTags.SettingsScreen).awaitText(code)
        }
        robot.tapText("Currency").tapText("Off").awaitTag(UiTestTags.SettingsScreen).awaitText("Off")
        assertFalse(SettingsStore(ApplicationProvider.getApplicationContext()).showFiatBalance)
        assertEquals(originalBalance, app.container.walletManager.state.value.balance)
    }

    @Test fun dismissCurrencyPickerPreservesSelection() {
        val app = settings()
        val before = app.container.settingsManager.state.value.bitcoinPriceCurrency
        robot.tapText("Currency").pressSystemBack().awaitTag(UiTestTags.SettingsScreen)
        assertEquals(before, app.container.settingsManager.state.value.bitcoinPriceCurrency)
    }

    @Test fun themeSelectionShowsOnItsRowAndPersists() {
        val app = settings()
        assertEquals(AppAppearance.System, app.container.settingsManager.state.value.appearance)
        robot.awaitTextWithinTag(UiTestTags.SettingsTheme, "System")
            .tapTag(UiTestTags.SettingsTheme)
            .tapText("Dark")
        compose.waitUntil(WalletJourneyRobot.DefaultTimeout) {
            app.container.settingsManager.state.value.appearance == AppAppearance.Dark
        }
        // The system applies the theme by rebuilding the screen; the choice is still there after it.
        robot.awaitTag(UiTestTags.SettingsScreen).awaitTextWithinTag(UiTestTags.SettingsTheme, "Dark")
        assertEquals("dark", SettingsStore(ApplicationProvider.getApplicationContext()).appearance)
    }
}
