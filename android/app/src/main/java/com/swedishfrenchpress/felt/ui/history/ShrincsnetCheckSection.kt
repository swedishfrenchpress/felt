package com.swedishfrenchpress.felt.ui.history

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.Core.Bitcoin.ShrincsSigning
import com.swedishfrenchpress.felt.Core.Bitcoin.ShrincsTransactionDetails
import com.swedishfrenchpress.felt.Core.Bitcoin.ShrincsWalletDetails
import com.swedishfrenchpress.felt.Core.Bitcoin.ShrincsnetLookup
import com.swedishfrenchpress.felt.Core.Bitcoin.ShrincsnetReading
import com.swedishfrenchpress.felt.Core.Bitcoin.ShrincsnetReadingStore
import com.swedishfrenchpress.felt.Core.DateDisplay
import com.swedishfrenchpress.felt.Core.RailStamp
import com.swedishfrenchpress.felt.Models.WalletTransaction
import com.swedishfrenchpress.felt.ui.components.ShrincsnetColor
import com.swedishfrenchpress.felt.ui.components.openInBrowser
import com.swedishfrenchpress.felt.ui.theme.FeltMotion
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import com.swedishfrenchpress.felt.ui.vault.NerdFactRow
import com.swedishfrenchpress.felt.ui.vault.RailAccordion
import com.swedishfrenchpress.felt.ui.vault.RailAction
import com.swedishfrenchpress.felt.ui.vault.RailLink
import com.swedishfrenchpress.felt.ui.vault.RailMark
import com.swedishfrenchpress.felt.ui.vault.RailStep
import com.swedishfrenchpress.felt.ui.vault.grouped
import com.swedishfrenchpress.felt.ui.vault.namedRelative
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val FOOTNOTE = "A SHRINCSnet block takes a spend only once its nodes have checked its SHRINCS signature. " +
    "From SHRINCSnet's own node and explorer, not from felt; its consensus code has not been reviewed."

/**
 * What SHRINCSnet's own tools say about a payment, as a rail
 * ([RailAccordion]), the way Espresso's check sits on a vault's receipts: a
 * second opinion that does not come from felt. On SHRINCSnet receipts, under
 * the rows (iOS `ShrincsnetCheckSection`).
 *
 * The steps: for a payment out, the signature checked on this phone before
 * it left; the payment in a SHRINCSnet block, which means the network's
 * nodes checked its SHRINCS signature as a rule of the chain; and
 * SHRINCSnet's explorer reading, with its own code, that it was spent with
 * SHRINCS. While it is under way the card is open, and it is under way until
 * the payment is in a block: a payment the explorer has read but no block
 * holds yet has not been through the check the card is named for. Once it is
 * in a block and read, its last step lights, and a moment later the card
 * settles and folds to one line, as Espresso's does.
 *
 * Opened by hand, it holds, on a payment out, the key's two trees with the
 * path its signature took ([ShrincsKeyFigure]); then a few facts, Statistics
 * for nerds and a link to SHRINCSnet's explorer, laid out as Espresso's check
 * is. A reading of a payment in a block is kept in [readings], so the receipt
 * opens folded the next time rather than reading again.
 */
