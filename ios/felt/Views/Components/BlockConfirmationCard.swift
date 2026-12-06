import SwiftUI

/// A payment waiting on the network, set beside the newest blocks: the
/// payment's own block first, a little apart, then the last three mined, each
/// with its height above it and how long ago it came below. Under the blocks,
/// the stage on the left, its one number on the right, and a line under both.
///
/// The waiting block fills as its time passes and is full when the payment
/// is late. When the payment's block comes, it fills to the top and turns into
/// that block. Newer blocks then come in ahead of it. Once its block has left
/// the strip, the strip gives way: to the green block alone for a payment, to
/// the vault's padlocked grid of secrets for a protected vault. The card keeps
/// one height through all of it.
///
/// Used by the vault, every transaction's receipt and the Receive tab. What it
/// says is worked out in `BlockConfirmation`.
struct BlockConfirmationCard: View {
    let story: BlockConfirmation.Story
    let blocks: [ChainBlock]
    /// Tighter: for the Receive tab, where the card shares the QR's square
    /// with the amount.
    var compact = false

    /// How often the card looks at the clock: the times and the fill move on
    /// by themselves while nothing else changes.
    private static let tick: TimeInterval = 15

    var body: some View {
        TimelineView(.periodic(from: .now, by: Self.tick)) { context in
            BlockConfirmationContent(
                model: BlockConfirmation(story: story, blocks: blocks, now: context.date),
                newestHeight: blocks.first?.height,
                compact: compact
            )
        }
    }
}

private struct BlockConfirmationContent: View {
    let model: BlockConfirmation
    let newestHeight: UInt32?
    let compact: Bool
    @ScaledMetric(relativeTo: .footnote) private var labelHeight: CGFloat = 18
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var typeSize

    /// The section gap between the blocks and the words, on felt's 4 pt grid.
    private static let wordsGap: CGFloat = 24

    var body: some View {
        VStack(alignment: .leading, spacing: compact ? 16 : Self.wordsGap) {
            ZStack {
                switch model.scene {
                case .strip:
                    BlockStrip(model: model, labelHeight: labelHeight)
                        .transition(sceneChange)
                case .guarding:
                    VaultGuardGrid(newestHeight: newestHeight)
                        .transition(sceneChange)
                case .settled:
                    // The bloom on its print of archive tulips, when the film is in the build.
                    ZStack {
                        RisoPrint()
                        BlockFace(kind: .yours, size: 72)
                    }
                    .transition(sceneChange)
                }
            }
            .frame(maxWidth: .infinity)
            .frame(height: BlockStrip.height(labelHeight: labelHeight))
            .animation(reduceMotion ? CashuMotion.reducedFade : CashuMotion.blockScene, value: sceneKey)
            .accessibilityHidden(true)

            VStack(alignment: .leading, spacing: 4) {
                // The stage on the left, its one number on the right. At the
                // largest sizes the number drops under the stage.
                ViewThatFits(in: .horizontal) {
                    HStack(alignment: .firstTextBaseline, spacing: 12) {
                        title
                        Spacer(minLength: 0)
                        key
                    }
                    VStack(alignment: .leading, spacing: 2) {
                        title
                        key
                    }
                }
                Text(model.detail)
                    .font(.subheadline)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
                    // Room for two lines whatever the stage, so the card never
                    // changes height when the words do.
                    .lineLimit(typeSize.isAccessibilitySize ? 8 : 2, reservesSpace: true)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .animation(reduceMotion ? nil : CashuMotion.crossFade, value: model.title)
        }
        // Straight on the page, with no surface of its own: the gaps group it.
        .padding(.horizontal, compact ? 0 : 4)
        .padding(.vertical, compact ? 4 : 8)
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(model.spoken)
        .accessibilityIdentifier("block-confirmation")
        .onChange(of: model.title) { _, new in
            AccessibilityNotification.Announcement(new).post()
        }
    }

    private var title: some View {
        Text(model.title)
            .cashuText(.title3)
            .fontWeight(.semibold)
            .lineLimit(1)
            .minimumScaleFactor(0.8)
            .contentTransition(.opacity)
    }

    private var key: some View {
        Text(model.key)
            .cashuText(.body)
            .fontWeight(.medium)
            .monospacedDigit()
            .foregroundStyle(model.keyIsCaution ? AnyShapeStyle(ErrorSeverity.caution.noteForeground) : AnyShapeStyle(.secondary))
            .lineLimit(1)
            .contentTransition(.opacity)
    }

    /// Which scene is up, for the hand-over between them.
    private var sceneKey: Int {
        switch model.scene {
        case .strip: 0
        case .guarding: 1
        case .settled: 2
        }
    }

    /// One scene gives way to the next in place: a cross-fade with a slight
    /// settle, after the leaving block has slid out.
    private var sceneChange: AnyTransition {
        reduceMotion ? .opacity : .asymmetric(
            insertion: .opacity.combined(with: .scale(scale: 0.96)).animation(CashuMotion.blockScene.delay(0.45)),
            removal: .opacity.combined(with: .scale(scale: 0.97))
        )
    }
}

/// The four blocks, laid out by hand so each can slide to its new place.
private struct BlockStrip: View {
    let model: BlockConfirmation
    let labelHeight: CGFloat
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    static func height(labelHeight: CGFloat) -> CGFloat {
        labelHeight * 2 + labelGap * 2 + maxBlock
    }

