package com.swedishfrenchpress.felt.ui.send

import com.swedishfrenchpress.felt.ui.components.TitleWithSignet
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import com.swedishfrenchpress.felt.Core.AppLockManager
import com.swedishfrenchpress.felt.ui.security.findFragmentActivity
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.util.lerp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.swedishfrenchpress.felt.Core.AmountDisplayPrimary
import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.Notifications.rememberPaymentNotificationAsk
import com.swedishfrenchpress.felt.Core.Bitcoin.AddressGrouping
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinRequestCopy
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinRequestParse
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinRequestParser
import com.swedishfrenchpress.felt.Core.Bitcoin.SendPreparation
import com.swedishfrenchpress.felt.Core.Bitcoin.SendProblem
import com.swedishfrenchpress.felt.Core.PriceService
import com.swedishfrenchpress.felt.Core.SettingsManager
import com.swedishfrenchpress.felt.Core.Vault.VaultManager
import com.swedishfrenchpress.felt.Core.Vault.VaultSendRule
import com.swedishfrenchpress.felt.Core.WalletHaptic
import com.swedishfrenchpress.felt.Core.WalletManager
import com.swedishfrenchpress.felt.Core.rememberWalletHaptics
import com.swedishfrenchpress.felt.Models.Chain.ChainBlock
import com.swedishfrenchpress.felt.Views.Components.CameraPermissionState
import com.swedishfrenchpress.felt.Views.Components.QrCameraPreview
import com.swedishfrenchpress.felt.Views.Components.cameraPermissionResultState
import com.swedishfrenchpress.felt.Views.Components.hasAnyCamera
import com.swedishfrenchpress.felt.Views.Components.hasCameraPermission
import com.swedishfrenchpress.felt.ui.components.AmountFlipDisplay
import com.swedishfrenchpress.felt.ui.components.AmountNote
import com.swedishfrenchpress.felt.ui.components.BarBackButton
import com.swedishfrenchpress.felt.ui.components.GroupedAddressLines
import com.swedishfrenchpress.felt.ui.components.HeroAmountMetrics
import com.swedishfrenchpress.felt.ui.components.NoticeSeverity
import com.swedishfrenchpress.felt.ui.components.NumberPad
import com.swedishfrenchpress.felt.ui.components.NumberPadMinimumKeyHeight
import com.swedishfrenchpress.felt.ui.components.PrimaryButton
import com.swedishfrenchpress.felt.ui.components.compactTopBarHeight
import com.swedishfrenchpress.felt.ui.components.rememberPressScale
import com.swedishfrenchpress.felt.ui.components.entryNoteRoom
import com.swedishfrenchpress.felt.ui.components.findActivity
import com.swedishfrenchpress.felt.ui.components.fittingEntryScale
import com.swedishfrenchpress.felt.ui.components.measureGroupedAddress
import com.swedishfrenchpress.felt.ui.components.rememberCopyReadingState
import com.swedishfrenchpress.felt.ui.components.sendGroupedAddressStyle
import com.swedishfrenchpress.felt.ui.home.hasLoadedTransactions
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import com.swedishfrenchpress.felt.ui.theme.FeltMotion
import com.swedishfrenchpress.felt.ui.theme.FeltTheme
import com.swedishfrenchpress.felt.ui.theme.quietSpec
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion

/**
 * The Send tab (iOS `SendView`). An on-chain payment starts from an address,
 * so the tab does too: it opens on a block with the camera live in its face
 * ([SendWindow]), with Paste and Enter address under it. Read, the address
 * shows whole under its code for a beat; then the block shrinks into the
 * recipient's mark, the address comes to stand beside it, and the amount is
 * entered under them. Continue trades the keypad for the fee speeds, and Send
 * for what happened: every step is the same page, with Back between them.
 * Nothing slides up over it.
 *
 * A destination that comes from outside the tab (a `bitcoin:` link, the
 * vault's move in) is taken the same way, without the beat. A link that names
 * its amount lands on the review.
 *
 * The steps and their rules are [SendFlow]'s; this works out what the wallet,
 * the settings and the camera add to them, and [SendPage] draws it.
 */
