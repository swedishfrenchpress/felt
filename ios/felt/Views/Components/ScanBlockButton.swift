import SwiftUI

/// Scan on the Send to sheet: a glass block the address field's height, set
/// beside it, with a small QR of the padlock grid's cells on its face. Now and
/// then the waiting block's liquid line passes up through it, lighting the
/// cells it crosses (in the Tulip theme, the bud's pink). The user picked it (Beside) from four directions
/// prototyped side by side in `dev/prototypes/send-scan`.
struct ScanBlockButton: View {
    let action: () -> Void

    /// The field's height at one line of body text: 16 pt padding either side.
    @ScaledMetric(relativeTo: .body) private var side: CGFloat = 54

    var body: some View {
        Button(action: action) {
            ScanBlockFace(side: side)
        }
        .buttonStyle(PressableButtonStyle())
        .accessibilityLabel("Scan QR code")
        .accessibilityHint("Opens the QR scanner")
    }
}

/// The block itself: the block card's glass (`secondarySystemFill` frame with
/// corners at 22%, a face inset 12.5%), and the mark drawn on its face.
private struct ScanBlockFace: View {
    let side: CGFloat

    var body: some View {
        let corner = side * 0.22
        let inset = side * 0.125
        ZStack {
            RoundedRectangle(cornerRadius: corner, style: .continuous)
                .fill(Color(.secondarySystemFill))
                .overlay {
                    RoundedRectangle(cornerRadius: corner, style: .continuous)
                        .strokeBorder(Color.primary.opacity(0.08), lineWidth: 1)
                }
            ScanMark()
                .background(Color(.secondarySystemFill))
                .clipShape(RoundedRectangle(cornerRadius: corner * 0.6, style: .continuous))
                .padding(inset)
        }
        .frame(width: side, height: side)
        .accessibilityHidden(true)
    }
}

/// A nine by nine QR: three finders and a little data. The cells search in as
/// the vault's secrets do, then the liquid's lit line rises through them once
/// every few seconds. Reduce Motion: the mark stands still.
private struct ScanMark: View {
    static let rows = [
        "FFF.#.FFF",
        "FFF.#.FFF",
        "FFF.#.FFF",
        "....#....",
        "..##.####",
        "....###..",
        "FFF....#.",
        "FFF...#.#",
        "FFF.##.#.",
    ]
    static let count = 9