    private static let maxBlock: CGFloat = 64
    private static let gap: CGFloat = 12
    /// The extra room that sets a waiting payment apart from the chain.
    private static let apart: CGFloat = 10
    private static let labelGap: CGFloat = 8

    var body: some View {
        GeometryReader { geometry in
            let size = min(Self.maxBlock, floor((geometry.size.width - 3 * Self.gap - Self.apart) / 4))
            ZStack(alignment: .topLeading) {
                ForEach(Array(model.items.enumerated()), id: \.element.id) { index, item in
                    let x = xPosition(index, size: size, width: geometry.size.width)
                    BlockColumn(item: item, size: size, labelHeight: labelHeight, labelGap: Self.labelGap)
                        .frame(width: size + Self.gap)
                        .offset(x: x - Self.gap / 2)
                        .zIndex(model.leads && index == 0 ? 10 : Double(6 - index))
                        // Each block a moment after the one before it.
                        .animation(
                            reduceMotion ? nil : CashuMotion.blockSlide.delay(Double(index) * CashuMotion.blockCascade),
                            value: x
                        )
                        .transition(transition(index: index, size: size))
                }
            }
            .frame(width: geometry.size.width, alignment: .topLeading)
            .animation(reduceMotion ? CashuMotion.reducedFade : CashuMotion.blockSlide, value: model.items.map(\.id))
        }
        .frame(height: Self.height(labelHeight: labelHeight))
    }

    private func xPosition(_ index: Int, size: CGFloat, width: CGFloat) -> CGFloat {
        let leads = model.leads
        let total = 4 * size + 3 * Self.gap + (leads ? Self.apart : 0)
        return (width - total) / 2 + CGFloat(index) * (size + Self.gap) + (leads && index > 0 ? Self.apart : 0)
    }

    /// A new block comes in from the leading edge; one that leaves the
    /// waiting payment out comes from behind it. The oldest fades out.
    private func transition(index: Int, size: CGFloat) -> AnyTransition {
        guard !reduceMotion else { return .opacity }
        let from: CGFloat = model.leads && index == 1 ? -(size + Self.gap + Self.apart) : -46
        return .asymmetric(
            insertion: .offset(x: from).combined(with: .opacity).combined(with: .scale(scale: 0.9)),
            removal: .offset(x: 28).combined(with: .opacity).combined(with: .scale(scale: 0.9))
        )
    }
}

private struct BlockColumn: View {
    let item: BlockConfirmation.Item
    let size: CGFloat
    let labelHeight: CGFloat
    let labelGap: CGFloat