@Composable
internal fun SendScreen(
    walletManager: WalletManager,
    vaultManager: VaultManager,
    settingsManager: SettingsManager,
    /** Asks before a payment goes out, when App Lock's sending switch is on. */
    appLockManager: AppLockManager,
    priceService: PriceService,
    flow: SendFlow,
    /** Something covers the tab (the address sheet, the lock): the camera rests. */
    isCovered: Boolean,
    /** No camera to show (a UI test): the block wears the drawn code, and Paste and Enter address do the work. */
    usesTestCamera: Boolean,
    onEnterAddress: () -> Unit,
    /** Done on a payment that went out: the tab is cleared, and the wallet or History is next. */
    onFinished: (showsHistory: Boolean) -> Unit,
    /** Back from a move-in payment: return to the vault screen that opened it. */
    onReturnToVault: () -> Unit = {},
    contentPadding: PaddingValues,
) {
    val walletState by walletManager.state.collectAsState()
    val settings by settingsManager.state.collectAsState()
    val priceState by priceService.state.collectAsState()
    val vaultState by vaultManager.state.collectAsState()
    val formatter = remember { AmountFormatter() }
    val haptics = rememberWalletHaptics()
    val clipboard = LocalClipboardManager.current
    val lockActivity = LocalContext.current.let { remember(it) { it.findFragmentActivity() } }
    val lockScope = rememberCoroutineScope()
    // Asked as the person sends: the payment's notification needs it.
    val askToNotify = rememberPaymentNotificationAsk()
    val balance = walletState.balance
    val step = flow.step

    val entryFiatPrice = priceState.btcPrice.takeIf { settings.showFiatBalance && priceState.isEnabled && it > 0 }
    val entryContext = SendAmountEntry.context(settings.amountDisplayPrimary, entryFiatPrice ?: 0.0)
    LaunchedEffect(entryContext, balance) { flow.setEntryContext(entryContext, balance) }
    LaunchedEffect(balance) { flow.balanceChanged(balance) }
    LaunchedEffect(Unit) {
        if (flow.step == SendFlow.Step.Review && flow.prepared.isEmpty() && !flow.isLoadingFees) {
            flow.loadFees()
        }
    }
    // Reset SendFlow when switching networks so addresses from another chain never linger.
    var previousNetwork by remember { mutableStateOf(walletState.network) }
    LaunchedEffect(walletState.network) {
        if (walletState.network != previousNetwork) {
            previousNetwork = walletState.network
            flow.reset()
        }
    }
    var authenticatingSend by remember { mutableStateOf(false) }

    // Nothing to spend and nothing started: the window gives way to the empty
    // state. Only once the wallet's history has been read, so a funded wallet
    // never flashes it on launch.
    val showsEmptyState = walletState.hasLoadedTransactions && balance == 0L && step == SendFlow.Step.Landing

    // The camera has a reason to run: this tab is showing, it is waiting for
    // an address, and nothing covers it.
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val wantsCamera = !isCovered && lifecycleState.isAtLeast(Lifecycle.State.RESUMED) &&
        step == SendFlow.Step.Landing && !showsEmptyState
    val camera = rememberCameraAccess(usesTestCamera = usesTestCamera, wanted = wantsCamera)
    var cameraFailure by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(wantsCamera) { if (wantsCamera) cameraFailure = null }
    val cameraIsLive = wantsCamera && camera.state == CameraPermissionState.Granted &&
        cameraFailure == null && !usesTestCamera && !LocalInspectionMode.current

    val recipient = flow.destination?.address
    val enteredSats = flow.enteredSats(balance)
    val exceedsBalance = step == SendFlow.Step.Amount && enteredSats > balance
    val format: (Long) -> String = { formatter.formatWalletSats(it, settings.useBitcoinSymbol) }
    // What stops a payment into the vault: it takes one payment, and it has
    // to be worth the fee of moving it back.
    val vaultNote = VaultSendRule.note(vaultState, recipient, enteredSats, format)
    val built = flow.selectedSend
    // A payment that reached the review some other way than Continue (a link
    // that names its amount) is held to the vault's rules there.
    val vaultRefusal = built?.takeIf { step == SendFlow.Step.Review }?.let { payment ->
        VaultSendRule.note(vaultState, recipient, payment.amountSats, format)
            ?: SendProblem.Other.message.takeIf {
                // The vault's own records have not been read yet.
                !VaultSendRule.allows(vaultState, recipient, payment.amountSats, walletState.transactions)
            }
    }
    val note = when (step) {
        SendFlow.Step.Amount -> if (exceedsBalance) SendAmountEntry.InsufficientBalanceNote else vaultNote
        SendFlow.Step.Review -> when {
            flow.feesUnavailable -> SendCopy.FeesUnavailable
            flow.isLoadingFees -> null
            else -> (flow.selected as? SendPreparation.Failed)?.reason?.message
                ?: vaultRefusal
                ?: "Network fee is unusually high".takeIf { built?.hasUnusuallyHighFee == true }
        }
        else -> null
    }

    // The amount on show: what was sent, what the review's payment carries,
    // what Max leaves after the fee, or what is on the keypad.
    val shownSats = flow.sent?.amountSats
        ?: built?.amountSats?.takeIf { step == SendFlow.Step.Review }
        ?: flow.maxAfterFee
        ?: enteredSats
    // What Max says after its word: what can be spent, then what the fee
    // took. Until the fee is known it keeps saying what can be spent, so the
    // capsule changes its words once and not twice.
    val maxDetail = built?.takeIf { flow.maxAfterFee != null }?.let { "less ${format(it.feeSats)} fee" }
        ?: format(balance)

    val landing = when {
        flow.refusal != null -> SendLanding(flow.refusal.orEmpty(), isCaution = true)
        !camera.hasCamera -> SendLanding(SendCopy.NoCamera)
        camera.state == CameraPermissionState.CanRequest ->
            SendLanding(SendCopy.CameraOff, blockAction = "turn the camera on")
        camera.state == CameraPermissionState.NeedsSettings ->
            SendLanding(SendCopy.CameraOffInSettings, blockAction = "open Settings")
        cameraFailure != null -> SendLanding(cameraFailure.orEmpty(), isCaution = true)
        else -> SendLanding(SendCopy.Hint)
    }

    val network = walletState.network
    val rejection = remember(network) { { code: String -> BitcoinRequestParser.parse(code, network).message } }

    SendPage(
        flow = flow,
        // With App Lock's sending switch on, the screen lock comes first; a
        // cancelled check leaves the review as it was.
        onSend = onSend@{
            if (authenticatingSend) return@onSend
            val targetPayment = built ?: return@onSend
            if (!walletState.isRuntimeReady || flow.isLoadingFees || !flow.canCommit || vaultRefusal != null) return@onSend
            val commit = { expectedId: Long ->
                if (walletManager.paymentNotifier?.isActive == true) askToNotify()
                flow.send(expectedId = expectedId)
            }
            if (settings.appLockEnabled && settings.lockBeforeSending) {
                authenticatingSend = true
                lockScope.launch {
                    try {
                        if (!appLockManager.authenticateToSend(lockActivity)) return@launch
                        val latestWallet = walletManager.state.value
                        val latestVault = vaultManager.state.value
                        val current = flow.selectedSend
                        if (latestWallet.isRuntimeReady &&
                            flow.step == SendFlow.Step.Review &&
                            !flow.isLoadingFees &&
                            current != null &&
                            current.id == targetPayment.id &&
                            VaultSendRule.allows(latestVault, current.address, current.amountSats, latestWallet.transactions)
                        ) {
                            commit(targetPayment.id)
                        }
                    } finally {
                        authenticatingSend = false
                    }
                }
            } else {
                commit(targetPayment.id)
            }
        },
        values = SendPageValues(
            balance = balance,
            showsEmptyState = showsEmptyState,
            shownSats = shownSats,
            exceedsBalance = exceedsBalance,
            primary = flow.entryContext.primary,
            btcPrice = entryFiatPrice,
            currencyCode = priceState.currencyCode,
            useBitcoinSymbol = settings.useBitcoinSymbol,
            note = note?.let { AmountNote(it, NoticeSeverity.Caution) },
            isVaultRecipient = recipient != null && vaultState.isNamedVault(recipient),
            maxDetail = maxDetail,
            canContinue = walletState.isRuntimeReady && enteredSats > 0L && !exceedsBalance && vaultNote == null &&
                VaultSendRule.allows(vaultState, recipient, enteredSats, walletState.transactions),
            canSend = walletState.isRuntimeReady && built != null && !flow.isLoadingFees && !authenticatingSend && vaultRefusal == null,
            recentBlocks = walletState.recentBlocks,
            // The block the sent payment is in, once the wallet has seen it.
            landedHeight = flow.sentTxid?.let { txid ->
                walletState.transactions.firstOrNull { it.id == txid }?.confirmedHeight
            },
        ),
        landing = landing,
        cameraIsLive = cameraIsLive,
        onPaste = {
            // The clipboard is only read when asked: a tap on Paste, never on arrival.
            haptics.perform(WalletHaptic.Selection)
            val pasted = clipboard.getText()?.text?.trim().orEmpty()
            if (pasted.isEmpty()) {
                flow.refuse(BitcoinRequestCopy.NotBitcoin)
            } else if (flow.read(pasted) is BitcoinRequestParse.Valid) {
                haptics.perform(WalletHaptic.Success)
            }
        },
        onEnterAddress = {
            haptics.perform(WalletHaptic.Selection)
            onEnterAddress()
        },
        onBlockAction = {
            haptics.perform(WalletHaptic.Selection)
            if (camera.state == CameraPermissionState.NeedsSettings) camera.openSettings() else camera.request()
        },
        onFlip = { settingsManager.setAmountDisplayPrimary(it.rawValue) },
        onToggleMax = {
            haptics.perform(WalletHaptic.Selection)
            flow.toggleMax(balance)
        },
        onFinished = onFinished,
        contentPadding = contentPadding,
        onReturnToVault = onReturnToVault,
    ) {
        // The live camera, in the block's face. A code that is not an address
        // is said under the window, and the camera looks again.
        QrCameraPreview(
            rejection = rejection,
            onCode = { code ->
                if (flow.step == SendFlow.Step.Landing && flow.read(code) is BitcoinRequestParse.Valid) {
                    haptics.perform(WalletHaptic.Success)
                }
            },
            onRejected = { message ->
                if (flow.step == SendFlow.Step.Landing) {
                    flow.refuse(message)
                    haptics.perform(WalletHaptic.Warning)
                }
            },
            onError = { cameraFailure = it },
        )
    }
}

