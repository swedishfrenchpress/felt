import SwiftUI
import VaultKit

/// The search for the vault's spend, as the vault's own card grown to fill the
/// screen (the Grown card): the vault's secrets flickering, large, then the
/// tries so far, this iPhone's measured speed and the average for the vault's
/// level. Nothing counts down. When the spend is found the nine light one by
/// one, the words become "Found it", and the card gives the screen back.
///
/// The cores, the 256-square ledger and the plain-word explanation sit behind
/// What's happening: turning it on mounts them without animating layout, raises
/// the grid and words together, and fades the boards and explanation up into
/// the room they leave. Turned off, they fade first, the grid settles back,
/// and the scroll room is released once the fade finishes.
/// Everything on it is the search's own count, from VaultKit.
struct VaultSearchView: View {
    let board: VaultSearchBoard
    /// Whether the found spend is shown yet: held back until the card has
    /// finished growing, so the moment it is found is never half seen.
    var revealsFound = true

    @AppStorage("vault.nerdMode") private var nerdOn = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var typeSize

    /// The card has grown into place.
    @State private var grown = false
    /// Nerd mode's two steps, kept apart so the boards never fade while the
    /// grid is still moving the other way.
    @State private var raised = false
    /// Keeps the boards and explanation mounted while shown or fading out so
    /// the scroll view has no blank space below the words when turned off.
    @State private var holdsBoards = false
    /// Tracks the scroll container's bottom inset outside any animation so
    /// toggling What's happening never animates layout padding during active hashing.
    @State private var bottomInsetTrimmed = false
    @State private var boardsShown = false
    @State private var nerdRun = 0
    /// The speed as shown: rounded, and changed at most once a second.
    @State private var shownRate: Double = 0
    @State private var rateShownAt: ContinuousClock.Instant?

    /// The grid at full size, and how small it gets for the boards.
    static let gridSize: CGFloat = 264
    private static let raisedScale: CGFloat = 0.6
    private var lift: CGFloat { Self.gridSize * (1 - Self.raisedScale) }
    /// Where the grid starts: the size and place of the protected vault's own
    /// padlock grid (`VaultReceiptGrid.size`, under the amount and its line),
    /// so it grows out of it.
    private static let startScale: CGFloat = VaultReceiptGrid.size / Self.gridSize
    private static let startOffset: CGFloat = 140

    private var isFound: Bool { board.isFound && revealsFound }