    var body: some View {
        VStack(spacing: labelGap) {
            label(item.top)
                .foregroundStyle(topStyle)
                .fontWeight(item.kind == .mined ? .regular : .semibold)
            BlockFace(kind: item.kind, size: size, mark: item.mark)
                .frame(height: 64, alignment: .center)
            label(item.bottom)
        }
    }

    private var topStyle: AnyShapeStyle {
        switch item.kind {
        case .mined: AnyShapeStyle(.secondary)
        case .yours: AnyShapeStyle(.green)
        default: AnyShapeStyle(.primary)
        }
    }

    private func label(_ text: String) -> some View {
        Text(text)
            .cashuText(.metadata)
            .monospacedDigit()
            .lineLimit(1)
            .minimumScaleFactor(0.7)
            .frame(height: labelHeight)
            .contentTransition(.opacity)
    }
}

/// One block, drawn as a tulip (the Tulip look, picked 2026-12-06 from three
/// directions prototyped in dev/tulip). A waiting payment is a bud that fills
/// with colour as its time passes; when its block comes it fills to the top,
/// opens into a bloom and settles from a little larger. A mined block is a grey
/// bloom, your block a pink one with a check, the vault a closed bud with a
/// padlock. The four read apart by shape, not by colour alone.
struct BlockFace: View {
    let kind: BlockConfirmation.Item.Kind
    let size: CGFloat
    /// The amount written on a waiting block of your own.
    var mark: String?

    @State private var shown: BlockConfirmation.Item.Kind
    @State private var topUp = false
    @State private var scale: CGFloat = 1
    @State private var found = false
    /// Closed for the moment a bloom takes a bud's place, then opened as it settles.
    @State private var petalsOpen = true
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.colorScheme) private var colorScheme

    init(kind: BlockConfirmation.Item.Kind, size: CGFloat, mark: String? = nil) {
        self.kind = kind
        self.size = size
        self.mark = mark
        _shown = State(initialValue: kind)
    }

    var body: some View {
        ZStack {
            switch shown {
            case .waiting(let fill):
                if found {
                    SecretsGrid(found: true).padding(size * 0.06)
                } else {
                    bud(level: topUp ? 1 : fill)
                }
            case .searching:
                SecretsGrid(found: false).padding(size * 0.06)
            case .mined:
                bloom(yours: false)
            case .yours:
                bloom(yours: true)
            case .vault:
                lockedBud
            }
        }
        .frame(width: size, height: size)
        // A soft lift, no more: these are drawings, not objects.
        .shadow(color: .black.opacity(isSolid ? (colorScheme == .dark ? 0.3 : 0.07) : 0), radius: 6, y: 3)
        .scaleEffect(scale)
        .onChange(of: kind) { old, new in change(from: old, to: new) }
    }

    private func change(from old: BlockConfirmation.Item.Kind, to new: BlockConfirmation.Item.Kind) {
        switch (old, new) {
        case (.waiting, .waiting):
            withAnimation(reduceMotion ? nil : CashuMotion.blockFill(seconds: 15)) { shown = new }
        case (.waiting, .yours), (.waiting, .vault):
            guard !reduceMotion else {
                withAnimation(CashuMotion.reducedFade) { shown = new }
                return
            }
            withAnimation(CashuMotion.blockTopUp) { topUp = true }
            Task { @MainActor in
                try? await Task.sleep(for: .milliseconds(300))
                petalsOpen = false
                withAnimation(CashuMotion.crossFade) { shown = new; topUp = false }
                scale = 1.1
                try? await Task.sleep(for: .milliseconds(16))
                // The bloom opens as it settles: one motion, not two.
                withAnimation(CashuMotion.blockSettle) { scale = 1; petalsOpen = true }
            }
        case (.searching, .waiting):
            // Found: the nine stay lit a moment, then the spend waits like any payment.
            found = true
            Task { @MainActor in
                try? await Task.sleep(for: .milliseconds(1200))
                withAnimation(reduceMotion ? CashuMotion.reducedFade : CashuMotion.crossFade) { shown = new; found = false }
            }
        default:
            withAnimation(reduceMotion ? CashuMotion.reducedFade : CashuMotion.crossFade) { shown = new }
        }
    }

