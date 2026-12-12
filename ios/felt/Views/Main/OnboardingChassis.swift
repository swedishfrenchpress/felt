import SwiftUI

// MARK: - Chassis Model

/// One action slot in the onboarding chassis.
///
/// Primary and secondary slots render as full-width capsules (`.capsuleButton()`),
/// the tertiary slot as a text link (`.textLinkButton()`) — the chassis reuses
/// the existing button vocabulary and introduces no new styles.
struct OnboardingChassisAction {
    var label: String
    var isLoading = false
    var isDisabled = false
    var accessibilityIdentifier: String?
    var holdController: SealHoldController? = nil
    var action: () -> Void
}

/// Per-step content for the bottom action chassis.
///
/// Actions only: every step — welcome included — titles itself at the top of
/// its stage with `OnboardingStepHeader`, so the chassis holds nothing but the
/// buttons and they hug the bottom edge.
struct OnboardingChassisModel {
    var primary: OnboardingChassisAction?
    var secondary: OnboardingChassisAction?
    var tertiary: OnboardingChassisAction?
    /// Staged-exit support (iCloud success): the chassis chrome recedes while
    /// the stage's balance hero holds through the handoff crossfade.
    var contentOpacity: Double = 1
}

// MARK: - Chassis View

/// The bottom action chassis shared by every onboarding step.
///
/// Pinned via `.safeAreaInset(edge: .bottom)` on the onboarding root, it holds
/// the step's actions (plus an optional accessory like the seed-acknowledge
/// row) anchored to the bottom edge; every step's title lives at the top of its
/// stage in `OnboardingStepHeader`. The container itself never animates on step
/// change; its content swaps in place (label cross-fades).
struct OnboardingChassisView<Accessory: View>: View {
    let model: OnboardingChassisModel
    @ViewBuilder var accessory: Accessory

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            accessory
                .padding(.top, 12)
                .padding(.horizontal, 28)
                .transition(.opacity)

