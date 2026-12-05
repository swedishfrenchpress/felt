package com.swedishfrenchpress.felt.ui.components

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import com.swedishfrenchpress.felt.Core.WalletHaptic
import com.swedishfrenchpress.felt.Core.rememberWalletHaptics

/**
 * Copies text with one confirmation, never two. Android 13 and later show
 * their own clipboard bubble for every copy, so the app says nothing there;
 * earlier versions say nothing themselves, so they get the app's toast.
 */
@Composable
fun rememberCopyAction(): (text: String, confirmation: String) -> Unit {
    val clipboard = LocalClipboardManager.current
    val toast = LocalConfirmationToastController.current
    val haptics = rememberWalletHaptics()
    return remember(clipboard, toast, haptics) {
        { text, confirmation ->
            haptics.perform(WalletHaptic.Success)
            clipboard.setText(AnnotatedString(text))
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) toast?.show(confirmation)
        }
    }
}
