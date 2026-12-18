package com.swedishfrenchpress.felt.ui.home

import com.swedishfrenchpress.felt.ui.components.SignetMarkSize
import com.swedishfrenchpress.felt.ui.components.SignetMark
import com.swedishfrenchpress.felt.ui.components.LocalWalletNetwork
import com.swedishfrenchpress.felt.ui.theme.quietSpec
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.CropFree
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.swedishfrenchpress.felt.Core.AmountDisplayText
import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.DateDisplay
import com.swedishfrenchpress.felt.Core.HomeBalanceCycle
import com.swedishfrenchpress.felt.Core.HomeBalanceStep
import com.swedishfrenchpress.felt.Core.PriceService
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.TransactionDisplay
import com.swedishfrenchpress.felt.Core.Vault.VaultManager
import com.swedishfrenchpress.felt.Core.Vault.move
import com.swedishfrenchpress.felt.Core.WalletHaptic
import com.swedishfrenchpress.felt.Core.WalletManager
import com.swedishfrenchpress.felt.Core.displayText
import com.swedishfrenchpress.felt.Core.displayTransactionAmount
import com.swedishfrenchpress.felt.Core.rememberWalletHaptics
import com.swedishfrenchpress.felt.Models.WalletTransaction
import com.swedishfrenchpress.felt.ui.components.BalanceDisplay
import com.swedishfrenchpress.felt.ui.components.GhostButton
import com.swedishfrenchpress.felt.ui.components.HeroAmountMetrics
import com.swedishfrenchpress.felt.ui.components.SectionHeader
import com.swedishfrenchpress.felt.ui.components.TabTopBarHeight
import com.swedishfrenchpress.felt.ui.components.TextButtonContext
import com.swedishfrenchpress.felt.ui.components.ToolbarIcon
import com.swedishfrenchpress.felt.ui.components.TransactionRow
import com.swedishfrenchpress.felt.ui.components.TransactionRowModel
import com.swedishfrenchpress.felt.ui.components.WalletStartupFailureNotice
import com.swedishfrenchpress.felt.ui.components.balanceHeroHeight
import com.swedishfrenchpress.felt.ui.components.formatRelativeTimestamp
import com.swedishfrenchpress.felt.ui.components.formatShortRelativeTimestamp
import com.swedishfrenchpress.felt.ui.components.scrollEdgeFade
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import com.swedishfrenchpress.felt.ui.theme.FeltMotion
import com.swedishfrenchpress.felt.ui.theme.FeltTheme
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import com.swedishfrenchpress.felt.ui.vault.VaultRow

internal const val PREPARING_WALLET_LABEL = "Preparing wallet…"
internal const val SCANNING_ACTIVITY_LABEL = "Scanning for activity…"
internal const val SCANNING_ACTIVITY_SPOKEN = "Scanning for activity"
private const val SCANNING_SHOW_DELAY_MS = 400L

/**
 * What the line under the balance says while the server cannot be reached.
 * Short enough for one line; TalkBack gets the whole thought.
 */
