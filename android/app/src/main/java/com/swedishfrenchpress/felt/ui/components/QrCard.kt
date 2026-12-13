package com.swedishfrenchpress.felt.ui.components

import android.content.Context
import android.content.Intent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Views.Components.QRCodeView
import com.swedishfrenchpress.felt.ui.theme.FeltTheme
import com.swedishfrenchpress.felt.ui.theme.quietSpec
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion

/**
 * White-cushioned QR code. A tap copies [content]; a long press offers Copy
 * and Share. The card answers the finger as the app's buttons do, with the
 * same small press scale. The 20dp corner comes from the M3 'large' shape
 * token; 16dp padding cushions the code off the white surface. An empty
 * [content] is a card with no code yet, which the code fades into when it
 * comes (pass [loading] with it).
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun QrCard(
    content: String,
    modifier: Modifier = Modifier,
    size: Dp = 280.dp,
    loading: Boolean = false,
    /** What a tap or the menu's Copy puts on the clipboard; [content] by default. */
    copyText: String = content,
    /** What the menu's Share sends; [content] by default. */
    shareText: String = content,
    shareSubject: String = "Bitcoin address",
    confirmationMessage: String = "Copied",
    contentDescriptionLabel: String = "QR code. Long press for copy and share options.",
    /**
     * What a tap or the menu's Copy does, in place of copying [copyText] with
     * the usual confirmation: the Receive tab reads the address instead.
     */
    onCopy: (() -> Unit)? = null,
    onDownload: (() -> Unit)? = null,
    /** Seconds into a copy reading while one runs (QRCodeView). */
    readingElapsed: () -> Double? = { null },
    readingGroups: Int = 0,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val copyAction = rememberCopyAction()
    val copy: () -> Unit = onCopy ?: { copyAction(copyText, confirmationMessage) }
    var menuOpen by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val pressScale by rememberPressScale(interactionSource)
    val reduceMotion = rememberReducedMotion()
    val qrAlpha by animateFloatAsState(
        targetValue = if (loading) 0.25f else 1f,
        label = "qr-loading-alpha",
    )
    LaunchedEffect(loading) {
        if (loading) menuOpen = false
    }

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .graphicsLayer {
                    scaleX = pressScale
                    scaleY = pressScale
                }
                .clip(MaterialTheme.shapes.large)
                .background(Color.White)
                .semantics {
                    contentDescription = if (loading) {
                        "Updating QR code"
                    } else {
                        contentDescriptionLabel
                    }
                }
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    enabled = !loading,
                    onClick = copy,
                    onClickLabel = "Copy",
                    onLongClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        menuOpen = true
                    },
                    onLongClickLabel = "Show options",
                )
                .padding(FeltTheme.spacing.comfortable)
                .size(size),
            contentAlignment = Alignment.Center,
        ) {
            // A new code fades into the old one's place on its white card.
            Crossfade(
                targetState = content,
                animationSpec = if (reduceMotion) snap() else quietSpec(),
                label = "qr-content",
            ) { shown ->
                if (shown.isEmpty()) {
                    Box(Modifier.fillMaxSize())
                } else {
                    QRCodeView(
                        content = shown,
                        modifier = Modifier.fillMaxWidth().alpha(qrAlpha),
                        // Only the code on show is read, never one fading out.
                        readingElapsed = if (shown == content) readingElapsed else { { null } },
                        readingGroups = readingGroups,
                    )
                }
            }
            if (loading) {
                LoadingIndicator(
                    modifier = Modifier.size(48.dp),
                    color = Color.Black,
                )
            }
        }
        DropdownMenu(
            expanded = menuOpen && !loading,
            onDismissRequest = { menuOpen = false },
            shape = MaterialTheme.shapes.large,
        ) {
            DropdownMenuItem(
                text = { Text("Copy") },
                leadingIcon = { Icon(Icons.Outlined.ContentCopy, contentDescription = null) },
                onClick = {
                    menuOpen = false
                    copy()
                },
            )
            DropdownMenuItem(
                text = { Text("Share") },
                leadingIcon = { Icon(Icons.Outlined.IosShare, contentDescription = null) },
                onClick = {
                    menuOpen = false
                    context.shareText(shareText, shareSubject)
                },
            )
            if (onDownload != null) {
                DropdownMenuItem(
                    text = { Text("Download QR") },
                    leadingIcon = { Icon(Icons.Outlined.Download, contentDescription = null) },
                    onClick = {
                        menuOpen = false
                        onDownload()
                    },
                )
            }
        }
    }
}

internal fun Context.shareText(text: String, subject: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, text)
    }
    val chooser = Intent.createChooser(send, null).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    startActivity(chooser)
}