/** What the Send page draws that is not the flow's own: the wallet's, the settings' and the vault's part. */
internal data class SendPageValues(
    val balance: Long,
    val showsEmptyState: Boolean,
    /** The amount on show, in satoshis. */
    val shownSats: Long,
    val exceedsBalance: Boolean = false,
    val primary: AmountDisplayPrimary,
    val btcPrice: Double?,
    val currencyCode: String,
    val useBitcoinSymbol: Boolean,
    /** A note about the amount, said in the conversion line's place. */
    val note: AmountNote?,
    /** The recipient is the wallet's own vault: it is named, not spelled out. */
    val isVaultRecipient: Boolean,
    val maxDetail: String?,
    val canContinue: Boolean,
    val canSend: Boolean,
    val recentBlocks: List<ChainBlock> = emptyList(),
    val landedHeight: Long? = null,
    /** A fixed clock for the sent face, for previews and screenshots. */
    val nowMillis: Long? = null,
    /** Holds the read code's cells at this moment, for screenshots. */
    val codeFrozenAt: Double? = null,
)

/**
 * The line under the window: what to do, or why something was not taken.
 * With [blockAction] the block is a button that turns the camera on, and
 * the words say what a tap does.
 */
internal data class SendLanding(
    val words: String,
    val isCaution: Boolean = false,
    val blockAction: String? = null,
)

