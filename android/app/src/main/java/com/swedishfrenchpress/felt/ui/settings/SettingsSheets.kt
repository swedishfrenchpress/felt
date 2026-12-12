package com.swedishfrenchpress.felt.ui.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.swedishfrenchpress.felt.Core.AppIconChoice
import com.swedishfrenchpress.felt.Core.AppIconSwitcher
import com.swedishfrenchpress.felt.Core.AppLockManager
import com.swedishfrenchpress.felt.Core.AppTheme
import com.swedishfrenchpress.felt.Core.Notifications.PaymentNotifier
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.WalletHaptic
import com.swedishfrenchpress.felt.Core.rememberWalletHaptics
import com.swedishfrenchpress.felt.ui.components.CashuModalBottomSheet
import com.swedishfrenchpress.felt.ui.components.FlowSheetTitle
import com.swedishfrenchpress.felt.ui.components.GhostButton
import com.swedishfrenchpress.felt.ui.components.InlineNotice
import com.swedishfrenchpress.felt.ui.components.NoticeSeverity
import com.swedishfrenchpress.felt.ui.components.TextButtonContext
import com.swedishfrenchpress.felt.ui.components.ToggleRow
import com.swedishfrenchpress.felt.ui.security.findFragmentActivity
import com.swedishfrenchpress.felt.ui.theme.CashuMotion
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import kotlinx.coroutines.launch

// The bottom sheets Settings opens from a row marked with three dots (iOS
// SettingsSheets.swift). Each is built like felt's other sheets: the grabber,
// a centred title, a swipe down or back to close, and no close or Done
// button. A switch saves when it is flipped, and a choice applies when it is
// tapped, with the sheet left open so the change can be seen.

/**
 * The grabber, a centred title and the content. When a row comes or goes
 * ([SheetReveal]) it opens or closes in place, so the rows below it and the
 * sheet's edge move with it instead of jumping. Reduce Motion snaps the
 * height and keeps the fade.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsSheet(
    title: String,
    tag: String,
    onDismiss: () -> Unit,
    onBackdropVisibilityChanged: (Boolean) -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    CashuModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        onBackdropVisibilityChanged = onBackdropVisibilityChanged,
    ) {
        Column(
            modifier = Modifier
                .testTag(tag)
                .navigationBarsPadding(),
        ) {
            FlowSheetTitle(title = title)
            content()
            Spacer(Modifier.height(CashuTheme.spacing.section))
        }
    }
}

/**
 * A row that comes and goes with a switch or a system answer. It opens in
 * place, pushing the rows below and the sheet's edge down with it inside a
 * clipped slot so it never paints over sibling rows; going, it fades quickly
 * and closes. Reduce Motion snaps removal and keeps only a fade on arrival.
 */
@Composable
private fun ColumnScope.SheetReveal(visible: Boolean, content: @Composable () -> Unit) {
    val reduceMotion = rememberReducedMotion()
    // No bounce: the row settles on the same critically damped curve as iOS `FeltMotion.reflow`.
    val reflowSize = CashuMotion.reflow<IntSize>()
    val rowIn = tween<Float>(durationMillis = 200, easing = CashuMotion.StrongEaseOut)
    val rowOut = tween<Float>(durationMillis = 120, easing = CashuMotion.StrongEaseOut)
    AnimatedVisibility(
        visible = visible,
        enter = if (reduceMotion) {
            fadeIn(CashuMotion.reducedFade())
        } else {
            fadeIn(rowIn) + expandVertically(reflowSize, expandFrom = Alignment.Top, clip = true)
        },
        exit = if (reduceMotion) {
            ExitTransition.None
        } else {
            fadeOut(rowOut) + shrinkVertically(reflowSize, shrinkTowards = Alignment.Top, clip = true)
        },
    ) {
        Column { content() }
    }
}

@Composable
private fun SheetNote(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(horizontal = CashuTheme.spacing.loose),
    )
}

// MARK: App Icon