            VStack(spacing: 12) {
                capsuleSlot(model.primary, prominent: true)
                capsuleSlot(model.secondary, prominent: false)
                textLinkSlot(model.tertiary)
            }
            .padding(.top, 16)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .opacity(model.contentOpacity)
        .animation(.timingCurve(0.23, 1, 0.32, 1, duration: 0.18), value: model.contentOpacity)
        .padding(.top, 8)
        .padding(.bottom, 12)
    }

    // MARK: Slots

    @ViewBuilder
    private func capsuleSlot(_ action: OnboardingChassisAction?, prominent: Bool) -> some View {
        if let action {
            let content = CapsuleContent(action)
            let isHoldActive = action.holdController.map { !$0.isSealed } ?? false
            let isHeldFromButton = action.holdController?.activeSource == .button

            Button(action: {
                if let hc = action.holdController, !hc.isSealed {
                    // VoiceOver / Switch Control double-tap seals directly.
                    hc.completeImmediately()
                } else {
                    action.action()
                }
            }) {
                ZStack {
                    Text(verbatim: " ")
                        .font(.body.weight(.semibold))
                        .opacity(0)
                        .accessibilityHidden(true)

                    Group {
                        switch content {
                        case .loading:
                            ProgressView()
                                .tint(prominent ? (colorScheme == .dark ? .black : .white) : .primary)
                        case .label(let text):
                            Text(text)
                        }
                    }
                    .id(content)
                    .transition(contentMorph(radius: 2))
                }
            }
            .capsuleButton(prominent: prominent)
            .scaleEffect(!reduceMotion && isHeldFromButton ? 0.97 : 1)
            .opacity(isHeldFromButton ? 0.85 : 1)
            .animation(
                reduceMotion ? nil : FeltMotion.press(isPressed: isHeldFromButton),
                value: isHeldFromButton
            )
            .overlay {
                if isHoldActive, let holdController = action.holdController {
                    InstantTouchSurface(
                        onDown: { _ in holdController.beginHold(source: .button) },
                        onUp: { holdController.endHold() }
                    )
                }
            }
            .disabled(action.isDisabled)
            .accessibilityLabel(action.label)
            .accessibilityHint(isHoldActive ? "Press and hold to seal your wallet, or double-tap with VoiceOver." : "")
            .animation(.timingCurve(0.23, 1, 0.32, 1, duration: 0.18), value: action.isDisabled)
            .animation(.timingCurve(0.23, 1, 0.32, 1, duration: 0.20), value: content)
            .accessibilityIdentifier(action.accessibilityIdentifier ?? "")
            .padding(.horizontal, 24)
            .modifier(ReduceMotionFadeIn(enabled: reduceMotion))
            .transition(slotMorph)
        }
    }

    @ViewBuilder
    private func textLinkSlot(_ action: OnboardingChassisAction?) -> some View {
        if let action {
            HStack {
                Spacer(minLength: 0)
                Button(action: action.action) {
                    Text(action.label)
                        .id(action.label)
                        .transition(contentMorph(radius: 1.5))
                }
                .ctaStackTextLinkButton()
                .disabled(action.isDisabled)
                // Same reason as the capsule slot above.
                .accessibilityLabel(action.label)
                .animation(.easeInOut(duration: 0.26), value: action.label)
                .accessibilityIdentifier(action.accessibilityIdentifier ?? "")
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 24)
            .modifier(ReduceMotionFadeIn(enabled: reduceMotion))
            .transition(slotMorph)
        }
    }

    // MARK: Morphs

    /// Blur-masked cross-fade for a button's *content*.
    ///
    /// The blur rides **both** halves, which is the entire technique: without
    /// it the eye resolves the outgoing and incoming labels as two distinct
    /// objects overlapping, and the swap reads as a replacement. Blurred, they
    /// blend and it reads as one object transforming. Radii stay small — this
    /// is a mask, not a flourish. `.contentTransition(.opacity)` can't carry a
    /// blur, which is why the content is identity-keyed and given a real
    /// transition instead.
    ///
    /// The exit is shorter than the entrance and carries no scale (DESIGN.md §6
    /// "exits subtler than entrances"); it keeps its blur because a mask on one
    /// half only does nothing.
    private func contentMorph(radius: CGFloat) -> AnyTransition {
        guard !reduceMotion else { return .opacity }
        return .asymmetric(
            insertion: AnyTransition.materializeBlur(radius: radius)
                .combined(with: .opacity)
                .animation(.timingCurve(0.23, 1, 0.32, 1, duration: 0.20)),
            removal: AnyTransition.materializeBlur(radius: radius)
                .combined(with: .opacity)
                .animation(.timingCurve(0.23, 1, 0.32, 1, duration: 0.16))
        )
    }

    /// Occupancy change for a whole slot — a button arriving or leaving as the
    /// step's action set changes.
    ///
    /// These are filled surfaces, so the entrance *materializes* (blur and
    /// scale together) rather than plainly fading: the surface should read as a
    /// real object arriving. The removal is opacity alone, per the same
    /// "exits subtler" carve-out.
    ///
    /// Deliberately carries no `.animation(...)`: `advance(to:)` / `retreat(to:)`
    /// in `OnboardingView` already mutate `currentStep` inside
    /// `withAnimation(.easeInOut(duration: 0.28))`, and `chassisModel` is derived
    /// from it — inheriting that transaction is what makes the stack's height
    /// reflow and the button's materialize move as one thing rather than two.
    private var slotMorph: AnyTransition {
        guard !reduceMotion else {
            return .opacity.animation(FeltMotion.reducedFade)
        }
        return .asymmetric(
            insertion: AnyTransition.scale(scale: 0.96)
                .combined(with: .materializeBlur(radius: 4))
                .combined(with: .opacity)
                .animation(.timingCurve(0.23, 1, 0.32, 1, duration: 0.20)),
            removal: AnyTransition.opacity
                .animation(.timingCurve(0.23, 1, 0.32, 1, duration: 0.14))
        )
    }
}