/**
 * The Send tab as drawn. The window or the recipient's mark, over whichever
 * face is under it: the block is the same one throughout, so it can travel;
 * the faces under it trade places by a staged fade and never move.
 *
 * @param camera the live preview, shown in the block's face while [cameraIsLive].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SendPage(
    flow: SendFlow,
    values: SendPageValues,
    landing: SendLanding,
    cameraIsLive: Boolean,
    onPaste: () -> Unit,
    onEnterAddress: () -> Unit,
    onBlockAction: () -> Unit,
    onFlip: (AmountDisplayPrimary) -> Unit,
    onToggleMax: () -> Unit,
    onFinished: (showsHistory: Boolean) -> Unit,
    contentPadding: PaddingValues,
    onReturnToVault: () -> Unit = {},
    /** Sends the payment; SendScreen puts App Lock's check in front when it is on. */
    onSend: () -> Unit = { flow.send() },
    camera: @Composable () -> Unit = {},
) {
    val haptics = rememberWalletHaptics()
    // Holds the outgoing screen's frame intact while NavHost exits Send back to
    // the vault, so resetting SendFlow never flashes the scanner/landing window.
    var leavingForVault by remember { mutableStateOf(false) }
    var shownValues by remember { mutableStateOf(values) }
    if (!leavingForVault) shownValues = values
    var shownAmountRaw by remember { mutableStateOf(flow.amountRaw) }
    var shownIsUsingMax by remember { mutableStateOf(flow.isUsingMax) }
    if (!leavingForVault) {
        shownAmountRaw = flow.amountRaw
        shownIsUsingMax = flow.isUsingMax
    }
    val step = if (leavingForVault) SendFlow.Step.Amount else flow.step
    val back = {
        haptics.perform(WalletHaptic.Selection)
        if (flow.back()) {
            leavingForVault = true
            onReturnToVault()
        }
    }
    // One screen back at a time, for the system's Back as for the bar's.
    BackHandler(enabled = flow.canGoBack && !leavingForVault, onBack = back)

    Scaffold(
        modifier = Modifier
            .testTag(UiTestTags.SendScreen)
            .padding(contentPadding)
            // The shell scaffold's padding already carries the status-bar inset;
            // consume it so the nested TopAppBar doesn't apply it a second time.
            .consumeWindowInsets(contentPadding),
        topBar = {
            CenterAlignedTopAppBar(
                // The tab's name, and "Review" while the payment is checked over.
                title = { TitleWithSignet {
                    AnimatedContent(
                        targetState = if (step == SendFlow.Step.Review) "Review" else "Send",
                        // Staged, so "Send" and "Review" never stand on each other.
                        transitionSpec = { stagedFade() },
                        label = "send-title",
                    ) { title ->
                        Text(title, style = FeltTheme.type.sheetTitle)
                    }
                } },
                navigationIcon = {
                    AnimatedVisibility(
                        visible = flow.canGoBack || leavingForVault,
                        enter = fadeIn(quietSpec()),
                        exit = fadeOut(quietSpec()),
                    ) {
                        Box(Modifier.testTag(UiTestTags.SendBack)) { BarBackButton(onClick = back) }
                    }
                },
                expandedHeight = compactTopBarHeight(),
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { padding ->
        Crossfade(
            targetState = shownValues.showsEmptyState && !leavingForVault,
            animationSpec = quietSpec(),
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            label = "send-empty-or-page",
        ) { empty ->
            if (empty) {
                // With nothing to send, no address is asked for. Centred in
                // the page; where the room is short it scrolls instead of
                // being cut.
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .heightIn(min = maxHeight)
                            .padding(vertical = FeltTheme.spacing.section),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        SendEmptyState()
                    }
                }
            } else {
                SendSteps(
                    flow = flow,
                    values = shownValues,
                    step = step,
                    leavingForVault = leavingForVault,
                    amountRaw = shownAmountRaw,
                    isUsingMax = shownIsUsingMax,
                    landing = landing,
                    cameraIsLive = cameraIsLive,
                    onPaste = onPaste,
                    onEnterAddress = onEnterAddress,
                    onBlockAction = onBlockAction,
                    onFlip = onFlip,
                    onToggleMax = onToggleMax,
                    onFinished = onFinished,
                    onSend = onSend,
                    camera = camera,
                )
            }
        }
    }
}

/** The steps of a payment, on one page: the landing, and the page after the address. */
@Composable
private fun SendSteps(
    flow: SendFlow,
    values: SendPageValues,
    step: SendFlow.Step,
    leavingForVault: Boolean,
    amountRaw: String,
    isUsingMax: Boolean,
    landing: SendLanding,
    cameraIsLive: Boolean,
    onPaste: () -> Unit,
    onEnterAddress: () -> Unit,
    onBlockAction: () -> Unit,
    onFlip: (AmountDisplayPrimary) -> Unit,
    onToggleMax: () -> Unit,
    onFinished: (showsHistory: Boolean) -> Unit,
    onSend: () -> Unit,
    camera: @Composable () -> Unit,
) {
    val reduceMotion = rememberReducedMotion()
    val paying = flow.isPaying || leavingForVault
    val address = flow.destination?.address
    // The recipient last on the page. It keeps its place while the page it
    // stood on fades away after Back.
    var lastAddress by remember { mutableStateOf(address) }
    if (address != null && lastAddress != address) lastAddress = address
    var lastIsVault by remember { mutableStateOf(values.isVaultRecipient) }
    if (address != null && lastIsVault != values.isVaultRecipient) lastIsVault = values.isVaultRecipient
    val shownAddress = lastAddress
    val isVault = lastIsVault

    // The read address lights group by group, as the Receive tab's does when
    // it is copied. Nothing is read aloud by motion under reduced motion.
    val reading = rememberCopyReadingState()
    LaunchedEffect(step, address) {
        if (step == SendFlow.Step.Reading && address != null && !reduceMotion && !isVault) {
            reading.start(AddressGrouping.groups(address).size)
        } else if (step == SendFlow.Step.Landing) {
            reading.stop()
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val pageWidth = maxWidth
        val pageHeight = maxHeight
        val margin = HeroAmountMetrics.SideInset
        val density = LocalDensity.current
        val scrolls = density.fontScale >= 1.35f
        val addressStyle = sendGroupedAddressStyle()
        val measurer = rememberTextMeasurer()
        val rawMarkSide = recipientMarkSide()
        val besideWidth = (pageWidth - margin * 2 - rawMarkSide - RecipientGap).coerceAtLeast(0.dp)
        val twoGroupWidth = remember(addressStyle, density) {
            with(density) { measurer.measure("0000 0000", addressStyle, softWrap = false, maxLines = 1).size.width.toDp() }
        }
        // At large text sizes where two groups no longer fit beside the mark,
        // stack the address under the mark across the full width (iOS `stacksRecipient`).
        val stacksRecipient = !isVault && pageWidth > 0.dp && twoGroupWidth > besideWidth
        val markSide = if (stacksRecipient) minOf(rawMarkSide, RecipientPlace.StackedMarkCap) else rawMarkSide
        val beside = shownAddress?.let { measureGroupedAddress(it, besideWidth, style = addressStyle) }
        val under = shownAddress?.let { measureGroupedAddress(it, (pageWidth - margin * 2).coerceAtLeast(0.dp), style = addressStyle) }
        val activeAddressMeasure = if (stacksRecipient) under else beside
        val vaultName = vaultNameSize()
        val place = RecipientPlace(
            width = pageWidth,
            markSide = markSide,
            wordsHeight = if (isVault) vaultName.second else activeAddressMeasure?.height ?: 0.dp,
            stacked = stacksRecipient,
        )

        Box(
            modifier = if (scrolls && paying) {
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            } else {
                Modifier.fillMaxSize()
            },
        ) {
            Box(
                modifier = if (scrolls && paying) {
                    Modifier.fillMaxWidth().heightIn(min = pageHeight)
                } else {
                    Modifier.fillMaxSize()
                },
            ) {
        // The page after the address waits for the block to pass before it
        // shows, and leaves as any face does. Nothing in either face moves.
        AnimatedContent(
            targetState = paying,
            transitionSpec = {
                val arriving = if (targetState) FeltMotion.payFaceIn<Float>() else FeltMotion.stagedIn()
                (fadeIn(arriving) togetherWith fadeOut(FeltMotion.stagedOut())).using(null)
            },
            modifier = if (scrolls && paying) Modifier.fillMaxWidth().heightIn(min = pageHeight) else Modifier.fillMaxSize(),
            label = "send-face",
        ) { isPaying ->
            if (isPaying) {
                PayFace(
                    flow = flow,
                    values = values,
                    step = step,
                    amountRaw = amountRaw,
                    isUsingMax = isUsingMax,
                    place = place,
                    address = shownAddress,
                    groupsPerLine = activeAddressMeasure?.groupsPerLine ?: 2,
                    isVault = isVault,
                    scrolls = scrolls,
                    pageWidth = pageWidth,
                    pageHeight = pageHeight,
                    onFlip = onFlip,
                    onToggleMax = onToggleMax,
                    onFinished = onFinished,
                    onSend = onSend,
                )
            } else {
                LandingFace(
                    // An address is being read: the page is about to turn.
                    enabled = step == SendFlow.Step.Landing,
                    onPaste = onPaste,
                    onEnterAddress = onEnterAddress,
                )
            }
        }

        // The block shrinks into the mark and grows back, by scale and
        // offset alone. Reduced motion: nothing travels; one fades out as
        // the other fades in.
        // Read only where the block is drawn, so the carry redraws a layer
        // and recomposes nothing.
        val carry = animateFloatAsState(
            targetValue = if (paying) 1f else 0f,
            animationSpec = if (reduceMotion) snap() else FeltMotion.markCarry(),
            label = "send-mark-carry",
        )
        // With the camera off the block is a button: it gives a little under
        // the finger at once and comes back a touch slower, as every button
        // does. With animations off it dims instead.
        val interactionSource = remember { MutableInteractionSource() }
        val blockPressed by interactionSource.collectIsPressedAsState()
        val pressScale = rememberPressScale(interactionSource)
        val pressDim = animateFloatAsState(
            targetValue = if (blockPressed && reduceMotion) 0.85f else 1f,
            animationSpec = if (blockPressed) {
                MaterialTheme.motionScheme.fastEffectsSpec()
            } else {
                MaterialTheme.motionScheme.defaultEffectsSpec()
            },
            label = "send-block-press",
        )
        fun faceFor(isPaying: Boolean): SendWindowFace = when {
            isPaying && shownAddress != null -> SendWindowFace.Mark(shownAddress)
            address != null && step != SendFlow.Step.Landing -> SendWindowFace.Code(address)
            cameraIsLive -> SendWindowFace.Camera
            else -> SendWindowFace.Unread
        }
        val block: @Composable (Boolean, () -> Float) -> Unit = { isPaying, progress ->
            SendWindow(
                face = faceFor(isPaying),
                side = SendWindowSide,
                frozenAt = values.codeFrozenAt,
                modifier = Modifier
                    .testTag(UiTestTags.SendWindow)
                    .graphicsLayer {
                        val at = progress()
                        // The press gives from the block's centre, the carry from its corner.
                        val press = pressScale.value
                        val scale = lerp(1f, place.markScale, at) * press
                        val side = SendWindowSide.toPx()
                        transformOrigin = TransformOrigin(0f, 0f)
                        scaleX = scale
                        scaleY = scale
                        translationX = lerp(place.window.x.toPx(), place.mark.x.toPx(), at) + side * (1 - press) / 2
                        translationY = lerp(place.window.y.toPx(), place.mark.y.toPx(), at) + side * (1 - press) / 2
                        alpha = pressDim.value
                    },
                camera = { if (cameraIsLive) camera() },
            )
        }
        if (reduceMotion) {
            Crossfade(targetState = paying, animationSpec = FeltMotion.reducedFade(), label = "send-block") { isPaying ->
                Box(Modifier.fillMaxSize()) { block(isPaying) { if (isPaying) 1f else 0f } }
            }
        } else {
            block(paying) { carry.value }
        }

        // Under the window: what to do, why something was not taken, or the
        // address just read, whole. As the block leaves it is gone in 90 ms,
        // before the address beside the mark comes in with the page; on Back
        // it comes in again over the 210 ms after.
        val wordsAlpha = animateFloatAsState(
            targetValue = if (paying) 0f else 1f,
            animationSpec = if (paying) FeltMotion.stagedOut() else FeltMotion.stagedIn(),
            label = "send-landing-words-out",
        )
        val showsWords by remember(paying) { derivedStateOf { !paying || wordsAlpha.value > 0f } }
        if (showsWords) {
            val words = if (address != null && step != SendFlow.Step.Landing) {
                LandingWords.Read(address, isVault)
            } else {
                LandingWords.Line(landing.words, landing.isCaution)
            }
            Box(
                modifier = Modifier
                    .padding(top = place.wordsUnderWindow)
                    .fillMaxWidth()
                    .graphicsLayer { alpha = wordsAlpha.value }
                    .then(if (paying) Modifier.clearAndSetSemantics { } else Modifier),
                contentAlignment = Alignment.TopCenter,
            ) {
                AnimatedContent(
                    targetState = words,
                    transitionSpec = { stagedFade() },
                    contentAlignment = Alignment.TopCenter,
                    label = "send-landing-words",
                ) { shown ->
                    when (shown) {
                        is LandingWords.Read -> Box(
                            // Whole, in groups of four: this is where it is first seen.
                            Modifier.clearAndSetSemantics {
                                contentDescription = recipientLabel(shown.address, shown.isVault)
                            },
                        ) {
                            if (shown.isVault) {
                                VaultName()
                            } else {
                                GroupedAddressLines(
                                    address = shown.address,
                                    groupsPerLine = under?.groupsPerLine ?: 2,
                                    style = addressStyle,
                                    readingElapsed = { reading.elapsed },
                                )
                            }
                        }
                        is LandingWords.Line -> Text(
                            text = shown.text,
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (shown.isCaution) {
                                FeltTheme.colors.cautionText
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .padding(horizontal = 32.dp)
                                .testTag(if (shown.isCaution) UiTestTags.SendRefusal else UiTestTags.SendHint),
                        )
                    }
                }
            }
        }

        // With the camera turned off, the window turns it on. Otherwise the
        // block is only a picture, and so is the mark it becomes.
        if (step == SendFlow.Step.Landing && landing.blockAction != null) {
            Box(
                Modifier
                    .offset(place.window.x, place.window.y)
                    .size(SendWindowSide)
                    .clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        role = Role.Button,
                        onClick = onBlockAction,
                    )
                    .clearAndSetSemantics {
                        contentDescription = "Camera access is off"
                        role = Role.Button
                        onClick(label = landing.blockAction) {
                            onBlockAction()
                            true
                        }
                    },
            )
        }

        if (step == SendFlow.Step.Reading) {
            // The hold is for looking, not for waiting: a tap anywhere on the
            // page turns it now.
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) { detectTapGestures { flow.finishReading() } }
                    .clearAndSetSemantics { },
            )
        }
            }
        }
    }
}

