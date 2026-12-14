package com.swedishfrenchpress.felt.ui.update

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.WavyProgressIndicatorDefaults
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.swedishfrenchpress.felt.Core.Update.AppUpdateManifest
import com.swedishfrenchpress.felt.Core.Update.AppUpdatePhase
import com.swedishfrenchpress.felt.Core.Update.AppUpdateState
import com.swedishfrenchpress.felt.Core.WalletHaptic
import com.swedishfrenchpress.felt.Core.rememberWalletHaptics
import com.swedishfrenchpress.felt.ui.components.FeltModalBottomSheet
import com.swedishfrenchpress.felt.ui.components.GhostButton
import com.swedishfrenchpress.felt.ui.components.PrimaryButton
import com.swedishfrenchpress.felt.ui.components.SecondaryButton
import com.swedishfrenchpress.felt.ui.components.TextButtonContext
import com.swedishfrenchpress.felt.ui.components.rememberSheetDismissAction
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import com.swedishfrenchpress.felt.ui.theme.FeltMotion
import com.swedishfrenchpress.felt.ui.theme.FeltTheme
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import com.swedishfrenchpress.felt.ui.theme.withMonoDigits
import java.util.Locale

private const val PHASE_FADE_OUT_MS = 90
private const val PHASE_FADE_IN_MS = 200

