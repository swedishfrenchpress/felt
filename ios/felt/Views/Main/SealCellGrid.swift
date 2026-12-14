import SwiftUI
import UIKit

// MARK: - Cell Patterns

/// The 9x9 cell matrices drawn in Seal onboarding — the same rounded vault cells
/// as `VaultGuardGrid`, `PadlockGrid`, and `CheckGrid`, plus the Squared `f` mark.
enum SealCellPattern {
    static let fullCount = 81
    static let vaultCount = 79

    static let fRows: [[Character]] = [
        ".........",
        "...####..",
        "...#..#..",
        "..###....",
        "...#.....",
        "...#.....",
        "...#.....",
        "...#.....",
        ".........",
    ].map(Array.init)

    static let openLockRows: [[Character]] = [
        "...###...",
        "..#...#..",
        "..#...#..",
        "..#......",
        ".#######.",
        ".###.###.",
        ".###.###.",
        ".#######.",
        ".........",
    ].map(Array.init)

    static let closedLockRows: [[Character]] = [
        ".........",
        "...###...",
        "..#...#..",
        "..#...#..",
        ".#######.",
        ".###.###.",
        ".###.###.",
        ".#######.",
        ".........",
    ].map(Array.init)

    static let checkRows: [[Character]] = [
        ".........",
        ".........",
        ".......#.",
        "......##.",
        ".....##..",
        ".##.##...",
        "..###....",
        "...#.....",
        ".........",
    ].map(Array.init)

    /// The `f` in the order it is written: tick, hook, stem, crossbar.
    static let fOrder: [Int] = [
        (2, 6), (1, 6), (1, 5), (1, 4), (1, 3),
        (2, 3), (3, 3), (4, 3), (5, 3), (6, 3), (7, 3),
        (3, 2), (3, 4),
    ].map { $0.0 * 9 + $0.1 }

    static let fOrderIndex: [Int: Int] = Dictionary(
        uniqueKeysWithValues: fOrder.enumerated().map { ($1, $0) }
    )

    /// The check in the order a check is drawn: down the short leg, up the long one.
    static let checkOrder: [Int] = {
        let cells = (0..<vaultCount).filter { isActive($0, in: checkRows, count: vaultCount) }
        return cells.sorted { a, b in
            let (ra, ca) = position(a, count: vaultCount)
            let (rb, cb) = position(b, count: vaultCount)
            if ca != cb { return ca < cb }
            return ca <= 3 ? ra < rb : ra > rb
        }
    }()

    static let checkOrderIndex: [Int: Int] = Dictionary(
        uniqueKeysWithValues: checkOrder.enumerated().map { ($1, $0) }
    )

    static func position(_ index: Int, count: Int) -> (row: Int, column: Int) {
        let row = index / 9
        if count == vaultCount && row == 8 {
            return (8, index - 72 + 1)
        }
        return (row, index % 9)
    }

    static func isActive(_ index: Int, in rows: [[Character]], count: Int) -> Bool {
        let (r, c) = position(index, count: count)
        return rows[r][c] == "#"
    }

    static func enterOffset(_ index: Int) -> TimeInterval {
        Double((index * 37) % 23) / 23.0 * 0.5
    }

    static func easeOutCubic(_ u: Double) -> Double {
        let x = min(1, max(0, u))
        return 1 - pow(1 - x, 3)
    }

    static func strongEaseOut(_ u: Double) -> Double {
        let x = min(1, max(0, u))
        return 1 - pow(1 - x, 4)
    }

    static func randomLitSet(seed: UInt64, count: Int, litCount: Int = 10) -> Set<Int> {
        var state = seed == 0 ? 0x9E37_79B9_7F4A_7C15 : seed
        var lit = Set<Int>()
        while lit.count < litCount {
            state ^= state >> 12
            state ^= state << 25
            state ^= state >> 27
            let val = state &* 2_685_821_657_736_338_717
            lit.insert(Int(val % UInt64(count)))
        }
        return lit
    }
}

// MARK: - Grid Mode

enum SealGridMode: Equatable {
    /// Welcome screen: the Squared `f` writes itself and fuses into bars.
    case welcomeF
    /// Searching / creating: 10 random cells flicker at ~11Hz.
    case flicker(count: Int)
    /// Open padlock (79 cells), optionally entering cell-by-cell.
    case openPadlock(animatedEntrance: Bool)
    /// Closed padlock (79 cells), optionally pulsing top-to-bottom.
    case closedPadlock(pulse: Bool)
    /// Interactive hold-to-seal padlock driven by `SealHoldController`.
    case sealPadlock
    /// Restored check (79 cells), blooming green in stroke order unless `animated` is false.
    case foundCheck(animated: Bool = true)
}

