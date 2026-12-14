package com.swedishfrenchpress.felt.ui.settings

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.Bitcoin.AddressGrouping
import com.swedishfrenchpress.felt.Core.WalletHaptic
import com.swedishfrenchpress.felt.Core.rememberWalletHaptics
import com.swedishfrenchpress.felt.ui.components.BarBackButton
import com.swedishfrenchpress.felt.ui.components.BarTitle
import com.swedishfrenchpress.felt.ui.components.CopyButton
import com.swedishfrenchpress.felt.ui.components.GhostButton
import com.swedishfrenchpress.felt.ui.components.GroupedAddressLines
import com.swedishfrenchpress.felt.ui.components.QrCard
import com.swedishfrenchpress.felt.ui.components.TextButtonContext
import com.swedishfrenchpress.felt.ui.components.compactTopBarHeight
import com.swedishfrenchpress.felt.ui.components.openInBrowser
import com.swedishfrenchpress.felt.ui.components.rememberCopyReadingState
import com.swedishfrenchpress.felt.ui.components.sendGroupedAddressStyle
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import com.swedishfrenchpress.felt.ui.theme.FeltTheme
import com.swedishfrenchpress.felt.ui.theme.quietSpec
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val COPIED_HOLD_MS = 1_500L
private val DONATE_QR_SIZE = 196.dp
private val DONATE_CONTENT_MAX_WIDTH = 480.dp
private val DONATE_CONTROL_MAX_WIDTH = 360.dp

/**
 * Settings, Donate: lets users support felt in bitcoin (on-chain, Lightning,
 * or silent payment), Monero, Ethereum, Solana, or fiat via Stripe. Reuses
 * the copy, addresses, and QR payloads from `website/donate/index.html`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DonateScreen(
    onClose: () -> Unit,
    contentPadding: PaddingValues,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val haptics = rememberWalletHaptics()
    val scope = rememberCoroutineScope()
    val reading = rememberCopyReadingState()
    val reduceMotion = rememberReducedMotion()

    var selectedCoin by rememberSaveable { mutableStateOf(DonationCoin.Bitcoin) }
    var selectedBitcoinWay by rememberSaveable { mutableStateOf(BitcoinDonationWay.OnChain) }
    var copied by remember { mutableStateOf(false) }
    var copiedResetJob by remember { mutableStateOf<Job?>(null) }
    var savedQr by remember { mutableStateOf(false) }
    var savedResetJob by remember { mutableStateOf<Job?>(null) }
    var savingQr by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }

    val option = DonationCatalog.option(selectedCoin, selectedBitcoinWay)

    LaunchedEffect(option) {
        reading.stop()
        copiedResetJob?.cancel()
        copied = false
        savedResetJob?.cancel()
        savedQr = false
    }

    fun copyAddress() {
        clipboard.setText(AnnotatedString(option.address))
        if (!option.isPlainAddress && !reduceMotion) {
            val groups = AddressGrouping.groups(option.address).size
            if (reading.start(groups)) {
                haptics.copyReading(groups)
            }
        } else {
            haptics.perform(WalletHaptic.LightImpact)
        }
        copied = true
        copiedResetJob?.cancel()
        copiedResetJob = scope.launch {
            delay(COPIED_HOLD_MS)
            copied = false
        }
    }

    fun downloadQr() {
        if (savingQr) return
        val target = option
        savingQr = true
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                DonationQrExporter.saveToGallery(context, target)
            }
            savingQr = false
            if (option != target) return@launch
            if (saved) {
                haptics.perform(WalletHaptic.Success)
                savedQr = true
                savedResetJob?.cancel()
                savedResetJob = scope.launch {
                    delay(COPIED_HOLD_MS)
                    savedQr = false
                }
            } else {
                haptics.perform(WalletHaptic.Error)
                snackbar.showSnackbar("Couldn't save QR code.")
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        modifier = Modifier
            .testTag(UiTestTags.DonateScreen)
            .padding(contentPadding)
            .consumeWindowInsets(contentPadding),
        topBar = {
            CenterAlignedTopAppBar(
                expandedHeight = compactTopBarHeight(),
                title = { BarTitle("Donate") },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                navigationIcon = {
                    BarBackButton(onClick = onClose)
                },
            )
        },
    ) { padding ->
        DonateContent(
            selectedCoin = selectedCoin,
            selectedBitcoinWay = selectedBitcoinWay,
            copied = copied,
            savedQr = savedQr,
            savingQr = savingQr,
            readingElapsed = { reading.elapsed },
            readingGroups = reading.groups,
            onSelectCoin = { coin ->
                if (coin != selectedCoin) {
                    haptics.perform(WalletHaptic.Selection)
                    selectedCoin = coin
                }
            },
            onSelectBitcoinWay = { way ->
                if (way != selectedBitcoinWay) {
                    haptics.perform(WalletHaptic.Selection)
                    selectedBitcoinWay = way
                }
            },
            onCopy = ::copyAddress,
            onDownloadQr = ::downloadQr,
            onOpenFiat = {
                haptics.perform(WalletHaptic.Selection)
                context.openInBrowser(DonationCatalog.FiatUrl)
            },
            modifier = Modifier.padding(padding),
        )
    }
}

/**
 * The Donate body without navigation chrome, so screenshot tests can render
 * each state directly.
 */
