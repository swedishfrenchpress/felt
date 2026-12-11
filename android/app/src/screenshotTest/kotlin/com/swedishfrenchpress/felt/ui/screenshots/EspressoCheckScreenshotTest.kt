package com.swedishfrenchpress.felt.ui.screenshots

import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.swedishfrenchpress.felt.Core.DateDisplay
import java.time.ZoneOffset
import java.util.Locale
import com.swedishfrenchpress.felt.Core.Vault.EspressoCheck
import com.swedishfrenchpress.felt.Core.Vault.EspressoChecks
import com.swedishfrenchpress.felt.Core.Vault.EspressoIndex
import com.swedishfrenchpress.felt.Core.Vault.EspressoOutcome
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.vault.EspressoCheckSection

// Espresso's check in each of its states (DESIGN.md, "Espresso's check"),
// against the iPhone's `vault-espresso` catalog page. Distinct viewport sizes
// keep Layoutlib from reusing a cached layer.

private const val SPEND = "4b1f09c2e7a35d6810f2c4b9a7e06d13c58b2f7a9e41d0c63b85f27e19ad04c7"
private const val FUNDING = "c81d3a5f02b9e47c6d10a83f5e27b94c1d06f8a2e53b7c90d41e6a28f7b3c05e"

/** When the list was written, and the clock the stills are drawn at: seven hours later. */
private const val UPDATED_MILLIS = 1_796_590_735_000L
private const val NOW_MILLIS = UPDATED_MILLIS + 7 * 60 * 60 * 1000L

/** Modelled on a real level-80 entry in Espresso's list, with made-up transactions (the iPhone's sample). */
private fun sampleCheck(relay: Boolean = true, ok: Boolean = true, checks: String? = null): EspressoCheck {
    val spendChecks = checks
        ?: """{"script_hash":true,"relay":$relay,"model":true,"consensus":true,"rebuilt":true,"arrangements":true,"t_lengths":true}"""
    val json = """
    {"version":1,"chain":"main","updated":1796590735,"start_height":978243,
     "tip":{"height":979065,"hash":"00000000000000000001d38d31a10e7f27be4b6c49efa19b455b971c82ab6620"},
     "entries":[
      {"id":"c81d:funding:0","txid":"$FUNDING","kind":"funding","n":0,
       "mode":"segwit","layout":"p2wsh-pins","level":80,"height":978925,"position":442,"time":1796570412,
       "block_hash":"000000000000000000017f3be0a95c2d84e61b7f09ac3d52e8b4f10c6a97d2b5",
       "miner":{"tag":"Mined by AntPool","pool":"AntPool"},"fee":312,"vsize":189,"fee_rate":1.65,"value":50000,
       "spent_by":{"txid":"$SPEND","input":0,"height":978931},
       "derived":true,"details":{},"checks":{"script_hash":true},"ok":true},
      {"id":"4b1f:spend:0","txid":"$SPEND","kind":"spend","n":0,
       "mode":"segwit","layout":"p2wsh-pins","level":80,"D":[56,59,59,59,59,59,59,59,59],"forgery_bits":80.09,
       "script_bytes":1985,"script_ops":201,"script_sha256":"7d02c4e9a1b85f36e0d94c7b12a8f5e39c60b1d47e2a83f95c0d6b18e47a2f3c",
       "height":978931,"block_hash":"00000000000000000000a41f7c2e9b5d38016fe4c92b7a05d1e3f86b2c49d0e7","position":1277,
       "time":1796574120,"miner":{"tag":"/f2pool/m","pool":"F2Pool"},"fee":2120,"vsize":1060,"fee_rate":2.0,
       "value":50000,"out_value":47880,"funding":{"txid":"$FUNDING","vout":0,"height":978925},
       "checks":$spendChecks,
       "ok":$ok,"details":{"witness_items":51,"witness_bytes":3854,"model":"accepted","arrangements":120,"cutoff":120,
       "forgery_bits_spend":80.09,"t_lengths":[56,59,59,59,59,59,59,59,59]}}
     ],"mempool":[]}
    """
    val outcome = EspressoIndex.decode(json).outcome(SPEND, FUNDING, 978_931)
    return (outcome as EspressoOutcome.Listed).check
}

