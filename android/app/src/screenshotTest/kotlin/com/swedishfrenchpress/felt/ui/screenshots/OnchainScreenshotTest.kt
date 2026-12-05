package com.swedishfrenchpress.felt.ui.screenshots

import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.swedishfrenchpress.felt.Core.OnchainDepositStatus
import com.swedishfrenchpress.felt.ui.components.GroupedAddress
import com.swedishfrenchpress.felt.ui.components.InspectorRow
import com.swedishfrenchpress.felt.ui.components.OnchainDepositProgress
import com.swedishfrenchpress.felt.ui.send.ConfirmCautionFace
import com.swedishfrenchpress.felt.ui.theme.CashuTheme

// The on-chain faces that have no screen-level baseline: a payment arriving on
// the Receive tab, and the Send review's rows and cautions. Fixture data only.
// Distinct viewport sizes keep Layoutlib from reusing a cached layer.

/** A payment seen on the Receive tab, before and after its first block. */
@PreviewTest
@Preview(name = "deposit-pending", widthDp = 390, heightDp = 300, showBackground = true)
@Preview(name = "deposit-pending-dark", widthDp = 390, heightDp = 301, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun depositPendingScreenshot() {
    OnchainFrame {
        OnchainDepositProgress(status = OnchainDepositStatus.Pending(2_100), amountLabel = "₿2,100")
    }
}

@PreviewTest
@Preview(name = "deposit-received", widthDp = 390, heightDp = 302, showBackground = true)
@Preview(name = "deposit-received-dark", widthDp = 390, heightDp = 303, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun depositReceivedScreenshot() {
    OnchainFrame {
        OnchainDepositProgress(status = OnchainDepositStatus.Received(2_100), amountLabel = "₿2,100")
    }
}

/**
 * The Receive tab's whole address: groups of four in alternating ink, six to
 * a line, and fewer per line when the width or the text size leaves no room.
 */
@PreviewTest
@Preview(name = "grouped-address", widthDp = 390, heightDp = 160, showBackground = true)
@Preview(name = "grouped-address-dark", widthDp = 390, heightDp = 161, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "grouped-address-narrow", widthDp = 240, heightDp = 200, showBackground = true)
@Preview(name = "grouped-address-large-text", widthDp = 390, heightDp = 360, fontScale = 2f)
@Composable
fun groupedAddressScreenshot() {
    OnchainFrame {
        GroupedAddress(address = "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu", onClick = {})
    }
}

/** The Send review's four rows; the fee row is the one that can be changed. */
@PreviewTest
@Preview(name = "send-review-rows", widthDp = 390, heightDp = 320, showBackground = true)
@Preview(name = "send-review-rows-dark", widthDp = 390, heightDp = 321, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "send-review-rows-large-text", widthDp = 390, heightDp = 760, fontScale = 2f)
@Composable
fun sendReviewRowsScreenshot() {
    OnchainFrame {
        Column(Modifier.fillMaxWidth()) {
            InspectorRow(
                label = "To",
                value = "bc1qcr8t…306fyu",
                valueMonospaced = true,
                onClick = {},
                trailingIcon = Icons.Outlined.ContentCopy,
            )
            InspectorRow(label = "Amount", value = "₿2,500", valueMonospaced = true)
            InspectorRow(
                label = "Network fee",
                value = "₿1,128",
                valueMonospaced = true,
                secondaryValue = "Normal",
                editable = true,
                onClick = {},
            )
            InspectorRow(label = "Total", value = "₿3,628", valueMonospaced = true)
        }
    }
}

/** What the review says in the amount's place when it cannot go ahead. */
@PreviewTest
@Preview(name = "send-review-cautions", widthDp = 390, heightDp = 560, showBackground = true)
@Preview(name = "send-review-cautions-dark", widthDp = 390, heightDp = 561, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun sendReviewCautionsScreenshot() {
    OnchainFrame {
        Column(verticalArrangement = Arrangement.spacedBy(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            ConfirmCautionFace("Couldn't load network fees")
            ConfirmCautionFace("Not enough bitcoin to cover the network fee")
            ConfirmCautionFace("Amount is too small to send")
        }
    }
}

@Composable
private fun OnchainFrame(content: @Composable () -> Unit) {
    CashuTheme(darkTheme = isSystemInDarkTheme()) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                content()
            }
        }
    }
}