@Composable
internal fun DonateContent(
    selectedCoin: DonationCoin,
    selectedBitcoinWay: BitcoinDonationWay,
    copied: Boolean,
    savedQr: Boolean = false,
    savingQr: Boolean = false,
    readingElapsed: () -> Double?,
    readingGroups: Int,
    onSelectCoin: (DonationCoin) -> Unit,
    onSelectBitcoinWay: (BitcoinDonationWay) -> Unit,
    onCopy: () -> Unit,
    onDownloadQr: () -> Unit = {},
    onOpenFiat: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val option = DonationCatalog.option(selectedCoin, selectedBitcoinWay)
    val fontScale = LocalDensity.current.fontScale
    val isLargeText = fontScale >= 1.3f

    Box(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = DONATE_CONTENT_MAX_WIDTH)
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(top = 4.dp, bottom = FeltTheme.spacing.section),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = DonationCatalog.Headline,
                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(FeltTheme.spacing.snug))
            Text(
                text = DonationCatalog.Lede,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(14.dp))

            CoinSelectorRow(
                selectedCoin = selectedCoin,
                onSelectCoin = onSelectCoin,
            )

            Spacer(Modifier.height(12.dp))

            QrCard(
                content = option.qrPayload,
                size = DONATE_QR_SIZE,
                copyText = option.address,
                shareText = option.address,
                shareSubject = option.copySubject,
                onCopy = onCopy,
                onDownload = onDownloadQr,
                readingElapsed = readingElapsed,
                readingGroups = readingGroups,
                contentDescriptionLabel = "QR code for ${option.name}. Long press for copy and share options.",
                modifier = Modifier.testTag(UiTestTags.DonateQr),
            )

            Spacer(Modifier.height(14.dp))

            MethodSlot(
                selectedCoin = selectedCoin,
                selectedBitcoinWay = selectedBitcoinWay,
                optionName = option.name,
                isLargeText = isLargeText,
                onSelectBitcoinWay = onSelectBitcoinWay,
            )

            Spacer(Modifier.height(12.dp))

            val sideBySidePadding = PaddingValues(horizontal = 12.dp, vertical = 18.dp)
            if (isLargeText) {
                Column(
                    modifier = Modifier
                        .widthIn(max = DONATE_CONTROL_MAX_WIDTH)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CopyButton(
                        copied = copied,
                        label = "Copy",
                        clickLabel = "Copies the ${option.copySubject}",
                        onClick = onCopy,
                        modifier = Modifier.testTag(UiTestTags.DonateCopy),
                    )
                    CopyButton(
                        copied = savedQr,
                        label = "Download QR",
                        confirmedLabel = "Saved",
                        clickLabel = "Saves the ${option.name} QR code to your gallery",
                        onClick = onDownloadQr,
                        enabled = !savingQr,
                        modifier = Modifier.testTag(UiTestTags.DonateDownloadQr),
                    )
                }
            } else {
                Row(
                    modifier = Modifier
                        .widthIn(max = DONATE_CONTROL_MAX_WIDTH)
                        .fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CopyButton(
                        copied = copied,
                        label = "Copy",
                        clickLabel = "Copies the ${option.copySubject}",
                        contentPadding = sideBySidePadding,
                        onClick = onCopy,
                        modifier = Modifier
                            .weight(1f)
                            .testTag(UiTestTags.DonateCopy),
                    )
                    CopyButton(
                        copied = savedQr,
                        label = "Download QR",
                        confirmedLabel = "Saved",
                        clickLabel = "Saves the ${option.name} QR code to your gallery",
                        contentPadding = sideBySidePadding,
                        onClick = onDownloadQr,
                        enabled = !savingQr,
                        modifier = Modifier
                            .weight(1f)
                            .testTag(UiTestTags.DonateDownloadQr),
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            DonateAddressBlock(
                option = option,
                readingElapsed = readingElapsed,
                reserveLongestHeight = !isLargeText,
                onCopy = onCopy,
            )

            Spacer(Modifier.height(10.dp))

            GhostButton(
                text = DonationCatalog.FiatLinkTitle,
                onClick = onOpenFiat,
                context = TextButtonContext.Compact,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag(UiTestTags.DonateFiat),
            )

            Text(
                text = DonationCatalog.Thanks,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun CoinSelectorRow(
    selectedCoin: DonationCoin,
    onSelectCoin: (DonationCoin) -> Unit,
) {
    val reduceMotion = rememberReducedMotion()
    Row(
        modifier = Modifier
            .horizontalScroll(rememberScrollState())
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DonationCoin.entries.forEach { coin ->
            val selected = coin == selectedCoin
            val container by animateColorAsState(
                targetValue = if (selected) {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
                } else {
                    Color.Transparent
                },
                animationSpec = if (reduceMotion) snap() else quietSpec(),
                label = "donate-coin-container-${coin.id}",
            )
            val ink by animateColorAsState(
                targetValue = if (selected) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                animationSpec = if (reduceMotion) snap() else quietSpec(),
                label = "donate-coin-ink-${coin.id}",
            )
            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(CircleShape)
                    .selectable(
                        selected = selected,
                        role = Role.Tab,
                        onClick = { onSelectCoin(coin) },
                    )
                    .testTag(UiTestTags.donateCoin(coin.id)),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(container)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = coin.title,
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                        color = ink,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/**
 * Holds the Material 3 segmented control for Bitcoin and the coin name for the
 * other coins in one shared slot so Copy never shifts vertically when switching.
 */
@Composable
private fun MethodSlot(
    selectedCoin: DonationCoin,
    selectedBitcoinWay: BitcoinDonationWay,
    optionName: String,
    isLargeText: Boolean,
    onSelectBitcoinWay: (BitcoinDonationWay) -> Unit,
) {
    if (isLargeText) {
        if (selectedCoin == DonationCoin.Bitcoin) {
            Column(
                modifier = Modifier
                    .widthIn(max = DONATE_CONTROL_MAX_WIDTH)
                    .fillMaxWidth()
                    .selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BitcoinDonationWay.entries.forEach { way ->
                    val selected = way == selectedBitcoinWay
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                MaterialTheme.colorScheme.onSurface.copy(
                                    alpha = if (selected) 0.12f else 0.05f,
                                ),
                            )
                            .selectable(
                                selected = selected,
                                role = Role.RadioButton,
                                onClick = { onSelectBitcoinWay(way) },
                            )
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = way.title,
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        if (selected) {
                            Icon(
                                imageVector = Icons.Outlined.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        } else {
            Text(
                text = optionName,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
        }
        return
    }

    val isBitcoin = selectedCoin == DonationCoin.Bitcoin
    Box(
        modifier = Modifier
            .widthIn(max = DONATE_CONTROL_MAX_WIDTH)
            .fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        SingleChoiceSegmentedButtonRow(
            modifier = Modifier
                .fillMaxWidth()
                .alpha(if (isBitcoin) 1f else 0f)
                .then(
                    if (!isBitcoin) {
                        Modifier.clearAndSetSemantics { hideFromAccessibility() }
                    } else {
                        Modifier
                    },
                ),
        ) {
            val ways = BitcoinDonationWay.entries
            ways.forEachIndexed { index, way ->
                SegmentedButton(
                    selected = way == selectedBitcoinWay,
                    onClick = { if (isBitcoin) onSelectBitcoinWay(way) },
                    enabled = isBitcoin,
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = ways.size),
                    icon = {},
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                    colors = SegmentedButtonDefaults.colors(
                        activeContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        activeContentColor = MaterialTheme.colorScheme.onSurface,
                        activeBorderColor = MaterialTheme.colorScheme.outlineVariant,
                        inactiveContainerColor = Color.Transparent,
                        inactiveContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        inactiveBorderColor = MaterialTheme.colorScheme.outlineVariant,
                    ),
                ) {
                    Text(
                        text = way.title,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontWeight = if (way == selectedBitcoinWay) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        if (!isBitcoin) {
            Text(
                text = optionName,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun DonateAddressBlock(
    option: DonationOption,
    readingElapsed: () -> Double?,
    reserveLongestHeight: Boolean,
    onCopy: () -> Unit,
) {
    val style = sendGroupedAddressStyle()
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val reduceMotion = rememberReducedMotion()

    BoxWithConstraints(
        modifier = Modifier
            .widthIn(max = DONATE_CONTROL_MAX_WIDTH)
            .fillMaxWidth(),
        contentAlignment = Alignment.TopCenter,
    ) {
        val available = constraints.maxWidth - with(density) { 24.dp.roundToPx() }
        val groupsPerLine = remember(available, style, density) {
            AddressGrouping.groupsPerLine { count ->
                val line = "0".repeat(AddressGrouping.lineLength(count))
                measurer.measure(line, style, softWrap = false, maxLines = 1).size.width <= available
            }
        }

        Box(
            modifier = Modifier
                .clip(MaterialTheme.shapes.medium)
                .clickable(
                    onClickLabel = "Copies the ${option.copySubject}",
                    role = Role.Button,
                    onClick = onCopy,
                )
                .semantics { contentDescription = "${option.name} address, ${option.address}" }
                .testTag(UiTestTags.DonateAddress)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            contentAlignment = Alignment.TopCenter,
        ) {
            if (reserveLongestHeight) {
                Box(
                    modifier = Modifier
                        .alpha(0f)
                        .clearAndSetSemantics { hideFromAccessibility() },
                ) {
                    GroupedAddressLines(
                        address = DonationCatalog.longestAddress,
                        groupsPerLine = groupsPerLine,
                        style = style,
                    )
                }
            }

            Crossfade(
                targetState = option,
                animationSpec = if (reduceMotion) snap() else quietSpec(),
                label = "donate-address",
            ) { shown ->
                if (shown.isPlainAddress) {
                    Text(
                        text = shown.address,
                        style = style,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.clearAndSetSemantics {},
                    )
                } else {
                    GroupedAddressLines(
                        address = shown.address,
                        groupsPerLine = groupsPerLine,
                        style = style,
                        readingElapsed = if (shown == option) readingElapsed else { { null } },
                    )
                }
            }
        }
    }
}
