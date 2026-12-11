package com.swedishfrenchpress.felt.ui.receive

import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NorthEast
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.Bitcoin.SignetFaucetClient
import com.swedishfrenchpress.felt.Core.Bitcoin.SignetFaucetError
import com.swedishfrenchpress.felt.Core.WalletHaptic
import com.swedishfrenchpress.felt.Core.rememberWalletHaptics
import com.swedishfrenchpress.felt.ui.components.CashuModalBottomSheet
import com.swedishfrenchpress.felt.ui.components.GhostButton
import com.swedishfrenchpress.felt.ui.components.PrimaryButton
import com.swedishfrenchpress.felt.ui.components.TextButtonContext
import com.swedishfrenchpress.felt.ui.components.rememberSheetDismissAction
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.labelIn
import com.swedishfrenchpress.felt.ui.theme.labelOut
import com.swedishfrenchpress.felt.ui.theme.quietSpec
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private data class FallbackSignetFaucet(
    val id: String,
    val name: String,
    val host: String,
    val url: String,
)

private val FallbackSignetFaucets = listOf(
    FallbackSignetFaucet(
        id = "bitcoinsignetfaucet",
        name = "The Signet Faucet",
        host = "bitcoinsignetfaucet.com",
        url = "https://bitcoinsignetfaucet.com/",
    ),
    FallbackSignetFaucet(
        id = "bublina",
        name = "Bublina Signet Faucet",
        host = "signet257.bublina.eu.org",
        url = "https://signet257.bublina.eu.org/",
    ),
)

private val RowSwapBlur = 2.dp
private const val CopyBeatMs = 160L
private const val ResetBeatMs = 400L

/**
 * Fallback faucets offered when felt's Signet faucet cannot dispense coins
 * right now. Tapping a row copies the user's Signet address and opens the
 * faucet in the browser.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SignetFaucetFallbackSheet(
    reason: SignetFaucetError,
    address: String,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val dismiss = rememberSheetDismissAction(sheetState)
    val clipboard = LocalClipboardManager.current
    val uriHandler = LocalUriHandler.current
    val haptics = rememberWalletHaptics()
    val reduceMotion = rememberReducedMotion()
    val scope = rememberCoroutineScope()
    var activeRowId by remember { mutableStateOf<String?>(null) }
    var openJob by remember { mutableStateOf<Job?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            openJob?.cancel()
            openJob = null
        }
    }

    val title = when (reason) {
        SignetFaucetError.Empty -> "Faucet is empty"
        SignetFaucetError.Busy -> "Waiting for a block"
        else -> "Faucet unavailable"
    }
    val message = when (reason) {
        SignetFaucetError.Empty ->
            "felt's Signet faucet has no test bitcoin left right now. Tap another faucet below to copy your address and open it."
        SignetFaucetError.Busy ->
            "felt's Signet faucet is waiting for the next block. Tap another faucet below to copy your address and open it."
        else ->
            "felt's Signet faucet didn't respond. Tap another faucet below to copy your address and open it."
    }

    CashuModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetGesturesEnabled = !dismiss.isDismissing,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = CashuTheme.spacing.section)
                .padding(bottom = CashuTheme.spacing.comfortable)
                .testTag(UiTestTags.ReceiveFaucetFallbackSheet),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(CashuTheme.spacing.snug))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(CashuTheme.spacing.loose))

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    FallbackSignetFaucets.forEachIndexed { index, faucet ->
                        if (index > 0) {
                            HorizontalDivider(
                                modifier = Modifier.padding(start = CashuTheme.spacing.comfortable),
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.outlineVariant,
                            )
                        }
                        val isCopied = activeRowId == faucet.id
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(role = Role.Button) {
                                    clipboard.setText(AnnotatedString(address))
                                    haptics.perform(WalletHaptic.LightImpact)
                                    activeRowId = faucet.id
                                    openJob?.cancel()
                                    if (reduceMotion) {
                                        runCatching { uriHandler.openUri(faucet.url) }
                                        activeRowId = null
                                    } else {
                                        openJob = scope.launch {
                                            delay(CopyBeatMs)
                                            runCatching { uriHandler.openUri(faucet.url) }
                                            delay(ResetBeatMs)
                                            activeRowId = null
                                        }
                                    }
                                }
                                .padding(horizontal = CashuTheme.spacing.comfortable, vertical = 14.dp)
                                .testTag("${UiTestTags.ReceiveFaucetFallbackSheet}.${faucet.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(CashuTheme.spacing.default),
                        ) {
                            Box(
                                modifier = Modifier.weight(1f),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                SwappingRowLabels(
                                    primary = faucet.name,
                                    secondary = faucet.host,
                                    shown = !isCopied,
                                )
                                SwappingRowLabels(
                                    primary = "Address copied",
                                    secondary = "Opening ${faucet.host}",
                                    shown = isCopied,
                                )
                            }
                            Icon(
                                imageVector = Icons.Filled.NorthEast,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(CashuTheme.spacing.loose))

            PrimaryButton(
                text = "Try Again",
                onClick = {
                    haptics.perform(WalletHaptic.Selection)
                    dismiss {
                        onDismiss()
                        onRetry()
                    }
                },
                modifier = Modifier.testTag(UiTestTags.ReceiveFaucetFallbackRetry),
            )
            Spacer(Modifier.height(CashuTheme.spacing.micro))
            GhostButton(
                context = TextButtonContext.Screen,
                text = "Check faucet status",
                onClick = {
                    haptics.perform(WalletHaptic.Selection)
                    runCatching { uriHandler.openUri(SignetFaucetClient.DEFAULT_BASE_URL) }
                },
                modifier = Modifier.testTag(UiTestTags.ReceiveFaucetStatusLink),
            )
        }
    }
}

@Composable
private fun SwappingRowLabels(
    primary: String,
    secondary: String,
    shown: Boolean,
) {
    val reduceMotion = rememberReducedMotion()
    val progress by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = when {
            reduceMotion -> quietSpec()
            shown -> labelIn()
            else -> labelOut()
        },
        label = "faucet-row-swap-$primary",
    )
    val blurPx = with(LocalDensity.current) { RowSwapBlur.toPx() }
    val blurs = !reduceMotion && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    Column(
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier.graphicsLayer {
            alpha = progress
            val radius = if (blurs) blurPx * (1f - progress) else 0f
            renderEffect = if (radius > 0.05f) BlurEffect(radius, radius, TileMode.Decal) else null
        },
    ) {
        Text(
            text = primary,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = secondary,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
