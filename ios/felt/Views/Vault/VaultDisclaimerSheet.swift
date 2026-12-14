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

/// Shared Spark Field radial metrics so the solid inverted-ink core and the
/// inverted-label clip share the exact same pixel boundary on every frame.
private enum SparkFieldMetrics {
    static let cols = 32
    static let rows = 5
    static let bandInColumns = 3.2
    static let solidLeadFraction = 0.35

    static func geometry(in size: CGSize, origin: CGPoint, progress: Double)
        -> (ox: Double, oy: Double, maxR: Double, radius: Double, band: Double, solidR: Double)
    {
        let w = Double(size.width)
        let h = Double(size.height)
        let ox = Double(origin.x) * w
        let oy = Double(origin.y) * h
        let maxR = hypot(max(ox, w - ox), max(oy, h - oy)) + 16
        let clamped = min(max(progress, 0), 1)
        let radius = clamped * maxR
        let pitchX = w / Double(cols)
        let band = pitchX * bandInColumns
        let solidR = clamped >= 1 ? maxR : max(0, radius - band * solidLeadFraction)
        return (ox, oy, maxR, radius, band, solidR)
    }
}

/// Drives the Spark Field hold animation on a `CADisplayLink` (like
/// `SealHoldController`): one live source of truth for fill progress, quantum
/// spark flicker time, accelerating haptic ticks, and crisp strong-ease-out
/// snap-back. Stops the display link completely while idle so resting CPU/GPU
/// cost is zero.
///
/// High-frequency properties (`progress`, `now`) are only read by leaf draw
/// views (`SparkFieldCanvas` and `RadialInvertedLabel`), never by
/// `HoldToAcceptButton.body`, so the gesture host and base label do not
/// re-evaluate at 120Hz.
@Observable
@MainActor
private final class SparkHoldController {
    var progress: Double = 0
    var now: CFTimeInterval = 0
    var origin = CGPoint(x: 0.5, y: 0.5)
    var isHolding = false
    var isCompleted = false
    var isVisuallyActive = false

    private var link: CADisplayLink?
    private var lastTimestamp: CFTimeInterval = 0
    private var drainFrom: Double = 0
    private var drainElapsed: TimeInterval = 0
    private var lastTickIndex = 0
    private var reduceMotion = false
    private var onComplete: (() -> Void)?
    private var settleTask: Task<Void, Never>?

    func configure(reduceMotion: Bool, onComplete: @escaping () -> Void) {
        self.reduceMotion = reduceMotion
        self.onComplete = onComplete
    }

    func beginHold(normalizedOrigin: CGPoint) {
        guard !isCompleted, !isHolding else { return }
        // Only relocate the radial origin on a fresh start; re-pressing
        // mid-drain keeps the live origin so the radial core never teleports.
        if progress <= 0.05 {
            origin = CGPoint(
                x: min(max(normalizedOrigin.x, 0), 1),
                y: min(max(normalizedOrigin.y, 0), 1)
            )
        }
        isHolding = true
        isVisuallyActive = true
        lastTickIndex = FeltMotion.holdSparkTicks.filter { progress >= $0 }.count
        HapticFeedback.prepareCopyReading()
        HapticFeedback.impact(.light)
        startLinkIfNeeded()
    }

    func endHold() {
        guard isHolding, !isCompleted else { return }
        isHolding = false
        drainFrom = progress
        drainElapsed = 0
        if progress <= 0.001 {
            progress = 0
            isVisuallyActive = false
            stopLink()
        } else {
            startLinkIfNeeded()
        }
    }

    func completeImmediately() {
        guard !isCompleted else { return }
        stopLink()
        settleTask?.cancel()
        isHolding = false
        isCompleted = true
        isVisuallyActive = true
        progress = 1
        HapticFeedback.notification(.success)
        onComplete?()
    }

    func stop() {
        stopLink()
        settleTask?.cancel()
        settleTask = nil
        isHolding = false
    }

