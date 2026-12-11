package com.swedishfrenchpress.felt.ui.journeys

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsPath
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsSigningStep
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultSnapshot
import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultState
import com.swedishfrenchpress.felt.ui.setCashuContent
import com.swedishfrenchpress.felt.ui.theme.LocalReducedMotion
import com.swedishfrenchpress.felt.ui.vault.ShrincsUnfold
import com.swedishfrenchpress.felt.ui.vault.ShrincsVaultPicture
import com.swedishfrenchpress.felt.ui.vault.ShrincsVaultView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Liquid vault, as the goldberry explorer found it wanting: each test is
 * one finding, shrunk to the least that shows it. Held under Reduce Motion so
 * the picture stands still and the tests do not wait on its clock.
 */
@RunWith(AndroidJUnit4::class)
class ShrincsVaultJourneyTest {
    @get:Rule
    val compose = createComposeRule()

    private fun vault(state: ShrincsVaultState, step: ShrincsSigningStep) =
        ShrincsVaultSnapshot(state = state, signingStep = step)

    /**
     * A live spend marks its leaf spent the moment it signs, before the picture
     * has played. Until the spend is done with, the screen names the leaf that
     * signed it, everywhere, not the next one.
     */
    @Test
    fun aSigningSpendNamesOneLeafEverywhere() {
        val signedWithLeafOne = ShrincsVaultState.testnetSample.copy(
            nextLeaf = 2,
            spendTxid = null,
            stage = ShrincsVaultState.Stage.Signing(ShrincsPath.Stateful(1)),
        )
        compose.setCashuContent {
            CompositionLocalProvider(LocalReducedMotion provides true) {
                ShrincsVaultView(
                    vault = vault(signedWithLeafOne, ShrincsSigningStep.Found(ShrincsUnfold.sampleChainSteps)),
                    useBitcoinSymbol = false,
                    onClose = {}, onMoveIn = {}, onSign = {}, onCancel = {}, onDone = {},
                    onCopyTransactionId = {}, onOpenLink = {},
                )
            }
        }
        // The signing path's own row sits behind the Nerd switch. What is on
        // screen names leaf 1 as the one signing; "Leaf 2 signs the next
        // spend" may follow, so only a lowercase "leaf 2" (leaf 2 as the
        // signer) is wrong.
        assertTrue(
            compose.onAllNodesWithText("leaf 1", substring = true, ignoreCase = true, useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty(),
        )
        val namingLeafTwo = compose.onAllNodesWithText("leaf 2", substring = true, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .map { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString(" ") }
        assertEquals(emptyList<String>(), namingLeafTwo)
    }

    /**
     * The two small counts beside the comb are part of the drawing, not text
     * to grow (as on the iPhone): past a size, larger system text leaves the
     * picture exactly as it is.
     */
    @Test
    fun thePicturesCountsStopGrowingWithTheSystemText() {
        compose.setCashuContent {
            CompositionLocalProvider(LocalReducedMotion provides true) {
                Column {
                    for (scale in listOf(1.3f, 2f)) {
                        val density = LocalDensity.current
                        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = scale)) {
                            // Leaf 120: both counts show, "1–116" above the comb and "…190" below it.
                            Box(Modifier.width(345.dp).testTag("picture-$scale")) {
                                ShrincsVaultPicture(leaf = 120, stateless = false)
                            }
                        }
                    }
                }
            }
        }
        fun pixels(tag: String): IntArray {
            val bitmap = compose.onNodeWithTag(tag).captureToImage().asAndroidBitmap()
            return IntArray(bitmap.width * bitmap.height).also { bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height) }
        }
        val atCap = pixels("picture-1.3")
        val larger = pixels("picture-2.0")
        assertEquals(atCap.size, larger.size)
        val differing = atCap.indices.count { atCap[it] != larger[it] }
        // A few pixels of edge smoothing differ, because the two pictures sit at
        // different sub-pixel heights in the column. Counts that grow change thousands.
        assertTrue("$differing pixels changed between 1.3x and 2x system text", differing < 50)
    }

}
