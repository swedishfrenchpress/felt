package com.swedishfrenchpress.felt.ui.history

import com.swedishfrenchpress.felt.Core.Shrincs.ShrincsVaultController
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.ui.components.BarBackButton
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Box
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.input.nestedscroll.nestedScroll
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.SettingsState
import com.swedishfrenchpress.felt.Core.DateDisplay
import com.swedishfrenchpress.felt.Core.displayTransactionAmount
import com.swedishfrenchpress.felt.Core.HistoryFilter
import com.swedishfrenchpress.felt.Core.HistorySection
import com.swedishfrenchpress.felt.Core.PriceService
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.TransactionDisplay
import com.swedishfrenchpress.felt.Core.WalletManager
import com.swedishfrenchpress.felt.Core.Shrincs.withLiquidVault
import com.swedishfrenchpress.felt.Core.Vault.VaultManager
import com.swedishfrenchpress.felt.Core.Vault.VaultMove
import com.swedishfrenchpress.felt.Core.Vault.VaultSendRule
import com.swedishfrenchpress.felt.Core.Vault.VaultState
import com.swedishfrenchpress.felt.Core.Vault.move
import com.swedishfrenchpress.felt.ui.home.hasLoadedTransactions
import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.WalletTransaction
import com.swedishfrenchpress.felt.ui.components.CashuSearchBar
import com.swedishfrenchpress.felt.ui.components.EmptyState
import com.swedishfrenchpress.felt.ui.components.IconSwap
import com.swedishfrenchpress.felt.ui.components.SectionHeader
import com.swedishfrenchpress.felt.ui.components.TabTopBar
import com.swedishfrenchpress.felt.ui.components.ToolbarIcon
import com.swedishfrenchpress.felt.ui.components.TransactionRow
import com.swedishfrenchpress.felt.ui.components.TransactionRowModel
import com.swedishfrenchpress.felt.ui.components.formatRelativeTimestamp
import com.swedishfrenchpress.felt.ui.components.formatShortRelativeTimestamp
import com.swedishfrenchpress.felt.ui.onboarding.LocalAmbientMotion
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.testing.UiTestTags

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun HistoryScreen(
    walletManager: WalletManager,
    settingsManager: SettingsManager,
    priceService: PriceService,
    onOpenTransaction: (WalletTransaction) -> Unit,
    onClose: () -> Unit,
    contentPadding: PaddingValues,
    /** Names the payments into and out of the wallet's vault as vault moves. */
    vaultManager: VaultManager? = null,
    /**
     * The Liquid vault: its payments are listed with the wallet's, and a pull
     * asks it at the same time as the wallet.
     */
    shrincsVault: ShrincsVaultController? = null,
) {
    val walletState by walletManager.state.collectAsState()
    val settings by settingsManager.state.collectAsState()
    val priceState by priceService.state.collectAsState()
    val vaultState = vaultManager?.state?.collectAsState()?.value ?: VaultState()
    val liquidTransactions = shrincsVault?.snapshot?.collectAsState()?.value?.activity?.transactions.orEmpty()
    val scope = rememberCoroutineScope()

    var filter by rememberSaveable { mutableStateOf(HistoryFilter.All) }
    var filterMenuOpen by remember { mutableStateOf(false) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var refreshing by remember { mutableStateOf(false) }
    // Opening History asks the server once, so a payment that just
    // confirmed shows without a pull.
    LaunchedEffect(walletManager) { walletManager.sync() }
    val searchFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val clock24 = DateDisplay.systemUses24HourClock
    val dates = remember(clock24) { DateDisplay() }
    val ambientMotion = LocalAmbientMotion.current
    // Keep a stable minute-level clock so scrolling or top-bar collapse does
    // not pass a fresh millisecond timestamp to HistoryTimeline every frame.
    val nowMillis by produceState(initialValue = System.currentTimeMillis(), key1 = ambientMotion) {
        if (!ambientMotion) return@produceState
        while (true) {
            delay(60_000L)
            value = System.currentTimeMillis()
        }
    }

    // Every transaction, the Liquid vault's too, newest first, filtered and searched.
    val items by remember(walletState.transactions, liquidTransactions, vaultState.moves, filter, query) {
        derivedStateOf {
            filteredHistory(walletState.transactions.withLiquidVault(liquidTransactions), filter, query, vaultState::move)
        }
    }
    val sections by remember(items, nowMillis) {
        derivedStateOf { groupHistoryItems(items, nowMillis) }
    }

    val topBarState = rememberTopAppBarState()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(state = topBarState)

    Scaffold(
        modifier = Modifier
            .testTag(UiTestTags.HistoryScreen)
            .padding(contentPadding)
            // The shell scaffold's padding already carries the status-bar inset;
            // consume it so the nested TopAppBar doesn't apply it a second time.
            .consumeWindowInsets(contentPadding)
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TabTopBar(
                title = "History",
                scrollBehavior = scrollBehavior,
                navigationIcon = {
                    BarBackButton(onClick = onClose)
                },
                actions = {
                    // Toggle search — same as iOS History toolbar Search
                    // (press again to hide; clears query on dismiss).
                    IconButton(
                        onClick = {
                            if (searching) {
                                searching = false
                                query = ""
                                keyboardController?.hide()
                            } else {
                                searching = true
                            }
                        },
                    ) {
                        ToolbarIcon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = if (searching) "Hide search" else "Search history",
                        )
                    }
                    Box {
                        IconButton(
                            onClick = { filterMenuOpen = true },
                            modifier = Modifier.semantics { stateDescription = filter.label },
                        ) {
                            // Outlined ↔ filled glyph swap animates (symbol-replace parity).
                            IconSwap(
                                icon = if (filter == HistoryFilter.All)
                                    Icons.Outlined.FilterList else Icons.Filled.FilterList,
                                contentDescription = "Filter transactions",
                                iconSize = CashuTheme.iconSizes.toolbar,
                            )
                        }
                        DropdownMenu(
                            expanded = filterMenuOpen,
                            onDismissRequest = { filterMenuOpen = false },
                            shape = MaterialTheme.shapes.large,
                        ) {
                            HistoryFilter.entries.forEach { entry ->
                                DropdownMenuItem(
                                    text = { Text(entry.label) },
                                    modifier = Modifier.semantics { selected = entry == filter },
                                    onClick = {
                                        filter = entry
                                        filterMenuOpen = false
                                    },
                                    trailingIcon = if (entry == filter) {
                                        { Icon(Icons.Outlined.Check, contentDescription = null) }
                                    } else null,
                                )
                            }
                        }
                    }
                },
            )
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                scope.launch {
                    refreshing = true
                    try {
                        // The wallet and the vault are asked at the same
                        // time: neither answer waits on the other.
                        coroutineScope {
                            launch { walletManager.refresh() }
                            launch { shrincsVault?.refresh() }
                        }
                    } finally {
                        refreshing = false
                    }
                }
            },
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            // The search field lives outside the list so it survives an
            // empty result set (searching to zero matches must not unmount
            // the field mid-typing) — iOS History search toggle parity.
            Column(modifier = Modifier.fillMaxSize()) {
                AnimatedVisibility(
                    visible = searching,
                    enter = expandVertically(spring(stiffness = Spring.StiffnessMediumLow, visibilityThreshold = IntSize.VisibilityThreshold)) + fadeIn(),
                    exit = shrinkVertically(spring(stiffness = Spring.StiffnessMediumLow, visibilityThreshold = IntSize.VisibilityThreshold)) + fadeOut(),
                ) {
                    CashuSearchBar(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                horizontal = CashuTheme.spacing.comfortable,
                                vertical = CashuTheme.spacing.snug,
                            )
                            .testTag(UiTestTags.HistorySearch)
                            .focusRequester(searchFocusRequester),
                        placeholder = "Search history",
                        // What is searched for is mostly an address, a
                        // transaction ID or an amount, which autocorrect and
                        // capitals only get wrong.
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            autoCorrectEnabled = false,
                            imeAction = ImeAction.Search,
                        ),
                        keyboardActions = KeyboardActions(
                            onSearch = { keyboardController?.hide() },
                        ),
                    )
                    // Focus + keyboard once the field is attached after the
                    // enter animation starts (iOS .searchFocused parity).
                    LaunchedEffect(Unit) {
                        delay(50)
                        searchFocusRequester.requestFocus()
                        keyboardController?.show()
                    }
                }
                if (sections.isEmpty() && !walletState.hasLoadedTransactions) {
                    // Nothing is said until the wallet's history has been
                    // read, so the empty state never shows for a beat before
                    // the rows arrive.
                    Box(Modifier.weight(1f).fillMaxWidth())
                } else if (sections.isEmpty()) {
                    HistoryEmptyState(
                        filter = filter,
                        query = query,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            // A search that finds nothing is read with the
                            // keyboard up: center in the room above it, so
                            // the picture and its title stay in view.
                            .imePadding(),
                    )
                } else {
                    val listState = rememberLazyListState()
                    // A payment that starts a new section (the day's first)
                    // lands above the old first row, and a lazy list keeps its
                    // first visible row in place, so the arrival would sit out
                    // of view above the top. While the list rests at the top,
                    // keep it there so the arrival pushes in like any other.
                    val firstKey = sections.firstOrNull()?.title
                    val previousFirstKey = remember { FirstKeyHolder(firstKey) }
                    if (firstKey != previousFirstKey.key) {
                        val atTop = Snapshot.withoutReadObservation {
                            listState.firstVisibleItemIndex == 0 &&
                                listState.firstVisibleItemScrollOffset == 0
                        }
                        if (atTop) listState.requestScrollToItem(0)
                        previousFirstKey.key = firstKey
                    }
                    // Filter switches snap the list back to the top with motion
                    // (iOS: withAnimation(.snappy) { proxy.scrollTo(first, .top) }).
                    LaunchedEffect(filter) {
                        if (listState.firstVisibleItemIndex > 0 ||
                            listState.firstVisibleItemScrollOffset > 0
                        ) {
                            listState.animateScrollToItem(0)
                        }
                    }
                    HistoryTimeline(
                        sections = sections,
                        settings = settings,
                        btcPrice = priceState.btcPrice,
                        listState = listState,
                        dates = dates,
                        nowMillis = nowMillis,
                        moveOf = vaultState::move,
                        onOpen = { tx ->
                            keyboardController?.hide()
                            onOpenTransaction(tx)
                        },
                    )
                }
            }
        }
    }
}

