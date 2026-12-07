package com.swedishfrenchpress.felt.ui.vault

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import java.text.NumberFormat
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.DateDisplay
import com.swedishfrenchpress.felt.Core.Vault.EspressoCheck
import com.swedishfrenchpress.felt.Core.Vault.EspressoChecks
import com.swedishfrenchpress.felt.Core.Vault.EspressoEntry
import com.swedishfrenchpress.felt.Core.Vault.EspressoIndex
import com.swedishfrenchpress.felt.Core.WalletHaptic
import com.swedishfrenchpress.felt.Core.rememberWalletHaptics
import com.swedishfrenchpress.felt.ui.components.GhostButton
import com.swedishfrenchpress.felt.ui.components.TextButtonContext
import com.swedishfrenchpress.felt.ui.components.openInBrowser
import com.swedishfrenchpress.felt.ui.components.rememberCopyAction
import com.swedishfrenchpress.felt.ui.onboarding.LocalAmbientMotion
import com.swedishfrenchpress.felt.ui.theme.CashuMotion
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion

/** Test tags, as the iPhone app's accessibility identifiers. */
object EspressoTags {
    const val Section = "espresso-check"
    const val LookAgain = "espresso-look-again"
    const val NerdStats = "espresso-nerd-stats"
    const val CopyJson = "espresso-copy-json"
    const val ExplorerLink = "espresso-explorer-link"
}

private val SectionShape = RoundedCornerShape(16.dp)

/** The glow's side, and where it hangs off the section's top right corner. */
private val GlowSide = 250.dp
private val GlowOffsetX = 78.dp
private val GlowOffsetY = (-54).dp

/**
 * How soft the glow's blurred copy is: iOS blurs it with a 26 pt radius,
 * a Gaussian of that deviation. Android's blur radius r is a deviation of
 * about 0.577 r + 0.5, so 44 dp here.
 */
private val GlowBlurRadius = 44.dp

/** Room around the glow for its blur to spread into before it is cut. */
private val GlowBleed = 80.dp

/**
 * What Espresso's public list says about a vault, as a section that opens:
 * a second opinion that does not come from this app. On the vault screen
 * from the moment its bitcoin moves back out, and on the receipts of the
 * payments into and out of the vault.
 *
 * Once Espresso has checked the vault, their sunburst glows behind the
 * section in their colours and turns, very slowly, while it is on screen
 * (DESIGN.md, "Espresso's check"). Until then it is grey.
 *
 * The same as `EspressoCheckSection` in the iPhone app.
 */
@Composable
fun EspressoCheckSection(
    state: EspressoChecks.State,
    useBitcoinSymbol: Boolean,
    modifier: Modifier = Modifier,
    isLooking: Boolean = false,
    startsOpen: Boolean = false,
    /** "Statistics for nerds" open from the start, for a catalog page or a still. */
    statsStartOpen: Boolean = false,
    /** How dates are written; null follows the phone. A still passes a fixed zone. */
    dates: DateDisplay? = null,
    onLookAgain: () -> Unit = {},
    /** The time it is, in milliseconds; a test or a still stands in for the clock. */
    nowMillis: () -> Long = System::currentTimeMillis,
) {
    var isOpen by rememberSaveable { mutableStateOf(startsOpen) }
    val check = (state as? EspressoChecks.State.Checked)?.check
    val isChecked = check?.passed == true
    val reduceMotion = rememberReducedMotion()

    val tint by animateColorAsState(
        targetValue = if (isOpen && isChecked) EspressoPalette.cream() else MaterialTheme.colorScheme.surfaceContainer,
        animationSpec = tween(CashuMotion.EspressoTintMs, easing = CashuMotion.EaseOut),
        label = "espresso-tint",
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(SectionShape)
            .background(tint)
            .testTag(EspressoTags.Section),
    ) {
        // Grey while waiting, Espresso's colours once passed. A failed or
        // unreadable check gets none: nothing here may soften it. The glow is
        // larger than the section and hangs off its corner, so it rides on
        // the section's own shape and is cut to it.
        if (check == null || check.verdict == EspressoCheck.Verdict.Passed) {
            Box(Modifier.matchParentSize()) {
                EspressoGlow(isOpen = isOpen, isChecked = isChecked, modifier = Modifier.hangingOffTopEnd())
            }
        }
        Disclosure(
            isOpen = isOpen,
            onToggle = { isOpen = !isOpen },
            headerPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            header = { Header(state, check) },
        ) {
            Content(
                state = state,
                check = check,
                isLooking = isLooking,
                onLookAgain = onLookAgain,
                useBitcoinSymbol = useBitcoinSymbol,
                nowMillis = nowMillis,
                statsStartOpen = statsStartOpen,
                dates = dates,
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 18.dp),
            )
        }
    }
}