    var body: some View {
        ScrollView {
            VStack(spacing: 0) {
                SecretsGrid(found: isFound)
                    .frame(width: Self.gridSize, height: Self.gridSize)
                    // It is there within the first 160 ms, so it never
                    // ghosts over the card's own grid as that one fades.
                    .opacity(grown ? 1 : 0)
                    .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.labelOut, value: grown)
                    .scaleEffect(gridScale, anchor: .top)
                    .offset(y: grown || reduceMotion ? 0 : Self.startOffset)
                    .frame(maxWidth: .infinity)
                    .padding(.top, 8)
                    .accessibilityHidden(true)

                Group {
                    words
                        .padding(.top, 28)
                        .opacity(grown ? 1 : 0)
                        .offset(y: grown ? 0 : 10)
                        .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.labelIn, value: grown)

                    if holdsBoards {
                        boards
                            .padding(.top, 24)
                            .opacity(boardsShown ? 1 : 0)
                            .offset(y: boardsShown || reduceMotion ? 0 : 8)
                            .allowsHitTesting(boardsShown)
                            .accessibilityHidden(!boardsShown)
                    }
                }
                .offset(y: raised ? -lift : 0)
            }
            .padding(.horizontal, 24)
            // The rise is drawn, not laid out: take the same room off the
            // end without animating padding, so scrolling stops at the last line.
            .padding(.bottom, 24 - (bottomInsetTrimmed ? lift : 0))
        }
        // It scrolls whenever it is taller than the screen: on a small phone
        // with the boards shown, they run on under the bar.
        .scrollBounceBehavior(.basedOnSize)
        .accessibilityIdentifier("vault-search")
        .onAppear {
            holdsBoards = nerdOn
            raised = nerdOn
            bottomInsetTrimmed = nerdOn
            boardsShown = nerdOn
            withAnimation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.timelineArrival) { grown = true }
        }
        .onChange(of: nerdOn) { _, on in turnNerd(on) }
        .task(id: nerdRun) { await finishNerdTransition() }
        .onChange(of: board.triesPerSecond, initial: true) { _, rate in
            let now = ContinuousClock.now
            let ready = rateShownAt.map { $0.duration(to: now) >= .seconds(1) } ?? true
            guard shownRate == 0 || ready else { return }
            shownRate = rate.isFinite ? rate : 0
            rateShownAt = now
        }
    }

    private var gridScale: CGFloat {
        // Reduce Motion: no growing, only the fade.
        (grown || reduceMotion ? 1 : Self.startScale) * (raised ? Self.raisedScale : 1)
    }

    // MARK: What's happening

    private func turnNerd(_ on: Bool) {
        var still = Transaction()
        still.disablesAnimations = true
        if reduceMotion {
            // No movement: the grid and words take their place at once, and
            // only the boards fade.
            if on {
                nerdRun += 1
                let wasMounted = holdsBoards
                withTransaction(still) {
                    holdsBoards = true
                    raised = true
                    bottomInsetTrimmed = true
                }
                if wasMounted {
                    withAnimation(FeltMotion.reducedFade) { boardsShown = true }
                }
            } else {
                withAnimation(FeltMotion.reducedFade) { boardsShown = false }
                nerdRun += 1
            }
            return
        }
        if on {
            nerdRun += 1
            let wasMounted = holdsBoards
            withTransaction(still) {
                holdsBoards = true
                bottomInsetTrimmed = true
            }
            withAnimation(FeltMotion.nerdRaise) { raised = true }
            if wasMounted {
                // Reversing a fade-out mid-flight: retarget immediately with no stall.
                withAnimation(FeltMotion.nerdBoardsIn) { boardsShown = true }
            }
        } else {
            withAnimation(FeltMotion.nerdOut) { boardsShown = false }
            nerdRun += 1
        }
    }

    /// Completes the two-step transition: on, fades the newly mounted boards
    /// in after a single lead-in wait; off, settles the grid back once the
    /// boards have mostly faded and then releases the scroll room without
    /// animating layout.
    private func finishNerdTransition() async {
        guard nerdRun > 0 else { return }
        if nerdOn {
            guard !boardsShown else { return }
            try? await Task.sleep(for: reduceMotion ? .milliseconds(16) : FeltMotion.nerdBoardsLeadIn)
            guard !Task.isCancelled, nerdOn else { return }
            withAnimation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.nerdBoardsIn) {
                boardsShown = true
            }
            return
        }
        if reduceMotion {
            guard holdsBoards || raised || bottomInsetTrimmed else { return }
            try? await Task.sleep(for: .milliseconds(210))
            guard !Task.isCancelled, !nerdOn else { return }
            var still = Transaction()
            still.disablesAnimations = true
            withTransaction(still) {
                holdsBoards = false
                raised = false
                bottomInsetTrimmed = false
            }
            return
        }
        guard holdsBoards || raised || bottomInsetTrimmed else { return }
        try? await Task.sleep(for: .milliseconds(100))
        guard !Task.isCancelled, !nerdOn else { return }
        withAnimation(FeltMotion.nerdRaise) { raised = false }
        try? await Task.sleep(for: .milliseconds(60))
        guard !Task.isCancelled, !nerdOn else { return }
        var still = Transaction()
        still.disablesAnimations = true
        withTransaction(still) {
            holdsBoards = false
            bottomInsetTrimmed = false
        }
    }

    // MARK: Words

    /// The count, the speed and the average; "Found it" and what it took once
    /// found. Each pair is laid out together from the start, so nothing under
    /// them moves when one gives way to the other.
    private var words: some View {
        VStack(spacing: 8) {
            ZStack {
                Text(triesText)
                    .opacity(isFound ? 0 : 1)
                    .blur(radius: isFound && !reduceMotion ? 2 : 0)
                    .accessibilityHidden(isFound)
                Text("Found it")
                    .opacity(isFound ? 1 : 0)
                    .blur(radius: isFound || reduceMotion ? 0 : 2)
                    .accessibilityHidden(!isFound)
            }
            .feltText(.title)
            .monospacedDigit()

            ZStack {
                Text(rateText).foregroundStyle(.secondary)
                    .opacity(isFound ? 0 : 1)
                    .blur(radius: isFound && !reduceMotion ? 2 : 0)
                    .accessibilityHidden(isFound)
                Text("\(board.totalTries.millionsText) tries in \(Self.elapsed(board.totalElapsed, long: true))")
                    .foregroundStyle(.secondary)
                    .opacity(isFound ? 1 : 0)
                    .blur(radius: isFound || reduceMotion ? 0 : 2)
                    .accessibilityHidden(!isFound)
            }
            .feltText(.body)
            .monospacedDigit()

            // Reserve the longest line this screen can say, so crossing the
            // average or resuming never moves what is under it.
            ZStack {
                Text(Self.pastAverage).hidden()
                Text(statusLine)
                    .foregroundStyle(.secondary)
                    .contentTransition(.opacity)
                    .opacity(isFound ? 0 : 1)
                    .accessibilityHidden(isFound)
                    .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade, value: statusLine)
            }
            .feltText(.body)
            .monospacedDigit()
        }
        .multilineTextAlignment(.center)
        .fixedSize(horizontal: false, vertical: true)
        .frame(maxWidth: .infinity)
        .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade, value: isFound)
        // Read as one, and only the words that are showing.
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("vault-search-words")
    }

    private var triesText: String {
        board.totalTries < 1_000 ? "0 tries" : "\(board.totalTries.millionsText) tries"
    }

    /// This iPhone's own speed, as the search measures it.
    private var rateText: String {
        guard shownRate.isFinite, shownRate >= 1_000_000, shownRate < 1e15 else { return "Measuring the speed" }
        return "About \(Int((shownRate / 1_000_000).rounded()).formatted()) million tries a second"
    }

    /// The level's average, from VaultKit: never written into the words.
    private var averageText: String { UInt64(board.expectedTries).millionsText }

    private var statusLine: String {
        if Double(board.totalTries) > board.expectedTries { return Self.pastAverage }
        if board.resumedFrom > 0 {
            return "Resumed from \(board.resumedFrom.millionsText) tries. Keep felt open, or pause anytime."
        }
        return "About \(averageText) on average. Keep felt open, or pause anytime."
    }

    private static let pastAverage = "Taking longer than usual, every try has the same odds. Safe to pause."

    // MARK: Boards

    @ViewBuilder
    private var boards: some View {
        VStack(alignment: .leading, spacing: 0) {
            VaultTwoTierBoard(board: board, revealsFound: revealsFound)
            Text("Each square above is \(UInt64(board.expectedTries / 256).millionsText) tries (256 squares for the average). \(board.lanes.count) \(board.lanes.count == 1 ? "core feeds" : "cores feed") it below.")
                .feltText(.metadata)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.top, 12)
            SearchExplainer(expectedTries: board.expectedTries, coreCount: board.lanes.count)
                .equatable()
                .padding(.top, 28)
        }
    }

    // MARK: Time

    /// "0.41 s" under 10 s, "24 s" under a minute, "1:42" under an hour,
    /// "1:05:12" from an hour up; long form ("0.41 seconds", "24 seconds",
    /// "1m 42s", "1h 5m") for sentences.
    static func elapsed(_ value: TimeInterval, long: Bool = false) -> String {
        guard value.isFinite, value > 0 else {
            return seconds(0, long: long)
        }
        let rounded = Int(value.rounded())
        if rounded >= 3_600 {
            let hours = rounded / 3_600
            let minutes = (rounded % 3_600) / 60
            let rem = rounded % 60
            if long {
                if minutes == 0 {
                    return "\(hours) \(hours == 1 ? "hour" : "hours")"
                }
                return "\(hours)h \(minutes)m"
            }
            return "\(hours):\(String(format: "%02d:%02d", minutes, rem))"
        }
        if rounded >= 60 {
            let minutes = rounded / 60
            let rem = rounded % 60
            if long {
                return rem == 0
                    ? "\(minutes) \(minutes == 1 ? "minute" : "minutes")"
                    : "\(minutes)m \(rem)s"
            }
            return "\(minutes):\(String(format: "%02d", rem))"
        }
        return seconds(value, long: long)
    }

    /// "0.41 s" beside the tries; "0.41 seconds" in a sentence.
    static func seconds(_ value: TimeInterval, long: Bool = false) -> String {
        let clamped = value.isFinite && value > 0 ? value : 0
        let number = clamped < 10
            ? clamped.formatted(.number.precision(.fractionLength(2)).locale(Locale(identifier: "en_US_POSIX")))
            : "\(Int(clamped.rounded()))"
        return long ? "\(number) seconds" : "\(number) s"
    }
}

