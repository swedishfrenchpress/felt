package com.swedishfrenchpress.felt.ui.vault

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.Trezor.TrezorPromptStep
import com.swedishfrenchpress.felt.Core.Vault.TrezorSheetState
import com.swedishfrenchpress.felt.ui.blocks.KeyGrid
import com.swedishfrenchpress.felt.ui.blocks.KeyGridSpec
import com.swedishfrenchpress.felt.ui.components.CashuModalBottomSheet
import com.swedishfrenchpress.felt.ui.components.SecondaryButton
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.statusSwap

/**
 * The sheet that stands while a Trezor is asked for a vault's key, to set a
 * vault up or to open one. It is laid out as felt's sheet for a payment on
 * its way is: a title, a drawing, one word for where things stand, one line,
 * then plain rows.
 *
 * The drawing is the vault's key in the vault's cells ([KeyGrid]). Its ring,
 * stem and teeth light as the Trezor is plugged in, unlocked and confirmed
 * on, and the part being waited on shimmers, so the sheet has no spinner.
 * It has no Cancel either: it is swiped down, as felt's other sheets are.
 * Try again shows only when something went wrong.
 *
 * @param backToWallet what comes back to the wallet when this vault is
 *   opened, as the screen writes amounts. Null while a vault is set up.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrezorVaultSheet(
    state: TrezorSheetState,
    backToWallet: String?,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    CashuModalBottomSheet(onDismissRequest = onDismiss) {
        TrezorSheetContent(state = state, backToWallet = backToWallet, onRetry = onRetry)
    }
}

@Composable
internal fun TrezorSheetContent(
    state: TrezorSheetState,
    backToWallet: String?,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val face = trezorSheetFace(state)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = CashuTheme.spacing.section)
            .padding(bottom = CashuTheme.spacing.section)
            .testTag(UiTestTags.TrezorSheet),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = face.title,
            style = CashuTheme.type.sheetTitle,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )

        Box(
            modifier = Modifier
                .padding(top = CashuTheme.spacing.default)
                .height(PICTURE_HEIGHT),
            contentAlignment = Alignment.Center,
        ) {
            KeyGrid(waitingOn = face.waitingOn, done = state.isDone && state.error == null)
        }

        // The words change in place; the room they take is the longest's, so
        // nothing under them moves from one step to the next.
        AnimatedContent(
            targetState = face.word to face.line,
            transitionSpec = { statusSwap() },
            label = "trezor step",
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = WORDS_HEIGHT)
                .semantics { liveRegion = LiveRegionMode.Polite },
        ) { (word, line) ->
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(CashuTheme.spacing.tight),
            ) {
                Text(
                    text = word,
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.widthIn(max = FACTS_WIDTH),
                )
            }
        }

        // One slot under the words: the rows, or Try again in their place.
        Box(
            modifier = Modifier
                .padding(top = CashuTheme.spacing.default)
                .fillMaxWidth()
                .heightIn(min = SLOT_HEIGHT),
            contentAlignment = Alignment.TopCenter,
        ) {
            if (state.error != null) {
                SecondaryButton(text = "Try again", onClick = onRetry)
            } else {
                Column(modifier = Modifier.widthIn(max = FACTS_WIDTH).fillMaxWidth()) {
                    face.shownOnTrezor?.let { TrezorFactRow(label = "Trezor shows", value = it, isCode = true) }
                    if (face.showsBackToWallet && backToWallet != null) {
                        TrezorFactRow(label = "Back to your wallet", value = backToWallet, isCode = false)
                    }
                }
            }
        }
    }
}

/** A fact as felt's payment sheets write one: the label in secondary ink, its value at the trailing edge. */
@Composable
private fun TrezorFactRow(label: String, value: String, isCode: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = CashuTheme.spacing.snug),
        horizontalArrangement = Arrangement.spacedBy(CashuTheme.spacing.comfortable),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = if (isCode) CashuTheme.type.monoBody else MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
    }
}