/// Keeps opacity-only fade-in under Reduce Motion when layout-movement
/// transactions are intentionally dropped so sibling buttons never slide.
private struct ReduceMotionFadeIn: ViewModifier {
    let enabled: Bool
    @State private var visible = false

    func body(content: Content) -> some View {
        content
            .opacity(!enabled || visible ? 1 : 0)
            .onAppear {
                guard enabled, !visible else { return }
                withAnimation(FeltMotion.reducedFade) {
                    visible = true
                }
            }
    }
}

/// The capsule slot's animated content as a single value, so label→label and
/// label→spinner are the same transition rather than two mechanisms.
private enum CapsuleContent: Equatable, Hashable {
    case loading
    case label(String)

    init(_ action: OnboardingChassisAction) {
        self = action.isLoading ? .loading : .label(action.label)
    }
}

// MARK: - Step chrome

/// Shared step-layout metrics. Onboarding draws no navigation bar, so these
/// reproduce the system's large-title geometry by hand: a 44 pt bar band that
/// holds the back button where a step has one, with the title on the line
/// below it. Every step resolves to the same `titleTopInset`, so the title
/// stays put across the stage swap instead of jumping per screen.
enum OnboardingMetrics {
    /// Page gutter — `spacing.page` in the design system.
    static let gutter: CGFloat = 28
    /// Margin above the bar band.
    static let barTopInset: CGFloat = 8
    /// Bar band height — a standard 44 pt navigation bar / hit target.
    static let barHeight: CGFloat = 44
    /// Band-to-title gap.
    static let titleGap: CGFloat = 8
    /// Where the title starts on a stage that draws no back button, so it
    /// lands on the same line as the stages that do.
    static let titleTopInset: CGFloat = barTopInset + barHeight + titleGap
}

/// Centred step title + supporting copy in felt's standard 28pt semibold
/// `.title` role (no Cashu Me heavy largeTitle, no trailing full stops).
struct OnboardingStepHeader: View {
    var title: String
    var subhead: String?
    var alignment: HorizontalAlignment = .center

    var body: some View {
        VStack(alignment: alignment, spacing: 8) {
            Text(title)
                .feltText(.title)
                .foregroundStyle(.primary)
                .multilineTextAlignment(alignment == .center ? .center : .leading)
                .fixedSize(horizontal: false, vertical: true)

            if let subhead {
                Text(subhead)
                    .font(.callout)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(alignment == .center ? .center : .leading)
                    .frame(maxWidth: alignment == .center ? 320 : .infinity, alignment: alignment == .center ? .center : .leading)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .frame(maxWidth: .infinity, alignment: alignment == .center ? .center : .leading)
        .padding(.horizontal, OnboardingMetrics.gutter)
    }
}

/// Circular back button, onboarding's nav chrome: a `.quaternary` circle. Press feedback rides the shared PressableButtonStyle.
struct OnboardingBackButton: View {
    let action: () -> Void

    var body: some View {
        OnboardingBarButton(
            systemImage: "chevron.backward",
            accessibilityLabel: "Back",
            accessibilityIdentifier: "onboarding-back",
            action: action
        )
    }
}

/// The bar-band affordance the back button is made of: one 44 pt filled circle
/// in the leading slot.
private struct OnboardingBarButton: View {
    let systemImage: String
    let accessibilityLabel: String
    let accessibilityIdentifier: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: systemImage)
                .font(.body.weight(.semibold))
                .foregroundStyle(.primary)
                .frame(width: 44, height: 44)
                .quietSurface(in: Circle())
                .contentShape(Circle())
        }
        .buttonStyle(PressableButtonStyle())
        .accessibilityLabel(accessibilityLabel)
        .accessibilityIdentifier(accessibilityIdentifier)
    }
}
