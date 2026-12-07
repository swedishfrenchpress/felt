package com.swedishfrenchpress.felt.ui.vault

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.DateDisplay
import com.swedishfrenchpress.felt.Core.TransactionDisplay
import com.swedishfrenchpress.felt.Core.Vault.EspressoChecks
import com.swedishfrenchpress.felt.Core.Vault.VaultStatus
import com.swedishfrenchpress.felt.Core.Vault.VaultWay
import com.swedishfrenchpress.felt.ui.components.AmountHero
import com.swedishfrenchpress.felt.ui.components.AmountText
import com.swedishfrenchpress.felt.ui.components.Artwork
import com.swedishfrenchpress.felt.ui.components.EmptyState
import com.swedishfrenchpress.felt.ui.components.ExplorerLinkRow
import com.swedishfrenchpress.felt.ui.components.HeroAmountMetrics
import com.swedishfrenchpress.felt.ui.components.InlineNotice
import com.swedishfrenchpress.felt.ui.components.InspectorRow
import com.swedishfrenchpress.felt.ui.components.InspectorRowStyle
import com.swedishfrenchpress.felt.ui.components.NoticeSeverity
import com.swedishfrenchpress.felt.ui.components.PrimaryButton
import com.swedishfrenchpress.felt.ui.components.SectionHeader
import com.swedishfrenchpress.felt.ui.components.SpinnerRing
import com.swedishfrenchpress.felt.ui.components.ToolbarIcon
import com.swedishfrenchpress.felt.ui.components.scrollEndDivider
import com.swedishfrenchpress.felt.ui.testing.UiTestTags
import com.swedishfrenchpress.felt.ui.theme.AmountScale
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.shrinkingToFit
import com.swedishfrenchpress.felt.ui.theme.withMonoDigits

/** The widest the vault's text runs, on a tablet or a phone on its side. */
private val VaultContentMaxWidth = 560.dp

/** How often "Expected by" is looked at again, so "late" counts up by itself. */
private const val EXPECTED_REFRESH_MS = 30_000L

/**
 * How far the line under the amount may shrink to stay on its line. Low
 * enough for the longest line at the largest text size.
 */
private const val LineMinScale = 0.4f

internal const val VAULT_TITLE = "Quantum vault"
internal const val VAULT_KEEP_OPEN = "Keep felt open while your phone searches."

/**
 * The vault with nothing in it: the app's empty state (a chrome object, a
 * title, one line), then what to know, and the way in.
 */
