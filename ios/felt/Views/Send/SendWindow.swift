import SwiftUI

/// The Send tab's picture: felt's glass block with the camera live in its
/// face, the mirror of the Receive tab's code. Where Receive shows a code to
/// be read, Send looks for one.
///
/// It has four faces. Live, the camera. With no camera to show (access off, a
/// UI test), a code not yet read, drawn. Read, the address's own code in the
/// padlock grid's cells, searching for a moment and then settled. And as the
/// recipient's mark, beside the address on the page that follows: nine cells
/// by nine, the address's own. The block is the same one throughout, drawn at
/// one size; the page shrinks it into the mark by scale alone
/// (`FeltMotion.markCarry`), so it is never laid out or drawn again on the way.
///
/// The user picked the live camera (Window) and the mark it becomes (Mark)
/// from directions prototyped in `dev/prototypes/send-address-first`.
struct SendWindow<Camera: View>: View {
    let face: SendWindowFace
    let side: CGFloat
    /// The live preview. The caller owns the camera, and gives it only while
    /// the face is `.camera`.
    @ViewBuilder var camera: () -> Camera

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        // The block card's glass: a frame with corners at 22% and a 1 pt edge
        // at 8% ink, and a face inset 12.5% with corners at 60% of the frame's.
        let corner = side * 0.22
        let inset = side * 0.125
        ZStack {
            // The page's own colour under the glass. The fill is see-through,
            // and the block grows back over a page that is still leaving: on
            // its own it showed the amount through itself for a moment. With
            // this under it the block is solid, and looks the same at rest.
            RoundedRectangle(cornerRadius: corner, style: .continuous)
                .fill(Color(.systemBackground))
            RoundedRectangle(cornerRadius: corner, style: .continuous)
                .fill(Color(.secondarySystemFill))
                .overlay {
                    RoundedRectangle(cornerRadius: corner, style: .continuous)
                        .strokeBorder(Color.primary.opacity(0.08), lineWidth: 1)
                }
            ZStack {
                Color(.secondarySystemFill)
                switch face {
                case .camera:
                    camera()
                        .transition(.opacity)
                case .unread:
                    UnreadCode()
                        .transition(.opacity)
                case .code(let address):
                    ReadCode(address: address)
                        .transition(.opacity)
                case .mark(let address):
                    RecipientMark(address: address)
                        .transition(.opacity)
                }
            }
            .clipShape(RoundedRectangle(cornerRadius: corner * 0.6, style: .continuous))
            .padding(inset)
            // The camera gives way to the code, and the code to the mark, by
            // opacity where they stand. Nothing moves, so Reduce Motion keeps it.
            .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade, value: face)
        }
        .frame(width: side, height: side)
        .accessibilityElement()
        .accessibilityLabel(label)
    }

    private var label: String {
        switch face {
        case .camera: "Camera, looking for a Bitcoin address"
        case .unread: "A code not yet read"
        case .code, .mark: "The recipient's code"
        }
    }
}

/// What the Send tab's block shows.
enum SendWindowFace: Equatable {
    /// The camera, live, looking for a code.
    case camera
    /// A code not yet read, drawn.
    case unread
    /// The address just read, as its own code.
    case code(String)
    /// The recipient's small mark.
    case mark(String)
}

extension SendWindow where Camera == EmptyView {
    /// The block with nothing live in it: a drawn face only.
    init(face: SendWindowFace, side: CGFloat) {
        self.init(face: face, side: side) { EmptyView() }
    }
}

// MARK: - A code not yet read

/// Twenty-one cells by twenty-one. The three corners a code always has are
/// there; the rest is unknown and stays dim. It stands still: it is only shown
/// where there is no camera to show, and a picture standing in for one has
/// nothing to wait for.
private struct UnreadCode: View {
    static let count = 21

    @Environment(\.feltTheme) private var theme

