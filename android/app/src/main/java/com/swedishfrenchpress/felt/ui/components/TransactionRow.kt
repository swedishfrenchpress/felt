package com.swedishfrenchpress.felt.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.TransactionDisplay
import com.swedishfrenchpress.felt.Core.Vault.VaultMove
import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.withMonoDigits
import kotlin.math.roundToInt

// Leading muted directional arrow on a soft circle. Glyph slightly larger
// than half the 40dp circle for clearer direction without growing the pad.
internal val DirectionIconCircle = 36.dp
private val DirectionIconSize = 18.dp

data class TransactionRowModel(
    val transaction: WalletTransaction,
    val title: String,
    val timestamp: String,
    val primaryAmount: String,
    val secondaryAmount: String?,
    /**
     * Shorter timestamp shown when a wide amount squeezes the title column
     * ("Yesterday 10:42 PM" → "Yesterday", "59 min ago" → "59m", prior year → "12/30/25").
     */
    val shortTimestamp: String = timestamp,
    /**
     * Private mode: the amount becomes fixed asterisks with no sign (the colour
     * stays) and reads "Amount hidden", so the real strings never reach the
     * screen or the semantics tree.
     */
    val amountHidden: Boolean = false,
    /**
     * With fiat on, the line under the amount is there before the price is:
     * when the price lands, the amount above stays where it is and the row
     * keeps its height. A sub-cent amount keeps it too, so its row matches
     * the others (iOS `TransactionAmountColumn`).
     */
    val holdsSecondaryLine: Boolean = false,
    /**
     * A payment into or out of the wallet's vault: the vault's mark in place
     * of the arrow, and an amount with no sign that is never green, since the
     * bitcoin is the wallet's own either way (DESIGN.md, Vault moves). The
     * [title] already names the move.
     */
    val vaultMove: VaultMove? = null,
)

/**
 * Canonical timeline row. Leading muted directional arrow (direction is the
 * arrow's orientation, never colour); the title says what happened. The amount
 * is the ledger signal: a confirmed incoming payment is green with a plus, a
 * sent one is primary with no sign, and anything pending is muted with no sign.
 * A vault move wears the vault's mark, and its amount is primary and unsigned.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TransactionRow(
    model: TransactionRowModel,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
) {
    val tx = model.transaction
    val move = model.vaultMove
    // A move to or from the vault is neither received nor sent.
    val incoming = tx.type == TransactionType.Incoming && move == null
    val isTransfer = tx.isSelfTransfer
    val amountColor = when {
        tx.isPending -> MaterialTheme.colorScheme.onSurfaceVariant
        // Match iOS TransactionAmountColumn's .green ledger amounts.
        incoming -> CashuTheme.colors.received
        else -> MaterialTheme.colorScheme.onSurface
    }
    val hidden = model.amountHidden
    val amountText = when {
        hidden -> AmountFormatter.HiddenDigits
        tx.status == TransactionStatus.Completed && incoming -> "+${model.primaryAmount}"
        else -> model.primaryAmount
    }
    val semanticParts = listOfNotNull(
        model.title,
        // Sent to yourself and a vault move are neither; the title already says what each is.
        if (isTransfer || move != null) null else if (incoming) "Incoming" else "Outgoing",
        TransactionDisplay.statusText(tx),
        if (hidden) AmountFormatter.HiddenAmountLabel else amountText,
        model.secondaryAmount?.takeIf { !hidden },
        model.timestamp,
    )
    // The row's own description already says "Amount hidden"; keep the
    // fading-out digits from being read alongside it. On a wrapper, not on
    // the text: on the text itself it would also drop the text's own
    // semantics, so the hidden "****" could no longer be found in the tree.
    val amountSemantics = if (hidden) Modifier.clearAndSetSemantics {} else Modifier
    LedgerRowLayout(
        modifier = modifier
            .fillMaxWidth()
            .semantics {
                contentDescription = semanticParts.joinToString(", ")
            }
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
                onLongClickLabel = onLongClickLabel,
            )
            // iOS `TransactionRowView` in its list: 20 from the screen's edge, 16 above and below.
            .padding(horizontal = CashuTheme.spacing.loose, vertical = CashuTheme.spacing.comfortable),
        icon = {
            if (move != null) {
                VaultMoveIcon(move)
            } else {
                DirectionIcon(incoming = incoming, isTransfer = isTransfer)
            }
        },
        title = {
            val stacked = LocalDensity.current.fontScale >= LEDGER_ROW_STACK_FONT_SCALE
            Text(
                text = model.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = if (stacked) 2 else 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        subtitle = {
            Text(
                // A payment still on its way says so where its time sits; the time
                // stays in the spoken label (iOS `TransactionRowView` parity).
                text = TransactionDisplay.rowSubtitle(tx, model.timestamp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                // One line: a date is never broken in the middle.
                maxLines = 1,
                softWrap = false,
            )
        },
        shortSubtitle = {
            Text(
                text = TransactionDisplay.rowSubtitle(tx, model.shortTimestamp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
            )
        },
        amount = {
            Box(amountSemantics) {
                AmountText(
                    text = amountText,
                    style = MaterialTheme.typography.bodyLarge
                        .copy(fontWeight = FontWeight.Medium)
                        .withMonoDigits(),
                    color = amountColor,
                    animated = false,
                    maxLines = 1,
                )
            }
        },
        secondaryAmount = {
            if (model.secondaryAmount != null || model.holdsSecondaryLine) Box(
                // An empty line is only held, never read.
                if (model.secondaryAmount == null) Modifier.clearAndSetSemantics {} else amountSemantics,
            ) {
                AmountText(
                    // A no-break space, not nothing: the line keeps its height
                    // and the fiat value fades out rather than snapping away.
                    text = if (hidden || model.secondaryAmount == null) "\u00A0" else model.secondaryAmount,
                    style = MaterialTheme.typography.bodyMedium
                        .copy(fontWeight = FontWeight.Normal)
                        .withMonoDigits(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    animated = false,
                    maxLines = 1,
                )
            }
        },
    )
}

/** Accessibility text-size cutover where ledger and vault rows stack uniformly (DESIGN.md). */
internal const val LEDGER_ROW_STACK_FONT_SCALE = 1.3f

