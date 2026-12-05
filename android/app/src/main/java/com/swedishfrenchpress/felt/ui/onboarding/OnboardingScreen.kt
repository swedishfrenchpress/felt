package com.swedishfrenchpress.felt.ui.onboarding

import com.swedishfrenchpress.felt.ui.restore.RestoreScanSpinnerSize
import com.swedishfrenchpress.felt.ui.restore.RestoreScanFound
import com.swedishfrenchpress.felt.ui.components.SpinnerRing
import com.swedishfrenchpress.felt.Core.SettingsManager
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import com.swedishfrenchpress.felt.Core.Wallet.userFacingWalletMessage
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag as semanticsTestTag
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.CommitOutcome
import com.swedishfrenchpress.felt.Core.MnemonicInput
import com.swedishfrenchpress.felt.Core.WalletManager
import com.swedishfrenchpress.felt.Core.WalletStartupFailure
import com.swedishfrenchpress.felt.ui.components.GhostButton
import com.swedishfrenchpress.felt.ui.components.IconSwap
import com.swedishfrenchpress.felt.ui.components.InlineNotice
import com.swedishfrenchpress.felt.ui.components.LocalConfirmationToastController
import com.swedishfrenchpress.felt.ui.components.NoticeSeverity
import com.swedishfrenchpress.felt.ui.components.PrimaryButton
import com.swedishfrenchpress.felt.ui.components.TextButtonContext
import com.swedishfrenchpress.felt.ui.components.animatedBlur
import com.swedishfrenchpress.felt.ui.components.morphBlur
import com.swedishfrenchpress.felt.ui.restore.RestoreScanCopy
import com.swedishfrenchpress.felt.ui.restore.RestoreSeedStageContent
import com.swedishfrenchpress.felt.ui.restore.rememberRestoreScanState
import com.swedishfrenchpress.felt.ui.restore.SeedEntryCopy
import com.swedishfrenchpress.felt.ui.restore.pasteSeedPhrase
import com.swedishfrenchpress.felt.ui.restore.rememberSeedPhraseEntryState
import com.swedishfrenchpress.felt.ui.restore.restoreSeedInstallErrorMessage
import com.swedishfrenchpress.felt.ui.restore.runSeedChecksum
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import com.swedishfrenchpress.felt.ui.theme.quietSpec
import com.swedishfrenchpress.felt.ui.theme.scaledBy
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.rememberAppeared
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import com.swedishfrenchpress.felt.ui.theme.riseIn
import com.swedishfrenchpress.felt.ui.theme.withSlashedZero
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ---------------------------------------------------------------------------
// Onboarding: welcome, then Create (the seed phrase, redacted, tap to reveal,
// with an acknowledge checkbox) or Restore (the seed phrase, then the scan
// that looks for its bitcoin). Step changes are quiet 250ms crossfades.
//
// One OnboardingChassis instance is pinned below the step switch; the steps
// render stage-only content above it. The chassis swaps its text in place on
// a step change, each slot with its own cross-fade.
// ---------------------------------------------------------------------------

private sealed interface OnboardingStep {
    data object Welcome : OnboardingStep
    data class ShowMnemonic(val mnemonic: String) : OnboardingStep
    data object RestoreMethod : OnboardingStep
    data object RestoreInput : OnboardingStep

    /** "Looking for your bitcoin": the full scan a restored wallet owes. */
    data object RestoreScan : OnboardingStep
}

private val SeedGridColumnGap = 12.dp
private val SeedGridRowGap = 14.dp
private val SeedIndexWidth = 22.dp
private val SeedBlurRadius = 9.dp

// Step-swap choreography — iOS `stepTransition` (`OnboardingView.swift`):
// entrance 280ms starting 100ms in so it overlaps the exit's tail, exit
// 180ms; both halves blur to 6dp (the stage's materializeBlur radius).
private const val StageEnterMs = 280
private const val StageEnterDelayMs = 100
private const val StageExitMs = 180
private val StageBlurRadius = 6.dp

// Stand-in for the blur wherever it cannot run — see SeedGrid. Blurred, the
// placeholder rows lose enough contrast for the centred reveal overlay to read
// over them; crisp, they collide with it. Fading them buys the same separation
// with no renderer involved. Multiplied into each row's text colour rather
// than applied as `Modifier.alpha`, which is not the same thing — see SeedGrid.
private const val SeedUnblurredAlpha = 0.28f
private val SeedCardRadius = 14.dp
private val SeedCardPadding = 20.dp
private val AckIconSize = 22.dp
private val RevealEyeSize = 22.dp

