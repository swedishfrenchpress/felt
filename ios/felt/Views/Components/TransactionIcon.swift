import SwiftUI

/// Unified 36pt leading icon for activity rows and the Wallet tab's vault row.
///
/// Every row shares one container silhouette: a flat rounded-square cell (28%
/// continuous corner radius, matching `SignetMark`, QR modules, and
/// `SealCellGrid`) in the Blocks theme, and a stemless tulip bud
/// (`Tulip.RowBud`) in the Tulip theme.
///
/// Historical activity rows always sit on the same quiet `secondarySystemFill`
/// surface with a muted `.secondary` glyph. Solid inverted ink (`Color.primary`
/// with a `systemBackground` glyph) is reserved strictly for the live
/// `Quantum vault` row while bitcoin is protected in it.
/// See DESIGN.md — History Rows.
struct LedgerRowIcon: View {
    enum Glyph: Equatable {
        case incoming
        case outgoing
        case locked
        case unlocked

        var symbolName: String {
            switch self {
            case .incoming: "arrow.down"
            case .outgoing: "arrow.up"
            case .locked: "lock"
            case .unlocked: "lock.open"
            }
        }

        /// Filled symbol used only on the solid inverted-ink live vault tile.
        var invertedSymbolName: String {
            switch self {
            case .locked: "lock.fill"
            case .unlocked: "lock.open.fill"
            case .incoming, .outgoing: symbolName
            }
        }

        var isLock: Bool {
            self == .locked || self == .unlocked
        }
    }

    enum Tone: Equatable {
        /// Quiet neutral fill for all historical activity rows and an empty vault.
        case quiet
        /// Live vault moving in or out: quiet surface with a subtle rising fill.
        case filling(Double)
        /// Solid inverted ink, reserved strictly for the live protected vault row.
        case liveProtected
    }

    let glyph: Glyph
    var tone: Tone = .quiet
    var size: CGFloat = LedgerRowMetrics.iconSize

    @Environment(\.feltTheme) private var theme

    var symbolName: String {
        tone == .liveProtected ? glyph.invertedSymbolName : glyph.symbolName
    }

    var body: some View {
        ZStack {
            containerBackground
            Image(systemName: symbolName)
                .font(.system(size: glyphSize, weight: .medium))
                .foregroundStyle(foreground)
                .offset(y: theme == .tulip ? size * 0.083 : 0)
        }
        .frame(width: size, height: size)
        .accessibilityHidden(true)
    }

    private var glyphSize: CGFloat {
        switch theme {
        case .blocks: size * (glyph.isLock ? 15 : 16) / 36
        case .tulip: size * (glyph.isLock ? 12.5 : 13) / 36
        }
    }

    private var foreground: AnyShapeStyle {
        switch tone {
        case .liveProtected: AnyShapeStyle(Color(.systemBackground))
        case .quiet, .filling: AnyShapeStyle(.secondary)
        }
    }

    private var containerShape: AnyShape {
        switch theme {
        case .blocks: AnyShape(RoundedRectangle(cornerRadius: size * 0.28, style: .continuous))
        case .tulip: AnyShape(Tulip.RowBud())
        }
    }

    @ViewBuilder
    private var containerBackground: some View {
        switch tone {
        case .quiet:
            containerShape.fill(Color(.secondarySystemFill))
        case .liveProtected:
            containerShape.fill(Color.primary)
        case .filling(let raw):
            let level = min(1, max(0, raw))
            ZStack(alignment: .bottom) {
                Color(.secondarySystemFill)
                Rectangle()
                    .fill(theme == .tulip ? Tulip.petal.opacity(0.32) : Color.primary.opacity(0.16))
                    .frame(height: size * level)
            }
            .clipShape(containerShape)
        }
    }
}

/// Leading icon for a transaction row.
///
/// A single minimal directional arrow on felt's unified row container:
/// `arrow.up` for outgoing, `arrow.down` for incoming, always muted. Direction
/// is the arrow's orientation, never colour; the containing row announces status.
/// See DESIGN.md — History Rows.
struct TransactionIcon: View {
    let direction: WalletTransaction.TransactionType

    var symbolName: String {
        direction == .incoming ? "arrow.down" : "arrow.up"
    }

    var body: some View {
        LedgerRowIcon(glyph: direction == .incoming ? .incoming : .outgoing)
    }
}

#Preview {
    HStack(spacing: 32) {
        VStack(alignment: .leading, spacing: 16) {
            Label { Text("Vault empty") } icon: { LedgerRowIcon(glyph: .unlocked) }
            Label { Text("Vault protected") } icon: { LedgerRowIcon(glyph: .locked, tone: .liveProtected) }
            Label { Text("Vault moving") } icon: { LedgerRowIcon(glyph: .locked, tone: .filling(0.55)) }
            Label { Text("Moved in") } icon: { LedgerRowIcon(glyph: .locked) }
            Label { Text("Received") } icon: { TransactionIcon(direction: .incoming) }
            Label { Text("Sent") } icon: { TransactionIcon(direction: .outgoing) }
        }
        .environment(\.feltTheme, .blocks)

        VStack(alignment: .leading, spacing: 16) {
            Label { Text("Vault empty") } icon: { LedgerRowIcon(glyph: .unlocked) }
            Label { Text("Vault protected") } icon: { LedgerRowIcon(glyph: .locked, tone: .liveProtected) }
            Label { Text("Vault moving") } icon: { LedgerRowIcon(glyph: .locked, tone: .filling(0.55)) }
            Label { Text("Moved in") } icon: { LedgerRowIcon(glyph: .locked) }
            Label { Text("Received") } icon: { TransactionIcon(direction: .incoming) }
            Label { Text("Sent") } icon: { TransactionIcon(direction: .outgoing) }
        }
        .environment(\.feltTheme, .tulip)
    }
    .padding()
}
