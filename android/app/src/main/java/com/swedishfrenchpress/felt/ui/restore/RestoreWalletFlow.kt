package com.swedishfrenchpress.felt.ui.restore

import com.swedishfrenchpress.felt.ui.theme.AmountScale
import com.swedishfrenchpress.felt.ui.components.SpinnerRing
import com.swedishfrenchpress.felt.ui.components.AmountHero
import com.swedishfrenchpress.felt.Core.AmountFormatter
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.collectAsState
import androidx.compose.material3.Icon
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.CommitOutcome
import com.swedishfrenchpress.felt.Core.PasteOutcome
import com.swedishfrenchpress.felt.Core.Vault.VaultManager
import com.swedishfrenchpress.felt.Core.Wallet.userFacingWalletMessage
import com.swedishfrenchpress.felt.Core.WalletHaptic
import com.swedishfrenchpress.felt.Core.rememberWalletHaptics
import com.swedishfrenchpress.felt.Core.WalletManager
import com.swedishfrenchpress.felt.ui.components.GhostButton
import com.swedishfrenchpress.felt.ui.components.InlineNotice
import com.swedishfrenchpress.felt.ui.components.NoticeSeverity
import com.swedishfrenchpress.felt.ui.components.PrimaryButton
import com.swedishfrenchpress.felt.ui.components.ScrollFadeBand
import com.swedishfrenchpress.felt.ui.components.TextButtonContext
import com.swedishfrenchpress.felt.ui.components.scrollEdgeFade
import com.swedishfrenchpress.felt.ui.theme.FeltTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

// Restore, shared by first-launch onboarding and Settings: the seed phrase is
// entered, then the wallet looks for its bitcoin on the chain.
//
// The seed step is split into a stateless stage body (*StageContent) plus a
// state holder (remember*State), so the onboarding chassis can host the
// headline, subhead and buttons while Settings keeps the classic inline
// header and footer through the *Step wrappers below.

private val HeaderPadding = 28.dp
private val CtaPadding = 24.dp
private val BottomPadding = 24.dp

/** The scan a restore runs, in words. One place, so both hosts say the same. */
internal object RestoreScanCopy {
    const val Title = "Looking for your bitcoin"
    const val Subhead = "This can take a minute."
    const val RetryLabel = "Try Again"

    /** Onboarding titles end in a full stop; the same title inside the app does not. */
    const val FoundTitle = "Wallet restored."
    const val FoundTitleInApp = "Wallet restored"
    const val OpenWalletLabel = "Open Wallet"
    const val DoneLabel = "Done"

    fun foundSubhead(balance: Long): String =
        if (balance > 0) "Your wallet is ready." else "No bitcoin found for this seed phrase."
}

@Composable
private fun restoreInAppTitleStyle(): TextStyle =
    MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold)

// ---------------------------------------------------------------------------
// Seed
// ---------------------------------------------------------------------------

/**
 * The BIP-39 checksum, run at the only moment it can be: once all twelve words
 * are in. It says one of them is wrong but never which, so a failure hands the
 * whole phrase back on the review grid. iOS twin: `runSeedChecksum`.
 */
internal suspend fun runSeedChecksum(
    state: SeedPhraseEntryState,
    validate: suspend (String) -> Boolean,
) {
    if (!state.isComplete) return
    if (validate(state.phrase)) {
        state.notice = null
        return
    }
    state.markReviewing()
    state.notice = SeedEntryNotice(
        text = SeedEntryCopy.CHECKSUM_BODY,
        severity = NoticeSeverity.Error,
        title = SeedEntryCopy.CHECKSUM_TITLE,
    )
}

/** Fill every slot from the clipboard. iOS twin: `pasteMnemonicFromClipboard`. */
internal suspend fun pasteSeedPhrase(
    state: SeedPhraseEntryState,
    clipboardText: String?,
    validate: suspend (String) -> Boolean,
) {
    if (clipboardText.isNullOrBlank()) {
        state.notice = SeedEntryNotice(SeedEntryCopy.PASTE_UNUSABLE, NoticeSeverity.Caution)
        return
    }
    val result = state.entry.fill(clipboardText)
    state.entry = result.entry
    when (val outcome = result.outcome) {
        PasteOutcome.Filled -> {
            state.notice = null
            runSeedChecksum(state, validate)
        }
        is PasteOutcome.Partial ->
            state.notice = SeedEntryNotice(
                SeedEntryCopy.pastePartial(outcome.count),
                NoticeSeverity.Caution,
            )
        is PasteOutcome.Invalid ->
            state.notice = SeedEntryNotice(
                SeedEntryCopy.pasteInvalid(outcome.index),
                NoticeSeverity.Caution,
            )
        is PasteOutcome.TooManyWords ->
            state.notice = SeedEntryNotice(
                SeedEntryCopy.pasteTooManyWords(outcome.count),
                NoticeSeverity.Caution,
            )
        PasteOutcome.Unusable ->
            state.notice = SeedEntryNotice(SeedEntryCopy.PASTE_UNUSABLE, NoticeSeverity.Caution)
    }
}