@Composable
fun VaultIntroView(
    way: VaultWay,
    /** Espresso's public list of vault spends, where it applies. */
    publicListUrl: String?,
    onClose: () -> Unit,
    onMoveIn: () -> Unit,
    onReceive: () -> Unit,
    onOpenLink: (String) -> Unit,
) {
    VaultScaffold(
        title = null,
        testTag = UiTestTags.VaultIntro,
        onClose = onClose,
        bottomBar = when (way) {
            VaultWay.Unknown -> null
            else -> {
                {
                    when (way) {
                        VaultWay.MoveIn -> PrimaryButton(
                            text = "Move bitcoin in",
                            onClick = onMoveIn,
                            modifier = Modifier.testTag(UiTestTags.VaultMoveIn),
                        )
                        is VaultWay.Receive -> {
                            VaultNote(way.note)
                            PrimaryButton(
                                text = "Receive bitcoin",
                                onClick = onReceive,
                                modifier = Modifier.testTag(UiTestTags.VaultReceive),
                            )
                        }
                        is VaultWay.Waiting -> Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
                            horizontalArrangement = Arrangement.spacedBy(
                                CashuTheme.spacing.snug,
                                Alignment.CenterHorizontally,
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // The app's own spinner, small, as iOS puts a small ProgressView here.
                            SpinnerRing(
                                modifier = Modifier.clearAndSetSemantics {},
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                size = 18.dp,
                                strokeWidth = 2.dp,
                            )
                            // Set from the spinner's side: a note that wraps keeps
                            // its first word beside the spinner, not across the bar.
                            VaultNote(
                                way.note,
                                textAlign = TextAlign.Start,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                        }
                        VaultWay.Unknown -> Unit
                    }
                }
            }
        },
    ) {
        // The same sizes and type as the Wallet tab's empty state, so the
        // two are one family.
        EmptyState(
            icon = Icons.Outlined.Lock,
            artwork = Artwork.Padlock,
            title = "Nothing in the Vault",
            supporting = "Bitcoin here is locked by hashes, not by a signature a quantum computer could forge. " +
                "It moves in, and back out, all at once.",
            fillHeight = false,
            modifier = Modifier.padding(top = CashuTheme.spacing.loose),
        )
        Spacer(Modifier.height(CashuTheme.spacing.loose))
        SectionHeader(text = "What to know")
        VaultFactList(
            facts = VaultExplainer.beforeFirstUse,
            modifier = Modifier
                .padding(horizontal = CashuTheme.spacing.comfortable)
                .padding(top = CashuTheme.spacing.snug),
        )
        if (publicListUrl != null) {
            VaultPublicList(
                label = VaultExplainer.publicListLabel(hasSpend = false),
                note = VaultExplainer.publicListNote(stage = null),
                onClick = { onOpenLink(publicListUrl) },
                modifier = Modifier.padding(top = CashuTheme.spacing.snug),
            )
        }
    }
}

/**
 * The vault while it is in use, on one screen: the amount, one line about
 * it, the three stops of its one journey, and one button.
 */
@Composable
fun VaultView(
    status: VaultStatus,
    /** Why moving back did not go through, if it did not. */
    notice: String?,
    /** Where the payment being waited on can be looked up. */
    explorerUrl: String?,
    /** Espresso's public list of vault spends, where it applies (Bitcoin's main network). */
    publicListUrl: String?,
    useBitcoinSymbol: Boolean,
    onClose: () -> Unit,
    onMoveOut: () -> Unit,
    onCancel: () -> Unit,
    onDone: () -> Unit,
    onCopyTransactionId: (String) -> Unit,
    onOpenLink: (String) -> Unit,
    /** The time it is, in milliseconds; a test or a still stands in for the clock. */
    nowMillis: () -> Long = System::currentTimeMillis,
    /**
     * What Espresso's list says about the vault's spend, from the moment its
     * bitcoin moves back out. Takes the place of the link to their list.
     */
    espresso: EspressoChecks.State? = null,
    isLookingUpEspresso: Boolean = false,
    onLookAgain: () -> Unit = {},
) {
    val formatter = remember { AmountFormatter() }
    val sats: (Long) -> String = { formatter.formatWalletSats(it, useBitcoinSymbol) }
    val stage = status.stage
    val isSearching = stage is VaultStatus.Stage.Opening

    // Every button here is the app's quiet filled one, as Send's "Continue"
    // and "Done" are: none of them shouts. While the payment in waits for its
    // block nothing can be done, so no button is shown switched off: the rows
    // say where it is.
    val action: (@Composable () -> Unit)? = when (stage) {
        VaultStatus.Stage.MovingIn -> null
        VaultStatus.Stage.Protected -> {
            { PrimaryButton("Move back to wallet", onMoveOut, Modifier.testTag(UiTestTags.VaultMoveOut)) }
        }
        is VaultStatus.Stage.Opening -> {
            { PrimaryButton("Cancel", onCancel, Modifier.testTag(UiTestTags.VaultCancel)) }
        }
        // Being handed to the network: nothing can be done, so no button.
        VaultStatus.Stage.Sending -> null
        VaultStatus.Stage.MovingOut, VaultStatus.Stage.MovedOut -> {
            { PrimaryButton("Done", onDone, Modifier.testTag(UiTestTags.VaultDone)) }
        }
    }

    VaultScaffold(
        title = VAULT_TITLE,
        testTag = UiTestTags.VaultScreen,
        onClose = onClose,
        bottomBar = if (action == null && notice == null) {
            null
        } else {
            {
                if (notice != null) {
                    InlineNotice(
                        text = notice,
                        severity = NoticeSeverity.Error,
                        modifier = Modifier.testTag(UiTestTags.VaultNotice),
                    )
                }
                action?.invoke()
            }
        },
    ) {
        AmountHero(
            parts = formatter.satsParts(status.amount, useBitcoinSymbol),
            scale = AmountScale.Hero,
            animated = false,
            modifier = Modifier
                .padding(top = HeroAmountMetrics.TopInset)
                .padding(horizontal = HeroAmountMetrics.SideInset),
        )
        // What matters about the vault right now, in one line.
        val lineStyle = MaterialTheme.typography.bodyLarge.withMonoDigits()
        AmountText(
            text = vaultLine(status, sats, formatter),
            style = lineStyle.copy(textAlign = TextAlign.Center),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            animated = false,
            maxLines = 1,
            // One line at every text size: a long one is set smaller, never cut.
            autoSize = lineStyle.shrinkingToFit(LineMinScale),
            modifier = Modifier
                .padding(top = CashuTheme.spacing.tight)
                .padding(horizontal = CashuTheme.spacing.section)
                .testTag(UiTestTags.VaultLine),
        )
        StepTracker(
            labels = vaultStops(status),
            current = status.lifeStop,
            modifier = Modifier
                .padding(top = 36.dp)
                .padding(horizontal = CashuTheme.spacing.section)
                .testTag(UiTestTags.VaultTracker),
        )

        // Under everything else, so nothing above moves when these come and
        // go: the payment while a block is waited for, and the one thing to
        // do while the search runs.
        val payment = status.payment
        if (payment != null) {
            PaymentRows(
                payment = payment,
                explorerUrl = explorerUrl,
                sats = sats,
                nowMillis = nowMillis,
                onCopyTransactionId = onCopyTransactionId,
                onOpenLink = onOpenLink,
                modifier = Modifier.padding(top = CashuTheme.spacing.loose),
            )
        } else {
            Text(
                text = VAULT_KEEP_OPEN,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 32.dp)
                    .padding(horizontal = CashuTheme.spacing.section)
                    // Its room is always there, so the search starting moves nothing.
                    .alpha(if (isSearching) 1f else 0f)
                    .then(if (isSearching) Modifier else Modifier.clearAndSetSemantics {}),
            )
        }

        // What is going on, in plain words, for whoever wants it.
        Column(
            modifier = Modifier
                .padding(top = CashuTheme.spacing.default)
                .testTag(UiTestTags.VaultExplainer),
        ) {
            SectionHeader(text = "What is happening")
            VaultFactList(
                facts = VaultExplainer.facts(status, sats),
                modifier = Modifier
                    .padding(horizontal = CashuTheme.spacing.comfortable)
                    .padding(top = CashuTheme.spacing.snug),
            )
        }

        if (espresso != null) {
            EspressoCheckSection(
                state = espresso,
                useBitcoinSymbol = useBitcoinSymbol,
                isLooking = isLookingUpEspresso,
                onLookAgain = onLookAgain,
                modifier = Modifier
                    .padding(top = CashuTheme.spacing.page)
                    .padding(horizontal = CashuTheme.spacing.comfortable),
            )
        } else if (publicListUrl != null) {
            VaultPublicList(
                label = VaultExplainer.publicListLabel(hasSpend = status.spendId != null),
                note = VaultExplainer.publicListNote(stage),
                onClick = { onOpenLink(publicListUrl) },
                modifier = Modifier.padding(top = CashuTheme.spacing.snug),
            )
        }
    }
}