private sealed interface LandingWords {
    data class Line(val text: String, val isCaution: Boolean) : LandingWords
    data class Read(val address: String, val isVault: Boolean) : LandingWords
}

/**
 * The two other ways an address arrives, where the Receive tab has Copy and
 * Share. They stand at the foot of the page; the block and its words are
 * drawn over the room above them.
 */
@Composable
private fun LandingFace(
    enabled: Boolean,
    onPaste: () -> Unit,
    onEnterAddress: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Spacer(Modifier.weight(1f))
        Row(
            modifier = Modifier
                .padding(horizontal = FeltTheme.spacing.comfortable)
                // The app-wide margin under a bottom button.
                .padding(bottom = FeltTheme.spacing.comfortable),
            horizontalArrangement = Arrangement.spacedBy(FeltTheme.spacing.default),
        ) {
            PrimaryButton(
                text = "Paste",
                onClick = onPaste,
                enabled = enabled,
                modifier = Modifier
                    .weight(1f)
                    .testTag(UiTestTags.SendPaste),
            )
            PrimaryButton(
                text = "Enter address",
                onClick = onEnterAddress,
                enabled = enabled,
                fitsLabel = true,
                modifier = Modifier
                    .weight(1f)
                    .testTag(UiTestTags.SendEnterAddress),
            )
        }
    }
}

/**
 * The page after the address: the recipient at its top, the amount under it,
 * Max under that, and then one thing at a time: the keypad, the speeds, what
 * happened. The recipient and the amount keep their places through all
 * three; only what is under them changes.
 */