    var body: some View {
        Canvas { canvas, size in
            let face = min(size.width, size.height)
            let margin = face * 0.06
            let pitch = (face - 2 * margin) / CGFloat(Self.count)
            let cell = pitch * 0.62
            for row in 0..<Self.count {
                for column in 0..<Self.count {
                    let alpha: Double = switch CodeShape.corner(row: row, column: column, count: Self.count) {
                    case .ink: 0.5
                    case .gap: 0.05
                    case .none: 0.12
                    }
                    let rect = CGRect(
                        x: margin + CGFloat(column) * pitch + (pitch - cell) / 2,
                        y: margin + CGFloat(row) * pitch + (pitch - cell) / 2,
                        width: cell, height: cell
                    )
                    canvas.fill(theme.cell(in: rect), with: .color(.primary.opacity(alpha)))
                }
            }
        }
    }
}

/// The corner squares every code has: a ring of seven cells round a block of
/// three, with a clear cell between and around them.
private enum CodeShape {
    enum Corner { case ink, gap, none }

    static func corner(row: Int, column: Int, count: Int) -> Corner {
        for (top, left) in [(0, 0), (0, count - 7), (count - 7, 0)] {
            let r = row - top, c = column - left
            guard r >= -1, r <= 7, c >= -1, c <= 7 else { continue }
            let ring = max(abs(r - 3), abs(c - 3))
            if ring == 3 || ring <= 1 { return .ink }
            return .gap
        }
        return .none
    }
}

// MARK: - The address just read

/// The address's own code, in cells. Its cells search for a moment, as the
/// vault's secrets do while the phone works, and settle one by one into the
/// code; the corners come in together. The clock runs only until the last
/// cell has settled. Reduce Motion: the code is simply there.
private struct ReadCode: View {
    let address: String

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.feltTheme) private var theme
    @State private var start = Date()
    @State private var moving = true

    private static var length: TimeInterval { FeltMotion.codeSettleSpread + FeltMotion.codeSettleCell + 0.1 }

    var body: some View {
        let code = RecipientCode.code(for: address)
        TimelineView(.animation(paused: reduceMotion || !moving)) { context in
            let elapsed = reduceMotion ? .infinity : context.date.timeIntervalSince(start)
            Canvas { canvas, size in
                guard let code else { return }
                draw(code, in: &canvas, size: size, elapsed: elapsed)
            }
        }
        .task {
            guard !reduceMotion else { return }
            try? await Task.sleep(for: .seconds(Self.length))
            moving = false
        }
    }

    private func draw(_ code: QRCode, in canvas: inout GraphicsContext, size: CGSize, elapsed t: TimeInterval) {
        let face = min(size.width, size.height)
        let margin = face * 0.06
        let border = QRCode.border
        let count = code.symbolSize
        let pitch = (face - 2 * margin) / CGFloat(count)
        let cell = pitch * 0.62
        // Under Reduce Motion the time is infinite: nothing searches.
        let frame = t.isFinite ? Int(max(0, t) / 0.072) : 0
        for row in 0..<count {
            for column in 0..<count {
                let r = row + border, c = column + border
                let dark = code.isDark(row: r, column: c)
                let finder = code.isFinder(row: r, column: c)
                let settled = dark ? (finder ? 0.92 : 0.62) : 0.1
                var alpha: Double
                if finder {
                    alpha = settled * min(1, max(0.25, t / 0.2))
                } else {
                    let wait = Self.wait(row: row, column: column)
                    if t < wait {
                        alpha = Self.searching(column, row, frame) ? 0.5 : 0.08
                    } else {
                        alpha = settled * min(1, 0.4 + (t - wait) / FeltMotion.codeSettleCell * 0.6)
                    }
                }
                let rect = CGRect(
                    x: margin + CGFloat(column) * pitch + (pitch - cell) / 2,
                    y: margin + CGFloat(row) * pitch + (pitch - cell) / 2,
                    width: cell, height: cell
                )
                canvas.fill(theme.cell(in: rect), with: .color(.primary.opacity(alpha)))
            }
        }
    }

    /// When a cell stops searching: its own moment within the spread, the
    /// same every time.
    private static func wait(row: Int, column: Int) -> TimeInterval {
        let hash = UInt32(truncatingIfNeeded: (column &* 2_654_435_761) ^ (row &* 40_503))
        return 0.06 + Double(hash % 1000) / 1000 * FeltMotion.codeSettleSpread
    }

    /// About one cell in eleven lit at a time, a different few each frame.
    private static func searching(_ column: Int, _ row: Int, _ frame: Int) -> Bool {
        let hash = UInt32(truncatingIfNeeded: (column &* 73_856_093) ^ (row &* 19_349_663) ^ (frame &* 83_492_791))
        return hash % 100 < 9
    }
}

