import SwiftUI

/// One small ring over the vault picture's words while a sent spend goes
/// through its steps: Liquid's blocks and, on mainnet, SideSwap's payout.
///
/// The ring fills on an estimate of the step's usual wait and never quite
/// closes on its own. When the step is done it closes and brightens. When
/// another step follows, it widens and fades the way the key's ripple does,
/// and a fresh ring comes in where it was. The last one turns the found
/// colour and ripples once. It carries no count: the words under it say
/// where the spend has got.
struct ShrincsStepRing: View {
    let progress: ShrincsSendProgress
    /// Through every step: the ring closes, turns the found colour and stays.
    let finished: Bool
    /// When the ring answers the key's ripple, for the step Liquid's
    /// confirmation closes. Other steps hand over a moment after they close.
    var answerAt: Date?

    static let side: CGFloat = 22
    /// How far an estimate may fill before the step is done.
    static let estimateCeiling = 0.9
    /// How long a closed ring holds before it hands over, unless it answers the key.
    static let hold: TimeInterval = 1.1

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.feltTheme) private var theme
    /// The step on screen, and when it came.
    @State private var shown: Int?
    @State private var shownAt = Date()
    /// When the ring on screen closed.
    @State private var closedAt: Date?
    @State private var final = false
    /// The last ring's ripple: shown at once, then widening as it fades.
    @State private var rippleScale: CGFloat = 1
    @State private var rippleOpacity = 0.0

    private var shownStep: Int { shown ?? progress.step }
    private var closed: Bool { closedAt != nil || final }

    // The standards' curves: a strong ease-out for closing and leaving, and
    // a plain ease for colour.
    private static let close = Animation.timingCurve(0.23, 1, 0.32, 1, duration: 0.45)
    private static let colour = Animation.timingCurve(0.25, 0.1, 0.25, 1, duration: 0.2)

    var body: some View {
        ZStack {
            ring
                .id(shownStep)
                .transition(reduceMotion
                    ? .opacity.animation(FeltMotion.reducedFade)
                    : .asymmetric(
                        insertion: .opacity.combined(with: .scale(scale: 0.9))
                            .animation(.timingCurve(0.23, 1, 0.32, 1, duration: 0.3).delay(0.12)),
                        removal: .opacity.combined(with: .scale(scale: 1.45))
                            .animation(.timingCurve(0.23, 1, 0.32, 1, duration: 0.4))
                    ))
        }
        .frame(width: Self.side, height: Self.side)
        .accessibilityHidden(true)
        .onAppear {
            shown = progress.step
            shownAt = Date()
            // Arriving on a finished spend: it is already closed and lit.
            if finished { final = true }
        }
        .onChange(of: progress.step) { _, step in
            if step > shownStep, closedAt == nil { closeNow() }
        }
        .onChange(of: finished) { _, done in
            if done, !final, closedAt == nil { closeNow() }
        }
        .task(id: HandOver(target: progress.step, finished: finished, answerAt: answerAt, closedAt: closedAt)) {
            await handOver()
        }
    }

    private struct HandOver: Equatable {
        var target: Int
        var finished: Bool
        var answerAt: Date?
        var closedAt: Date?
    }

    private var ring: some View {
        TimelineView(.animation(minimumInterval: 1, paused: closed)) { context in
            let fraction = closed ? 1 : estimate(at: context.date)
            ZStack {
                Circle()
                    .stroke(theme.found, lineWidth: 1.2)
                    .scaleEffect(rippleScale)
                    .opacity(rippleOpacity)
                Circle()
                    .stroke(Color(.systemGray4), lineWidth: 1.75)
                Circle()
                    .trim(from: 0, to: fraction)
                    .stroke(lineWidth: 1.75)
                    // Colour on its own short ease, apart from the arc closing.
                    .animation(reduceMotion ? FeltMotion.reducedFade : Self.colour) { $0.foregroundStyle(arcColour) }
                    .rotationEffect(.degrees(-90))
                    // Between the once-a-second ticks the arc moves on evenly.
                    .animation(closed ? nil : .linear(duration: 1), value: fraction)
            }
        }
    }

    private var arcColour: Color {
        if final { return theme.found }
        return closedAt != nil ? Color.primary.opacity(0.85) : Color(.systemGray)
    }

    /// Creeps towards the ceiling over the step's usual wait, quickly at first.
    private func estimate(at now: Date) -> Double {
        let started = progress.stepStartedAt ?? shownAt
        let elapsed = max(now.timeIntervalSince(started), 0)
        let wait = max(progress.usualWait, 1)
        return Self.estimateCeiling * (1 - exp(-elapsed / (wait * 0.5)))
    }

    /// The step on screen is done: the arc meets itself and brightens.
    private func closeNow() {
        withAnimation(reduceMotion ? FeltMotion.reducedFade : Self.close) { closedAt = Date() }
    }

    /// Once a closed ring has held, or has answered the key's ripple, the
    /// next step's ring takes its place; or the last one lights.
    private func handOver() async {
        guard let closedAt else { return }
        let target = progress.step
        let ending = finished
        // An answer from before this ring closed belongs to an earlier step.
        let at = answerAt.flatMap { $0 > closedAt.addingTimeInterval(-0.05) ? $0 : nil }
            ?? closedAt.addingTimeInterval(reduceMotion ? 0.4 : Self.hold)
        let wait = at.timeIntervalSinceNow
        if wait > 0 { try? await Task.sleep(for: .seconds(wait)) }
        guard !Task.isCancelled else { return }
        if target > shownStep {
            // The widening ring and the fresh one each carry their own timing.
            withAnimation(reduceMotion ? FeltMotion.reducedFade : .timingCurve(0.23, 1, 0.32, 1, duration: 0.4)) {
                shown = target
                shownAt = Date()
                self.closedAt = nil
            }
        } else if ending, !final {
            withAnimation(reduceMotion ? FeltMotion.reducedFade : Self.colour) { final = true }
            guard !reduceMotion else { return }
            rippleOpacity = 0.6
            try? await Task.sleep(for: .milliseconds(16))
            withAnimation(.timingCurve(0.23, 1, 0.32, 1, duration: ShrincsUnfold.rippleLength)) {
                rippleScale = 3.4
                rippleOpacity = 0
            }
        }
    }
}
