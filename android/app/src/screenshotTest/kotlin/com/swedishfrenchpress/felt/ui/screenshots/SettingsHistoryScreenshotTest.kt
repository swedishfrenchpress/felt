package com.swedishfrenchpress.felt.ui.screenshots

import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.swedishfrenchpress.felt.Core.DateDisplay
import com.swedishfrenchpress.felt.Core.HistoryFilter
import com.swedishfrenchpress.felt.Core.SettingsState
import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction
import com.swedishfrenchpress.felt.ui.components.TabTopBar
import com.swedishfrenchpress.felt.ui.components.ToolbarIcon
import com.swedishfrenchpress.felt.ui.history.HistoryEmptyState
import com.swedishfrenchpress.felt.ui.history.HistoryTimeline
import com.swedishfrenchpress.felt.ui.history.groupHistoryItems
import com.swedishfrenchpress.felt.ui.settings.SettingsList
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Locale

// Settings and History as the iPhone catalog shows them (cat-settings,
// cat-history), with fixture data and a fixed clock, light and dark. Distinct
// viewport sizes keep Layoutlib from reusing a cached layer.

/** Settings: the Theme and Network rows show the chooser's up-and-down chevron. */
@PreviewTest
@Preview(name = "settings", widthDp = 390, heightDp = 860, showBackground = true)
@Preview(name = "settings-dark", widthDp = 390, heightDp = 861, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun settingsScreenshot() {
    TabFrame(title = "Settings") { modifier ->
        SettingsList(
            settings = SettingsState(useBitcoinSymbol = false),
            deleting = false,
            onTheme = {},
            onCurrency = {},
            onUseBitcoinSymbol = {},
            onOpenBackupRestore = {},
            onAppIcon = {},
            onNotifications = {},
            onAppLock = {},
            onOpenServer = {},
            onNetwork = {},
            onOpenLicenses = {},
            onDelete = {},
            modifier = modifier,
        )
    }
}

/** History: two payments on their way today, one received yesterday, two earlier this month. */
@PreviewTest
@Preview(name = "history", widthDp = 390, heightDp = 760, showBackground = true)
@Preview(name = "history-dark", widthDp = 390, heightDp = 761, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun historyScreenshot() {
    val transactions = listOf(
        payment("receiving", 50_000, TransactionType.Incoming, TransactionStatus.Pending, at(7, 9, 20)),
        payment("sending", 12_400, TransactionType.Outgoing, TransactionStatus.Pending, at(7, 8, 5)),
        payment("received", 87_400, TransactionType.Incoming, TransactionStatus.Completed, at(6, 5, 0)),
        payment("sent", 21_000, TransactionType.Outgoing, TransactionStatus.Completed, at(5, 14, 0)),
        payment("self", 30_000, TransactionType.Outgoing, TransactionStatus.Completed, at(4, 10, 0), self = true),
    )
    TabFrame(title = "History", historyActions = true) { modifier ->
        HistoryTimeline(
            sections = groupHistoryItems(transactions, Now),
            settings = SettingsState(useBitcoinSymbol = false),
            btcPrice = 0.0,
            onOpen = {},
            dates = FixtureDates,
            nowMillis = Now,
            modifier = modifier,
        )
    }
}

/** The empty states History shows: nothing yet, a search with no results, a filter with no matches. */
@PreviewTest
@Preview(name = "history-empty", widthDp = 390, heightDp = 900, showBackground = true)
@Preview(name = "history-empty-dark", widthDp = 390, heightDp = 901, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun historyEmptyScreenshot() {
    CashuTheme(darkTheme = isSystemInDarkTheme()) {
        androidx.compose.material3.Surface(color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize()) {
                HistoryEmptyState(filter = HistoryFilter.All, query = "", modifier = Modifier.weight(1f))
                HistoryEmptyState(
                    filter = HistoryFilter.All,
                    query = "bc1p5cyxnuxmeuwuvkwfem96lqzszd02n6xdcjrs20cac6yqjjwudpxqkedrcr",
                    modifier = Modifier.weight(1f),
                )
                HistoryEmptyState(filter = HistoryFilter.Pending, query = "", modifier = Modifier.weight(1f))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TabFrame(
    title: String,
    historyActions: Boolean = false,
    content: @Composable (Modifier) -> Unit,
) {
    CashuTheme(darkTheme = isSystemInDarkTheme()) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TabTopBar(
                    title = title,
                    scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(),
                    actions = {
                        if (historyActions) {
                            IconButton(onClick = {}) { ToolbarIcon(Icons.Outlined.Search, contentDescription = "Search history") }
                            IconButton(onClick = {}) { ToolbarIcon(Icons.Outlined.FilterList, contentDescription = "Filter transactions") }
                        }
                    },
                )
            },
        ) { padding ->
            content(Modifier.padding(padding))
        }
    }
}

/** 7 December 2026, 09:41 UTC, the catalog's clock. */
private val Now = at(7, 9, 41)

private val FixtureDates = DateDisplay(locale = Locale.UK, uses24HourClock = true, zone = ZoneOffset.UTC)

private fun at(day: Int, hour: Int, minute: Int): Long =
    LocalDateTime.of(2026, 12, day, hour, minute).toInstant(ZoneOffset.UTC).toEpochMilli()

private fun payment(
    id: String,
    amount: Long,
    type: TransactionType,
    status: TransactionStatus,
    date: Long,
    self: Boolean = false,
) = WalletTransaction(
    id = id.padEnd(64, '0'),
    amount = amount,
    type = type,
    dateEpochMillis = date,
    status = status,
    isSelfTransfer = self,
)