    private var isSolid: Bool {
        switch shown {
        case .mined, .yours, .vault: true
        case .waiting, .searching: false
        }
    }

    private var stroke: CGFloat { 2.6 * size / Tulip.box }

    private func stem(_ color: some ShapeStyle, from top: CGFloat) -> some View {
        ZStack {
            Tulip.Stem(top: top).stroke(color, style: StrokeStyle(lineWidth: stroke, lineCap: .round))
            Tulip.Leaf().fill(color)
        }
    }

    /// A payment not yet in a block: a bud, filling with colour from the
    /// bottom as its time passes, its amount behind the colour.
    private func bud(level: Double) -> some View {
        ZStack {
            stem(Color(.systemGray3), from: 44)
            Tulip.Bud().fill(Color(.secondarySystemFill))
            if let mark {
                Text(mark)
                    .font(.caption2.weight(.semibold))
                    .monospacedDigit()
                    .foregroundStyle(.primary.opacity(0.8))
                    .lineLimit(1)
                    .minimumScaleFactor(0.6)
                    .frame(width: size * 0.42)
                    .position(x: size / 2, y: size * 33 / Tulip.box)
                    .transition(.opacity)
            }
            Tulip.Liquid(level: level)
                .fill(Tulip.petal.opacity(0.72))
                .overlay { Tulip.Surface(level: level).fill(.white.opacity(level > 0.01 ? 0.7 : 0)) }
                .clipShape(Tulip.Bud())
            Tulip.Bud().stroke(Color.primary.opacity(0.12), lineWidth: 1)
        }
    }

    /// A block in the chain: an open bloom, grey for somebody else's, pink
    /// with a check for yours.
    private func bloom(yours: Bool) -> some View {
        let anchor = UnitPoint(x: 0.5, y: 46 / Tulip.box)
        let side: Color = yours ? Tulip.petal : Tulip.minedSide
        return ZStack {
            stem(yours ? Tulip.leaf : Tulip.minedSide, from: 46)
            Tulip.Petal(side: .leading).fill(side)
                .rotationEffect(.degrees(petalsOpen ? 0 : 16), anchor: anchor)
            Tulip.Petal(side: .trailing).fill(side)
                .rotationEffect(.degrees(petalsOpen ? 0 : -16), anchor: anchor)
            if yours {
                Tulip.Petal(side: .center)
                    .fill(LinearGradient(colors: [Tulip.petalLight, Tulip.petal], startPoint: .top, endPoint: .bottom))
                Tulip.Check().stroke(.white, style: StrokeStyle(lineWidth: 3 * size / Tulip.box, lineCap: .round, lineJoin: .round))
            } else {
                Tulip.Petal(side: .center).fill(Tulip.minedMiddle)
            }
        }
    }

    /// The vault holding bitcoin: a closed bud in the inverted ink, padlocked.
    private var lockedBud: some View {
        ZStack {
            stem(Color(.systemGray2), from: 44)
            Tulip.Bud().fill(.primary)
            Tulip.Shackle().stroke(Color(.systemBackground), lineWidth: 1.9 * size / Tulip.box)
            Tulip.LockBody().fill(Color(.systemBackground))
        }
    }
}

/// The tulip drawings, on a 64 point square that each shape scales to fit.
enum Tulip {
    static let box: CGFloat = 64