@Composable
internal fun AppIconSheet(
    settingsManager: SettingsManager,
    onDismiss: () -> Unit,
    onBackdropVisibilityChanged: (Boolean) -> Unit = {},
) {
    val settings by settingsManager.state.collectAsState()
    val context = LocalContext.current
    val haptics = rememberWalletHaptics()
    SettingsSheet(
        title = "App Icon",
        tag = "app-icon-sheet",
        onDismiss = onDismiss,
        onBackdropVisibilityChanged = onBackdropVisibilityChanged,
    ) {
        Column(
            modifier = Modifier
                .selectableGroup()
                .padding(horizontal = CashuTheme.spacing.loose, vertical = CashuTheme.spacing.snug),
            verticalArrangement = Arrangement.spacedBy(CashuTheme.spacing.loose),
        ) {
            AppIconChoice.entries.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(CashuTheme.spacing.comfortable)) {
                    row.forEach { choice ->
                        AppIconTile(
                            choice = choice,
                            selected = settings.appIcon == choice,
                            onClick = {
                                if (settings.appIcon != choice) {
                                    haptics.perform(WalletHaptic.Selection)
                                    settingsManager.setAppIcon(choice)
                                    AppIconSwitcher.apply(context, choice)
                                }
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        SheetNote("Default, Tulip and Halftone follow your phone's light or dark setting. The home screen can take a moment to change.")
    }
}

@Composable
private fun AppIconTile(
    choice: AppIconChoice,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ring = if (selected) MaterialTheme.colorScheme.onSurface else Color.Transparent
    val shape = RoundedCornerShape(percent = 26)
    // The whole tile takes the tap; the press shows on the icon, in its shape.
    val interactions = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .clickable(interactionSource = interactions, indication = null, role = Role.RadioButton, onClick = onClick)
            .semantics {
                this.selected = selected
            }
            .testTag("app-icon-${choice.rawValue}"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(CashuTheme.spacing.snug),
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 86.dp)
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(shape)
                .indication(interactions, ripple())
                .border(2.5.dp, ring, shape)
                .padding(5.dp),
        ) {
            AppIconMark(choice, Modifier.fillMaxWidth().aspectRatio(1f))
        }
        Text(
            text = choice.title,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Each icon drawn in code, the way the home screen shows it. */
@Composable
internal fun AppIconMark(choice: AppIconChoice, modifier: Modifier = Modifier) {
    when (choice) {
        AppIconChoice.Standard -> ThemeIconMark(AppTheme.Blocks, modifier)
        AppIconChoice.Paper -> ThemeIconMark(AppTheme.Blocks, modifier, dark = false)
        AppIconChoice.Goth -> ThemeIconMark(
            AppTheme.Blocks,
            modifier,
            dark = true,
            ink = Color(0xFF525252),
            gridAlpha = 0.08f,
        )
        AppIconChoice.Tulip -> ThemeIconMark(AppTheme.Tulip, modifier)
        AppIconChoice.Halftone -> HalftoneIconMark(modifier)
    }
}

private val HalftoneF = listOf(
    3 to 1, 4 to 1, 5 to 1, 6 to 1, 3 to 2, 6 to 2, 2 to 3, 3 to 3, 4 to 3,
    3 to 4, 3 to 5, 3 to 6, 3 to 7,
)
private val HalftoneDiameters = listOf(70f, 40f, 26f, 16f, 10f)

/** The Halftone icon: the vault grid as dots that grow toward the f. */
@Composable
private fun HalftoneIconMark(modifier: Modifier = Modifier) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val shape = RoundedCornerShape(percent = 22)
    Canvas(
        modifier = modifier
            .clip(shape)
            .border(0.5.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f), shape),
    ) {
        val scale = minOf(size.width, size.height) / 1024f
        drawRect(if (dark) Color.Black else Color.White)
        val ink = if (dark) Color.White else Color.Black
        for (row in 0 until 9) {
            for (column in 0 until 9) {
                val distance = HalftoneF.minOf { (x, y) -> maxOf(kotlin.math.abs(x - column), kotlin.math.abs(y - row)) }
                val diameter = HalftoneDiameters[minOf(distance, 4)]
                drawCircle(
                    color = ink,
                    radius = diameter / 2f * scale,
                    center = Offset((167.95f + 86f * column) * scale, (167.95f + 86f * row) * scale),
                )
            }
        }
    }
}

// MARK: Notifications

@Composable
internal fun NotificationsSheet(
    settingsManager: SettingsManager,
    onDismiss: () -> Unit,
    onBackdropVisibilityChanged: (Boolean) -> Unit = {},
) {
    val settings by settingsManager.state.collectAsState()
    val context = LocalContext.current
    var systemDenied by remember { mutableStateOf(PaymentNotifier.isSystemDenied(context)) }
    val refresh = { systemDenied = PaymentNotifier.isSystemDenied(context) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }
    // Back from Android's settings, the sheet says what they hold now.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) refresh() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    SettingsSheet(
        title = "Notifications",
        tag = "notifications-sheet",
        onDismiss = onDismiss,
        onBackdropVisibilityChanged = onBackdropVisibilityChanged,
    ) {
        ToggleRow(
            title = "Allow notifications",
            checked = settings.notificationsEnabled && !systemDenied,
            enabled = !systemDenied,
            onCheckedChange = { on ->
                settingsManager.setNotificationsEnabled(on)
                if (on && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    PaymentNotifier.markPermissionRequested(context)
                    runCatching { permission.launch(Manifest.permission.POST_NOTIFICATIONS) }
                }
            },
            modifier = Modifier.testTag("notifications-toggle"),
        )
        SheetReveal(visible = systemDenied) {
            SheetNote("Notifications for felt are off in Android settings.")
            GhostButton(
                text = "Open Android settings",
                onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                        )
                    }
                },
                context = TextButtonContext.Compact,
                modifier = Modifier.padding(horizontal = CashuTheme.spacing.snug),
            )
        }
    }
}