@Composable
private fun PayFace(
    flow: SendFlow,
    values: SendPageValues,
    step: SendFlow.Step,
    amountRaw: String,
    isUsingMax: Boolean,
    place: RecipientPlace,
    address: String?,
    groupsPerLine: Int,
    isVault: Boolean,
    scrolls: Boolean,
    pageWidth: Dp,
    pageHeight: Dp,
    onFlip: (AmountDisplayPrimary) -> Unit,
    onToggleMax: () -> Unit,
    onFinished: (showsHistory: Boolean) -> Unit,
    onSend: () -> Unit,
) {
    val haptics = rememberWalletHaptics()
    val formatter = remember { AmountFormatter() }
    val margin = HeroAmountMetrics.SideInset
    val addressStyle = sendGroupedAddressStyle()
    val noteRoom = entryNoteRoom(values.note, pageWidth - margin * 2)
    // The amount is set once for the whole page, from the room the keypad
    // leaves it, so it is the same size when the speeds take the keypad's place.
    val scale = fittingEntryScale(
        height = pageHeight - (RecipientTop + place.rowHeight + AmountTop + MaxRoom + KeypadMinimum + FooterRoom),
        noteRoom = noteRoom,
    )
    Column(
        modifier = if (scrolls) Modifier.fillMaxWidth().heightIn(min = pageHeight) else Modifier.fillMaxSize(),
        verticalArrangement = if (scrolls) Arrangement.SpaceBetween else Arrangement.Top,
    ) {
        Column(Modifier.fillMaxWidth()) {
        // Who is being paid, read whole as one thing. It is not a button:
        // Back is the one way back, so a touch on the address while checking
        // it does nothing.
        Box(
            modifier = Modifier
                .padding(top = RecipientTop)
                .fillMaxWidth()
                .height(place.rowHeight)
                .testTag(UiTestTags.SendRecipient)
                .clearAndSetSemantics {
                    address?.let { contentDescription = recipientLabel(it, isVault) }
                },
        ) {
            Box(
                Modifier
                    .align(if (place.stacked) Alignment.TopStart else Alignment.CenterStart)
                    .offset(x = place.wordsOffset.x, y = place.wordsOffset.y),
            ) {
                when {
                    address == null -> Unit
                    isVault -> VaultName()
                    else -> GroupedAddressLines(
                        address = address,
                        groupsPerLine = groupsPerLine,
                        style = addressStyle,
                    )
                }
            }
        }

        AmountFlipDisplay(
            amountSats = values.shownSats,
            primary = values.primary,
            onFlip = onFlip,
            btcPrice = values.btcPrice,
            currencyCode = values.currencyCode,
            useBitcoinSymbol = values.useBitcoinSymbol,
            color = if (values.exceedsBalance && step == SendFlow.Step.Amount && values.shownSats > 0L) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            // The keys as typed, while they are being typed. Max, sub-cent link
            // amounts whose fiat entry rounded empty, and everything after the
            // keypad show a worked-out amount instead.
            entryRaw = amountRaw.takeIf {
                step == SendFlow.Step.Amount && !isUsingMax && !(flow.requestedSats != null && amountRaw.isEmpty())
            },
            entryScale = scale,
            primaryScale = scale,
            primaryAccessibilityPrefix = "Send amount",
            note = values.note,
            holdsNoteLine = true,
            entryMetrics = true,
            // On the recipient mark's margin, as on iOS: the mark, the
            // address, the amount and Max share one edge.
            alignment = Alignment.Start,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = AmountTop)
                // Kept off the screen's edges, so a long amount shrinks to
                // fit instead of running up to them.
                .padding(horizontal = margin)
                .testTag(UiTestTags.SendAmount),
        )

        // Max keeps its room when it is not offered, so nothing under it moves.
        Box(
            Modifier.fillMaxWidth().height(MaxRoom).padding(horizontal = margin),
            contentAlignment = Alignment.CenterStart,
        ) {
            androidx.compose.animation.AnimatedVisibility(
                visible = step == SendFlow.Step.Amount && values.balance > 0L,
                enter = fadeIn(quietSpec()),
                exit = fadeOut(quietSpec()),
            ) {
                MaxCapsule(isOn = isUsingMax, detail = values.maxDetail, onToggle = onToggleMax)
            }
        }
        }

        val lower = when {
            flow.hasCommitted -> LowerFace.Status
            step == SendFlow.Step.Review -> LowerFace.Speeds
            else -> LowerFace.Keypad
        }
        // A payment's last word stays on the result while it fades away.
        val phase = when (step) {
            SendFlow.Step.Sending -> SendStatusPhase.Sending
            SendFlow.Step.Sent -> SendStatusPhase.Sent
            SendFlow.Step.Unconfirmed -> SendStatusPhase.Unconfirmed
            SendFlow.Step.Failed ->
                SendStatusPhase.Failed(flow.failureMessage ?: SendProblem.Other.message)
            else -> null
        }
        var lastPhase by remember { mutableStateOf<SendStatusPhase>(phase ?: SendStatusPhase.Sending) }
        if (phase != null && lastPhase != phase) lastPhase = phase
        val sent = flow.sent
        Column(
            modifier = if (scrolls) Modifier.fillMaxWidth() else Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = if (scrolls) Arrangement.Bottom else Arrangement.Top,
        ) {
        Box(
            modifier = if (scrolls) {
                Modifier.fillMaxWidth().heightIn(min = KeypadMinimum)
            } else {
                Modifier.weight(1f).fillMaxWidth()
            },
        ) {
            // The keypad, the speeds and the result trade places by the
            // staged fade, each where it stands. None of them moves.
            LowerFaceSlot(visible = lower == LowerFace.Keypad, modifier = Modifier.align(Alignment.BottomCenter)) {
                // Max's amount is the wallet's, not something typed, and what
                // shows is less the fee. So the keys see nothing typed while
                // Max is on: a digit starts a new amount, and Delete turns
                // Max off.
                NumberPad(
                    amount = if (flow.isUsingMax) "" else flow.amountRaw,
                    onAmountChange = { flow.type(it) },
                    decimals = if (values.primary == AmountDisplayPrimary.Fiat) 2 else 0,
                    onDeleteWhenEmpty = {
                        when {
                            flow.isUsingMax -> onToggleMax()
                            flow.requestedSats != null -> flow.clearRequestedAmount()
                        }
                    },
                    modifier = Modifier
                        .padding(top = FeltTheme.spacing.default)
                        .padding(horizontal = margin),
                )
            }
            LowerFaceSlot(visible = lower == LowerFace.Speeds, modifier = Modifier.align(Alignment.BottomCenter)) {
                FeeSpeedTiles(
                    selected = flow.speed,
                    fees = flow.fees.mapValues { formatter.formatWalletSats(it.value, values.useBitcoinSymbol) },
                    isLoading = flow.isLoadingFees,
                    onSelect = { flow.choose(it) },
                    modifier = Modifier.padding(horizontal = FeltTheme.spacing.comfortable),
                )
            }
            LowerFaceSlot(
                visible = lower == LowerFace.Status,
                modifier = if (scrolls) Modifier.fillMaxWidth() else Modifier.fillMaxSize(),
            ) {
                Column(if (scrolls) Modifier.fillMaxWidth() else Modifier.fillMaxSize()) {
                    Box(
                        modifier = (if (scrolls) Modifier.padding(vertical = FeltTheme.spacing.section) else Modifier.weight(1f))
                            .fillMaxWidth()
                            .testTag(UiTestTags.SendStatus),
                        contentAlignment = Alignment.Center,
                    ) {
                        SendStatusBlock(
                            phase = lastPhase,
                            sentAtMillis = flow.sentAtMillis,
                            expectedWaitMillis = flow.expectedWaitMillis,
                            blocks = values.recentBlocks,
                            landedHeight = values.landedHeight,
                            nowMillis = values.nowMillis,
                        )
                    }
                    // The fee and the total belong on the result, after the
                    // payment. Their line keeps its room while it goes out.
                    val showsFacts = step == SendFlow.Step.Sent && sent != null
                    val factsAlpha by animateFloatAsState(if (showsFacts) 1f else 0f, quietSpec(), label = "send-facts")
                    SendFactsLine(
                        fee = formatter.formatWalletSats(sent?.feeSats ?: 0L, values.useBitcoinSymbol),
                        total = formatter.formatWalletSats(sent?.totalSats ?: 0L, values.useBitcoinSymbol),
                        modifier = Modifier
                            .padding(horizontal = FeltTheme.spacing.section)
                            .graphicsLayer { alpha = factsAlpha }
                            .then(if (showsFacts) Modifier else Modifier.clearAndSetSemantics { }),
                    )
                }
            }
        }

        // One button's place for the whole page: Continue, then Send, then
        // Done. Each word gives way to the next where it stands.
        val button = when (step) {
            SendFlow.Step.Landing, SendFlow.Step.Reading, SendFlow.Step.Amount -> FooterButton(
                text = "Continue",
                tag = UiTestTags.SendContinue,
                enabled = values.canContinue,
            ) {
                haptics.perform(WalletHaptic.Selection)
                flow.continueToReview()
            }
            SendFlow.Step.Review -> if (flow.feesUnavailable) {
                FooterButton(text = "Try Again", tag = UiTestTags.SendFeesRetry) { flow.loadFees() }
            } else {
                FooterButton(
                    text = flow.selectedSend
                        ?.let { sendCommitLabel(formatter.formatWalletSats(it.amountSats, values.useBitcoinSymbol)) }
                        ?: "Send",
                    tag = UiTestTags.SendPaymentSubmit,
                    enabled = values.canSend && flow.canCommit,
                ) {
                    haptics.perform(WalletHaptic.Selection)
                    onSend()
                }
            }
            // The button's place is held while the payment goes out, so Done
            // does not shift the page as it comes in.
            SendFlow.Step.Sending -> FooterButton(text = " ", tag = null, enabled = false, hidden = true) {}
            // The payment already happened; Done just clears the tab.
            SendFlow.Step.Sent -> FooterButton(text = "Done", tag = UiTestTags.SendDone) { onFinished(false) }
            // Nothing to retry: History is where the payment shows until it resolves.
            SendFlow.Step.Unconfirmed ->
                FooterButton(text = "View in History", tag = UiTestTags.SendViewHistory) { onFinished(true) }
            SendFlow.Step.Failed -> FooterButton(text = "Try Again", tag = UiTestTags.SendRetry) { flow.retry() }
        }
        val buttonAlpha by animateFloatAsState(if (button.hidden) 0f else 1f, quietSpec(), label = "send-button")
        PrimaryButton(
            text = button.text,
            onClick = button.onClick,
            enabled = button.enabled,
            // Two lines at most: the amount may go under "Send", but shrinks
            // rather than breaking in the middle of its digits.
            fitsLabel = true,
            modifier = Modifier
                .padding(horizontal = FeltTheme.spacing.comfortable)
                .padding(top = FooterTop, bottom = FeltTheme.spacing.comfortable)
                // One height for every word the button takes, so Send stands
                // exactly where Continue stood, and Done where Send did.
                .height(footerButtonHeight())
                .then(if (button.tag != null) Modifier.testTag(button.tag) else Modifier)
                .graphicsLayer { alpha = buttonAlpha }
                .then(if (button.hidden) Modifier.clearAndSetSemantics { } else Modifier),
        )
        }
    }
}

