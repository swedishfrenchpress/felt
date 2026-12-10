package com.swedishfrenchpress.felt.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import com.swedishfrenchpress.felt.Core.Vault.VaultMove
import com.swedishfrenchpress.felt.Models.Chain.BlockConfirmation
import com.swedishfrenchpress.felt.ui.blocks.BlockFace

/**
 * A vault move's mark in an activity row, in place of the direction arrow
 * (iOS `VaultMoveIcon`): the vault's own locked block for bitcoin moved in,
 * the empty vault for bitcoin moved back out. The vault row above the list
 * wears the same marks, so a move reads as the vault's before its title is
 * read.
 */
@Composable
internal fun VaultMoveIcon(move: VaultMove, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.size(DirectionIconCircle).clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        if (move.isInto) {
            BlockFace(BlockConfirmation.Kind.Vault, DirectionIconCircle)
        } else {
            EmptyVaultMark()
        }
    }
}

/**
 * The empty vault's mark at row size (iOS `EmptyVaultMark`): the glass block
 * with nothing in it, unlocked. A grid would be speckle at this size.
 */
@Composable
internal fun EmptyVaultMark(size: Dp = DirectionIconCircle) {
    Box(contentAlignment = Alignment.Center) {
        BlockFace(BlockConfirmation.Kind.Waiting(0.0), size)
        Icon(
            imageVector = Icons.Filled.LockOpen,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            // Material's padlock fills 16 of its 24: 10 wide in a 36 block, as iOS draws `lock.open.fill`.
            modifier = Modifier.size(size * 15f / 36f),
        )
    }
}