@Composable
internal fun OnboardingScreen(
    walletManager: WalletManager,
    settingsManager: SettingsManager,
    handoff: OnboardingHandoffController,
) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val walletState by walletManager.state.collectAsState()
    val settings by settingsManager.state.collectAsState()

    // A restore that installed its seed and was interrupted before its scan
    // finished picks up at the scan, not at the welcome screen.
    var step: OnboardingStep by remember {
        mutableStateOf(if (walletManager.hasUnfinishedRestore) OnboardingStep.RestoreScan else OnboardingStep.Welcome)
    }
    var creating by remember { mutableStateOf(false) }
    var retryingStartup by remember { mutableStateOf(false) }
    var createError by remember { mutableStateOf<String?>(null) }
    var restoring by remember { mutableStateOf(false) }
    var restoreGeneration by remember { mutableStateOf(0L) }
    var restoreError by remember { mutableStateOf<String?>(null) }
    val seedState = rememberSeedPhraseEntryState()
    val seedClipboard = LocalClipboardManager.current
    val focusManager = LocalFocusManager.current
    var seedAcknowledged by remember { mutableStateOf(false) }
    var finishing by remember { mutableStateOf(false) }

    /** The seed is written down: install the wallet and hand over to it. */
    fun finishCreate(mnemonic: String) {
        scope.launch {
            finishing = true
            createError = null
            try {
                walletManager.initializeNewWalletForOnboarding(mnemonic)
                // The handoff curtain flips the gate at full cover. Leave
                // `finishing` set: this subtree is torn down at the flip, and
                // re-enabling the button mid-sweep would invite a second run.
                handoff.begin {
                    try {
                        walletManager.completeOnboarding()
                    } catch (t: Throwable) {
                        if (t is CancellationException) throw t
                    }
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                createError = t.userFacingWalletMessage
                finishing = false
            }
        }
    }

    // The scan starts when its step appears. What it found stays on screen
    // until Open Wallet hands over to the wallet.
    val scanState = if (step == OnboardingStep.RestoreScan) rememberRestoreScanState(walletManager) else null
    var openingWallet by remember { mutableStateOf(false) }

    fun openRestoredWallet() {
        if (openingWallet) return
        // Left set: this subtree is torn down when the curtain flips the gate.
        openingWallet = true
        walletManager.clearError()
        handoff.begin {
            try {
                walletManager.completeRestore()
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                walletManager.reportRestoreCompletionFailure()
                openingWallet = false
            }
        }
    }

    // Stage-swap motion: the entrance waits 100ms so it overlaps the tail of
    // the 180ms exit, and both halves ride tween curves matching iOS
    // `.smooth(0.28)` / `.easeOut(0.18)`.
    val reducedMotion = rememberReducedMotion()
    val stageEnterSpec = tween<Float>(
        durationMillis = StageEnterMs,
        delayMillis = StageEnterDelayMs,
        easing = FastOutSlowInEasing,
    )
    val stageExitSpec = tween<Float>(durationMillis = StageExitMs, easing = LinearOutSlowInEasing)

    val chassis: OnboardingChassisModel = when (val current = step) {
        OnboardingStep.Welcome -> welcomeChassis(
            creating = creating,
            retryingStartup = retryingStartup,
            onCreate = {
                seedAcknowledged = false
                scope.launch {
                    creating = true
                    createError = null
                    try {
                        // Resume an interrupted onboarding with its original
                        // seed — the user may have written those words down.
                        val mnemonic = walletManager.persistedOnboardingMnemonic()
                            ?: walletManager.generateMnemonicForOnboarding()
                        step = OnboardingStep.ShowMnemonic(mnemonic)
                    } catch (t: Throwable) {
                        if (t is CancellationException) throw t
                        createError = t.message ?: "Couldn't create a wallet."
                    } finally {
                        creating = false
                    }
                }
            },
            onRestore = {
                restoreError = null
                step = OnboardingStep.RestoreMethod
            },
        )

        is OnboardingStep.ShowMnemonic -> OnboardingChassisModel(
            primary = ChassisAction(
                label = "I've Saved My Seed Phrase",
                onClick = { finishCreate(current.mnemonic) },
                enabled = seedAcknowledged && !finishing,
                loading = finishing,
                testTag = UiTestTags.SeedSaved,
            ),
        )

        OnboardingStep.RestoreMethod -> OnboardingChassisModel(
            // Android has no cloud backup of the seed to offer, so the
            // chooser's single real option keeps its Secondary styling in
            // the primary slot.
            primary = ChassisAction(
                label = "Use Seed Phrase",
                onClick = {
                    restoreError = null
                    // No reset: back is a one-hop peek at the method chooser,
                    // and returning must not cost the words already entered.
                    step = OnboardingStep.RestoreInput
                },
                style = ChassisButtonStyle.Secondary,
            ),
        )

        OnboardingStep.RestoreInput -> {
            OnboardingChassisModel(
                primary = ChassisAction(
                    label = "Continue",
                    onClick = {
                        if (!restoring) {
                            val generation = ++restoreGeneration
                            // Install the restored wallet first: the scan
                            // that follows runs on it.
                            scope.launch {
                                restoring = true
                                restoreError = null
                                val normalized = MnemonicInput.normalize(seedState.phrase)
                                try {
                                    walletManager.initializeRestoredWallet(normalized)
                                    if (restoreGeneration == generation) {
                                        step = OnboardingStep.RestoreScan
                                    }
                                } catch (t: Throwable) {
                                    if (t is CancellationException) throw t
                                    if (restoreGeneration == generation) {
                                        restoreError = restoreSeedInstallErrorMessage(t)
                                    }
                                } finally {
                                    if (restoreGeneration == generation) {
                                        restoring = false
                                    }
                                }
                            }
                        }
                    },
                    enabled = seedState.isComplete && !seedState.isReviewing && !restoring,
                    loading = restoring,
                ),
                // Paste lives in the stage's chip row, not here: as a chassis
                // tertiary it vanished on the first keystroke and shifted
                // Continue, and it buried the most common restore path under
                // a disabled button.
            )
        }

        // Forward-only, and nothing to tap while it looks: the stage's
        // spinner carries the wait.
        OnboardingStep.RestoreScan -> when {
            scanState?.found == true -> OnboardingChassisModel(
                primary = ChassisAction(
                    label = RestoreScanCopy.OpenWalletLabel,
                    onClick = ::openRestoredWallet,
                    enabled = !openingWallet,
                    testTag = UiTestTags.OpenRestoredWallet,
                ),
            )
            scanState?.failure != null -> OnboardingChassisModel(
                primary = ChassisAction(
                    label = RestoreScanCopy.RetryLabel,
                    onClick = { scanState.retry() },
                    colors = ButtonDefaults.filledTonalButtonColors(),
                ),
            )
            else -> OnboardingChassisModel()
        }
    }

    // System back mirrors the on-screen back buttons, and only those: seed
    // reveal, the method chooser, and seed entry retreat. Steps with no back
    // affordance (welcome and the forward-only scan) keep the platform
    // default (exit).
    BackHandler(
        enabled = step is OnboardingStep.ShowMnemonic ||
            step is OnboardingStep.RestoreMethod ||
            step is OnboardingStep.RestoreInput,
    ) {
        when (step) {
            is OnboardingStep.ShowMnemonic -> if (!finishing) step = OnboardingStep.Welcome
            OnboardingStep.RestoreMethod -> step = OnboardingStep.Welcome
            OnboardingStep.RestoreInput -> if (!restoring) {
                // Same sequenced exit as the on-screen back button.
                focusManager.clearFocus()
                scope.launch {
                    delay(250)
                    if (step == OnboardingStep.RestoreInput) {
                        step = OnboardingStep.RestoreMethod
                    }
                }
            }
            else -> Unit
        }
    }

    val accessory: (@Composable () -> Unit)? = if (step is OnboardingStep.ShowMnemonic) {
        {
            Column(
                verticalArrangement = Arrangement.spacedBy(CashuTheme.spacing.loose),
            ) {
                SeedWarningNotice()
                SeedAcknowledgeRow(
                    acknowledged = seedAcknowledged,
                    onToggle = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        seedAcknowledged = !seedAcknowledged
                    },
                )
            }
        }
    } else {
        null
    }

    // Chassis height feeds the ASCII backdrop's underlap. Constant across the
    // welcome/restore pair (two capsules, no accessory), so the terrain
    // cannot shift on that swap.
    var chassisHeightPx by remember { mutableStateOf(0) }
    // The pair's exit hides the field on the same gesture that drops a
    // chassis capsule (and raises the seed keyboard), and the chassis height
    // springs to its new value — a live read slides the vault mid-fade, the
    // "push" jank iOS fixed in OnboardingView. The last on-screen height is
    // held for the whole time the field is off the pair, so the exit stays
    // the documented opacity-only fade; live tracking resumes on return, at
    // opacity 0, where the swap is invisible.
    val asciiFieldShowing = step is OnboardingStep.Welcome || step is OnboardingStep.RestoreMethod
    var asciiFieldHeldChassisPx by remember { mutableStateOf<Int?>(null) }

    // The backdrop's material target: Welcome runs the tall terrain, Restore
    // Wallet morphs it into the vault door, and every other step holds the
    // last value — the pair's exit is opacity-only.
    var asciiVault by remember { mutableStateOf(false) }
    LaunchedEffect(step) {
        when (step) {
            is OnboardingStep.Welcome -> asciiVault = false
            is OnboardingStep.RestoreMethod -> asciiVault = true
            else -> Unit
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .testTag(UiTestTags.OnboardingRoot)
            .background(MaterialTheme.colorScheme.background),
    ) {
        // The field layer, hoisted here — behind the stage switch, in front
        // of the window ground — so the Welcome ↔ Restore Wallet swap changes
        // the text above it and the field's *material*, never its glyph grid
        // (see AsciiField.kt): the tall terrain on Welcome deforms into the
        // vault door on Restore Wallet, the morph between them the cue that
        // the screen changed. Exactly these two steps show it; every other
        // step fades it out on the stage swap's own specs, pauses the clock,
        // and holds the last material so the field never morphs mid-fade.
        // Mounted *outside* the inset padding below so the field's floor runs
        // behind the nav bar to the physical screen bottom; the backdrop
        // reads the insets itself.
        OnboardingAsciiBackdrop(
            visible = asciiFieldShowing,
            vault = asciiVault,
            chassisHeightPx = if (asciiFieldShowing) chassisHeightPx else (asciiFieldHeldChassisPx ?: chassisHeightPx),
            modifier = Modifier.matchParentSize(),
        )
        OnboardingScaffold(
            chassis = chassis,
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
            accessory = accessory,
            chassisModifier = Modifier.onSizeChanged {
                chassisHeightPx = it.height
                if (asciiFieldShowing) asciiFieldHeldChassisPx = it.height
            },
        ) {
            AnimatedContent(
                targetState = step,
                modifier = Modifier.fillMaxSize(),
                // Quiet materialize — no lateral push between steps (2026-06-26
                // iOS decision, binding product behavior). The incoming stage
                // scales 0.96 → 1 while fading in and resolving from blur; the
                // outgoing stage blurs and fades faster — exits subtler than
                // entrances, and the entrance starts 100ms in so it overlaps
                // the exit's tail rather than queueing behind it.
                // Reduce Motion keeps a plain crossfade.
                transitionSpec = {
                    if (reducedMotion) {
                        fadeIn(tween(250)).togetherWith(fadeOut(tween(180)))
                    } else {
                        (
                            fadeIn(stageEnterSpec) +
                                scaleIn(animationSpec = stageEnterSpec, initialScale = 0.96f)
                            )
                            .togetherWith(fadeOut(stageExitSpec))
                    }
                },
                label = "onboarding-step",
            ) { current ->
                // The blur rides BOTH halves off the transition clock (iOS
                // `materializeBlur(6)` on insertion and removal): without the
                // outgoing half softening too, the swap reads as two objects
                // overlapping instead of one resolving. On the initial
                // composition the transition is already at Visible, so a cold
                // launch's first frame renders sharp.
                Box(
                    Modifier
                        .fillMaxSize()
                        .then(
                            morphBlur(
                                StageBlurRadius,
                                enterSpec = stageEnterSpec,
                                exitSpec = stageExitSpec,
                            ),
                        ),
                ) {
                    when (current) {
                        OnboardingStep.Welcome -> WelcomeStageContent(
                            startupFailure = walletState.startupFailure,
                            retryingStartup = retryingStartup,
                            errorText = createError,
                            onRetryStartup = {
                                scope.launch {
                                    retryingStartup = true
                                    try {
                                        walletManager.initialize()
                                    } finally {
                                        retryingStartup = false
                                    }
                                }
                            },
                        )

                        is OnboardingStep.ShowMnemonic -> ShowMnemonicStageContent(
                            mnemonic = current.mnemonic,
                            onBack = { if (!finishing) step = OnboardingStep.Welcome },
                            errorText = createError,
                        )

                        OnboardingStep.RestoreMethod -> Column(Modifier.fillMaxSize()) {
                            OnboardingBackButton(
                                onBack = { step = OnboardingStep.Welcome },
                                modifier = Modifier.padding(
                                    start = OnboardingMetrics.BarStartInset,
                                    top = OnboardingMetrics.BarTopInset,
                                ),
                            )
                            OnboardingStepHeader(
                                title = "Restore wallet.",
                                subhead = "Choose how to restore your wallet.",
                                modifier = Modifier
                                    .riseIn(rememberAppeared(), index = 0)
                                    .padding(top = OnboardingMetrics.TitleGap),
                            )
                            Spacer(Modifier.weight(1f))
                        }

                        OnboardingStep.RestoreInput -> Column(Modifier.fillMaxSize()) {
                            val restoreInputAppeared = rememberAppeared()
                            OnboardingBackButton(
                                // The tap answers at once with the materialize
                                // cross-fade, and the keyboard drops concurrently
                                // as its own system motion — the iOS exit. The
                                // earlier sequenced version (keyboard, 250ms,
                                // then swap) read as a dead wait followed by a
                                // lurch; it only existed because the chassis
                                // used to travel with the keyboard mid-morph
                                // ("buttons mash to the bottom", device review
                                // 2026-08-08). The backdrop is IME-blind and
                                // holds its chassis height through the exit now,
                                // so the dismissing keyboard merely uncovers a
                                // stage that is already settling. Back is one
                                // hop to the method chooser.
                                onBack = {
                                    focusManager.clearFocus()
                                    step = OnboardingStep.RestoreMethod
                                },
                                modifier = Modifier.padding(
                                    start = OnboardingMetrics.BarStartInset,
                                    top = OnboardingMetrics.BarTopInset,
                                ),
                            )
                            OnboardingStepHeader(
                                title = "Restore wallet.",
                                subhead = SeedEntryCopy.SUBHEAD,
                                modifier = Modifier
                                    .riseIn(restoreInputAppeared, index = 0)
                                    .padding(top = OnboardingMetrics.TitleGap),
                            )
                            RestoreSeedStageContent(
                                state = seedState,
                                onOutcome = { outcome ->
                                    if (outcome != CommitOutcome.Ignored) {
                                        seedState.notice = null
                                        restoreError = null
                                    }
                                    if (outcome == CommitOutcome.Completed) {
                                        scope.launch {
                                            runSeedChecksum(seedState) {
                                                walletManager.validateMnemonic(it)
                                            }
                                        }
                                    }
                                },
                                onPaste = {
                                    scope.launch {
                                        pasteSeedPhrase(seedState, seedClipboard.getText()?.text) {
                                            walletManager.validateMnemonic(it)
                                        }
                                    }
                                },
                                errorText = restoreError,
                                modifier = Modifier
                                    .riseIn(restoreInputAppeared, index = 1)
                                    .weight(1f)
                                    .fillMaxWidth(),
                            )
                        }

                        OnboardingStep.RestoreScan -> Column(Modifier.fillMaxSize()) {
                            val found = scanState?.found == true
                            // No back button on this step (forward-only), so it
                            // reserves the bar band rather than skipping it;
                            // otherwise the title jumps up 56 dp on arrival.
                            OnboardingStepHeader(
                                title = if (found) RestoreScanCopy.FoundTitle else RestoreScanCopy.Title,
                                subhead = when {
                                    found -> RestoreScanCopy.foundSubhead(walletState.balance)
                                    scanState?.failure != null -> null
                                    else -> RestoreScanCopy.Subhead
                                },
                                modifier = Modifier
                                    .riseIn(rememberAppeared(), index = 0)
                                    .padding(top = OnboardingMetrics.TitleTopInset),
                            )
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                                contentAlignment = Alignment.Center,
                            ) {
                                when {
                                    // The recovered balance, and that the scan is done.
                                    found -> RestoreScanFound(
                                        balance = walletState.balance,
                                        useBitcoinSymbol = settings.useBitcoinSymbol,
                                        modifier = Modifier.padding(horizontal = CtaPadding),
                                    )
                                    scanState?.scanning == true -> SpinnerRing(size = RestoreScanSpinnerSize)
                                }
                            }
                            // Pinned just above the button that answers it.
                            (scanState?.failure ?: walletState.errorMessage)?.let { message ->
                                InlineNotice(
                                    text = message,
                                    severity = NoticeSeverity.Error,
                                    modifier = Modifier.padding(horizontal = CtaPadding),
                                )
                                Spacer(Modifier.height(CashuTheme.spacing.snug))
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Welcome
// ---------------------------------------------------------------------------

/** The welcome chassis — shared with WalletStartupFailureComposeTest so the
 * test composes exactly the production frame. */
@Composable
internal fun welcomeChassis(
    creating: Boolean,
    retryingStartup: Boolean,
    onCreate: () -> Unit,
    onRestore: () -> Unit,
): OnboardingChassisModel = OnboardingChassisModel(
    primary = ChassisAction(
        label = "Create Wallet",
        onClick = onCreate,
        enabled = !retryingStartup,
        loading = creating,
        testTag = UiTestTags.CreateWallet,
        colors = ButtonDefaults.filledTonalButtonColors(),
    ),
    secondary = ChassisAction(
        label = "Restore Wallet",
        onClick = onRestore,
        style = ChassisButtonStyle.Secondary,
        enabled = !creating && !retryingStartup,
    ),
)

/** The welcome stage: the app's title where every other step puts its own, then
 * startup-failure recovery + create errors pinned just above the chassis. */
@Composable
internal fun WelcomeStageContent(
    startupFailure: WalletStartupFailure?,
    retryingStartup: Boolean,
    errorText: String?,
    onRetryStartup: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxSize()) {
        // The only title that keeps a hardcoded break: the second sentence
        // must not be split by a natural wrap.
        //
        // Welcome draws no bar button, so it reserves the bar band the way
        // the forward-only scan step does: the title lands on the same line
        // as every other step's.
        OnboardingStepHeader(
            title = "Your bitcoin.\nIn your pocket.",
            subhead = "A simple, self-custodial Bitcoin wallet.",
            modifier = Modifier
                .riseIn(rememberAppeared(), index = 0)
                .padding(top = OnboardingMetrics.TitleTopInset),
        )
        Spacer(Modifier.weight(1f))
        if (startupFailure != null) {
            Column(
                modifier = Modifier.padding(horizontal = CtaPadding),
                verticalArrangement = Arrangement.spacedBy(CashuTheme.spacing.snug),
            ) {
                InlineNotice(text = startupFailure.message, severity = NoticeSeverity.Error)
                PrimaryButton(
                    text = startupFailure.recoveryActionLabel,
                    onClick = onRetryStartup,
                    loading = retryingStartup,
                    modifier = Modifier.testTag(UiTestTags.RetryWalletStartup),
                )
            }
            Spacer(Modifier.height(CashuTheme.spacing.snug))
        }
        if (errorText != null) {
            InlineNotice(
                text = errorText,
                severity = NoticeSeverity.Error,
                modifier = Modifier.padding(horizontal = CtaPadding),
            )
            Spacer(Modifier.height(CashuTheme.spacing.snug))
        }
    }
}

// ---------------------------------------------------------------------------
// Seed phrase (showMnemonic)
// ---------------------------------------------------------------------------

/**
 * Mirrors [SeedAcknowledgeRow]'s geometry — icon column, gap, and text style
 * all match — so the two read as one aligned block. Deliberately a warning
 * triangle, not a check-shield: a shield reads as "you're protected", which is
 * the opposite of what this sentence says.
 *
 * Not [com.swedishfrenchpress.felt.ui.components.InlineNotice] — that is a tinted rounded
 * container, and this screen already has one card. A bare row keeps the
 * bottom band quiet.
 */
@Composable
internal fun SeedWarningNotice(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = CashuTheme.spacing.micro),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(CashuTheme.spacing.snug),
    ) {
        Icon(
            imageVector = Icons.Filled.Warning,
            contentDescription = null,
            tint = CashuTheme.colors.onPendingContainer,
            modifier = Modifier.size(AckIconSize),
        )
        Text(
            text = "Never share these words with anyone.",
            style = MaterialTheme.typography.bodyMedium,
            color = CashuTheme.colors.onPendingContainer,
        )
    }
}

/** The acknowledge row rides the chassis accessory slot — above the primary it
 * gates, so it can never move the button. The warning rides it for the same
 * reason: pinned there it argues for the checkbox directly below it and can
 * never push the CTA around. */
@Composable
internal fun SeedAcknowledgeRow(
    acknowledged: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onToggle,
            )
            .testTag(UiTestTags.AcknowledgeSeed)
            .padding(horizontal = CashuTheme.spacing.micro),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(CashuTheme.spacing.snug),
    ) {
        // Circle ↔ check morphs (iOS .contentTransition(.symbolEffect(.replace))).
        IconSwap(
            icon = if (acknowledged) Icons.Filled.CheckCircle else Icons.Outlined.Circle,
            contentDescription = if (acknowledged) "Acknowledged" else "Not acknowledged",
            tint = if (acknowledged) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.size(AckIconSize),
        )
        Text(
            text = "I've written down my seed phrase and stored it safely.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The seed stage: back, header + warning at the top, redacted grid with
 * tap-to-reveal, and Copy. */
@Composable
internal fun ShowMnemonicStageContent(
    mnemonic: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    errorText: String? = null,
) {
    val clipboard = LocalClipboardManager.current
    val confirmationToastController = LocalConfirmationToastController.current
    val haptics = LocalHapticFeedback.current
    val words = remember(mnemonic) { mnemonic.trim().split(' ').filter { it.isNotBlank() } }

    var revealed by remember { mutableStateOf(false) }

    // Tapping the card toggles the phrase, like iOS — the seed should be easy
    // to put away once it's been written down, not stuck on screen for the
    // rest of the step. Hiding re-composes the "••••••" placeholders, so the
    // real words stop being drawn on the same frame the blur returns.
    fun toggleReveal() {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        revealed = !revealed
    }

    Column(
        modifier = modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        OnboardingBackButton(
            onBack = onBack,
            modifier = Modifier
                .align(Alignment.Start)
                .padding(
                    start = OnboardingMetrics.BarStartInset,
                    top = OnboardingMetrics.BarTopInset,
                ),
        )
        // Title + subhead only, like every sibling step. The "never share"
        // warning used to sit here; it now rides the chassis accessory
        // directly above the acknowledge row it argues for.
        OnboardingStepHeader(
            title = "Your seed phrase.",
            subhead = "Write these 12 words down in order. This is the only way to recover your wallet.",
            modifier = Modifier
                .riseIn(rememberAppeared(), index = 0)
                .padding(top = OnboardingMetrics.TitleGap),
        )
        // The seed grid deliberately gets NO entrance motion: any motion on
        // this block reads as a flicker on first paint, and recomposition
        // mid-entrance restarts it. The step crossfade owns its appearance;
        // the tap-to-reveal swap is untouched.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = CashuTheme.spacing.section),
            // default + snug = 20dp between grid and Copy — flush against the
            // words the link read as part of the grid (design review).
            verticalArrangement = Arrangement.spacedBy(CashuTheme.spacing.snug),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // SeedPhraseReveal draws its own card — the caller passes layout
            // only, so the screenshot previews can't drift from production.
            SeedPhraseReveal(
                words = words,
                revealed = revealed,
                onToggle = ::toggleReveal,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = HeaderPadding),
            )
            GhostButton(
                context = TextButtonContext.Compact,
                text = "Copy",
                leadingIcon = Icons.Outlined.ContentCopy,
                onClick = {
                    clipboard.setText(AnnotatedString(words.joinToString(" ")))
                    confirmationToastController?.show("Copied recovery phrase")
                },
                // The card edge already separates the link from the words, so
                // the total gap is 16 (snug + snug), not the bare grid's 20.
                modifier = Modifier.padding(top = CashuTheme.spacing.snug),
            )
        }
        Spacer(Modifier.weight(1f))
        if (errorText != null) {
            InlineNotice(
                text = errorText,
                severity = NoticeSeverity.Error,
                modifier = Modifier.padding(horizontal = CtaPadding),
            )
            Spacer(Modifier.height(CashuTheme.spacing.snug))
        }
    }
}

/**
 * The seed card: keeps the masked phrase out of TalkBack's tree and replaces the
 * whole visual with one reveal control. Once revealed, the masking semantics
 * disappear so TalkBack can traverse the ordered words in [SeedGrid], and the
 * card's click action becomes "Hide seed phrase" — tapping toggles both ways.
 *
 * Draws its own card surface (The Seed Card Exception — the phrase is a single
 * object you act on, not screen content, so it earns a container; the card is
 * also what gives tap-to-reveal a visible edge, where the gesture previously
 * targeted an invisible box). Owning the surface here rather than at the call
 * site is what keeps the screenshot previews from drifting from production.
 */
@Composable
internal fun SeedPhraseReveal(
    words: List<String>,
    revealed: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val currentToggle by rememberUpdatedState(onToggle)
    val accessibilityModifier = if (revealed) {
        // Revealed: the card stays tappable so the phrase can be put away
        // again. Deliberately NOT `Modifier.clickable` — that merges its
        // descendants' semantics, collapsing the 12 individually-traversable
        // words into a single node and destroying the ordered per-word
        // reading TalkBack relies on (and that
        // `revealReplacesActionWithOrderedNumberedWords` asserts). A raw
        // pointer handler plus a non-merging `onClick` semantic gives the same
        // affordance while leaving the subtree intact.
        Modifier
            .pointerInput(Unit) { detectTapGestures { currentToggle() } }
            .semantics {
                onClick(label = "Hide seed phrase") {
                    currentToggle()
                    true
                }
            }
    } else {
        Modifier
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClickLabel = "Reveal seed phrase",
                onClick = onToggle,
            )
            .clearAndSetSemantics {
                semanticsTestTag = UiTestTags.RevealSeed
                contentDescription = "Reveal seed phrase"
                role = Role.Button
                onClick(label = "Reveal seed phrase") {
                    onToggle()
                    true
                }
            }
    }

    Box(
        // Modifier order is load-bearing. clip + background come BEFORE the
        // clickable so the whole card is the tap target, and the card's inner
        // padding comes AFTER it — padded first, the tap target would shrink
        // to the grid and the 20dp margin would look tappable without being
        // tappable. Callers pass layout only.
        modifier = modifier
            .clip(RoundedCornerShape(SeedCardRadius))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .then(accessibilityModifier)
            .padding(SeedCardPadding),
        contentAlignment = Alignment.Center,
    ) {
        SeedGrid(words = words, revealed = revealed)
        if (!revealed) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(CashuTheme.spacing.micro),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Visibility,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(RevealEyeSize),
                )
                Text(
                    text = "Tap to reveal",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * 3-column × 4-row seed grid — iOS mnemonicWordsGrid. Zero-padded indices in a
 * fixed trailing-aligned column, monospaced medium words. The card around the
 * whole grid (applied by the caller, see The Seed Card Exception) carries the
 * containment, so the words themselves stay quiet — no per-word chrome.
 *
 * While hidden the real words are never composed (iOS `.redacted` rationale:
 * an animatable blur alone can flicker the phrase legible on entrance, and
 * `Modifier.blur` is a no-op below API 31). Placeholder dots stand in, with
 * the blur layered on top where supported.
 *
 * Two places cannot blur: API 26–30, where `Modifier.blur` silently does
 * nothing, and `LocalInspectionMode` (Studio previews and the screenshot
 * baselines), where layoutlib routes it through Skia and the convolution is
 * only deterministic per host — the same hidden-seed preview differs by one
 * 8-bit level across ~4% of the card between macOS/arm64 and Linux/x86_64,
 * which is an unfixable mismatch when references are regenerated on a Mac and
 * validated on Linux CI.
 *
 * Both fall back to fading the rows instead. That is not only a test
 * accommodation: unfaded, the crisp placeholder rows run straight through the
 * centred "Tap to reveal" overlay, which is what every API 26–30 device has
 * been rendering. API 31+ still blurs and is unchanged.
 *
 * The fade is multiplied into each row's text colour, NOT applied as
 * `Modifier.alpha`. The modifier promotes the grid to an offscreen layer, so
 * every glyph is blended twice — once at its own alpha, once when the layer
 * composites — and the second rounding is host-dependent in the same way the
 * blur was, just 20× smaller (~0.2% of pixels, still fatal to a pixel-exact
 * validator). Folding the factor into the colour keeps it to a single blend in
 * the normal raster pass, which the revealed baseline already proves is stable
 * across hosts: its index column draws at `alpha = 0.65f` and has never
 * mismatched.
 */
@Composable
private fun SeedGrid(words: List<String>, revealed: Boolean) {
    val reducedMotion = rememberReducedMotion()
    val canBlur = !LocalInspectionMode.current &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        !reducedMotion
    // The reveal is a ramp, not a cut: the radius animates 9 → 0 on reveal
    // (and back on hide), so the placeholder → real-word swap lands under a
    // still-heavy blur and resolves — iOS `.blur(radius:)` on `.snappy`.
    // First composition initializes at the target, so a hidden grid never
    // passes through radius 0. Under reduced motion the target stays 0.dp and
    // the unblurred fade keeps the reveal overlay legible.
    val blurRadiusState = animateDpAsState(
        targetValue = if (!revealed && canBlur) SeedBlurRadius else 0.dp,
        animationSpec = quietSpec(),
        label = "seed-reveal-blur",
    )
    val fade = if (!revealed && !canBlur) SeedUnblurredAlpha else 1f
    val indexStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = CashuTheme.fonts.mono).withSlashedZero()
    val wordStyle = MaterialTheme.typography.bodyMedium.copy(
        fontFamily = CashuTheme.fonts.mono,
        fontWeight = FontWeight.Medium,
    )
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val indexWidth = with(density) {
        textMeasurer.measure("00", indexStyle).size.width.toDp()
    }.coerceAtLeast(SeedIndexWidth)
    val wordWidth = with(density) {
        textMeasurer.measure("m".repeat(maxOf(8, words.maxOfOrNull { it.length } ?: 8)), wordStyle).size.width.toDp()
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cellWidth = indexWidth + CashuTheme.spacing.micro + wordWidth
        val columns = ((maxWidth + SeedGridColumnGap) / (cellWidth + SeedGridColumnGap)).toInt().coerceIn(1, 3)
        val scale = (maxWidth / cellWidth).coerceAtMost(1f)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (revealed) {
                        Modifier.semantics {
                            semanticsTestTag = UiTestTags.SeedPhrase
                            isTraversalGroup = true
                        }
                    } else {
                        Modifier.clearAndSetSemantics {
                            semanticsTestTag = UiTestTags.HiddenSeedPhrase
                        }
                    },
                )
                .then(if (canBlur) Modifier.animatedBlur(blurRadiusState) else Modifier),
            verticalArrangement = Arrangement.spacedBy(SeedGridRowGap),
        ) {
            words.chunked(columns).forEachIndexed { rowIndex, rowWords ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(SeedGridColumnGap),
                ) {
                    rowWords.forEachIndexed { columnIndex, word ->
                        val number = rowIndex * columns + columnIndex + 1
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .then(
                                    if (revealed) {
                                        Modifier.clearAndSetSemantics {
                                            contentDescription = "$number. $word"
                                            traversalIndex = number.toFloat()
                                        }
                                    } else {
                                        Modifier
                                    },
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(CashuTheme.spacing.micro),
                        ) {
                            Text(
                                text = "%02d".format(number),
                                style = indexStyle.scaledBy(scale),
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f * fade),
                                textAlign = TextAlign.End,
                                modifier = Modifier.width(indexWidth * scale),
                            )
                            Text(
                                text = if (revealed) word else "••••••",
                                style = wordStyle.scaledBy(scale),
                                color = if (revealed) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f * fade)
                                },
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }
}
