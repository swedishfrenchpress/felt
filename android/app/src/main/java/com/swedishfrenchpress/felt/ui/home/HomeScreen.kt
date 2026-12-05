package com.swedishfrenchpress.felt.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import com.swedishfrenchpress.felt.Core.AmountDisplayText
import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.DateDisplay
import com.swedishfrenchpress.felt.Core.HomeBalanceCycle
import com.swedishfrenchpress.felt.Core.HomeBalanceStep
import com.swedishfrenchpress.felt.Core.PriceService
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.TransactionDisplay
import com.swedishfrenchpress.felt.Core.WalletHaptic
import com.swedishfrenchpress.felt.Core.WalletManager
import com.swedishfrenchpress.felt.Core.displayText
import com.swedishfrenchpress.felt.Core.displayTransactionAmount
import com.swedishfrenchpress.felt.Core.rememberWalletHaptics
import com.swedishfrenchpress.felt.Models.WalletTransaction
import com.swedishfrenchpress.felt.ui.components.Artwork
import com.swedishfrenchpress.felt.ui.components.BalanceDisplay
import com.swedishfrenchpress.felt.ui.components.EmptyState
import com.swedishfrenchpress.felt.ui.components.GhostButton
import com.swedishfrenchpress.felt.ui.components.HeroAmountMetrics
import com.swedishfrenchpress.felt.ui.components.SectionHeader
import com.swedishfrenchpress.felt.ui.components.TabTopBarHeight
import com.swedishfrenchpress.felt.ui.components.TextButtonContext
import com.swedishfrenchpress.felt.ui.components.ToolbarIcon
import com.swedishfrenchpress.felt.ui.components.TransactionRow
import com.swedishfrenchpress.felt.ui.components.TransactionRowModel
import com.swedishfrenchpress.felt.ui.components.balanceHeroHeight
import com.swedishfrenchpress.felt.ui.components.formatRelativeTimestamp
import com.swedishfrenchpress.felt.ui.components.scrollEdgeFade
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.quietSpec

internal const val PREPARING_WALLET_LABEL = "Preparing wallet…"

