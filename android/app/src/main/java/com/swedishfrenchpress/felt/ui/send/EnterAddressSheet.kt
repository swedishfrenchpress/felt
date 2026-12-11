package com.swedishfrenchpress.felt.ui.send

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinRequest
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinRequestCopy
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinRequestParse
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinRequestParser
import com.swedishfrenchpress.felt.Core.WalletHaptic
import com.swedishfrenchpress.felt.Core.rememberWalletHaptics
import com.swedishfrenchpress.felt.ui.components.CashuTextField
import com.swedishfrenchpress.felt.ui.components.GhostButton
import com.swedishfrenchpress.felt.ui.components.InlineNoticeHost
import com.swedishfrenchpress.felt.ui.components.NoticeSeverity
import com.swedishfrenchpress.felt.ui.components.SheetHeader
import com.swedishfrenchpress.felt.ui.components.TextButtonContext
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.quietFade
import kotlinx.coroutines.delay

/** Typing settles for this long before it is read. */
private const val TYPE_DEBOUNCE_MS = 400L

/**
 * An address typed by hand (iOS `SendToSheet`): the one way to give the Send
 * tab an address that is neither scanned nor pasted, and the one thing that
 * opens over the Send page. A sheet with the field and the keyboard, opened
 * from "Enter address". A finished address is handed to [onAccept], whose
 * owner closes the sheet; the tab then reads it as it reads a scan.
 */
@Composable
internal fun EnterAddressSheet(
    network: BitcoinNetwork,
    onAccept: (BitcoinRequest) -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    val haptics = rememberWalletHaptics()
    var destination by rememberSaveable { mutableStateOf("") }
    var inputHint by remember { mutableStateOf<String?>(null) }
    // The entry the line on screen is about. An edit that leaves the entry
    // as it was (tidying a pasted line break) must not clear that line.
    var refusedEntry by remember { mutableStateOf<String?>(null) }
    var accepted by remember { mutableStateOf(false) }

    /** Judges what the field holds, and hands it on when the wallet can pay it. */
    fun submit(raw: String, showingErrors: Boolean) {
        val trimmed = raw.trim()
        if (accepted || trimmed.isEmpty()) return
        when (val parsed = BitcoinRequestParser.parse(trimmed, network)) {
            is BitcoinRequestParse.Valid -> {
                accepted = true
                haptics.perform(WalletHaptic.Selection)
                onAccept(parsed.request)
            }
            // A paused keystroke is not a submit: an unfinished address is
            // only called wrong once it is pasted or entered whole. Another
            // network's address, or a Lightning invoice, is a finished entry
            // and never a typo in progress, so it is always said.
            else -> if (showingErrors || parsed.isFinishedEntry) {
                inputHint = parsed.message
                refusedEntry = trimmed
            }
        }
    }

    LaunchedEffect(destination) {
        val trimmed = destination.trim()
        if (trimmed == refusedEntry) return@LaunchedEffect
        inputHint = null
        refusedEntry = null
        if (trimmed.isEmpty()) return@LaunchedEffect
        delay(TYPE_DEBOUNCE_MS)
        submit(trimmed, showingErrors = false)
    }

    Column(
        modifier = Modifier
            .fillMaxHeight()
            .testTag(UiTestTags.SendSheet),
    ) {
        SheetHeader(title = "Send to")
        EnterAddressFace(
            destination = destination,
            onDestinationChange = { destination = it },
            onSubmit = { submit(destination, showingErrors = true) },
            // The clipboard is only read when asked: a tap here, never on arrival.
            onPaste = {
                haptics.perform(WalletHaptic.Selection)
                val clip = clipboard.getText()?.text?.trim().orEmpty()
                if (clip.isEmpty()) {
                    inputHint = BitcoinRequestCopy.NotBitcoin
                } else {
                    destination = clip
                    submit(clip, showingErrors = true)
                }
            },
            onClear = {
                haptics.perform(WalletHaptic.Selection)
                destination = ""
            },
            clipboardHasText = clipboard.hasText(),
            inputHint = inputHint,
        )
    }
}

/**
 * The field, and the line a refusal is said on under it. Nothing else: the
 * sheet under the field stays empty.
 */
@Composable
internal fun EnterAddressFace(
    destination: String,
    onDestinationChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onPaste: () -> Unit,
    onClear: () -> Unit,
    clipboardHasText: Boolean,
    inputHint: String?,
) {
    val focusRequester = remember { FocusRequester() }
    // The field is the sheet's one job, so it takes the keyboard on arrival.
    LaunchedEffect(Unit) {
        delay(250)
        runCatching { focusRequester.requestFocus() }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = CashuTheme.spacing.comfortable)
            .navigationBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CashuTextField(
            value = destination,
            onValueChange = onDestinationChange,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = CashuTheme.spacing.default)
                .focusRequester(focusRequester)
                .testTag(UiTestTags.SendDestination),
            placeholder = "Bitcoin address",
            singleLine = false,
            maxLines = 4,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Ascii,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { onSubmit() }),
            // Android surfaces the clipboard as a trailing Paste action; it
            // cross-fades with Clear as the field fills.
            trailingIcon = if (destination.isNotBlank() || clipboardHasText) {
                {
                    AnimatedContent(
                        targetState = destination.isNotBlank(),
                        transitionSpec = { quietFade() },
                        label = "send-to-trailing",
                    ) { hasInput ->
                        if (hasInput) {
                            IconButton(onClick = onClear) {
                                Icon(Icons.Outlined.Cancel, contentDescription = "Clear")
                            }
                        } else {
                            GhostButton(context = TextButtonContext.Compact, text = "Paste", onClick = onPaste)
                        }
                    }
                }
            } else null,
        )
        // The line a refusal is said on is always there, at the height of
        // one line of it, so saying it never moves the sheet's layout. A
        // refusal that needs two lines grows it.
        InlineNoticeHost(
            text = inputHint,
            severity = NoticeSeverity.Caution,
            contentModifier = Modifier.padding(top = CashuTheme.spacing.default),
            reservesLine = true,
        )
    }
}
