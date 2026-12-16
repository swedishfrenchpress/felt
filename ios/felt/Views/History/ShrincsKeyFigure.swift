import SwiftUI

/// A SHRINCS key as its two trees, with the path a payment's signature took
/// in SHRINCSnet's cyan. Shown under Checked by SHRINCSnet on a payment out
/// (DESIGN.md, "SHRINCS key figure").
///
/// On the left, the stateful tree: unbalanced and left-leaning, 64 levels
/// deep, so compact signature n is the right-hand leaf n levels down and the
/// 65th is the left-hand leaf at the bottom. On the right, the stateless
/// hypertree: 5 layers (each a tree of 512 leaves, drawn as a root and two
/// leaves) over the 10 FORS trees, whose roots form one value (a capsule). A
/// leaf of each layer signs the root of the layer below.
///
/// One grid, one node (felt's rounded square), one line weight, lines that
/// stop short of the nodes they join. The path lights from the leaf up to
/// the root, as a verifier walks it.
struct ShrincsKeyFigure: View {
    enum Signed: Equatable {
        /// Compact signature `number` of 65.
        case compact(number: Int)
        case stateless
    }

    let signed: Signed
    let signatureBytes: Int

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.colorScheme) private var colorScheme
    @State private var progress: Double = 0

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            ShrincsKeyCanvas(
                drawing: ShrincsKeyDrawing(signed: signed),
                progress: progress,
                line: Color.primary.opacity(colorScheme == .dark ? 0.2 : 0.24),
                used: Color.primary.opacity(colorScheme == .dark ? 0.34 : 0.3)
            )
            .aspectRatio(ShrincsKeyDrawing.size.width / ShrincsKeyDrawing.size.height, contentMode: .fit)
            .frame(maxWidth: 340)
            .frame(maxWidth: .infinity)
            .accessibilityHidden(true)

            HStack {
                Text("Stateful tree")
                Spacer()
                Text("Stateless hypertree")
            }
            .font(.caption)
            .foregroundStyle(.secondary)
            .accessibilityHidden(true)

            Text(caption)
                .feltText(.metadata)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.top, 4)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(caption)
        .accessibilityIdentifier("shrincs-key-figure")
        .onAppear {
            guard progress == 0 else { return }
            if reduceMotion {
                progress = 1
            } else {
                withAnimation(FeltMotion.shrincsKeyDraw) { progress = 1 }
            }
        }
    }

    private var caption: String {
        let bytes = signatureBytes.formatted()
        switch signed {
        case .compact(let number):
            let depth = min(number, 64)
            return "Compact signature \(number) of 65: its leaf is \(depth) \(depth == 1 ? "level" : "levels") down, so \(bytes) bytes."
        case .stateless:
            return "Stateless: through the 10 FORS trees and one leaf of each of the hypertree's 5 layers, \(bytes) bytes."
        }
    }
}

// MARK: - The geometry

/// Where everything goes, in a 300 by 206 point drawing.
struct ShrincsKeyDrawing {
    static let size = CGSize(width: 300, height: 206)
    /// One level.
    static let unit: CGFloat = 18
    static let node: CGFloat = 8
    static let lineWidth: CGFloat = 1.25
    /// How far a line stops short of a node's centre.
    static let inset: CGFloat = node / 2 + 2.5

    enum Fill: Equatable {
        /// A node inside a tree.
        case solid
        /// A leaf an earlier signature used.
        case used
        /// A leaf not used, or not known to be.
        case hollow
    }

    struct Node {
        var point: CGPoint
        var fill: Fill
    }

    struct Line {
        var from: CGPoint
        var to: CGPoint
        var trimFrom = true
        var trimTo = true
    }

    struct Capsule {
        var from: CGPoint
        var to: CGPoint
    }

    var nodes: [Node] = []
    var lines: [Line] = []
    var capsules: [Capsule] = []
    /// "26 more levels", where the spine skips its middle.
    var gapLabel: (text: String, point: CGPoint)?
    /// The path the signature took, leaf first.
    var path: [Line] = []
    /// Lit nodes, each with when it lights along the path, 0 to 1.
    var lit: [(point: CGPoint, at: Double)] = []

