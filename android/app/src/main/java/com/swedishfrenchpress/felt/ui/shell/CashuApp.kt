package com.swedishfrenchpress.felt.ui.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloatAsState
import com.swedishfrenchpress.felt.Core.DebugLaunch
import com.swedishfrenchpress.felt.ui.debug.CatalogDataStore
import com.swedishfrenchpress.felt.ui.debug.CatalogDataPicker
import com.swedishfrenchpress.felt.Core.AppAppearance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.isSystemInDarkTheme
import android.os.Build
import android.app.UiModeManager
import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.swedishfrenchpress.felt.ui.theme.quietSpec
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import com.swedishfrenchpress.felt.BuildConfig
import com.swedishfrenchpress.felt.R
import com.swedishfrenchpress.felt.App.AppContainer
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinRequest
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinRequestParse
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinRequestParser
import com.swedishfrenchpress.felt.Core.WalletHaptic
import com.swedishfrenchpress.felt.Core.rememberWalletHaptics
import com.swedishfrenchpress.felt.ui.components.ConfirmationToastController
import com.swedishfrenchpress.felt.ui.components.ConfirmationToastHost
import com.swedishfrenchpress.felt.ui.components.LocalConfirmationToastController
import com.swedishfrenchpress.felt.ui.components.animatedBlur
import com.swedishfrenchpress.felt.ui.home.HomeArrivalCoordinator
import com.swedishfrenchpress.felt.ui.home.HomePresence
import com.swedishfrenchpress.felt.ui.home.HomeReceipt
import com.swedishfrenchpress.felt.ui.home.hasLoadedTransactions
import com.swedishfrenchpress.felt.ui.home.homeReceiptAnnouncement
import com.swedishfrenchpress.felt.ui.home.homeSnapshot
import com.swedishfrenchpress.felt.ui.home.liveRecentRows
import com.swedishfrenchpress.felt.ui.navigation.Routes
import com.swedishfrenchpress.felt.ui.navigation.TopTab
import com.swedishfrenchpress.felt.ui.navigation.navigateToTab
import com.swedishfrenchpress.felt.ui.onboarding.LocalAmbientMotion
import com.swedishfrenchpress.felt.ui.onboarding.OnboardingHandoffController
import com.swedishfrenchpress.felt.ui.onboarding.OnboardingHandoffHost
import com.swedishfrenchpress.felt.ui.onboarding.OnboardingScreen
import com.swedishfrenchpress.felt.ui.security.AppLockGate
import com.swedishfrenchpress.felt.ui.security.PrivacyCover
import com.swedishfrenchpress.felt.ui.security.SecureWindowEffect
import com.swedishfrenchpress.felt.ui.send.EnterAddressSheet
import com.swedishfrenchpress.felt.ui.send.SendFlow
import com.swedishfrenchpress.felt.ui.send.asSendWallet
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import com.swedishfrenchpress.felt.ui.update.AppUpdateSheet
import com.swedishfrenchpress.felt.ui.vault.KeepAwakeWhileVaultSearches
import com.swedishfrenchpress.felt.ui.vault.VaultCatalog
import com.swedishfrenchpress.felt.ui.vault.VaultCatalogPage

/**
 * Top-level entry.
 *
 * Gating order matches iOS:
 *   - `!isInitialized`: centered spinner
 *   - `needsOnboarding`: full-screen onboarding (no bottom bar)
 *   - otherwise: the three-tab `WalletScaffold` over a `NavHost`
 *
 * A payment is put together on the Send tab, whose block is the one scanner;
 * the shell holds it ([SendFlow]) and hosts the one sheet that opens over
 * that page, for typing an address ([WalletFlowSheetHost]).
 */