    /// The tulip's pink, and the lighter pink at the top of your bloom.
    static let petal = Color(uiColor: UIColor { $0.userInterfaceStyle == .dark
        ? UIColor(red: 0.878, green: 0.337, blue: 0.545, alpha: 1)
        : UIColor(red: 0.851, green: 0.275, blue: 0.490, alpha: 1) })
    static let petalLight = Color(uiColor: UIColor { $0.userInterfaceStyle == .dark
        ? UIColor(red: 0.961, green: 0.604, blue: 0.753, alpha: 1)
        : UIColor(red: 0.969, green: 0.663, blue: 0.776, alpha: 1) })
    /// Your bloom's stem and leaf: a plant's green, not the confirmed-state green.
    static let leaf = Color(uiColor: UIColor { $0.userInterfaceStyle == .dark
        ? UIColor(red: 0.298, green: 0.702, blue: 0.427, alpha: 1)
        : UIColor(red: 0.227, green: 0.541, blue: 0.322, alpha: 1) })
    /// A mined bloom's greys: a step lighter in dark, so it holds against black.
    static let minedSide = Color(uiColor: UIColor { $0.userInterfaceStyle == .dark ? .systemGray2 : .systemGray3 })
    static let minedMiddle = Color(uiColor: UIColor { $0.userInterfaceStyle == .dark
        ? UIColor(red: 0.486, green: 0.486, blue: 0.502, alpha: 1)
        : .systemGray4 })

    /// Runs `draw` in the 64 point square laid over `rect`.
    private static func scaled(_ rect: CGRect, _ draw: (inout Path) -> Void) -> Path {
        var path = Path()
        draw(&path)
        let s = min(rect.width, rect.height) / box
        return path.applying(CGAffineTransform(translationX: rect.midX - box / 2 * s, y: rect.midY - box / 2 * s).scaledBy(x: s, y: s))
    }

    /// A closed tulip head, three points at its top.
    static func budPath(_ p: inout Path) {
        p.move(to: CGPoint(x: 18, y: 14))
        p.addCurve(to: CGPoint(x: 32, y: 44), control1: CGPoint(x: 17, y: 33), control2: CGPoint(x: 23, y: 44))
        p.addCurve(to: CGPoint(x: 46, y: 14), control1: CGPoint(x: 41, y: 44), control2: CGPoint(x: 47, y: 33))
        p.addLine(to: CGPoint(x: 39.5, y: 21))
        p.addLine(to: CGPoint(x: 32, y: 8))
        p.addLine(to: CGPoint(x: 24.5, y: 21))
        p.closeSubpath()
    }

    struct Bud: Shape {
        func path(in rect: CGRect) -> Path { scaled(rect, budPath) }
    }

    struct Stem: Shape {
        let top: CGFloat
        func path(in rect: CGRect) -> Path {
            scaled(rect) { p in
                p.move(to: CGPoint(x: 32, y: top))
                p.addLine(to: CGPoint(x: 32, y: 62))
            }
        }
    }

    struct Leaf: Shape {
        func path(in rect: CGRect) -> Path {
            scaled(rect) { p in
                p.move(to: CGPoint(x: 32, y: 61))
                p.addCurve(to: CGPoint(x: 20, y: 46), control1: CGPoint(x: 25, y: 59), control2: CGPoint(x: 20, y: 53))
                p.addCurve(to: CGPoint(x: 32, y: 61), control1: CGPoint(x: 26, y: 48), control2: CGPoint(x: 31, y: 53))
                p.closeSubpath()
            }
        }
    }