// MARK: - Hold-to-Seal Controller

/// Shared hold-to-seal state driven by both the 220pt padlock canvas and the
/// bottom `Hold to Seal` primary CTA. Uses a `CADisplayLink` only while active
/// so idle cost is zero and fill/drain run at native display refresh rate.
@MainActor
@Observable
final class SealHoldController {
    enum Source {
        case canvas
        case button
    }

    static let fillDuration: TimeInterval = 1.3
    static let drainDuration: TimeInterval = 0.22

    private(set) var isHolding = false
    private(set) var progress: Double = 0
    private(set) var isSealed = false
    private(set) var sealedAt: Date?
    private(set) var activeSource: Source?

    private var lastTimestamp: CFTimeInterval = 0
    private var drainFrom: Double = 0
    private var drainElapsed: TimeInterval = 0
    private var lastTickedRow: Int = -1
    private var onSealed: (() -> Void)?
    @ObservationIgnored private var link: DisplayLinkToken?

    func configure(onSealed: @escaping () -> Void) {
        self.onSealed = onSealed
    }

    func reset() {
        stopLink()
        isHolding = false
        progress = 0
        isSealed = false
        sealedAt = nil
        activeSource = nil
        lastTickedRow = -1
    }

    func beginHold(source: Source) {
        guard !isSealed, !isHolding else { return }
        isHolding = true
        activeSource = source
        lastTickedRow = Int(progress * 8) - 1
        HapticFeedback.impact(.light)
        startLinkIfNeeded()
    }

    func endHold() {
        guard isHolding else { return }
        isHolding = false
        activeSource = nil
        guard !isSealed else { return }
        drainFrom = progress
        drainElapsed = 0
        if progress > 0 {
            startLinkIfNeeded()
        } else {
            stopLink()
        }
    }

    /// Accessible one-tap completion for VoiceOver / Switch Control users.
    func completeImmediately() {
        guard !isSealed else { return }
        stopLink()
        isHolding = false
        activeSource = nil
        progress = 1
        finishSeal()
    }

    func stop() {
        stopLink()
        isHolding = false
        activeSource = nil
    }

    private func startLinkIfNeeded() {
        guard link == nil else { return }
        lastTimestamp = CACurrentMediaTime()
        link = DisplayLinkToken { [weak self] timestamp in
            self?.step(timestamp: timestamp)
        }
    }

    private func stopLink() {
        link?.invalidate()
        link = nil
    }

    private func step(timestamp: CFTimeInterval) {
        let dt = min(0.048, max(0, timestamp - lastTimestamp))
        lastTimestamp = timestamp

        if isHolding {
            progress = min(1, progress + dt / Self.fillDuration)
            let filledRow = Int(progress * 8)
            if filledRow > lastTickedRow && filledRow < 8 {
                lastTickedRow = filledRow
                HapticFeedback.selection()
            }
            if progress >= 1 {
                stopLink()
                isHolding = false
                activeSource = nil
                finishSeal()
            }
        } else {
            drainElapsed += dt
            let u = min(1, drainElapsed / Self.drainDuration)
            progress = drainFrom * (1 - SealCellPattern.easeOutCubic(u))
            if progress < 0.001 {
                progress = 0
                stopLink()
            }
        }
    }

    private func finishSeal() {
        isSealed = true
        sealedAt = Date()
        HapticFeedback.notification(.success)
        onSealed?()
    }
}

/// Main-actor `CADisplayLink` wrapper that tears itself down cleanly without a
/// retain cycle (CADisplayLink strongly retains its target).
@MainActor
private final class DisplayLinkToken {
    private final class Proxy: NSObject {
        weak var owner: DisplayLinkToken?
        @objc func handleFrame(_ link: CADisplayLink) {
            let ts = link.timestamp
            let alive = MainActor.assumeIsolated { () -> Bool in
                guard let owner else { return false }
                owner.onFrame(ts)
                return true
            }
            if !alive {
                link.invalidate()
            }
        }
    }

    private var displayLink: CADisplayLink?
    private let onFrame: (CFTimeInterval) -> Void