internal const val SERVER_NOTICE = "Couldn't reach the server"
internal const val SERVER_NOTICE_SPOKEN = "Couldn't reach the server. Your balance may be out of date."

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    walletManager: WalletManager,
    vaultManager: VaultManager,
    settingsManager: SettingsManager,
    priceService: PriceService,
    onOpenHistory: () -> Unit,
    onOpenTransaction: (WalletTransaction) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenVault: () -> Unit,
    onScan: () -> Unit,
    contentPadding: PaddingValues,
    arrival: HomeArrivalCoordinator,
) {
    val walletState by walletManager.state.collectAsState()
    val settings by settingsManager.state.collectAsState()
    val priceState by priceService.state.collectAsState()
    val vaultState by vaultManager.state.collectAsState()
    val shownVault = vaultState.status
    val formatter = remember { AmountFormatter() }
    val haptics = rememberWalletHaptics()
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }

    // Always there once the wallet is open, so the vault can be found before
    // the wallet holds anything to put in it.
    // `measured` is the copy measured for the room below it, never placed:
    // it carries no test tag, so tests find the one row in the list.
    //
    // A saved wallet's rows are on screen from the cache before the wallet
    // has opened. The vault's room is kept above them from that first frame,
    // and the row fades in where it stands once the wallet is ready, so the
    // rows never move down to make room for it.
    val vaultReady = walletState.isRuntimeReady
    // A saved wallet that could not be opened is said here, with Try Again,
    // in the vault's place, as iOS says it on Home. Nothing under it can be
    // trusted until the wallet opens.
    val startupFailure = (walletState.homeWalletOpening as? HomeWalletOpening.Failed)?.failure
    var retryingStartup by remember { mutableStateOf(false) }
    val retryStartup: () -> Unit = {
        if (!retryingStartup) {
            retryingStartup = true
            scope.launch {
                try {
                    walletManager.initialize()
                } finally {
                    retryingStartup = false
                }
            }
        }
    }
    val vaultAlpha by animateFloatAsState(
        targetValue = if (vaultReady) 1f else 0f,
        animationSpec = quietSpec(),
        label = "vault-section",
    )
    // SHRINCSnet has no vault: its coins are locked by SHRINCS instead, so
    // there is no row, and no room kept for one.
    val vaultSection: (@Composable (measured: Boolean) -> Unit)? = if (
        walletState.network.hasVault &&
        (vaultReady || (!walletState.needsOnboarding && startupFailure == null))
    ) {
        { measured ->
            Column(
                modifier = if (vaultReady) {
                    Modifier.graphicsLayer { alpha = vaultAlpha }
                } else {
                    Modifier.graphicsLayer { alpha = 0f }.clearAndSetSemantics {}
                },
            ) {
                SectionHeader(text = "Vault")
                VaultRow(
                    status = shownVault,
                    amount = shownVault?.let { formatter.formatWalletSats(it.amount, settings.useBitcoinSymbol) },
                    amountHidden = settings.hideBalances,
                    onClick = {
                        if (vaultReady) {
                            haptics.perform(WalletHaptic.Selection)
                            onOpenVault()
                        }
                    },
                    modifier = if (measured || !vaultReady) Modifier else Modifier.testTag(UiTestTags.WalletVaultRow),
                )
            }
        }
    } else {
        null
    }
    val failureSection: (@Composable (measured: Boolean) -> Unit)? = startupFailure?.let { failure ->
        { measured ->
            WalletStartupFailureNotice(
                failure = failure,
                retrying = retryingStartup,
                onRetry = retryStartup,
                retryTestTag = UiTestTags.WalletRetryStartup.takeUnless { measured },
                modifier = Modifier
                    .then(if (measured) Modifier else Modifier.testTag(UiTestTags.WalletErrorNotice))
                    .padding(horizontal = FeltTheme.spacing.loose)
                    .padding(top = FeltTheme.spacing.snug),
            )
        }
    }
    // The list's first item: the vault, or why the wallet did not open.
    val topSection = vaultSection ?: failureSection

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
                        // Said in the line the balance already keeps for
                        // what there is to say about it, so its coming and
                        // going moves nothing. The last known balance and
                        // history stay on screen.
                        status = when {
                            walletState.homeWalletOpening == HomeWalletOpening.Opening ->
                                HomeBalanceStatus(PREPARING_WALLET_LABEL)
                            walletState.isOutOfDate -> HomeBalanceStatus(
                                text = SERVER_NOTICE,
                                spoken = SERVER_NOTICE_SPOKEN,
                                testTag = UiTestTags.WalletOutOfDate,
                            )
                            else -> null
                        },
                    )
                },
                onOpenSettings = onOpenSettings,
                onScan = onScan,
            )
        }.first().measure(constraints.copy(minHeight = 0))

        val pinnedTopPx = pinned.height
        val pinnedTopDp = pinnedTopPx.toDp()
        val viewportHeight = constraints.maxHeight.toDp()
        // Only measure the vault section when the empty state needs the room
        // left under it; skipping this subcomposition when rows exist avoids
        // double-composing VaultRow on every layout pass.
        val vaultSectionDp = if (recentTransactions.isEmpty() && topSection != null) {
            subcompose(HomeSlot.VaultMeasure) { Box(Modifier.clearAndSetSemantics {}) { topSection(true) } }.first()
                .measure(constraints.copy(minHeight = 0)).height.toDp()
        } else {
            0.dp
        }

        // Scrolling body sits behind the pinned top with a soft fade-mask at the
        // top edge so rows dissolve into the pinned region as they scroll up,
        // matching the iOS LinearGradient scroll mask.
        val body = subcompose(HomeSlot.Body) {
            val clock24 = DateDisplay.systemUses24HourClock
            val dates = remember(clock24) { DateDisplay() }
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .scrollEdgeFade(top = pinnedTopDp),
                contentPadding = PaddingValues(
                    // iOS's 8 above the vault.
                    top = pinnedTopDp + FeltTheme.spacing.snug,
                    bottom = FeltTheme.spacing.section,
                ),
            ) {
                // Always the list's first item, empty until the wallet is
                // open: a vault row arriving above the rows would otherwise
                // push them down and leave the list scrolled past its header.
                item(key = "vault", contentType = "vault") { topSection?.invoke(false) }
                if (recentTransactions.isNotEmpty()) {
                    // Its own item, there at its full height in the frame
                    // the rows arrive in, fading in with them. Inside an
                    // AnimatedVisibility it took its height a frame late and
                    // the rows under it slid down on a cold start.
                    item(key = "section-header", contentType = "section-header") {
                        // 8 above it, as iOS's recent list has.
                        SectionHeader(text = "Recent activity", modifier = Modifier.animateItem().padding(top = FeltTheme.spacing.snug))
                    }
                }
                if (recentTransactions.isEmpty()) {
                    item(key = "empty", contentType = "empty") {
                        // Centered in the region below the pinned header,
                        // sized from the measured header, not a hardcoded height.
                        val emptyHeight =
                            (viewportHeight - pinnedTopDp - vaultSectionDp - FeltTheme.spacing.section)
                                .coerceAtLeast(EMPTY_STATE_MIN_HEIGHT)
                        val reducedMotion = rememberReducedMotion()
                        val emptySlot = when {
                            walletState.isScanningHistory -> HomeEmptySlot.Scanning
                            walletState.hasLoadedTransactions -> HomeEmptySlot.Blocks
                            else -> HomeEmptySlot.Blank
                        }
                        Box(
                            // Fades out as a wallet's first row fades in.
                            modifier = Modifier.animateItem().fillMaxWidth().height(emptyHeight),
                            contentAlignment = Alignment.Center,
                        ) {
                            AnimatedContent(
                                targetState = emptySlot,
                                transitionSpec = {
                                    val swap = when {
                                        initialState == HomeEmptySlot.Scanning -> {
                                            if (reducedMotion) {
                                                fadeIn(FeltMotion.reducedFade()) togetherWith
                                                    fadeOut(FeltMotion.reducedFade())
                                            } else {
                                                (fadeIn(FeltMotion.takeoverIn()) +
                                                    scaleIn(
                                                        initialScale = 0.96f,
                                                        animationSpec = FeltMotion.takeoverIn(),
                                                    )) togetherWith fadeOut(FeltMotion.takeoverOut())
                                            }
                                        }
                                        targetState == HomeEmptySlot.Scanning -> {
                                            EnterTransition.None togetherWith fadeOut(
                                                if (reducedMotion) FeltMotion.reducedFade() else FeltMotion.takeoverOut(),
                                            )
                                        }
                                        // Cold launch (Blank -> Blocks) stays instant with no entrance.
                                        else -> EnterTransition.None togetherWith ExitTransition.None
                                    }
                                    swap using SizeTransform(clip = false) { _, _ -> snap() }
                                },
                                contentAlignment = Alignment.Center,
                                label = "home-empty-slot",
                            ) { slot ->
                                when (slot) {
                                    HomeEmptySlot.Scanning -> HomeScanningActivityNotice()
                                    HomeEmptySlot.Blocks -> {
                                        // The newest blocks and the next one, and
                                        // nothing else: the zero balance already says
                                        // there is no activity (DESIGN.md, "Empty states").
                                        NewestBlocksStrip(
                                            blocks = walletState.recentBlocks,
                                            network = walletState.network,
                                            modifier = Modifier.padding(horizontal = FeltTheme.spacing.snug),
                                            serverUnreachable = walletState.isOutOfDate,
                                        )
                                    }
                                    // Until the wallet's history has been read the
                                    // slot stays quiet, so a returning wallet never
                                    // flashes an empty state under a real balance.
                                    HomeEmptySlot.Blank -> Unit
                                }
                            }
                        }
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
                            val move = vaultState.move(tx)
                            TransactionRow(
                                model = TransactionRowModel(
                                    transaction = tx,
                                    title = TransactionDisplay.title(tx, move),
                                    vaultMove = move,
                                    timestamp = formatRelativeTimestamp(tx.dateEpochMillis, dates = dates),
                                    shortTimestamp = formatShortRelativeTimestamp(tx.dateEpochMillis, dates = dates),
                                    primaryAmount = amountDisplay.primary,
                                    secondaryAmount = amountDisplay.secondary,
                                    holdsSecondaryLine = settings.showFiatBalance,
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
                                .padding(top = FeltTheme.spacing.snug),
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
private enum class HomeSlot { Pinned, VaultMeasure, Body }

@Composable
private fun PinnedTop(
    balance: @Composable () -> Unit,
    onOpenSettings: () -> Unit,
    onScan: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            // Solid background; the fade effect lives on the LazyColumn mask below
            // (rows fade as they scroll up past the pinned region). Consume stray
            // taps on the header background so they cannot fall through onto
            // faded-out transaction or vault rows scrolled behind the header.
            .background(MaterialTheme.colorScheme.background)
            .pointerInput(Unit) { detectTapGestures {} }
            .statusBarsPadding()
            .padding(horizontal = FeltTheme.spacing.comfortable)
            .padding(bottom = FeltTheme.spacing.comfortable),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Wallet-level navigation affordances: settings on the leading edge,
        // scanner on the trailing edge. IconButton preserves a 48dp touch target.
        // The row is as tall as the other tabs' top bar.
        // The two buttons' centres 46 from the edges, as on the iPhone.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(TabTopBarHeight)
                .padding(horizontal = 6.dp),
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
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
            // On a signet (Signet or SHRINCSnet) the mark is the home screen's title, between the two.
            if (LocalWalletNetwork.current.isSignet) {
                SignetMark(SignetMarkSize.Title)
            }
            IconButton(
                onClick = onScan,
                modifier = Modifier.testTag(UiTestTags.WalletScan),
            ) {
                ToolbarIcon(
                    imageVector = Icons.Outlined.CropFree,
                    contentDescription = "Scan QR Code",
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        // Shared with the Send tab's amount: the two numbers sit at the same
        // height, so switching tabs never moves them.
        Spacer(Modifier.height(HeroAmountMetrics.TopInset))
        balance()
    }
}

/**
 * What the line under the balance says in place of the fiat value: the short
 * words on screen, and the whole thought for TalkBack.
 */
private data class HomeBalanceStatus(
    val text: String,
    val spoken: String? = null,
    val testTag: String? = null,
)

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
    status: HomeBalanceStatus?,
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
            statusMessage = status?.text,
            statusSpoken = status?.spoken,
            statusTestTag = status?.testTag,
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

private enum class HomeEmptySlot { Blank, Scanning, Blocks }

/**
 * Shown in Home's empty-state slot while an initial full scan (first visit to
 * a network or an unfinished restore) runs on an empty local store. Waits
 * 400 ms before mounting the spinner so fast scans neither flash nor tick
 * offscreen.
 */
@Composable
private fun HomeScanningActivityNotice() {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(SCANNING_SHOW_DELAY_MS)
        shown = true
    }
    val reducedMotion = rememberReducedMotion()
    Box(
        modifier = Modifier
            .testTag(UiTestTags.WalletScanningActivity)
            .clearAndSetSemantics {
                contentDescription = SCANNING_ACTIVITY_SPOKEN
                progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
            },
        contentAlignment = Alignment.Center,
    ) {
        AnimatedVisibility(
            visible = shown,
            enter = if (reducedMotion) {
                fadeIn(FeltMotion.reducedFade())
            } else {
                fadeIn(FeltMotion.crossFade()) +
                    scaleIn(initialScale = 0.96f, animationSpec = FeltMotion.crossFade())
            },
            exit = fadeOut(if (reducedMotion) FeltMotion.reducedFade() else FeltMotion.takeoverOut()),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(FeltTheme.spacing.snug),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    strokeWidth = 2.dp,
                )
                Text(
                    text = SCANNING_ACTIVITY_LABEL,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
