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
import androidx.compose.material.icons.filled.SwapHoriz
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.TransactionDisplay
import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.TransactionType
import com.swedishfrenchpress.felt.Models.WalletTransaction
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.withMonoDigits
import kotlin.math.roundToInt

// Leading muted directional arrow on a soft circle. Glyph slightly larger
// than half the 40dp circle for clearer direction without growing the pad.
internal val DirectionIconCircle = 40.dp
private val DirectionIconSize = 24.dp

data class TransactionRowModel(
    val transaction: WalletTransaction,
    val title: String,
    val timestamp: String,
    val primaryAmount: String,
    val secondaryAmount: String?,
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
)

/**
 * Canonical timeline row. Leading muted directional arrow (direction is the
 * arrow's orientation, never colour); the title says what happened. The amount
 * is the ledger signal: a confirmed incoming payment is green with a plus, a
 * sent one is primary with no sign, and anything pending is muted with no sign.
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
    val incoming = tx.type == TransactionType.Incoming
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
        // Sent to yourself is neither; its title already says what it is.
        if (isTransfer) null else if (incoming) "Incoming" else "Outgoing",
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
            // Slightly looser than the original 16pt so home Recent + History
            // breathe between rows without going sparse.
            .padding(horizontal = CashuTheme.spacing.comfortable, vertical = 18.dp),
        icon = {
            DirectionIcon(incoming = incoming, isTransfer = isTransfer)
        },
        title = {
            Text(
                text = model.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                // One line beside the amount, where the row only goes when
                // the title fits whole; two once the amount is under it.
                maxLines = 2,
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

/**
 * A ledger row's parts: the icon, the title over the time, and the amount over
 * its fiat value at the end (iOS `TransactionRowView`). Nothing in it is cut
 * short. When the title, the time and the amount cannot all be shown whole on
 * one line (a big amount, a small phone, or large text), the amount moves
 * under the time, at the start, and the title takes the whole width. An
 * amount or a time too long even for that is drawn smaller until it fits.
 */
@Composable
internal fun LedgerRowLayout(
    icon: @Composable () -> Unit,
    title: @Composable () -> Unit,
    subtitle: @Composable () -> Unit,
    amount: @Composable () -> Unit,
    secondaryAmount: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val gap = CashuTheme.spacing.default
    val stackedGap = CashuTheme.spacing.micro
    Layout(
        contents = listOf(icon, title, subtitle, amount, secondaryAmount),
        modifier = modifier,
    ) { slots, constraints ->
        val (iconSlot, titleSlot, subtitleSlot, amountSlot, secondarySlot) = slots
        val width = constraints.maxWidth
        val gapPx = gap.roundToPx()
        val loose = Constraints(maxWidth = width)
        val iconPlaceable = iconSlot.firstOrNull()?.measure(loose)
        val iconWidth = iconPlaceable?.width ?: 0
        val textStart = iconWidth + gapPx
        val textRoom = (width - textStart).coerceAtLeast(0)

        // The amount and the time are measured at their own width, never
        // squeezed: what does not fit is drawn smaller, not cut.
        val unbounded = Constraints()
        val amounts = (amountSlot + secondarySlot).map { ShrunkToFit(it.measure(unbounded), textRoom) }
        val amountWidth = amounts.maxOfOrNull { it.width } ?: 0
        val besideRoom = textRoom - if (amountWidth > 0) amountWidth + gapPx else 0
        val titleNeeds = titleSlot.maxOfOrNull { it.maxIntrinsicWidth(Constraints.Infinity) } ?: 0
        val subtitleNeeds = subtitleSlot.maxOfOrNull { it.maxIntrinsicWidth(Constraints.Infinity) } ?: 0
        val stacked = besideRoom < maxOf(titleNeeds, subtitleNeeds)

        val textWidth = if (stacked) textRoom else besideRoom.coerceAtLeast(0)
        val titlePlaceables = titleSlot.map { it.measure(Constraints(maxWidth = textWidth)) }
        val subtitles = subtitleSlot.map { ShrunkToFit(it.measure(unbounded), textWidth) }
        val titleHeight = titlePlaceables.sumOf { it.height }
        val textHeight = titleHeight + subtitles.sumOf { it.height }
        val amountHeight = amounts.sumOf { it.height }
        val iconHeight = iconPlaceable?.height ?: 0

        if (stacked) {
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
 * Muted directional arrow on a soft neutral circle (iOS TransactionIcon). A
 * payment the wallet sent to itself is neither received nor sent, so it takes
 * a two-way arrow.
 */
@Composable
internal fun DirectionIcon(incoming: Boolean, isTransfer: Boolean = false) {
    val (glyph, description) = when {
        // The title already says "Sent to yourself"; the glyph adds nothing to hear.
        isTransfer -> Icons.Filled.SwapHoriz to null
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