    struct Petal: Shape {
        enum Side { case leading, center, trailing }
        let side: Side
        func path(in rect: CGRect) -> Path {
            scaled(rect) { p in
                switch side {
                case .leading:
                    p.move(to: CGPoint(x: 32, y: 46))
                    p.addCurve(to: CGPoint(x: 11, y: 16), control1: CGPoint(x: 20, y: 46), control2: CGPoint(x: 12, y: 36))
                    p.addCurve(to: CGPoint(x: 32, y: 46), control1: CGPoint(x: 20, y: 20), control2: CGPoint(x: 28, y: 30))
                case .trailing:
                    p.move(to: CGPoint(x: 32, y: 46))
                    p.addCurve(to: CGPoint(x: 53, y: 16), control1: CGPoint(x: 44, y: 46), control2: CGPoint(x: 52, y: 36))
                    p.addCurve(to: CGPoint(x: 32, y: 46), control1: CGPoint(x: 44, y: 20), control2: CGPoint(x: 36, y: 30))
                case .center:
                    p.move(to: CGPoint(x: 24, y: 44))
                    p.addCurve(to: CGPoint(x: 32, y: 7), control1: CGPoint(x: 22, y: 30), control2: CGPoint(x: 26, y: 16))
                    p.addCurve(to: CGPoint(x: 40, y: 44), control1: CGPoint(x: 38, y: 16), control2: CGPoint(x: 42, y: 30))
                }
                p.closeSubpath()
            }
        }
    }

    struct Check: Shape {
        func path(in rect: CGRect) -> Path {
            scaled(rect) { p in
                p.move(to: CGPoint(x: 26.5, y: 27.5))
                p.addLine(to: CGPoint(x: 30.5, y: 31.5))
                p.addLine(to: CGPoint(x: 37.5, y: 22))
            }
        }
    }

    /// The colour in a waiting bud, up to `level` of the bud's height.
    struct Liquid: Shape {
        var level: Double
        var animatableData: Double { get { level } set { level = newValue } }
        func path(in rect: CGRect) -> Path {
            scaled(rect) { p in
                let top = 44 - 36 * CGFloat(level)
                p.addRect(CGRect(x: 12, y: top, width: 40, height: 44 - top))
            }
        }
    }

    /// The bright line at the liquid's top.
    struct Surface: Shape {
        var level: Double
        var animatableData: Double { get { level } set { level = newValue } }
        func path(in rect: CGRect) -> Path {
            scaled(rect) { p in
                p.addRect(CGRect(x: 12, y: 44 - 36 * CGFloat(level), width: 40, height: 1.5))
            }
        }
    }

    struct Shackle: Shape {
        func path(in rect: CGRect) -> Path {
            scaled(rect) { p in
                p.move(to: CGPoint(x: 29, y: 28))
                p.addLine(to: CGPoint(x: 29, y: 25.5))
                p.addCurve(to: CGPoint(x: 35, y: 25.5), control1: CGPoint(x: 29, y: 21.5), control2: CGPoint(x: 35, y: 21.5))
                p.addLine(to: CGPoint(x: 35, y: 28))
            }
        }
    }

    struct LockBody: Shape {
        func path(in rect: CGRect) -> Path {
            scaled(rect) { p in
                p.addRoundedRect(in: CGRect(x: 26.75, y: 27.5, width: 10.5, height: 8.5), cornerSize: CGSize(width: 2, height: 2))
            }
        }
    }

    /// One of the vault's 79 secrets: a tulip head, a little wider than the
    /// cell, so the grid reads as a field of buds in rows.
    static func cell(in rect: CGRect) -> Path {
        var path = Path()
        budPath(&path)
        let s = rect.width * 1.3 / 36
        return path.applying(CGAffineTransform(translationX: rect.midX - 32 * s, y: rect.midY - 26 * s).scaledBy(x: s, y: s))
    }
}

/// The vault's 79 secrets once its own block has left the strip: a nine by
/// nine field of buds, the last row of seven centred, with a padlock drawn one
/// tone brighter by the buds it covers. Still between blocks. When
/// a block arrives the cells blink as they did while searching, then the
/// padlock lights once and fades back: the vault holding again.
private struct VaultGuardGrid: View {
    let newestHeight: UInt32?
    @State private var appeared: Date?
    @State private var pulsed: Date?
    @State private var animating = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    static let count = 79
    /// The padlock: the shackle on rows 1 to 3, the body on 4 to 7, the keyhole in its middle.
    static let lockRows = [
        ".........",
        "...###...",
        "..#...#..",
        "..#...#..",
        ".#######.",
        ".###.###.",
        ".###.###.",
        ".#######.",
        ".........",
    ]
    static let rest = 0.26
    static let lockRest = 0.5