/**
 * The payment a block is waited for, as its receipt would show it: when it
 * went out, when to expect it, what it paid, and where to look it up.
 */
@Composable
private fun PaymentRows(
    payment: VaultStatus.Payment,
    explorerUrl: String?,
    sats: (Long) -> String,
    nowMillis: () -> Long,
    onCopyTransactionId: (String) -> Unit,
    onOpenLink: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    // The clock follows the phone's setting, as every time the app writes does.
    val uses24HourClock = DateDisplay.systemUses24HourClock
    val dates = remember(uses24HourClock) { DateDisplay() }
    Column(modifier = modifier.fillMaxWidth()) {
        InspectorRow(
            style = InspectorRowStyle.History,
            label = "Sent",
            value = dates.time(payment.sentAtMillis),
        )
        val wait = payment.usualWaitMillis
        if (wait != null) {
            var now by remember { mutableLongStateOf(nowMillis()) }
            LaunchedEffect(payment.id) {
                while (true) {
                    delay(EXPECTED_REFRESH_MS)
                    now = nowMillis()
                }
            }
            val due = payment.sentAtMillis + wait
            val lateMinutes = (now - due) / 60_000L
            InspectorRow(
                style = InspectorRowStyle.History,
                label = "Expected by",
                value = if (lateMinutes >= 1) VaultExplainer.lateText(lateMinutes) else dates.time(due),
                valueColor = CashuTheme.colors.onPendingContainer.takeIf { lateMinutes >= 1 },
                modifier = Modifier.testTag(UiTestTags.VaultExpected),
            )
        }
        if (payment.fee > 0) {
            InspectorRow(
                style = InspectorRowStyle.History,
                label = "Network fee",
                value = sats(payment.fee),
                valueMonospaced = true,
            )
        }
        InspectorRow(
            style = InspectorRowStyle.History,
            label = "Transaction ID",
            value = TransactionDisplay.middleTruncated(payment.id),
            valueMonospaced = true,
            onClick = { onCopyTransactionId(payment.id) },
            trailingIcon = Icons.Outlined.ContentCopy,
            modifier = Modifier.testTag(UiTestTags.VaultTransactionId),
        )
        if (explorerUrl != null) {
            ExplorerLinkRow(
                label = "View transaction in block explorer",
                onClick = { onOpenLink(explorerUrl) },
                style = InspectorRowStyle.History,
                modifier = Modifier.testTag(UiTestTags.VaultExplorer),
            )
        }
    }
}