/** Places the glow at the section's top right, off its corner, taking no room. */
private fun Modifier.hangingOffTopEnd(): Modifier = layout { measurable, constraints ->
    val bleed = GlowBleed.roundToPx()
    val side = GlowSide.roundToPx() + 2 * bleed
    val placeable = measurable.measure(Constraints.fixed(side, side))
    val width = constraints.maxWidth
    val height = constraints.maxHeight
    layout(width, height) {
        placeable.place(
            x = width - GlowSide.roundToPx() + GlowOffsetX.roundToPx() - bleed,
            y = GlowOffsetY.roundToPx() - bleed,
        )
    }
}

// region Header

@Composable
private fun Header(state: EspressoChecks.State, check: EspressoCheck?) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (check?.verdict) {
            EspressoCheck.Verdict.Passed -> VerdictMark(passed = true)
            EspressoCheck.Verdict.Failed -> VerdictMark(passed = false)
            EspressoCheck.Verdict.Unreadable, null -> Unit
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "Checked by Espresso",
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = espressoSummary(state),
                style = CashuTheme.type.metadata,
                color = if (check?.verdict == EspressoCheck.Verdict.Failed) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}

@Composable
private fun VerdictMark(passed: Boolean) {
    Icon(
        imageVector = if (passed) Icons.Filled.CheckCircle else Icons.Filled.Cancel,
        contentDescription = null,
        tint = if (passed) CashuTheme.colors.received else MaterialTheme.colorScheme.error,
        modifier = Modifier.size(CheckMarkSize),
    )
}

private val CheckMarkSize = 24.dp

/** The one line under the title, closed or open. */
internal fun espressoSummary(state: EspressoChecks.State): String = when (state) {
    EspressoChecks.State.WaitingForBlock -> "Once its block comes"
    EspressoChecks.State.Looking -> "Looking at Espresso's list"
    is EspressoChecks.State.NotListed -> when {
        state.unreachable -> "Couldn't reach Espresso's list"
        state.scannedPast -> "Not on Espresso's list"
        else -> "Not on their list yet"
    }
    is EspressoChecks.State.Checked -> {
        val checks = state.check.namedChecks
        val failed = checks.count { !it.passed }
        when (state.check.verdict) {
            EspressoCheck.Verdict.Passed -> "Passed all ${checks.size} checks"
            EspressoCheck.Verdict.Unreadable -> "Couldn't read Espresso's checks"
            EspressoCheck.Verdict.Failed ->
                if (failed == 0) "Espresso flagged this spend" else "$failed of ${checks.size} checks did not pass"
        }
    }
}

// endregion

// region Content