@Composable
fun CashuApp(
    containerFlow: StateFlow<AppContainer?>,
    /** Debug builds only: a page of made-up screens to show in the app's place. */
    debugCatalog: StateFlow<String?>? = null,
    onCloseDebugCatalog: () -> Unit = {},
) {
    val container by containerFlow.collectAsState()
    val catalogPage = if (BuildConfig.DEBUG) {
        debugCatalog?.collectAsState()?.value?.let(VaultCatalogPage::fromId)
    } else {
        null
    }
    // Until the settings are read the app follows the phone, as the launch
    // screen already does.
    val settingsState = container?.settingsManager?.state?.collectAsState()?.value
    val appearance = settingsState?.appearance
    val feltTheme = settingsState?.theme ?: com.swedishfrenchpress.felt.Core.AppTheme.Blocks
    SystemNightMode(appearance)
    CashuTheme(
        darkTheme = appearance?.isDark ?: isSystemInDarkTheme(),
        theme = feltTheme,
    ) {
        val confirmationToastController = remember { ConfirmationToastController() }
        CompositionLocalProvider(
            LocalConfirmationToastController provides confirmationToastController,
            // UI tests wait for the app to go idle; nothing may move by itself.
            LocalAmbientMotion provides (container?.runtimePolicy?.ambientMotion ?: true),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag(UiTestTags.AppRoot)
                    .semantics { testTagsAsResourceId = true },
            ) {
                if (container == null) {
                    LoadingScreen()
                } else if (catalogPage != null) {
                    VaultCatalog(
                        page = catalogPage,
                        useBitcoinSymbol = checkNotNull(container).settingsManager.state.collectAsState().value.useBitcoinSymbol,
                        onClose = onCloseDebugCatalog,
                    )
                } else {
                    CashuAppContent(container = checkNotNull(container))
                }
                if (BuildConfig.DEBUG && CatalogDataStore.active && container != null) {
                    val current = checkNotNull(container)
                    CatalogDataPicker(
                        onPick = { data ->
                            // A catalog page reads the store itself; the app
                            // under made-up data is given the new set.
                            if (catalogPage == null) {
                                current.walletManager.launch { current.walletManager.applyDebugLaunch(DebugLaunch(sample = data)) }
                            }
                        },
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
                val lockState = container?.appLockManager?.state?.collectAsState()?.value
                if (lockState?.isLocked != true && lockState?.isObscured != true) {
                    ConfirmationToastHost(controller = confirmationToastController)
                }
                if (lockState?.isLocked == true || lockState?.isObscured == true) {
                    com.swedishfrenchpress.felt.ui.security.AppLockDialog(isAuthenticating = lockState.isAuthenticating) {
                        if (lockState.isLocked) AppLockGate(appLockManager = checkNotNull(container).appLockManager)
                        else PrivacyCover()
                    }
                }
            }
        }
    }
}

/**
 * Tells Android which theme the app is in, so everything the system draws for
 * it (the launch screen, dialogs, the bars) matches the Theme setting. The
 * system remembers it for the next launch. Before Android 12 there is no
 * such switch, and only the app's own drawing follows the setting.
 */
@Composable
private fun SystemNightMode(appearance: AppAppearance?) {
    val context = LocalContext.current
    LaunchedEffect(appearance) {
        if (appearance == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return@LaunchedEffect
        val mode = when (appearance) {
            AppAppearance.System -> UiModeManager.MODE_NIGHT_AUTO
            AppAppearance.Light -> UiModeManager.MODE_NIGHT_NO
            AppAppearance.Dark -> UiModeManager.MODE_NIGHT_YES
        }
        context.getSystemService(UiModeManager::class.java)?.setApplicationNightMode(mode)
    }
}

@Composable
private fun CashuAppContent(container: AppContainer) {
    val walletState by container.walletManager.state.collectAsState()
    val settings by container.settingsManager.state.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    val isAuthenticated = walletState.isInitialized && !walletState.needsOnboarding
    // StartupTimingMetric's full-display boundary: the cached balance and
    // transaction history have both been decoded into WalletState.
    ReportDrawnWhen { walletState.isInitialized }
    SecureWindowEffect(enabled = settings.appLockEnabled)
    // The vault's search stops when the phone sleeps: the phone is kept
    // awake for the whole search, on whatever screen.
    KeepAwakeWhileVaultSearches(container.vaultManager)

    LaunchedEffect(Unit) {
        container.walletManager.initialize()
        // A debug build launched into a known state takes it once the wallet
        // has started.
        container.takeDebugLaunch()?.let { container.walletManager.applyDebugLaunch(it) }
    }
    LaunchedEffect(isAuthenticated) {
        if (isAuthenticated) {
            container.appLockManager.startAuthenticatedSession()
        } else {
            container.appLockManager.endAuthenticatedSession()
        }
    }

    // App-process foreground (not Activity): a modal sheet runs in its own
    // Dialog window and can stop the Activity while the user is still in the
    // app. The wallet's sync schedule and the price follow the process.
    DisposableEffect(container) {
        val processLifecycle = ProcessLifecycleOwner.get().lifecycle
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    container.readPhoneClockFormat()
                    container.priceService.startAutoRefresh()
                    container.walletManager.onAppEnteredForeground()
                    container.shrincsVault.startWatching()
                    container.appUpdateManager.checkOnAppOpen()
                }
                Lifecycle.Event.ON_STOP -> {
                    container.walletManager.onAppEnteredBackground()
                    container.shrincsVault.stopWatching()
                    container.priceService.stopAutoRefresh()
                }
                else -> Unit
            }
        }
        processLifecycle.addObserver(observer)
        onDispose {
            processLifecycle.removeObserver(observer)
            container.walletManager.onAppEnteredBackground()
            container.shrincsVault.stopWatching()
            container.priceService.stopAutoRefresh()
        }
    }

    // Activity lifecycle: app lock only.
    DisposableEffect(lifecycleOwner, container) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START,
                Lifecycle.Event.ON_RESUME -> container.appLockManager.appBecameActive()
                Lifecycle.Event.ON_PAUSE,
                Lifecycle.Event.ON_STOP -> container.appLockManager.appResignedActive()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Root gating cross-fades (fade-through) instead of hard-cutting.
    val gate = when {
        !walletState.isInitialized -> AppGate.Loading
        walletState.needsOnboarding -> AppGate.Onboarding
        else -> AppGate.Shell
    }
    // The onboarding→wallet handoff curtain. Hoisted here — above the gate's
    // AnimatedContent — so the curtain survives the onboarding teardown it
    // conceals. See OnboardingHandoff.kt.
    val onboardingHandoff = remember { OnboardingHandoffController() }
    Box(modifier = Modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = gate,
            transitionSpec = {
                (fadeIn(quietSpec()) +
                    scaleIn(initialScale = 0.98f, animationSpec = quietSpec()))
                    .togetherWith(fadeOut(quietSpec()))
            },
            label = "app-gate",
        ) { target ->
            when (target) {
                AppGate.Loading -> LoadingScreen()
                AppGate.Onboarding -> OnboardingScreen(
                    walletManager = container.walletManager,
                    settingsManager = container.settingsManager,
                    handoff = onboardingHandoff,
                    vaultManager = container.vaultManager,
                )
                AppGate.Shell -> AuthenticatedShell(container = container)
            }
        }
        // Covers pushed nav destinations and the base shell; the address
        // sheet mounts its own host since ModalBottomSheet renders in a
        // separate Android Window this one can't reach.
        SnackbarHost(
            hostState = container.snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
        // The handoff curtain — topmost, full cover; the gate flip plays
        // beneath it unseen.
        OnboardingHandoffHost(onboardingHandoff)
    }
}