@Composable
internal fun ShrincsnetCheckSection(
    transaction: WalletTransaction,
    details: ShrincsTransactionDetails,
    wallet: ShrincsWalletDetails?,
    readings: ShrincsnetReadingStore?,
    useBitcoinSymbol: Boolean,
    modifier: Modifier = Modifier,
    lookup: ShrincsnetLookup = ShrincsnetLookup.shared,
    /** The time it is, in milliseconds; a test or a still stands in for the clock. */
    nowMillis: () -> Long = System::currentTimeMillis,
) {
    val isOutgoing = details.spends.isNotEmpty()
    // Only a reading that can no longer change is taken as kept.
    val kept = remember(transaction.id) {
        readings?.reading(transaction.id)?.takeIf { it.reading.isFinal(outgoing = isOutgoing) }
    }
    val wasKept = kept != null
    var reading by remember(transaction.id) { mutableStateOf(kept?.reading) }
    var readAt by remember(transaction.id) { mutableStateOf(kept?.readAtMillis) }
    var isLooking by remember(transaction.id) { mutableStateOf(false) }
    var unreachable by remember(transaction.id) { mutableStateOf(false) }
    var folded by rememberSaveable(transaction.id) { mutableStateOf(wasKept) }
    // The card has settled: it has its mark and one line, and can be opened.
    // A reading that lands while watched shows its lit step first.
    var shown by rememberSaveable(transaction.id) { mutableStateOf(wasKept) }
    val reduceMotion = rememberReducedMotion()
    val scope = rememberCoroutineScope()
    val uses24HourClock = DateDisplay.systemUses24HourClock
    val dates = remember(uses24HourClock) { DateDisplay() }

    // A look that outlasts this composition reads the receipt as it is now.
    val latestTransaction by rememberUpdatedState(transaction)
    val latestDetails by rememberUpdatedState(details)
    val latestWallet by rememberUpdatedState(wallet)

    fun check() = ShrincsnetCheck(
        transaction = latestTransaction,
        details = latestDetails,
        wallet = latestWallet,
        reading = reading,
        readAtMillis = readAt,
        isLooking = isLooking,
        unreachable = unreachable,
    )

    suspend fun look() {
        // A kept reading is of a payment in a block, and final.
        if (wasKept && reading != null) return
        isLooking = true
        val answer = lookup.reading(transaction.id)
        val now = nowMillis()
        isLooking = false
        unreachable = answer == null
        if (answer != null) {
            reading = answer
            readAt = now
            if (answer.isFinal(outgoing = isOutgoing)) readings?.keep(answer, transaction.id, now)
        }
        // From here on it is about what is known now, from this look or an
        // earlier one: a payment read before its block settles when the
        // wallet learns of the block, even if this look could not reach
        // SHRINCSnet. Read while watched, as Espresso's check: the step
        // lights, holds, then the card settles and folds in one motion. What
        // is under the rail, the figure too, is drawn when it is opened by
        // hand. With reduced motion, at once.
        if (!check().settled || shown) return
        if (!reduceMotion) delay(FeltMotion.ShrincsnetFoldHoldMs)
        shown = true
        folded = true
    }

    // Looks again when the payment lands in a block.
    LaunchedEffect(transaction.id, transaction.confirmedHeight) { look() }

    val current = check()
    val lookAgain = RailAction(
        title = "Look again",
        testTag = ShrincsnetTags.LookAgain,
        isBusy = isLooking,
        run = { scope.launch { look() } },
    )
    val readingFailed = current.readingStep(lookAgain).mark == RailMark.Failed
    val tinted = !folded && current.isChecked
    val tint by animateColorAsState(
        targetValue = if (tinted) ShrincsnetPalette.tint() else MaterialTheme.colorScheme.surfaceContainer,
        animationSpec = tween(FeltMotion.EspressoTintMs, easing = FeltMotion.EaseOut),
        label = "shrincsnet-tint",
    )
    val context = LocalContext.current
    RailAccordion(
        title = "Checked by SHRINCSnet",
        settled = current.settled && shown,
        folded = folded,
        steps = current.steps(lookAgain, nowMillis(), dates),
        testTag = ShrincsnetTags.Section,
        onToggle = { folded = !folded },
        containerColor = tint,
        modifier = modifier,
        settledLine = current.summary,
        settledPassed = current.isChecked,
        footnote = FOOTNOTE,
        // A soft, still cyan light in the corner, fuller once read and open.
        // None on a reading that did not pass: nothing here may soften it.
        glow = if (readingFailed) null else { { ShrincsnetGlow(tinted = tinted) } },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            current.figure?.let { (signed, bytes) ->
                ShrincsKeyFigure(signed = signed, signatureBytes = bytes, modifier = Modifier.padding(top = 6.dp))
            }
            Column {
                current.facts(nowMillis()).forEach { (label, value) -> NerdFactRow(label, value) }
            }
            Column {
                ShrincsnetNerdStats(
                    transaction = transaction,
                    details = details,
                    wallet = wallet,
                    reading = reading,
                    useBitcoinSymbol = useBitcoinSymbol,
                )
                val url = BitcoinNetwork.Shrincsnet.transactionUrl(transaction.id)
                if (url != null) {
                    RailLink(
                        title = "Open it in SHRINCSnet's explorer",
                        clickLabel = "open SHRINCSnet's explorer in your browser",
                        testTag = ShrincsnetTags.ExplorerLink,
                        onClick = { runCatching { context.openInBrowser(url) } },
                    )
                }
            }
        }
    }
}