@Composable
private fun Content(
    state: EspressoChecks.State,
    check: EspressoCheck?,
    isLooking: Boolean,
    onLookAgain: () -> Unit,
    useBitcoinSymbol: Boolean,
    nowMillis: () -> Long,
    statsStartOpen: Boolean,
    dates: DateDisplay?,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Text(
            text = espressoExplanation(state, nowMillis()),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (check != null) {
            CheckList(check.namedChecks.map { CheckRow(it.title, it.detail, it.passed) })
            Facts(check, nowMillis)
            NerdStats(check, useBitcoinSymbol, statsStartOpen, dates)
            Source(spend = check.spend.txid)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(
                    text = "What Espresso will check",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                CheckList(EspressoCheck.KNOWN_CHECKS.map { CheckRow(it.title, detail = null, passed = null) })
            }
            if (state is EspressoChecks.State.NotListed) LookAgain(isLooking, onLookAgain)
            Text(
                text = SOURCE_LINE,
                style = CashuTheme.type.metadata,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private const val SOURCE_LINE = "From Espresso Systems' public list of vault spends, not from felt."

internal fun espressoExplanation(state: EspressoChecks.State, nowMillis: Long): String = when (state) {
    EspressoChecks.State.WaitingForBlock ->
        "Espresso checks a vault spend once it is in a block. Yours should be on their list a few minutes after that."
    EspressoChecks.State.Looking -> "felt is reading Espresso's public list of vault spends."
    is EspressoChecks.State.NotListed -> when {
        state.unreachable -> "felt couldn't download Espresso's list. Check your connection and look again."
        state.scannedPast ->
            "Espresso's list has read past the block your spend is in and does not include it. Their scanner may have missed it. Your bitcoin is back in your wallet either way."
        else -> {
            val whenLooked = state.lookedAtMillis?.let { " felt looked ${namedRelative(it, nowMillis)}." } ?: ""
            "Their list is updated about once a block, so a spend this new may not be on it yet.$whenLooked"
        }
    }
    is EspressoChecks.State.Checked -> when (state.check.verdict) {
        EspressoCheck.Verdict.Passed ->
            "Espresso Systems, who designed the vault, found your spend on Bitcoin and checked it with their own tools. Every check passed."
        EspressoCheck.Verdict.Failed ->
            "Espresso Systems, who designed the vault, found your spend on Bitcoin, and their own tools flagged it. What did not pass is marked below."
        EspressoCheck.Verdict.Unreadable ->
            "Espresso Systems list your spend, but felt can't read how they checked it. Their explorer shows it."
    }
}

private data class CheckRow(val title: String, val detail: String?, val passed: Boolean?)

@Composable
private fun CheckList(rows: List<CheckRow>) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        rows.forEach { row ->
            Row(
                // One stop for TalkBack: the check, what it means, and how it went.
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics(mergeDescendants = true) {
                        stateDescription = when (row.passed) {
                            true -> "Passed"
                            false -> "Did not pass"
                            null -> "Not checked yet"
                        }
                    },
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                CheckMark(row.passed)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = row.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (row.passed == null) FontWeight.Normal else FontWeight.Medium,
                        color = if (row.passed == null) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    )
                    if (row.detail != null) {
                        Text(
                            text = row.detail,
                            style = CashuTheme.type.metadata,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CheckMark(passed: Boolean?) {
    val (icon, tint) = when (passed) {
        true -> Icons.Filled.CheckCircle to CashuTheme.colors.received
        false -> Icons.Filled.Cancel to MaterialTheme.colorScheme.error
        null -> Icons.Outlined.Circle to MaterialTheme.colorScheme.outline
    }
    Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(CheckMarkSize))
}

@Composable
private fun Facts(check: EspressoCheck, nowMillis: () -> Long) {
    val spend = check.spend
    val rows = buildList {
        (spend.details?.forgeryBitsSpend ?: spend.forgeryBits)?.let { add("Strength" to "${twoDecimals(it)} bits") }
        spend.height?.let { add("Spend" to "Block ${grouped(it)}") }
        spend.miner?.pool?.takeIf { it.isNotEmpty() }?.let { add("Mined by" to it) }
        (check.funding?.height ?: spend.funding?.height)?.let { add("Vault made" to "Block ${grouped(it)}") }
        check.list.updated?.let { updated ->
            add("Espresso's list" to "Updated ${namedRelative((updated * 1000).toLong(), nowMillis())}")
        }
    }
    Column {
        rows.forEach { (label, value) -> EspressoFactRow(label, value) }
    }
}

@Composable
private fun LookAgain(isLooking: Boolean, onLookAgain: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        GhostButton(
            text = "Look again",
            onClick = onLookAgain,
            context = TextButtonContext.Compact,
            enabled = !isLooking,
            modifier = Modifier.alignedToText().testTag(EspressoTags.LookAgain),
        )
        if (isLooking) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Source(spend: String) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(text = SOURCE_LINE, style = CashuTheme.type.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            text = "Open it in Espresso's explorer",
            style = CashuTheme.type.metadata.copy(textDecoration = TextDecoration.Underline),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .heightIn(min = 24.dp)
                .clickable(
                    role = Role.Button,
                    // It tells Espresso which transaction was looked up.
                    onClickLabel = "open Espresso's explorer in your browser. It shows them which transaction you looked up",
                ) { runCatching { context.openInBrowser(EspressoIndex.pageUrl(spend)) } }
                .testTag(EspressoTags.ExplorerLink),
        )
    }
}

// endregion

// region Statistics for nerds

private data class StatRow(val label: String, val value: String, val isCode: Boolean = false)

private data class StatGroup(val title: String, val rows: List<StatRow>)

/**
 * Everything Espresso's list holds about the vault, for whoever wants it:
 * the spend, the lock, the payment in, the checks by their own names, and
 * the list itself.
 */
@Composable
private fun NerdStats(check: EspressoCheck, useBitcoinSymbol: Boolean, startsOpen: Boolean, fixedDates: DateDisplay?) {
    var isOpen by rememberSaveable { mutableStateOf(startsOpen) }
    val formatter = remember { AmountFormatter() }
    val uses24HourClock = DateDisplay.systemUses24HourClock
    val dates = fixedDates ?: remember(uses24HourClock) { DateDisplay() }
    val groups = remember(check, useBitcoinSymbol, dates) {
        nerdGroups(check, sats = { formatter.formatWalletSats(it, useBitcoinSymbol) }, dates = dates)
    }
    val copy = rememberCopyAction()
    Disclosure(
        isOpen = isOpen,
        onToggle = { isOpen = !isOpen },
        headerPadding = PaddingValues(vertical = 12.dp),
        modifier = Modifier.testTag(EspressoTags.NerdStats),
        header = {
            Text(
                text = "Statistics for nerds",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
    ) {
        Column(modifier = Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
            groups.forEach { group ->
                Column {
                    Text(
                        text = group.title,
                        style = CashuTheme.type.metadata,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                    group.rows.forEach { EspressoFactRow(it.label, it.value, it.isCode) }
                }
            }
            GhostButton(
                text = "Copy Espresso's entries as JSON",
                onClick = { copy(espressoEntriesJson(check), "Copied Espresso's entries") },
                context = TextButtonContext.Compact,
                modifier = Modifier.alignedToText().testTag(EspressoTags.CopyJson),
            )
        }
    }
}

private fun nerdGroups(check: EspressoCheck, sats: (Long) -> String, dates: DateDisplay): List<StatGroup> {
    val spend = check.spend
    val result = mutableListOf<StatGroup>()

    fun feeText(fee: Long, rate: Double?): String = sats(fee) + (rate?.let { " at ${twoDecimals(it)} sat/vB" } ?: "")

    fun blockRows(entry: EspressoEntry): List<StatRow> = buildList {
        entry.height?.let { height ->
            val place = entry.position?.let { ", transaction ${grouped(it.toLong())}" } ?: ""
            add(StatRow("Block", "${grouped(height)}$place"))
        }
        entry.blockHash?.let { add(StatRow("Block hash", it, isCode = true)) }
        entry.time?.let { add(StatRow("Block time", dates.dateAndTimeWithSeconds((it * 1000).toLong()))) }
        entry.miner?.let { miner ->
            val value = listOfNotNull(miner.pool, miner.tag?.let { "tag $it" }).filter { it.isNotEmpty() }.joinToString(", ")
            if (value.isNotEmpty()) add(StatRow("Miner", value))
        }
    }

    val spendRows = mutableListOf(StatRow("Transaction ID", spend.txid, isCode = true))
    spend.n?.let { spendRows += StatRow("Input", "$it") }
    spendRows += blockRows(spend)
    if (spend.value != null && spend.outValue != null) {
        spendRows += StatRow("In and out", "${sats(spend.value)} in, ${sats(spend.outValue)} out")
    }
    spend.fee?.let { spendRows += StatRow("Fee", feeText(it, spend.feeRate)) }
    spend.vsize?.let { spendRows += StatRow("Size", "${grouped(it.toLong())} vB") }
    val items = spend.details?.witnessItems
    val bytes = spend.details?.witnessBytes
    if (items != null && bytes != null) spendRows += StatRow("Witness", "$items items, ${grouped(bytes.toLong())} bytes")
    result += StatGroup("The spend that opened the vault", spendRows)

    val lock = mutableListOf<StatRow>()
    spend.mode?.let { lock += StatRow("Mode", it, isCode = true) }
    spend.layout?.let { lock += StatRow("Layout", it, isCode = true) }
    spend.level?.let { lock += StatRow("Level", "$it") }
    (spend.details?.forgeryBitsSpend ?: spend.forgeryBits)?.let {
        lock += StatRow("Forgery work", "2^${twoDecimals(it)} tries per forged transaction")
    }
    spend.scriptBytes?.let { scriptBytes ->
        val ops = spend.scriptOps?.let { ", $it operations" } ?: ""
        lock += StatRow("Script", "${grouped(scriptBytes.toLong())} bytes$ops")
    }
    spend.scriptSha256?.let { lock += StatRow("Script SHA-256", it, isCode = true) }
    (spend.details?.tLengths ?: spend.lengths)?.let { lock += StatRow("Signature lengths", it.joinToString(", ")) }
    spend.details?.arrangements?.let { arrangements ->
        val cutoff = spend.details?.cutoff?.let { " of a cutoff of $it" } ?: ""
        lock += StatRow("Orderings left to a forger", "$arrangements$cutoff")
    }
    spend.details?.model?.let { lock += StatRow("Model", it) }
    if (lock.isNotEmpty()) result += StatGroup("The lock", lock)

    check.funding?.let { funding ->
        val rows = mutableListOf(StatRow("Transaction ID", funding.txid, isCode = true))
        funding.n?.let { rows += StatRow("Output", "$it") }
        rows += blockRows(funding)
        funding.value?.let { rows += StatRow("Amount", sats(it)) }
        funding.fee?.let { rows += StatRow("Fee", feeText(it, funding.feeRate)) }
        if (funding.derived == true) rows += StatRow("Found", "Through its spend. A vault's lock is hidden until then.")
        result += StatGroup("The payment into the vault", rows)
    }

    val checks = spend.checks.entries.sortedBy { it.key }.map {
        StatRow(it.key, if (it.value) "passed" else "did not pass")
    }
    result += StatGroup(
        "Espresso's checks, as recorded",
        checks + StatRow("Verdict", if (spend.ok) "ok" else "not ok"),
    )

    val list = check.list
    val listRows = mutableListOf(
        StatRow("Format", "Version ${list.version}, ${if (list.chain == "main") "Bitcoin mainnet" else list.chain}"),
    )
    if (list.startHeight != null && list.tipHeight != null) {
        listRows += StatRow("Scanned", "Blocks ${grouped(list.startHeight)} to ${grouped(list.tipHeight)}")
    }
    listRows += StatRow("Entries", "${grouped(list.entryCount.toLong())} payments into and out of vaults")
    list.updated?.let { listRows += StatRow("Written by Espresso", dates.dateAndTimeWithSeconds((it * 1000).toLong())) }
    listRows += StatRow("Address", EspressoIndex.URL, isCode = true)
    result += StatGroup("Espresso's list", listRows)
    return result
}

private val prettyJson = Json {
    prettyPrint = true
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    prettyPrintIndent = "  "
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    explicitNulls = false
}

/** The spend's entry and the payment in's, keys sorted, as Espresso's list has them. */
internal fun espressoEntriesJson(check: EspressoCheck): String {
    val entries = buildJsonObject {
        put("spend", prettyJson.encodeToJsonElement(check.spend))
        check.funding?.let { put("funding", prettyJson.encodeToJsonElement(it)) }
    }
    return prettyJson.encodeToString(JsonElement.serializer(), sortedKeys(entries))
}

private fun sortedKeys(element: JsonElement): JsonElement = when (element) {
    is JsonObject -> JsonObject(element.entries.sortedBy { it.key }.associate { it.key to sortedKeys(it.value) })
    is JsonArray -> JsonArray(element.map(::sortedKeys))
    else -> element
}

// endregion

// region Rows and numbers

/**
 * A label and its value in Espresso's section, side by side while they fit
 * on one line, the value under its label when they do not. Codes
 * (transaction IDs, hashes) are set in the mono face and can be selected.
 */
@Composable
private fun EspressoFactRow(label: String, value: String, isCode: Boolean = false) {
    val labelStyle = CashuTheme.type.metadata
    val valueStyle = if (isCode) CashuTheme.type.monoCaption else CashuTheme.type.metadata
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .semantics(mergeDescendants = true) {},
    ) {
        val labelWidth = measurer.measure(AnnotatedString(label), labelStyle, maxLines = 1, softWrap = false).size.width
        val valueWidth = measurer.measure(AnnotatedString(value), valueStyle, maxLines = 1, softWrap = false).size.width
        val gap = with(density) { 16.dp.roundToPx() }
        val stacked = density.fontScale > 1.3f || labelWidth + gap + valueWidth > constraints.maxWidth
        val valueText: @Composable (TextAlign) -> Unit = { align ->
            SelectionContainer {
                Text(text = value, style = valueStyle, color = MaterialTheme.colorScheme.onSurface, textAlign = align)
            }
        }
        if (stacked) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(text = label, style = labelStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                valueText(TextAlign.Start)
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text = label, style = labelStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                valueText(TextAlign.End)
            }
        }
    }
}

/**
 * A text button's words lined up with the text above it: its own inset is
 * kept for the press ripple but drawn out past the column's edge.
 */
private fun Modifier.alignedToText(): Modifier = layout { measurable, constraints ->
    val inset = ButtonDefaults.TextButtonContentPadding.calculateLeftPadding(layoutDirection).roundToPx()
    val placeable = measurable.measure(constraints)
    layout((placeable.width - inset).coerceAtLeast(0), placeable.height) { placeable.place(-inset, 0) }
}

private fun twoDecimals(value: Double): String = String.format(Locale.getDefault(), "%.2f", value)

private fun grouped(value: Long): String = NumberFormat.getIntegerInstance().format(value)

/**
 * A time in words relative to now, as the iPhone's named relative dates read:
 * "now", "2 minutes ago", "yesterday", "last week".
 */
internal fun namedRelative(thenMillis: Long, nowMillis: Long): String {
    val seconds = (nowMillis - thenMillis) / 1000
    if (seconds < 1) return "now"
    fun ago(n: Long, unit: String) = "$n $unit${if (n == 1L) "" else "s"} ago"
    val minutes = seconds / 60
    val hours = minutes / 60
    val days = hours / 24
    return when {
        seconds < 60 -> ago(seconds, "second")
        minutes < 60 -> ago(minutes, "minute")
        hours < 24 -> ago(hours, "hour")
        days < 2 -> "yesterday"
        days < 7 -> ago(days, "day")
        days < 14 -> "last week"
        days < 30 -> ago(days / 7, "week")
        days < 60 -> "last month"
        days < 365 -> ago(days / 30, "month")
        days < 730 -> "last year"
        else -> ago(days / 365, "year")
    }
}

// endregion

// region Opening and closing

/**
 * A row that opens what is under it: the whole row is the button, with a
 * chevron that turns. The content fades in as the section grows; with
 * Reduce Motion it only fades.
 */
@Composable
private fun Disclosure(
    isOpen: Boolean,
    onToggle: () -> Unit,
    headerPadding: PaddingValues,
    modifier: Modifier = Modifier,
    header: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    val reduceMotion = rememberReducedMotion()
    val haptics = rememberWalletHaptics()
    val toggle = {
        haptics.perform(WalletHaptic.Selection)
        onToggle()
    }
    val chevronTurn by animateFloatAsState(
        targetValue = if (isOpen) 180f else 0f,
        animationSpec = if (reduceMotion) snap() else tween(CashuMotion.DisclosureMs, easing = CashuMotion.StrongEaseOut),
        label = "disclosure-chevron",
    )
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = ripple(),
                    onClickLabel = if (isOpen) "hide the details" else "show the details",
                    onClick = toggle,
                )
                .semantics(mergeDescendants = true) {
                    stateDescription = if (isOpen) "Expanded" else "Collapsed"
                    // The line under the title changes as Espresso's list is read.
                    liveRegion = LiveRegionMode.Polite
                }
                .padding(headerPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.weight(1f)) { header() }
            Icon(
                imageVector = Icons.Outlined.ExpandMore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.outline,
                modifier = Modifier
                    .size(20.dp)
                    .rotate(chevronTurn),
            )
        }
        val sizeSpec = tween<androidx.compose.ui.unit.IntSize>(CashuMotion.DisclosureMs, easing = CashuMotion.StrongEaseOut)
        val fadeSpec = tween<Float>(CashuMotion.DisclosureMs, easing = CashuMotion.StrongEaseOut)
        AnimatedVisibility(
            visible = isOpen,
            enter = if (reduceMotion) fadeIn(fadeSpec) else expandVertically(sizeSpec, expandFrom = Alignment.Top) + fadeIn(fadeSpec),
            exit = if (reduceMotion) fadeOut(fadeSpec) else shrinkVertically(sizeSpec, shrinkTowards = Alignment.Top) + fadeOut(fadeSpec),
        ) {
            content()
        }
    }
}

// endregion

// region The glow

/**
 * Espresso's colours, from espressosys.com. The one place outside the
 * system palette, and only behind their own mark (DESIGN.md, "The Espresso
 * Exception").
 */
internal object EspressoPalette {
    private val brownLight = Color(182, 114, 55)
    private val brownDark = Color(224, 160, 107)
    private val tanLight = Color(224, 160, 107)
    private val tanDark = Color(240, 193, 147)
    private val creamLight = Color(255, 247, 239)
    private val creamDark = Color(224, 160, 107).copy(alpha = 0.09f)

    @Composable
    private fun isDark(): Boolean = MaterialTheme.colorScheme.background.luminance() < 0.5f

    @Composable
    fun brown(): Color = if (isDark()) brownDark else brownLight

    @Composable
    fun tan(): Color = if (isDark()) tanDark else tanLight

    @Composable
    fun cream(): Color = if (isDark()) creamDark else creamLight
}

/**
 * Espresso's sunburst behind the section: blurred light under a faint sharp
 * mark. It shows a little while closed once checked, blooms as the section
 * opens, and turns once every 140 seconds while it is on screen.
 *
 * The blur needs Android 12 (API 31). Below that, and in previews and
 * screenshot tests (whose blur differs from host to host), the blurred copy
 * is drawn as a feathered one instead: the mark widened by soft strokes of
 * falling strength, which keeps the soft light and the rays' shape.
 */
@Composable
private fun EspressoGlow(isOpen: Boolean, isChecked: Boolean, modifier: Modifier = Modifier) {
    val reduceMotion = rememberReducedMotion()
    val inspection = LocalInspectionMode.current
    val turns = !reduceMotion && !inspection && LocalAmbientMotion.current

    val opacity by animateFloatAsState(
        targetValue = when {
            isOpen -> if (isChecked) 1f else 0.5f
            else -> if (isChecked) 0.45f else 0f
        },
        animationSpec = tween(CashuMotion.EspressoGlowFadeMs, easing = CashuMotion.EaseOut),
        label = "espresso-glow-fade",
    )
    val bloomSpec = tween<Float>(CashuMotion.EspressoGlowBloomMs, easing = CashuMotion.StrongEaseOut)
    val bloomScale by animateFloatAsState(if (isOpen || reduceMotion) 1f else 0.9f, bloomSpec, label = "espresso-glow-scale")
    val bloomTurn by animateFloatAsState(if (isOpen || reduceMotion) 0f else -10f, bloomSpec, label = "espresso-glow-bloom")

    // The turn moves the glow a fraction of a point a frame, so it is drawn
    // at a low rate rather than redrawing the blurred mark at the display's
    // full rate for a change nobody can see. The angle is read off the clock.
    var turn by remember { mutableFloatStateOf(0f) }
    if (turns) {
        LaunchedEffect(Unit) {
            val start = System.nanoTime()
            while (isActive) {
                val elapsedMs = (System.nanoTime() - start) / 1_000_000L
                turn = (elapsedMs % CashuMotion.EspressoGlowTurnPeriodMs).toFloat() /
                    CashuMotion.EspressoGlowTurnPeriodMs * 360f
                delay(CashuMotion.EspressoGlowFrameIntervalMs)
            }
        }
    }

    val light = if (isChecked) EspressoPalette.tan() else MaterialTheme.colorScheme.onSurfaceVariant
    val mark = if (isChecked) EspressoPalette.brown() else MaterialTheme.colorScheme.onSurfaceVariant
    val blurs = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !inspection
    val density = LocalDensity.current
    val blurPx = with(density) { GlowBlurRadius.toPx() }
    // How far the blur spreads: about twice its deviation of 26 dp.
    val featherPx = with(density) { 52.dp.toPx() }

    Box(
        modifier = modifier
            .clearAndSetSemantics {}
            .graphicsLayer {
                alpha = opacity
                scaleX = bloomScale
                scaleY = bloomScale
                rotationZ = turn + bloomTurn
            },
    ) {
        // The light: a blurred copy at 70%, grey at 25% until checked.
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = if (isChecked) 0.7f else 0.25f
                    if (blurs) renderEffect = BlurEffect(blurPx, blurPx, TileMode.Decal)
                },
        ) {
            val bleed = GlowBleed.toPx()
            val path = EspressoMark.path(Size(size.width - 2 * bleed, size.height - 2 * bleed), Offset(bleed, bleed))
            if (blurs) {
                drawPath(path, light)
            } else {
                // Feathered: the mark at the heart, faint as a blur leaves a
                // narrow ray, then many wide, very faint strokes, so the edge
                // falls away over about the blur's spread without steps.
                drawPath(path, light, alpha = 0.3f)
                val steps = 12
                for (step in 1..steps) {
                    drawPath(
                        path,
                        light,
                        alpha = 0.035f,
                        style = Stroke(width = featherPx * 2f * step / steps, join = StrokeJoin.Round),
                    )
                }
            }
        }
        // The mark itself, faint and sharp.
        Canvas(modifier = Modifier.fillMaxSize().graphicsLayer { alpha = 0.16f }) {
            val bleed = GlowBleed.toPx()
            drawPath(EspressoMark.path(Size(size.width - 2 * bleed, size.height - 2 * bleed), Offset(bleed, bleed)), mark)
        }
    }
}

// endregion
