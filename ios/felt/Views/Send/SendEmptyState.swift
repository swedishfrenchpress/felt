import SwiftUI

/// The Send tab when there is nothing to spend: an empty glass block with the
/// Send arrow on its face (an empty bud, in the Tulip theme), a title and one
/// line. It stands where the keypad
/// would, under the amount, and "Enter an amount" brings the keypad back. The
/// user picked it (Still) from three readings of the block prototyped side by
/// side in `dev/prototypes/send-empty-state`.
struct SendEmptyState: View {
    @Environment(\.feltTheme) private var theme

    var body: some View {
        // The same sizes and type as the empty vault and `NativeEmptyState`
        // at full screen, so the empty screens read as one family.
        VStack(spacing: 12) {
            switch theme {
            case .blocks:
                SendArrowBlock()
                    .frame(width: 116, height: 116)
                    .frame(width: 140, height: 140)
            case .tulip:
                // The whole 140 pt frame: a tulip is narrower than a block.
                SendArrowBud()
                    .frame(width: 140, height: 140)
            }
            VStack(spacing: 4) {
                Text("No Bitcoin to Send")
                    .font(.title2.weight(.semibold))
                    .multilineTextAlignment(.center)
                    .accessibilityAddTraits(.isHeader)
                Text("Bitcoin you receive will be ready to send from here.")
                    .font(.body)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .padding(.horizontal, 32)
        .frame(maxWidth: .infinity)
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("send-empty-state")
    }
}

/// The block, drawn as the Scan block on Send to is (`ScanBlockButton`): the
/// block card's glass (`secondarySystemFill` frame with corners at 22% and a
/// 1 pt edge at 8% ink, a face inset 12.5%), with the Send arrow in the padlock
/// grid's cells on its face, the arrow at 55% ink and the rest at 10%. It holds
/// no liquid: there is nothing in it. Nothing moves, on arrival or after; the
/// Send tab opens as often as Home, which has no entrance either.
private struct SendArrowBlock: View {
    static let rows = [
        "....#....",
        "...###...",
        "..#.#.#..",
        ".#..#..#.",
        "....#....",
        "....#....",
        "....#....",
        "....#....",
        "....#....",
    ]

    var body: some View {
        GeometryReader { proxy in
            let side = min(proxy.size.width, proxy.size.height)
            let corner = side * 0.22
            ZStack {
                RoundedRectangle(cornerRadius: corner, style: .continuous)
                    .fill(Color(.secondarySystemFill))
                    .overlay {
                        RoundedRectangle(cornerRadius: corner, style: .continuous)
                            .strokeBorder(Color.primary.opacity(0.08), lineWidth: 1)
                    }
                Canvas { canvas, size in
                    Self.draw(in: &canvas, face: min(size.width, size.height))
                }
                .background(Color(.secondarySystemFill))
                .clipShape(RoundedRectangle(cornerRadius: corner * 0.6, style: .continuous))
                .padding(side * 0.125)
            }
            .frame(width: side, height: side)
        }
        .accessibilityHidden(true)
    }

    private static func draw(in canvas: inout GraphicsContext, face: CGFloat) {
        let margin = face * 0.123
        let pitch = (face - 2 * margin) / CGFloat(rows.count)
        let cell = pitch * 0.66
        for (row, line) in rows.enumerated() {
            for (column, mark) in line.enumerated() {
                let rect = CGRect(
                    x: margin + CGFloat(column) * pitch + (pitch - cell) / 2,
                    y: margin + CGFloat(row) * pitch + (pitch - cell) / 2,
                    width: cell, height: cell
                )
                canvas.fill(
                    Path(roundedRect: rect, cornerRadius: cell * 0.28),
                    with: .color(.primary.opacity(mark == "#" ? 0.55 : 0.1))
                )
            }
        }
    }
}

/// The same in the Tulip theme: an empty bud with the Send arrow on its face: the waiting
/// payment's bud from the block card, in `secondarySystemFill` with its 1 pt
/// edge, its stem and leaf in grey, and the arrow at 55% ink where the vault's
/// bud carries its padlock. No colour rises in it: there is nothing in it.
/// Nothing moves, on arrival or after; the Send tab opens as often as Home,
/// which has no entrance either.
private struct SendArrowBud: View {
    var body: some View {
        GeometryReader { proxy in
            let side = min(proxy.size.width, proxy.size.height)
            let stroke = 2.6 * side / Tulip.box
            ZStack {
                Tulip.Stem(top: 44).stroke(Color(.systemGray3), style: StrokeStyle(lineWidth: stroke, lineCap: .round))
                Tulip.Leaf().fill(Color(.systemGray3))
                Tulip.Bud().fill(Color(.secondarySystemFill))
                Tulip.Bud().stroke(Color.primary.opacity(0.12), lineWidth: 1)
                Tulip.Arrow().stroke(
                    Color.primary.opacity(0.55),
                    style: StrokeStyle(lineWidth: 2.2 * side / Tulip.box, lineCap: .round, lineJoin: .round)
                )
            }
            .frame(width: side, height: side)
        }
        .accessibilityHidden(true)
    }
}

#Preview {
    SendEmptyState()
}
