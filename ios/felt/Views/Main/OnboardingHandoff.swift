import SwiftUI

// MARK: - Onboarding Handoff

/// The closing beat of onboarding: a full-screen curtain, the page colour
/// with the onboarding field's ribbons on it, that sweeps down over the last
/// onboarding screen, holds while the root gate flips beneath it, then
/// dissolves to reveal the wallet already in place. Defined under the
/// onboarding motion exemption and owned by onboarding. ContentView only
/// mounts it; nothing here is referenced by wallet-proper code.
///
/// Choreography (T = a completion call site firing `begin`):
///   T+0        curtain reveals top to bottom (0.45s, soft 30%-height edge)
///   T+450ms    gate flip under full cover: the root swap is invisible
///   T+750ms    the curtain dissolves (1.0s, linear driver; the easing lives
///              in the stages). Nothing translates and no edge travels: a
///              moving plane reads as a slide and a moving edge reads as a
///              wipe, and both are the wrong register for the last beat of
///              onboarding. Three things run off one progress value: the
///              opaque scrim clears early (by 42%), so the wallet arrives
///              behind ribbons that are still there rather than by a cut;
///              the ribbons fade after it; and a screen-anchored top bias
///              deepens so the field clears from the top down. The ribbons
///              keep drifting throughout.
///   T+1750ms   session ends, overlay unmounts
///
/// Under Reduce Motion or disabled-animation test runs the overlay never
/// mounts and completion runs immediately: ContentView's plain 0.35s
/// crossfade is the entire transition (opacity-or-nothing).

/// One completion handoff. Owns the closure that flips the root gate; dies
/// with the overlay.
@MainActor
final class OnboardingHandoffSession: Identifiable {
    let id = UUID()
    /// `completeOnboarding()` / `completeRestore()`. Runs exactly once, at
    /// full cover.
    let complete: @MainActor () async -> Void
    var didComplete = false

    init(complete: @escaping @MainActor () async -> Void) {
        self.complete = complete
    }
}

/// Owned by ContentView (mounted above the root gate) and handed to
/// OnboardingView through the environment. `begin` is the single entry point
/// for all four completion paths.
@MainActor
final class OnboardingHandoffCoordinator: ObservableObject {
    @Published private(set) var session: OnboardingHandoffSession?

    func begin(reduceMotion: Bool, complete: @escaping @MainActor () async -> Void) {
        guard session == nil else { return }
        if reduceMotion || IntegrationTestConfig.shouldDisableAnimations {
            Task { @MainActor in await complete() }
            return
        }
        session = OnboardingHandoffSession(complete: complete)
    }

    /// The gate flip, run under full cover. Idempotent.
    func completeIfNeeded() async {
        guard let session, !session.didComplete else { return }
        session.didComplete = true
        await session.complete()
    }

    func end() {
        session = nil
    }

    /// Backgrounding escape hatch: run the flip if it hasn't happened and drop
    /// the overlay with no animation, so a mid-sweep exit can never strand the
    /// user in a half-finished handoff.
    func finishImmediately() {
        guard let active = session else { return }
        session = nil
        guard !active.didComplete else { return }
        active.didComplete = true
        Task { @MainActor in await active.complete() }
    }
}

/// SwiftUI interpolates a `withAnimation` change only where the value reaches
/// an animatable modifier. The erosion reaches gradient stops, which are not
/// animatable, so it would snap from 0 to 1 and the dissolve would never play. Routing it through an `Animatable` view puts it
/// back on SwiftUI's own clock: `animatableData` is interpolated per frame and
/// the body re-evaluates with each interpolated value.
private struct ErosionDriver<Content: View>: View, Animatable {
    var erosion: Double
    @ViewBuilder var content: (Double) -> Content

    var animatableData: Double {
        get { erosion }
        set { erosion = newValue }
    }

    var body: some View { content(erosion) }
}

/// The curtain itself: an opaque scrim plus the full-bleed drifting field,
/// revealed by a sweeping mask. Blocks all input while it runs — the
/// half-born wallet beneath must not be tappable.
struct OnboardingHandoffOverlay: View {
    let session: OnboardingHandoffSession
    let coordinator: OnboardingHandoffCoordinator

