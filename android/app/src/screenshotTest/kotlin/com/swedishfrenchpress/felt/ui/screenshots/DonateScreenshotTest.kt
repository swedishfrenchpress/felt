package com.swedishfrenchpress.felt.ui.screenshots

import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.swedishfrenchpress.felt.ui.components.BarBackButton
import com.swedishfrenchpress.felt.ui.components.BarTitle
import com.swedishfrenchpress.felt.ui.components.compactTopBarHeight
import com.swedishfrenchpress.felt.ui.settings.BitcoinDonationWay
import com.swedishfrenchpress.felt.ui.settings.DonateContent
import com.swedishfrenchpress.felt.ui.settings.DonationCoin
import com.swedishfrenchpress.felt.ui.theme.FeltTheme

@PreviewTest
@Preview(name = "donate-btc", widthDp = 390, heightDp = 820, showBackground = true)
@Preview(name = "donate-btc-dark", widthDp = 390, heightDp = 821, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun donateBitcoinScreenshot() {
    DonateFrame(
        coin = DonationCoin.Bitcoin,
        way = BitcoinDonationWay.OnChain,
    )
}

@PreviewTest
@Preview(name = "donate-xmr", widthDp = 390, heightDp = 822, showBackground = true)
@Preview(name = "donate-xmr-dark", widthDp = 390, heightDp = 823, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun donateMoneroScreenshot() {
    DonateFrame(
        coin = DonationCoin.Monero,
        way = BitcoinDonationWay.OnChain,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DonateFrame(
    coin: DonationCoin,
    way: BitcoinDonationWay,
) {
    FeltTheme(darkTheme = isSystemInDarkTheme()) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                CenterAlignedTopAppBar(
                    expandedHeight = compactTopBarHeight(),
                    title = { BarTitle("Donate") },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                    ),
                    navigationIcon = {
                        BarBackButton(onClick = {})
                    },
                )
            },
        ) { padding ->
            DonateContent(
                selectedCoin = coin,
                selectedBitcoinWay = way,
                copied = false,
                readingElapsed = { null },
                readingGroups = 0,
                onSelectCoin = {},
                onSelectBitcoinWay = {},
                onCopy = {},
                onOpenFiat = {},
                modifier = Modifier.padding(padding),
            )
        }
    }
}
