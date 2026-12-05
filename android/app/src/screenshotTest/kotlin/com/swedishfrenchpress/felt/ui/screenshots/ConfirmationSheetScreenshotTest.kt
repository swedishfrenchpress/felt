package com.swedishfrenchpress.felt.ui.screenshots

import android.content.res.Configuration
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.swedishfrenchpress.felt.ui.components.ActionConfirmationContent
import com.swedishfrenchpress.felt.ui.components.InlineNotice
import com.swedishfrenchpress.felt.ui.components.NoticeSeverity
import com.swedishfrenchpress.felt.ui.theme.CashuTheme

@PreviewTest
@Preview(name = "confirmation-light", widthDp = 390, heightDp = 380)
@Preview(name = "confirmation-dark", widthDp = 390, heightDp = 380, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "confirmation-large-text", widthDp = 320, heightDp = 720, fontScale = 2f)
@Composable
fun deleteWalletConfirmationScreenshot() {
    CashuTheme {
        Surface {
            ActionConfirmationContent(
                title = "Delete wallet?",
                message = "This deletes the wallet from this device. Make sure you have backed up your seed phrase before continuing. This cannot be undone.",
                actionLabel = "Delete",
                destructive = true,
                onConfirm = {},
                onDismiss = {},
            )
        }
    }
}

@PreviewTest
@Preview(name = "server-error-light", widthDp = 390, heightDp = 130)
@Preview(name = "server-error-dark", widthDp = 390, heightDp = 130, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun serverConnectionErrorScreenshot() {
    CashuTheme {
        Surface {
            Column(Modifier.padding(20.dp)) {
                InlineNotice(
                    text = "Couldn't reach the server. Check your connection and try again.",
                    severity = NoticeSeverity.Error,
                )
            }
        }
    }
}