/**
 * History's rows under their section headers, newest first: the list itself,
 * without the screen's search, filter and refresh, so it can be drawn on its
 * own (screenshot tests).
 */
@Composable
internal fun HistoryTimeline(
    sections: List<HistorySection>,
    settings: SettingsState,
    btcPrice: Double,
    onOpen: (WalletTransaction) -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    dates: DateDisplay = DateDisplay(),
    nowMillis: Long = System.currentTimeMillis(),
    /** The vault move a row is, if it is one. */
    moveOf: (WalletTransaction) -> VaultMove? = { null },
) {
    val formatter = remember { AmountFormatter() }
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            top = CashuTheme.spacing.snug,
            bottom = CashuTheme.spacing.section,
        ),
    ) {
        sections.forEach { section ->
            item(
                key = "header-${section.title}",
                contentType = "section-header",
            ) {
                // iOS's History groups: 24 above every group's header after the first.
                SectionHeader(
                    section.title.uppercase(),
                    contentPadding = PaddingValues(
                        start = CashuTheme.spacing.loose,
                        end = CashuTheme.spacing.loose,
                        top = if (section == sections.first()) CashuTheme.spacing.comfortable else CashuTheme.spacing.section,
                        bottom = 14.dp,
                    ),
                )
            }
            items(
                items = section.transactions,
                key = { it.id },
                contentType = { "transaction" },
            ) { tx ->
                // Spring-animated placement on filter/search changes.
                Column(modifier = Modifier.animateItem()) {
                    val amountDisplay = formatter.displayTransactionAmount(
                        amount = tx.amount,
                        preferredPrimary = settings.homeBalancePrimary,
                        showFiat = settings.showFiatBalance,
                        btcPrice = btcPrice,
                        currencyCode = settings.bitcoinPriceCurrency,
                        useBitcoinSymbol = settings.useBitcoinSymbol,
                    )
                    val move = moveOf(tx)
                    TransactionRow(
                        model = TransactionRowModel(
                            transaction = tx,
                            title = TransactionDisplay.title(tx, move),
                            vaultMove = move,
                            timestamp = formatRelativeTimestamp(tx.dateEpochMillis, nowMillis = nowMillis, dates = dates),
                            shortTimestamp = formatShortRelativeTimestamp(tx.dateEpochMillis, nowMillis = nowMillis, dates = dates),
                            primaryAmount = amountDisplay.primary,
                            secondaryAmount = amountDisplay.secondary,
                            holdsSecondaryLine = settings.showFiatBalance,
                            amountHidden = settings.hideBalances,
                        ),
                        onClick = { onOpen(tx) },
                        modifier = Modifier.testTag(UiTestTags.transactionRow(tx.id)),
                    )
                }
            }
        }
    }
}