private enum class LowerFace { Keypad, Speeds, Status }

private class FooterButton(
    val text: String,
    val tag: String?,
    val enabled: Boolean = true,
    val hidden: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * The footer's button at one line of its label, measured. Left to size
 * itself, "Send ₿2,500" stood a pixel taller than "Continue" in the same
 * place. A label too long for the line is set smaller to fit, and never cut.
 */
@Composable
private fun footerButtonHeight(): Dp {
    val style = FeltTheme.type.buttonLabel
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(style, density) {
        val line = measurer.measure("Continue", style, maxLines = 1).size.height
        with(density) { max(FooterButtonMinimum, line.toDp() + FooterButtonPadding * 2) }
    }
}

/** The app's button: 56 tall at least, its label with 18 above and below. */
private val FooterButtonMinimum = 56.dp
private val FooterButtonPadding = 18.dp

/** One of the faces under the amount: it fades through where it stands, and takes no part in layout while it does. */
@Composable
private fun LowerFaceSlot(
    visible: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(FeltMotion.stagedIn()),
        exit = fadeOut(FeltMotion.stagedOut()),
    ) {
        content()
    }
}

/**
 * One of the Send page's faces giving way to the next where it stands: the
 * leaving one gone in 90 ms, the arriving one in over the 210 ms after, both
 * on the strong ease-out, with no size animation (iOS `SharedAxis.fadeThrough`).
 */
internal fun stagedFade(): ContentTransform = ContentTransform(
    targetContentEnter = fadeIn(FeltMotion.stagedIn()),
    initialContentExit = fadeOut(FeltMotion.stagedOut()),
    sizeTransform = null,
)

/**
 * "Send" and the amount, the amount held together: a space inside it
 * ("25,000 sat") becomes a no-break space, so the label can only wrap
 * between the verb and the amount.
 */
internal fun sendCommitLabel(amount: String): String = "Send ${amount.replace(' ', '\u00A0')}"