/** What the sheet says and draws at one moment. */
internal data class TrezorSheetFace(
    val title: String,
    val word: String,
    val line: String,
    /** The part of the key being waited on, as [KeyGrid] takes it. */
    val waitingOn: Int?,
    /** The label the Trezor's own screen shows, while it asks to confirm. */
    val shownOnTrezor: String? = null,
    val showsBackToWallet: Boolean = false,
)

internal fun trezorSheetFace(state: TrezorSheetState): TrezorSheetFace {
    val unlocks = state.purpose == TrezorSheetState.Purpose.UnlockVault
    val title = if (unlocks) "Unlock with Trezor" else "New Trezor vault"
    fun face(
        word: String,
        line: String,
        waitingOn: Int?,
        shownOnTrezor: String? = null,
        showsBackToWallet: Boolean = false,
    ) = TrezorSheetFace(title, word, line, waitingOn, shownOnTrezor, showsBackToWallet)

    state.error?.let { error ->
        return face(
            word = if (unlocks) "Could not unlock the vault" else "Could not set up the vault",
            line = error,
            waitingOn = null,
        )
    }
    if (state.isDone) {
        return face(
            word = if (unlocks) "Unlocked" else "Vault ready",
            line = if (unlocks) "Opening the vault." else "Now move bitcoin in.",
            waitingOn = KeyGridSpec.WHOLE,
            // The rows stay as they were when it was confirmed, so nothing moves as the key turns.
            shownOnTrezor = (state.step as? TrezorPromptStep.ConfirmOnDevice)?.promptLabel,
            showsBackToWallet = unlocks,
        )
    }
    if (state.isCheckingUse) {
        return face(
            word = "Checking the vault",
            line = "Making sure this one was never used before.",
            waitingOn = KeyGridSpec.WHOLE,
        )
    }
    // A vault number somebody used before is passed over, and the next asked for.
    val passedOver = state.skippedUsedVault?.let { "Vault #$it was used before, so this is the next one. " }.orEmpty()
    return when (val step = state.step) {
        TrezorPromptStep.WaitingForDevice -> face(
            word = "Plug in your Trezor",
            line = passedOver.ifEmpty {
                if (unlocks) {
                    "Only your Trezor can open this vault."
                } else {
                    "It will hold the key to this vault. None of it stays on this phone."
                }
            }.trim(),
            waitingOn = KeyGridSpec.RING,
        )
        TrezorPromptStep.WaitingForPermission -> face(
            word = "Allow USB access",
            line = "Android asks once, so that felt can talk to your Trezor.",
            waitingOn = KeyGridSpec.RING,
        )
        TrezorPromptStep.Connecting -> face(
            word = "Connecting",
            line = "Keep your Trezor plugged in.",
            waitingOn = KeyGridSpec.STEM,
        )
        is TrezorPromptStep.UnlockDevice -> face(
            word = "Enter your PIN",
            line = "On your ${step.deviceName}.",
            waitingOn = KeyGridSpec.STEM,
        )
        is TrezorPromptStep.EnterPassphrase -> face(
            word = "Enter your passphrase",
            line = "On your ${step.deviceName}.",
            waitingOn = KeyGridSpec.STEM,
        )
        is TrezorPromptStep.ConfirmOnDevice -> face(
            word = "Confirm on your Trezor",
            line = passedOver + if (unlocks) {
                "It gives this phone the key to this one vault."
            } else {
                "It makes the key for this vault."
            },
            waitingOn = KeyGridSpec.TEETH,
            shownOnTrezor = step.promptLabel,
            showsBackToWallet = unlocks,
        )
    }
}

/** The key's 132 dp with room above and below it. */
private val PICTURE_HEIGHT = 156.dp

/** A word and two lines under it. */
private val WORDS_HEIGHT = 78.dp

/** Two rows, or Try again. */
private val SLOT_HEIGHT = 72.dp
private val FACTS_WIDTH = 320.dp
