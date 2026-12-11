package com.swedishfrenchpress.felt.ui.history

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swedishfrenchpress.felt.Core.AmountDisplayText
import com.swedishfrenchpress.felt.Core.DateDisplay
import com.swedishfrenchpress.felt.Core.TransactionDisplay
import com.swedishfrenchpress.felt.Core.Vault.VaultMove
import com.swedishfrenchpress.felt.Core.Vault.VaultSendRule
import com.swedishfrenchpress.felt.Models.Chain.BlockConfirmation
import com.swedishfrenchpress.felt.Models.TransactionStatus
import com.swedishfrenchpress.felt.Models.WalletTransaction
import com.swedishfrenchpress.felt.ui.blocks.VaultReceiptGrid
import com.swedishfrenchpress.felt.ui.components.ExplorerLinkRow
import com.swedishfrenchpress.felt.ui.components.InspectorRow
import com.swedishfrenchpress.felt.ui.components.InspectorRowStyle
import com.swedishfrenchpress.felt.ui.components.formatRelativeTimestamp
import com.swedishfrenchpress.felt.ui.theme.CashuMotion
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
import com.swedishfrenchpress.felt.ui.theme.LeadingLabel
import com.swedishfrenchpress.felt.ui.theme.atSize
import com.swedishfrenchpress.felt.ui.theme.rememberReducedMotion
import com.swedishfrenchpress.felt.ui.theme.withMonoDigits

/** The test tag on a vault move's padlock and its words. */
internal const val VAULT_MOVE_STATUS_TAG = "vault-move-status"

/** What a vault move's receipt says under its padlock: where the move stands, and its blocks. */
internal data class VaultMoveWords(val title: String, val detail: String)

/**
 * The words under the padlock (iOS `vaultWords`). [other] is the trip's
 * other half, when the wallet has it.
 */
internal fun vaultMoveWords(
    move: VaultMove,
    transaction: WalletTransaction,
    other: WalletTransaction?,
    nowMillis: Long = System.currentTimeMillis(),
    dates: DateDisplay = DateDisplay(),
): VaultMoveWords {
    val height = transaction.confirmedHeight
    if (transaction.status != TransactionStatus.Completed || height == null) {
        return if (move.isInto) {
            VaultMoveWords("Waiting for a block", "Protected once it is in a block.")
        } else {
            VaultMoveWords("Waiting for a block", "Back in your wallet once it is in a block.")
        }
    }
    val block = "block ${BlockConfirmation.height(height)}"
    val time = receiptPhrase(transaction.confirmedAtMillis ?: transaction.dateEpochMillis, nowMillis, dates)
    return when (move) {
        is VaultMove.Into -> {
            val outHeight = other?.confirmedHeight
            when {
                other == null -> VaultMoveWords("In the vault", "Locked in $block, $time.")
                outHeight != null -> VaultMoveWords("In the vault", "From $block to block ${BlockConfirmation.height(outHeight)}.")
                else -> VaultMoveWords("In the vault", "Locked in $block. Moving back out now.")
            }
        }
        is VaultMove.OutOf -> VaultMoveWords("Back in your wallet", "Opened in $block, $time.")
    }
}

/**
 * A row's time as it reads inside a sentence: "7 min ago", "just now",
 * "yesterday 10:42 PM" (iOS `TransactionDetailView.phrase`).
 */
internal fun receiptPhrase(epochMillis: Long, nowMillis: Long = System.currentTimeMillis(), dates: DateDisplay = DateDisplay()): String {
    val time = formatRelativeTimestamp(epochMillis, nowMillis, dates)
    if (time == "Now") return "just now"
    if (time.startsWith("Yesterday")) return "y" + time.drop(1)
    return time
}

/**
 * A move to or from the wallet's vault has a receipt of its own (iOS
 * `TransactionDetailView.vaultReceipt`, DESIGN.md, Vault moves): the vault's
 * padlock in place of the block card, shut for a move in and open for a move
 * out; the vault named where an address would be; the trip's other half a tap
 * away; and on the way out, what went in, what the vault's spend cost and
 * what came back.
 *
 * @param other the trip's other half, when the wallet has it.
 * @param onOpenOther shows [other]'s receipt in this sheet, in place.
 * @param nowMillis a fixed clock, for previews and screenshots.
 */