// MARK: App Lock

/**
 * App Lock uses what the phone offers: a fingerprint or face when one is set
 * up, and the screen lock otherwise or when that fails. felt keeps no PIN of
 * its own.
 */
@Composable
internal fun AppLockSheet(
    settingsManager: SettingsManager,
    appLockManager: AppLockManager,
    onDismiss: () -> Unit,
    onBackdropVisibilityChanged: (Boolean) -> Unit = {},
) {
    val settings by settingsManager.state.collectAsState()
    // Read when the sheet is built, before the lock state is collected, so
    // the line under the switch is right from the first frame instead of
    // changing (and resizing the sheet) as it opens.
    var hasBiometrics by remember {
        appLockManager.refreshAvailability()
        mutableStateOf(appLockManager.hasEnrolledBiometrics())
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                appLockManager.refreshAvailability()
                hasBiometrics = appLockManager.hasEnrolledBiometrics()
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val lockState by appLockManager.state.collectAsState()
    val context = LocalContext.current
    val activity = remember(context) { context.findFragmentActivity() }
    val scope = rememberCoroutineScope()
    var authenticatingToggle by remember { mutableStateOf(false) }
    var authError by remember { mutableStateOf<String?>(null) }
    SettingsSheet(
        title = "App Lock",
        tag = "app-lock-sheet",
        onDismiss = onDismiss,
        onBackdropVisibilityChanged = onBackdropVisibilityChanged,
    ) {
        ToggleRow(
            title = "Lock felt",
            subtitle = when {
                !lockState.isAvailable -> "Set a screen lock in Android settings to use App Lock."
                hasBiometrics -> "Uses your fingerprint or face, or your screen lock."
                else -> "Uses your screen lock."
            },
            checked = settings.appLockEnabled,
            onCheckedChange = { on ->
                authError = null
                if (!on) {
                    scope.launch {
                        authenticatingToggle = true
                        try {
                            val ok = disableAppLockAfterAuthentication(
                                authenticate = { appLockManager.authenticate(activity, "Confirm to disable App Lock") },
                                setDisabled = {
                                    settingsManager.setAppLockEnabled(false)
                                    appLockManager.setEnabled(false)
                                },
                            )
                            if (!ok) authError = "Authenticate to turn off App Lock."
                        } finally {
                            authenticatingToggle = false
                        }
                    }
                } else {
                    scope.launch {
                        authenticatingToggle = true
                        try {
                            val ok = enableAppLockAfterAuthentication(
                                authenticate = { appLockManager.authenticateForAppLockEnablement(activity) },
                                setEnabled = { enabled ->
                                    settingsManager.setAppLockEnabled(enabled)
                                    appLockManager.setEnabled(enabled)
                                },
                            )
                            if (!ok) authError = "App Lock is still off. Try turning it on again."
                        } finally {
                            authenticatingToggle = false
                        }
                    }
                }
            },
            enabled = !authenticatingToggle,
            modifier = Modifier.testTag("app-lock-toggle"),
        )
        SheetReveal(visible = settings.appLockEnabled) {
            ToggleRow(
                title = "Before sending",
                subtitle = "Ask again before a payment goes out.",
                checked = settings.lockBeforeSending,
                onCheckedChange = { on ->
                    authError = null
                    if (on) {
                        settingsManager.setLockBeforeSending(true)
                    } else {
                        scope.launch {
                            authenticatingToggle = true
                            try {
                                val ok = disableLockBeforeSendingAfterAuthentication(
                                    authenticate = {
                                        appLockManager.authenticate(activity, "Confirm to stop asking before sending")
                                    },
                                    setDisabled = { settingsManager.setLockBeforeSending(false) },
                                )
                                if (!ok) authError = "Authenticate to turn off send confirmation."
                            } finally {
                                authenticatingToggle = false
                            }
                        }
                    }
                },
                enabled = !authenticatingToggle,
                modifier = Modifier.testTag("app-lock-before-sending"),
            )
        }
        SheetReveal(visible = authError != null) {
            InlineNotice(
                text = authError.orEmpty(),
                severity = NoticeSeverity.Error,
                modifier = Modifier.padding(horizontal = CashuTheme.spacing.loose, vertical = CashuTheme.spacing.tight),
            )
        }
        Column(
            modifier = Modifier.padding(horizontal = CashuTheme.spacing.loose, vertical = CashuTheme.spacing.snug),
        ) {
            Text(
                text = "felt asks when",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            AsksLine("You open felt.")
            AsksLine("You come back after five minutes away.")
            SheetReveal(visible = settings.appLockEnabled && settings.lockBeforeSending) {
                AsksLine("You send a payment.")
            }
            AsksLine("You show your seed phrase.")
        }
    }
}

@Composable
private fun AsksLine(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        // Spacing lives on each line rather than on the column so a revealed
        // line's gap opens and closes with it instead of jumping at the end.
        modifier = Modifier.padding(top = CashuTheme.spacing.micro),
    )
}

/** Turns App Lock on only after a live check passes: no one can switch on a lock they can't open. */
internal suspend fun enableAppLockAfterAuthentication(
    authenticate: suspend () -> Boolean,
    setEnabled: (Boolean) -> Unit,
): Boolean {
    val authenticated = authenticate()
    setEnabled(authenticated)
    return authenticated
}

/** Turns App Lock off only after device-owner authentication succeeds. */
internal suspend fun disableAppLockAfterAuthentication(
    authenticate: suspend () -> Boolean,
    setDisabled: () -> Unit,
): Boolean {
    val authenticated = authenticate()
    if (authenticated) setDisabled()
    return authenticated
}

/** Turns off the "Before sending" confirmation only after authentication succeeds. */
internal suspend fun disableLockBeforeSendingAfterAuthentication(
    authenticate: suspend () -> Boolean,
    setDisabled: () -> Unit,
): Boolean {
    val authenticated = authenticate()
    if (authenticated) setDisabled()
    return authenticated
}

// MARK: Custom Server Info

@Composable
internal fun ServerInfoSheet(
    onDismiss: () -> Unit,
    onBackdropVisibilityChanged: (Boolean) -> Unit = {},
) {
    SettingsSheet(
        title = "Custom server",
        tag = com.swedishfrenchpress.felt.ui.testing.UiTestTags.ServerInfoSheet,
        onDismiss = onDismiss,
        onBackdropVisibilityChanged = onBackdropVisibilityChanged,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = CashuTheme.spacing.loose),
            verticalArrangement = Arrangement.spacedBy(CashuTheme.spacing.comfortable),
        ) {
            Text(
                text = "felt connects to an Esplora server to check your balances, load fees, and send transactions. Your seed phrase and private keys never leave this device.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(verticalArrangement = Arrangement.spacedBy(CashuTheme.spacing.micro)) {
                Text(
                    text = "Public servers",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "Public servers must use https:// so traffic stays encrypted between your device and the server.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(CashuTheme.spacing.micro)) {
                Text(
                    text = "Local network",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "Plain http:// is only allowed for servers on your local network or private VPN, such as localhost, .local, 192.168.x.x, 10.x.x.x, or Tailscale (100.64.x.x).",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