    init(signed: ShrincsKeyFigure.Signed) {
        let u = Self.unit
        let sf = CGPoint(x: 126, y: 14), sl = CGPoint(x: 234, y: 14)

        // The stateful tree. Close up for the first five compact signatures;
        // from the sixth, the spine's middle is skipped and labelled, so
        // every row keeps the grid.
        let number: Int = if case .compact(let n) = signed { n } else { 0 }
        let known = number > 0
        let deep = number >= 6
        let depths: [Int?] = deep ? [0, 1, 2, nil, min(number, 64) - 1, min(number, 64)] : Array(0...6)
        let spine: [(d: Int, p: CGPoint)?] = depths.enumerated().map { row, d in
            d.map { ($0, CGPoint(x: sf.x - u * 0.9 * CGFloat(row), y: sf.y + u * CGFloat(row))) }
        }
        for i in 1..<spine.count {
            guard let b = spine[i] else { continue }
            if let a = spine[i - 1] {
                lines.append(Line(from: a.p, to: b.p))
            } else if let top = spine[i - 2] {
                lines.append(Line(from: top.p, to: b.p))
                gapLabel = ("\(b.d - top.d - 1) more levels",
                            CGPoint(x: (top.p.x + b.p.x) / 2 - 10, y: (top.p.y + b.p.y) / 2))
            }
        }
        // Each spine node's right-hand child is a leaf; at the bottom of the
        // tree (depth 64) the spine node is itself the 65th leaf.
        var leaves: [(d: Int, p: CGPoint, parent: CGPoint)] = []
        for (i, entry) in spine.enumerated() {
            guard let s = entry, s.d < 64 else { continue }
            if s.d > 0, i + 1 < spine.count, spine[i + 1] == nil { continue }
            leaves.append((s.d + 1, CGPoint(x: s.p.x + u * 0.9, y: s.p.y + u), s.p))
        }
        for leaf in leaves { lines.append(Line(from: leaf.parent, to: leaf.p)) }
        let bottom = spine.last!!
        let bottomIsLeaf = bottom.d == 64
        nodes.append(Node(point: sf, fill: .solid))
        for entry in spine.dropFirst() {
            guard let s = entry else { continue }
            let isLeaf = bottomIsLeaf && s.d == bottom.d
            nodes.append(Node(point: s.p, fill: isLeaf ? .hollow : .solid))
        }
        // The leaves above this one were used by earlier compact signatures:
        // the counter only goes up.
        for leaf in leaves {
            nodes.append(Node(point: leaf.p, fill: known && leaf.d < number ? .used : .hollow))
        }

        // The stateless hypertree.
        var layers: [(root: CGPoint, kids: [CGPoint])] = []
        for k in 0..<5 {
            let root = CGPoint(x: sl.x, y: sl.y + u * 2 * CGFloat(k))
            let kids = [CGPoint(x: root.x - u * 0.9, y: root.y + u), CGPoint(x: root.x + u * 0.9, y: root.y + u)]
            for kid in kids { lines.append(Line(from: root, to: kid)) }
            if k > 0 { lines.append(Line(from: layers[k - 1].kids[0], to: root)) }
            nodes.append(Node(point: root, fill: .solid))
            for kid in kids { nodes.append(Node(point: kid, fill: .hollow)) }
            layers.append((root, kids))
        }
        let forsY = sl.y + u * 10
        let fors = (0..<10).map { CGPoint(x: sl.x - 4.5 * 11 + CGFloat($0) * 11, y: forsY) }
        capsules.append(Capsule(from: fors[0], to: fors[9]))
        for f in fors { nodes.append(Node(point: f, fill: .hollow)) }
        let forsTop = CGPoint(x: sl.x, y: forsY - Self.node / 2 - 5)
        lines.append(Line(from: layers[4].kids[0], to: forsTop, trimTo: false))

        // What this signature walked, leaf to root.
        var chain: [CGPoint] = []
        switch signed {
        case .compact(let n):
            let leaf = n == 65 ? bottom.p : leaves.first { $0.d == n }?.p
            guard let leaf else { break }
            chain = [leaf]
            for d in stride(from: n == 65 ? 63 : n - 1, through: 0, by: -1) {
                if let s = spine.compactMap({ $0 }).first(where: { $0.d == d }) { chain.append(s.p) }
            }
            lit = chain.enumerated().map { ($1, Double($0) / Double(chain.count - 1)) }
        case .stateless:
            chain = [forsTop]
            for layer in layers.reversed() { chain += [layer.kids[0], layer.root] }
            lit = fors.map { ($0, 0) } + chain.dropFirst().enumerated().map { ($1, Double($0 + 1) / Double(chain.count - 1)) }
        }
        for i in chain.indices.dropFirst() {
            path.append(Line(from: chain[i - 1], to: chain[i], trimFrom: !(signed == .stateless && i == 1)))
        }
    }