    private func startLinkIfNeeded() {
        guard link == nil else { return }
        let ts = CACurrentMediaTime()
        lastTimestamp = ts
        now = ts
        let proxy = DisplayLinkTarget { [weak self] timestamp in
            guard let self else { return false }
            self.step(timestamp: timestamp)
            return true
        }
        let displayLink = CADisplayLink(target: proxy, selector: #selector(DisplayLinkTarget.tick(_:)))
        displayLink.add(to: .main, forMode: .common)
        self.link = displayLink
    }

    private func stopLink() {
        link?.invalidate()
        link = nil
    }

    private func step(timestamp: CFTimeInterval) {
        let dt = min(0.05, max(0, timestamp - lastTimestamp))
        lastTimestamp = timestamp
        now = timestamp

        if isCompleted {
            stopLink()
            return
        }

        if isHolding {
            progress = min(1, progress + dt / FeltMotion.holdDuration)
            let ticks = FeltMotion.holdSparkTicks
            let reached = ticks.filter { progress >= $0 }.count
            if reached > lastTickIndex {
                lastTickIndex = reached
                let intensity = Float(0.28 + 0.44 * (Double(reached) / Double(ticks.count)))
                HapticFeedback.sparkTick(intensity: intensity)
            }
            if progress >= 1 {
                finish()
            }
        } else {
            drainElapsed += dt
            let duration = FeltMotion.holdResetDuration
            let u = min(1, drainElapsed / duration)
            let eased = reduceMotion
                ? UnitCurve.easeOut.value(at: u)
                : FeltMotion.holdResetCurve.value(at: u)
            progress = max(0, drainFrom * (1 - eased))
            if progress < 0.001 || u >= 1 {
                progress = 0
                isVisuallyActive = false
                stopLink()
            }
        }
    }

    private func finish() {
        isCompleted = true
        isHolding = false
        isVisuallyActive = true
        progress = 1
        stopLink()
        HapticFeedback.notification(.success)
        settleTask?.cancel()
        settleTask = Task { @MainActor [weak self] in
            try? await Task.sleep(for: FeltMotion.holdCompleteSettle)
            guard !Task.isCancelled, let self else { return }
            self.onComplete?()
        }
    }
}

private final class DisplayLinkTarget: NSObject {
    private let onFrame: @MainActor (CFTimeInterval) -> Bool

    init(onFrame: @escaping @MainActor (CFTimeInterval) -> Bool) {
        self.onFrame = onFrame
    }

    @objc func tick(_ link: CADisplayLink) {
        let ts = link.timestamp
        let alive = MainActor.assumeIsolated {
            onFrame(ts)
        }
        if !alive {
            link.invalidate()
        }
    }
}

/// Full-width capsule with the Spark Field radial quantum-cell animation:
/// pressing wakes sparse rounded felt cells sparking along radial rays from the
/// exact thumb location as a solid inverted-ink core expands and locks in, with
/// accelerating Core Haptics ticks. Releasing early snaps back cleanly on
/// strong ease-out and swaps the label in place to `hintTitle` with zero shift.
struct HoldToAcceptButton: View {
    let title: String
    let hintTitle: String
    let onComplete: () -> Void

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase

    @State private var controller = SparkHoldController()
    @State private var showingHint = false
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

            // Leaf canvas: only this view observes frame-rate progress/time.
            if controller.isVisuallyActive {
                SparkFieldCanvas(
                    controller: controller,
                    reduceMotion: reduceMotion,
                    ink: ink
                )
                .allowsHitTesting(false)
            }

            HoldButtonLabels(
                title: title,
                hintTitle: hintTitle,
                showingHint: showingHint,
                reduceMotion: reduceMotion
            )
            .foregroundStyle(Color.primary)