    static let blinkLength: TimeInterval = 0.72
    static let lockInLength: TimeInterval = 1.1
    static let rowStagger: TimeInterval = 0.04
    /// The cells fade in over this long when the grid first takes the strip's place.
    static let enterLength: TimeInterval = 0.7

    static func position(_ index: Int) -> (row: Int, column: Int) {
        let row = index / 9
        // The 79th cell ends a short last row of seven, centred under columns 1 to 7.
        return (row, row < 8 ? index % 9 : index - 72 + 1)
    }

    static func isLock(_ index: Int) -> Bool {
        let (row, column) = position(index)
        return Array(lockRows[row])[column] == "#"
    }

    var body: some View {
        TimelineView(.animation(paused: !animating)) { context in
            Canvas { canvas, area in
                let pitch = min(area.width, area.height) / 9
                let cell = pitch * 0.58
                let origin = CGPoint(x: (area.width - pitch * 9) / 2, y: (area.height - pitch * 9) / 2)
                let now = context.date
                let blink = pulsed.map { now.timeIntervalSince($0) } ?? .infinity
                var lit = Set<Int>()
                if blink < Self.blinkLength {
                    var rng = SeededRandom(seed: UInt64(now.timeIntervalSinceReferenceDate * 11))
                    while lit.count < 10 { lit.insert(Int(rng.next() % UInt64(Self.count))) }
                }
                // The padlock lights once after the blink, or after the grid comes in.
                let lockInStart = pulsed.map { $0.addingTimeInterval(Self.blinkLength) }
                    ?? appeared.map { $0.addingTimeInterval(Self.enterLength + 0.12) }
                for index in 0..<Self.count {
                    let (row, column) = Self.position(index)
                    let isLock = Self.isLock(index)
                    var alpha = isLock ? Self.lockRest : Self.rest
                    var rise = 0.0
                    if let appeared {
                        let seen = now.timeIntervalSince(appeared) - Double((index * 37) % 23) / 23 * 0.5
                        alpha *= min(1, max(0, seen / 0.26))
                    }
                    let blinking = lit.contains(index)
                    if blinking { alpha = 1 }
                    if isLock, let lockInStart {
                        let u = (now.timeIntervalSince(lockInStart) - Double(row) * Self.rowStagger) / Self.lockInLength
                        if u > 0 && u < 1 {
                            rise = u < 0.22 ? u / 0.22 : 1 - (u - 0.22) / 0.78
                            alpha += (1 - alpha) * rise
                        }
                    }
                    let rect = CGRect(
                        x: origin.x + (CGFloat(column) + 0.5) * pitch - cell / 2,
                        y: origin.y + (CGFloat(row) + 0.5) * pitch - cell / 2,
                        width: cell, height: cell
                    )
                    let bud = Tulip.cell(in: rect)
                    // A blinking bud flowers pink; the padlock blushes pink as it lights.
                    canvas.fill(bud, with: .color(blinking ? Tulip.petal : .primary.opacity(alpha)))
                    if rise > 0 { canvas.fill(bud, with: .color(Tulip.petal.opacity(rise))) }
                }
            }
        }
        .frame(width: 108, height: 108)
        .onAppear {
            guard !reduceMotion else { return }
            appeared = Date()
            run(for: Self.enterLength + 0.12 + Self.lockInLength + 0.4) { appeared = nil }
        }
        .onChange(of: newestHeight) { old, new in
            guard !reduceMotion, old != nil, new != old else { return }
            pulsed = Date()
            appeared = nil
            run(for: Self.blinkLength + Self.lockInLength + 0.4) { pulsed = nil }
        }
    }