/**
 * A soft, still cyan light in the card's corner (iOS `surface`): faint while
 * the card is closed or under way, fuller once read and open.
 */
@Composable
private fun ShrincsnetGlow(tinted: Boolean) {
    val opacity by animateFloatAsState(
        targetValue = if (tinted) 0.3f else 0.12f,
        animationSpec = tween(FeltMotion.EspressoGlowFadeMs, easing = FeltMotion.StrongEaseOut),
        label = "shrincsnet-glow",
    )
    Canvas(Modifier.fillMaxSize().clearAndSetSemantics {}) {
        val center = Offset(size.width - 40.dp.toPx(), 20.dp.toPx())
        val oval = Size(220.dp.toPx(), 200.dp.toPx())
        drawOval(
            brush = Brush.radialGradient(
                colors = listOf(ShrincsnetColor, ShrincsnetColor.copy(alpha = 0f)),
                center = center,
                radius = 110.dp.toPx(),
            ),
            topLeft = Offset(center.x - oval.width / 2, center.y - oval.height / 2),
            size = oval,
            alpha = opacity,
        )
    }
}

/**
 * SHRINCSnet's cyan, from its mark ([ShrincsnetColor]), and the card's tint
 * while open (iOS `ShrincsnetPalette`). Only in this section and the
 * network's mark.
 */
internal object ShrincsnetPalette {
    private val tintDark = ShrincsnetColor.copy(alpha = 0.09f)
    private val tintLight = Color(237, 248, 254)

    @Composable
    fun tint(): Color = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) tintDark else tintLight
}

/**
 * Where Checked by SHRINCSnet stands, worked out from what is known: the
 * payment, what SHRINCS put into it, and SHRINCSnet's reading so far. Plain
 * values, so the steps and lines can be checked without a screen.
 */
