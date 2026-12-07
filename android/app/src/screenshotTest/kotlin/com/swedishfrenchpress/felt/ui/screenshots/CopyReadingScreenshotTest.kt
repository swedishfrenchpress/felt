package com.swedishfrenchpress.felt.ui.screenshots

import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.swedishfrenchpress.felt.Core.Bitcoin.AddressGrouping
import com.swedishfrenchpress.felt.ui.components.CopyButton
import com.swedishfrenchpress.felt.ui.components.GroupedAddress
import com.swedishfrenchpress.felt.ui.components.PrimaryButton
import com.swedishfrenchpress.felt.ui.components.QrCard
import com.swedishfrenchpress.felt.ui.theme.CashuTheme

// The Receive tab's copy reading (DESIGN.md §6, "Copy reading"): the code, the
// address and Copy at rest, after a copy, and one frame part-way through the
// reading. Distinct viewport sizes keep Layoutlib from reusing a cached layer.

private const val ADDRESS = "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu"

/** At rest: the plain code, the address in alternating ink, and Copy. */
@PreviewTest
@Preview(name = "copy-reading-rest", widthDp = 390, heightDp = 620, showBackground = true)
@Preview(name = "copy-reading-rest-dark", widthDp = 390, heightDp = 621, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun copyReadingRestScreenshot() {
    ReceiveFace(elapsed = null, copied = false)
}

/** The reading over: the code is the plain image again, and Copy says Copied. */
@PreviewTest
@Preview(name = "copy-reading-copied", widthDp = 390, heightDp = 622, showBackground = true)
@Preview(name = "copy-reading-copied-dark", widthDp = 390, heightDp = 623, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun copyReadingCopiedScreenshot() {
    ReceiveFace(elapsed = null, copied = true)
}

/**
 * 0.2 s in: the code's upper rows open into the vault grid's rounded cells
 * and the first groups of the address are lit, the code and the address read
 * together on one clock.
 */
@PreviewTest
@Preview(name = "copy-reading-midway", widthDp = 390, heightDp = 624, showBackground = true)
@Preview(name = "copy-reading-midway-dark", widthDp = 390, heightDp = 625, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun copyReadingMidwayScreenshot() {
    ReceiveFace(elapsed = 0.2, copied = true)
}

@Composable
private fun ReceiveFace(elapsed: Double?, copied: Boolean) {
    val groups = AddressGrouping.groups(ADDRESS).size
    CashuTheme(darkTheme = isSystemInDarkTheme()) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                modifier = Modifier.padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                QrCard(
                    content = ADDRESS,
                    size = 260.dp,
                    onCopy = {},
                    readingElapsed = { elapsed },
                    readingGroups = groups,
                )
                GroupedAddress(
                    address = ADDRESS,
                    onClick = {},
                    startsAtEdge = true,
                    readingElapsed = { elapsed },
                    modifier = Modifier.width(292.dp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CopyButton(copied = copied, onClick = {}, modifier = Modifier.weight(1f))
                    PrimaryButton(text = "Share", onClick = {}, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}