            // Always mounted so rapid tap->hold sequences keep both label
            // pairs synchronized; clipped to the exact solid core radius.
            RadialInvertedLabel(
                controller: controller,
                title: title,
                hintTitle: hintTitle,
                showingHint: showingHint,
                reduceMotion: reduceMotion,
                onInk: onInk
            )
            .allowsHitTesting(false)
        }
        .clipShape(Capsule())
        .contentShape(Capsule())
        .scaleEffect(!reduceMotion && controller.isHolding ? 0.97 : 1)
        .animation(
            reduceMotion ? nil : FeltMotion.press(isPressed: controller.isHolding),
            value: controller.isHolding
        )
        .overlay {
            HoldGestureSurface(
                isEnabled: !controller.isCompleted,
                onPressBegan: { normalizedPoint in
                    hintTask?.cancel()
                    hintTask = nil
                    showingHint = false
                    controller.configure(reduceMotion: reduceMotion, onComplete: onComplete)
                    controller.beginHold(normalizedOrigin: normalizedPoint)
                },
                onPressEnded: { cancelled in
                    guard controller.isHolding, !controller.isCompleted else { return }
                    controller.endHold()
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
            )
            .clipShape(Capsule())
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(title)
        .accessibilityHint("Double tap to accept")
        .accessibilityAddTraits(.isButton)
        .accessibilityAction {
            hintTask?.cancel()
            hintTask = nil
            showingHint = false
            controller.configure(reduceMotion: reduceMotion, onComplete: onComplete)
            controller.completeImmediately()
        }
        .onChange(of: scenePhase) { _, phase in
            if phase != .active, controller.isHolding {
                controller.endHold()
            }
        }
        .onDisappear {
            controller.stop()
            hintTask?.cancel()
            hintTask = nil
        }
    }
}

/// Both labels share one ZStack so swapping between `title` and `hintTitle`
/// never changes the capsule's width or height.
private struct HoldButtonLabels: View {
    let title: String
    let hintTitle: String
    let showingHint: Bool
    let reduceMotion: Bool

    var body: some View {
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
}

/// Leaf view that clips the inverted label to the solid radial core boundary.
private struct RadialInvertedLabel: View {
    let controller: SparkHoldController
    let title: String
    let hintTitle: String
    let showingHint: Bool
    let reduceMotion: Bool
    let onInk: Color

    var body: some View {
        let p = controller.progress
        HoldButtonLabels(
            title: title,
            hintTitle: hintTitle,
            showingHint: showingHint,
            reduceMotion: reduceMotion
        )
        .foregroundStyle(onInk)
        .clipShape(RadialSolidCoreClip(
            progress: reduceMotion ? 1 : CGFloat(p),
            origin: controller.origin
        ))
        .opacity(reduceMotion ? p : (p > 0.001 ? 1 : 0))
    }
}

/// Leaf Canvas view that observes `controller.progress` and `controller.now`
/// without invalidating `HoldToAcceptButton`.
private struct SparkFieldCanvas: View {
    let controller: SparkHoldController
    let reduceMotion: Bool
    let ink: Color