    init(onFrame: @escaping (CFTimeInterval) -> Void) {
        self.onFrame = onFrame
        let proxy = Proxy()
        proxy.owner = self
        let link = CADisplayLink(target: proxy, selector: #selector(Proxy.handleFrame(_:)))
        link.add(to: .main, forMode: .common)
        self.displayLink = link
    }

    func invalidate() {
        displayLink?.invalidate()
        displayLink = nil
    }
}

// MARK: - Tactile Ripple

private struct CellRipple {
    let gridX: Double
    let gridY: Double
    let startedAt: Date
    static let duration: TimeInterval = 0.28
}

// MARK: - Seal Cell Grid View

/// The centred 220pt interactive cell grid at the heart of Seal onboarding.
/// Every touch ripples additively through the cells; in `.sealPadlock` mode,
/// holding fills the open padlock from bottom to top and snaps the shackle shut.
struct SealCellGrid: View {
    let mode: SealGridMode
    var size: CGFloat = 220
    var interactive: Bool = true
    var holdController: SealHoldController? = nil

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.feltTheme) private var theme

    @State private var modeStartedAt = Date()
    @State private var ripples: [CellRipple] = []
    @State private var isAnimatingClock = false
    @State private var clockRunId = 0
    /// Captures the last flickering cells when transitioning `.flicker` -> `.foundCheck`
    /// so they decay smoothly over 180ms instead of hard-cutting to blank.
    @State private var decayFromLit: Set<Int> = []

    private static let padlockRestLevel = (0.55 - 0.2) / 0.8

    private var cellCount: Int {
        switch mode {
        case .welcomeF: SealCellPattern.fullCount
        case .flicker(let count): count
        default: SealCellPattern.vaultCount
        }
    }

    private var restAlpha: Double {
        switch mode {
        case .welcomeF:
            colorScheme == .dark ? 0.16 : 0.09
        case .flicker, .foundCheck:
            0.26
        case .openPadlock, .closedPadlock, .sealPadlock:
            0.20
        }
    }

    private var baseCellRatio: Double {
        switch mode {
        case .flicker, .foundCheck: 0.58
        default: 0.62
        }
    }

    private var isHoldingCanvas: Bool {
        guard case .sealPadlock = mode, let holdController else { return false }
        return holdController.isHolding
    }

    private var needsLiveClock: Bool {
        if isAnimatingClock { return true }
        if !ripples.isEmpty { return true }
        if case .flicker = mode { return true }
        if case .sealPadlock = mode, let hc = holdController {
            if hc.isHolding || hc.progress > 0 && !hc.isSealed { return true }
            if let sealedAt = hc.sealedAt, Date().timeIntervalSince(sealedAt) < 0.45 { return true }
        }
        return false
    }

