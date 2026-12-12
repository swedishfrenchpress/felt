import QuartzCore
import SwiftUI
import UIKit

/// Shown before a wallet's first mainnet move into the quantum vault:
/// states the experimental nature of PQSB vaults and requires a press-and-hold
/// before continuing to Send. No picture: the vault's open padlock grid is
/// already behind the sheet (matching `VaultShortfallSheet`).
struct VaultDisclaimerSheet: View {
    let onAccept: () -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var contentHeight: CGFloat = 0

    var body: some View {
        ScrollView {
            VStack(spacing: 24) {
                VStack(spacing: 8) {
                    Text("Experimental Vault")
                        .font(.title2.weight(.semibold))
                        .multilineTextAlignment(.center)
                        .accessibilityAddTraits(.isHeader)

                    Text("PQSB vaults are experimental and built on unaudited research code. Any funds you move in on mainnet could be lost. Only use an amount you are willing to lose.")
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                        .fixedSize(horizontal: false, vertical: true)
                }

                HoldToAcceptButton(
                    title: "Hold to accept",
                    hintTitle: "Keep holding"
                ) {
                    dismiss()
                    onAccept()
                }
                .accessibilityIdentifier("vault-disclaimer-accept")
            }
            .padding(.horizontal, 24)
            .padding(.vertical, 20)
            .contentFitMeasured { contentHeight = $0 }
        }
        .scrollBounceBehavior(.basedOnSize)
        .contentFitDetent(contentHeight, estimate: 280, navigationBar: false)
        .presentationDragIndicator(.visible)
        .flatBottomSheetSurface()
        .accessibilityIdentifier("vault-disclaimer")
    }
}