/** What TalkBack says for the recipient: one thing, read whole. */
private fun recipientLabel(address: String, isVault: Boolean): String =
    "Recipient ${if (isVault) VaultSendRule.RECIPIENT else address}"

/** A vault's address reads "Quantum vault" in the address's place. */
@Composable
private fun VaultName() {
    Text(
        text = VaultSendRule.RECIPIENT,
        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
    )
}

@Composable
private fun vaultNameSize(): Pair<Dp, Dp> {
    val style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(style, density) {
        val size = measurer.measure(VaultSendRule.RECIPIENT, style, maxLines = 1).size
        with(density) { size.width.toDp() to size.height.toDp() }
    }
}

/** The mark: the block at the height of the address's lines, a little larger at a large text size. */
@Composable
private fun recipientMarkSide(): Dp = MarkSide * LocalDensity.current.fontScale.coerceIn(1f, 1.5f)

/** The block on the landing: about the Receive tab's code. */
internal val SendWindowSide = 264.dp

private val MarkSide = 44.dp
private val RecipientTop = 8.dp
private val RecipientGap = 12.dp
private val AmountTop = 14.dp
private val MaxRoom = 48.dp
private val FooterTop = 12.dp

/** The footer: its top margin, the button and the margin under it. */
private val FooterRoom = FooterTop + 56.dp + 16.dp

/** The keypad at its smallest: four rows of keys and the gaps between them, and the room over it. */
private val KeypadMinimum = NumberPadMinimumKeyHeight * 4 + 10.dp * 3 + 12.dp

/**
 * Where the block and the address stand (iOS `RecipientPlace`): under the
 * bar on the landing, and as the mark and its address at the top of the page
 * that follows. The block is laid out once, at the landing's size; the mark
 * is the same block scaled down, so going from one to the other is a scale
 * and an offset.
 *
 * The mark stands on the page's margin with the address beside it, for an
 * address and for the vault's name alike.
 *
 * @param width the page's width.
 * @param markSide the mark's side.
 * @param wordsHeight the address as set beside the mark, or the vault's name.
 */
internal class RecipientPlace(
    val width: Dp,
    val markSide: Dp,
    val wordsHeight: Dp,
    /** True at large text sizes where two 4-character groups no longer fit beside the mark. */
    val stacked: Boolean = false,
) {
    /** What the mark and its address take: one row, or the mark with the address under it. */
    val rowHeight: Dp = if (stacked) {
        markSide + StackGap + max(wordsHeight, MinimumRow)
    } else {
        max(max(markSide, wordsHeight), MinimumRow)
    }

    val markScale: Float = markSide / SendWindowSide

    /** The block, centred under the bar. */
    val window: DpOffset = DpOffset((width - SendWindowSide) / 2, WindowTop)

    /**
     * Where the row starts: the page's margin, whatever stands beside the
     * mark. A short name such as the vault's sits where an address does.
     */
    private val rowStart: Dp = HeroAmountMetrics.SideInset

    /** The mark, at the start of its row (top-aligned when stacked, vertically centred otherwise). */
    val mark: DpOffset = DpOffset(rowStart, RecipientTop + if (stacked) 0.dp else (rowHeight - markSide) / 2)

    /** Where the address starts: beside the mark, or flush-left under it when [stacked]. */
    val wordsStart: Dp = if (stacked) rowStart else rowStart + markSide + RecipientGap

    val wordsOffset: DpOffset = if (stacked) {
        DpOffset(rowStart, markSide + StackGap + (max(wordsHeight, MinimumRow) - wordsHeight) / 2)
    } else {
        DpOffset(wordsStart, 0.dp)
    }

    /** The top of the words' row under the block. */
    val wordsUnderWindow: Dp = WindowTop + SendWindowSide + RecipientGap

    companion object {
        private val WindowTop = 10.dp
        private val MinimumRow = 48.dp
        private val StackGap = 8.dp
        val StackedMarkCap = 72.dp
    }
}

// region The camera's permission

/** Where the tab stands with the camera, and what a tap on the block does about it. */
@Stable
private class CameraAccess(
    val state: CameraPermissionState,
    val hasCamera: Boolean,
    val request: () -> Unit,
    val openSettings: () -> Unit,
)

/**
 * Asks for the camera the first time the tab has a use for it, as the
 * iPhone's Send tab does, and never again by itself: after a refusal the
 * block says so, and a tap on it asks once more or opens Settings.
 */
@Composable
private fun rememberCameraAccess(usesTestCamera: Boolean, wanted: Boolean): CameraAccess {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val hasCamera = remember(context) { usesTestCamera || context.hasAnyCamera() }
    var state by remember {
        mutableStateOf(
            if (usesTestCamera || context.hasCameraPermission()) {
                CameraPermissionState.Granted
            } else {
                CameraPermissionState.Checking
            },
        )
    }
    fun canShowRationale(): Boolean =
        activity?.let { ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.CAMERA) } ?: false
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        state = cameraPermissionResultState(granted = granted, canShowRationale = canShowRationale())
    }
    val request = {
        CameraAsked.mark(context)
        state = CameraPermissionState.Requesting
        launcher.launch(Manifest.permission.CAMERA)
    }
    LaunchedEffect(wanted, state) {
        if (!wanted || !hasCamera || state != CameraPermissionState.Checking) return@LaunchedEffect
        if (CameraAsked.read(context)) {
            // Asked before and refused: Android only shows its question
            // again while it would still explain itself.
            state = cameraPermissionResultState(granted = false, canShowRationale = canShowRationale())
        } else {
            request()
        }
    }
    DisposableEffect(lifecycleOwner, context) {
        // Back from Settings, or from the system's question.
        val observer = LifecycleEventObserver { _, event ->
            if (usesTestCamera || event != Lifecycle.Event.ON_RESUME) return@LifecycleEventObserver
            if (context.hasCameraPermission()) {
                state = CameraPermissionState.Granted
            } else if (state == CameraPermissionState.Granted) {
                state = cameraPermissionResultState(granted = false, canShowRationale = canShowRationale())
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return CameraAccess(
        state = state,
        hasCamera = hasCamera,
        request = request,
        openSettings = {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.fromParts("package", context.packageName, null)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                },
            )
        },
    )
}

/**
 * Whether the camera has been asked for once. Android does not say: a camera
 * never asked for and one refused for good look the same to an app, and only
 * the first may be asked without a tap.
 */
private object CameraAsked {
    private const val FILE = "felt.camera"
    private const val KEY = "asked"

    fun read(context: Context): Boolean =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun mark(context: Context) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(KEY, true).apply()
    }
}

// endregion