    var body: some View {
        TimelineView(.animation(
            minimumInterval: timelineInterval,
            paused: !needsLiveClock
        )) { context in
            let now = context.date
            Canvas { canvas, area in
                drawGrid(in: canvas, size: area, now: now)
            }
            .scaleEffect(recoilScale(at: now))
        }
        .frame(width: size, height: size)
        .scaleEffect(!reduceMotion && isHoldingCanvas ? 0.97 : 1)
        .animation(
            (reduceMotion || holdController?.isSealed == true) ? nil : FeltMotion.press(isPressed: isHoldingCanvas),
            value: isHoldingCanvas
        )
        .contentShape(Rectangle())
        .overlay {
            if interactive {
                InstantTouchSurface(
                    onDown: { location in
                        if !reduceMotion {
                            spawnRipple(at: location)
                        }
                        if case .sealPadlock = mode, let holdController, !holdController.isSealed {
                            holdController.beginHold(source: .canvas)
                        } else {
                            HapticFeedback.impact(.light)
                        }
                    },
                    onUp: {
                        if case .sealPadlock = mode {
                            holdController?.endHold()
                        }
                    }
                )
            }
        }
        .onAppear {
            startModeAnimation(previous: nil)
        }
        .onChange(of: mode) { oldMode, _ in
            startModeAnimation(previous: oldMode)
        }
        .onChange(of: holdController?.isSealed ?? false) { _, sealed in
            if sealed && !reduceMotion {
                keepClockAlive(for: 0.42)
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(accessibilityText)
        .accessibilityAddTraits(mode == .sealPadlock ? .isButton : .isImage)
        .accessibilityAction(named: "Seal wallet") {
            if mode == .sealPadlock {
                holdController?.completeImmediately()
            }
        }
    }

    private var timelineInterval: TimeInterval? {
        if case .flicker = mode, ripples.isEmpty {
            return reduceMotion ? 0.45 : 0.09
        }
        return nil
    }

    private var accessibilityText: String {
        switch mode {
        case .welcomeF:
            "felt"
        case .flicker:
            "Working"
        case .openPadlock:
            "An open padlock"
        case .closedPadlock:
            "A closed padlock"
        case .sealPadlock:
            if holdController?.isSealed == true {
                "A closed padlock"
            } else {
                "An open padlock. Hold to seal your wallet"
            }
        case .foundCheck:
            "Wallet restored"
        }
    }

    // MARK: - Touch Ripple

    private func spawnRipple(at location: CGPoint) {
        let pitch = Double(size) / 9.0
        let gx = Double(location.x) / pitch - 0.5
        let gy = Double(location.y) / pitch - 0.5
        let now = Date()
        ripples = ripples.filter { now.timeIntervalSince($0.startedAt) < CellRipple.duration }
        ripples.append(CellRipple(gridX: gx, gridY: gy, startedAt: now))
        keepClockAlive(for: CellRipple.duration + 0.06)
    }

    // MARK: - Mode Clock

    private func startModeAnimation(previous: SealGridMode?) {
        let now = Date()
        if case .flicker(let prevCount) = previous, case .foundCheck(let animated) = mode, animated, !reduceMotion {
            let tick = UInt64(max(0, now.timeIntervalSinceReferenceDate * 11))
            decayFromLit = SealCellPattern.randomLitSet(seed: tick, count: prevCount)
        } else {
            decayFromLit = []
        }
        modeStartedAt = now
        guard !reduceMotion else {
            isAnimatingClock = false
            return
        }
        switch mode {
        case .welcomeF:
            // 0.38s + 13 * 0.028s + 0.20s + 0.26s = ~1.21s
            keepClockAlive(for: 1.35)
        case .openPadlock(let animated):
            if animated { keepClockAlive(for: 0.92) }
        case .closedPadlock(let pulse):
            if pulse { keepClockAlive(for: 1.45) }
        case .foundCheck(let animated):
            if animated {
                let total = 0.15 + Double(SealCellPattern.checkOrder.count) * 0.04 + 0.32
                keepClockAlive(for: total)
            }
        case .flicker, .sealPadlock:
            break
        }
    }

    private func keepClockAlive(for seconds: TimeInterval) {
        clockRunId += 1
        let thisRun = clockRunId
        isAnimatingClock = true
        Task { @MainActor in
            try? await Task.sleep(for: .seconds(seconds))
            guard clockRunId == thisRun else { return }
            let now = Date()
            ripples = ripples.filter { now.timeIntervalSince($0.startedAt) < CellRipple.duration }
            if ripples.isEmpty {
                isAnimatingClock = false
            }
        }
    }

    /// Single continuous recoil when the padlock snaps shut:
    /// `0.97 -> 1.035 -> 1.0` over `300ms` (no two-beat pause).
    private func recoilScale(at now: Date) -> CGFloat {
        guard !reduceMotion,
              case .sealPadlock = mode,
              let hc = holdController,
              hc.isSealed,
              let sealedAt = hc.sealedAt else {
            return 1
        }
        let elapsed = now.timeIntervalSince(sealedAt)
        let dur = 0.30
        guard elapsed >= 0, elapsed < dur else { return 1 }
        let u = elapsed / dur
        let peakAt = 0.36
        if u < peakAt {
            let t = SealCellPattern.strongEaseOut(u / peakAt)
            return CGFloat(0.97 + (1.035 - 0.97) * t)
        } else {
            let t = SealCellPattern.strongEaseOut((u - peakAt) / (1 - peakAt))
            return CGFloat(1.035 - 0.035 * t)
        }
    }

    // MARK: - Canvas Drawing

    private func drawGrid(in canvas: GraphicsContext, size area: CGSize, now: Date) {
        let count = cellCount
        let pitch = min(area.width, area.height) / 9.0
        let originX = (area.width - pitch * 9.0) / 2.0
        let originY = (area.height - pitch * 9.0) / 2.0
        let elapsed = max(0, now.timeIntervalSince(modeStartedAt))
        let rest = restAlpha

        // Precompute flicker set once per frame when in flicker mode.
        var flickerLit = Set<Int>()
        if case .flicker = mode {
            let rate = reduceMotion ? 2.2 : 11.1
            let tick = UInt64(max(0, now.timeIntervalSinceReferenceDate * rate))
            flickerLit = SealCellPattern.randomLitSet(seed: tick, count: count)
        }

        // Precompute active ripples.
        let activeRipples = ripples.compactMap { rp -> (Double, Double, Double, Double)? in
            let dt = now.timeIntervalSince(rp.startedAt)
            guard dt >= 0, dt < CellRipple.duration else { return nil }
            let u = dt / CellRipple.duration
            let ring = (dt * 1000.0) / 42.0
            let fade = 1.0 - SealCellPattern.easeOutCubic(u)
            return (rp.gridX, rp.gridY, ring, fade)
        }

        for index in 0..<count {
            let (row, col) = SealCellPattern.position(index, count: count)
            var vis = 1.0
            var lvl = 0.0
            var cellScale = baseCellRatio
            var green = 0.0

            switch mode {
            case .welcomeF:
                let inF = SealCellPattern.fOrderIndex[index]
                if reduceMotion {
                    vis = 1
                    if inF != nil {
                        lvl = 1
                        cellScale = 0.92
                    }
                } else {
                    vis = min(1, max(0, (elapsed - SealCellPattern.enterOffset(index) * 0.72) / 0.22))
                    if let order = inF {
                        let strokeAt = 0.38
                        let fuseAt = strokeAt + Double(SealCellPattern.fOrder.count) * 0.028 + 0.20
                        lvl = SealCellPattern.easeOutCubic((elapsed - strokeAt - Double(order) * 0.028) / 0.20)
                        let fuseU = SealCellPattern.easeOutCubic((elapsed - fuseAt) / 0.24)
                        cellScale = 0.62 + 0.30 * fuseU
                    }
                }

            case .flicker:
                lvl = flickerLit.contains(index) ? 1.0 : 0.0

            case .openPadlock(let animated):
                if animated && !reduceMotion {
                    vis = min(1, max(0, (elapsed - SealCellPattern.enterOffset(index)) / 0.26))
                }
                lvl = SealCellPattern.isActive(index, in: SealCellPattern.openLockRows, count: count)
                    ? Self.padlockRestLevel : 0

            case .closedPadlock(let pulse):
                let isLock = SealCellPattern.isActive(index, in: SealCellPattern.closedLockRows, count: count)
                if isLock {
                    if pulse && !reduceMotion {
                        let u = (elapsed - 0.16 - Double(row) * 0.035) / 0.85
                        let rise: Double
                        if u > 0 && u < 1 {
                            rise = u < 0.22
                                ? SealCellPattern.easeOutCubic(u / 0.22)
                                : 1 - SealCellPattern.easeOutCubic((u - 0.22) / 0.78)
                        } else {
                            rise = 0
                        }
                        lvl = Self.padlockRestLevel + (1 - Self.padlockRestLevel) * rise
                    } else {
                        lvl = Self.padlockRestLevel
                    }
                }

            case .sealPadlock:
                let isOpen = SealCellPattern.isActive(index, in: SealCellPattern.openLockRows, count: count)
                let isShut = SealCellPattern.isActive(index, in: SealCellPattern.closedLockRows, count: count)
                let p = holdController?.progress ?? 0
                let sealed = holdController?.isSealed ?? false
                if sealed {
                    let sealElapsed = holdController?.sealedAt.map { now.timeIntervalSince($0) } ?? 1
                    let u = reduceMotion ? 1.0 : SealCellPattern.easeOutCubic(sealElapsed / 0.22)
                    let from = isOpen ? 1.0 : 0.0
                    let to = isShut ? 1.0 : 0.0
                    lvl = from + (to - from) * u
                    cellScale = reduceMotion ? 0.62 : (0.70 - 0.08 * u)
                } else if isOpen {
                    let fillU = min(1, max(0, p * 8.0 - Double(7 - row)))
                    lvl = Self.padlockRestLevel + (1 - Self.padlockRestLevel) * fillU
                    cellScale = reduceMotion ? 0.62 : (0.62 + 0.08 * fillU)
                }

            case .foundCheck(let animated):
                if reduceMotion || !animated {
                    if SealCellPattern.checkOrderIndex[index] != nil {
                        green = 1
                        cellScale = baseCellRatio * 1.30
                    }
                } else {
                    if decayFromLit.contains(index) {
                        lvl = max(0, 1 - elapsed / 0.18)
                    }
                    if let order = SealCellPattern.checkOrderIndex[index] {
                        let u = min(1, max(0, (elapsed - 0.15 - Double(order) * 0.04) / 0.24))
                        let e = SealCellPattern.easeOutCubic(u)
                        green = e
                        cellScale = baseCellRatio * (1 + 0.30 * e)
                    }
                }
            }

            // Additive press ripple
            var fx = 0.0
            if !activeRipples.isEmpty {
                let dc = Double(col), dr = Double(row)
                for (px, py, ring, fade) in activeRipples {
                    let dist = hypot(dc - px, dr - py)
                    let band = max(0, 1 - abs(dist - ring) / 1.2)
                    fx += band * fade
                }
                fx = min(1, fx)
            }

            let side = pitch * CGFloat(cellScale * (1 - 0.14 * fx))
            let rect = CGRect(
                x: originX + (CGFloat(col) + 0.5) * pitch - side / 2,
                y: originY + (CGFloat(row) + 0.5) * pitch - side / 2,
                width: side,
                height: side
            )
            let alpha = vis * (rest + (1 - rest) * min(1, lvl + 0.45 * fx))

            if green < 1 {
                canvas.fill(theme.cell(in: rect), with: .color(.primary.opacity(alpha * (1 - green))))
            }
            if green > 0 {
                canvas.fill(theme.openCell(in: rect), with: .color(theme.found.opacity(vis * green)))
            }
        }
    }
}

// MARK: - Cell-Word & 12-Tile Seed Grid

/// A single seed word: 5 rounded vault cells when hidden, monospaced text when revealed.
/// While hidden, the real word string is never placed in the view tree (VoiceOver safe).
struct SealCellWord: View {
    let word: String
    let isShown: Bool
    var delay: TimeInterval = 0
    var instant: Bool = false

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var revealAnim: Animation? {
        if instant { return nil }
        if reduceMotion { return .easeOut(duration: 0.2) }
        return .timingCurve(0.23, 1, 0.32, 1, duration: 0.18).delay(delay)
    }

    private var cellsAnim: Animation? {
        if instant { return nil }
        if reduceMotion { return .easeOut(duration: 0.2) }
        return .timingCurve(0.23, 1, 0.32, 1, duration: 0.14).delay(delay)
    }

    var body: some View {
        ZStack(alignment: .leading) {
            HStack(spacing: 3) {
                ForEach(0..<5, id: \.self) { _ in
                    RoundedRectangle(cornerRadius: 2.5, style: .continuous)
                        .fill(Color.primary.opacity(0.20))
                        .frame(width: 9, height: 9)
                }
            }
            .opacity(isShown ? 0 : 1)
            .scaleEffect(isShown && !reduceMotion ? 0.9 : 1, anchor: .leading)
            .animation(cellsAnim, value: isShown)
            .accessibilityHidden(true)

            Text(isShown ? word : " ")
                .feltText(.monoBody)
                .fontWeight(.medium)
                .foregroundStyle(.primary)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
                .opacity(isShown ? 1 : 0)
                .blur(radius: isShown || reduceMotion || instant ? 0 : 2)
                .animation(revealAnim, value: isShown)
        }
        .frame(height: 22, alignment: .leading)
    }
}

/// Twelve tap-to-reveal tiles for Seal's seed backup step (3×4 grid).
struct SealSeedTilesGrid: View {
    let words: [String]
    let openIndex: Int?
    let allShown: Bool
    let seenIndices: Set<Int>
    let onTap: (Int) -> Void

    private let columns = Array(repeating: GridItem(.flexible(), spacing: 8), count: 3)

    var body: some View {
        LazyVGrid(columns: columns, spacing: 8) {
            ForEach(0..<12, id: \.self) { index in
                let shown = allShown || openIndex == index
                let word = index < words.count ? words[index] : ""
                let seen = seenIndices.contains(index)
                Button {
                    onTap(index)
                } label: {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("\(index + 1)")
                            .feltText(.monoCaption)
                            .foregroundStyle(seen ? Color.primary : Color.secondary)
                            .animation(.timingCurve(0.23, 1, 0.32, 1, duration: 0.18), value: seen)
                        SealCellWord(
                            word: word,
                            isShown: shown,
                            delay: allShown ? Double(index) * 0.015 : 0
                        )
                    }
                    .padding(.horizontal, 12)
                    .frame(maxWidth: .infinity, minHeight: 54, alignment: .leading)
                    .quietSurface(in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .contentShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                }
                .buttonStyle(PressableButtonStyle())
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(shown ? "Word \(index + 1), \(word)" : "Word \(index + 1), hidden")
                .accessibilityHint(shown ? "Double-tap to hide" : "Double-tap to reveal")
                .accessibilityIdentifier("onboarding-seed-tile-\(index + 1)")
            }
        }
    }
}

/// Twelve cell progress dots tracking how many seed words the user has viewed.
struct SealSeenCounter: View {
    let seenCount: Int
    var total: Int = 12

    var body: some View {
        HStack(spacing: 5) {
            ForEach(0..<total, id: \.self) { index in
                RoundedRectangle(cornerRadius: 2.2, style: .continuous)
                    .fill(index < seenCount ? Color.primary : Color.primary.opacity(0.16))
                    .frame(width: 8, height: 8)
                    .animation(.timingCurve(0.23, 1, 0.32, 1, duration: 0.18), value: seenCount)
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("\(seenCount) of \(total) words viewed")
    }
}

/// Twelve live-filled tiles for Seal's 12-word restore step. Single typed words
/// commit at 0ms (no keyboard lag); pasting all 12 uses a crisp 12ms stagger.
struct SealRestoreTilesGrid: View {
    let words: [String]
    let activeIndex: Int
    let isComplete: Bool
    var isReviewing: Bool = false
    let isBatchFill: Bool
    let onSelectSlot: (Int) -> Void

    private let columns = Array(repeating: GridItem(.flexible(), spacing: 8), count: 3)

    var body: some View {
        LazyVGrid(columns: columns, spacing: 8) {
            ForEach(0..<12, id: \.self) { index in
                let word = index < words.count ? words[index] : ""
                let isActive = !isComplete && !isReviewing && index == activeIndex
                let isFilled = !word.isEmpty && (index != activeIndex || isComplete || isReviewing)
                Button {
                    onSelectSlot(index)
                } label: {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("\(index + 1)")
                            .feltText(.monoCaption)
                            .foregroundStyle((isActive || isFilled) ? Color.primary : Color.secondary)
                        SealCellWord(
                            word: word,
                            isShown: isFilled,
                            delay: isBatchFill ? Double(index) * 0.012 : 0,
                            instant: !isBatchFill
                        )
                    }
                    .padding(.horizontal, 12)
                    .frame(maxWidth: .infinity, minHeight: 54, alignment: .leading)
                    .background(
                        isActive ? Color.primary.opacity(0.13) : Color.clear,
                        in: RoundedRectangle(cornerRadius: 12, style: .continuous)
                    )
                    .quietSurface(in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .contentShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                }
                .buttonStyle(.plain)
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(isFilled ? "Word \(index + 1), \(word)" : "Word \(index + 1), empty")
                .accessibilityHint("Double-tap to edit")
            }
        }
    }
}

// MARK: - Instant Touch Surface (0ms UIKit touch-down)

/// Fires `onDown` on frame 0 of `touchesBegan` with zero drag threshold and
/// zero bottom-edge pan delay, tracking one `UITouch` so extra fingers cannot
/// cancel an active hold.
struct InstantTouchSurface: UIViewRepresentable {
    let onDown: (CGPoint) -> Void
    let onUp: () -> Void

    func makeUIView(context: Context) -> TouchReportingView {
        let view = TouchReportingView()
        view.backgroundColor = .clear
        view.isMultipleTouchEnabled = true
        view.isAccessibilityElement = false
        view.onDown = onDown
        view.onUp = onUp
        return view
    }

    func updateUIView(_ view: TouchReportingView, context: Context) {
        view.onDown = onDown
        view.onUp = onUp
    }

    final class TouchReportingView: UIView {
        var onDown: ((CGPoint) -> Void)?
        var onUp: (() -> Void)?
        private weak var activeTouch: UITouch?

        override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
            guard activeTouch == nil, let touch = touches.first else { return }
            activeTouch = touch
            onDown?(touch.location(in: self))
        }

        override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {
            guard let activeTouch, touches.contains(activeTouch) else { return }
            self.activeTouch = nil
            onUp?()
        }

        override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {
            guard let activeTouch, touches.contains(activeTouch) else { return }
            self.activeTouch = nil
            onUp?()
        }
    }
}
