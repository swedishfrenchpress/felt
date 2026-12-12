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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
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
import com.swedishfrenchpress.felt.Core.RailStamp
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

/** The checks land this far apart on the vault screen. */
private const val TICK_GAP_MS = 200L

/** How long a checked card stays open on the vault screen before it folds. */
private const val FOLD_HOLD_MS = 1_600L

private const val SOURCE_LINE = "From Espresso Systems' public list of vault spends, not from felt."

/**
 * What Espresso's public list says about a vault, as a rail
 * ([RailAccordion]): a second opinion that does not come from this app. On
 * the vault screen from the moment its bitcoin moves back out, right under
 * the block card, and on the receipts of the payments into and out of the
 * vault.
 *
 * The rail's steps: the spend in a Bitcoin block, found on Espresso's list,
 * and checked by their tools. While it is under way the card is open; once
 * Espresso has checked the spend it folds to one line. Espresso's sunburst
 * glows subtly behind it in their colours while waiting, blooms fuller once
 * checked, and turns very slowly while it is on screen (DESIGN.md, "Espresso's
 * check").
 *
 * The same as `EspressoCheckSection` in the iPhone app.
 */
@Composable
fun EspressoCheckSection(
    state: EspressoChecks.State,
    useBitcoinSymbol: Boolean,
    modifier: Modifier = Modifier,
    isLooking: Boolean = false,
    /**
     * On the vault screen, while the move is watched: the checks tick in as
     * they land and the card folds by itself once Espresso has checked it.
     */
    isLive: Boolean = false,
    /** A checked card open from the start, for a catalog page or a still. */
    startsOpen: Boolean = false,
    /** "Statistics for nerds" open from the start, for a catalog page or a still. */
    statsStartOpen: Boolean = false,
    /** How dates are written; null follows the phone. A still passes a fixed zone. */
    dates: DateDisplay? = null,
    onLookAgain: () -> Unit = {},
    /** The time it is, in milliseconds; a test or a still stands in for the clock. */
    nowMillis: () -> Long = System::currentTimeMillis,
) {
    val check = (state as? EspressoChecks.State.Checked)?.check
    val isChecked = check?.passed == true
    val checkCount = check?.namedChecks?.size ?: 0
    val reduceMotion = rememberReducedMotion()
    var settled by rememberSaveable { mutableStateOf(check != null) }
    var folded by rememberSaveable { mutableStateOf(check != null && !startsOpen) }
    var ticked by rememberSaveable { mutableIntStateOf(checkCount) }

    // Espresso's checks come in one copy of their list. Watched on the vault
    // screen, they light one after another, a fifth of a second apart, and
    // the card folds a moment after; anywhere else, or with reduced motion,
    // at once.
    LaunchedEffect(check != null) {
        if (check == null || settled) return@LaunchedEffect
        if (isLive && !reduceMotion) {
            while (ticked < checkCount) {
                delay(TICK_GAP_MS)
                ticked += 1
            }
            delay(FOLD_HOLD_MS)
        } else {
            ticked = checkCount
        }
        settled = true
        folded = true
    }

    val uses24HourClock = DateDisplay.systemUses24HourClock
    val shownDates = dates ?: remember(uses24HourClock) { DateDisplay() }
    val tint by animateColorAsState(
        targetValue = if (!folded && isChecked) EspressoPalette.cream() else MaterialTheme.colorScheme.surfaceContainer,
        animationSpec = tween(CashuMotion.EspressoTintMs, easing = CashuMotion.EaseOut),
        label = "espresso-tint",
    )
    val context = LocalContext.current
    RailAccordion(
        title = "Checked by Espresso",
        settled = settled,
        folded = folded,
        steps = espressoSteps(state, ticked, isLooking, onLookAgain, nowMillis(), shownDates),
        testTag = EspressoTags.Section,
        onToggle = { folded = !folded },
        containerColor = tint,
        modifier = modifier,
        settledLine = check?.let(::espressoSettledLine),
        settledPassed = check?.verdict == EspressoCheck.Verdict.Passed,
        footnote = SOURCE_LINE,
        // Grey while waiting, Espresso's colours once passed. A failed or
        // unreadable check gets none: nothing here may soften it. The glow
        // is larger than the section and hangs off its corner, so it rides
        // on the section's own shape and is cut to it.
        glow = if (check == null || check.verdict == EspressoCheck.Verdict.Passed) {
            { EspressoGlow(isOpen = !folded, isChecked = isChecked, modifier = Modifier.hangingOffTopEnd()) }
        } else {
            null
        },
    ) {
        if (check != null) {
            Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                RailCheckList(check.namedChecks.map { RailCheckItem(it.title, it.detail, it.passed) })
                Facts(check, nowMillis)
                Column {
                    NerdStats(check, useBitcoinSymbol, statsStartOpen, dates)
                    RailLink(
                        title = "Open it in Espresso's explorer",
                        // It tells Espresso which transaction was looked up.
                        clickLabel = "open Espresso's explorer in your browser. It shows them which transaction you looked up",
                        testTag = EspressoTags.ExplorerLink,
                        onClick = { runCatching { context.openInBrowser(EspressoIndex.pageUrl(check.spend.txid)) } },
                    )
                }
            }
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

// region The steps

/**
 * The rail's three steps, stamped by the clock where Espresso's list says
 * when: the spend's block, and when their list was updated with it.
 */
internal fun espressoSteps(
    state: EspressoChecks.State,
    ticked: Int,
    isLooking: Boolean,
    onLookAgain: () -> Unit,
    nowMillis: Long,
    dates: DateDisplay,
): List<RailStep> {
    val check = (state as? EspressoChecks.State.Checked)?.check
    val steps = listOf(blockStep(state, check), listStep(state, isLooking, onLookAgain, nowMillis), checksStep(check, ticked))
    val stamps = RailStamp.stamps(
        listOf(
            check?.spend?.time?.let { RailStamp.Moment((it * 1000).toLong(), since = false) },
            check?.list?.updated?.let { RailStamp.Moment((it * 1000).toLong(), since = false) },
            null,
        ),
        nowMillis,
        dates,
    )
    return steps.mapIndexed { index, step -> step.copy(stamp = stamps[index]) }
}

private fun blockStep(state: EspressoChecks.State, check: EspressoCheck?): RailStep {
    val title = "In a Bitcoin block"
    if (state == EspressoChecks.State.WaitingForBlock) {
        return RailStep(
            id = "block",
            title = title,
            mark = RailMark.Running,
            line = "Waiting for its block. Espresso checks only spends in a block.",
            spoken = "Under way. Waiting for its block",
        )
    }
    val line = check?.spend?.height?.let { "Block ${grouped(it)}" } ?: "In a block"
    return RailStep(id = "block", title = title, mark = RailMark.Done, line = line, spoken = "Done. $line")
}

private fun listStep(state: EspressoChecks.State, isLooking: Boolean, onLookAgain: () -> Unit, nowMillis: Long): RailStep {
    val step = RailStep(id = "list", title = "On Espresso's list", mark = RailMark.Future, credit = RailCredit.Espresso)
    val lookAgain = RailAction(title = "Look again", testTag = EspressoTags.LookAgain, isBusy = isLooking, run = onLookAgain)
    val shown = when (state) {
        EspressoChecks.State.WaitingForBlock -> step
        EspressoChecks.State.Looking -> step.copy(mark = RailMark.Running, line = "Reading Espresso's list")
        is EspressoChecks.State.NotListed -> when {
            state.unreachable -> step.copy(mark = RailMark.Running, line = "Couldn't reach Espresso's list", action = lookAgain)
            state.scannedPast -> step.copy(
                mark = RailMark.Failed,
                line = "Their list read past its block without it. Their scanner may have missed it; your bitcoin is back either way.",
                action = lookAgain,
            )
            else -> {
                val whenLooked = state.lookedAtMillis?.let { ", looked ${namedRelative(it, nowMillis)}" } ?: ""
                step.copy(mark = RailMark.Running, line = "Not on it yet. They rebuild it about once a block$whenLooked", action = lookAgain)
            }
        }
        // When their list had it is the stamp beside this line.
        is EspressoChecks.State.Checked -> step.copy(mark = RailMark.Done, line = "Found on their list")
    }
    return shown.copy(spoken = spoken(shown))
}

private fun checksStep(check: EspressoCheck?, ticked: Int): RailStep {
    val step = RailStep(id = "checks", title = "Spend checked", mark = RailMark.Future, credit = RailCredit.Espresso, spoken = "To come")
    check ?: return step
    val named = check.namedChecks
    val shown = if (ticked < named.size) {
        step.copy(
            mark = RailMark.Running,
            ticks = named.size to ticked,
            line = if (ticked > 0) named[ticked - 1].title else "Reading their checks",
        )
    } else {
        val failed = named.count { !it.passed }
        when (check.verdict) {
            EspressoCheck.Verdict.Passed -> step.copy(mark = RailMark.Done, line = "${named.size} of ${named.size} checks passed")
            EspressoCheck.Verdict.Failed -> step.copy(
                mark = RailMark.Failed,
                line = if (failed == 0) "Espresso flagged this spend" else "$failed of ${named.size} checks did not pass",
            )
            EspressoCheck.Verdict.Unreadable -> step.copy(mark = RailMark.Failed, line = "Couldn't read Espresso's checks")
        }
    }
    return shown.copy(spoken = spoken(shown))
}

private fun spoken(step: RailStep): String {
    val where = when (step.mark) {
        RailMark.Future -> "To come"
        RailMark.Running -> "Under way"
        RailMark.Done -> "Done"
        RailMark.Failed -> "Did not pass"
    }
    return listOfNotNull(where, step.line?.let { "Espresso. $it" }).joinToString(". ")
}

/** The one line under the title once Espresso has checked the spend. */
internal fun espressoSettledLine(check: EspressoCheck): String {
    val checks = check.namedChecks
    val failed = checks.count { !it.passed }
    return when (check.verdict) {
        EspressoCheck.Verdict.Passed -> "Passed all ${checks.size} checks"
        EspressoCheck.Verdict.Unreadable -> "Couldn't read Espresso's checks"
        EspressoCheck.Verdict.Failed ->
            if (failed == 0) "Espresso flagged this spend" else "$failed of ${checks.size} checks did not pass"
    }
}

// endregion

// region Once it is checked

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
        rows.forEach { (label, value) -> NerdFactRow(label, value) }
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
                    group.rows.forEach { NerdFactRow(it.label, it.value, it.isCode) }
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
 * A label and its value in Espresso's statistics, side by side while they fit
 * on one line, the value under its label when they do not. Codes (transaction
 * IDs, hashes) are set in the mono face and can be selected.
 */
@Composable
internal fun NerdFactRow(label: String, value: String, isCode: Boolean = false) {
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

internal fun twoDecimals(value: Double): String = String.format(Locale.getDefault(), "%.2f", value)

internal fun grouped(value: Long): String = NumberFormat.getIntegerInstance().format(value)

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
internal fun Disclosure(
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

    val fadeSpec = tween<Float>(CashuMotion.EspressoGlowFadeMs, easing = CashuMotion.StrongEaseOut)
    val opacity = animateFloatAsState(
        targetValue = when {
            isOpen -> if (isChecked) 1f else 0.5f
            else -> if (isChecked) 0.45f else 0f
        },
        animationSpec = fadeSpec,
        label = "espresso-glow-fade",
    )
    val bloomSpec = tween<Float>(CashuMotion.EspressoGlowBloomMs, easing = CashuMotion.StrongEaseOut)
    val bloomScale = animateFloatAsState(if (isOpen || reduceMotion) 1f else 0.9f, bloomSpec, label = "espresso-glow-scale")
    val bloomTurn = animateFloatAsState(if (isOpen || reduceMotion) 0f else -10f, bloomSpec, label = "espresso-glow-bloom")

    // The turn moves the glow a fraction of a point a frame, so it is drawn
    // at a low rate rather than redrawing the blurred mark at the display's
    // full rate for a change nobody can see. The angle is read off the clock
    // inside graphicsLayer so ticks update the GPU layer without recomposing.
    val turn = remember { mutableFloatStateOf(0f) }
    if (turns) {
        LaunchedEffect(Unit) {
            val start = System.nanoTime()
            while (isActive) {
                val elapsedMs = (System.nanoTime() - start) / 1_000_000L
                turn.floatValue = (elapsedMs % CashuMotion.EspressoGlowTurnPeriodMs).toFloat() /
                    CashuMotion.EspressoGlowTurnPeriodMs * 360f
                delay(CashuMotion.EspressoGlowFrameIntervalMs)
            }
        }
    }

    val light = EspressoPalette.tan()
    val mark = EspressoPalette.brown()
    val lightAlpha = animateFloatAsState(
        targetValue = if (isChecked) 0.7f else 0.45f,
        animationSpec = fadeSpec,
        label = "espresso-glow-light-alpha",
    )
    val blurs = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !inspection
    val density = LocalDensity.current
    val blurPx = with(density) { GlowBlurRadius.toPx() }
    // How far the blur spreads: about twice its deviation of 26 dp.
    val featherPx = with(density) { 52.dp.toPx() }

    Box(
        modifier = modifier
            .clearAndSetSemantics {}
            .graphicsLayer {
                alpha = opacity.value
                scaleX = bloomScale.value
                scaleY = bloomScale.value
                rotationZ = turn.floatValue + bloomTurn.value
            },
    ) {
        // The light: a blurred copy in Espresso's tan, subtle at 45% while waiting and 70% once checked.
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = lightAlpha.value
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
