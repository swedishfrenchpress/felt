import SwiftUI

/// felt's cells, as the vault's grid draws them: rounded squares 62% of the
/// pitch, corners at 28% of the cell. The count is drawn in them in green,
/// each lit cell grown 1.3 times, as the sent screen's check grid lights its
/// check (DESIGN.md, The check grid).
struct CountGrid: View {
    enum Face {
        /// The vault's 79: nine rows of nine, the last row of seven centred,
        /// with the digit in columns 2 to 6, rows 1 to 7.
        case vault
        /// A plain five by seven, the digit filling it: the small circle.
        case five
        /// A three by five, as tall as the words beside it: the compact island.
        case three
    }

    let face: Face
    /// Blocks on the payment, 0 to 6. At 0 the grid shows `fill` instead.
    let confirmations: Int
    /// While it waits, how far its time has run: rows a tone brighter from
    /// the bottom.
    let fill: Double
    let pitch: CGFloat

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        let cells = Self.cells(face)
        let mark = Self.mark(face, confirmations)
        let order = Self.drawingOrder(mark)
        let rows = face.rows
        let litRows = confirmations == 0 ? Int((min(1, max(0, fill)) * Double(rows)).rounded()) : 0
        let side = pitch * 0.62
        ZStack(alignment: .topLeading) {
            ForEach(cells.indices, id: \.self) { index in
                let cell = cells[index]
                let on = mark.contains(cell)
                let level = !on && cell.row >= rows - litRows
                RoundedRectangle(cornerRadius: side * 0.28, style: .continuous)
                    .fill(on ? Color.green : Color.primary.opacity(level ? 0.5 : 0.26))
                    .frame(width: side, height: side)
                    .scaleEffect(on && !reduceMotion ? 1.3 : 1)
                    .position(x: (CGFloat(cell.column) + 0.5) * pitch, y: (CGFloat(cell.row) + 0.5) * pitch)
                    // A new mark lights cell by cell in the order it is drawn,
                    // 40 ms apart, each on the strong ease-out over 240 ms.
                    // Reduce Motion: one 200 ms fade, nothing grows.
                    .animation(animation(on ? order[cell] ?? 0 : nil), value: confirmations)
            }
        }
        .frame(width: CGFloat(face.columns) * pitch, height: CGFloat(rows) * pitch)
        .accessibilityHidden(true)
    }

    private func animation(_ step: Int?) -> Animation {
        guard !reduceMotion else { return .easeOut(duration: 0.2) }
        let turn = Animation.timingCurve(0.23, 1, 0.32, 1, duration: 0.24)
        guard let step else { return turn }
        return turn.delay(0.08 + Double(step) * 0.04)
    }

    struct Cell: Hashable {
        let row: Int
        let column: Int
    }

    static func cells(_ face: Face) -> [Cell] {
        switch face {
        case .vault:
            return (0..<9).flatMap { row in
                (0..<9).compactMap { column in
                    row < 8 || (1...7).contains(column) ? Cell(row: row, column: column) : nil
                }
            }
        case .five, .three:
            return (0..<face.rows).flatMap { row in (0..<face.columns).map { Cell(row: row, column: $0) } }
        }
    }

    /// The cells of the count's digit, or none while it waits.
    static func mark(_ face: Face, _ confirmations: Int) -> Set<Cell> {
        guard confirmations > 0 else { return [] }
        let count = min(confirmations, 6)
        let rows: [String]
        let offset: (row: Int, column: Int)
        switch face {
        case .vault: rows = digits57[count] ?? []; offset = (1, 2)
        case .five: rows = digits57[count] ?? []; offset = (0, 0)
        case .three: rows = digits35[count] ?? []; offset = (0, 0)
        }
        var cells = Set<Cell>()
        for (row, line) in rows.enumerated() {
            for (column, character) in line.enumerated() where character == "#" {
                cells.insert(Cell(row: row + offset.row, column: column + offset.column))
            }
        }
        return cells
    }

    /// A digit lights top to bottom, left to right.
    static func drawingOrder(_ mark: Set<Cell>) -> [Cell: Int] {
        let sorted = mark.sorted { ($0.row, $0.column) < ($1.row, $1.column) }
        return Dictionary(uniqueKeysWithValues: sorted.enumerated().map { ($1, $0) })
    }

    static let digits57: [Int: [String]] = [
        1: ["..#..", ".##..", "..#..", "..#..", "..#..", "..#..", ".###."],
        2: [".###.", "#...#", "....#", "...#.", "..#..", ".#...", "#####"],
        3: [".###.", "#...#", "....#", "..##.", "....#", "#...#", ".###."],
        4: ["...#.", "..##.", ".#.#.", "#..#.", "#####", "...#.", "...#."],
        5: ["#####", "#....", "####.", "....#", "....#", "#...#", ".###."],
        6: ["..##.", ".#...", "#....", "####.", "#...#", "#...#", ".###."],
    ]

    static let digits35: [Int: [String]] = [
        1: [".#.", "##.", ".#.", ".#.", "###"],
        2: ["##.", "..#", ".#.", "#..", "###"],
        3: ["##.", "..#", ".#.", "..#", "##."],
        4: ["#.#", "#.#", "###", "..#", "..#"],
        5: ["###", "#..", "##.", "..#", "##."],
        6: [".##", "#..", "###", "#.#", "###"],
    ]
}

extension CountGrid.Face {
    var rows: Int {
        switch self {
        case .vault: 9
        case .five: 7
        case .three: 5
        }
    }

    var columns: Int {
        switch self {
        case .vault: 9
        case .five: 5
        case .three: 3
        }
    }
}

/// felt's own mark, the app icon's Squared f: the f's bars over its nine by
/// nine cells, without the tile (docs/brand/app-icon-dark.svg).
struct FeltMark: View {
    let size: CGFloat

    var body: some View {
        ZStack {
            FeltMarkShape(part: .cells).fill(Color.white.opacity(0.2))
            FeltMarkShape(part: .bars).fill(Color.white)
        }
        .frame(width: size, height: size)
        .accessibilityHidden(true)
    }
}

private struct FeltMarkShape: Shape {
    enum Part { case cells, bars }
    let part: Part

    func path(in rect: CGRect) -> Path {
        // The icon's 1024 grid, cropped to its cells: 120 to 904.
        let scale = rect.width / 784
        func box(_ x: CGFloat, _ y: CGFloat, _ width: CGFloat, _ height: CGFloat) -> CGRect {
            CGRect(x: rect.minX + (x - 120) * scale, y: rect.minY + (y - 120) * scale, width: width * scale, height: height * scale)
        }
        var path = Path()
        switch part {
        case .cells:
            let corner = CGSize(width: 14.9 * scale, height: 14.9 * scale)
            for row in 0..<9 {
                for column in 0..<9 {
                    path.addRoundedRect(in: box(141.3 + CGFloat(column) * 86, 141.3 + CGFloat(row) * 86, 53.3, 53.3), cornerSize: corner)
                }
            }
        case .bars:
            let corner = CGSize(width: 22.2 * scale, height: 22.2 * scale)
            path.addRoundedRect(in: box(386.4, 214.4, 79.1, 595.1), cornerSize: corner)
            path.addRoundedRect(in: box(386.4, 214.4, 337.1, 79.1), cornerSize: corner)
            path.addRoundedRect(in: box(644.4, 214.4, 79.1, 165.1), cornerSize: corner)
            path.addRoundedRect(in: box(300.4, 386.4, 251.1, 79.1), cornerSize: corner)
        }
        return path
    }
}
