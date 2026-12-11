package com.swedishfrenchpress.felt.ui.vault

import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.swedishfrenchpress.felt.Core.SampleActivity
import com.swedishfrenchpress.felt.ui.theme.CashuTheme

// The Liquid vault on Bitcoin's main network, moved through SideSwap (iOS
// `ShrincsVaultView` with a mainnet controller). Made-up states; distinct
// viewport sizes keep Layoutlib from reusing a cached layer.

@PreviewTest
@Preview(name = "shrincs-mainnet-receive", widthDp = 390, heightDp = 860, showBackground = true)
@Composable
fun shrincsMainnetReceiveScreenshot() {
    Frame { ShrincsMainnetSampleView(ShrincsMainnetSamples.sample(SampleActivity.Empty)) }
}

@PreviewTest
@Preview(name = "shrincs-mainnet-moving-in", widthDp = 390, heightDp = 861, showBackground = true)
@Composable
fun shrincsMainnetMovingInScreenshot() {
    Frame { ShrincsMainnetSampleView(ShrincsMainnetSamples.sample(SampleActivity.One)) }
}

@PreviewTest
@Preview(name = "shrincs-mainnet-protected", widthDp = 390, heightDp = 862, showBackground = true)
@Composable
fun shrincsMainnetProtectedScreenshot() {
    Frame { ShrincsMainnetSampleView(ShrincsMainnetSamples.sample(SampleActivity.Demo)) }
}

@PreviewTest
@Preview(name = "shrincs-mainnet-sending", widthDp = 390, heightDp = 1700, showBackground = true)
@Preview(name = "shrincs-mainnet-sending-dark", widthDp = 390, heightDp = 1701, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun shrincsMainnetSendingScreenshot() {
    Frame { ShrincsMainnetSampleView(ShrincsMainnetSamples.sample(SampleActivity.Huge)) }
}

@PreviewTest
@Preview(name = "shrincs-mainnet-late", widthDp = 390, heightDp = 1300, showBackground = true)
@Composable
fun shrincsMainnetLateScreenshot() {
    Frame { ShrincsMainnetSampleView(ShrincsMainnetSamples.sample(SampleActivity.Worst)) }
}

@PreviewTest
@Preview(name = "shrincs-mainnet-back", widthDp = 390, heightDp = 1000, showBackground = true)
@Composable
fun shrincsMainnetBackScreenshot() {
    Frame { ShrincsMainnetSampleView(ShrincsMainnetSamples.Sample(ShrincsMainnetSamples.backInTheWallet())) }
}

@PreviewTest
@Preview(name = "shrincs-timeline-sideswap", widthDp = 390, heightDp = 2000, showBackground = true)
@Preview(name = "shrincs-timeline-sideswap-dark", widthDp = 390, heightDp = 2001, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun shrincsTimelineSideSwapScreenshot() {
    Frame {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            val now = System.currentTimeMillis()
            ShrincsMainnetSamples.timelines(now).forEach { sample ->
                ShrincsMoveTimelineCard(
                    timeline = sample.timeline,
                    check = if (sample.timeline.seenAt == null) null else ShrincsSamples.check(SampleActivity.Demo),
                    lastBlockMillis = now - 25_000,
                    isLive = sample.live,
                    network = sample.timeline.network,
                )
            }
        }
    }
}

@Composable
private fun Frame(content: @Composable () -> Unit) {
    CashuTheme(darkTheme = isSystemInDarkTheme()) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) { content() }
        }
    }
}