@Composable
internal fun HistoryEmptyState(
    filter: HistoryFilter,
    query: String,
    modifier: Modifier = Modifier,
) {
    val (icon, title, supporting) = when {
        query.isNotBlank() -> Triple(
            Icons.Outlined.Search,
            "No Results",
            "No activity matches \"${historySearchEcho(query)}\".",
        )
        filter != HistoryFilter.All -> Triple(
            Icons.Outlined.FilterList,
            "Nothing Here",
            "No transactions match this filter.",
        )
        else -> Triple(
            Icons.Outlined.History,
            "No Activity Yet",
            "Your first payment will show up here.",
        )
    }
    EmptyState(
        icon = icon,
        title = title,
        supporting = supporting,
        modifier = modifier,
    )
}

/**
 * The query as the empty state repeats it. A pasted address or transaction ID
 * has nowhere to break, so the line would wrap it anywhere; it is cut in the
 * middle instead, as the app shows these everywhere.
 */
internal fun historySearchEcho(query: String): String {
    val trimmed = query.trim()
    if (trimmed.any { it.isWhitespace() }) return trimmed
    return TransactionDisplay.middleTruncated(trimmed)
}

/** The first section seen last composition, without being state. */
private class FirstKeyHolder(var key: String?)

/**
 * History's rows: every transaction, newest first, narrowed by [filter] and
 * by a search for the title, the amount, the address or the transaction ID.
 * A vault move ([moveOf]) is found by its own title, and by the vault's name,
 * "Quantum vault" (iOS `HistorySearch`).
 */