    var body: some View {
        let p = controller.progress
        let now = controller.now
        let origin = controller.origin
        let isHolding = controller.isHolding

        Canvas { canvas, size in
            let w = Double(size.width)
            let h = Double(size.height)
            guard w > 0, h > 0 else { return }

            if reduceMotion {
                guard p > 0 else { return }
                canvas.fill(Path(CGRect(origin: .zero, size: size)), with: .color(ink.opacity(p)))
                return
            }

            let cols = SparkFieldMetrics.cols
            let rows = SparkFieldMetrics.rows
            let pitchX = w / Double(cols)
            let pitchY = h / Double(rows)
            let geom = SparkFieldMetrics.geometry(in: size, origin: origin, progress: p)
            let tick = UInt64(max(0, now) / 0.058)
            let slowTick = tick / 2

            if geom.solidR > 0 {
                let circleRect = CGRect(
                    x: geom.ox - geom.solidR,
                    y: geom.oy - geom.solidR,
                    width: geom.solidR * 2,
                    height: geom.solidR * 2
                )
                canvas.fill(Path(ellipseIn: circleRect), with: .color(ink))
            }

            let activeVis = min(1, p * 9 + (isHolding ? 0.45 : 0))
            guard activeVis > 0.005 else { return }

            for r in 0..<rows {
                let cy = (Double(r) + 0.5) * pitchY
                let dy = cy - geom.oy
                for c in 0..<cols {
                    let cx = (Double(c) + 0.5) * pitchX
                    let dx = cx - geom.ox
                    let d = hypot(dx, dy)
                    if d + pitchX * 0.45 < geom.solidR { continue }

                    let idx = UInt64(r * cols + c)
                    let rand = sparkHash01(idx, tick)
                    let slowRand = sparkHash01(idx, slowTick)

                    if d < geom.radius {
                        // Fusing frontier cells swelling into the solid core.
                        let t = min(1, (geom.radius - d) / (geom.band * 0.4))
                        let ratio = 0.65 + 0.45 * t
                        let cw = pitchX * ratio
                        let ch = pitchY * ratio
                        let rect = CGRect(x: cx - cw / 2, y: cy - ch / 2, width: cw, height: ch)
                        let cr = min(cw, ch) * 0.28
                        canvas.fill(
                            Path(roundedRect: rect, cornerRadius: cr),
                            with: .color(ink.opacity(0.78 + 0.22 * t))
                        )
                    } else {
                        let ahead = (d - geom.radius) / max(1, geom.maxR - geom.radius)
                        let angle = atan2(dy, dx)
                        let ray = 0.5 + 0.5 * cos(angle * 7 + now * 6.0)
                        let proximity = pow(max(0, 1 - ahead), 1.6)
                        let threshold = 0.92 - proximity * 0.52 - p * 0.20 - ray * 0.10

                        if rand > threshold {
                            let hot = slowRand > 0.62 || proximity > 0.65
                            let alpha = min(1, (hot ? 0.42 + proximity * 0.58 : 0.16 + proximity * 0.34) * activeVis)
                            let ratio = hot ? (0.60 + proximity * 0.26) : 0.54
                            let cw = pitchX * ratio
                            let ch = pitchY * ratio
                            let rect = CGRect(x: cx - cw / 2, y: cy - ch / 2, width: cw, height: ch)
                            let cr = min(cw, ch) * 0.28

                            if hot {
                                let haloRect = rect.insetBy(dx: -cw * 0.35, dy: -ch * 0.35)
                                canvas.fill(
                                    Path(roundedRect: haloRect, cornerRadius: cr * 1.5),
                                    with: .color(ink.opacity(0.18 * max(0.35, proximity) * activeVis))
                                )
                            }
                            canvas.fill(
                                Path(roundedRect: rect, cornerRadius: cr),
                                with: .color(ink.opacity(alpha))
                            )
                        }
                    }
                }
            }
        }
    }
}

private func sparkHash01(_ index: UInt64, _ tick: UInt64) -> Double {
    var x = (index &* 374_761_393 &+ tick &* 668_265_263) ^ 0x5bf0_3635
    x = (x ^ (x >> 13)) &* 1_274_126_177
    let v = (x ^ (x >> 16)) & 0xffff_ffff
    return Double(v) / 4_294_967_295.0
}

/// Circular clip pinned to `SparkFieldMetrics.solidR` so inverted text only
/// appears over fused solid ink and never over sparse gaps in the frontier.
private struct RadialSolidCoreClip: Shape {
    var progress: CGFloat
    var origin: CGPoint

    func path(in rect: CGRect) -> Path {
        let clamped = min(max(Double(progress), 0), 1)
        if clamped >= 1 { return Path(rect) }
        if clamped <= 0 { return Path() }
        let geom = SparkFieldMetrics.geometry(in: rect.size, origin: origin, progress: clamped)
        guard geom.solidR > 0 else { return Path() }
        let ox = Double(rect.minX) + geom.ox
        let oy = Double(rect.minY) + geom.oy
        let r = geom.solidR
        return Path(ellipseIn: CGRect(x: ox - r, y: oy - r, width: r * 2, height: r * 2))
    }
}

/// Immediate press-and-hold surface backed by `UILongPressGestureRecognizer`
/// with zero press delay so touch-down responds on the first frame even inside
/// a `ScrollView` and reports the normalized touch point for radial origin,
/// while letting vertical pans (scroll or sheet dismissal) win and cancel.
private struct HoldGestureSurface: UIViewRepresentable {
    let isEnabled: Bool
    let onPressBegan: (CGPoint) -> Void
    let onPressEnded: (Bool) -> Void

    func makeUIView(context: Context) -> UIView {
        let view = UIView()
        view.backgroundColor = .clear
        view.isAccessibilityElement = false

        let hold = UILongPressGestureRecognizer(
            target: context.coordinator,
            action: #selector(Coordinator.handleHold(_:))
        )
        hold.minimumPressDuration = 0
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
                let pt = recognizer.location(in: view)
                let w = max(view.bounds.width, 1)
                let h = max(view.bounds.height, 1)
                parent.onPressBegan(CGPoint(x: pt.x / w, y: pt.y / h))
            case .changed:
                guard active else { return }
                let point = recognizer.location(in: view)
                if !view.bounds.insetBy(dx: -24, dy: -24).contains(point) {
                    active = false
                    parent.onPressEnded(true)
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