/// Full-width capsule that fills linearly from leading to trailing edge while
/// held, using solid inverted ink with masked inverted label text. Releasing
/// early snaps the fill back quickly on strong ease-out and swaps the label in
/// place to `hintTitle` with zero layout shift. Under Reduce Motion, replaces
/// the horizontal sweep with a smooth inverted-ink opacity fill.
struct HoldToAcceptButton: View {
    let title: String
    let hintTitle: String
    let onComplete: () -> Void

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.layoutDirection) private var layoutDirection
    @Environment(\.scenePhase) private var scenePhase

    @State private var isHolding = false
    @State private var progress: CGFloat = 0
    @State private var showingHint = false
    @State private var completed = false
    @State private var holdStartedAt: CFTimeInterval?
    @State private var holdStartProgress: CGFloat = 0
    @State private var resetStartedAt: CFTimeInterval?
    @State private var resetStartProgress: CGFloat = 0
    @State private var holdTask: Task<Void, Never>?
    @State private var hintTask: Task<Void, Never>?

    private var ink: Color {
        colorScheme == .dark ? .white : .black
    }

    private var onInk: Color {
        colorScheme == .dark ? .black : .white
    }

    var body: some View {
        ZStack {
            // Base quiet surface matching FlatSheetSecondaryButtonStyle.
            Capsule()
                .fill(Color.primary.opacity(0.11))

            labelContent
                .foregroundStyle(Color.primary)

            // Solid inverted-ink fill + inverted label. Sweeps horizontally
            // along the reading direction; under Reduce Motion fades in place
            // so comprehension stays intact without spatial travel.
            ZStack {
                Capsule()
                    .fill(ink)

                labelContent
                    .foregroundStyle(onInk)
            }
            .clipShape(HorizontalFillClip(
                progress: reduceMotion ? 1 : progress,
                isRTL: layoutDirection == .rightToLeft
            ))
            .opacity(reduceMotion ? Double(progress) : 1)
            .allowsHitTesting(false)
        }
        .clipShape(Capsule())
        .contentShape(Capsule())
        .scaleEffect(!reduceMotion && isHolding ? 0.97 : 1)
        .animation(
            reduceMotion ? nil : FeltMotion.press(isPressed: isHolding),
            value: isHolding
        )
        .overlay {
            HoldGestureSurface(
                isEnabled: !completed,
                onPressBegan: beginHold,
                onPressEnded: endHold(cancelled:)
            )
            .clipShape(Capsule())
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(title)
        .accessibilityHint("Double tap to accept")
        .accessibilityAddTraits(.isButton)
        .accessibilityAction {
            completeImmediately()
        }
        .onChange(of: scenePhase) { _, phase in
            if phase != .active {
                endHold(cancelled: true)
            }
        }
        .onDisappear {
            holdTask?.cancel()
            holdTask = nil
            hintTask?.cancel()
            hintTask = nil
        }
    }

    /// Both labels share one ZStack so swapping between `title` and `hintTitle`
    /// never changes the capsule's width or height.
    private var labelContent: some View {
        ZStack {
            Text(title)
                .opacity(showingHint ? 0 : 1)
                .blur(radius: !reduceMotion && showingHint ? 2 : 0)
                .animation(labelMorph(leaving: showingHint), value: showingHint)

            Text(hintTitle)
                .opacity(showingHint ? 1 : 0)
                .blur(radius: !reduceMotion && showingHint ? 0 : 2)
                .animation(labelMorph(leaving: !showingHint), value: showingHint)
        }
        .font(.body.weight(.semibold))
        .multilineTextAlignment(.center)
        .frame(maxWidth: .infinity)
        .padding(.horizontal, 24)
        .padding(.vertical, 18)
    }

    private func labelMorph(leaving: Bool) -> Animation {
        if reduceMotion { return FeltMotion.reducedFade }
        return leaving ? FeltMotion.labelOut : FeltMotion.labelIn
    }

    /// Evaluates the live rendered fill so re-pressing mid-snap-back resumes
    /// from the exact on-screen position at the true constant linear rate.
    private func liveProgress(at now: CFTimeInterval) -> CGFloat {
        if let start = holdStartedAt {
            let elapsed = max(0, now - start)
            return min(1, holdStartProgress + CGFloat(elapsed / FeltMotion.holdDuration))
        }
        if let start = resetStartedAt {
            let duration = FeltMotion.holdResetDuration
            let fraction = min(max((now - start) / duration, 0), 1)
            if fraction >= 1 { return 0 }
            let eased = reduceMotion
                ? UnitCurve.easeOut.value(at: fraction)
                : FeltMotion.holdResetCurve.value(at: fraction)
            return max(0, resetStartProgress * CGFloat(1 - eased))
        }
        return 0
    }

    private func beginHold() {
        guard !completed, !isHolding else { return }
        let now = CACurrentMediaTime()
        let current = liveProgress(at: now)
        let remaining = max(0, FeltMotion.holdDuration * Double(1 - current))

        hintTask?.cancel()
        hintTask = nil
        showingHint = false
        isHolding = true
        resetStartedAt = nil
        holdStartProgress = current
        holdStartedAt = now
        HapticFeedback.impact(.light)

        // Anchor the model at the exact visual edge before starting the linear
        // fill so interrupting a snap-back preserves a constant sweep rate.
        var snap = Transaction()
        snap.disablesAnimations = true
        withTransaction(snap) {
            progress = current
        }
        withAnimation(FeltMotion.holdFill(remaining: remaining)) {
            progress = 1
        }

        holdTask?.cancel()
        holdTask = Task { @MainActor in
            if remaining > 0 {
                try? await Task.sleep(for: .seconds(remaining))
            }
            guard !Task.isCancelled, isHolding, !completed else { return }
            await finishHold()
        }
    }

    private func endHold(cancelled: Bool) {
        guard isHolding, !completed else { return }
        let now = CACurrentMediaTime()
        let current = liveProgress(at: now)

        isHolding = false
        holdStartedAt = nil
        resetStartProgress = current
        resetStartedAt = now
        holdTask?.cancel()
        holdTask = nil

        withAnimation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.holdReset) {
            progress = 0
        }

        guard !cancelled else { return }
        showingHint = true
        HapticFeedback.selection()
        hintTask?.cancel()
        hintTask = Task { @MainActor in
            try? await Task.sleep(for: FeltMotion.holdHintDisplay)
            guard !Task.isCancelled else { return }
            showingHint = false
        }
    }

    private func finishHold() async {
        completed = true
        isHolding = false
        holdStartedAt = nil
        resetStartedAt = nil
        showingHint = false
        HapticFeedback.notification(.success)
        try? await Task.sleep(for: FeltMotion.holdCompleteSettle)
        guard !Task.isCancelled else { return }
        onComplete()
    }

    /// Assistive-tech fallback: VoiceOver / Switch Control activates directly
    /// without requiring a timed physical hold.
    private func completeImmediately() {
        guard !completed else { return }
        holdTask?.cancel()
        holdTask = nil
        hintTask?.cancel()
        hintTask = nil
        completed = true
        isHolding = false
        holdStartedAt = nil
        resetStartedAt = nil
        showingHint = false
        var snap = Transaction()
        snap.disablesAnimations = true
        withTransaction(snap) {
            progress = 1
        }
        HapticFeedback.notification(.success)
        onComplete()
    }
}