/**
 * The live seed-entry stage: one word at a time, validated as it lands, with a
 * progress rail and wordlist completions. Stateless — the caller owns the
 * [SeedPhraseEntryState]. Shared by the onboarding chassis host and the
 * Settings wrapper, because both ask for exactly the same thing.
 */
@Composable
fun RestoreSeedStageContent(
    state: SeedPhraseEntryState,
    onOutcome: (CommitOutcome) -> Unit,
    errorText: String?,
    modifier: Modifier = Modifier,
    autoFocus: Boolean = true,
    onPaste: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .padding(horizontal = HeaderPadding)
            // iOS restore-input twin (`.scrollEdgeFade(bottom: 0)`): the
            // keyboard is up for this whole step, so content dissolves into
            // the chassis edge instead of cutting against it. Before the
            // scroll modifier so the layer wraps the scroll clip.
            .scrollEdgeFade(bottom = 0.dp)
            .verticalScroll(rememberScrollState())
            // Inside the scroll, not outside: verticalScroll clips, and the
            // ghost cards peek ~11dp above the card's top edge — which is the
            // content's top edge now that the card leads its column. Padding
            // placed after the scroll modifier becomes scrolled content and
            // gives the ghosts headroom inside the clip. The bottom band lets
            // the last row scroll clear of the fade.
            .padding(top = FeltTheme.spacing.section, bottom = ScrollFadeBand),
        verticalArrangement = Arrangement.spacedBy(FeltTheme.spacing.comfortable),
    ) {
        SeedWordEntryField(
            state = state,
            onOutcome = onOutcome,
            autoFocus = autoFocus,
            onPaste = onPaste,
            modifier = Modifier.fillMaxWidth(),
        )
        // The install failure is a different problem from a mistyped word and
        // keeps its own channel.
        if (errorText != null) {
            InlineNotice(text = errorText, severity = NoticeSeverity.Error)
        }
    }
}

/**
 * Seed-entry step shared by onboarding and Settings → Restore.
 *
 * iOS: monospaced editor, paste/clear corner control, live word counter,
 * CTA **Next** once 12 words are present. Full BIP-39 validation runs on submit.
 */