@Composable
internal fun VaultMoveReceiptContent(
    transaction: WalletTransaction,
    move: VaultMove,
    other: WalletTransaction?,
    amount: AmountDisplayText,
    formatSats: (Long) -> String,
    onCopy: (value: String, label: String) -> Unit,
    onOpenOther: () -> Unit,
    onOpenExplorer: (() -> Unit)?,
    modifier: Modifier = Modifier,
    holdsSecondaryLine: Boolean = false,
    espressoCheck: (@Composable () -> Unit)? = null,
    nowMillis: Long? = null,
    dates: DateDisplay = DateDisplay(),
) {
    val words = vaultMoveWords(move, transaction, other, nowMillis ?: System.currentTimeMillis(), dates)
    val reduceMotion = rememberReducedMotion()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = CashuTheme.spacing.comfortable)
            .padding(bottom = CashuTheme.spacing.comfortable),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(CashuTheme.spacing.section),
    ) {
        Box(Modifier.padding(top = CashuTheme.spacing.comfortable)) {
            ReceiptHeroAmount(display = amount, holdsSecondaryLine = holdsSecondaryLine)
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp)
                .testTag(VAULT_MOVE_STATUS_TAG)
                // One element, spoken again when the move lands.
                .clearAndSetSemantics {
                    contentDescription = "${words.title}. ${words.detail}"
                    liveRegion = LiveRegionMode.Polite
                },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(CashuTheme.spacing.section),
        ) {
            val isSettled = transaction.status == TransactionStatus.Completed
            val animateEntrance = remember(transaction.id) { !isSettled }
            VaultReceiptGrid(
                open = !move.isInto,
                settled = isSettled,
                // Settled historical receipts open at rest without replaying the 1.2s celebration.
                animateEntrance = animateEntrance,
            )
            // As the block card's words: a quiet fade when the move lands.
            Crossfade(
                targetState = words,
                animationSpec = if (reduceMotion) CashuMotion.reducedFade() else CashuMotion.crossFade(),
                label = "vault-move-words",
            ) { shown ->
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = shown.title,
                        // iOS title3 semibold, as the block card's title.
                        style = MaterialTheme.typography.titleLarge
                            .atSize(20.sp, leading = LeadingLabel)
                            .copy(fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = shown.detail,
                        style = MaterialTheme.typography.bodyMedium.copy(textAlign = TextAlign.Center).withMonoDigits(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            val copyRow: @Composable (label: String, value: String) -> Unit = { label, value ->
                InspectorRow(
                    style = InspectorRowStyle.History,
                    label = label,
                    value = TransactionDisplay.middleTruncated(value),
                    valueMonospaced = true,
                    onClick = { onCopy(value, label) },
                    trailingIcon = Icons.Outlined.ContentCopy,
                )
            }
            val plainRow: @Composable (label: String, value: String) -> Unit = { label, value ->
                InspectorRow(style = InspectorRowStyle.History, label = label, value = value)
            }
            val satsRow: @Composable (label: String, sats: Long) -> Unit = { label, sats ->
                InspectorRow(
                    style = InspectorRowStyle.History,
                    label = label,
                    value = formatSats(sats),
                    valueMonospaced = true,
                    keepsValueWhole = true,
                )
            }
            // The trip's other half: its amount and when. The whole row
            // presses, with no glyph, and shows that receipt in this sheet.
            val otherRow: @Composable (label: String, half: WalletTransaction) -> Unit = { label, half ->
                InspectorRow(
                    style = InspectorRowStyle.History,
                    label = label,
                    value = "${formatSats(half.amount)}, ${receiptPhrase(half.dateEpochMillis, nowMillis ?: System.currentTimeMillis(), dates)}",
                    onClick = onOpenOther,
                )
            }
            val trip = move.trip
            if (move.isInto) {
                plainRow("To", VaultSendRule.RECIPIENT)
                plainRow("Strength", "Level ${trip.level.bits}")
                if (transaction.fee > 0) satsRow("Network fee", transaction.fee)
                other?.let { otherRow("Moved back out", it) }
                transaction.address?.let { copyRow("Vault address", it) }
                copyRow("Transaction ID", transaction.id)
            } else {
                if (other != null) otherRow("Moved in", other) else satsRow("The vault held", trip.held)
                // The vault's spend paid its own fee: what it held, less what came back.
                if (trip.held > transaction.amount) satsRow("Network fee", trip.held - transaction.amount)
                InspectorRow(
                    style = InspectorRowStyle.History,
                    label = "Back in your wallet",
                    value = formatSats(transaction.amount),
                    valueMonospaced = true,
                    keepsValueWhole = true,
                    valueFontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Opening the vault takes a payment about seven times the size of an ordinary one, so moving back costs more.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = CashuTheme.spacing.comfortable)
                        .padding(bottom = CashuTheme.spacing.comfortable),
                )
                plainRow("From", VaultSendRule.RECIPIENT)
                transaction.address?.let { copyRow("Your address", it) }
                copyRow("Transaction ID", transaction.id)
            }
            if (onOpenExplorer != null) {
                ExplorerLinkRow(
                    label = "View transaction in block explorer",
                    onClick = onOpenExplorer,
                    style = InspectorRowStyle.History,
                )
            }
        }
        // Espresso's check on the vault, once its bitcoin is moving back out.
        espressoCheck?.invoke()
    }
}
