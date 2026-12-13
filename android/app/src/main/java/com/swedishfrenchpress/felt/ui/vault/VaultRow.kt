package com.swedishfrenchpress.felt.ui.vault

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import com.swedishfrenchpress.felt.Models.Chain.BlockConfirmation
import com.swedishfrenchpress.felt.ui.components.EmptyVaultMark
import com.swedishfrenchpress.felt.ui.components.LedgerRowIcon
import com.swedishfrenchpress.felt.ui.components.LedgerRowIconGlyph
import com.swedishfrenchpress.felt.ui.components.LedgerRowIconTone
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.AmountFormatter
import com.swedishfrenchpress.felt.Core.Vault.VaultSendRule
import com.swedishfrenchpress.felt.Core.Vault.VaultStatus
import com.swedishfrenchpress.felt.ui.components.AmountText
import com.swedishfrenchpress.felt.ui.components.DirectionIconCircle
import com.swedishfrenchpress.felt.ui.components.LEDGER_ROW_STACK_FONT_SCALE
import com.swedishfrenchpress.felt.ui.components.LedgerRowLayout
import com.swedishfrenchpress.felt.ui.theme.FeltTheme
import androidx.compose.ui.platform.LocalDensity

/**
 * The vault on the Wallet tab: one row, in the shape of an activity row.
 *
 * @param status null when the vault holds nothing.
 * @param amount what the vault holds, written out; drawn while it holds bitcoin.
 * @param amountHidden private mode: the amount becomes fixed asterisks, as it
 *   does in the activity rows under this one.
 */
@Composable
fun VaultRow(
    status: VaultStatus?,
    amount: String?,
    amountHidden: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val line = vaultStatusLine(status)
    val showsAmount = amount != null && status != null && status.stage != VaultStatus.Stage.MovedOut
    val amountText = if (amountHidden) AmountFormatter.HiddenDigits else amount.orEmpty()
    val spoken = listOfNotNull(
        VaultSendRule.RECIPIENT,
        line,
        (if (amountHidden) AmountFormatter.HiddenAmountLabel else amount).takeIf { showsAmount },
    )
    LedgerRowLayout(
        modifier = modifier
            .fillMaxWidth()
            .semantics { contentDescription = spoken.joinToString(", ") }
            .clickable(role = Role.Button, onClickLabel = "Open the vault", onClick = onClick)
            // An activity row's own padding, so the two kinds of row line up.
            .padding(horizontal = FeltTheme.spacing.loose, vertical = FeltTheme.spacing.comfortable),
        icon = {
            // The unified row icon: quiet empty mark when empty, subtle rising
            // fill while bitcoin moves in or out, and solid inverted ink only
            // while bitcoin is actively protected in the vault.
            Box(
                modifier = Modifier.size(DirectionIconCircle).clearAndSetSemantics {},
                contentAlignment = Alignment.Center,
            ) {
                VaultRowMark(status)
            }
        },
        title = {
            val stacked = LocalDensity.current.fontScale >= LEDGER_ROW_STACK_FONT_SCALE
            Text(
                text = VaultSendRule.RECIPIENT,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = if (stacked) 2 else 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        subtitle = {
            // The vault's state in a word or two, where a payment's time would sit.
            Text(
                text = line,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
            )
        },
        amount = {
            if (showsAmount) {
                // The row's own description already says the amount, or that it is hidden.
                Box(Modifier.clearAndSetSemantics {}) {
                    AmountText(
                        text = amountText,
                        style = FeltTheme.type.amountRow,
                        color = MaterialTheme.colorScheme.onSurface,
                        animated = true,
                        maxLines = 1,
                    )
                }
            }
        },
        secondaryAmount = {},
    )
}

private val VaultMarkSize = 36.dp

/** The unified row icon for the live vault's current stage. */
@Composable
private fun VaultRowMark(status: VaultStatus?) {
    val now = System.currentTimeMillis()
    when (status?.stage) {
        VaultStatus.Stage.MovingIn -> LedgerRowIcon(
            glyph = LedgerRowIconGlyph.Locked,
            tone = LedgerRowIconTone.Filling(vaultRowFill(status, now)),
            size = VaultMarkSize,
        )
        VaultStatus.Stage.MovingOut, VaultStatus.Stage.Sending -> LedgerRowIcon(
            glyph = LedgerRowIconGlyph.Unlocked,
            tone = LedgerRowIconTone.Filling(vaultRowFill(status, now)),
            size = VaultMarkSize,
        )
        VaultStatus.Stage.Protected, is VaultStatus.Stage.Opening -> LedgerRowIcon(
            glyph = LedgerRowIconGlyph.Locked,
            tone = LedgerRowIconTone.LiveProtected,
            size = VaultMarkSize,
        )
        null, VaultStatus.Stage.MovedOut -> EmptyVaultMark(VaultMarkSize)
    }
}

/** How far the waiting payment's time has run, as its block on the vault screen shows it. */
internal fun vaultRowFill(status: VaultStatus, nowMillis: Long): Double {
    val payment = status.payment ?: return 0.4
    return BlockConfirmation.fill(payment.sentAtMillis, payment.usualWaitMillis, nowMillis)
}

/** The vault's state in a word or two. */
internal fun vaultStatusLine(status: VaultStatus?): String = when (status?.stage) {
    null, VaultStatus.Stage.MovedOut -> "Empty"
    VaultStatus.Stage.MovingIn -> "Moving in"
    VaultStatus.Stage.Protected -> "Protected"
    is VaultStatus.Stage.Opening, VaultStatus.Stage.Sending -> "Opening"
    VaultStatus.Stage.MovingOut -> "Moving out"
}
