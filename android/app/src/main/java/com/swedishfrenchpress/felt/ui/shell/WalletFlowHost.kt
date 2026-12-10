package com.swedishfrenchpress.felt.ui.shell

import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.swedishfrenchpress.felt.ui.components.CashuModalBottomSheet
import com.swedishfrenchpress.felt.ui.components.rememberSheetDismissAction

/**
 * The modal bottom sheet over the Send page: the field for typing an address,
 * the one thing that opens over that page (DESIGN.md, The One-Next-Screen
 * Rule). It is the sheet's full height, so the field and the keyboard under
 * it have the whole screen.
 *
 * Content receives a `close` lambda that plays the hide animation before the
 * sheet goes. Callbacks must use it instead of clearing state directly, or
 * the sheet vanishes with a hard cut. [onDismissed] runs once the sheet has
 * finished leaving, however it was closed: what the sheet gave is acted on
 * there, so the page under it never changes while the sheet is still on its
 * way out.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WalletFlowSheetHost(
    visible: Boolean,
    onBackdropVisibilityChanged: (Boolean) -> Unit,
    onDismissed: () -> Unit,
    snackbarHostState: SnackbarHostState,
    content: @Composable (close: () -> Unit) -> Unit,
) {
    if (!visible) return
    val backdropVisibilityChanged by rememberUpdatedState(onBackdropVisibilityChanged)
    // Stable lambda: rememberModalBottomSheetState keys its saver on it.
    val confirmValueChange = remember {
        { value: SheetValue ->
            if (value == SheetValue.Hidden) {
                // This is the earliest common point for scrim taps, back,
                // swipes, and programmatic closes. Release the blur before
                // the sheet starts travelling instead of waiting for a later
                // snapshot observation or the completed dismissal callback.
                backdropVisibilityChanged(false)
            }
            true
        }
    }
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = confirmValueChange,
    )
    val dismiss = rememberSheetDismissAction(sheetState)
    val close: () -> Unit = { dismiss(onDismissed) }
    // The sheet is keyboard-blind: the field's face pads for the keyboard
    // itself. With the keyboard in the sheet's insets the full-height column
    // grew again as the keyboard left, and the bottom-anchored sheet dipped
    // and climbed.
    val sheetInsets = BottomSheetDefaults.modalWindowInsets
    val imeInsets = WindowInsets.ime
    CashuModalBottomSheet(
        onDismissRequest = onDismissed,
        sheetState = sheetState,
        sheetGesturesEnabled = !dismiss.isDismissing,
        containerColor = MaterialTheme.colorScheme.background,
        onBackdropVisibilityChanged = onBackdropVisibilityChanged,
        contentWindowInsets = { sheetInsets.exclude(imeInsets) },
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            content(close)
            // Errors remain local to the sheet; the app-level host sits in
            // another window and cannot draw over this one.
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}