/// Static plain-word context under the live search boards. Conforms to
/// `Equatable` so 10 Hz search updates skip re-diffing the prose rows.
private struct SearchExplainer: View, Equatable {
    let expectedTries: Double
    let coreCount: Int

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            SectionHeader(title: "What's happening")
                .padding(.bottom, 18)
            VaultFactList(facts: VaultExplainer.searchFacts(expectedTries: expectedTries, coreCount: coreCount))
        }
        .accessibilityIdentifier("vault-search-explainer")
    }
}

/// Level 80 Two-Tier search board:
/// - Top tier: 32×8 = 256 rounded-cell macro ledger (each square = 1/256th of
///   the Level 80 average, about 14.5M tries). Passes
///   past 256 step up cleanly to a brighter pass without pretending to hit 100%.
/// - Bottom tier: compact per-core micro strip showing live 2^18-try piece
///   activity across every CPU core, plus the live measured try rate.
private struct VaultTwoTierBoard: View {
    private enum WinPhase: Equatable {
        case idle, dimming, waitingForBloom, blooming, settled
    }

    let board: VaultSearchBoard
    let revealsFound: Bool

    @Environment(\.feltTheme) private var theme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var typeSize
    @State private var winPhase: WinPhase = .idle
    @State private var phaseStartedAt: Date?
    @State private var winRun = 0

