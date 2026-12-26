package com.swedishfrenchpress.felt.ui.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.PathMeasure
import android.graphics.RectF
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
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
import com.swedishfrenchpress.felt.ui.components.FeltModalBottomSheet
import com.swedishfrenchpress.felt.ui.components.FlowSheetTitle
import com.swedishfrenchpress.felt.ui.components.GhostButton
import com.swedishfrenchpress.felt.ui.components.InlineNotice
import com.swedishfrenchpress.felt.ui.components.NoticeSeverity
import com.swedishfrenchpress.felt.ui.components.PrimaryButton
import com.swedishfrenchpress.felt.ui.components.TextButtonContext
import com.swedishfrenchpress.felt.ui.components.ToggleRow
import com.swedishfrenchpress.felt.ui.security.findFragmentActivity
import com.swedishfrenchpress.felt.ui.theme.FeltMotion
import com.swedishfrenchpress.felt.ui.theme.FeltTheme
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import kotlinx.coroutines.launch

// The bottom sheets Settings opens from a row marked with three dots (iOS
// SettingsSheets.swift). Each is built like felt's other sheets: the grabber,
// a centred title, a swipe down or back to close, and no close or Done
// button. A switch saves when it is flipped, and a choice applies when it is
// tapped, with the sheet left open so the change can be seen. Network is the
// exception: the choice is the whole of that setting, so the sheet closes on
// it.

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
    FeltModalBottomSheet(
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
            Spacer(Modifier.height(FeltTheme.spacing.section))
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
    val reflowSize = FeltMotion.reflow<IntSize>()
    val rowIn = tween<Float>(durationMillis = 200, easing = FeltMotion.StrongEaseOut)
    val rowOut = tween<Float>(durationMillis = 120, easing = FeltMotion.StrongEaseOut)
    AnimatedVisibility(
        visible = visible,
        enter = if (reduceMotion) {
            fadeIn(FeltMotion.reducedFade())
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
        modifier = modifier.padding(horizontal = FeltTheme.spacing.loose),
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
    var showSuggestIconSheet by remember { mutableStateOf(false) }

    SettingsSheet(
        title = "App Icon",
        tag = "app-icon-sheet",
        onDismiss = onDismiss,
        onBackdropVisibilityChanged = onBackdropVisibilityChanged,
    ) {
        val slots: List<AppIconChoice?> = AppIconChoice.entries + listOf(null)
        Column(
            modifier = Modifier
                .selectableGroup()
                .padding(horizontal = FeltTheme.spacing.loose, vertical = FeltTheme.spacing.snug),
            verticalArrangement = Arrangement.spacedBy(FeltTheme.spacing.loose),
        ) {
            slots.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(FeltTheme.spacing.comfortable)) {
                    row.forEach { choice ->
                        if (choice != null) {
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
                        } else {
                            AppIconTeaserTile(
                                onClick = {
                                    haptics.perform(WalletHaptic.Selection)
                                    showSuggestIconSheet = true
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        SheetNote("System, Tulip and Halftone follow your phone's light or dark setting. The home screen can take a moment to change.")
    }

    if (showSuggestIconSheet) {
        SuggestIconSheet(onDismiss = { showSuggestIconSheet = false })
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
        verticalArrangement = Arrangement.spacedBy(FeltTheme.spacing.snug),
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

@Composable
private fun AppIconTeaserTile(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(percent = 26)
    val interactions = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .clickable(interactionSource = interactions, indication = null, role = Role.Button, onClick = onClick)
            .testTag("app-icon-suggest"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(FeltTheme.spacing.snug),
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 86.dp)
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(shape)
                .indication(interactions, ripple())
                .padding(5.dp),
        ) {
            AppIconTeaserMark(modifier = Modifier.fillMaxWidth().aspectRatio(1f))
        }
        Text(
            text = "Yours?",
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Normal,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private val DiagonalHalfShape = GenericShape { size, _ ->
    moveTo(size.width, 0f)
    lineTo(size.width, size.height)
    lineTo(0f, size.height)
    close()
}

/** Each icon drawn in code, the way the home screen shows it. */
@Composable
internal fun AppIconMark(choice: AppIconChoice, modifier: Modifier = Modifier) {
    when (choice) {
        AppIconChoice.Standard -> Box(modifier = modifier) {
            ThemeIconMark(AppTheme.Blocks, Modifier.fillMaxSize(), dark = false)
            ThemeIconMark(
                AppTheme.Blocks,
                Modifier.fillMaxSize().clip(DiagonalHalfShape),
                dark = true,
            )
        }
        AppIconChoice.Paper -> ThemeIconMark(
            AppTheme.Blocks,
            modifier,
            dark = false,
            surface = Color(0xFFEFE9DC),
            ink = Color(0xFF231F1A),
            gridInk = Color(0xFF2E2820),
            gridAlpha = 0.11f,
        )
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

private const val TeaserDotCount = 32
private const val FeltGitHubUrl = "https://github.com/swedishfrenchpress/felt"

/**
 * The empty coming-soon slot from the website: 32 evenly spaced round dots
 * tracing the icon's rounded square.
 */
@Composable
internal fun AppIconTeaserMark(
    modifier: Modifier = Modifier,
    dotDiameter: Dp = 2.dp,
) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val dotColor = MaterialTheme.colorScheme.onSurface.copy(alpha = if (dark) 0.38f else 0.34f)
    Canvas(modifier = modifier) {
        val dotPx = dotDiameter.toPx()
        val radius = dotPx / 2f
        val inset = radius + 0.5.dp.toPx()
        val width = size.width - inset * 2f
        val height = size.height - inset * 2f
        if (width <= 0f || height <= 0f) return@Canvas
        val corner = minOf(width, height) * 0.2237f
        val outline = android.graphics.Path().apply {
            addRoundRect(
                RectF(inset, inset, inset + width, inset + height),
                corner,
                corner,
                android.graphics.Path.Direction.CW,
            )
        }
        val measure = PathMeasure(outline, false)
        val length = measure.length
        if (length <= 0f) return@Canvas
        val point = FloatArray(2)
        for (index in 0 until TeaserDotCount) {
            val distance = ((index + 0.5f) / TeaserDotCount) * length
            if (measure.getPosTan(distance, point, null)) {
                drawCircle(
                    color = dotColor,
                    radius = radius,
                    center = Offset(point[0], point[1]),
                )
            }
        }
    }
}

/**
 * Opened by the empty sixth slot in App Icon: invites people to propose a
 * new icon on GitHub (iOS `SuggestIconSheet`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SuggestIconSheet(onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val uriHandler = LocalUriHandler.current
    val haptics = rememberWalletHaptics()
    FeltModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = FeltTheme.spacing.section)
                .padding(top = FeltTheme.spacing.micro, bottom = FeltTheme.spacing.section)
                .testTag("suggest-icon-sheet"),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AppIconTeaserMark(
                dotDiameter = 2.2.dp,
                modifier = Modifier.size(72.dp),
            )
            Spacer(Modifier.height(FeltTheme.spacing.comfortable))
            Text(
                text = "Make the next icon",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(FeltTheme.spacing.snug))
            Text(
                text = "Have an idea for a felt icon? Open a pull request on GitHub with your design and it could live right here.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(FeltTheme.spacing.section))
            PrimaryButton(
                text = "Open on GitHub",
                onClick = {
                    haptics.perform(WalletHaptic.Selection)
                    runCatching { uriHandler.openUri(FeltGitHubUrl) }
                },
                colors = ButtonDefaults.buttonColors(),
                modifier = Modifier.testTag("suggest-icon-github"),
            )
        }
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
                modifier = Modifier.padding(horizontal = FeltTheme.spacing.snug),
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
            enabled = !authenticatingToggle && (lockState.isAvailable || settings.appLockEnabled),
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
                enabled = !authenticatingToggle && (lockState.isAvailable || settings.appLockEnabled),
                modifier = Modifier.testTag("app-lock-before-sending"),
            )
        }
        SheetReveal(visible = authError != null) {
            InlineNotice(
                text = authError.orEmpty(),
                severity = NoticeSeverity.Error,
                modifier = Modifier.padding(horizontal = FeltTheme.spacing.loose, vertical = FeltTheme.spacing.tight),
            )
        }
        Column(
            modifier = Modifier.padding(horizontal = FeltTheme.spacing.loose, vertical = FeltTheme.spacing.snug),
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
        modifier = Modifier.padding(top = FeltTheme.spacing.micro),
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
            modifier = Modifier.padding(horizontal = FeltTheme.spacing.loose),
            verticalArrangement = Arrangement.spacedBy(FeltTheme.spacing.comfortable),
        ) {
            Text(
                text = "felt connects to an Esplora server to check your balances, load fees, and send transactions. Your seed phrase and private keys never leave this device.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(verticalArrangement = Arrangement.spacedBy(FeltTheme.spacing.micro)) {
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
            Column(verticalArrangement = Arrangement.spacedBy(FeltTheme.spacing.micro)) {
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