/**
 * The way out of the app to a record of vault spends that is not ours:
 * Espresso's public explorer, with a line saying what it is.
 */
@Composable
internal fun VaultPublicList(
    label: String,
    note: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        SectionHeader(text = "See for yourself")
        ExplorerLinkRow(
            label = label,
            onClick = onClick,
            style = InspectorRowStyle.History,
            modifier = Modifier.testTag(UiTestTags.VaultPublicList),
        )
        Text(
            text = note,
            style = CashuTheme.type.metadata,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(horizontal = CashuTheme.spacing.comfortable)
                .padding(top = CashuTheme.spacing.micro),
        )
    }
}

/** A quiet line over a button, or beside the wait: what the wallet has to do first. */
@Composable
private fun VaultNote(text: String, modifier: Modifier = Modifier, textAlign: TextAlign = TextAlign.Center) {
    Text(
        text = text,
        style = CashuTheme.type.metadata,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = textAlign,
        modifier = modifier.testTag(UiTestTags.VaultNote),
    )
}

/**
 * The vault's page: a compact top bar with the way back, the content
 * scrolling under it, and what can be done fixed at the bottom. The content
 * runs on behind the button, and a hairline says so while there is more
 * below, as Material does it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VaultScaffold(
    title: String?,
    testTag: String,
    onClose: () -> Unit,
    bottomBar: (@Composable ColumnScope.() -> Unit)?,
    content: @Composable ColumnScope.() -> Unit,
) {
    Scaffold(
        modifier = Modifier.testTag(testTag),
        topBar = {
            TopAppBar(
                title = { if (title != null) Text(title, style = MaterialTheme.typography.titleMedium) },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        ToolbarIcon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val scroll = rememberScrollState()
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .then(
                        if (bottomBar != null) {
                            Modifier.scrollEndDivider(scroll, MaterialTheme.colorScheme.outlineVariant)
                        } else {
                            Modifier
                        },
                    ),
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = VaultContentMaxWidth)
                        .fillMaxWidth()
                        .verticalScroll(scroll)
                        // Room after the last line: scrolled to the end, it
                        // stops short of the button.
                        .padding(bottom = CashuTheme.spacing.section),
                    content = content,
                )
            }
            if (bottomBar != null) {
                Column(
                    modifier = Modifier
                        .widthIn(max = VaultContentMaxWidth)
                        .fillMaxWidth()
                        .padding(horizontal = CashuTheme.spacing.comfortable)
                        .padding(top = CashuTheme.spacing.snug, bottom = CashuTheme.spacing.comfortable),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(CashuTheme.spacing.default),
                    content = bottomBar,
                )
            }
        }
    }
}

/** What matters about the vault right now, in one line. */
internal fun vaultLine(status: VaultStatus, sats: (Long) -> String, formatter: AmountFormatter): String =
    when (val stage = status.stage) {
        VaultStatus.Stage.MovingIn -> "Waiting for its first block"
        VaultStatus.Stage.Protected -> if (status.fee > 0) "${sats(status.fee)} to move back" else "Protected"
        is VaultStatus.Stage.Opening -> "${formatter.formatSats(stage.tries, includeUnit = false)} tries"
        VaultStatus.Stage.Sending -> VaultExplainer.SENDING_LINE
        VaultStatus.Stage.MovingOut ->
            if (status.fee > 0) "${sats(status.received)} on its way to your wallet" else "On its way to your wallet"
        VaultStatus.Stage.MovedOut ->
            if (status.fee > 0) "${sats(status.received)} back in your wallet" else "Back in your wallet"
    }

/**
 * A stop reads as under way while it is: "Moving in" until the payment is in
 * a block, "Moved in" from then on.
 */
internal fun vaultStops(status: VaultStatus): List<String> = listOf(
    if (status.lifeStop == 0) "Moving in" else "Moved in",
    "Protected",
    if (status.lifeStop == 2) "Moving out" else "Moved out",
)