@Composable
fun RestoreSeedStep(
    restoring: Boolean,
    errorText: String?,
    onClearError: () -> Unit,
    onBack: (() -> Unit)?,
    onNext: (String) -> Unit,
    onValidateChecksum: suspend (String) -> Boolean,
) {
    val seedState = rememberSeedPhraseEntryState()
    val clipboard = LocalClipboardManager.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    // Per-word validity is structural now — a word cannot be committed unless it
    // is in the list — so the old `requireValidWords` switch has nothing left to
    // choose between. What remains is the checksum, which both hosts enforce.
    val canContinue = seedState.isComplete && !seedState.isReviewing && !restoring

    val titleAlign = Alignment.CenterHorizontally
    val titleTextAlign = TextAlign.Center
    val title = "Restore Wallet"

    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = HeaderPadding)
                .padding(top = FeltTheme.spacing.snug),
            horizontalAlignment = titleAlign,
            verticalArrangement = Arrangement.spacedBy(
                FeltTheme.spacing.micro,
            ),
        ) {
            Text(
                text = title,
                style = restoreInAppTitleStyle(),
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = titleTextAlign,
            )
            Text(
                text = SeedEntryCopy.SUBHEAD,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = titleTextAlign,
            )
        }

        RestoreSeedStageContent(
            state = seedState,
            onOutcome = { outcome ->
                if (outcome is CommitOutcome.TooManyWords) {
                    seedState.notice = SeedEntryNotice(
                        SeedEntryCopy.pasteTooManyWords(outcome.count),
                        NoticeSeverity.Caution,
                    )
                    return@RestoreSeedStageContent
                }
                if (outcome != CommitOutcome.Ignored) {
                    seedState.notice = null
                    onClearError()
                }
                if (outcome == CommitOutcome.Completed || (outcome == CommitOutcome.Advanced && seedState.isComplete)) {
                    scope.launch { runSeedChecksum(seedState, onValidateChecksum) }
                }
            },
            onPaste = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                scope.launch {
                    pasteSeedPhrase(seedState, clipboard.getText()?.text, onValidateChecksum)
                }
            },
            errorText = errorText,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        )

        Column(
            modifier = Modifier
                .padding(horizontal = CtaPadding)
                .padding(top = FeltTheme.spacing.comfortable)
                .padding(bottom = BottomPadding),
            verticalArrangement = Arrangement.spacedBy(FeltTheme.spacing.tight),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            PrimaryButton(
                text = "Next",
                onClick = { onNext(seedState.phrase) },
                enabled = canContinue,
                loading = restoring,
            )
            if (onBack != null) {
                GhostButton(
                    context = TextButtonContext.Screen,
                    text = "Back",
                    onClick = onBack,
                    enabled = !restoring,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Scan
// ---------------------------------------------------------------------------

/**
 * Runs the full scan a restore owes, and says how it went. Starts as soon as
 * it is remembered; [retry] runs it again after a failure.
 */
@Stable
internal class RestoreScanState(
    private val scope: CoroutineScope,
    private val scan: suspend () -> Long,
) {
    /** Why the scan failed, in the error's own words; null while scanning. */
    var failure by mutableStateOf<String?>(null)
        private set
    var scanning by mutableStateOf(false)
        private set

    /** The scan has looked: the wallet's balance and history are what the chain holds. */
    var found by mutableStateOf(false)
        private set

    /** Sats held in (or returning from) the vault, not counted in `walletState.balance`. */
    var vaultBalance by mutableStateOf(0L)
        private set

    fun start() {
        if (scanning || found) return
        scanning = true
        failure = null
        vaultBalance = 0L
        scope.launch {
            try {
                vaultBalance = scan()
                found = true
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                failure = error.userFacingWalletMessage
            } finally {
                scanning = false
            }
        }
    }

    fun retry() = start()
}

@Composable
internal fun rememberRestoreScanState(
    walletManager: WalletManager,
    vaultManager: VaultManager? = null,
): RestoreScanState {
    val scope = rememberCoroutineScope()
    val haptics = rememberWalletHaptics()
    val state = remember(walletManager, vaultManager) {
        RestoreScanState(scope, scan = {
            walletManager.scanRestoredWallet()
            vaultManager?.refreshForRestore() ?: 0L
        })
    }
    LaunchedEffect(state) { state.start() }
    // The scan found what there is: the one success beat of a restore.
    LaunchedEffect(state.found) {
        if (state.found) haptics.perform(WalletHaptic.Success)
    }
    return state
}

/** What a finished scan shows: the balance it found, and that it is done. */
@Composable
internal fun RestoreScanFound(
    balance: Long,
    useBitcoinSymbol: Boolean,
    modifier: Modifier = Modifier,
) {
    val formatter = remember { AmountFormatter() }
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(FeltTheme.spacing.comfortable),
    ) {
        AmountHero(
            parts = formatter.satsParts(balance, useBitcoinSymbol),
            scale = AmountScale.Hero,
            // Named, not inherited: onboarding draws on its own canvas, with
            // no surface above it to set the ink.
            color = MaterialTheme.colorScheme.onSurface,
            animated = false,
            accessibilityPrefix = "Balance",
        )
        Icon(
            imageVector = Icons.Filled.CheckCircle,
            contentDescription = null,
            tint = FeltTheme.colors.received,
            modifier = Modifier.size(RestoreFoundGlyphSize),
        )
    }
}

private val RestoreFoundGlyphSize = 64.dp

/** Where a scan of the wallet stands, as [WalletScanStep] shows it. */
internal sealed interface WalletScanPhase {
    data object Scanning : WalletScanPhase
    data class Failed(val message: String) : WalletScanPhase
    data object Done : WalletScanPhase
}

/**
 * "Looking for your bitcoin", then what was found, for Settings. A restore
 * and Rescan wallet both end here: it is the same search, so it is the same
 * screen (iOS `WalletScanStep`). Once it is done the title and the line under
 * it are [doneTitle] and [doneSubhead], over [balance]. A failure says why
 * and offers Try Again.
 */
@Composable
internal fun WalletScanStep(
    phase: WalletScanPhase,
    doneTitle: String,
    doneSubhead: String,
    balance: Long,
    useBitcoinSymbol: Boolean,
    onRetry: () -> Unit,
    onDone: () -> Unit,
    onContinueAnyway: (() -> Unit)? = null,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = HeaderPadding)
                .padding(top = FeltTheme.spacing.snug),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(FeltTheme.spacing.micro),
        ) {
            Text(
                text = if (phase == WalletScanPhase.Done) doneTitle else RestoreScanCopy.Title,
                style = restoreInAppTitleStyle(),
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Text(
                text = when (phase) {
                    WalletScanPhase.Done -> doneSubhead
                    // The reason sits above the button; the line keeps its room.
                    is WalletScanPhase.Failed -> " "
                    WalletScanPhase.Scanning -> RestoreScanCopy.Subhead
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            when (phase) {
                WalletScanPhase.Done -> RestoreScanFound(
                    balance = balance,
                    useBitcoinSymbol = useBitcoinSymbol,
                    modifier = Modifier.padding(horizontal = HeaderPadding),
                )
                WalletScanPhase.Scanning -> SpinnerRing(size = RestoreScanSpinnerSize)
                is WalletScanPhase.Failed -> Unit
            }
        }
        Column(
            modifier = Modifier
                .padding(horizontal = CtaPadding)
                .padding(bottom = BottomPadding),
            verticalArrangement = Arrangement.spacedBy(FeltTheme.spacing.comfortable),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (phase is WalletScanPhase.Failed) {
                InlineNotice(text = phase.message, severity = NoticeSeverity.Error)
            }
            when (phase) {
                WalletScanPhase.Done -> PrimaryButton(text = RestoreScanCopy.DoneLabel, onClick = onDone)
                is WalletScanPhase.Failed -> {
                    PrimaryButton(text = RestoreScanCopy.RetryLabel, onClick = onRetry)
                    if (onContinueAnyway != null) {
                        GhostButton(
                            context = TextButtonContext.Screen,
                            text = "Continue to Wallet",
                            onClick = onContinueAnyway,
                        )
                    }
                }
                // Holds the button's place while the search runs.
                WalletScanPhase.Scanning -> PrimaryButton(
                    text = " ",
                    onClick = {},
                    enabled = false,
                    modifier = Modifier
                        .graphicsLayer { alpha = 0f }
                        .clearAndSetSemantics {},
                )
            }
        }
    }
}

/**
 * The restore's scan in Settings. Forward-only: the wallet is already this
 * seed's, so there is nothing to go back to.
 */
@Composable
fun RestoreScanStep(
    walletManager: WalletManager,
    useBitcoinSymbol: Boolean,
    onDone: () -> Unit,
    vaultManager: VaultManager? = null,
) {
    val state = rememberRestoreScanState(walletManager, vaultManager)
    val walletState by walletManager.state.collectAsState()
    val scope = rememberCoroutineScope()
    val restoredBalance = walletState.balance + state.vaultBalance
    // The scan was the last thing this restore owed.
    LaunchedEffect(state.found) {
        if (!state.found) return@LaunchedEffect
        try {
            walletManager.completeRestore()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            walletManager.reportRestoreCompletionFailure()
        }
    }
    val failure = state.failure
    WalletScanStep(
        phase = when {
            state.found -> WalletScanPhase.Done
            failure != null -> WalletScanPhase.Failed(failure)
            else -> WalletScanPhase.Scanning
        },
        doneTitle = RestoreScanCopy.FoundTitleInApp,
        doneSubhead = RestoreScanCopy.foundSubhead(restoredBalance),
        balance = restoredBalance,
        useBitcoinSymbol = useBitcoinSymbol,
        onRetry = state::retry,
        onDone = onDone,
        onContinueAnyway = {
            scope.launch {
                try {
                    walletManager.completeRestore()
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Throwable) {
                    walletManager.reportRestoreCompletionFailure()
                }
                onDone()
            }
        },
    )
}

internal val RestoreScanSpinnerSize = 40.dp

// ---------------------------------------------------------------------------
// Helpers
// ---------------------------------------------------------------------------

/** User-facing seed install errors (iOS initializeAndProceed copy). */
fun restoreSeedInstallErrorMessage(error: Throwable): String {
    val message = error.message.orEmpty()
    val looksInvalid = message.contains("Invalid seed", ignoreCase = true) ||
        message.contains("Seed phrase must", ignoreCase = true) ||
        message.contains("mnemonic", ignoreCase = true)
    return if (looksInvalid) {
        "That seed phrase doesn't look right. Check the spelling and try again."
    } else {
        error.userFacingWalletMessage
    }
}
