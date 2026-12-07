package com.swedishfrenchpress.felt.ui.vault

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import com.swedishfrenchpress.felt.Models.Chain.BlockConfirmation
import com.swedishfrenchpress.felt.ui.blocks.BlockFace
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
import com.swedishfrenchpress.felt.ui.theme.CashuTheme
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
            .padding(horizontal = CashuTheme.spacing.loose, vertical = CashuTheme.spacing.comfortable),
        icon = {
            // The vault's own block, small, as its screen shows it: glass
            // filling while bitcoin moves in or out, the locked vault block
            // while it is protected, the empty vault's mark when empty. In
            // the activity icon's slot, so the two kinds of row line up.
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
                        style = CashuTheme.type.amountRow,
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

/** The vault's own block at the row's size. */
@Composable
private fun VaultRowMark(status: VaultStatus?) {
    when (status?.stage) {
        VaultStatus.Stage.MovingIn, VaultStatus.Stage.MovingOut, VaultStatus.Stage.Sending ->
            BlockFace(BlockConfirmation.Kind.Waiting(vaultRowFill(status, System.currentTimeMillis())), VaultMarkSize)
        VaultStatus.Stage.Protected, is VaultStatus.Stage.Opening ->
            BlockFace(BlockConfirmation.Kind.Vault, VaultMarkSize)
        null, VaultStatus.Stage.MovedOut -> Box(contentAlignment = Alignment.Center) {
            // Empty: the glass block with nothing in it, unlocked. A grid
            // would be speckle at this size.
            BlockFace(BlockConfirmation.Kind.Waiting(0.0), VaultMarkSize)
            Icon(
                imageVector = Icons.Filled.LockOpen,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                // Material's padlock fills 16 of its 24: 10 dp wide, as iOS draws `lock.open.fill`.
                modifier = Modifier.size(15.dp),
            )
        }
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
