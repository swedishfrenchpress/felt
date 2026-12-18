package com.swedishfrenchpress.felt.ui.onboarding

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag as semanticsTestTag
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.Bitcoin.SeedPhraseClipboard
import com.swedishfrenchpress.felt.Core.CommitOutcome
import com.swedishfrenchpress.felt.Core.MnemonicInput
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.Vault.VaultManager
import com.swedishfrenchpress.felt.Core.WalletHaptic
import com.swedishfrenchpress.felt.Core.WalletManager
import com.swedishfrenchpress.felt.Core.WalletStartupFailure
import com.swedishfrenchpress.felt.Core.Wallet.WalletErrorMessages
import com.swedishfrenchpress.felt.Core.Wallet.userFacingWalletMessage
import com.swedishfrenchpress.felt.Core.rememberWalletHaptics
import com.swedishfrenchpress.felt.ui.components.AmountHero
import com.swedishfrenchpress.felt.ui.components.GhostButton
import com.swedishfrenchpress.felt.ui.components.IconSwap
import com.swedishfrenchpress.felt.ui.components.InlineNotice
import com.swedishfrenchpress.felt.ui.components.LocalConfirmationToastController
import com.swedishfrenchpress.felt.ui.components.NoticeSeverity
import com.swedishfrenchpress.felt.ui.components.ScrollFadeBand
import com.swedishfrenchpress.felt.ui.components.TextButtonContext
import com.swedishfrenchpress.felt.ui.components.WalletStartupFailureNotice
import com.swedishfrenchpress.felt.ui.components.animatedBlur
import com.swedishfrenchpress.felt.ui.restore.RestoreScanCopy
import com.swedishfrenchpress.felt.ui.restore.SealSeedEntryBar
import com.swedishfrenchpress.felt.ui.restore.SeedEntryCopy
import com.swedishfrenchpress.felt.ui.restore.SeedEntryNotice
import com.swedishfrenchpress.felt.ui.restore.pasteSeedPhrase
import com.swedishfrenchpress.felt.ui.restore.rememberRestoreScanState
import com.swedishfrenchpress.felt.ui.restore.restoreSeedInstallErrorMessage
import com.swedishfrenchpress.felt.ui.restore.runSeedChecksum
import com.swedishfrenchpress.felt.ui.security.SecureWindowEffect
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import com.swedishfrenchpress.felt.ui.theme.AmountScale
import com.swedishfrenchpress.felt.ui.theme.FeltTheme
import com.swedishfrenchpress.felt.ui.theme.atSize
import com.swedishfrenchpress.felt.ui.theme.quietSpec
import com.swedishfrenchpress.felt.ui.theme.rememberAppeared
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import com.swedishfrenchpress.felt.ui.theme.scaledBy
import com.swedishfrenchpress.felt.ui.theme.withSlashedZero
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

// ---------------------------------------------------------------------------
// Seal Onboarding (Android twin of iOS OnboardingView + SealCellGrid)
//
// Centred 220dp tactile vault-cell grid on every step; 12 tap-to-reveal tiles
// for seed backup; press-and-hold padlock to seal; padlock or green check
// flies into the centre Wallet tab on completion. No ribbon shader, no checkbox.
// ---------------------------------------------------------------------------

internal sealed interface OnboardingStep {
    data object Welcome : OnboardingStep
    data class ShowMnemonic(val mnemonic: String) : OnboardingStep
    data class SealWallet(val mnemonic: String) : OnboardingStep
    data object RestoreMethod : OnboardingStep
    data object RestoreInput : OnboardingStep
    data object RestoreScan : OnboardingStep
}

private const val StageEnterMs = 180
private const val StageEnterDelayMs = 20
private const val StageExitMs = 140

/** Seal's clean Y-rise without stacked double-blur (matching iOS `rise(index:)`). */
@Composable
private fun Modifier.sealRise(appeared: Boolean, index: Int): Modifier {
    if (LocalInspectionMode.current) return this
    val reducedMotion = rememberReducedMotion()
    val delayMs = if (reducedMotion) 0 else when (index) {
        0 -> 0
        1 -> 40
        else -> 70
    }
    val progress by animateFloatAsState(
        targetValue = if (appeared) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (reducedMotion) 200 else 220,
            delayMillis = delayMs,
            easing = SealEaseOut,
        ),
        label = "seal-rise-$index",
    )
    val density = LocalDensity.current
    val risePx = with(density) { 8.dp.toPx() }
    return this.graphicsLayer {
        alpha = progress
        translationY = if (reducedMotion) 0f else risePx * (1f - progress)
    }
}