/** Base title-column floor at 1x text scale (iOS `LedgerRowMetrics.titleFloor`). */
private val LedgerTitleFloor = 72.dp

/**
 * A ledger row's parts: the icon, the title over the time, and the amount over
 * its fiat value at the end (iOS `TransactionRowView` / PR #25).
 *
 * A row's shape depends only on text size, never on the amount. At accessibility
 * sizes ([LEDGER_ROW_STACK_FONT_SCALE] and up), every row stacks uniformly so
 * the amount sits under the time at the leading edge. At standard sizes, every
 * row stays horizontal with the amount anchored to the trailing edge: slack
 * gives way first, then the title truncates down to the scaled title floor while
 * long timestamps switch to [shortSubtitle], and extreme amounts scale down so
 * an amount is never cut short.
 */
@Composable
internal fun LedgerRowLayout(
    icon: @Composable () -> Unit,
    title: @Composable () -> Unit,
    subtitle: @Composable () -> Unit,
    amount: @Composable () -> Unit,
    secondaryAmount: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    shortSubtitle: @Composable () -> Unit = subtitle,
) {
    val gap = 14.dp
    val stackedGap = CashuTheme.spacing.micro
    val fontScale = LocalDensity.current.fontScale
    val stacked = fontScale >= LEDGER_ROW_STACK_FONT_SCALE
    Layout(
        contents = listOf(icon, title, subtitle, shortSubtitle, amount, secondaryAmount),
        modifier = modifier,
    ) { slots, constraints ->
        val iconSlot = slots[0]
        val titleSlot = slots[1]
        val subtitleSlot = slots[2]
        val shortSubtitleSlot = slots[3]
        val amountSlot = slots[4]
        val secondarySlot = slots[5]
        val width = constraints.maxWidth
        val gapPx = gap.roundToPx()
        val loose = Constraints(maxWidth = width)
        val iconPlaceable = iconSlot.firstOrNull()?.measure(loose)
        val iconWidth = iconPlaceable?.width ?: 0
        val textStart = iconWidth + gapPx
        val textRoom = (width - textStart).coerceAtLeast(0)
        val unbounded = Constraints()

        val iconHeight = iconPlaceable?.height ?: 0

        if (stacked) {
            val amounts = (amountSlot + secondarySlot).map { ShrunkToFit(it.measure(unbounded), textRoom) }
            val titlePlaceables = titleSlot.map { it.measure(Constraints(maxWidth = textRoom)) }
            val fullSubtitles = subtitleSlot.map { it.measure(unbounded) }
            val useShort = fullSubtitles.any { it.width > textRoom }
            val subtitles = (if (useShort) shortSubtitleSlot.map { it.measure(unbounded) } else fullSubtitles)
                .map { ShrunkToFit(it, textRoom) }
            val titleHeight = titlePlaceables.sumOf { it.height }
            val textHeight = titleHeight + subtitles.sumOf { it.height }
            val amountHeight = amounts.sumOf { it.height }
            val amountTop = textHeight + if (amountHeight > 0) stackedGap.roundToPx() else 0
            val height = maxOf(iconHeight, amountTop + amountHeight)
            layout(width, height) {
                // The icon sits on the title's first line, as it sits on the row's middle beside.
                val firstLine = titlePlaceables.firstOrNull()?.height ?: iconHeight
                iconPlaceable?.placeRelative(0, ((firstLine - iconHeight) / 2).coerceAtLeast(0))
                var y = 0
                titlePlaceables.forEach { it.placeRelative(textStart, y); y += it.height }
                subtitles.forEach { it.place(this, textStart, y); y += it.height }
                y = amountTop
                amounts.forEach { it.place(this, textStart, y); y += it.height }
            }
        } else {
            // Reserve at least the scaled title floor so titles and short dates stay readable.
            val titleFloorPx = (LedgerTitleFloor.toPx() * fontScale).roundToInt().coerceAtMost(textRoom / 2)
            val hasAmount = amountSlot.isNotEmpty() || secondarySlot.isNotEmpty()
            val maxAmountRoom = if (hasAmount) {
                (textRoom - titleFloorPx - gapPx).coerceAtLeast(0)
            } else {
                0
            }
            val amounts = (amountSlot + secondarySlot).map { ShrunkToFit(it.measure(unbounded), maxAmountRoom) }
            val amountWidth = amounts.maxOfOrNull { it.width } ?: 0
            val besideRoom = (textRoom - if (amountWidth > 0) amountWidth + gapPx else 0).coerceAtLeast(0)

            val titlePlaceables = titleSlot.map { it.measure(Constraints(maxWidth = besideRoom)) }
            val fullSubtitles = subtitleSlot.map { it.measure(unbounded) }
            val useShort = fullSubtitles.any { it.width > besideRoom }
            val subtitles = (if (useShort) shortSubtitleSlot.map { it.measure(unbounded) } else fullSubtitles)
                .map { ShrunkToFit(it, besideRoom) }

            val titleHeight = titlePlaceables.sumOf { it.height }
            val textHeight = titleHeight + subtitles.sumOf { it.height }
            val amountHeight = amounts.sumOf { it.height }
            val height = maxOf(iconHeight, textHeight, amountHeight)
            layout(width, height) {
                iconPlaceable?.placeRelative(0, (height - iconHeight) / 2)
                var y = (height - textHeight) / 2
                titlePlaceables.forEach { it.placeRelative(textStart, y); y += it.height }
                subtitles.forEach { it.place(this, textStart, y); y += it.height }
                y = (height - amountHeight) / 2
                amounts.forEach { it.place(this, width - it.width, y); y += it.height }
            }
        }
    }
}

