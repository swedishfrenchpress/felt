package com.swedishfrenchpress.felt.ui.shell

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
import androidx.activity.compose.BackHandler
import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.unit.IntOffset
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import com.swedishfrenchpress.felt.BuildConfig
import com.swedishfrenchpress.felt.R
import com.swedishfrenchpress.felt.App.AppContainer
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinRequest
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinRequestParse
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinRequestParser
import com.swedishfrenchpress.felt.Core.Bitcoin.SendAmount
import com.swedishfrenchpress.felt.Core.WalletHaptic
import com.swedishfrenchpress.felt.Core.rememberWalletHaptics
import com.swedishfrenchpress.felt.Views.Components.ScannerView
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
import com.swedishfrenchpress.felt.ui.send.SendFlowState
import com.swedishfrenchpress.felt.ui.send.SendSheet
import com.swedishfrenchpress.felt.ui.send.SendSheetStep
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import com.swedishfrenchpress.felt.ui.update.AppUpdateSheet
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
 * The scanner is a full-screen overlay driven by shell state; the Send flow
 * is a native modal bottom sheet hosted by [WalletFlowSheetHost].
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
        // Covers pushed nav destinations and the base shell; the Send sheet
        // mounts its own host since ModalBottomSheet renders in a separate
        // Android Window this one can't reach.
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
    val isRuntimeReadyRef by rememberUpdatedState(walletState.isRuntimeReady)
    val networkRef by rememberUpdatedState(walletState.network)
    val scope = rememberCoroutineScope()
    var scannerTarget by remember { mutableStateOf<ScannerTarget?>(null) }
    // The payment being put together, and the sheet that reviews it.
    val sendFlow = remember { SendFlowState() }
    var sendSheetStep by remember { mutableStateOf<SendSheetStep?>(null) }
    var flowDismissLocked by remember { mutableStateOf(false) }
    var isFlowBackdropVisible by remember { mutableStateOf(false) }
    var isUpdateBackdropVisible by remember { mutableStateOf(false) }
    val flowHandoff = remember { WalletFlowHandoffCoordinator() }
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

    // A fresh sheet starts unlocked, whatever the last one left behind.
    LaunchedEffect(sendSheetStep) {
        flowDismissLocked = false
        isFlowBackdropVisible = sendSheetStep != null
    }
    LaunchedEffect(walletState.isRuntimeReady) {
        if (!walletState.isRuntimeReady) sendSheetStep = null
    }
    // Another network's address and amount mean nothing on this one.
    LaunchedEffect(walletState.network) { sendFlow.clear() }

    /** Opens the Send sheet on the review when the address is known, else on Send to. */
    val openSendSheet: () -> Unit = {
        if (isRuntimeReadyRef && sendFlow.review != null) {
            sendSheetStep = if (sendFlow.recipient != null) SendSheetStep.Review else SendSheetStep.SendTo
        }
    }

    /**
     * A request that reached the app from outside the Send tab's own field:
     * the scanner or a `bitcoin:` link. Its address is pinned on the Send
     * tab; when it names an amount as well, the review opens directly.
     */
    val acceptRequest: (BitcoinRequest) -> Unit = { request ->
        sendFlow.accept(request)
        navController.navigateToTab(TopTab.Send)
        request.amountSats?.let { amount ->
            sendFlow.review = SendAmount.Exact(amount)
            openSendSheet()
        }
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
        container.walletManager.state
            .map { state ->
                val rows = state.liveRecentRows()
                Triple(state.homeSnapshot(rows), state.hasLoadedTransactions, rows)
            }
            .distinctUntilChanged { old, new -> old.first == new.first && old.second == new.second }
            .collect { (snapshot, loaded, rows) -> homeArrival.update(snapshot, rows, loaded) }
    }
    LaunchedEffect(homeArrival) {
        container.walletManager.receivedPayments.collect { event ->
            homeArrival.receive(HomeReceipt(event.amount))
        }
    }
    var receiptSheetOpen by remember { mutableStateOf(false) }
    val showUpdateSheet = updateState.promptVisible &&
        shellIsIdleForInterrupt(
            isRuntimeReady = walletState.isRuntimeReady,
            flowActive = sendSheetStep != null,
            scannerVisible = scannerTarget != null,
            locked = appLockState.isLocked || appLockState.isObscured,
        ) &&
        !receiptSheetOpen
    LaunchedEffect(showUpdateSheet) {
        if (!showUpdateSheet) isUpdateBackdropVisible = false
    }
    val homeBackStack by navController.currentBackStackEntryAsState()
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val homePresence = when {
        homeBackStack?.destination?.route == Routes.HISTORY -> HomePresence.SeenElsewhere
        homeBackStack?.destination?.route != Routes.HOME ||
            sendSheetStep != null ||
            scannerTarget != null ||
            receiptSheetOpen ||
            showUpdateSheet ||
            appLockState.isLocked ||
            appLockState.isObscured ||
            !lifecycleState.isAtLeast(Lifecycle.State.RESUMED) -> HomePresence.Covered
        else -> HomePresence.OnScreen
    }
    LaunchedEffect(homePresence) { homeArrival.setPresence(homePresence) }

    LaunchedEffect(
        pendingDeepLink,
        walletState.isRuntimeReady,
        sendSheetStep,
        scannerTarget,
        appLockState.isLocked,
    ) {
        val deepLink = pendingDeepLink ?: return@LaunchedEffect
        // A payment link stays pending until the shell is idle (an unprompted
        // surface must never stack on, or replace, a story in progress) and
        // the wallet is open. The keys above re-run this effect when the user
        // finishes or dismisses whatever is open.
        val idle = shellIsIdleForInterrupt(
            isRuntimeReady = walletState.isRuntimeReady,
            flowActive = sendSheetStep != null,
            scannerVisible = scannerTarget != null,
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

    val activeScannerTarget = scannerTarget
    // One id per scanner opening. The scanner overlay's exit animation keeps the
    // composable alive briefly, so a fast reopen can reuse that composition —
    // the id keys its one-shot scan state back to fresh.
    var scannerSessionId by remember { mutableStateOf(0) }
    LaunchedEffect(activeScannerTarget) {
        if (activeScannerTarget != null) scannerSessionId += 1
    }
    // The shell stays mounted; the camera animates over it (slide-up + fade)
    // instead of replacing it with a one-frame cut.
    var lastScannerTarget by remember { mutableStateOf(ScannerTarget.Wallet) }
    if (activeScannerTarget != null) lastScannerTarget = activeScannerTarget

    // Closing a scan that the Send to face asked for returns to that face.
    val closeScanner: () -> Unit = {
        val target = scannerTarget
        scannerTarget = null
        if (target == ScannerTarget.SendSheet) openSendSheet()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .animatedBlur(sheetBackdropBlur),
    ) {
        WalletScaffold(
            container = container,
            sendFlow = sendFlow,
            onScan = { if (isRuntimeReadyRef) scannerTarget = ScannerTarget.Wallet },
            onSendContinue = openSendSheet,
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
        AnimatedVisibility(
            visible = activeScannerTarget != null,
            modifier = Modifier.testTag(UiTestTags.ScannerRoot),
            enter = overlayEnter,
            exit = overlayExit,
        ) {
            ScannerView(
                onClose = closeScanner,
                // Only a Bitcoin address or a `bitcoin:` request for this
                // wallet's network ends the scan; anything else is said
                // under the viewfinder and the camera keeps looking.
                rejection = { code -> BitcoinRequestParser.parse(code, networkRef).message },
                useDeterministicPermission =
                    container.runtimePolicy.useDeterministicCameraPermission,
                sessionId = scannerSessionId,
                onScanned = { code ->
                    scannerTarget = null
                    val parsed = BitcoinRequestParser.parse(code, networkRef)
                    if (parsed is BitcoinRequestParse.Valid) {
                        when (lastScannerTarget) {
                            ScannerTarget.Wallet -> acceptRequest(parsed.request)
                            // The amount was entered before the sheet opened,
                            // so the scan lands on the review.
                            ScannerTarget.SendSheet -> {
                                sendFlow.accept(parsed.request)
                                parsed.request.amountSats?.let { sendFlow.review = SendAmount.Exact(it) }
                                openSendSheet()
                            }
                        }
                    }
                },
            )
        }
        // System back (including predictive back) must close the scanner
        // instead of popping the NavHost, or exiting the app, underneath it.
        // Declared after WalletScaffold so this callback registers last and
        // takes precedence while the scanner is up. Modal sheets live in
        // their own windows and handle back themselves.
        BackHandler(
            enabled = !appLockState.isLocked && !appLockState.isObscured && activeScannerTarget != null,
            onBack = closeScanner,
        )
    }

    WalletFlowSheetHost(
        // The effect above clears stale state; this synchronous gate also
        // prevents a sheet from mounting for a frame if readiness drops.
        visible = sendSheetStep != null && walletState.isRuntimeReady,
        dismissLocked = flowDismissLocked,
        onBackdropVisibilityChanged = { isFlowBackdropVisible = it },
        onDismissed = {
            sendSheetStep = null
            flowHandoff.completeDismissal { destination ->
                when (destination) {
                    FlowHandoffDestination.Scanner -> scannerTarget = ScannerTarget.SendSheet
                    FlowHandoffDestination.Wallet -> {
                        // A payment into the vault returns to the vault, which
                        // now shows it moving in.
                        val paidTheVault = sendFlow.recipient?.let(container.vaultManager.state.value::isVault) == true
                        sendFlow.clear()
                        navController.navigateToTab(TopTab.Home)
                        if (paidTheVault) navController.navigate(Routes.VAULT) { launchSingleTop = true }
                    }
                    FlowHandoffDestination.History -> {
                        sendFlow.clear()
                        navController.navigateToTab(TopTab.Home)
                        navController.navigate(Routes.HISTORY) { launchSingleTop = true }
                    }
                }
            }
        },
        snackbarHostState = container.snackbarHostState,
    ) { close ->
        SendSheet(
            walletManager = container.walletManager,
            vaultManager = container.vaultManager,
            settingsManager = container.settingsManager,
            priceService = container.priceService,
            flow = sendFlow,
            initialStep = sendSheetStep ?: SendSheetStep.SendTo,
            onClose = close,
            // The camera renders in the activity window, underneath this
            // sheet's dialog window, so the sheet steps aside first.
            onScan = { flowHandoff.request(FlowHandoffDestination.Scanner, close) },
            onDismissLockChanged = { flowDismissLocked = it },
            onFinished = { flowHandoff.request(FlowHandoffDestination.Wallet, close) },
            onViewHistory = { flowHandoff.request(FlowHandoffDestination.History, close) },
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

// Camera-surface overlay motion: slide up over the shell, slide back down on close.
private val overlayEnter = slideInVertically(
    spring(stiffness = Spring.StiffnessMediumLow, visibilityThreshold = IntOffset.VisibilityThreshold),
) { it / 5 } + fadeIn(quietSpec())
private val overlayExit = slideOutVertically(
    spring(stiffness = Spring.StiffnessMediumLow, visibilityThreshold = IntOffset.VisibilityThreshold),
) { it / 5 } + fadeOut(quietSpec())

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

/** Who asked for the scanner, which decides where its result goes. */
internal enum class ScannerTarget {
    /** The Wallet tab or the Send tab: the result lands on the Send tab. */
    Wallet,

    /** "Scan QR code" on the Send to face: the result returns to the sheet. */
    SendSheet,
}