    /// Runs the clock for one pulse, then stops it: nothing moves between blocks.
    private func run(for seconds: TimeInterval, then done: @escaping () -> Void) {
        animating = true
        Task { @MainActor in
            try? await Task.sleep(for: .seconds(seconds))
            done()
            if pulsed == nil && appeared == nil { animating = false }
        }
    }
}

/// The vault's 79 secrets with its padlock drawn in them, still: the empty
/// vault's mark. Open, the shackle's right leg is lifted clear of the body;
/// once bitcoin is in and protected, the guarding grid shows it closed.
struct PadlockGrid: View {
    var open = true
    /// The grid's tone, and the padlock's, one step brighter.
    var rest = 0.2
    var lock = 0.55

    static let openRows = [
        "...###...",
        "..#...#..",
        "..#...#..",
        "..#......",
        ".#######.",
        ".###.###.",
        ".###.###.",
        ".#######.",
        ".........",
    ]

    var body: some View {
        Canvas { canvas, area in
            let pitch = min(area.width, area.height) / 9
            let cell = pitch * 0.62
            let origin = CGPoint(x: (area.width - pitch * 9) / 2, y: (area.height - pitch * 9) / 2)
            let rows = open ? Self.openRows : VaultGuardGrid.lockRows
            for index in 0..<VaultGuardGrid.count {
                let (row, column) = VaultGuardGrid.position(index)
                let isLock = Array(rows[row])[column] == "#"
                let rect = CGRect(
                    x: origin.x + (CGFloat(column) + 0.5) * pitch - cell / 2,
                    y: origin.y + (CGFloat(row) + 0.5) * pitch - cell / 2,
                    width: cell, height: cell
                )
                canvas.fill(Tulip.cell(in: rect), with: .color(.primary.opacity(isLock ? lock : rest)))
            }
        }
        .accessibilityHidden(true)
    }
}

/// The vault's 79 secrets while the phone searches: the same buds as the
/// guarding grid, the short last row centred. A few flicker; once the
/// spend is found the nine it shows stay lit, green.
private struct SecretsGrid: View {
    let found: Bool
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    static let count = 79
    static let shown: Set<Int> = [3, 14, 22, 31, 40, 47, 58, 66, 75]

    var body: some View {
        TimelineView(.periodic(from: .now, by: found ? 3600 : (reduceMotion ? 0.45 : 0.09))) { context in
            Canvas { canvas, area in
                let step = min(area.width, area.height) / 9
                let dot = step * 0.58
                var lit = Set<Int>()
                if !found {
                    var rng = SeededRandom(seed: UInt64(context.date.timeIntervalSinceReferenceDate * 11))
                    while lit.count < 10 { lit.insert(Int(rng.next() % UInt64(Self.count))) }
                }
                for index in 0..<Self.count {
                    let (row, column) = VaultGuardGrid.position(index)
                    let rect = CGRect(
                        x: (CGFloat(column) + 0.5) * step - dot / 2,
                        y: (CGFloat(row) + 0.5) * step - dot / 2,
                        width: dot, height: dot
                    )
                    let color: Color = found
                        ? (Self.shown.contains(index) ? .green : .secondary.opacity(0.5))
                        : (lit.contains(index) ? .primary : .secondary.opacity(0.6))
                    let grown = found && Self.shown.contains(index) ? rect.insetBy(dx: -dot * 0.15, dy: -dot * 0.15) : rect
                    canvas.fill(Tulip.cell(in: grown), with: .color(color))
                }
            }
        }
    }
}

/// A small, fast, repeatable random source for the flicker.
private struct SeededRandom {
    private var state: UInt64
    init(seed: UInt64) { state = seed &+ 0x9E37_79B9_7F4A_7C15 }
    mutating func next() -> UInt64 {
        state &+= 0x9E37_79B9_7F4A_7C15
        var z = state
        z = (z ^ (z >> 30)) &* 0xBF58_476D_1CE4_E5B9
        z = (z ^ (z >> 27)) &* 0x94D0_49BB_1331_11EB
        return z ^ (z >> 31)
    }
}