internal fun filteredHistory(
    transactions: List<WalletTransaction>,
    filter: HistoryFilter,
    query: String,
    moveOf: (WalletTransaction) -> VaultMove? = { null },
): List<WalletTransaction> {
    val filtered = transactions
        // History rows are keyed by id; a repeated id would crash the list.
        .distinctBy { it.id }
        .filter { tx ->
            when (filter) {
                HistoryFilter.All -> true
                HistoryFilter.Pending -> tx.status == TransactionStatus.Pending
                HistoryFilter.Completed -> tx.status == TransactionStatus.Completed
            }
        }
        .sortedByDescending { it.dateEpochMillis }
    val normalizedQuery = query.trim()
    if (normalizedQuery.isEmpty()) return filtered
    return filtered.filter { tx ->
        val move = moveOf(tx)
        TransactionDisplay.title(tx, move).contains(normalizedQuery, ignoreCase = true) ||
            (move != null && VaultSendRule.RECIPIENT.contains(normalizedQuery, ignoreCase = true)) ||
            tx.amount.toString().contains(normalizedQuery) ||
            tx.address?.contains(normalizedQuery, ignoreCase = true) == true ||
            tx.id.contains(normalizedQuery, ignoreCase = true)
    }
}

internal fun groupHistoryItems(
    items: List<WalletTransaction>,
    nowEpochMillis: Long,
    /** Whose week it is: "This Week" starts on the locale's first day, Sunday in the US (iOS `Calendar.current`). */
    locale: java.util.Locale = java.util.Locale.getDefault(),
): List<HistorySection> {
    if (items.isEmpty()) return emptyList()
    val zone = java.time.ZoneId.systemDefault()
    val today = java.time.Instant.ofEpochMilli(nowEpochMillis).atZone(zone).toLocalDate()
    val yesterday = today.minusDays(1)
    val firstDay = java.time.temporal.WeekFields.of(locale).firstDayOfWeek
    val weekStart = today.with(java.time.temporal.TemporalAdjusters.previousOrSame(firstDay))
    val monthStart = today.withDayOfMonth(1)
    val buckets = linkedMapOf(
        "Today" to mutableListOf<WalletTransaction>(),
        "Yesterday" to mutableListOf(),
        "This Week" to mutableListOf(),
        "This Month" to mutableListOf(),
        "Earlier" to mutableListOf(),
    )
    items.forEach { item ->
        val d = java.time.Instant.ofEpochMilli(item.dateEpochMillis).atZone(zone).toLocalDate()
        val key = when {
            d == today -> "Today"
            d == yesterday -> "Yesterday"
            !d.isBefore(weekStart) -> "This Week"
            !d.isBefore(monthStart) -> "This Month"
            else -> "Earlier"
        }
        buckets.getValue(key).add(item)
    }
    return buckets.mapNotNull { (title, list) ->
        list.takeIf { it.isNotEmpty() }?.let { HistorySection(title, it) }
    }
}
