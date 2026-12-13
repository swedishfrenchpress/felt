package com.swedishfrenchpress.felt.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import com.swedishfrenchpress.felt.Core.Vault.VaultMove

/**
 * A vault move's mark in an activity row, in place of the direction arrow
 * (iOS `VaultMoveIcon`): a closed padlock for bitcoin moved in, an open
 * padlock for bitcoin moved back out. Both stay on the same quiet row
 * container as ordinary payments so past moves never hijack the ledger's
 * contrast; solid inverted ink stays reserved for the live protected vault row.
 */
@Composable
internal fun VaultMoveIcon(move: VaultMove, modifier: Modifier = Modifier) {
    LedgerRowIcon(
        glyph = if (move.isInto) LedgerRowIconGlyph.Locked else LedgerRowIconGlyph.Unlocked,
        tone = LedgerRowIconTone.Quiet,
        modifier = modifier.clearAndSetSemantics {},
    )
}

/**
 * The empty vault's mark at row size (iOS `EmptyVaultMark`): the quiet row
 * container with an open padlock.
 */
@Composable
internal fun EmptyVaultMark(size: Dp = DirectionIconCircle) {
    LedgerRowIcon(
        glyph = LedgerRowIconGlyph.Unlocked,
        tone = LedgerRowIconTone.Quiet,
        size = size,
    )
}