/** Said under the balance while the last sync could not reach the server. */
internal const val OUT_OF_DATE_NOTICE = "Couldn't reach the server. Your balance may be out of date."

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    walletManager: WalletManager,
    settingsManager: SettingsManager,
    priceService: PriceService,
    onOpenHistory: () -> Unit,
    onOpenTransaction: (WalletTransaction) -> Unit,
    onOpenSettings: () -> Unit,
    onScan: () -> Unit,
    contentPadding: PaddingValues,
    arrival: HomeArrivalCoordinator,
) {
    val walletState by walletManager.state.collectAsState()
    val settings by settingsManager.state.collectAsState()
    val priceState by priceService.state.collectAsState()
    val formatter = remember { AmountFormatter() }
    val haptics = rememberWalletHaptics()
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }

    // The balance and rows as home shows them: held while something covers
    // home, then moved in one beat by the shell's HomeArrivalCoordinator.
    val shown = arrival.shown
    val shownBalance = shown?.balance ?: walletState.balance
    val balanceDisplay = remember(shownBalance, settings, priceState) {
        formatter.displayText(
            amountSats = shownBalance,
            preferredPrimary = settings.homeBalancePrimary,
            showFiat = settings.showFiatBalance && priceState.btcPrice > 0,
            btcPrice = priceState.btcPrice,
            currencyCode = settings.bitcoinPriceCurrency,
            useBitcoinSymbol = settings.useBitcoinSymbol,
        )
    }
    // Every step of the tap cycle (bitcoin, fiat, private) gets the same
    // selection tick, fired here rather than from a state change so a price
    // that drops out never buzzes.
    val onBalanceCycle: (HomeBalanceStep) -> Unit = { next ->
        haptics.perform(WalletHaptic.Selection)
        settingsManager.applyHomeBalanceStep(next)
    }

    // The held rows, each rendered from the wallet's current copy of it; a
    // row the wallet no longer lists renders from the coordinator's cache
    // until the beat that removes it.
    val recentTransactions = remember(shown, walletState.transactions) {
        if (shown == null) {
            walletState.liveRecentRows()
        } else {
            val live = walletState.transactions.associateBy { it.id }
            shown.rows.mapNotNull { live[it.id] ?: arrival.cachedRow(it.id) }
        }
    }

    // iOS parity: MainWalletView measures the pinned header (GeometryReader +
    // PreferenceKey) and derives the scroll inset + fade mask from the measured
    // height. SubcomposeLayout measures the pinned header *before* the list is
    // composed, so the very first frame lays out with the correct inset.
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = {
            if (!refreshing) {
                refreshing = true
                scope.launch {
                    try {
                        walletManager.refresh()
                    } finally {
                        refreshing = false
                    }
                }
            }
        },
        modifier = Modifier
            .fillMaxSize()
            .testTag(UiTestTags.WalletScreen)
            .padding(contentPadding)
            // The scaffold's contentPadding already carries the status-bar inset;
            // consume it so PinnedTop's statusBarsPadding() can't double-apply.
            .consumeWindowInsets(contentPadding),
    ) {
        SubcomposeLayout(modifier = Modifier.fillMaxSize()) { constraints ->
        // Pinned top section (balance), measured first.
        val pinned = subcompose(HomeSlot.Pinned) {
            PinnedTop(
                balance = {
                    HomeBalanceHero(
                        amount = balanceDisplay,
                        hidden = settings.hideBalances,
                        onCycle = onBalanceCycle,
                        receivedDelta = arrival.receivedDelta,
                        formatter = formatter,
                        statusMessage = PREPARING_WALLET_LABEL.takeIf { !walletState.isRuntimeReady },
                    )
                },
                notice = OUT_OF_DATE_NOTICE.takeIf { walletState.isOutOfDate },
                onOpenSettings = onOpenSettings,
                onScan = onScan,
            )
        }.first().measure(constraints.copy(minHeight = 0))

        val pinnedTopPx = pinned.height
        val pinnedTopDp = pinnedTopPx.toDp()
        val viewportHeight = constraints.maxHeight.toDp()

        // Scrolling body sits behind the pinned top with a soft fade-mask at the
        // top edge so rows dissolve into the pinned region as they scroll up,
        // matching the iOS LinearGradient scroll mask.
        val body = subcompose(HomeSlot.Body) {
            val dates = DateDisplay()
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .scrollEdgeFade(top = pinnedTopDp),
                contentPadding = PaddingValues(
                    top = pinnedTopDp + CashuTheme.spacing.snug,
                    bottom = CashuTheme.spacing.section,
                ),
            ) {
                item(key = "section-header", contentType = "section-header") {
                    // Fades in with a wallet's first row instead of popping.
                    AnimatedVisibility(
                        visible = recentTransactions.isNotEmpty(),
                        enter = fadeIn(),
                        exit = fadeOut(),
                    ) {
                        SectionHeader(text = "Recent activity")
                    }
                }
                if (recentTransactions.isEmpty()) {
                    item(key = "empty", contentType = "empty") {
                        // A single quiet tray empty state, centered in the region
                        // below the pinned header, sized from the measured
                        // header, not a hardcoded height.
                        val emptyHeight = (viewportHeight - pinnedTopDp - CashuTheme.spacing.section)
                            .coerceAtLeast(EMPTY_STATE_MIN_HEIGHT)
                        EmptyState(
                            icon = Icons.Outlined.Inbox,
                            artwork = Artwork.Ball,
                            title = "No Activity Yet",
                            supporting = "Your recent payments will show up here.",
                            // Fades out as a wallet's first row fades in.
                            modifier = Modifier.animateItem().height(emptyHeight),
                        )
                    }
                } else {
                    items(
                        items = recentTransactions,
                        key = { it.id },
                        contentType = { "transaction" },
                    ) { tx ->
                        // The system list insertion when a payment lands: rows
                        // below glide down on a spring and the new row fades in
                        // where it sits. The shell's HomeArrivalCoordinator
                        // times it so it starts with the balance roll.
                        Column(modifier = Modifier.animateItem()) {
                            val amountDisplay = formatter.displayTransactionAmount(
                                amount = tx.amount,
                                preferredPrimary = settings.homeBalancePrimary,
                                showFiat = settings.showFiatBalance,
                                btcPrice = priceState.btcPrice,
                                currencyCode = settings.bitcoinPriceCurrency,
                                useBitcoinSymbol = settings.useBitcoinSymbol,
                            )
                            TransactionRow(
                                model = TransactionRowModel(
                                    transaction = tx,
                                    title = TransactionDisplay.title(tx),
                                    timestamp = formatRelativeTimestamp(tx.dateEpochMillis, dates = dates),
                                    primaryAmount = amountDisplay.primary,
                                    secondaryAmount = amountDisplay.secondary,
                                    amountHidden = settings.hideBalances,
                                ),
                                onClick = { onOpenTransaction(tx) },
                            )
                        }
                    }
                    item(key = "view-all", contentType = "view-all") {
                        Row(
                            modifier = Modifier
                                // Glides down with the rows a new payment pushes
                                // instead of snapping ahead of them.
                                .animateItem()
                                .fillMaxWidth()
                                .padding(top = CashuTheme.spacing.snug),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            // Chevron lives inside the button so the whole affordance
                            // is one touch target (iOS: text + chevron in one Button).
                            GhostButton(
                                context = TextButtonContext.Screen,
                                text = "View all",
                                onClick = onOpenHistory,
                                trailingIcon = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag(UiTestTags.WalletViewAll),
                            )
                        }
                    }
                }
            }
        }.first().measure(constraints)

            layout(constraints.maxWidth, constraints.maxHeight) {
                body.place(0, 0)
                pinned.place(0, 0)
            }
        }
    }
}

