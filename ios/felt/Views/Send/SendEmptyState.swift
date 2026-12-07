import SwiftUI

/// The Send tab when there is nothing to spend: an empty bud with the Send
/// arrow on its face, a title and one line. It stands where the keypad
/// would, under the amount, and "Enter an amount" brings the keypad back. The
/// user picked it (Still) from three readings of the block prototyped side by
/// side in `dev/prototypes/send-empty-state`.
struct SendEmptyState: View {
    var body: some View {
        // The same sizes and type as the empty vault and `NativeEmptyState`
        // at full screen, so the empty screens read as one family.
        VStack(spacing: 12) {
            // The whole 140 pt frame: a tulip is narrower than a block.
            SendArrowBlock()
                .frame(width: 140, height: 140)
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

/// An empty bud with the Send arrow on its face (the Tulip look): the waiting
/// payment's bud from the block card, in `secondarySystemFill` with its 1 pt
/// edge, its stem and leaf in grey, and the arrow at 55% ink where the vault's
/// bud carries its padlock. No colour rises in it: there is nothing in it.
/// Nothing moves, on arrival or after; the Send tab opens as often as Home,
/// which has no entrance either.
private struct SendArrowBlock: View {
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
