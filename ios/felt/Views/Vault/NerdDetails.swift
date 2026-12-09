import SwiftUI

/// The vault screen's longer explainers, behind one switch: the website's
/// Nerd mode on the iPhone. Off, the screen keeps only what is needed to use
/// the vault; on, the sections come back under the switch. One setting for
/// both vaults, kept across launches.
struct NerdDetails<Content: View>: View {
    @AppStorage("vault.nerdMode") private var savedOn = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @ViewBuilder let content: Content

    /// The switch as this screen shows it, once it has been turned here. A
    /// change to the stored setting reaches the view outside any animation,
    /// so the sections animate from this instead.
    @State private var turnedOn: Bool?
    /// Turned off, the sections keep their room until their fade is done. A
    /// screen with a soft bottom bar shows its soft edge only while content
    /// runs under the bar; giving the room back at once dropped that edge
    /// while the words were still fading, and they read sharp through it.
    @State private var holdsRoom = false
    /// The latest fade out, so one cut short by opening again never takes
    /// the room from under a later one.
    @State private var fadeID = 0
    /// Counts the times it is turned on. Opening animates the sections alone:
    /// the scroll view around them takes its new size at once, so the bar's
    /// soft edge is there from the first frame the words reach under it.
    @State private var opens = 0

    private var isOn: Bool { turnedOn ?? savedOn }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            NerdSwitch(isOn: Binding(get: { isOn }, set: turn))
                .frame(maxWidth: .infinity)
            if isOn || holdsRoom {
                content
                    // Out with a quick fade, in place; the room goes once it is done.
                    .opacity(isOn ? 1 : 0)
                    // In with a small rise.
                    .transition(.asymmetric(
                        insertion: reduceMotion ? .opacity : .opacity.combined(with: .offset(y: 8)),
                        removal: .identity
                    ))
            }
        }
        .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.disclosure, value: opens)
        // Turned on another screen: follow it here, without motion.
        .onChange(of: savedOn) { _, on in
            guard turnedOn != nil, turnedOn != on else { return }
            turnedOn = on
            holdsRoom = false
        }
    }

    private func turn(_ on: Bool) {
        if on {
            turnedOn = true
            opens += 1
        } else {
            fadeID += 1
            let id = fadeID
            holdsRoom = true
            withAnimation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.labelOut) {
                turnedOn = false
            } completion: {
                guard id == fadeID, turnedOn == false else { return }
                var still = Transaction()
                still.disablesAnimations = true
                withTransaction(still) { holdsRoom = false }
            }
        }
        savedOn = on
    }
}

/// A pill with the vault's nine cells, its words and a small square switch.
/// Turned on, the nine scramble and settle in the found colour.
struct NerdSwitch: View {
    @Binding var isOn: Bool
    @Environment(\.feltTheme) private var theme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var scrambles = 0

    /// Each cell starts its scramble a little apart from the others.
    private static let delays: [Double] = [0.02, 0.07, 0.0, 0.05, 0.03, 0.08, 0.01, 0.06, 0.04]

    var body: some View {
        Button {
            HapticFeedback.selection()
            isOn.toggle()
            if isOn, !reduceMotion { scrambles += 1 }
        } label: {
            HStack(spacing: 12) {
                nine
                Text("Details for nerds")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.primary)
                track
            }
            .padding(.leading, 16)
            .padding(.trailing, 10)
            .frame(minHeight: 46)
            .background(Color(.tertiarySystemFill), in: Capsule())
            .contentShape(Capsule())
        }
        .buttonStyle(PressableButtonStyle())
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Details for nerds")
        .accessibilityValue(isOn ? "On" : "Off")
        .accessibilityAddTraits(.isToggle)
        .accessibilityIdentifier("vault-nerd-switch")
    }

    private var nine: some View {
        Grid(horizontalSpacing: 2, verticalSpacing: 2) {
            ForEach(0..<3, id: \.self) { row in
                GridRow {
                    ForEach(0..<3, id: \.self) { column in
                        cell(Self.delays[row * 3 + column])
                    }
                }
            }
        }
        .accessibilityHidden(true)
    }

    private func cell(_ delay: Double) -> some View {
        theme.cell(in: CGRect(x: 0, y: 0, width: 5, height: 5))
            .fill(isOn ? theme.found : Color.primary.opacity(0.3))
            .frame(width: 5, height: 5)
            .keyframeAnimator(initialValue: 1.0, trigger: scrambles) { view, opacity in
                view.opacity(opacity)
            } keyframes: { _ in
                KeyframeTrack {
                    LinearKeyframe(1.0, duration: delay)
                    LinearKeyframe(0.15, duration: 0.01)
                    LinearKeyframe(1.0, duration: 0.05)
                    LinearKeyframe(0.2, duration: 0.05)
                    LinearKeyframe(0.9, duration: 0.05)
                    LinearKeyframe(0.3, duration: 0.05)
                    LinearKeyframe(1.0, duration: 0.07)
                }
            }
    }

    private var track: some View {
        RoundedRectangle(cornerRadius: 9, style: .continuous)
            .fill(isOn ? theme.found : Color.primary.opacity(0.14))
            .frame(width: 42, height: 26)
            .overlay(alignment: isOn ? .trailing : .leading) {
                RoundedRectangle(cornerRadius: 6, style: .continuous)
                    .fill(.white)
                    .shadow(color: .black.opacity(0.16), radius: 1.5, y: 1)
                    .frame(width: 20, height: 20)
                    .padding(3)
            }
            .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.flip, value: isOn)
            .accessibilityHidden(true)
    }
}
