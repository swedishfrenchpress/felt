package com.swedishfrenchpress.felt.ui.journeys

import android.os.ParcelFileDescriptor
import android.provider.Settings
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.swedishfrenchpress.felt.App.MainActivity
import com.swedishfrenchpress.felt.test.UiFailureArtifactsRule
import com.swedishfrenchpress.felt.test.WalletJourneyRobot
import com.swedishfrenchpress.felt.test.fixtures.AppTestFixture
import com.swedishfrenchpress.felt.test.fixtures.FixtureMode
import com.swedishfrenchpress.felt.test.fixtures.LaunchedFixture
import com.swedishfrenchpress.felt.ui.navigation.Routes
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SheetConfigurationJourneyTest {
    @get:Rule(order = 0) val compose = createEmptyComposeRule()
    @get:Rule(order = 1) val artifacts = UiFailureArtifactsRule(compose) { launched?.close() }
    private var launched: LaunchedFixture? = null

    @Test fun sendToDraftSurvivesSystemTextSizeChange() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val originalScale = Settings.System.getFloat(context.contentResolver, Settings.System.FONT_SCALE, 1f)
        fun setFontScale(scale: Float) {
            instrumentation.uiAutomation.executeShellCommand("settings put system font_scale $scale").use {
                ParcelFileDescriptor.AutoCloseInputStream(it).readBytes()
            }
            compose.waitUntil(10_000) { context.resources.configuration.fontScale == scale }
            compose.waitForIdle()
        }

        try {
            setFontScale(1f)
            val fixture = AppTestFixture.launch(FixtureMode.FundedWithHistory).also { launched = it }
            lateinit var originalActivity: MainActivity
            fixture.scenario.onActivity { originalActivity = it }
            val robot = WalletJourneyRobot(compose)
            // An address that is not finished yet, so the sheet stays on it.
            val draft = "bc1qunfinished"
            robot.awaitTag(UiTestTags.WalletScreen)
                .tapTab(Routes.SEND)
                .tapKeys("2500")
                .tapTag(UiTestTags.SendContinue)
                .typeIntoTag(UiTestTags.SendDestination, draft)
            compose.onNodeWithTag(UiTestTags.SendDestination).assertTextContains(draft)

            setFontScale(1.3f)

            fixture.scenario.onActivity { assertSame("Text size must not recreate the activity", originalActivity, it) }
            robot.awaitTag(UiTestTags.SendDestination)
            compose.onNodeWithTag(UiTestTags.SendDestination).assertTextContains(draft)
        } finally {
            launched?.close()
            launched = null
            setFontScale(originalScale)
        }
    }
}