private val SeedGridColumnGap = 12.dp
private val SeedGridRowGap = 14.dp
private val SeedIndexWidth = 22.dp
private val SeedBlurRadius = 9.dp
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
    vaultManager: VaultManager? = null,
    place: OnboardingPlace = viewModel(),
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val confirmationToastController = LocalConfirmationToastController.current
    val haptics = rememberWalletHaptics()
    val walletState by walletManager.state.collectAsState()
    val settings by settingsManager.state.collectAsState()

    // The step, the tiles seen and the restore's words live in [place], so
    // rebuilding the activity (a switch to dark mode) keeps them.
    var step: OnboardingStep by remember(place) {
        place.step {
            if (walletManager.hasUnfinishedRestore) OnboardingStep.RestoreScan else OnboardingStep.Welcome
        }
    }
    // Once onboarding is passed and has left the screen, the next one (after
    // Delete Wallet) starts from the beginning.
    DisposableEffect(place) {
        onDispose {
            if (!walletManager.state.value.needsOnboarding) place.reset()
        }
    }
    var creating by remember { mutableStateOf(false) }
    var retryingStartup by remember { mutableStateOf(false) }
    var createError by remember { mutableStateOf<String?>(null) }
    var restoring by remember { mutableStateOf(false) }
    var restoreGeneration by remember { mutableStateOf(0L) }
    var restoreError by remember { mutableStateOf<String?>(null) }

    // Seal 12-tile backup state
    var openSeedTile by remember { mutableStateOf<Int?>(null) }
    var allSeedShown by remember { mutableStateOf(false) }
    var seenSeedIndices by place.seenSeedIndices

    // Hold-to-seal state + wallet initialization on lock
    val sealHold = rememberSealHoldState()
    var initializedForSeal by remember { mutableStateOf(false) }
    var initializingWallet by remember { mutableStateOf(false) }
    var finishing by remember { mutableStateOf(false) }

    // Measured root rect of the 220dp SealCellGrid for the Wallet-tab flight
    var stageGridRect by remember { mutableStateOf<Rect?>(null) }

    // Restore 12-tile state
    val seedState = place.seedEntry
    val seedClipboard = LocalClipboardManager.current
    val focusManager = LocalFocusManager.current
    var restoreBatchFill by remember { mutableStateOf(false) }
    // From the words already typed, so a rebuilt screen does not play them in as a paste.
    var prevRestoreCount by remember { mutableIntStateOf(seedState.enteredCount) }

    LaunchedEffect(seedState.enteredCount) {
        restoreBatchFill = (seedState.enteredCount - prevRestoreCount) > 1
        prevRestoreCount = seedState.enteredCount
    }

    // Wire hold-to-seal completion to initialize the new wallet so Open Wallet is instant.
    val currentStepRef by rememberUpdatedState(step)
    LaunchedEffect(Unit) {
        sealHold.setOnSealed {
            val sealStep = currentStepRef as? OnboardingStep.SealWallet ?: return@setOnSealed
            if (initializedForSeal || initializingWallet) return@setOnSealed
            scope.launch {
                initializingWallet = true
                createError = null
                try {
                    walletManager.initializeNewWalletForOnboarding(sealStep.mnemonic)
                    initializedForSeal = true
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    createError = t.userFacingWalletMessage
                } finally {
                    initializingWallet = false
                }
            }
        }
    }

    fun openCreatedWallet(mnemonic: String) {
        if (finishing) return
        haptics.perform(WalletHaptic.Selection)
        scope.launch {
            finishing = true
            createError = null
            try {
                if (!initializedForSeal) {
                    walletManager.initializeNewWalletForOnboarding(mnemonic)
                    initializedForSeal = true
                }
                handoff.begin(
                    grid = OnboardingHandoffGrid.ClosedPadlock,
                    sourceRect = stageGridRect,
                ) {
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

    val scanState = if (step == OnboardingStep.RestoreScan) {
        rememberRestoreScanState(walletManager, vaultManager)
    } else {
        null
    }
    var openingWallet by remember { mutableStateOf(false) }

    fun openRestoredWallet() {
        if (openingWallet) return
        haptics.perform(WalletHaptic.Selection)
        openingWallet = true
        walletManager.clearError()
        handoff.begin(
            grid = OnboardingHandoffGrid.FoundCheck,
            sourceRect = stageGridRect,
        ) {
            try {
                walletManager.completeRestore()
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                walletManager.reportRestoreCompletionFailure()
                openingWallet = false
            }
        }
    }

    val reducedMotion = rememberReducedMotion()
    val stageEnterSpec = tween<Float>(
        durationMillis = StageEnterMs,
        delayMillis = StageEnterDelayMs,
        easing = SealEaseOut,
    )
    val stageExitSpec = tween<Float>(durationMillis = StageExitMs, easing = SealEaseOut)

    val chassis: OnboardingChassisModel = when (val current = step) {
        OnboardingStep.Welcome -> welcomeChassis(
            creating = creating,
            retryingStartup = retryingStartup,
            onCreate = {
                openSeedTile = null
                allSeedShown = false
                seenSeedIndices = emptySet()
                sealHold.reset()
                initializedForSeal = false
                scope.launch {
                    creating = true
                    createError = null
                    try {
                        // Saved at once, so Back and Create again, or a
                        // relaunch, shows these same words (iOS createWallet).
                        val mnemonic = walletManager.createWalletForOnboarding()
                        step = OnboardingStep.ShowMnemonic(mnemonic)
                    } catch (t: Throwable) {
                        if (t is CancellationException) throw t
                        createError = WalletErrorMessages.createWallet(t)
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

        is OnboardingStep.ShowMnemonic -> {
            val phrase = MnemonicInput.normalize(current.mnemonic)
            val hasFullPhrase = phrase.split(' ').count { it.isNotBlank() } == 12
            OnboardingChassisModel(
                primary = ChassisAction(
                    label = "Continue",
                    onClick = {
                        haptics.perform(WalletHaptic.Selection)
                        sealHold.reset()
                        initializedForSeal = false
                        step = OnboardingStep.SealWallet(current.mnemonic)
                    },
                    enabled = hasFullPhrase && seenSeedIndices.size >= 12 && !finishing,
                    testTag = UiTestTags.SeedSaved,
                ),
                secondary = if (allSeedShown && hasFullPhrase) {
                    ChassisAction(
                        label = "Copy Seed Phrase",
                        onClick = {
                            SeedPhraseClipboard.copy(context, phrase)
                            haptics.perform(WalletHaptic.Success)
                            confirmationToastController?.show("Copied seed phrase")
                        },
                        style = ChassisButtonStyle.Secondary,
                        enabled = !finishing,
                        testTag = UiTestTags.CopySeedPhrase,
                    )
                } else {
                    null
                },
            )
        }

        is OnboardingStep.SealWallet -> if (sealHold.isSealed) {
            OnboardingChassisModel(
                primary = ChassisAction(
                    label = "Open Wallet",
                    onClick = { openCreatedWallet(current.mnemonic) },
                    enabled = !finishing && !initializingWallet,
                    loading = initializingWallet,
                    testTag = UiTestTags.OpenRestoredWallet,
                    holdState = sealHold,
                ),
            )
        } else {
            OnboardingChassisModel(
                primary = ChassisAction(
                    label = "Hold to Seal",
                    onClick = {},
                    testTag = "onboarding-hold-to-seal",
                    holdState = sealHold,
                ),
            )
        }

        OnboardingStep.RestoreMethod -> OnboardingChassisModel(
            primary = ChassisAction(
                label = "Use Seed Phrase",
                onClick = {
                    restoreError = null
                    step = OnboardingStep.RestoreInput
                },
                style = ChassisButtonStyle.Primary,
            ),
        )

        OnboardingStep.RestoreInput -> OnboardingChassisModel(
            primary = ChassisAction(
                label = "Continue",
                onClick = {
                    if (!restoring) {
                        val generation = ++restoreGeneration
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
        )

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
                ),
            )
            else -> OnboardingChassisModel()
        }
    }

    // A scan that could not reach the server can go back to the words, as
    // iOS's restore offers Back beside Try Again. While it runs, or once it
    // has found the wallet, there is no going back.
    val scanFailed = scanState?.failure != null && !scanState.scanning
    val backToWords: () -> Unit = { step = OnboardingStep.RestoreInput }

    val canNavigateBack = step is OnboardingStep.ShowMnemonic ||
        (step is OnboardingStep.SealWallet && !sealHold.isSealed) ||
        step is OnboardingStep.RestoreMethod ||
        step is OnboardingStep.RestoreInput ||
        (step is OnboardingStep.RestoreScan && scanFailed)

    BackHandler(enabled = canNavigateBack) {
        when (val current = step) {
            is OnboardingStep.ShowMnemonic -> if (!finishing) step = OnboardingStep.Welcome
            is OnboardingStep.SealWallet -> if (!sealHold.isSealed) {
                sealHold.stop()
                step = OnboardingStep.ShowMnemonic(current.mnemonic)
            }
            OnboardingStep.RestoreMethod -> step = OnboardingStep.Welcome
            OnboardingStep.RestoreInput -> if (!restoring) {
                focusManager.clearFocus()
                step = OnboardingStep.RestoreMethod
            }
            OnboardingStep.RestoreScan -> if (scanFailed) backToWords()
            else -> Unit
        }
    }

    val accessory: (@Composable () -> Unit)? = if (step is OnboardingStep.ShowMnemonic) {
        {
            Text(
                text = "Anyone with these words can take your bitcoin.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    } else {
        null
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .testTag(UiTestTags.OnboardingRoot)
            .background(MaterialTheme.colorScheme.background),
    ) {
        OnboardingScaffold(
            chassis = chassis,
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
            accessory = accessory,
        ) {
            AnimatedContent(
                targetState = step,
                modifier = Modifier.fillMaxSize(),
                transitionSpec = {
                    if (reducedMotion) {
                        fadeIn(tween(180)).togetherWith(fadeOut(tween(140)))
                    } else {
                        fadeIn(stageEnterSpec).togetherWith(fadeOut(stageExitSpec))
                    }
                },
                label = "onboarding-step",
            ) { current ->
                Box(Modifier.fillMaxSize()) {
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
                            creating = creating,
                        )

                        is OnboardingStep.ShowMnemonic -> {
                            val words = remember(current.mnemonic) {
                                current.mnemonic.trim().split(' ').filter { it.isNotBlank() }
                            }
                            val lifecycle = LocalLifecycleOwner.current.lifecycle
                            DisposableEffect(lifecycle) {
                                val observer = LifecycleEventObserver { _, event ->
                                    if (event == Lifecycle.Event.ON_STOP) {
                                        openSeedTile = null
                                        allSeedShown = false
                                    }
                                }
                                lifecycle.addObserver(observer)
                                onDispose { lifecycle.removeObserver(observer) }
                            }
                            SecureWindowEffect(enabled = true)
                            SealSeedBackupStage(
                                words = words,
                                openIndex = openSeedTile,
                                allShown = allSeedShown,
                                seenIndices = seenSeedIndices,
                                errorText = createError,
                                onBack = { if (!finishing) step = OnboardingStep.Welcome },
                                onTapTile = { index ->
                                    haptics.perform(WalletHaptic.Selection)
                                    allSeedShown = false
                                    if (openSeedTile == index) {
                                        openSeedTile = null
                                    } else {
                                        openSeedTile = index
                                        seenSeedIndices = seenSeedIndices + index
                                    }
                                },
                                onToggleAll = {
                                    if (words.size != 12) return@SealSeedBackupStage
                                    haptics.perform(WalletHaptic.Selection)
                                    allSeedShown = !allSeedShown
                                    openSeedTile = null
                                    if (allSeedShown) {
                                        seenSeedIndices = (0 until 12).toSet()
                                    }
                                },
                            )
                        }

                        is OnboardingStep.SealWallet -> SealPadlockStage(
                            holdState = sealHold,
                            completing = finishing,
                            errorText = createError,
                            onBack = {
                                sealHold.stop()
                                step = OnboardingStep.ShowMnemonic(current.mnemonic)
                            },
                            onGridPositioned = { stageGridRect = it },
                        )

                        OnboardingStep.RestoreMethod -> SealRestoreMethodStage(
                            onBack = { step = OnboardingStep.Welcome },
                        )

                        OnboardingStep.RestoreInput -> {
                            SecureWindowEffect(enabled = true)
                            SealRestoreInputStage(
                                state = seedState,
                                isBatchFill = restoreBatchFill,
                                errorText = restoreError,
                                onBack = {
                                    focusManager.clearFocus()
                                    step = OnboardingStep.RestoreMethod
                                },
                                onSelectSlot = { slot ->
                                    restoreBatchFill = false
                                    haptics.perform(WalletHaptic.Selection)
                                    seedState.entry = seedState.entry.jump(slot)
                                    seedState.notice = null
                                },
                                onOutcome = { outcome ->
                                    if (outcome is CommitOutcome.TooManyWords) {
                                        restoreBatchFill = false
                                        seedState.notice = SeedEntryNotice(
                                            SeedEntryCopy.pasteTooManyWords(outcome.count),
                                            NoticeSeverity.Caution,
                                        )
                                        return@SealRestoreInputStage
                                    }
                                    if (outcome == CommitOutcome.Advanced || outcome == CommitOutcome.Completed) {
                                        restoreBatchFill = false
                                    }
                                    if (outcome != CommitOutcome.Ignored) {
                                        seedState.notice = null
                                        restoreError = null
                                    }
                                    if (outcome == CommitOutcome.Completed || (outcome == CommitOutcome.Advanced && seedState.isComplete)) {
                                        scope.launch {
                                            runSeedChecksum(seedState) {
                                                walletManager.validateMnemonic(it)
                                            }
                                        }
                                    }
                                },
                                onPaste = {
                                    restoreBatchFill = true
                                    scope.launch {
                                        pasteSeedPhrase(seedState, seedClipboard.getText()?.text) {
                                            walletManager.validateMnemonic(it)
                                        }
                                    }
                                },
                            )
                        }

                        OnboardingStep.RestoreScan -> SealRestoreScanStage(
                            scanning = scanState?.scanning == true,
                            found = scanState?.found == true,
                            failureMessage = scanState?.failure ?: walletState.errorMessage,
                            balance = walletState.balance + (scanState?.vaultBalance ?: 0L),
                            useBitcoinSymbol = settings.useBitcoinSymbol,
                            completing = openingWallet,
                            onGridPositioned = { stageGridRect = it },
                            onBack = backToWords.takeIf { scanFailed },
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 1. Welcome
// ---------------------------------------------------------------------------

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
    ),
    secondary = ChassisAction(
        label = "Restore Wallet",
        onClick = onRestore,
        style = ChassisButtonStyle.Secondary,
        enabled = !creating && !retryingStartup,
    ),
)

@Composable
internal fun WelcomeStageContent(
    startupFailure: WalletStartupFailure?,
    retryingStartup: Boolean,
    errorText: String?,
    onRetryStartup: () -> Unit,
    modifier: Modifier = Modifier,
    creating: Boolean = false,
) {
    val appeared = rememberAppeared()
    Column(
        modifier = modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(OnboardingMetrics.BarTopInset + OnboardingMetrics.BarHeight))
        Spacer(Modifier.weight(1f))

        SealCellGrid(
            mode = if (creating) SealGridMode.Flicker(SealCellPattern.FULL_COUNT) else SealGridMode.WelcomeF,
            modifier = Modifier.sealRise(appeared, index = 0),
        )

        Spacer(Modifier.height(18.dp))

        WelcomeHeader(
            modifier = Modifier.sealRise(appeared, index = 1),
        )

        Spacer(Modifier.weight(1f))

        if (startupFailure != null) {
            WalletStartupFailureNotice(
                failure = startupFailure,
                retrying = retryingStartup,
                onRetry = onRetryStartup,
                retryTestTag = UiTestTags.RetryWalletStartup,
                modifier = Modifier.padding(horizontal = CtaPadding),
            )
            Spacer(Modifier.height(FeltTheme.spacing.snug))
        }
        if (errorText != null) {
            InlineNotice(
                text = errorText,
                severity = NoticeSeverity.Error,
                modifier = Modifier.padding(horizontal = CtaPadding),
            )
            Spacer(Modifier.height(FeltTheme.spacing.snug))
        }
    }
}

@Composable
private fun WelcomeHeader(
    modifier: Modifier = Modifier,
) {
    val titleStyle = onboardingTitleStyle()
    val titleColor = MaterialTheme.colorScheme.onSurface
    val starColor = MaterialTheme.colorScheme.error
    val strokeWidthPx = with(LocalDensity.current) { 1.8.dp.toPx() }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = HeaderPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(FeltTheme.spacing.snug),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {
                    heading()
                    contentDescription = "An experimental bitcoin wallet"
                },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "An",
                    style = titleStyle,
                    color = titleColor,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
                Row(
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    Text(
                        text = "experimental",
                        style = titleStyle,
                        color = titleColor,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .drawWithCache {
                                val w = size.width
                                val h = size.height
                                val path = Path().apply {
                                    moveTo(0.28f * w, 0.08f * h)
                                    cubicTo(
                                        0.09f * w, 0.06f * h,
                                        0.01f * w, 0.28f * h,
                                        0.015f * w, 0.54f * h,
                                    )
                                    cubicTo(
                                        0.02f * w, 0.84f * h,
                                        0.24f * w, 0.99f * h,
                                        0.52f * w, 0.97f * h,
                                    )
                                    cubicTo(
                                        0.80f * w, 0.95f * h,
                                        0.99f * w, 0.78f * h,
                                        0.985f * w, 0.48f * h,
                                    )
                                    cubicTo(
                                        0.98f * w, 0.18f * h,
                                        0.76f * w, 0.02f * h,
                                        0.46f * w, 0.04f * h,
                                    )
                                    cubicTo(
                                        0.34f * w, 0.05f * h,
                                        0.23f * w, 0.09f * h,
                                        0.16f * w, 0.16f * h,
                                    )
                                }
                                val stroke = Stroke(
                                    width = strokeWidthPx,
                                    cap = StrokeCap.Round,
                                    join = StrokeJoin.Round,
                                )
                                onDrawBehind {
                                    drawPath(
                                        path = path,
                                        color = titleColor,
                                        style = stroke,
                                    )
                                }
                            }
                            .padding(horizontal = 13.dp, vertical = 4.dp),
                    )
                    Icon(
                        imageVector = Icons.Filled.Star,
                        contentDescription = null,
                        tint = starColor,
                        modifier = Modifier
                            .padding(top = 1.dp)
                            .size(15.dp),
                    )
                }
            }

            Text(
                text = "bitcoin wallet",
                style = titleStyle,
                color = titleColor,
                textAlign = TextAlign.Center,
            )
        }

        Text(
            text = "felt is a self custodial bitcoin wallet for nerds.",
            style = MaterialTheme.typography.bodyLarge.atSize(16.sp, leading = 1.194f),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

// ---------------------------------------------------------------------------
// 2. Seal Seed Backup (12 Tap-to-Reveal Tiles)
// ---------------------------------------------------------------------------

@Composable
private fun SealSeedBackupStage(
    words: List<String>,
    openIndex: Int?,
    allShown: Boolean,
    seenIndices: Set<Int>,
    errorText: String?,
    onBack: () -> Unit,
    onTapTile: (Int) -> Unit,
    onToggleAll: () -> Unit,
) {
    val appeared = rememberAppeared()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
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

        Spacer(Modifier.height(16.dp))

        SealSeedTilesGrid(
            words = words,
            openIndex = openIndex,
            allShown = allShown,
            seenIndices = seenIndices,
            onTap = onTapTile,
            modifier = Modifier
                .sealRise(appeared, index = 0)
                .padding(horizontal = HeaderPadding),
        )

        Spacer(Modifier.height(16.dp))

        SealSeenCounter(
            seenCount = seenIndices.size,
            modifier = Modifier.sealRise(appeared, index = 1),
        )

        Spacer(Modifier.height(4.dp))

        GhostButton(
            context = TextButtonContext.Compact,
            text = if (allShown) "Hide all" else "Show all",
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            onClick = onToggleAll,
            animatedLabel = true,
            modifier = Modifier
                .sealRise(appeared, index = 1)
                .testTag("onboarding-seed-toggle-all"),
        )

        Spacer(Modifier.height(12.dp))

        OnboardingStepHeader(
            title = "Your seed phrase",
            subhead = if (seenIndices.size == 12) {
                "All 12 seen. Keep them somewhere safe and offline."
            } else {
                "Tap each word and write it down, in order."
            },
            modifier = Modifier.sealRise(appeared, index = 2),
        )

        if (errorText != null) {
            Spacer(Modifier.height(12.dp))
            InlineNotice(
                text = errorText,
                severity = NoticeSeverity.Error,
                modifier = Modifier.padding(horizontal = CtaPadding),
            )
        }
        Spacer(Modifier.height(16.dp))
    }
}

// ---------------------------------------------------------------------------
// 3. Seal Padlock (Hold to Seal)
// ---------------------------------------------------------------------------

@Composable
private fun SealPadlockStage(
    holdState: SealHoldState,
    completing: Boolean,
    errorText: String?,
    onBack: () -> Unit,
    onGridPositioned: (Rect) -> Unit,
) {
    val appeared = rememberAppeared()
    val showBack = !holdState.isSealed && !completing

    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(OnboardingMetrics.BarTopInset + OnboardingMetrics.BarHeight),
        ) {
            if (showBack) {
                OnboardingBackButton(
                    onBack = onBack,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(
                            start = OnboardingMetrics.BarStartInset,
                            top = OnboardingMetrics.BarTopInset,
                        ),
                )
            }
        }

        Spacer(Modifier.weight(1f))

        SealCellGrid(
            mode = SealGridMode.SealPadlock,
            interactive = !completing,
            holdState = holdState,
            modifier = Modifier
                .sealRise(appeared, index = 0)
                .alpha(if (completing) 0f else 1f)
                .onGloballyPositioned { coords ->
                    val rect = coords.boundsInRoot()
                    if (rect.width > 0f) onGridPositioned(rect)
                },
        )

        Spacer(Modifier.height(18.dp))

        AnimatedContent(
            targetState = holdState.isSealed,
            transitionSpec = {
                fadeIn(tween(180, easing = SealEaseOut)) togetherWith
                    fadeOut(tween(120, easing = SealEaseOut))
            },
            label = "seal-text-swap",
            modifier = Modifier
                .sealRise(appeared, index = 1)
                .heightIn(min = 104.dp)
                .alpha(if (completing) 0f else 1f),
        ) { sealed ->
            OnboardingStepHeader(
                title = if (sealed) "Your wallet is ready" else "Seal your wallet",
                subhead = if (sealed) {
                    "Your 12 words restore it on any phone."
                } else {
                    "When your 12 words are written down, hold the padlock."
                },
            )
        }

        Spacer(Modifier.weight(1f))

        if (errorText != null) {
            InlineNotice(
                text = errorText,
                severity = NoticeSeverity.Error,
                modifier = Modifier.padding(horizontal = CtaPadding),
            )
            Spacer(Modifier.height(FeltTheme.spacing.snug))
        }
    }
}

// ---------------------------------------------------------------------------
// 4. Restore Method
// ---------------------------------------------------------------------------

@Composable
private fun SealRestoreMethodStage(onBack: () -> Unit) {
    val appeared = rememberAppeared()
    Column(
        modifier = Modifier.fillMaxSize(),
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

        Spacer(Modifier.weight(1f))

        SealCellGrid(
            mode = SealGridMode.OpenPadlock(animatedEntrance = true),
            modifier = Modifier.sealRise(appeared, index = 0),
        )

        Spacer(Modifier.height(18.dp))

        OnboardingStepHeader(
            title = "Restore wallet",
            subhead = "Use your 12 words to bring your wallet back.",
            modifier = Modifier.sealRise(appeared, index = 1),
        )

        Spacer(Modifier.weight(1f))
    }
}

// ---------------------------------------------------------------------------
// 5. Restore Input (12 Live Tiles + Compact Entry Bar)
// ---------------------------------------------------------------------------

@Composable
private fun SealRestoreInputStage(
    state: com.swedishfrenchpress.felt.ui.restore.SeedPhraseEntryState,
    isBatchFill: Boolean,
    errorText: String?,
    onBack: () -> Unit,
    onSelectSlot: (Int) -> Unit,
    onOutcome: (CommitOutcome) -> Unit,
    onPaste: () -> Unit,
) {
    val appeared = rememberAppeared()
    val scrollState = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState),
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

        Spacer(Modifier.height(12.dp))

        SealRestoreTilesGrid(
            words = state.entry.words,
            activeIndex = state.entry.index,
            isComplete = state.isComplete && !state.isReviewing,
            isBatchFill = isBatchFill,
            onSelectSlot = onSelectSlot,
            modifier = Modifier
                .sealRise(appeared, index = 0)
                .padding(horizontal = HeaderPadding),
            isReviewing = state.isReviewing,
        )

        Spacer(Modifier.height(16.dp))

        OnboardingStepHeader(
            title = "Enter your 12 words",
            subhead = "One at a time, or paste them.",
            modifier = Modifier.sealRise(appeared, index = 1),
        )

        Spacer(Modifier.height(16.dp))

        SealSeedEntryBar(
            state = state,
            onOutcome = onOutcome,
            onPaste = onPaste,
            modifier = Modifier
                .sealRise(appeared, index = 2)
                .padding(horizontal = HeaderPadding),
        )

        if (errorText != null) {
            Spacer(Modifier.height(12.dp))
            InlineNotice(
                text = errorText,
                severity = NoticeSeverity.Error,
                modifier = Modifier.padding(horizontal = CtaPadding),
            )
        }

        Spacer(Modifier.height(ScrollFadeBand))
    }
}

// ---------------------------------------------------------------------------
// 6. Restore Scan (Flicker -> Green Check Bloom + Amount)
// ---------------------------------------------------------------------------

@Composable
private fun SealRestoreScanStage(
    scanning: Boolean,
    found: Boolean,
    failureMessage: String?,
    balance: Long,
    useBitcoinSymbol: Boolean,
    completing: Boolean,
    onGridPositioned: (Rect) -> Unit,
    /** Back to the words, offered once the scan has failed. */
    onBack: (() -> Unit)? = null,
) {
    val appeared = rememberAppeared()
    val reducedMotion = rememberReducedMotion()
    val gridMode = when {
        found -> SealGridMode.FoundCheck(animated = true)
        failureMessage != null && !scanning -> SealGridMode.OpenPadlock(animatedEntrance = false)
        else -> SealGridMode.Flicker(SealCellPattern.VAULT_COUNT)
    }
    val scanPhase = when {
        found -> "found"
        failureMessage != null && !scanning -> "error"
        else -> "scanning"
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // The bar's room is always kept, so Back coming in moves nothing.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(OnboardingMetrics.BarTopInset + OnboardingMetrics.BarHeight),
        ) {
            androidx.compose.animation.AnimatedVisibility(
                visible = onBack != null,
                enter = fadeIn(tween(180, easing = SealEaseOut)),
                exit = fadeOut(tween(120, easing = SealEaseOut)),
                modifier = Modifier.padding(
                    start = OnboardingMetrics.BarStartInset,
                    top = OnboardingMetrics.BarTopInset,
                ),
            ) {
                OnboardingBackButton(onBack = { onBack?.invoke() })
            }
        }
        Spacer(Modifier.weight(1f))

        SealCellGrid(
            mode = gridMode,
            interactive = !completing,
            modifier = Modifier
                .sealRise(appeared, index = 0)
                .alpha(if (completing) 0f else 1f)
                .onGloballyPositioned { coords ->
                    val rect = coords.boundsInRoot()
                    if (rect.width > 0f) onGridPositioned(rect)
                },
        )

        Spacer(Modifier.height(18.dp))

        AnimatedContent(
            targetState = scanPhase,
            transitionSpec = {
                val enterDelay = if (targetState == "found" && !reducedMotion) 120 else 0
                fadeIn(tween(180, delayMillis = enterDelay, easing = SealEaseOut)) togetherWith
                    fadeOut(tween(120, easing = SealEaseOut))
            },
            label = "restore-scan-status",
            modifier = Modifier
                .fillMaxWidth()
                .sealRise(appeared, index = 1)
                .alpha(if (completing) 0f else 1f),
        ) { phase ->
            val formatter = remember { AmountFormatter() }
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                OnboardingStepHeader(
                    title = when (phase) {
                        "found" -> "Wallet restored"
                        "error" -> "Couldn't reach the server"
                        else -> RestoreScanCopy.Title
                    },
                    subhead = when (phase) {
                        "found" -> if (balance > 0L) "Your bitcoin is back." else "No bitcoin found for this seed phrase."
                        "error" -> null
                        else -> RestoreScanCopy.Subhead
                    },
                    modifier = Modifier.heightIn(min = 96.dp),
                )

                Spacer(Modifier.height(14.dp))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    when (phase) {
                        "found" -> AmountHero(
                            parts = formatter.satsParts(balance, useBitcoinSymbol),
                            scale = AmountScale.Confirm,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = CtaPadding),
                        )
                        "error" -> InlineNotice(
                            text = failureMessage.orEmpty(),
                            severity = NoticeSeverity.Error,
                            modifier = Modifier.padding(horizontal = CtaPadding),
                        )
                        else -> Spacer(Modifier.height(56.dp))
                    }
                }
            }
        }

        Spacer(Modifier.weight(1f))
    }
}

// ---------------------------------------------------------------------------
// Legacy compatibility helpers kept for existing Compose/screenshot tests
// ---------------------------------------------------------------------------

@Composable
internal fun SeedWarningNotice(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = FeltTheme.spacing.micro),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FeltTheme.spacing.snug),
    ) {
        val orange = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) Color(0xFFFF9F0A) else Color(0xFFFF9500)
        Icon(
            imageVector = Icons.Filled.Warning,
            contentDescription = null,
            tint = orange,
            modifier = Modifier.size(AckIconSize),
        )
        Text(
            text = "Never share these words with anyone.",
            style = MaterialTheme.typography.bodyMedium,
            color = orange,
        )
    }
}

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
            .padding(horizontal = FeltTheme.spacing.micro),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FeltTheme.spacing.snug),
    ) {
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

@Composable
internal fun ShowMnemonicStageContent(
    mnemonic: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    errorText: String? = null,
) {
    val words = remember(mnemonic) { mnemonic.trim().split(' ').filter { it.isNotBlank() } }
    var openTile by remember { mutableStateOf<Int?>(null) }
    var allShown by remember { mutableStateOf(false) }
    var seen by remember { mutableStateOf<Set<Int>>(emptySet()) }
    SecureWindowEffect(enabled = openTile != null || allShown)
    Box(modifier) {
        SealSeedBackupStage(
            words = words,
            openIndex = openTile,
            allShown = allShown,
            seenIndices = seen,
            errorText = errorText,
            onBack = onBack,
            onTapTile = { index ->
                allShown = false
                if (openTile == index) openTile = null else {
                    openTile = index
                    seen = seen + index
                }
            },
            onToggleAll = {
                allShown = !allShown
                openTile = null
                if (allShown) seen = (0 until 12).toSet()
            },
        )
    }
}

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
                verticalArrangement = Arrangement.spacedBy(FeltTheme.spacing.micro),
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

@Composable
private fun SeedGrid(words: List<String>, revealed: Boolean) {
    val reducedMotion = rememberReducedMotion()
    val canBlur = !LocalInspectionMode.current &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        !reducedMotion
    val blurRadiusState = animateDpAsState(
        targetValue = if (!revealed && canBlur) SeedBlurRadius else 0.dp,
        animationSpec = quietSpec(),
        label = "seed-reveal-blur",
    )
    val fade = if (!revealed && !canBlur) SeedUnblurredAlpha else 1f
    val indexStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FeltTheme.fonts.mono).withSlashedZero()
    val wordStyle = MaterialTheme.typography.bodyMedium.copy(
        fontFamily = FeltTheme.fonts.mono,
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
        val cellWidth = indexWidth + FeltTheme.spacing.micro + wordWidth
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
                            horizontalArrangement = Arrangement.spacedBy(FeltTheme.spacing.micro),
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