    @Environment(\.scenePhase) private var scenePhase
    /// 0 → 1: the mask column (screen height + soft edge) slides from fully
    /// above the window to fully covering it.
    @State private var sweepProgress: CGFloat = 0
    /// 0 (intact) to 1 (gone). The single driver of the exit: the scrim, the
    /// ribbons' fade and the top bias are all pure functions of it, so the
    /// curtain clears as one material rather than as three overlapping
    /// animations.
    @State private var erosion: Double = 0

    /// Same deterministic-evidence hook as the onboarding field: freezes the
    /// ribbons for screenshot runs.
    private static let staticTime: Double? =
        ProcessInfo.processInfo.environment["FIELD_STATIC_TIME"].flatMap(Double.init)

    /// The curtain is the one place the field is the subject for a moment, so
    /// it stands out more than it does behind the welcome screen.
    private static let fieldStrength: Double = 0.5

    /// Soft leading edge of the sweep, as a fraction of screen height.
    private static let sweepEdge: CGFloat = 0.30
    /// The erosion progress by which the opaque scrim is fully gone. Early,
    /// so the wallet stands behind ribbons that are still substantially
    /// there: the reveal is a change of material, not a change of screen.
    private static let scrimClear: Double = 0.42
    /// Depth of the screen-anchored top bias, as a fraction of screen height.
    /// Fixed geometry: only its strength animates, so nothing ever travels.
    private static let topBiasDepth: CGFloat = 0.55

    /// Smoothstepped so the scrim neither snaps at the start nor lingers.
    private static func scrimOpacity(_ erosion: Double) -> Double {
        let u = min(1, max(0, erosion / scrimClear))
        return 1 - u * u * (3 - 2 * u)
    }

    /// The ribbons hold while the scrim clears, then fade out behind it.
    private static func fieldOpacity(_ erosion: Double) -> Double {
        let u = min(1, max(0, (erosion - 0.2) / 0.8))
        return 1 - u * u * (3 - 2 * u)
    }

    var body: some View {
        GeometryReader { geo in
            let maskHeight = geo.size.height * (1 + Self.sweepEdge)
            ErosionDriver(erosion: erosion) { e in
                ZStack {
                    Color(.systemBackground)
                        .opacity(Self.scrimOpacity(e))
                    // Full-bleed: the sweep is the only mask.
                    WrapFieldView(
                        staticTime: Self.staticTime,
                        active: true,
                        strength: Self.fieldStrength
                    )
                    .opacity(Self.fieldOpacity(e))
                }
                .compositingGroup()
                .mask(alignment: .top) {
                    LinearGradient(
                        stops: [
                            .init(color: .black, location: 0),
                            .init(color: .black, location: 1 / (1 + Self.sweepEdge)),
                            .init(color: .clear, location: 1),
                        ],
                        startPoint: .top,
                        endPoint: .bottom
                    )
                    .frame(height: maskHeight)
                    .offset(y: (sweepProgress - 1) * maskHeight)
                }
                .mask { Self.topBias(e) }
            }
            .task(id: session.id) { await run() }
        }
        .ignoresSafeArea()
        .contentShape(Rectangle())
        .onChange(of: scenePhase) { _, phase in
            if phase == .background { coordinator.finishImmediately() }
        }
    }

    /// The exit's only geometry, and it never moves: a fixed gradient whose
    /// strength grows with the erosion, so the field clears from the top down.
    /// At `erosion == 0` it is solid black and masks nothing.
    private static func topBias(_ erosion: Double) -> some View {
        LinearGradient(
            stops: [
                .init(color: .black.opacity(1 - erosion), location: 0),
                .init(color: .black, location: topBiasDepth),
                .init(color: .black, location: 1),
            ],
            startPoint: .top,
            endPoint: .bottom
        )
    }

    private func run() async {
        withAnimation(.smooth(duration: 0.45)) { sweepProgress = 1 }
        try? await Task.sleep(for: .milliseconds(450))
        guard !Task.isCancelled else { return }
        await coordinator.completeIfNeeded()

        try? await Task.sleep(for: .milliseconds(300))
        guard !Task.isCancelled else { return }
        // Linear driver on purpose: every stage of the exit carries its own
        // smoothstep, so easing the driver too would double-ease the dissolve
        // and stall it in the middle.
        withAnimation(.linear(duration: 1.0)) { erosion = 1 }

        try? await Task.sleep(for: .milliseconds(1000))
        guard !Task.isCancelled else { return }
        coordinator.end()
    }
}