// Floor for the empty-state slot when the pinned header dominates the viewport
// (large font scales); keeps the illustration + copy visible and scrollable.
private val EMPTY_STATE_MIN_HEIGHT = 280.dp

/** SubcomposeLayout slots for the Home screen. */
private enum class HomeSlot { Pinned, Body }

@Composable
private fun PinnedTop(
    balance: @Composable () -> Unit,
    notice: String?,
    onOpenSettings: () -> Unit,
    onScan: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            // Solid background; the fade effect lives on the LazyColumn mask below
            // (rows fade as they scroll up past the pinned region).
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .padding(horizontal = CashuTheme.spacing.comfortable)
            .padding(bottom = CashuTheme.spacing.comfortable),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Wallet-level navigation affordances: settings on the leading edge,
        // scanner on the trailing edge. IconButton preserves a 48dp touch target.
        // The row is as tall as the other tabs' top bar.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(TabTopBarHeight),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onOpenSettings,
                modifier = Modifier.testTag(UiTestTags.WalletSettings),
            ) {
                ToolbarIcon(
                    imageVector = Icons.Outlined.Settings,
                    contentDescription = "Settings",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(
                onClick = onScan,
                modifier = Modifier.testTag(UiTestTags.WalletScan),
            ) {
                ToolbarIcon(
                    imageVector = Icons.Outlined.QrCodeScanner,
                    contentDescription = "Scan QR",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        // Shared with the Send tab's amount: the two numbers sit at the same
        // height, so switching tabs never moves them.
        Spacer(Modifier.height(HeroAmountMetrics.TopInset))
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(CashuTheme.spacing.snug),
        ) {
            balance()
            OutOfDateNotice(notice)
        }
    }
}

/**
 * The quiet line under the balance while the server cannot be reached. Its
 * room is always held, so the notice arriving or leaving never moves the
 * balance or the rows under it.
 */
@Composable
private fun OutOfDateNotice(text: String?) {
    val style = MaterialTheme.typography.bodySmall
    val lineHeight = with(LocalDensity.current) { style.lineHeight.toDp() }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = lineHeight)
            .semantics { liveRegion = LiveRegionMode.Polite },
        contentAlignment = Alignment.Center,
    ) {
        Crossfade(targetState = text, animationSpec = quietSpec(), label = "home-out-of-date") { notice ->
            if (notice != null) {
                Text(
                    text = notice,
                    style = style,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag(UiTestTags.WalletOutOfDate),
                )
            }
        }
    }
}

/**
 * Home's balance hero, with a fixed footprint. It is always tappable and
 * advances [HomeBalanceCycle]: bitcoin, fiat, private. The click label names
 * where the next tap goes.
 */
@Composable
private fun HomeBalanceHero(
    amount: AmountDisplayText,
    hidden: Boolean,
    onCycle: (HomeBalanceStep) -> Unit,
    receivedDelta: Long?,
    formatter: AmountFormatter,
    statusMessage: String?,
) {
    val current = HomeBalanceCycle.current(
        isHidden = hidden,
        effectivePrimary = amount.effectivePrimary,
    )
    val next = HomeBalanceCycle.next(after = current, hasFiat = HomeBalanceCycle.hasFiat(amount))
    val phrase = HomeBalanceCycle.actionPhrase(next = next, fiatText = amount.secondary)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(balanceHeroHeight()),
        contentAlignment = Alignment.Center,
    ) {
        BalanceDisplay(
            amount = if (hidden) AmountFormatter.HiddenBalance else amount,
            receivedDelta = receivedDelta?.let {
                if (hidden) AmountFormatter.HiddenDelta else "+" + formatter.formatSats(it, includeUnit = false)
            },
            statusMessage = statusMessage,
            onPrimaryClick = { onCycle(next) },
            primaryClickLabel = phrase.replaceFirstChar { it.uppercase() },
            hidden = hidden,
            primaryMaxWidth = homeBalanceMaxWidth(),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * Home's balance runs at most this share of the window's width. A short
 * balance stays at full size well inside it; a long one shrinks to fit it
 * instead of reaching the screen's edges (iOS `HomeBalanceColumn`, the same 80%).
 */
private const val HomeBalanceWidthFraction = 0.8f

@Composable
private fun homeBalanceMaxWidth(): Dp {
    val windowWidth = LocalWindowInfo.current.containerSize.width
    return with(LocalDensity.current) { windowWidth.toDp() } * HomeBalanceWidthFraction
}