internal class ShrincsnetCheck(
    val transaction: WalletTransaction,
    val details: ShrincsTransactionDetails,
    val wallet: ShrincsWalletDetails?,
    val reading: ShrincsnetReading?,
    val readAtMillis: Long?,
    val isLooking: Boolean,
    val unreachable: Boolean,
) {
    val isOutgoing: Boolean get() = details.spends.isNotEmpty()

    private val height: Long? get() = reading?.height ?: transaction.confirmedHeight

    /** Read, and in a block; or read as something that does not pass, which a block would not change. */
    val settled: Boolean
        get() = when (readingStep(null).mark) {
            RailMark.Failed -> true
            RailMark.Done -> blockStep.mark == RailMark.Done
            RailMark.Future, RailMark.Running -> false
        }

    val isChecked: Boolean get() = settled && readingStep(null).mark == RailMark.Done

    /** The figure, for a payment out signed with SHRINCS. */
    val figure: Pair<ShrincsKeyDrawing.Signed, Int>?
        get() {
            val spend = details.spends.firstOrNull { it.leaf == "pqc" } ?: return null
            if (spend.kind == "stateless") return ShrincsKeyDrawing.Signed.Stateless to spend.signatureBytes
            val number = ShrincsReceipt.compactNumber(spend, counter = details.counters.firstOrNull()) ?: return null
            return ShrincsKeyDrawing.Signed.Compact(number) to spend.signatureBytes
        }

    /** The few things worth seeing without opening the statistics. */
    fun facts(nowMillis: Long): List<Pair<String, String>> = buildList {
        val spend = details.spends.firstOrNull()
        if (spend != null) {
            add("Signed with" to ShrincsReceipt.signatureKind(spend, counter = details.counters.firstOrNull()))
            add("Signature" to "${grouped(spend.signatureBytes.toLong())} bytes")
        } else {
            add("Paid to" to "Pay-to-Merkle-Root")
            // Receiving signs nothing; what the next payment will sign with.
            wallet?.signing?.let { add("Next signature" to next(it)) }
        }
        height?.let { add("Block" to grouped(it)) }
        readAtMillis?.let { add("SHRINCSnet's explorer" to "Read ${namedRelative(it, nowMillis)}") }
    }

    /**
     * The rail's steps, each stamped by the clock as Espresso's: when it was
     * sent (the phone checks it just before), its block's time, and when
     * SHRINCSnet's explorer read it.
     */
    fun steps(lookAgain: RailAction?, nowMillis: Long, dates: DateDisplay): List<RailStep> {
        val read = readingStep(lookAgain)
        val steps = if (isOutgoing) listOf(phoneStep, blockStep, read) else listOf(blockStep, read)
        val block = reading?.blockTimeSeconds?.times(1000) ?: transaction.confirmedAtMillis
        val readMoment = readAtMillis?.takeIf { read.mark == RailMark.Done || read.mark == RailMark.Failed }
        val moments = buildList<RailStamp.Moment?> {
            if (isOutgoing) add(RailStamp.Moment(transaction.dateEpochMillis, since = false))
            add(block?.let { RailStamp.Moment(it, since = false) })
            add(readMoment?.let { RailStamp.Moment(it, since = false) })
        }
        val stamps = RailStamp.stamps(moments, nowMillis, dates)
        return steps.mapIndexed { index, step -> step.copy(stamp = stamps[index]) }
    }

    /**
     * felt checks every SHRINCS spend against SHRINCSnet's rules before it
     * hands it to the network, and refuses to send one that fails.
     */
    private val phoneStep: RailStep
        get() {
            // The title says it was checked; the line says what was.
            val line = if (details.spends.all { it.kind == "stateful" }) "Compact signature" else "Stateless signature"
            return RailStep(id = "phone", title = "Checked on this phone", mark = RailMark.Done, line = line, spoken = "Done. $line")
        }

    val blockStep: RailStep
        get() {
            val at = height
            if (at == null) {
                val line = "Waiting for its block"
                return RailStep(
                    id = "block",
                    title = "In a SHRINCSnet block",
                    mark = RailMark.Running,
                    line = line,
                    spoken = "Under way. $line",
                )
            }
            val line = "Block ${grouped(at)}"
            return RailStep(id = "block", title = "In a SHRINCSnet block", mark = RailMark.Done, line = line, spoken = "Done. $line")
        }

    fun readingStep(lookAgain: RailAction?): RailStep {
        var step = RailStep(id = "reading", title = "Read by SHRINCSnet's explorer", mark = RailMark.Future, spoken = "To come")
        val known = reading
        step = when {
            known != null && isOutgoing -> when {
                known.spentThroughShrincs ->
                    step.copy(mark = RailMark.Done, lights = true, line = "Spent with a SHRINCS key")
                known.spends.isEmpty() -> step.copy(mark = RailMark.Running, line = "No P2MR spend read yet")
                else -> step.copy(mark = RailMark.Failed, line = "Read as ${(known.spends + known.keyTypes).joinToString(", ")}")
            }
            known != null -> if (known.p2mrOutputs > 0) {
                step.copy(mark = RailMark.Done, lights = true, line = "Paid to a P2MR address")
            } else {
                step.copy(mark = RailMark.Failed, line = "No P2MR output read")
            }
            isLooking -> step.copy(mark = RailMark.Running, line = "Reading SHRINCSnet's explorer")
            unreachable -> step.copy(mark = RailMark.Running, line = "Couldn't get SHRINCSnet's reading", action = lookAgain)
            else -> step
        }
        return step.copy(spoken = listOfNotNull(word(step.mark), step.line).joinToString(". "))
    }

    /** The one line under the title once SHRINCSnet has read it. */
    val summary: String?
        get() {
            reading ?: return null
            val step = readingStep(null)
            if (step.mark != RailMark.Done) return step.line
            val block = height?.let { ", block ${grouped(it)}" } ?: ""
            return (if (isOutgoing) "Spent with a SHRINCS key" else "Paid to a P2MR address") + block
        }

    companion object {
        /** "Compact, 2 of 65", or "Stateless" for words with no count here or once all 65 are used. */
        fun next(signing: ShrincsSigning): String = when (signing.kind) {
            ShrincsSigning.Kind.Stateful -> "Compact, ${65 - signing.statefulLeft.toInt() + 1} of 65"
            ShrincsSigning.Kind.Stateless, ShrincsSigning.Kind.Exhausted -> "Stateless"
        }

        private fun word(mark: RailMark): String = when (mark) {
            RailMark.Future -> "To come"
            RailMark.Running -> "Under way"
            RailMark.Done -> "Done"
            RailMark.Failed -> "Did not pass"
        }
    }
}
