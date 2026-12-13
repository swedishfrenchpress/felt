import SwiftUI

/// The empty vault's mark at row size: the quiet row container with an open
/// padlock. On the vault row while the vault is empty.
struct EmptyVaultMark: View {
    var size: CGFloat = LedgerRowMetrics.iconSize

    var body: some View {
        LedgerRowIcon(glyph: .unlocked, tone: .quiet, size: size)
    }
}

/// A vault move's mark in an activity row, in place of the direction arrow:
/// a closed padlock for bitcoin moved in, an open padlock for bitcoin moved
/// back out. Both stay on the same quiet row container as ordinary payments
/// so past moves never hijack the ledger's contrast; solid inverted ink stays
/// reserved for the live protected vault row.
struct VaultMoveIcon: View {
    let move: VaultMove

    var body: some View {
        LedgerRowIcon(
            glyph: move.isInto ? .locked : .unlocked,
            tone: .quiet
        )
    }
}
