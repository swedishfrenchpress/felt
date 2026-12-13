import SwiftUI

/// The picture on a vault move's receipt, where an ordinary receipt shows
/// its block card: the vault's 79 secrets with its padlock drawn in them, as
/// the vault screen draws the vault. Shut on the move in. Open on the move
/// out, with nine secrets green for the nine that opened it.
///
/// It comes in once each time the receipt opens, as the screen settles: the
/// padlock lights row by row, 40 ms apart as the guarding grid lights its
/// padlock, each cell fading in and growing from 90% over 220 ms on the
/// app's strong ease-out; on the move out the nine then turn green, 45 ms
/// apart, growing to 115% as the search's found nine do. While the payment
/// waits for its block the padlock is a tone dimmer, and it brightens over
/// 300 ms (`blockTopUp`) when the block comes. Reduce Motion: the grid fades
/// in whole over 200 ms, and the padlock brightens with a plain fade.
struct VaultReceiptGrid: View {
    /// The move out: the padlock open and the nine lit.
    let open: Bool
    /// Its block has come.
    let settled: Bool
    /// Plays the row-by-row entrance on appear. Pass `false` for already-locked
    /// status views (such as the Protected vault) that should open calm at rest.
    var animateEntrance: Bool = true

    @State private var appeared: Date?
    /// When the block came while the receipt was open.
    @State private var settledAt: Date?
    @State private var animating = false
    /// Which run of the clock is the latest, so an earlier one ending never stops it.
    @State private var run = 0
    @State private var faded = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.feltTheme) private var theme

    static let size: CGFloat = 176
    static let rest = 0.14
    /// Nine secrets clear of the open padlock, spread over the grid.
    static let found: [Int] = [0, 7, 17, 18, 30, 35, 72, 75, 78]

    /// The screen's own push comes first: lit while it moves, the first rows
    /// would be missed.
    static let lead: TimeInterval = 0.3
    static let rowStagger: TimeInterval = CheckGrid.strokeStagger
    static let cellLength: TimeInterval = 0.22
    static let foundStart: TimeInterval = lead + 8 * rowStagger
    static let settleLength: TimeInterval = CheckGrid.topUpLength
    static var length: TimeInterval {
        foundStart + Double(found.count - 1) * FeltMotion.blockCascade + cellLength
    }

    /// Exact entrance duration for the grid's direction: closed padlocks end on
    /// row 7 without running the 9-cell found cascade clock.
    static func entranceLength(open: Bool) -> TimeInterval {
        open ? length : lead + 7 * rowStagger + cellLength
    }

    var body: some View {
        TimelineView(.animation(paused: !animating)) { context in
            Canvas { canvas, area in
                let pitch = min(area.width, area.height) / 9
                let cell = pitch * 0.62
                let origin = CGPoint(x: (area.width - pitch * 9) / 2, y: (area.height - pitch * 9) / 2)
                let rows = open ? PadlockGrid.openRows : PadlockGrid.closedRows
                let lockInk = ink(at: context.date)
                func rect(_ index: Int, scale: Double) -> CGRect {
                    let (row, column) = VaultGuardGridPosition.of(index)
                    let side = cell * scale
                    return CGRect(
                        x: origin.x + (CGFloat(column) + 0.5) * pitch - side / 2,
                        y: origin.y + (CGFloat(row) + 0.5) * pitch - side / 2,
                        width: side, height: side
                    )
                }
                for index in 0..<SecretsGrid.count {
                    canvas.fill(theme.cell(in: rect(index, scale: 1)), with: .color(.primary.opacity(Self.rest)))
                    let (row, column) = VaultGuardGridPosition.of(index)
                    guard Array(rows[row])[column] == "#" else { continue }
                    let u = progress(Self.lead + Double(row) * Self.rowStagger, at: context.date)
                    guard u > 0 else { continue }
                    canvas.fill(theme.cell(in: rect(index, scale: 0.9 + 0.1 * u)),
                                with: .color(.primary.opacity(lockInk * u)))
                }
                guard open else { return }
                for (turn, index) in Self.found.enumerated() {
                    let u = progress(Self.foundStart + Double(turn) * FeltMotion.blockCascade, at: context.date)
                    guard u > 0 else { continue }
                    canvas.fill(theme.openCell(in: rect(index, scale: 1 + 0.15 * u)),
                                with: .color(theme.found.opacity(u)))
                }
            }
        }
        .frame(width: Self.size, height: Self.size)
        .opacity(reduceMotion && animateEntrance && !faded ? 0 : 1)
        .onAppear {
            guard animateEntrance else {
                faded = true
                return
            }
            guard !reduceMotion else {
                withAnimation(FeltMotion.reducedFade) { faded = true }
                return
            }
            appeared = Date()
            runClock(for: Self.entranceLength(open: open) + 0.1)
        }
        .onChange(of: settled) { _, isSettled in
            guard isSettled else { settledAt = nil; return }
            settledAt = Date()
            runClock(for: (reduceMotion ? 0.2 : Self.settleLength) + 0.1)
        }
        .accessibilityHidden(true)
    }

    /// The padlock's ink: a tone dimmer while the payment waits, brightening
    /// when its block comes while the receipt is open.
    private func ink(at now: Date) -> Double {
        let dim = CheckGrid.lit
        guard settled else { return dim }
        guard let settledAt else { return 1 }
        let since = now.timeIntervalSince(settledAt)
        let u = reduceMotion
            ? min(1, max(0, since / 0.2))
            : CheckGrid.strongEaseOut(min(1, max(0, since / Self.settleLength)))
        return dim + (1 - dim) * u
    }

    /// 0 to 1 for a cell that starts lighting this long after the receipt opened.
    private func progress(_ start: TimeInterval, at now: Date) -> Double {
        guard !reduceMotion, animateEntrance else { return 1 }
        // Before the first frame, nothing is lit yet.
        guard let appeared else { return 0 }
        let u = min(1, max(0, (now.timeIntervalSince(appeared) - start) / Self.cellLength))
        return CheckGrid.strongEaseOut(u)
    }

    /// Runs the clock for an entrance or a landing, then stops it: nothing
    /// moves between them.
    private func runClock(for seconds: TimeInterval) {
        run += 1
        let this = run
        animating = true
        Task { @MainActor in
            try? await Task.sleep(for: .seconds(seconds))
            if run == this { animating = false }
        }
    }
}
