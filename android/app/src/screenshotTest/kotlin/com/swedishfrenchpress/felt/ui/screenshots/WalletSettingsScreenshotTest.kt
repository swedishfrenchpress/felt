package com.swedishfrenchpress.felt.ui.screenshots

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.swedishfrenchpress.felt.Core.Wallet.WalletErrorMessages
import com.swedishfrenchpress.felt.ui.components.InlineNotice
import com.swedishfrenchpress.felt.ui.components.NoticeSeverity
import com.swedishfrenchpress.felt.ui.components.QrCard
import com.swedishfrenchpress.felt.ui.restore.SeedEntryCopy
import com.swedishfrenchpress.felt.ui.restore.WalletScanPhase
import com.swedishfrenchpress.felt.ui.restore.WalletScanStep
import com.swedishfrenchpress.felt.ui.settings.RescanCopy
import com.swedishfrenchpress.felt.ui.settings.ServerSavedLine
import com.swedishfrenchpress.felt.ui.theme.CashuTheme

// The wallet and Settings as iOS has them: Rescan wallet's search, the
// Server screen's "Saved", a refused seed phrase's titled notice, and the
// Receive tab's card before its address is known. Distinct viewport sizes
// keep Layoutlib from reusing a cached layer.

/** Rescan wallet, done: the balance, "Rescan complete" and Done. */
@PreviewTest
@Preview(name = "rescan-complete", widthDp = 390, heightDp = 640, showBackground = true)
@Preview(name = "rescan-complete-dark", widthDp = 390, heightDp = 641, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun rescanCompleteScreenshot() {
    ScanFrame {
        WalletScanStep(
            phase = WalletScanPhase.Done,
            doneTitle = RescanCopy.DoneTitle,
            doneSubhead = RescanCopy.doneSubhead(21_000),
            balance = 21_000,
            useBitcoinSymbol = false,
            onRetry = {},
            onDone = {},
        )
    }
}

/** Rescan wallet, when the server cannot be reached: why, and Try Again. */
@PreviewTest
@Preview(name = "rescan-failed", widthDp = 390, heightDp = 642, showBackground = true)
@Composable
fun rescanFailedScreenshot() {
    ScanFrame {
        WalletScanStep(
            phase = WalletScanPhase.Failed(WalletErrorMessages.ServerUnreachable),
            doneTitle = RescanCopy.DoneTitle,
            doneSubhead = RescanCopy.doneSubhead(0),
            balance = 0,
            useBitcoinSymbol = false,
            onRetry = {},
            onDone = {},
        )
    }
}

/** A seed phrase whose checksum fails: the title over its line, and "Saved" on the Server screen. */
@PreviewTest
@Preview(name = "settings-notices", widthDp = 390, heightDp = 200, showBackground = true)
@Preview(name = "settings-notices-dark", widthDp = 390, heightDp = 201, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun settingsNoticesScreenshot() {
    ScanFrame {
        Column(modifier = Modifier.padding(24.dp)) {
            InlineNotice(
                text = SeedEntryCopy.CHECKSUM_BODY,
                title = SeedEntryCopy.CHECKSUM_TITLE,
                severity = NoticeSeverity.Error,
            )
            ServerSavedLine()
        }
    }
}

/** The Receive tab's card before the wallet has an address: empty, with the loader. */
@PreviewTest
@Preview(name = "receive-placeholder", widthDp = 390, heightDp = 380, showBackground = true)
@Preview(name = "receive-placeholder-dark", widthDp = 390, heightDp = 381, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun receivePlaceholderScreenshot() {
    ScanFrame {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            QrCard(content = "", size = 280.dp, loading = true)
        }
    }
}

@Composable
private fun ScanFrame(content: @Composable () -> Unit) {
    CashuTheme(darkTheme = isSystemInDarkTheme()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
        ) {
            content()
        }
    }
}