private enum class AppGate { Loading, Onboarding, Shell }

@Composable
private fun AuthenticatedShell(container: AppContainer) {
    val navController = rememberNavController()
    val walletState by container.walletManager.state.collectAsState()
    val settings by container.settingsManager.state.collectAsState()
    val scope = rememberCoroutineScope()
    // The payment being put together. It lives here, above the Send tab, so
    // it outlives a visit to another tab and can be handed an address from
    // outside (a `bitcoin:` link, the vault's move in).
    val sendFlow = remember { SendFlow(scope = scope, wallet = container.walletManager.asSendWallet()) }
    // The one thing that opens over the Send page: the field for typing an address.
    var enterAddressOpen by remember { mutableStateOf(false) }
    // An address accepted in that sheet, taken once the sheet has closed.
    var typedRequest by remember { mutableStateOf<BitcoinRequest?>(null) }
    var isFlowBackdropVisible by remember { mutableStateOf(false) }
    var isUpdateBackdropVisible by remember { mutableStateOf(false) }
    val reducedMotion = rememberReducedMotion()
    val backdropActive = isFlowBackdropVisible || isUpdateBackdropVisible
    val sheetBackdropBlur = animateDpAsState(
        targetValue = if (backdropActive && !reducedMotion) 2.dp else 0.dp,
        // Keep presentation soft, but clear depth quickly as soon as dismissal
        // begins so the backdrop does not linger after the sheet is gone.
        animationSpec = tween(
            durationMillis = if (backdropActive) 180 else 30,
            easing = LinearOutSlowInEasing,
        ),
        label = "wallet-sheet-backdrop-blur",
    )

    LaunchedEffect(enterAddressOpen) { isFlowBackdropVisible = enterAddressOpen }
    LaunchedEffect(walletState.isRuntimeReady) {
        if (!walletState.isRuntimeReady) {
            enterAddressOpen = false
            sendFlow.leaveReview()
        }
    }
    // Another network's address and amount mean nothing on this one.
    LaunchedEffect(walletState.network) { sendFlow.reset() }

    /**
     * A destination that reached the app from outside the Send tab: a
     * `bitcoin:` link, or the vault's move in. The Send tab takes it without
     * the beat a read address is held for; when it names an amount as well,
     * the next page is the review.
     */
    val acceptRequest: (BitcoinRequest) -> Unit = { request ->
        // A payment that has gone is done with: the new one starts clean.
        if (sendFlow.hasCommitted && sendFlow.step != SendFlow.Step.Sending) sendFlow.reset()
        sendFlow.take(request, holding = false)
        navController.navigateToTab(TopTab.Send)
    }

    val pendingDeepLink by container.navigationManager.pendingDeepLink.collectAsState()
    val appLockState by container.appLockManager.state.collectAsState()
    val updateState by container.appUpdateManager.state.collectAsState()

    // Home's arrival beat lives here, not in HomeScreen: Home leaves
    // composition for the other tabs and pushed pages, and its arrivals must
    // keep being held (and receipts must still buzz) while it's away.
    val arrivalScope = rememberCoroutineScope()
    val homeArrival = remember { HomeArrivalCoordinator(arrivalScope) }
    val arrivalHaptics = rememberWalletHaptics()
    var receiptAnnouncement by remember { mutableStateOf<List<HomeReceipt>?>(null) }
    SideEffect {
        homeArrival.onConfirm = { receipts ->
            arrivalHaptics.perform(WalletHaptic.Success)
            receiptAnnouncement = receipts
        }
    }
    LaunchedEffect(receiptAnnouncement) {
        // Clear it once spoken so the same words can be announced again.
        if (receiptAnnouncement != null) {
            delay(RECEIPT_ANNOUNCEMENT_CLEAR_MS)
            receiptAnnouncement = null
        }
    }
    LaunchedEffect(homeArrival) {
        // Recent activity lists the Liquid vault's payments with the wallet's.
        combine(
            container.walletManager.state,
            container.shrincsVault.snapshot.map { it.activity.transactions }.distinctUntilChanged(),
            container.vaultManager.state.map { it.moves }.distinctUntilChanged(),
        ) { state, liquid, moves ->
            val rows = state.liveRecentRows(liquid)
            val liquidIds = liquid.mapTo(HashSet()) { it.id }
            // Neither vault's moves are arrivals.
            val snapshot = state.homeSnapshot(rows) { it.id in moves || it.id in liquidIds }
            Triple(snapshot, state.hasLoadedTransactions, rows)
        }
            .distinctUntilChanged { old, new -> old.first == new.first && old.second == new.second }
            .collect { (snapshot, loaded, rows) -> homeArrival.update(snapshot, rows, loaded) }
    }
    LaunchedEffect(homeArrival) {
        container.walletManager.receivedPayments.collect { event ->
            // A payment the Receive tab watched land is confirmed there; home
            // buzzes and announces only for the ones nothing else showed.
            homeArrival.receive(HomeReceipt(event.amount, homeOwned = event.homeOwned))
        }
    }
    var receiptSheetOpen by remember { mutableStateOf(false) }
    val locked = appLockState.isLocked || appLockState.isObscured
    val showUpdateSheet = updateState.promptVisible &&
        shellIsIdleForInterrupt(
            isRuntimeReady = walletState.isRuntimeReady,
            // An update is not offered over a payment being put together.
            flowActive = sendFlow.step != SendFlow.Step.Landing || enterAddressOpen,
            locked = locked,
        ) &&
        !receiptSheetOpen
    LaunchedEffect(showUpdateSheet) {
        if (!showUpdateSheet) isUpdateBackdropVisible = false
    }
    val homeBackStack by navController.currentBackStackEntryAsState()
    val currentRoute = homeBackStack?.destination?.route
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val homePresence = when {
        currentRoute == Routes.HISTORY -> HomePresence.SeenElsewhere
        currentRoute != Routes.HOME ||
            receiptSheetOpen ||
            showUpdateSheet ||
            locked ||
            !lifecycleState.isAtLeast(Lifecycle.State.RESUMED) -> HomePresence.Covered
        else -> HomePresence.OnScreen
    }
    LaunchedEffect(homePresence) { homeArrival.setPresence(homePresence) }

    // Leaving a finished payment is Done: the tab is clear for the next one.
    LaunchedEffect(currentRoute) {
        val finished = sendFlow.step == SendFlow.Step.Sent || sendFlow.step == SendFlow.Step.Unconfirmed
        if (currentRoute != null && currentRoute != Routes.SEND && finished) sendFlow.reset()
    }

    val sendStep = sendFlow.step
    LaunchedEffect(
        pendingDeepLink,
        walletState.isRuntimeReady,
        sendStep,
        enterAddressOpen,
        appLockState.isLocked,
    ) {
        val deepLink = pendingDeepLink ?: return@LaunchedEffect
        // A payment link stays pending while a payment is going out or an
        // address is being typed, and until the wallet is open. The keys
        // above re-run this effect when that is over. A payment still being
        // put together gives way to the link, as it does to a scan.
        val idle = shellIsIdleForInterrupt(
            isRuntimeReady = walletState.isRuntimeReady,
            flowActive = sendStep == SendFlow.Step.Sending || enterAddressOpen,
            locked = appLockState.isLocked,
        )
        if (!idle) return@LaunchedEffect
        container.navigationManager.consumeDeepLink()
        when (val parsed = BitcoinRequestParser.parse(deepLink, walletState.network)) {
            is BitcoinRequestParse.Valid -> acceptRequest(parsed.request)
            else -> parsed.message?.let { message ->
                scope.launch { container.snackbarHostState.showSnackbar(message) }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .animatedBlur(sheetBackdropBlur),
    ) {
        WalletScaffold(
            container = container,
            sendFlow = sendFlow,
            // The camera rests under anything that covers the Send tab, and
            // while a typed address is on its way from the sheet as it closes.
            sendIsCovered = enterAddressOpen || typedRequest != null || locked || showUpdateSheet,
            // There is one scanner, the Send tab's block, so the Wallet tab's
            // scan button goes there.
            onScan = { navController.navigateToTab(TopTab.Send) },
            onEnterAddress = { if (walletState.isRuntimeReady) enterAddressOpen = true },
            onSendFinished = { showsHistory ->
                // A payment into the vault returns to the vault, which now
                // shows it moving in. The tab clears as it is left.
                val paidTheVault = sendFlow.destination?.address
                    ?.let(container.vaultManager.state.value::isVault) == true
                navController.navigateToTab(TopTab.Home)
                when {
                    showsHistory -> navController.navigate(Routes.HISTORY) { launchSingleTop = true }
                    paidTheVault -> navController.navigate(Routes.VAULT) { launchSingleTop = true }
                }
            },
            // Moving in is an ordinary payment to the vault's address, so it
            // uses the Send tab: the amount, the review and the fee are the
            // ones the wallet already has.
            onMoveIntoVault = { address -> acceptRequest(BitcoinRequest(address = address)) },
            homeArrival = homeArrival,
            onReceiptSheetChanged = { receiptSheetOpen = it },
            navController = navController,
        )
        // Polite spoken confirmation for a received payment, which no
        // visible surface confirms.
        Box(
            Modifier
                .size(1.dp)
                .semantics {
                    liveRegion = LiveRegionMode.Polite
                    receiptAnnouncement?.let {
                        contentDescription = homeReceiptAnnouncement(it, hideBalances = settings.hideBalances)
                    }
                },
        )
    }

    WalletFlowSheetHost(
        // The effect above clears stale state; this synchronous gate also
        // prevents a sheet from mounting for a frame if readiness drops.
        visible = enterAddressOpen && walletState.isRuntimeReady,
        onBackdropVisibilityChanged = { isFlowBackdropVisible = it },
        onDismissed = {
            enterAddressOpen = false
            // The sheet is gone, so the address it gave can be read on the page.
            typedRequest?.let { sendFlow.take(it, holding = true) }
            typedRequest = null
        },
        snackbarHostState = container.snackbarHostState,
    ) { close ->
        EnterAddressSheet(
            network = walletState.network,
            onAccept = { request ->
                typedRequest = request
                close()
            },
        )
    }

    if (showUpdateSheet) {
        AppUpdateSheet(
            state = updateState,
            currentVersionName = BuildConfig.VERSION_NAME,
            onStartUpdate = container.appUpdateManager::startDownload,
            onAbortDownloadJob = container.appUpdateManager::abortDownloadJob,
            onCancelDownload = container.appUpdateManager::cancelDownload,
            onOpenPermissionSettings = container.appUpdateManager::openInstallPermissionSettings,
            onResumeCheckPermission = container.appUpdateManager::resumeInstallIfPermitted,
            onLaunchInstall = container.appUpdateManager::launchPendingInstall,
            onDismiss = container.appUpdateManager::dismissPrompt,
            onBackdropVisibilityChanged = { isUpdateBackdropVisible = it },
        )
    }
}

/** How long a wallet may take to open before "Loading wallet…" shows. */
private const val LOADING_SHOW_DELAY_MS = 400L

// Long enough for TalkBack to pick up the live region before it clears.
private const val RECEIPT_ANNOUNCEMENT_CLEAR_MS = 2_000L

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun LoadingScreen() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.Center,
    ) {
        val loadingLabel = stringResource(R.string.loading_wallet)
        // A saved wallet opens in a few hundred milliseconds: the spinner and
        // its words come in only once the wait is long enough to see, so a
        // quick open never flashes a loading screen. TalkBack hears it at once.
        var shown by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            delay(LOADING_SHOW_DELAY_MS)
            shown = true
        }
        val alpha by animateFloatAsState(if (shown) 1f else 0f, quietSpec(), label = "loading")
        Column(
            modifier = Modifier
                .graphicsLayer { this.alpha = alpha }
                .clearAndSetSemantics {
                    contentDescription = loadingLabel
                    progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
                },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(CashuTheme.spacing.default),
        ) {
            LoadingIndicator()
            Text(
                text = loadingLabel,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
