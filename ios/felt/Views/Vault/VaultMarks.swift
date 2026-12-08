import SwiftUI

/// The empty vault's mark at row size: the glass block with nothing in it,
/// unlocked. A grid would be speckle at this size. On the vault row while the
/// vault is empty, and on a move out of the vault.
struct EmptyVaultMark: View {
    var size: CGFloat = LedgerRowMetrics.iconSize

    var body: some View {
        ZStack {
            BlockFace(kind: .waiting(fill: 0), size: size)
            Image(systemName: "lock.open.fill")
                .resizable()
                .scaledToFit()
                .foregroundStyle(.secondary)
                .frame(width: size * 10 / 36)
        }
        .frame(width: size, height: size)
        .accessibilityHidden(true)
    }
}

/// A vault move's mark in an activity row, in place of the direction arrow:
/// the vault's own locked block for bitcoin moved in, the empty vault for
/// bitcoin moved back out. The vault row above the list wears the same
/// marks, so a move reads as the vault's before its title is read.
struct VaultMoveIcon: View {
    let move: VaultMove

    var body: some View {
        Group {
            if move.isInto {
                BlockFace(kind: .vault, size: LedgerRowMetrics.iconSize)
            } else {
                EmptyVaultMark()
            }
        }
        .frame(width: LedgerRowMetrics.iconSize, height: LedgerRowMetrics.iconSize)
        .accessibilityHidden(true)
    }
}
