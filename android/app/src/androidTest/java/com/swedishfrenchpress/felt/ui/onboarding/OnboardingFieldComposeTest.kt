package com.swedishfrenchpress.felt.ui.onboarding

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swedishfrenchpress.felt.ui.setCashuContent
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What no screenshot can catch about the onboarding field: its clock must not
 * keep the app from going idle, and its layer must not move or be rebuilt
 * when the step under it changes.
 */
@RunWith(AndroidJUnit4::class)
class OnboardingFieldComposeTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theDriftingFieldLetsTheAppGoIdle() {
        compose.setCashuContent {
            // No frozen time: with system motion on, the field's own loop
            // must be one a test's clock can stop.
            WrapField(modifier = Modifier.fillMaxSize())
        }
        compose.waitForIdle()
        compose.onNodeWithTag(UiTestTags.OnboardingField, useUnmergedTree = true)
            .assertIsDisplayed()
    }

    private enum class Step { Welcome, RestoreMethod, RestoreInput }

    private fun fieldBounds(): Rect =
        compose.onNodeWithTag(UiTestTags.OnboardingField, useUnmergedTree = true)
            .fetchSemanticsNode()
            .boundsInRoot

    @Test
    fun theFieldKeepsItsFrameAcrossTheWelcomeRestorePairAndOutOfIt() {
        var step by mutableStateOf(Step.Welcome)
        compose.setCashuContent {
            Box(Modifier.width(390.dp).height(844.dp)) {
                OnboardingFieldBackdrop(
                    visible = step == Step.Welcome || step == Step.RestoreMethod,
                    staticTime = WrapFieldLook.TIME_OFFSET_SECONDS,
                    modifier = Modifier.matchParentSize(),
                )
            }
        }
        compose.waitForIdle()
        val welcomeBounds = fieldBounds()

        step = Step.RestoreMethod
        compose.waitForIdle()
        assertEquals(welcomeBounds, fieldBounds())

        // Leaving the pair only fades the field: it stays mounted, so its
        // clock is still its own when the pair comes back.
        step = Step.RestoreInput
        compose.waitForIdle()
        assertEquals(welcomeBounds, fieldBounds())

        step = Step.Welcome
        compose.waitForIdle()
        assertEquals(welcomeBounds, fieldBounds())
    }
}