    private static let ledgerCols = 32
    private static let ledgerRows = 8
    private static let ledgerCount = ledgerCols * ledgerRows // 256
    private static let microCols = 42
    private static let microTrail = 8
    private static let dimDuration: TimeInterval = 0.2
    private var squareTries: Double { board.expectedTries / Double(Self.ledgerCount) }
    private static var bloomDelay: TimeInterval { SecretsGrid.bloomLength - 0.1 }

    private var isFound: Bool { board.isFound && revealsFound }
    private var isAnimating: Bool { winPhase == .dimming || winPhase == .blooming }
    private var exactSquares: Double { Double(board.totalTries) / squareTries }
    private var passIndex: Int { Int(floor(exactSquares / Double(Self.ledgerCount))) }
    private var completedSquares: Int { Int(floor(exactSquares)) }

    var body: some View {
        VStack(spacing: 14) {
            // Top tier: 256-square macro ledger
            VStack(alignment: .leading, spacing: 10) {
                headerRow(
                    title: "256-square ledger",
                    detail: passIndex == 0
                        ? "\(completedSquares.formatted()) of 256"
                        : "Pass \((passIndex + 1).formatted()) (\(completedSquares.formatted()))"
                )
                TimelineView(.animation(paused: !isAnimating)) { context in
                    let dim = dimProgress(at: context.date)
                    let win = winProgress(at: context.date)
                    Canvas { canvas, area in
                        drawLedger(in: canvas, area: area, dimProgress: dim, winProgress: win)
                    }
                }
                .frame(height: 82)
                .frame(maxWidth: .infinity)
            }
            .padding(14)
            .background(
                Color(.secondarySystemFill).opacity(0.45),
                in: RoundedRectangle(cornerRadius: 16, style: .continuous)
            )

            // Bottom tier: live per-core heartbeat strip
            VStack(alignment: .leading, spacing: 10) {
                headerRow(
                    title: "\(board.lanes.count) \(board.lanes.count == 1 ? "core" : "cores") live",
                    detail: speedText,
                    fadeDetailOnFound: true
                )
                TimelineView(.animation(paused: winPhase != .dimming)) { context in
                    let dim = dimProgress(at: context.date)
                    Canvas { canvas, area in
                        drawMicroCores(in: canvas, area: area, dimProgress: dim)
                    }
                }
                .frame(height: CGFloat(max(1, board.lanes.count)) * 8.5)
                .frame(maxWidth: .infinity)
            }
            .padding(14)
            .background(
                Color(.secondarySystemFill).opacity(0.45),
                in: RoundedRectangle(cornerRadius: 16, style: .continuous)
            )
        }
        .onAppear {
            if isFound { winPhase = .settled }
        }
        .onChange(of: isFound) { _, nowFound in
            winRun += 1
            guard nowFound else {
                winPhase = .idle
                phaseStartedAt = nil
                return
            }
            winPhase = .dimming
            phaseStartedAt = Date()
        }
        .task(id: winRun) {
            guard winRun > 0, isFound else { return }
            try? await Task.sleep(for: .seconds(Self.dimDuration))
            guard !Task.isCancelled else { return }
            if reduceMotion {
                winPhase = .settled
                phaseStartedAt = nil
                return
            }
            let wait = max(0, Self.bloomDelay - Self.dimDuration)
            if wait > 0 {
                winPhase = .waitingForBloom
                phaseStartedAt = nil
                try? await Task.sleep(for: .seconds(wait))
                guard !Task.isCancelled else { return }
            }
            winPhase = .blooming
            phaseStartedAt = Date()
            try? await Task.sleep(for: .seconds(SecretsGrid.bloom))
            guard !Task.isCancelled else { return }
            winPhase = .settled
            phaseStartedAt = nil
        }
    }