/// Animatable leading-edge clip for the linear hold fill. Using a Shape rather
/// than a horizontal scaleEffect keeps the clip edge crisp and avoids any
/// zero-scale transform.
private struct HorizontalFillClip: Shape {
    var progress: CGFloat
    var isRTL: Bool = false

    var animatableData: CGFloat {
        get { progress }
        set { progress = newValue }
    }

    func path(in rect: CGRect) -> Path {
        let clamped = min(max(progress, 0), 1)
        let width = rect.width * clamped
        let originX = isRTL ? rect.maxX - width : rect.minX
        return Path(CGRect(x: originX, y: rect.minY, width: width, height: rect.height))
    }
}

/// Immediate press-and-hold surface backed by `UILongPressGestureRecognizer`
/// with zero press delay so touch-down responds on the first frame even inside
/// a `ScrollView`, while letting vertical pans (scroll or sheet dismissal) win
/// and cleanly cancel the hold.
private struct HoldGestureSurface: UIViewRepresentable {
    let isEnabled: Bool
    let onPressBegan: () -> Void
    let onPressEnded: (Bool) -> Void

    func makeUIView(context: Context) -> UIView {
        let view = UIView()
        view.backgroundColor = .clear
        // The enclosing SwiftUI control owns accessibility.
        view.isAccessibilityElement = false

        let hold = UILongPressGestureRecognizer(
            target: context.coordinator,
            action: #selector(Coordinator.handleHold(_:))
        )
        hold.minimumPressDuration = 0
        // Generous wobble tolerance for a resting thumb; a deliberate swipe
        // cancels the hold cleanly.
        hold.allowableMovement = 28
        hold.cancelsTouchesInView = false
        hold.delegate = context.coordinator
        view.addGestureRecognizer(hold)
        context.coordinator.recognizer = hold
        return view
    }

    func updateUIView(_ view: UIView, context: Context) {
        context.coordinator.parent = self
        context.coordinator.recognizer?.isEnabled = isEnabled
    }

    func makeCoordinator() -> Coordinator {
        Coordinator(parent: self)
    }

    final class Coordinator: NSObject, UIGestureRecognizerDelegate {
        var parent: HoldGestureSurface
        weak var recognizer: UILongPressGestureRecognizer?
        private var active = false

        init(parent: HoldGestureSurface) {
            self.parent = parent
        }

        func gestureRecognizer(
            _ gestureRecognizer: UIGestureRecognizer,
            shouldRecognizeSimultaneouslyWith otherGestureRecognizer: UIGestureRecognizer
        ) -> Bool {
            otherGestureRecognizer is UIPanGestureRecognizer
        }

        @objc func handleHold(_ recognizer: UILongPressGestureRecognizer) {
            guard let view = recognizer.view else { return }
            switch recognizer.state {
            case .began:
                active = true
                parent.onPressBegan()
            case .changed:
                guard active else { return }
                let point = recognizer.location(in: view)
                if !view.bounds.insetBy(dx: -24, dy: -24).contains(point) {
                    active = false
                    parent.onPressEnded(true)
                    // Reset recognizer so it won't fire .ended later.
                    recognizer.isEnabled = false
                    recognizer.isEnabled = true
                }
            case .ended:
                guard active else { return }
                active = false
                parent.onPressEnded(false)
            case .cancelled, .failed:
                guard active else { return }
                active = false
                parent.onPressEnded(true)
            default:
                break
            }
        }
    }
}
