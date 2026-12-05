package com.swedishfrenchpress.felt.ui.shell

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.swedishfrenchpress.felt.ui.components.CashuModalBottomSheet
import com.swedishfrenchpress.felt.ui.components.rememberSheetDismissAction

/**
 * Where the Send sheet hands over to once it has closed.
 *
 * The camera renders in the activity window, underneath the sheet's dialog
 * window, and a page shown under a sheet that is still leaving plays two
 * animations at once. So the destination is parked here and only opened when
 * the sheet's hide animation has finished.
 */
internal enum class FlowHandoffDestination {
    /** The scanner, for "Scan QR code" on the Send to face. */
    Scanner,

    /** Done on a sent payment: back to the Wallet tab. */
    Wallet,

    /** "View in History". */
    History,
}

/**
 * Defers a [FlowHandoffDestination] until the modal sheet's hide animation has
 * completed. Consume-once; a second [request] before dismissal replaces the
 * first (last wins).
 */
internal class WalletFlowHandoffCoordinator {
    private var pending: FlowHandoffDestination? = null

    fun request(destination: FlowHandoffDestination, close: () -> Unit) {
        pending = destination
        close()
    }

    fun completeDismissal(dispatch: (FlowHandoffDestination) -> Unit) {
        pending.also { pending = null }?.let(dispatch)
    }
}

/**
 * The modal bottom sheet that hosts the Send flow: Send to, the review, and
 * the sending and result faces, all at one height.
 *
 * [dismissLocked] blocks swipe, scrim and back dismissal while money is
 * moving: a payment in flight must not lose its screen to an accidental drag.
 *
 * Content receives a `close` lambda that plays the hide animation before the
 * sheet goes. Callbacks must use it instead of clearing state directly, or
 * the sheet vanishes with a hard cut.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WalletFlowSheetHost(
    visible: Boolean,
    dismissLocked: Boolean,
    onBackdropVisibilityChanged: (Boolean) -> Unit,
    onDismissed: () -> Unit,
    snackbarHostState: SnackbarHostState,
    content: @Composable (close: () -> Unit) -> Unit,
) {
    if (!visible) return
    val locked by rememberUpdatedState(dismissLocked)
    val backdropVisibilityChanged by rememberUpdatedState(onBackdropVisibilityChanged)
    // Stable lambda: rememberModalBottomSheetState keys its saver on it.
    val confirmValueChange = remember {
        { value: SheetValue ->
            val canChange = value != SheetValue.Hidden || !locked
            if (canChange && value == SheetValue.Hidden) {
                // This is the earliest common point for scrim taps, back,
                // swipes, and programmatic closes. Release the blur before
                // the sheet starts travelling instead of waiting for a later
                // snapshot observation or the completed dismissal callback.
                backdropVisibilityChanged(false)
            }
            canChange
        }
    }
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = confirmValueChange,
    )
    val dismiss = rememberSheetDismissAction(sheetState)
    val close: () -> Unit = { dismiss(onDismissed) }
    // The sheet is keyboard-blind: the Send to face pads for the keyboard
    // itself, and the review must measure against the whole window even
    // while the keyboard is still on its way out. With the keyboard in the
    // sheet's insets the full-height column grew again as the keyboard left,
    // and the bottom-anchored sheet dipped and climbed.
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