    private func dimProgress(at date: Date) -> Double {
        switch winPhase {
        case .idle:
            return 0
        case .dimming:
            guard let start = phaseStartedAt else { return 1 }
            let t = min(max(date.timeIntervalSince(start) / Self.dimDuration, 0), 1)
            return 1 - pow(1 - t, 4)
        case .waitingForBloom, .blooming, .settled:
            return 1
        }
    }

    private func winProgress(at date: Date) -> Double {
        if reduceMotion { return dimProgress(at: date) }
        switch winPhase {
        case .idle, .dimming, .waitingForBloom:
            return 0
        case .blooming:
            guard let start = phaseStartedAt else { return 1 }
            let t = min(max(date.timeIntervalSince(start) / SecretsGrid.bloom, 0), 1)
            return 1 - pow(1 - t, 4)
        case .settled:
            return 1
        }
    }

    @ViewBuilder
    private func headerRow(title: String, detail: String, fadeDetailOnFound: Bool = false) -> some View {
        let detailView = Text(detail)
            .feltText(.caption)
            .foregroundStyle(.secondary)
            .monospacedDigit()
            .contentTransition(fadeDetailOnFound ? .opacity : .identity)
            .animation(
                fadeDetailOnFound ? (reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade) : nil,
                value: isFound
            )
        if typeSize.isAccessibilitySize {
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .feltText(.overline)
                    .foregroundStyle(.secondary)
                detailView
            }
        } else {
            HStack(alignment: .firstTextBaseline) {
                Text(title)
                    .feltText(.overline)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                Spacer(minLength: 8)
                detailView
                    .lineLimit(1)
                    .layoutPriority(1)
            }
        }
    }

    private var speedText: String {
        if isFound { return "Found" }
        let rate = board.triesPerSecond
        guard rate.isFinite, rate >= 1_000 else { return "Starting…" }
        if rate >= 999_500 {
            let millions = rate / 1_000_000
            let format = millions < 10 ? "%.1f" : "%.0f"
            return "\(String(format: format, locale: Locale(identifier: "en_US_POSIX"), millions))M tries/s"
        }
        return "\(Int((rate / 1_000).rounded()))k tries/s"
    }

    private func drawLedger(in canvas: GraphicsContext, area: CGSize, dimProgress: Double, winProgress: Double) {
        let cols = Self.ledgerCols
        let rows = Self.ledgerRows
        let pitch = min(area.width / CGFloat(cols), area.height / CGFloat(rows))
        let cell = pitch * 0.65
        let originX = (area.width - pitch * CGFloat(cols)) / 2
        let originY = (area.height - pitch * CGFloat(rows)) / 2
        // One unit cell path translated per slot instead of rebuilding 256 Bezier paths each pass.
        let unitCell = theme.cell(in: CGRect(x: -cell / 2, y: -cell / 2, width: cell, height: cell))

        let inPass = exactSquares - Double(passIndex * Self.ledgerCount)
        let whole = Int(floor(inPass))
        let frac = inPass - Double(whole)
        let winIndex = min(Self.ledgerCount - 1, max(0, whole))

        for index in 0..<Self.ledgerCount {
            let row = index / cols
            let col = index % cols
            let cx = originX + (CGFloat(col) + 0.5) * pitch
            let cy = originY + (CGFloat(row) + 0.5) * pitch

            let liveAlpha: Double
            let foundAlpha: Double
            if passIndex == 0 {
                if index < whole {
                    liveAlpha = 0.62
                    foundAlpha = 0.34
                } else if index == whole {
                    liveAlpha = 0.25 + 0.65 * frac
                    foundAlpha = 0.4
                } else {
                    liveAlpha = 0.11
                    foundAlpha = 0.11
                }
            } else {
                if index < whole {
                    liveAlpha = 0.88
                    foundAlpha = 0.44
                } else if index == whole {
                    liveAlpha = 0.45 + 0.45 * frac
                    foundAlpha = 0.4
                } else {
                    liveAlpha = 0.34
                    foundAlpha = 0.34
                }
            }
            let alpha = liveAlpha + (foundAlpha - liveAlpha) * dimProgress

            if isFound, index == winIndex {
                if winProgress < 1 {
                    var cellCanvas = canvas
                    cellCanvas.translateBy(x: cx, y: cy)
                    cellCanvas.fill(unitCell, with: .color(.primary.opacity(alpha)))
                }
                if winProgress > 0 {
                    let grow = reduceMotion ? 0 : 1.5 * winProgress
                    let rect = CGRect(x: cx - cell / 2, y: cy - cell / 2, width: cell, height: cell)
                    canvas.fill(
                        theme.openCell(in: rect.insetBy(dx: -grow, dy: -grow)),
                        with: .color(theme.found.opacity(winProgress))
                    )
                }
                continue
            }

            var cellCanvas = canvas
            cellCanvas.translateBy(x: cx, y: cy)
            cellCanvas.fill(unitCell, with: .color(.primary.opacity(alpha)))
        }
    }

    private func drawMicroCores(in canvas: GraphicsContext, area: CGSize, dimProgress: Double) {
        let lanes = board.lanes
        guard !lanes.isEmpty else { return }
        let cols = Self.microCols
        let pitch = area.width / CGFloat(cols)
        let rowHeight = area.height / CGFloat(lanes.count)
        let cell = min(pitch * 0.62, rowHeight * 0.64)
        let unitCell = theme.cell(in: CGRect(x: -cell / 2, y: -cell / 2, width: cell, height: cell))

        for (laneIndex, done) in lanes.enumerated() {
            let pos = done % cols
            let cy = CGFloat(laneIndex) * rowHeight + rowHeight / 2
            for col in 0..<cols {
                let cx = CGFloat(col) * pitch + pitch / 2
                let liveAlpha: Double
                if done == 0 {
                    liveAlpha = 0.1
                } else if reduceMotion {
                    // Calm uniform active-core fill under Reduce Motion: no 10 Hz racing sweep.
                    liveAlpha = 0.34
                } else {
                    // Continuous trailing comet modulo `cols`, clamped to visited columns on pass 1.
                    let dist = (pos - col + cols) % cols
                    if dist == 0 {
                        liveAlpha = 0.9
                    } else if dist <= done && dist < Self.microTrail {
                        let fade = 1.0 - Double(dist) / Double(Self.microTrail)
                        liveAlpha = 0.14 + 0.44 * fade * fade
                    } else {
                        liveAlpha = 0.1
                    }
                }
                let foundAlpha = board.foundBy == laneIndex && col == pos ? 0.85 : 0.18
                let alpha = liveAlpha + (foundAlpha - liveAlpha) * dimProgress
                var cellCanvas = canvas
                cellCanvas.translateBy(x: cx, y: cy)
                cellCanvas.fill(unitCell, with: .color(.primary.opacity(alpha)))
            }
        }
    }
}