    /// When the first rise starts, how often it comes back, and how long it takes.
    static let firstRise: TimeInterval = 0.9
    static let period: TimeInterval = 5.2
    static let riseDuration: TimeInterval = 1.1

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.feltTheme) private var theme
    @State private var start = Date()
    /// Whether anything is moving: the cells settling, then each rise. Between
    /// rises the mark stands still and is not redrawn.
    @State private var moving = true

    /// Each cell's moment to stop searching and settle, from a fixed seed so
    /// the mark comes in the same way every time.
    private static let settle: [Double] = {
        var seed: UInt64 = 23
        return (0..<(count * count)).map { _ in
            seed = seed &* 6364136223846793005 &+ 1442695040888963407
            return 0.08 + Double(seed >> 40) / Double(1 << 24) * 0.42
        }
    }()

    var body: some View {
        TimelineView(.animation(paused: reduceMotion || !moving)) { context in
            let elapsed = reduceMotion ? .infinity : context.date.timeIntervalSince(start)
            Canvas { canvas, size in
                draw(in: &canvas, size: size, elapsed: elapsed)
            }
        }
        .task(id: reduceMotion) { await runClock() }
    }

    /// Runs the clock from the first frame to the end of the first rise, then
    /// only for each rise after it. Times are read from `start`, so a late
    /// wake never drifts the rises the drawing expects.
    private func runClock() async {
        guard !reduceMotion else { return }
        var rise = Self.firstRise
        while !Task.isCancelled {
            moving = true
            // A little past the rise, so the last frame drawn is the still mark.
            guard await sleep(until: rise + Self.riseDuration + 0.05) else { return }
            moving = false
            rise += Self.period
            guard await sleep(until: rise - 0.02) else { return }
        }
    }

    /// Sleeps until `offset` seconds after `start`. False once cancelled.
    private func sleep(until offset: TimeInterval) async -> Bool {
        let wait = start.addingTimeInterval(offset).timeIntervalSinceNow
        if wait > 0 { try? await Task.sleep(for: .seconds(wait)) }
        return !Task.isCancelled
    }

    private func draw(in canvas: inout GraphicsContext, size: CGSize, elapsed t: TimeInterval) {
        let face = min(size.width, size.height)
        let margin = face * 0.123
        let pitch = (face - 2 * margin) / CGFloat(Self.count)
        let cell = pitch * 0.66

        // The liquid's surface: below the face at rest, rising during a pass.
        let surface: CGFloat
        if t.isFinite, t > Self.firstRise {
            let progress = (t - Self.firstRise).truncatingRemainder(dividingBy: Self.period) / Self.riseDuration
            surface = progress <= 1 ? face + 2 - CGFloat(Self.easeInOut(progress)) * (face + 14) : .infinity
        } else {
            surface = .infinity
        }
        let depth = face * 0.35

        for (row, line) in Self.rows.enumerated() {
            for (column, mark) in line.enumerated() {
                let on = mark != "."
                var alpha: Double = mark == "F" ? 0.9 : on ? 0.55 : 0.1
                if t < Self.settle[row * Self.count + column] {
                    alpha = Self.searching(column, row, t) ? 0.5 : 0.08
                }
                let centre = margin + (CGFloat(row) + 0.5) * pitch
                let distance = centre - surface
                if distance > -pitch, distance < depth {
                    let lit = exp(-pow(Double(distance / (pitch * 1.6)), 2))
                    alpha = on ? alpha + (1 - alpha) * lit : alpha + lit * 0.2
                }
                let rect = CGRect(
                    x: margin + CGFloat(column) * pitch + (pitch - cell) / 2,
                    y: margin + CGFloat(row) * pitch + (pitch - cell) / 2,
                    width: cell, height: cell
                )
                canvas.fill(
                    Path(roundedRect: rect, cornerRadius: cell * 0.28),
                    with: .color(.primary.opacity(alpha))
                )
            }
        }

        // The block card's liquid: ink at 34% fading out below a lit line (the
        // bud's pink at 50%, in the Tulip theme).
        let liquid: Color = theme == .tulip ? Tulip.petal : .primary
        let strength = theme == .tulip ? 0.5 : 0.34
        guard surface < face else { return }
        let top = max(surface, 0)
        let bottom = min(face, surface + depth)
        canvas.fill(
            Path(CGRect(x: 0, y: top, width: face, height: bottom - top)),
            with: .linearGradient(
                Gradient(colors: [liquid.opacity(strength), liquid.opacity(0)]),
                startPoint: CGPoint(x: 0, y: surface),
                endPoint: CGPoint(x: 0, y: surface + depth)
            )
        )
        if surface > 0 {
            canvas.fill(
                Path(CGRect(x: 0, y: surface, width: face, height: 1.5)),
                with: .color(.white.opacity(colorScheme == .dark ? 0.5 : 0.7))
            )
        }
    }

    /// About one cell in eleven lit at a time, changing every 120 ms.
    private static func searching(_ column: Int, _ row: Int, _ t: TimeInterval) -> Bool {
        let frame = Int(t / 0.12)
        let hash = UInt32(truncatingIfNeeded: (column &* 73_856_093) ^ (row &* 19_349_663) ^ (frame &* 83_492_791))
        return hash % 100 < 9
    }

    private static func easeInOut(_ x: Double) -> Double {
        x < 0.5 ? 4 * x * x * x : 1 - pow(-2 * x + 2, 3) / 2
    }
}

#Preview {
    HStack(alignment: .top, spacing: 8) {
        RoundedRectangle(cornerRadius: 12).fill(Color(.secondarySystemFill)).frame(height: 54)
        ScanBlockButton {}
    }
    .padding()
}