@Composable
private fun Section(state: EspressoChecks.State, open: Boolean = true, isLooking: Boolean = false, stats: Boolean = false) {
    EspressoCheckSection(
        state = state,
        useBitcoinSymbol = false,
        isLooking = isLooking,
        startsOpen = open,
        statsStartOpen = stats,
        // Block times in one zone and clock, whatever the computer drawing them.
        dates = DateDisplay(locale = Locale.US, uses24HourClock = false, zone = ZoneOffset.UTC),
        nowMillis = { NOW_MILLIS },
    )
}

/** Passed all 7 checks: closed, with the glow at 45%, and open, tinted cream. */
@PreviewTest
@Preview(name = "espresso-passed", widthDp = 390, heightDp = 1500, showBackground = true)
@Preview(name = "espresso-passed-dark", widthDp = 390, heightDp = 1501, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun espressoPassedScreenshot() {
    Frame {
        val check = sampleCheck()
        Section(EspressoChecks.State.Checked(check), open = false)
        Section(EspressoChecks.State.Checked(check))
    }
}

/** Statistics for nerds, open: everything the list holds, codes in the mono face. */
@PreviewTest
@Preview(name = "espresso-nerd-stats", widthDp = 390, heightDp = 2900, showBackground = true)
@Preview(name = "espresso-nerd-stats-dark", widthDp = 390, heightDp = 2901, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun espressoNerdStatsScreenshot() {
    Frame {
        Section(EspressoChecks.State.Checked(sampleCheck()), stats = true)
    }
}

/** Before the spend is found: waiting for its block, and reading the list. */
@PreviewTest
@Preview(name = "espresso-waiting", widthDp = 390, heightDp = 1100, showBackground = true)
@Preview(name = "espresso-waiting-dark", widthDp = 390, heightDp = 1101, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun espressoWaitingScreenshot() {
    Frame {
        Section(EspressoChecks.State.WaitingForBlock)
        Section(EspressoChecks.State.Looking)
    }
}

/** Not found: not on their list yet (looked a minute ago, looking again), and the other two lines, closed. */
@PreviewTest
@Preview(name = "espresso-not-listed", widthDp = 390, heightDp = 900, showBackground = true)
@Preview(name = "espresso-not-listed-dark", widthDp = 390, heightDp = 901, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun espressoNotListedScreenshot() {
    Frame {
        Section(
            EspressoChecks.State.NotListed(lookedAtMillis = NOW_MILLIS - 60_000L, scannedPast = false, unreachable = false),
            isLooking = true,
        )
        Section(
            EspressoChecks.State.NotListed(lookedAtMillis = NOW_MILLIS, scannedPast = true, unreachable = false),
            open = false,
        )
        Section(
            EspressoChecks.State.NotListed(lookedAtMillis = NOW_MILLIS, scannedPast = false, unreachable = true),
            open = false,
        )
    }
}

/** The list could not be read: what it says open, with Look again. */
@PreviewTest
@Preview(name = "espresso-unreachable", widthDp = 390, heightDp = 700, showBackground = true)
@Preview(name = "espresso-unreachable-dark", widthDp = 390, heightDp = 701, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun espressoUnreachableScreenshot() {
    Frame {
        Section(EspressoChecks.State.NotListed(lookedAtMillis = NOW_MILLIS, scannedPast = false, unreachable = true))
    }
}

/** A check that did not pass, in red with no glow, and checks felt cannot read, with no glow either. */
@PreviewTest
@Preview(name = "espresso-failed", widthDp = 390, heightDp = 1400, showBackground = true)
@Preview(name = "espresso-failed-dark", widthDp = 390, heightDp = 1401, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun espressoFailedScreenshot() {
    Frame {
        Section(EspressoChecks.State.Checked(sampleCheck(relay = false)))
        Section(EspressoChecks.State.Checked(sampleCheck(checks = """[{"name":"consensus","ok":true}]""")), open = false)
    }
}

@Composable
private fun Frame(content: @Composable () -> Unit) {
    CashuTheme(darkTheme = isSystemInDarkTheme()) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                content()
            }
        }
    }
}
