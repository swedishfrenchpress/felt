package com.swedishfrenchpress.felt.ui.history

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swedishfrenchpress.felt.test.WalletJourneyRobot
import com.swedishfrenchpress.felt.test.fixtures.AppTestFixture
import com.swedishfrenchpress.felt.test.fixtures.FixtureMode
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HistoryFilterAccessibilityTest {
    @get:Rule val compose = createEmptyComposeRule()
    @Test fun filterAnnouncesEverySelection() {
        AppTestFixture.launch(FixtureMode.FundedWithHistory).use {
            WalletJourneyRobot(compose).awaitTag(UiTestTags.WalletScreen).tapTag(UiTestTags.WalletViewAll)
            val control = compose.onNodeWithContentDescription("Filter transactions")
            control.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "All"))
            for ((label, spoken) in listOf("Pending" to "Pending only", "Completed" to "Completed only", "All" to "All")) {
                control.performClick()
                // The menu's own item: a pending row says "Pending" too.
                compose.onNode(hasText(label) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected))
                    .performClick()
                control.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, spoken))
            }
        }
    }
}