    /// A line, stopped short of the nodes it joins.
    static func trimmed(_ line: Line) -> (CGPoint, CGPoint) {
        let dx = line.to.x - line.from.x, dy = line.to.y - line.from.y
        let length = max(hypot(dx, dy), 0.001), k = inset / length
        let a = line.trimFrom ? CGPoint(x: line.from.x + dx * k, y: line.from.y + dy * k) : line.from
        let b = line.trimTo ? CGPoint(x: line.to.x - dx * k, y: line.to.y - dy * k) : line.to
        return (a, b)
    }
}

// MARK: - Drawing

/// The drawing, at `progress` of the way through lighting its path.
private struct ShrincsKeyCanvas: View, Animatable {
    let drawing: ShrincsKeyDrawing
    var progress: Double
    let line: Color
    let used: Color

    var animatableData: Double {
        get { progress }
        set { progress = newValue }
    }

    var body: some View {
        Canvas { context, size in
            let scale = size.width / ShrincsKeyDrawing.size.width
            context.scaleBy(x: scale, y: scale)
            let width = ShrincsKeyDrawing.lineWidth
            let node = ShrincsKeyDrawing.node
            let cyan = ShrincsnetPalette.cyan

            var lines = Path()
            for l in drawing.lines {
                let (a, b) = ShrincsKeyDrawing.trimmed(l)
                lines.move(to: a)
                lines.addLine(to: b)
            }
            context.stroke(lines, with: .color(line), style: StrokeStyle(lineWidth: width, lineCap: .round))

            for c in drawing.capsules {
                let rect = CGRect(x: c.from.x - node / 2 - 5, y: c.from.y - node / 2 - 5,
                                  width: c.to.x - c.from.x + node + 10, height: node + 10)
                context.stroke(Path(roundedRect: rect, cornerRadius: rect.height / 2),
                               with: .color(line), lineWidth: width)
            }

            for n in drawing.nodes {
                let rect = CGRect(x: n.point.x - node / 2, y: n.point.y - node / 2, width: node, height: node)
                switch n.fill {
                case .solid:
                    context.fill(Path(roundedRect: rect, cornerRadius: 2.3), with: .color(line))
                case .used:
                    context.fill(Path(roundedRect: rect, cornerRadius: 2.3), with: .color(used))
                case .hollow:
                    context.stroke(Path(roundedRect: rect.insetBy(dx: 0.6, dy: 0.6), cornerRadius: 2),
                                   with: .color(line), lineWidth: width)
                }
            }

            if let label = drawing.gapLabel {
                context.draw(Text(label.text).font(.system(size: 10)).foregroundStyle(.secondary),
                             at: label.point, anchor: .trailing)
            }

            // The path, drawn from the leaf up to the root.
            var path = Path()
            for l in drawing.path {
                let (a, b) = ShrincsKeyDrawing.trimmed(l)
                path.move(to: a)
                path.addLine(to: b)
            }
            context.stroke(path.trimmedPath(from: 0, to: progress), with: .color(cyan),
                           style: StrokeStyle(lineWidth: 1.75, lineCap: .round, lineJoin: .round))

            // Its nodes light as the path reaches them, each from 0.9 scale.
            for (point, at) in drawing.lit {
                let shown = min(max((progress - at * 0.92) / 0.08, 0), 1)
                guard shown > 0 else { continue }
                let side = node * (0.9 + 0.1 * shown)
                let rect = CGRect(x: point.x - side / 2, y: point.y - side / 2, width: side, height: side)
                context.opacity = shown
                context.fill(Path(roundedRect: rect, cornerRadius: 2.3), with: .color(cyan))
                context.opacity = 1
            }
        }
    }
}