/**
 * A measured line and the size it is drawn at: its own, or smaller when it
 * is wider than [room], so that it is whole either way.
 */
private class ShrunkToFit(private val placeable: Placeable, room: Int) {
    private val scale: Float =
        if (placeable.width > room && placeable.width > 0) room.toFloat() / placeable.width else 1f
    val width: Int = if (scale < 1f) room else placeable.width
    val height: Int = if (scale < 1f) (placeable.height * scale).roundToInt() else placeable.height

    fun place(scope: Placeable.PlacementScope, x: Int, y: Int) = with(scope) {
        if (scale < 1f) {
            placeable.placeRelativeWithLayer(x, y) {
                transformOrigin = TransformOrigin(0f, 0f)
                scaleX = scale
                scaleY = scale
            }
        } else {
            placeable.placeRelative(x, y)
        }
    }
}

/**
 * Muted directional arrow on a soft neutral circle (iOS TransactionIcon): down
 * for a payment in, up for one the wallet sent, to itself included.
 */
@Composable
internal fun DirectionIcon(incoming: Boolean, isTransfer: Boolean = false) {
    val (glyph, description) = when {
        // As on iOS, the up arrow: the wallet sent it. The title already
        // says "Sent to yourself"; the glyph adds nothing to hear.
        isTransfer -> Icons.Filled.ArrowUpward to null
        incoming -> Icons.Filled.ArrowDownward to "Incoming"
        else -> Icons.Filled.ArrowUpward to "Outgoing"
    }
    Box(
        modifier = Modifier
            .size(DirectionIconCircle)
            .background(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = CircleShape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = glyph,
            contentDescription = description,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(DirectionIconSize),
        )
    }
}
