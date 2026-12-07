package com.swedishfrenchpress.felt.ui.vault

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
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
import com.swedishfrenchpress.felt.ui.components.LedgerRowLayout
import com.swedishfrenchpress.felt.ui.theme.CashuTheme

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
            .padding(horizontal = CashuTheme.spacing.comfortable, vertical = 18.dp),
        icon = {
            // The lock in the circle an activity row's direction sits in.
            // The chrome padlock that stood here is retired (DESIGN.md §7,
            // The No-Chrome Rule).
            Box(
                modifier = Modifier
                    .size(DirectionIconCircle)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Outlined.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        },
        title = {
            Text(
                text = VaultSendRule.RECIPIENT,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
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
                        animated = false,
                        maxLines = 1,
                    )
                }
            }
        },
        secondaryAmount = {},
    )
}

/** The vault's state in a word or two. */
internal fun vaultStatusLine(status: VaultStatus?): String = when (status?.stage) {
    null, VaultStatus.Stage.MovedOut -> "Empty"
    VaultStatus.Stage.MovingIn -> "Moving in"
    VaultStatus.Stage.Protected -> "Protected"
    is VaultStatus.Stage.Opening, VaultStatus.Stage.Sending -> "Opening"
    VaultStatus.Stage.MovingOut -> "Moving out"
}
