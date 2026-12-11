package com.swedishfrenchpress.felt.test

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import android.accessibilityservice.AccessibilityService
import androidx.test.platform.app.InstrumentationRegistry
import com.swedishfrenchpress.felt.ui.testing.UiTestTags

class WalletJourneyRobot(
    private val compose: ComposeTestRule,
) {
    fun awaitTag(tag: String, timeoutMillis: Long = DefaultTimeout): WalletJourneyRobot {
        await(hasTestTag(tag), timeoutMillis)
        compose.onNodeWithTag(tag, useUnmergedTree = true).assertIsDisplayed()
        return this
    }

    fun awaitText(
        text: String,
        substring: Boolean = false,
        timeoutMillis: Long = DefaultTimeout,
    ): WalletJourneyRobot {
        val matcher = hasText(text, substring = substring)
        await(matcher, timeoutMillis)
        compose.onNode(matcher, useUnmergedTree = true).assertIsDisplayed()
        return this
    }

    fun awaitDescription(
        description: String,
        timeoutMillis: Long = DefaultTimeout,
    ): WalletJourneyRobot {
        val matcher = hasContentDescription(description)
        await(matcher, timeoutMillis)
        compose.onNodeWithContentDescription(description, useUnmergedTree = true).assertIsDisplayed()
        return this
    }

    /**
     * Waits until the node with this tag can be used: for a button that
     * shows before it listens, as Send does while its fees are worked out.
     */
    fun awaitEnabledTag(tag: String, timeoutMillis: Long = DefaultTimeout): WalletJourneyRobot {
        await(hasTestTag(tag) and isEnabled(), timeoutMillis)
        return this
    }

    fun tapTag(tag: String): WalletJourneyRobot {
        awaitTag(tag)
        compose.onNodeWithTag(tag, useUnmergedTree = true).performClick()
        return this
    }

    fun tapText(text: String, substring: Boolean = false): WalletJourneyRobot {
        awaitText(text, substring)
        compose.onNodeWithText(
            text,
            substring = substring,
            useUnmergedTree = true,
        ).performClick()
        return this
    }

    /**
     * Taps the one enabled button with this label. For a label that a hidden
     * placeholder repeats: the status screen keeps an unseen copy of its
     * second button to hold the layout, and only the merged tree leaves it out.
     */
    fun tapButton(text: String): WalletJourneyRobot {
        val matcher = hasText(text) and hasClickAction() and isEnabled()
        compose.waitUntil(DefaultTimeout) {
            compose.onAllNodes(matcher).fetchSemanticsNodes().size == 1
        }
        compose.onNode(matcher).performClick()
        return this
    }

    fun tapTextWithinTag(
        parentTag: String,
        text: String,
        substring: Boolean = false,
    ): WalletJourneyRobot {
        val matcher = hasText(text, substring = substring)
            .and(hasAnyAncestor(hasTestTag(parentTag)))
        await(matcher, DefaultTimeout)
        compose.onNode(matcher, useUnmergedTree = true).performClick()
        return this
    }

    fun awaitTextWithinTag(
        parentTag: String,
        text: String,
        substring: Boolean = false,
    ): WalletJourneyRobot {
        val matcher = hasText(text, substring = substring)
            .and(hasAnyAncestor(hasTestTag(parentTag)))
        await(matcher, DefaultTimeout)
        compose.onNode(matcher, useUnmergedTree = true).assertIsDisplayed()
        return this
    }

    fun scrollToText(containerTag: String, text: String): WalletJourneyRobot {
        compose.onNodeWithTag(containerTag, useUnmergedTree = true)
            .performScrollToNode(hasText(text))
        return this
    }

    fun tapDescription(description: String): WalletJourneyRobot {
        awaitDescription(description)
        compose.onNodeWithContentDescription(
            description,
            useUnmergedTree = true,
        ).performClick()
        return this
    }

    fun typeIntoTag(tag: String, value: String): WalletJourneyRobot {
        awaitTag(tag)
        compose.onNodeWithTag(tag, useUnmergedTree = true).performTextInput(value)
        return this
    }

    fun replaceTextInTag(tag: String, value: String): WalletJourneyRobot {
        awaitTag(tag)
        compose.onNodeWithTag(tag, useUnmergedTree = true).performTextReplacement(value)
        return this
    }

    fun pressSystemBack(): WalletJourneyRobot {
        compose.waitForIdle()
        InstrumentationRegistry.getInstrumentation()
            .uiAutomation
            .performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        compose.waitForIdle()
        return this
    }

    fun assertTagDoesNotExist(tag: String): WalletJourneyRobot {
        compose.waitUntil(DefaultTimeout) {
            compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isEmpty()
        }
        return this
    }

    fun assertDescriptionDoesNotExist(description: String): WalletJourneyRobot {
        compose.waitUntil(DefaultTimeout) {
            compose.onAllNodes(hasContentDescription(description), useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isEmpty()
        }
        return this
    }

    fun assertTagIsNotEnabled(tag: String): WalletJourneyRobot {
        awaitTag(tag)
        compose.onNodeWithTag(tag, useUnmergedTree = true).assertIsNotEnabled()
        return this
    }

    fun assertTextDoesNotExist(
        text: String,
        substring: Boolean = false,
        timeoutMillis: Long = DefaultTimeout,
    ): WalletJourneyRobot {
        val matcher = hasText(text, substring = substring)
        compose.waitUntil(timeoutMillis) {
            compose.onAllNodes(matcher, useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isEmpty()
        }
        return this
    }

    /** Where the node with this tag sits in its window, once the screen has settled. */
    fun boundsOfTag(tag: String): Rect {
        awaitTag(tag)
        compose.waitForIdle()
        return compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInWindow
    }

    /** Where the node with this content description sits in its window, once the screen has settled. */
    fun boundsOfDescription(description: String): Rect {
        awaitDescription(description)
        compose.waitForIdle()
        return compose.onNodeWithContentDescription(description, useUnmergedTree = true)
            .fetchSemanticsNode()
            .boundsInWindow
    }

    /**
     * Waits until the node with this tag says it is in a state whose words
     * hold [text], or, with [present] false, until they no longer do: for a
     * control that says what it is through its state, as Max does.
     */
    fun awaitState(tag: String, text: String, present: Boolean = true): WalletJourneyRobot {
        val matcher = hasTestTag(tag) and SemanticsMatcher("state holds \"$text\"") { node ->
            val state = node.config.getOrNull(SemanticsProperties.StateDescription).orEmpty()
            state.contains(text) == present
        }
        await(matcher, DefaultTimeout)
        return this
    }

    /** Where the node with this text sits in its window, once the screen has settled. */
    fun boundsOfText(text: String, substring: Boolean = false): Rect {
        awaitText(text, substring)
        compose.waitForIdle()
        return compose.onNodeWithText(text, substring = substring, useUnmergedTree = true)
            .fetchSemanticsNode()
            .boundsInWindow
    }

    /** Create Wallet, reveal and acknowledge the seed, and land on the Wallet tab. */
    /**
     * Create Wallet as onboarding has it now: the twelve tiles shown, Continue,
     * the seal (by its accessibility action, as TalkBack's double tap seals),
     * then Open Wallet.
     */
    fun completeCreateWallet(): WalletJourneyRobot {
        awaitTag(UiTestTags.OnboardingRoot)
            .tapTag(UiTestTags.CreateWallet)
        showAllSeedWords()
        awaitEnabledTag(UiTestTags.SeedSaved)
            .tapTag(UiTestTags.SeedSaved)
            .awaitTag(SEAL_TAG)
        compose.onNodeWithTag(SEAL_TAG, useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
        awaitEnabledTag(UiTestTags.OpenRestoredWallet)
            .tapTag(UiTestTags.OpenRestoredWallet)
            .awaitTag(UiTestTags.WalletScreen)
        return this
    }

    /** On the seed words: every tile turned over with Show all, unless they are already. */
    fun showAllSeedWords(): WalletJourneyRobot {
        awaitText("Your seed phrase", substring = true)
        await(seedTile(12), DefaultTimeout)
        if (tileDescription(1).endsWith("hidden")) tapTag(SEED_TOGGLE_ALL_TAG)
        compose.waitUntil(DefaultTimeout) { (1..12).none { tileDescription(it).endsWith("hidden") } }
        return this
    }

    /** The twelve words as the tiles show them, in order. */
    fun shownSeedWords(): List<String> {
        showAllSeedWords()
        return (1..12).map { tileDescription(it).substringAfter(", ") }
    }

    private fun tileDescription(index: Int): String =
        compose.onNode(seedTile(index), useUnmergedTree = true)
            .fetchSemanticsNode()
            .config.getOrNull(SemanticsProperties.ContentDescription)
            ?.firstOrNull()
            .orEmpty()

    /** A bottom-bar tab, by its route. The bar has icons only, so text cannot find it. */
    fun tapTab(route: String): WalletJourneyRobot = tapTag(UiTestTags.tab(route))

    /**
     * On the Send tab's window: Enter address, the address typed, and the
     * page turned to the amount once the sheet has closed and the address
     * has been read.
     */
    fun enterAddress(address: String): WalletJourneyRobot {
        tapTag(UiTestTags.SendEnterAddress)
        typeIntoTag(UiTestTags.SendDestination, address)
        assertTagDoesNotExist(UiTestTags.SendSheet)
        return awaitTag(UiTestTags.SendContinue)
    }

    /** Types an amount on the keypad, one key at a time. */
    fun tapKeys(digits: String): WalletJourneyRobot {
        digits.forEach { tapDescription(it.toString()) }
        return this
    }

    /** Enters the twelve words on a seed entry step, one field commit per word. */
    fun enterSeedPhrase(mnemonic: String): WalletJourneyRobot {
        for (word in mnemonic.split(" ")) {
            typeIntoTag(UiTestTags.SeedWordField, word)
            compose.onNodeWithTag(UiTestTags.SeedWordField, useUnmergedTree = true).performImeAction()
        }
        return this
    }

    private fun await(matcher: SemanticsMatcher, timeoutMillis: Long) {
        // Displayed, not merely present: during a step swap both stages sit
        // in the semantics tree, and a node that is still clipped or scaled
        // by the running transition fails the assertIsDisplayed that follows
        // every await. waitUntil pumps the clock, so polling for displayed
        // lets the transition run out instead of racing it.
        compose.waitUntil(timeoutMillis) {
            val nodes = compose.onAllNodes(matcher, useUnmergedTree = true)
            nodes.fetchSemanticsNodes().indices.any { index ->
                runCatching { nodes[index].assertIsDisplayed() }.isSuccess
            }
        }
    }

    companion object {
        const val DefaultTimeout = 12_000L
    }
}

private const val SEAL_TAG = "onboarding-hold-to-seal"
private const val SEED_TOGGLE_ALL_TAG = "onboarding-seed-toggle-all"
/** A seed tile, by what it says: its semantics are its own, so its test tag is cleared with the rest. */
private fun seedTile(index: Int) = hasContentDescription("Word $index, ", substring = true)