// MARK: - The recipient's mark

/// The block at the size of a line of text: nine cells by nine, three corners
/// and a little data, drawn from the address so the same address always wears
/// the same mark. It is a mark, not a code: it cannot be scanned.
private struct RecipientMark: View {
    let address: String
    @Environment(\.feltTheme) private var theme

    var body: some View {
        let cells = RecipientCode.mark(for: address)
        Canvas { canvas, size in
            let face = min(size.width, size.height)
            let margin = face * 0.09
            let pitch = (face - 2 * margin) / CGFloat(RecipientCode.markSide)
            let cell = pitch * 0.66
            for row in 0..<RecipientCode.markSide {
                for column in 0..<RecipientCode.markSide {
                    let alpha: Double = switch cells[row * RecipientCode.markSide + column] {
                    case .corner: 0.9
                    case .on: 0.55
                    case .off: 0.1
                    }
                    let rect = CGRect(
                        x: margin + CGFloat(column) * pitch + (pitch - cell) / 2,
                        y: margin + CGFloat(row) * pitch + (pitch - cell) / 2,
                        width: cell, height: cell
                    )
                    canvas.fill(theme.cell(in: rect), with: .color(.primary.opacity(alpha)))
                }
            }
        }
    }
}

/// What the block draws for an address: its code, and the small mark.
enum RecipientCode {
    enum MarkCell: Equatable { case corner, on, off }

    static let markSide = 9

    private nonisolated(unsafe) static let codes: NSCache<NSString, QRCode> = {
        let cache = NSCache<NSString, QRCode>()
        cache.countLimit = 8
        return cache
    }()

    /// The address's code, as the Receive tab would draw it for the same address.
    static func code(for address: String) -> QRCode? {
        let key = address as NSString
        if let cached = codes.object(forKey: key) { return cached }
        guard let image = QRCodeView.generateQRImage(from: address)?.cgImage,
              let code = QRCode(image) else { return nil }
        codes.setObject(code, forKey: key)
        return code
    }

    /// The mark's cells, row by row: three 3 by 3 corners with a clear cell
    /// beside them, and the rest set by the address. The same address gives
    /// the same cells on every launch and every phone.
    static func mark(for address: String) -> [MarkCell] {
        // FNV-1a, then a xorshift: `Hasher` is seeded anew each launch.
        var state: UInt64 = 0xcbf2_9ce4_8422_2325
        for byte in address.utf8 {
            state = (state ^ UInt64(byte)) &* 0x0000_0100_0000_01b3
        }
        if state == 0 { state = 0x9e37_79b9_7f4a_7c15 }
        func next() -> Bool {
            state ^= state << 13
            state ^= state >> 7
            state ^= state << 17
            return state & 1 == 1
        }
        let n = markSide
        return (0..<(n * n)).map { index in
            let row = index / n, column = index % n
            let corner = (row < 3 && column < 3) || (row < 3 && column > n - 4) || (row > n - 4 && column < 3)
            if corner { return .corner }
            let beside = (row < 4 && column < 4) || (row < 4 && column > n - 5) || (row > n - 5 && column < 4)
            if beside { return .off }
            return next() ? .on : .off
        }
    }
}

#Preview {
    VStack(spacing: 24) {
        SendWindow(face: .unread, side: 264)
        HStack(spacing: 16) {
            SendWindow(face: .code("bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq"), side: 120)
            SendWindow(face: .mark("bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq"), side: 44)
        }
    }
    .padding()
}
