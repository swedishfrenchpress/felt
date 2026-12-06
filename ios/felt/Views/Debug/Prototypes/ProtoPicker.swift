import SwiftUI

#if DEBUG
/// The prototype picker: harness chrome for flipping between variants, never
/// part of the design being judged. Its look is fixed by the prototype
/// skill's PICKER.md (a dark pill, 13 pt system type, a highlight that slides
/// in 250 ms) and is not styled with the app's tokens. The variant itself
/// swaps at once; only the highlight moves.
struct ProtoPicker: View {
    let names: [String]
    @Binding var selection: Int

    @State private var highlighted: Int
    @Namespace private var pill
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    init(names: [String], selection: Binding<Int>) {
        self.names = names
        _selection = selection
        _highlighted = State(initialValue: selection.wrappedValue)
    }

    var body: some View {
        HStack(spacing: 2) {
            ForEach(names.indices, id: \.self) { index in
                Button {
                    var instant = Transaction()
                    instant.disablesAnimations = true
                    withTransaction(instant) { selection = index }
                    withAnimation(reduceMotion ? nil : .timingCurve(0.23, 1, 0.32, 1, duration: 0.25)) {
                        highlighted = index
                    }
                } label: {
                    Text(names[index])
                        .font(.footnote)
                        .foregroundStyle(Color.white.opacity(index == highlighted ? 1 : 0.55))
                        .padding(.horizontal, 12)
                        .frame(height: 28)
                        .background {
                            if index == highlighted {
                                Capsule()
                                    .fill(Color.white.opacity(0.12))
                                    .matchedGeometryEffect(id: "highlight", in: pill)
                            }
                        }
                        .contentShape(Capsule())
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(index == selection ? .isSelected : [])
            }
        }
        .padding(4)
        .background(Color(red: 10 / 255, green: 10 / 255, blue: 10 / 255).opacity(0.82), in: Capsule())
        .overlay(Capsule().strokeBorder(Color.white.opacity(0.08), lineWidth: 1))
        .shadow(color: .black.opacity(0.24), radius: 12, y: 8)
        .accessibilityElement(children: .contain)
        .accessibilityLabel("Prototype variants")
    }
}
#endif