/**
 * Native bottom sheet for in-app APK updates: release details, download
 * progress, verification, unknown-sources permission handoff, and retry.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppUpdateSheet(
    state: AppUpdateState,
    currentVersionName: String,
    onStartUpdate: () -> Unit,
    onAbortDownloadJob: () -> Unit,
    onCancelDownload: () -> Unit,
    onOpenPermissionSettings: () -> Unit,
    onResumeCheckPermission: () -> Unit,
    onLaunchInstall: () -> Unit,
    onDismiss: () -> Unit,
    onBackdropVisibilityChanged: (Boolean) -> Unit = {},
) {
    // When the user returns from Android's "Install unknown apps" screen,
    // immediately continue into the package installer if permission was granted.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, state.phase is AppUpdatePhase.PermissionRequired) {
        if (state.phase !is AppUpdatePhase.PermissionRequired) {
            return@DisposableEffect onDispose {}
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                onResumeCheckPermission()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val dismissAction = rememberSheetDismissAction(sheetState)
    val dismissLocked = state.isBusy || dismissAction.isDismissing
    val uriHandler = LocalUriHandler.current
    val haptics = rememberWalletHaptics()

    FeltModalBottomSheet(
        onDismissRequest = {
            if (!dismissLocked) onDismiss()
        },
        sheetState = sheetState,
        sheetGesturesEnabled = !dismissLocked,
        properties = ModalBottomSheetProperties(
            shouldDismissOnBackPress = !dismissLocked,
        ),
        onBackdropVisibilityChanged = onBackdropVisibilityChanged,
    ) {
        AppUpdateSheetContent(
            phase = state.phase,
            availableUpdate = state.availableUpdate,
            currentVersionName = currentVersionName,
            actionsEnabled = !dismissAction.isDismissing,
            onStartUpdate = onStartUpdate,
            onOpenReleaseNotes = { url ->
                haptics.perform(WalletHaptic.Selection)
                runCatching { uriHandler.openUri(url) }
            },
            onCancelDownload = {
                // Stop the socket immediately so install can never race the
                // hide animation, then let the sheet slide out cleanly.
                onAbortDownloadJob()
                dismissAction { onCancelDownload() }
            },
            onOpenPermissionSettings = onOpenPermissionSettings,
            onLaunchInstall = onLaunchInstall,
            onDismiss = { dismissAction { onDismiss() } },
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun AppUpdateSheetContent(
    phase: AppUpdatePhase,
    availableUpdate: AppUpdateManifest?,
    currentVersionName: String,
    actionsEnabled: Boolean = true,
    onStartUpdate: () -> Unit,
    onOpenReleaseNotes: (String) -> Unit = {},
    onCancelDownload: () -> Unit,
    onOpenPermissionSettings: () -> Unit,
    onLaunchInstall: () -> Unit,
    onDismiss: () -> Unit,
) {
    val reducedMotion = rememberReducedMotion()
    val spatialSizeSpec = MaterialTheme.motionScheme.defaultSpatialSpec<IntSize>()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(UiTestTags.AppUpdateSheet)
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = FeltTheme.spacing.comfortable)
            .padding(bottom = FeltTheme.spacing.section),
    ) {
        AnimatedContent(
            targetState = phase,
            contentKey = { updatePhaseKey(it) },
            transitionSpec = {
                val enter = fadeIn(
                    tween(
                        durationMillis = PHASE_FADE_IN_MS,
                        delayMillis = PHASE_FADE_OUT_MS,
                        easing = FeltMotion.StrongEaseOut,
                    ),
                )
                val exit = fadeOut(
                    tween(
                        durationMillis = PHASE_FADE_OUT_MS,
                        easing = LinearOutSlowInEasing,
                    ),
                )
                (enter togetherWith exit).using(
                    SizeTransform(clip = false) { _, _ ->
                        if (reducedMotion) snap() else spatialSizeSpec
                    },
                )
            },
            label = "app-update-phase",
        ) { currentPhase ->
            when (currentPhase) {
                is AppUpdatePhase.Downloading -> {
                    DownloadingBody(
                        phase = currentPhase,
                        enabled = actionsEnabled,
                        onCancel = onCancelDownload,
                    )
                }
                is AppUpdatePhase.Verifying -> {
                    VerifyingBody(versionName = currentPhase.update.versionName)
                }
                is AppUpdatePhase.PermissionRequired -> {
                    PermissionRequiredBody(
                        enabled = actionsEnabled,
                        onOpenSettings = onOpenPermissionSettings,
                        onCancel = onDismiss,
                    )
                }
                is AppUpdatePhase.ReadyToInstall -> {
                    ReadyToInstallBody(
                        versionName = currentPhase.update.versionName,
                        enabled = actionsEnabled,
                        onInstall = onLaunchInstall,
                        onDismiss = onDismiss,
                    )
                }
                is AppUpdatePhase.Failed -> {
                    FailedBody(
                        message = currentPhase.message,
                        canRetry = currentPhase.update != null || availableUpdate != null,
                        enabled = actionsEnabled,
                        onRetry = onStartUpdate,
                        onDismiss = onDismiss,
                    )
                }
                else -> {
                    val update = (currentPhase as? AppUpdatePhase.UpdateAvailable)?.update ?: availableUpdate
                    if (update != null) {
                        AvailableBody(
                            update = update,
                            currentVersionName = currentVersionName,
                            enabled = actionsEnabled,
                            onUpdate = onStartUpdate,
                            onOpenReleaseNotes = onOpenReleaseNotes,
                            onLater = onDismiss,
                        )
                    }
                }
            }
        }
    }
}

private fun updatePhaseKey(phase: AppUpdatePhase): String = when (phase) {
    is AppUpdatePhase.Downloading -> "downloading"
    is AppUpdatePhase.Verifying -> "verifying"
    is AppUpdatePhase.PermissionRequired -> "permission"
    is AppUpdatePhase.ReadyToInstall -> "ready"
    is AppUpdatePhase.Failed -> "failed"
    else -> "available"
}

@Composable
private fun AvailableBody(
    update: AppUpdateManifest,
    currentVersionName: String,
    enabled: Boolean,
    onUpdate: () -> Unit,
    onOpenReleaseNotes: (String) -> Unit,
    onLater: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(FeltTheme.spacing.section),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(FeltTheme.spacing.snug),
        ) {
            Text(
                text = "Update available",
                style = FeltTheme.type.sheetTitle,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { heading() },
            )
            Text(
                text = versionSummary(
                    currentVersionName = currentVersionName,
                    newVersionName = update.versionName,
                    apkSizeBytes = update.apkSizeBytes,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            update.releaseNotes?.let { notes ->
                Text(
                    text = notes,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = FeltTheme.spacing.tight),
                )
            }
            update.resolvedReleaseUrl?.let { releaseUrl ->
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    GhostButton(
                        text = "Release notes",
                        onClick = { onOpenReleaseNotes(releaseUrl) },
                        context = TextButtonContext.Compact,
                        enabled = enabled,
                        trailingIcon = Icons.AutoMirrored.Outlined.OpenInNew,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        SheetButtonPair(
            primaryLabel = "Update",
            onPrimary = onUpdate,
            secondaryLabel = "Later",
            onSecondary = onLater,
            enabled = enabled,
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DownloadingBody(
    phase: AppUpdatePhase.Downloading,
    enabled: Boolean,
    onCancel: () -> Unit,
) {
    val reducedMotion = rememberReducedMotion()
    val rawFraction = phase.fraction
    val smoothedFraction by animateFloatAsState(
        targetValue = rawFraction ?: 0f,
        animationSpec = if (reducedMotion) {
            snap()
        } else {
            spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow,
            )
        },
        label = "update-download-progress",
    )

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(FeltTheme.spacing.section),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(FeltTheme.spacing.default),
        ) {
            Text(
                text = "Downloading felt ${phase.update.versionName}",
                style = FeltTheme.type.sheetTitle,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { heading() },
            )
            if (rawFraction != null) {
                LinearWavyProgressIndicator(
                    progress = { smoothedFraction },
                    modifier = Modifier.fillMaxWidth(),
                    amplitude = { progress ->
                        if (reducedMotion) 0f else WavyProgressIndicatorDefaults.indicatorAmplitude(progress)
                    },
                    waveSpeed = if (reducedMotion) {
                        0.dp
                    } else {
                        WavyProgressIndicatorDefaults.LinearDeterminateWavelength
                    },
                )
            } else {
                LinearWavyProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    amplitude = if (reducedMotion) 0f else 1f,
                    waveSpeed = if (reducedMotion) {
                        0.dp
                    } else {
                        WavyProgressIndicatorDefaults.LinearIndeterminateWavelength
                    },
                )
            }
            Text(
                text = formatDownloadProgress(phase.downloadedBytes, phase.totalBytes),
                style = MaterialTheme.typography.bodySmall.withMonoDigits(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        SecondaryButton(text = "Cancel", onClick = onCancel, enabled = enabled)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun VerifyingBody(versionName: String?) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = FeltTheme.spacing.default),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(FeltTheme.spacing.comfortable),
    ) {
        Text(
            text = if (versionName != null) "Verifying felt $versionName" else "Verifying update",
            style = FeltTheme.type.sheetTitle,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .semantics { heading() },
        )
        Box(contentAlignment = Alignment.Center) {
            LoadingIndicator(modifier = Modifier.size(36.dp))
        }
        Text(
            text = "Checking file integrity and signature.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

@Composable
private fun PermissionRequiredBody(
    enabled: Boolean,
    onOpenSettings: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(FeltTheme.spacing.section),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(FeltTheme.spacing.snug),
        ) {
            Text(
                text = "Allow app installs",
                style = FeltTheme.type.sheetTitle,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { heading() },
            )
            Text(
                text = "Allow felt to install updates in Android settings, then return here to continue.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        SheetButtonPair(
            primaryLabel = "Open settings",
            onPrimary = onOpenSettings,
            secondaryLabel = "Cancel",
            onSecondary = onCancel,
            enabled = enabled,
        )
    }
}

@Composable
private fun ReadyToInstallBody(
    versionName: String?,
    enabled: Boolean,
    onInstall: () -> Unit,
    onDismiss: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(FeltTheme.spacing.section),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(FeltTheme.spacing.snug),
        ) {
            Text(
                text = "Ready to install",
                style = FeltTheme.type.sheetTitle,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { heading() },
            )
            Text(
                text = if (versionName != null) {
                    "felt $versionName is verified and ready to install."
                } else {
                    "The update is verified and ready to install."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        SheetButtonPair(
            primaryLabel = "Install",
            onPrimary = onInstall,
            secondaryLabel = "Later",
            onSecondary = onDismiss,
            enabled = enabled,
        )
    }
}

@Composable
private fun FailedBody(
    message: String,
    canRetry: Boolean,
    enabled: Boolean,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(message) {
        haptics.performHapticFeedback(HapticFeedbackType.Reject)
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(FeltTheme.spacing.section),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(FeltTheme.spacing.snug),
        ) {
            Text(
                text = "Update failed",
                style = FeltTheme.type.sheetTitle,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { heading() },
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        if (canRetry) {
            SheetButtonPair(
                primaryLabel = "Try again",
                onPrimary = onRetry,
                secondaryLabel = "Cancel",
                onSecondary = onDismiss,
                enabled = enabled,
            )
        } else {
            SecondaryButton(text = "Close", onClick = onDismiss, enabled = enabled)
        }
    }
}

@Composable
private fun SheetButtonPair(
    primaryLabel: String,
    onPrimary: () -> Unit,
    secondaryLabel: String,
    onSecondary: () -> Unit,
    enabled: Boolean = true,
) {
    val fontScale = LocalDensity.current.fontScale
    val primaryColors = ButtonDefaults.buttonColors()
    BoxWithConstraints {
        if (maxWidth < 320.dp || fontScale >= 1.3f) {
            Column(verticalArrangement = Arrangement.spacedBy(FeltTheme.spacing.snug)) {
                PrimaryButton(primaryLabel, onPrimary, enabled = enabled, colors = primaryColors)
                SecondaryButton(secondaryLabel, onSecondary, enabled = enabled)
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(FeltTheme.spacing.snug)) {
                SecondaryButton(secondaryLabel, onSecondary, Modifier.weight(1f), enabled = enabled)
                PrimaryButton(primaryLabel, onPrimary, Modifier.weight(1f), enabled = enabled, colors = primaryColors)
            }
        }
    }
}

internal fun versionSummary(
    currentVersionName: String,
    newVersionName: String,
    apkSizeBytes: Long?,
): String {
    val base = "Version $newVersionName (installed $currentVersionName)"
    val size = apkSizeBytes?.takeIf { it > 0L }?.let(::formatMegabytes)
    return if (size != null) "$base, $size" else base
}

internal fun formatDownloadProgress(downloadedBytes: Long, totalBytes: Long?): String {
    val downloaded = formatMegabytes(downloadedBytes)
    if (totalBytes == null || totalBytes <= 0L) return "$downloaded downloaded"
    val total = formatMegabytes(totalBytes)
    val percent = ((downloadedBytes * 100L) / totalBytes).coerceIn(0L, 100L)
    return "$downloaded of $total ($percent%)"
}

private fun formatMegabytes(bytes: Long): String {
    val mb = bytes.toDouble() / (1024.0 * 1024.0)
    return String.format(Locale.US, "%.1f MB", mb)
}
