import SwiftUI

// MARK: - Onboarding Handoff

/// Which Seal cell picture flies into the Wallet tab at the end of onboarding.
enum OnboardingHandoffGrid: Equatable {
    case closedPadlock
    case foundCheck
}

/// One completion handoff. Owns the closure that flips the root gate; dies
/// with the overlay.
@MainActor
final class OnboardingHandoffSession: Identifiable {
    let id = UUID()
    let grid: OnboardingHandoffGrid
    /// Measured global frame of the 220pt `SealCellGrid` on the final step.
    let sourceFrame: CGRect?
    let complete: @MainActor () async -> Void
    var didComplete = false

    init(
        grid: OnboardingHandoffGrid,
        sourceFrame: CGRect?,
        complete: @escaping @MainActor () async -> Void
    ) {
        self.grid = grid
        self.sourceFrame = sourceFrame
        self.complete = complete
    }
}

/// Owned by `ContentView` (mounted above the root gate) and handed to
/// `OnboardingView` through the environment.
@MainActor
final class OnboardingHandoffCoordinator: ObservableObject {
    @Published private(set) var session: OnboardingHandoffSession?

    func begin(
        reduceMotion: Bool,
        grid: OnboardingHandoffGrid = .closedPadlock,
        sourceFrame: CGRect? = nil,
        complete: @escaping @MainActor () async -> Void
    ) {
        guard session == nil else { return }
        if reduceMotion || IntegrationTestConfig.shouldDisableAnimations {
            Task { @MainActor in await complete() }
            return
        }
        session = OnboardingHandoffSession(grid: grid, sourceFrame: sourceFrame, complete: complete)
    }

    func completeIfNeeded() async {
        guard let session, !session.didComplete else { return }
        session.didComplete = true
        await session.complete()
    }

    func end() {
        session = nil
    }

    func finishImmediately() {
        guard let active = session else { return }
        session = nil
        guard !active.didComplete else { return }
        active.didComplete = true
        Task { @MainActor in await active.complete() }
    }
}

/// Seal's closing beat: the 220pt cell grid (closed padlock or green check)
/// flies from its stage position down into the centre Wallet tab icon over
/// `360ms` (`--ease-in-out`), scaling to `0.22` (~48pt) as the wallet fades in
/// beneath it. No ribbons, no curtain.
struct OnboardingHandoffOverlay: View {
    let session: OnboardingHandoffSession
    let coordinator: OnboardingHandoffCoordinator

    @Environment(\.scenePhase) private var scenePhase
    @State private var flying = false
    @State private var backdropClear = false
    @State private var gridFaded = false

    private var gridMode: SealGridMode {
        switch session.grid {
        case .closedPadlock: .closedPadlock(pulse: false)
        case .foundCheck: .foundCheck(animated: false)
        }
    }

    var body: some View {
        GeometryReader { geo in
            let safeBottom = geo.safeAreaInsets.bottom
            let fallbackStart = CGPoint(x: geo.size.width / 2, y: geo.size.height * 0.36)
            let start = session.sourceFrame.map { CGPoint(x: $0.midX, y: $0.midY) } ?? fallbackStart
            let target = CGPoint(x: geo.size.width / 2, y: geo.size.height - safeBottom - 26)
            let gridSize = session.sourceFrame?.width ?? 220

            ZStack {
                Color(.systemBackground)
                    .opacity(backdropClear ? 0 : 1)
                    .ignoresSafeArea()

                SealCellGrid(mode: gridMode, size: gridSize, interactive: false)
                    .scaleEffect(flying ? 0.22 : 1.0)
                    .opacity(gridFaded ? 0 : 1)
                    .position(flying ? target : start)
            }
            .task(id: session.id) { await run() }
        }
        .ignoresSafeArea()
        .allowsHitTesting(!backdropClear)
        .onChange(of: scenePhase) { _, phase in
            if phase == .background { coordinator.finishImmediately() }
        }
    }

    private func run() async {
        // Flip the root gate immediately behind the opaque backdrop so the
        // wallet is live as the backdrop dissolves and the padlock lands.
        await coordinator.completeIfNeeded()
        guard !Task.isCancelled else { return }

        withAnimation(.timingCurve(0.77, 0, 0.175, 1, duration: 0.36)) {
            flying = true
        }
        withAnimation(.timingCurve(0.23, 1, 0.32, 1, duration: 0.26).delay(0.08)) {
            backdropClear = true
        }
        withAnimation(.timingCurve(0.23, 1, 0.32, 1, duration: 0.11).delay(0.26)) {
            gridFaded = true
        }

        try? await Task.sleep(for: .milliseconds(400))
        guard !Task.isCancelled else { return }
        coordinator.end()
    }
}
